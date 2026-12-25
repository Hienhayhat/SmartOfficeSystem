param(
    [string]$TbUrl = "http://localhost:8080",
    [string]$AdminUser = "tenant@thingsboard.org",
    [string]$AdminPass = "tenant"
)

$ErrorActionPreference = "Stop"

Write-Host "Logging into ThingsBoard at $TbUrl as $AdminUser..." -ForegroundColor Cyan
$loginBody = @{ username = $AdminUser; password = $AdminPass } | ConvertTo-Json
$loginResp = Invoke-RestMethod -Uri "$TbUrl/api/auth/login" -Method Post -ContentType "application/json" -Body $loginBody
$headers = @{
    "X-Authorization" = "Bearer $($loginResp.token)"
    "Content-Type"    = "application/json"
}

# Fetch existing users to keep script idempotent
$existingUsers = Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/admin/users" -Headers $headers -Method Get
$existingByEmail = @{}
foreach ($u in $existingUsers) {
    $existingByEmail[$u.email.ToLower()] = $u
}

$accounts = @(
    @{ Email = "admin2@smartoffice.local";    Pass = "Admin@123";    First = "IT";       Last = "Admin 2";   Role = "IT_ADMIN" },
    @{ Email = "director@smartoffice.local";  Pass = "Director@123"; First = "Office";   Last = "Director";  Role = "DIRECTOR" },
    @{ Email = "hr@smartoffice.local";        Pass = "Hr@123456";    First = "HR";       Last = "Reception"; Role = "HR_RECEPTION" },
    @{ Email = "employee1@smartoffice.local"; Pass = "Emp@123456";   First = "Employee"; Last = "One";       Role = "EMPLOYEE" },
    @{ Email = "employee2@smartoffice.local"; Pass = "Emp@123456";   First = "Employee"; Last = "Two";       Role = "EMPLOYEE" }
)

foreach ($acc in $accounts) {
    $emailLower = $acc.Email.ToLower()
    if ($existingByEmail.ContainsKey($emailLower)) {
        $u = $existingByEmail[$emailLower]
        Write-Host ("  [EXISTS] {0,-30} | Role: {1,-12} | Authority: {2}" -f $u.email, $u.role, $u.authority) -ForegroundColor Yellow
    } else {
        $payload = @{
            email     = $acc.Email
            password  = $acc.Pass
            firstName = $acc.First
            lastName  = $acc.Last
            role      = $acc.Role
        } | ConvertTo-Json
        $created = Invoke-RestMethod -Uri "$TbUrl/api/smart-office/v1/admin/users" -Headers $headers -Method Post -Body $payload
        Write-Host ("  [CREATED] {0,-29} | Role: {1,-12} | Authority: {2} | ID: {3}" -f $created.email, $created.role, $created.authority, $created.id) -ForegroundColor Green
    }

    # Verify immediate login via POST /api/auth/login
    $verifyBody = @{ username = $acc.Email; password = $acc.Pass } | ConvertTo-Json
    $verifyResp = Invoke-RestMethod -Uri "$TbUrl/api/auth/login" -Method Post -ContentType "application/json" -Body $verifyBody
    if (-not $verifyResp.token) {
        throw "Failed to login as $($acc.Email)"
    }
    Write-Host ("    -> Login verified for {0}" -f $acc.Email) -ForegroundColor DarkGreen
}

Write-Host "`nAll Smart Office mock accounts are seeded and verified!" -ForegroundColor Cyan
