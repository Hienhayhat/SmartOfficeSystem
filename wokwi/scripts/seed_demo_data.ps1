param(
    [string]$TbUrl = "http://localhost:8080",
    [string]$AdminUser = "tenant@thingsboard.org",
    [string]$AdminPass = "tenant"
)

$ErrorActionPreference = "Continue"

Write-Host "=== Seeding HMN Smart Office Demo Data ===" -ForegroundColor Cyan
$loginResp = Invoke-RestMethod -Uri "$TbUrl/api/auth/login" -Method Post -ContentType "application/json" -Body (@{ username = $AdminUser; password = $AdminPass } | ConvertTo-Json)
$headers = @{
    "X-Authorization" = "Bearer $($loginResp.token)"
    "Content-Type"    = "application/json"
}

$tokensPath = "D:\Thingsboard\wokwi\tokens.json"
$tokens = Get-Content -Raw -Encoding UTF8 $tokensPath | ConvertFrom-Json

# 1. Fetch Floorplan rooms
$fp = Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/floorplan" -Headers $headers -Method Get
$rooms = @()
function Collect-Rooms($nodes) {
    foreach ($n in $nodes) {
        if ($n.type -eq "Room" -or $n.name -like "Room-*") { $script:rooms += $n }
        if ($n.children) { Collect-Rooms $n.children }
    }
}
Collect-Rooms $fp
Write-Host "Found $($rooms.Count) rooms." -ForegroundColor Green

$roomByName = @{}
foreach ($r in $rooms) { $roomByName[$r.name] = $r }

# 2. Publish 12 historical telemetry points (last 6 hours) + runtime hours for all 8 devices
Write-Host "`n[1/6] Seeding historical telemetry & power runtime for 8 rooms..." -ForegroundColor Yellow
$nowMs = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$deviceProfiles = @{
    "ESP32-Reception" = @{ temp = 24.1; hum = 52; lux = 510; gas = 155; lightSec = 14800; fanSec = 9200 }
    "ESP32-Meeting"   = @{ temp = 23.4; hum = 49; lux = 430; gas = 150; lightSec = 8600;  fanSec = 6400 }
    "ESP32-Server"    = @{ temp = 23.8; hum = 44; lux = 210; gas = 145; lightSec = 4200;  fanSec = 86400 }
    "ESP32-Workspace" = @{ temp = 25.2; hum = 55; lux = 540; gas = 175; lightSec = 28500; fanSec = 24200 }
    "ESP32-HRSales"   = @{ temp = 24.6; hum = 53; lux = 470; gas = 160; lightSec = 18900; fanSec = 14500 }
    "ESP32-Director"  = @{ temp = 22.8; hum = 48; lux = 400; gas = 140; lightSec = 9400;  fanSec = 7800 }
    "ESP32-Private"   = @{ temp = 24.0; hum = 51; lux = 360; gas = 148; lightSec = 5100;  fanSec = 3900 }
    "ESP32-Pantry"    = @{ temp = 26.1; hum = 59; lux = 580; gas = 215; lightSec = 11200; fanSec = 13600 }
}

foreach ($devName in $deviceProfiles.Keys) {
    $cfg = $tokens.$devName
    if (-not $cfg) { continue }
    $p = $deviceProfiles[$devName]
    $batch = @()
    for ($i = 11; $i -ge 0; $i--) {
        $ts = $nowMs - ($i * 30 * 60 * 1000) # every 30 min over last 6h
        $delta = [Math]::Round((Get-Random -Minimum -8 -Maximum 12) / 10.0, 1)
        $batch += @{
            ts = $ts
            values = @{
                temp = [Math]::Round($p.temp + $delta, 1)
                temperature = [Math]::Round($p.temp + $delta, 1)
                hum = $p.hum + (Get-Random -Minimum -2 -Maximum 3)
                lux = $p.lux + (Get-Random -Minimum -40 -Maximum 40)
                gas = $p.gas + (Get-Random -Minimum -10 -Maximum 15)
                pir = if ($i -le 1 -and $devName -eq "ESP32-Private") { 0 } else { 1 }
                light_on = $true
                fan_on = ($i % 2 -eq 0 -or $devName -eq "ESP32-Server")
                light_pwm_pct = 80
                door_locked = $true
                light_runtime_sec = $p.lightSec - ($i * 900)
                fan_runtime_sec = $p.fanSec - ($i * 700)
            }
        }
    }
    try {
        Invoke-RestMethod -Uri "$TbUrl/api/v1/$($cfg.accessToken)/telemetry" -Method Post -ContentType "application/json" -Body ($batch | ConvertTo-Json -Depth 5) | Out-Null
        Write-Host "  + $devName (12 points)" -ForegroundColor DarkGreen
    } catch {
        Write-Host "  ! $devName failed: $($_.Exception.Message)" -ForegroundColor Red
    }
}

# 3. Seed Permanent & Guest PINs + simulate check-ins for Attendance & PIN Logs
Write-Host "`n[2/6] Seeding PINs & Keypad Check-in / Attendance Logs..." -ForegroundColor Yellow
$existingPins = @()
try { $existingPins = Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/pins" -Headers $headers -Method Get } catch {}
$existingLabels = @{}
foreach ($ep in $existingPins) { $existingLabels[$ep.label] = $true }

$demoPins = @(
    @{ pin = "112233"; label = "Nguyen Van An (IT Admin)"; level = 3 },
    @{ pin = "223344"; label = "Le Minh Tuan (Director)"; level = 3 },
    @{ pin = "334455"; label = "Tran Thi Hoa (HR)"; level = 2 },
    @{ pin = "445566"; label = "Pham Duc Huy (Dev)"; level = 1 },
    @{ pin = "556677"; label = "Vo Minh Chau (Sales)"; level = 1 }
)
foreach ($dp in $demoPins) {
    if (-not $existingLabels.ContainsKey($dp.label)) {
        try {
            Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/pins" -Headers $headers -Method Post -Body (@{
                pin = $dp.pin; label = $dp.label; accessLevel = $dp.level; roomId = $null
            } | ConvertTo-Json) | Out-Null
            Write-Host "  + Created PIN for $($dp.label)" -ForegroundColor DarkGreen
        } catch {}
    }
}
if (-not $existingLabels.ContainsKey("Khach doi tac ABC")) {
    try {
        $exp = [DateTimeOffset]::UtcNow.AddHours(12).ToString("o")
        Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/pins/guest" -Headers $headers -Method Post -Body (@{
            pin = "889900"; label = "Khach doi tac ABC"; roomId = $null; expiresAt = $exp; maxUses = 5
        } | ConvertTo-Json) | Out-Null
        Write-Host "  + Created Guest PIN (Khach doi tac ABC)" -ForegroundColor DarkGreen
    } catch {}
}

$receptionRoom = $roomByName["Room-1-Reception"]
$serverRoom = $roomByName["Room-3-Server"]
if ($receptionRoom -and $tokens."ESP32-Reception") {
    foreach ($pinCode in @("112233", "223344", "334455", "445566", "556677", "889900", "445566", "334455")) {
        try {
            Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/pins/validate" -Headers $headers -Method Post -Body (@{
                roomId = $receptionRoom.id
                deviceId = $tokens."ESP32-Reception".deviceId
                pin = $pinCode
            } | ConvertTo-Json) | Out-Null
        } catch {}
    }
    Write-Host "  + Simulated 8 employee/guest check-ins at Reception" -ForegroundColor DarkGreen
}
if ($serverRoom -and $tokens."ESP32-Server") {
    # 2 failed PIN attempts on Server Room so Security Logs & AI show realistic anomaly data
    foreach ($badPin in @("000000", "999999")) {
        try {
            Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/pins/validate" -Headers $headers -Method Post -Body (@{
                roomId = $serverRoom.id
                deviceId = $tokens."ESP32-Server".deviceId
                pin = $badPin
            } | ConvertTo-Json) | Out-Null
        } catch {}
    }
    Write-Host "  + Simulated 2 denied PIN attempts at Server Room" -ForegroundColor DarkGreen
}

# 4. Seed Schedules
Write-Host "`n[3/6] Seeding Automation Schedules..." -ForegroundColor Yellow
$existingScheds = @()
try { $existingScheds = Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/schedules" -Headers $headers -Method Get } catch {}
if ($existingScheds.Count -eq 0) {
    $scheds = @(
        @{ name = "Bat den dau gio sang"; targetZoneType = "STANDARD_OFFICE"; cronHhmm = "08:00"; commandMethod = "setLight"; commandParams = @{ state = $true; brightness = 85 }; enabled = $true },
        @{ name = "Tat den cuoi ngay (tiet kiem)"; targetZoneType = "STANDARD_OFFICE"; cronHhmm = "18:30"; commandMethod = "setLight"; commandParams = @{ state = $false }; enabled = $true },
        @{ name = "Khoa cua tu dong ban dem"; targetZoneType = "ALL"; cronHhmm = "20:00"; commandMethod = "setDoorLock"; commandParams = @{ locked = $true }; enabled = $true }
    )
    foreach ($s in $scheds) {
        try {
            Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/schedules" -Headers $headers -Method Post -Body ($s | ConvertTo-Json -Depth 4) | Out-Null
            Write-Host "  + Schedule: $($s.name)" -ForegroundColor DarkGreen
        } catch {}
    }
} else {
    Write-Host "  = Already has $($existingScheds.Count) schedules." -ForegroundColor Gray
}

# 5. Seed Meeting Room Bookings & Hot-Desks
Write-Host "`n[4/6] Seeding Meeting Bookings & Hot-Desks..." -ForegroundColor Yellow
$existingBookings = @()
try { $existingBookings = Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/bookings" -Headers $headers -Method Get } catch {}
$meetingRoom = $roomByName["Room-2-Meeting"]
$privateRoom = $roomByName["Room-7-Private"]
if ($existingBookings.Count -eq 0 -and $meetingRoom) {
    $bList = @(
        @{ roomId = $meetingRoom.id; title = "Hop Sprint Planning Q4"; startTime = [DateTimeOffset]::UtcNow.AddHours(1).ToString("o"); endTime = [DateTimeOffset]::UtcNow.AddHours(2).ToString("o") },
        @{ roomId = $meetingRoom.id; title = "Demo Khach hang Smart Building"; startTime = [DateTimeOffset]::UtcNow.AddHours(3).ToString("o"); endTime = [DateTimeOffset]::UtcNow.AddHours(4).ToString("o") }
    )
    if ($privateRoom) {
        $bList += @{ roomId = $privateRoom.id; title = "Phong van ung vien Backend"; startTime = [DateTimeOffset]::UtcNow.AddHours(2).ToString("o"); endTime = [DateTimeOffset]::UtcNow.AddHours(3).ToString("o") }
    }
    foreach ($b in $bList) {
        try {
            Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/bookings" -Headers $headers -Method Post -Body ($b | ConvertTo-Json) | Out-Null
            Write-Host "  + Booking: $($b.title)" -ForegroundColor DarkGreen
        } catch {}
    }
}
foreach ($seat in @("A01", "A02", "A04", "A07", "B02", "B05")) {
    try {
        Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/hot-desks/$seat/reserve" -Headers $headers -Method Post -Body '{"hours":4}' | Out-Null
    } catch {}
}
Write-Host "  + Reserved 6 sample Hot-Desks (A01, A02, A04, A07, B02, B05)" -ForegroundColor DarkGreen

# 6. Seed Control Audit Logs
Write-Host "`n[5/6] Seeding Control Audit Logs..." -ForegroundColor Yellow
if ($meetingRoom) {
    try { Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/rooms/$($meetingRoom.id)/control" -Headers $headers -Method Post -Body '{"method":"setLight","params":{"state":true,"brightness":80}}' | Out-Null } catch {}
    try { Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/rooms/$($meetingRoom.id)/control" -Headers $headers -Method Post -Body '{"method":"setScene","params":{"scene":"PRESENTATION"}}' | Out-Null } catch {}
}
if ($receptionRoom) {
    try { Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/rooms/$($receptionRoom.id)/control" -Headers $headers -Method Post -Body '{"method":"setFan","params":{"state":true}}' | Out-Null } catch {}
}
Write-Host "  + Logged 3 control audit events" -ForegroundColor DarkGreen

Write-Host "`n[6/6] Done! All demo reports, attendance, bookings, schedules & telemetry are populated." -ForegroundColor Cyan
