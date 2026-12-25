# Smart Office IoT — Data, Database & API Contracts

> Tài liệu đặc tả chuẩn giao tiếp (MQTT JSON), thiết kế lưu trữ (Attributes & PostgreSQL), và hợp đồng REST/WebSocket API theo ma trận RBAC 4 vai trò cho hệ thống **Smart Office IoT** trên nền tảng ThingsBoard (`D:\Thingsboard\thingsboard`).  
> Đối chiếu kiến trúc nền tại [architecture-map.md](file:///d:/Thingsboard/docs/architecture-map.md) và quy tắc phạm vi tại [smart-office.md](file:///d:/Thingsboard/.agent/rules/smart-office.md).

---

## 1. Cấu trúc JSON Telemetry, Attributes & Two-Way RPC cho ESP32 (Wokwi)

Mỗi phòng (Room) có 1 node ESP32 giao tiếp qua MQTT (`MqttTopics`, port `1883` hoặc `8883` TLS), xác thực bằng `ACCESS_TOKEN` hoặc X.509.

### 1.1 Telemetry (`PUB v1/devices/me/telemetry`)
ESP32 gửi định kỳ (ví dụ mỗi `2000–5000 ms`) hoặc ngay khi `pir` / `gas_ppm` thay đổi đột biến. Có thể bọc `{ "ts": <epoch_ms>, "values": { ... } }` hoặc gửi object phẳng để `JsonMqttAdaptor` chuyển thành `PostTelemetryMsg`.

```json
{
  "temperature": 26.4,
  "humidity": 58.2,
  "light_level": 420,
  "gas_ppm": 185,
  "pir": 1
}
```

| Key | Kiểu dữ liệu | Nguồn phần cứng | Đơn vị / Giá trị | Ghi chú xử lý tại Rule Engine |
|---|---|---|---|---|
| `temperature` | `double` | DHT22 | °C | Phòng thường: `> 30.0` bật quạt; `critical_zone_247`: `> 24.0` bật cảnh báo ngay; ngưỡng nguy hiểm: kích hoạt `CRITICAL` Alarm + fail-safe unlock. |
| `humidity` | `double` | DHT22 | `%RH` (`0.0–100.0`) | Lưu time-series hiển thị biểu đồ lịch sử. |
| `light_level` | `integer` / `double` | LDR | Lux hoặc giá trị ADC (`0–4095`) | Kết hợp `pir == 1` và ngưỡng tối để bật đèn (Green LED). |
| `gas_ppm` | `integer` / `double` | MQ2 | ppm hoặc ADC (`0–4095`) | Vượt ngưỡng khói/gas -> `CRITICAL` Alarm + broadcast RPC mở khóa toàn bộ cửa. |
| `pir` | `integer` | PIR Motion | `0` (Vacant) \| `1` (Occupied) | `0` liên tục 10 phút -> tắt thiết bị phòng (trừ `manual_override` hoặc `critical_zone_247`). |

### 1.2 Attributes (`v1/devices/me/attributes`)

#### A. Client Attributes (`PUB v1/devices/me/attributes` — `CLIENT_SCOPE`)
ESP32 báo cáo trạng thái chấp hành hiện tại sau khi khởi động hoặc sau khi thực thi RPC / Keypad:

```json
{
  "door_locked": true,
  "door_lock_reason": "NORMAL",
  "light_on": true,
  "fan_on": false,
  "lcd_lines": [
    "Room 201 - Meeting",
    "T:26.4C H:58% PIR:1",
    "Light:ON  Fan:OFF",
    "Door: LOCKED"
  ],
  "last_pin_attempt": {
    "ts": 1796041200000,
    "granted": true,
    "access_level": 1,
    "pin_last4": "4821",
    "reason": "OK"
  },
  "fw_version": "1.0.0-wokwi"
}
```

#### B. Shared Attributes (`SUB v1/devices/me/attributes` — `SHARED_SCOPE`)
Server đẩy xuống ESP32 qua `DefaultTelemetrySubscriptionService` -> `DeviceActorMessageProcessor` -> `MqttTransportHandler.onAttributeUpdate`:

```json
{
  "manual_override": false,
  "manual_override_until": 0,
  "critical_zone_247": false,
  "temp_threshold": 30.0,
  "light_threshold": 300,
  "gas_threshold": 600,
  "inactivity_timeout_sec": 600
}
```

#### C. Server Attributes (`SERVER_SCOPE` — chỉ lưu trên Server)
- Trên **Device**: `active` (`boolean`, built-in của `DeviceStateService`), `inactivityTimeout` (`long`, ms), `power_rating_light_w` (`double`), `power_rating_fan_w` (`double`) dùng để tính `kWh` ước tính.
- Trên **Asset (Room)**: `room_code` (`string`), `floor_number` (`integer`), `zone_type` (`"COMMON" | "OFFICE" | "DIRECTOR_OFFICE" | "SERVER_ROOM"`), `critical_zone_247` (`boolean`), `manual_override` (`boolean`), `manual_override_until` (`long`).

### 1.3 Two-Way RPC (`v1/devices/me/rpc/*`)

#### A. Server-Side RPC (`SUB v1/devices/me/rpc/request/+`, reply `PUB v1/devices/me/rpc/response/{requestId}`)
Platform / Rule Engine / Desktop App gửi xuống ESP32:

| `method` | `params` (Request JSON) | Response JSON | Mô tả |
|---|---|---|---|
| `setLight` | `{"state": true, "source": "USER\|RULE\|SCHEDULE"}` | `{"light_on": true, "ok": true}` | Bật/tắt đèn (Green LED). |
| `setFan` | `{"state": true, "source": "USER\|RULE\|SCHEDULE"}` | `{"fan_on": true, "ok": true}` | Bật/tắt quạt/AC (Yellow/Red LED). |
| `setDoorLock` | `{"locked": false, "reason": "PIN_GRANTED\|MANUAL\|FAIL_SAFE_EMERGENCY", "autoLockSec": 5}` | `{"door_locked": false, "ok": true}` | Điều khiển Servo khóa/mở cửa; `FAIL_SAFE_EMERGENCY` không tự khóa lại cho tới khi clear alarm. |
| `updateLcd` | `{"lines": ["ALERT: GAS!", "EVACUATE NOW", "Doors: UNLOCKED", ""]}` | `{"ok": true}` | Cập nhật nội dung màn hình LCD 20x4. |
| `getStatus` | `{}` | `{"light_on": true, "fan_on": false, "door_locked": true}` | Đồng bộ tức thì trạng thái thiết bị. |

#### B. Client-Side RPC (`PUB v1/devices/me/rpc/request/{requestId}`, reply `SUB v1/devices/me/rpc/response/+`)
ESP32 gửi lên Server khi người dùng nhập mã trên Keypad 4x4 (không lưu danh sách PIN thô trên ESP32):

- **Request (`method: "validatePin"`):**
```json
{
  "method": "validatePin",
  "params": {
    "pin": "482190",
    "roomCode": "SRV-01",
    "ts": 1796041200000
  }
}
```
- **Response (Server trả về qua `TbSendRPCReplyNode`):**
```json
{
  "granted": true,
  "accessLevel": 3,
  "pinType": "PERMANENT",
  "lcdLine3": "ACCESS GRANTED",
  "lcdLine4": "Welcome IT Admin",
  "unlockSec": 5
}
```
> Nếu `granted == false`, Rule Engine đồng thời tạo Alarm/sự kiện `"ACCESS DENIED"` và ghi bảng `smart_office_pin_access_log`.

---

## 2. Thiết kế lưu trữ: PIN 3 cấp, PIN khách tạm thời, `manual_override` & `critical_zone_247`

Áp dụng nguyên tắc từ `@database-design`:
1. **`manual_override` & `critical_zone_247` -> Lưu bằng ThingsBoard `SERVER_SCOPE` / `SHARED_SCOPE` Attributes (`attribute_kv`)**
   - Đây là cấu hình trạng thái gắn 1-1 với `Asset` (Room) / `Device`, cần truy xuất cực nhanh trong `RuleChainActor` / `RuleNode` thông qua `AttributesService` (`CachedAttributesService` có Caffeine/Redis cache) mà không cần join SQL mới.
   - Quy ước:
     - `critical_zone_247` (`boolean`): gắn trên cả Room `Asset` (`SERVER_SCOPE`) và ESP32 `Device` (`SERVER_SCOPE` + `SHARED_SCOPE`). Rule Engine kiểm tra thuộc tính này để miễn trừ tắt tự động sau 10 phút `PIR == 0` và lịch `18:00`, đồng thời áp dụng ngưỡng `temperature > 24.0`.
     - `manual_override` (`boolean`) + `manual_override_until` (`long` epoch ms, mặc định `now + 1h..2h`): khi người dùng bật override từ Desktop App, backend cập nhật `SERVER_SCOPE` và `SHARED_SCOPE`. Rule Engine kiểm tra `manual_override == true && now < manual_override_until`; nếu quá hạn thì tự reset `manual_override = false`.
2. **Mã PIN 3 cấp & PIN khách tạm thời có hạn dùng -> Lưu bằng bảng PostgreSQL riêng**
   - **Lý do không dùng `attribute_kv`:** `attribute_kv` không hỗ trợ hash bảo mật (API `/api/plugins/telemetry/.../values/attributes` có thể đọc trực tiếp giá trị attribute), không hỗ trợ ràng buộc toàn vẹn `expires_at`, `max_uses`, `access_level`, hay index truy vấn theo phòng và thời hạn.

### 2.1 Schema PostgreSQL mở rộng (`smart_office_pin_code` & `smart_office_pin_access_log`)

```sql
-- 1. Bảng lưu mã PIN nhân sự (3 cấp) & mã PIN khách tạm thời
CREATE TABLE IF NOT EXISTS smart_office_pin_code (
    id                  UUID PRIMARY KEY,
    tenant_id           UUID NOT NULL,
    room_id             UUID NULL,                  -- NULL = áp dụng toàn bộ phòng thuộc access_level cho phép; NOT NULL = khóa theo Asset (Room) cụ thể
    pin_hash            VARCHAR(255) NOT NULL,      -- BCrypt/HMAC-SHA256 hash của mã PIN (không lưu plaintext)
    pin_last2           VARCHAR(4) NOT NULL,        -- 2 ký tự cuối để nhận diện trên UI
    label               VARCHAR(128) NOT NULL,      -- Tên chủ sở hữu / tên khách
    pin_type            VARCHAR(16) NOT NULL,       -- 'PERMANENT' | 'GUEST_TEMP'
    access_level        SMALLINT NOT NULL,          -- 0=Guest, 1=Staff, 2=HR/Manager, 3=IT Admin (Server Room)
    owner_user_id       UUID NULL,                  -- FK logic tới tb_user.id (nếu là nhân viên)
    created_by_user_id  UUID NOT NULL,              -- Người tạo (IT Admin hoặc HR/Lễ tân)
    valid_from          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at          TIMESTAMPTZ NULL,           -- Bắt buộc NOT NULL khi pin_type = 'GUEST_TEMP'
    max_uses            INTEGER NULL,               -- Giới hạn số lần dùng cho khách (NULL = không giới hạn)
    used_count          INTEGER NOT NULL DEFAULT 0,
    revoked             BOOLEAN NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_pin_type CHECK (pin_type IN ('PERMANENT', 'GUEST_TEMP')),
    CONSTRAINT chk_access_level CHECK (access_level BETWEEN 0 AND 3),
    CONSTRAINT chk_guest_expiry CHECK (pin_type <> 'GUEST_TEMP' OR expires_at IS NOT NULL)
);

-- Index phục vụ tra cứu PIN hợp lệ theo tenant/room khi Keypad gửi RPC validatePin
CREATE INDEX IF NOT EXISTS idx_pin_code_lookup
    ON smart_office_pin_code (tenant_id, room_id, revoked, expires_at)
    WHERE revoked = FALSE;

CREATE INDEX IF NOT EXISTS idx_pin_code_owner
    ON smart_office_pin_code (tenant_id, owner_user_id);

-- 2. Bảng Audit Log truy cập cửa bằng Keypad 4x4
CREATE TABLE IF NOT EXISTS smart_office_pin_access_log (
    id                  UUID PRIMARY KEY,
    tenant_id           UUID NOT NULL,
    room_id             UUID NOT NULL,              -- Asset ID (Room)
    device_id           UUID NOT NULL,              -- Device ID (ESP32)
    pin_id              UUID NULL REFERENCES smart_office_pin_code(id) ON DELETE SET NULL,
    access_level        SMALLINT NULL,
    granted             BOOLEAN NOT NULL,
    reason              VARCHAR(64) NOT NULL,       -- 'OK' | 'INVALID_PIN' | 'EXPIRED' | 'INSUFFICIENT_LEVEL' | 'REVOKED' | 'MAX_USES_REACHED'
    attempted_at        TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_pin_access_log_room_time
    ON smart_office_pin_access_log (tenant_id, room_id, attempted_at DESC);
```

### 2.2 Bảng Audit Log điều khiển thiết bị (`smart_office_control_audit_log`)
Phục vụ yêu cầu #9 (ghi nhận **ai** hoặc **automation rule** nào đã bật/tắt thiết bị nào và khi nào):

```sql
CREATE TABLE IF NOT EXISTS smart_office_control_audit_log (
    id                  UUID PRIMARY KEY,
    tenant_id           UUID NOT NULL,
    room_id             UUID NOT NULL,
    device_id           UUID NOT NULL,
    actor_type          VARCHAR(16) NOT NULL,       -- 'USER' | 'RULE_ENGINE' | 'SCHEDULE' | 'EMERGENCY'
    actor_user_id       UUID NULL,                  -- NULL nếu do Rule Engine / Schedule
    actor_name          VARCHAR(128) NOT NULL,      -- Email user hoặc tên Rule Node / Schedule
    command_method      VARCHAR(32) NOT NULL,       -- 'setLight' | 'setFan' | 'setDoorLock' | 'setManualOverride'
    command_params      JSONB NOT NULL,             -- Payload lệnh đã gửi
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_control_audit_tenant_time
    ON smart_office_control_audit_log (tenant_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_control_audit_room_time
    ON smart_office_control_audit_log (tenant_id, room_id, created_at DESC);
```

---

## 3. REST API & WebSocket Endpoints cho Desktop App (RBAC 4 vai trò)

Áp dụng `@api-design-principles`:
- **Xác thực:** JWT Bearer token qua header `X-Authorization: Bearer <token>` hoặc `Authorization: Bearer <token>` (xử lý bởi `JwtTokenAuthenticationProcessingFilter`).
- **4 Vai trò Smart Office (ánh xạ trên `Authority` + `Role` / `UserGroup` trong ThingsBoard):**
  1. **IT Admin (`IT_ADMIN`)**: Toàn quyền hệ thống (`Asset`, `Device`, `RuleChain`, `Schedule`, `PIN` 3 cấp + khách, `Server Room`, điều khiển mọi thiết bị).
  2. **Director / Giám đốc (`DIRECTOR`)**: Chỉ xem (`READ`) telemetry, floorplan, alarms, audit logs, reports; chỉ được điều khiển thiết bị trong **Director's Office** (`zone_type = DIRECTOR_OFFICE`).
  3. **HR / Receptionist (`HR_RECEPTIONIST`)**: Xem telemetry/status; tạo/thu hồi **Guest PIN** tạm thời (`pin_type = GUEST_TEMP`); điều khiển thiết bị **khu vực chung** (`zone_type = COMMON`) và quản lý **lịch giờ làm việc** (`08:00–18:00`).
  4. **Employee / Nhân viên (`EMPLOYEE`)**: Xem trạng thái môi trường & occupancy các phòng, nhận push alerts khẩn cấp qua WebSocket; không có quyền điều khiển thiết bị, không quản trị PIN/Rule/Schedule.

### 3.1 Built-in ThingsBoard Endpoints được tái sử dụng

| Nhóm | Method & Endpoint | Controller gốc | IT Admin | Director | HR / Lễ tân | Employee |
|---|---|---|---|---|---|---|---|
| **Auth** | `POST /api/auth/login`, `POST /api/auth/token`, `POST /api/auth/logout`, `GET /api/auth/user` | `ThingsboardSecurityConfiguration` / `AuthController` | Yes | Yes | Yes | Yes |
| **Building/Floor/Room** | `GET /api/asset/{assetId}`, `GET /api/relations/from/{fromType}/{fromId}` | `AssetController`, `EntityRelationController` | Full CRUD | Read | Read | Read |
| **Devices** | `GET /api/device/{deviceId}`, `GET /api/tenant/devices` | `DeviceController` | Full CRUD | Read | Read | Read (status) |
| **Telemetry & Attrs** | `GET /api/plugins/telemetry/{entityType}/{entityId}/values/timeseries`, `.../values/attributes/{scope}` | `TelemetryController` | Read/Write | Read | Read | Read |
| **Alarms** | `GET /api/v2/alarms`, `POST /api/alarm/{alarmId}/ack`, `POST /api/alarm/{alarmId}/clear` | `AlarmController` | Read/Ack/Clear | Read | Read | Read (Alerts) |
| **Rule Chains** | `GET/POST /api/ruleChain*` | `RuleChainController` | Full CRUD | No | No | No |

### 3.2 Custom Smart Office REST Endpoints (`/api/smart-office/v1/...`)

| Nhóm | Method & Endpoint | Mô tả nghiệp vụ | IT Admin | Director | HR / Lễ tân | Employee |
|---|---|---|---|---|---|---|---|
| **Floorplan** | `GET /api/smart-office/v1/floorplan` | Trả về cây `Building -> Floor -> Room -> Device` kèm `zone_type`, `critical_zone_247`, trạng thái `active` | Yes | Yes | Yes | Yes |
| **Room Control** | `POST /api/smart-office/v1/rooms/{roomId}/control` | Bật/tắt đèn (`setLight`), quạt (`setFan`), khóa cửa (`setDoorLock`) & ghi `smart_office_control_audit_log` | All rooms | Chỉ `DIRECTOR_OFFICE` | Chỉ `COMMON` | No (`403`) |
| **Manual Override** | `PUT /api/smart-office/v1/rooms/{roomId}/manual-override` | Bật/tắt `manual_override` (`durationMinutes`: 60–120) | All rooms | Chỉ `DIRECTOR_OFFICE` | Chỉ `COMMON` | No (`403`) |
| **Emergency** | `POST /api/smart-office/v1/emergency/unlock-all` | Broadcast RPC mở khóa toàn bộ Servo khi khẩn cấp | Yes | No (`403`) | No (`403`) | No (`403`) |
| **PIN (3 cấp)** | `GET /api/smart-office/v1/pins`, `POST /api/smart-office/v1/pins`, `DELETE /api/smart-office/v1/pins/{pinId}` | Quản lý PIN nhân sự Level 1–3 (`PERMANENT`) | Yes | No (`403`) | No (`403`) | No (`403`) |
| **Guest PIN** | `POST /api/smart-office/v1/pins/guest`, `DELETE /api/smart-office/v1/pins/guest/{pinId}` | Tạo/thu hồi PIN khách tạm thời có `expiresAt`, `maxUses` | Yes | No (`403`) | Yes | No (`403`) |
| **PIN Logs** | `GET /api/smart-office/v1/pins/logs` | Tra cứu lịch sử quẹt PIN & cảnh báo `ACCESS DENIED` | Yes | Yes (Read) | Yes (Read) | No (`403`) |
| **Schedules** | `GET/POST/PUT/DELETE /api/smart-office/v1/schedules` | Quản lý lịch bật/tắt giờ làm việc (`08:00` / `18:00`, miễn trừ `critical_zone_247`) | Yes | Read only | Yes | No (`403`) |
| **Reports & Audit** | `GET /api/smart-office/v1/reports/power-consumption` | Tính toán tiêu thụ điện ước tính (`kWh`) theo phòng/thời gian | Yes | Yes | No (`403`) | No (`403`) |
| **Export** | `GET /api/smart-office/v1/reports/export?format=csv\|xlsx` | Xuất báo cáo CSV/Excel telemetry & công suất | Yes | Yes | No (`403`) | No (`403`) |
| **Control Audit** | `GET /api/smart-office/v1/audit-logs/controls` | Truy vấn `smart_office_control_audit_log` (ai/rule nào điều khiển) | Yes | Yes | Read (`COMMON`) | No (`403`) |

> **Chuẩn lỗi REST:** Trả về JSON thống nhất `{ "status": 403, "message": "Forbidden: Director can only control DIRECTOR_OFFICE", "errorCode": 20, "timestamp": ... }` (tương thích `ThingsboardErrorResponse`).

### 3.3 WebSocket Endpoints cho Desktop App (`/api/ws/plugins/telemetry`)

Desktop App kết nối tới `wss://<host>/api/ws/plugins/telemetry?token=<JWT>` (xử lý bởi `WebSocketConfiguration` -> `TbWebSocketHandler` -> `DefaultWebSocketService`):

1. **Subscribe Telemetry & Occupancy real-time (`tsSubCmds`):**
   ```json
   {
     "tsSubCmds": [
       { "entityType": "DEVICE", "entityId": "<esp32DeviceId>", "scope": "LATEST_TELEMETRY", "cmdId": 1 }
     ]
   }
   ```
   -> Nhận real-time `temperature`, `humidity`, `light_level`, `gas_ppm`, `pir`.
2. **Subscribe Trạng thái thiết bị & Online/Offline (`attrSubCmds`):**
   ```json
   {
     "attrSubCmds": [
       { "entityType": "DEVICE", "entityId": "<esp32DeviceId>", "scope": "CLIENT_SCOPE", "cmdId": 2 },
       { "entityType": "DEVICE", "entityId": "<esp32DeviceId>", "scope": "SERVER_SCOPE", "keys": "active,manual_override,manual_override_until", "cmdId": 3 }
     ]
   }
   ```
   -> Nhận real-time `door_locked`, `light_on`, `fan_on`, `active` (Online/Offline), `manual_override`.
3. **Subscribe Emergency & Security Alarms (`alarmDataCmds`):**
   ```json
   {
     "alarmDataCmds": [
       {
         "cmdId": 4,
         "query": {
           "entityFilter": { "type": "entityType", "resolveMultiple": true, "entityType": "DEVICE" },
           "pageLink": { "pageSize": 20, "page": 0, "statusList": ["ACTIVE_UNACK", "ACTIVE_ACK"] },
           "alarmFields": [
             { "type": "ALARM_FIELD", "key": "type" },
             { "type": "ALARM_FIELD", "key": "severity" },
             { "type": "ALARM_FIELD", "key": "createdTime" }
           ]
         }
       }
     ]
   }
   ```
   -> Đẩy tức thì cảnh báo `CRITICAL` (khói/gas, nhiệt độ Server Room `> 24°C`) và cảnh báo `"ACCESS DENIED"` tới toàn bộ Desktop App đang mở (kể cả vai trò `Employee` để sơ tán).
