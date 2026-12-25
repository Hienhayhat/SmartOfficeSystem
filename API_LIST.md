# HMN Smart Office — Frontend API Reference

> **Generated:** 2026-12-17  
> **Backend:** ThingsBoard (`4.4.1-SNAPSHOT`) + Smart Office Extensions (`/api/smart-office/v1`)

---

## 1. Base URLs

| Protocol | URL |
|---|---|
| **HTTPS REST Base URL** | `https://trails-uniform-turner-bridal.trycloudflare.com` |
| **WebSocket Telemetry URL** | `wss://trails-uniform-turner-bridal.trycloudflare.com/api/ws/plugins/telemetry` |
| **Local Fallback** | `http://localhost:8080` |

> **Authentication Header (all protected endpoints):**
> ```http
> X-Authorization: Bearer <JWT_TOKEN>
> Content-Type: application/json
> ```

---

## 2. Auth & User

| Method | Path | Auth / Headers | Sample Request JSON Body | Purpose |
|---|---|---|---|---|
| `POST` | `/api/auth/login` | Public (`Content-Type: application/json`) | `{"username":"tenant@thingsboard.org","password":"tenant"}` | Authenticate and obtain `token` (JWT) + `refreshToken`. |
| `POST` | `/api/auth/token` | Public (`Content-Type: application/json`) | `{"refreshToken":"<REFRESH_TOKEN>"}` | Refresh an expired JWT access token. |
| `GET` | `/api/auth/user` | `X-Authorization: Bearer <JWT>` | — | Get the currently logged-in user profile and authority. |

---

## 3. Rooms (Assets), Devices & Telemetry

| Method | Path | Auth / Headers | Sample Request JSON Body | Purpose |
|---|---|---|---|---|
| `GET` | `/api/tenant/assets?pageSize=20&page=0` | `TENANT_ADMIN` (`Bearer <JWT>`) | — | List all Room/Floor/Building Assets (`Room-1-Reception` .. `Room-8-Pantry`). |
| `GET` | `/api/tenant/devices?pageSize=20&page=0` | `TENANT_ADMIN` (`Bearer <JWT>`) | — | List all Smart Office ESP32 Devices (`ESP32-Reception` .. `ESP32-Pantry`). |
| `POST` | `/api/device` | `TENANT_ADMIN` (`Bearer <JWT>`) | `{"name":"ESP32-NewRoom","type":"SmartOfficeESP32","label":"New Room"}` | Create or update a device entity. |
| `GET` | `/api/device/{deviceId}/credentials` | `TENANT_ADMIN` (`Bearer <JWT>`) | — | Retrieve the device's MQTT `credentialsId` (Access Token). |
| `GET` | `/api/plugins/telemetry/DEVICE/{deviceId}/values/timeseries?keys=temp,hum,lux,gas,pir,light_pwm_pct,fan_on,door_locked&startTs=0&endTs=9999999999999` | `TENANT_ADMIN` / `CUSTOMER_USER` (`Bearer <JWT>`) | — | Fetch latest or historical time-series telemetry for a room device. |
| `POST` | `/api/plugins/telemetry/DEVICE/{deviceId}/attributes/SERVER_SCOPE` | `TENANT_ADMIN` (`Bearer <JWT>`) | `{"critical_zone_247":true,"temp_threshold":24.0}` | Set server-scope attributes on a device (e.g., Server Room 24/7 threshold). |

---

## 4. Device Control (ThingsBoard RPC)

| Method | Path | Auth / Headers | Sample Request JSON Body | Purpose |
|---|---|---|---|---|
| `POST` | `/api/rpc/oneway/{deviceId}` | `TENANT_ADMIN` / `CUSTOMER_USER` (`Bearer <JWT>`) | `{"method":"setLight","params":{"state":true,"brightness":80}}` | Fire-and-forget light control (`state`, optional `brightness` 0–100%). |
| `POST` | `/api/rpc/oneway/{deviceId}` | `TENANT_ADMIN` / `CUSTOMER_USER` (`Bearer <JWT>`) | `{"method":"setFan","params":{"state":true}}` | Fire-and-forget fan/AC control. |
| `POST` | `/api/rpc/twoway/{deviceId}` | `TENANT_ADMIN` / `CUSTOMER_USER` (`Bearer <JWT>`) | `{"method":"setScene","params":{"scene":"PRESENTATION"}}` | Switch room scene (`NORMAL`, `PRESENTATION`, `PRIVACY`) and wait for device ACK. |
| `POST` | `/api/rpc/twoway/{deviceId}` | `TENANT_ADMIN` (`Bearer <JWT>`) | `{"method":"emergencyUnlock","params":{"active":true}}` | Trigger fail-safe emergency door unlock + buzzer alarm on the ESP32. |

---

## 5. Smart Office Custom APIs (`/api/smart-office/v1/*`)

> Implemented in `SmartOfficeController.java` (`org.thingsboard.server.controller.smartoffice`).

### Floorplan, Room Control & Emergency
| Method | Path | Auth / Role | Sample Request JSON Body | Purpose |
|---|---|---|---|---|
| `GET` | `/api/smart-office/v1/floorplan` | `TENANT_ADMIN`, `CUSTOMER_USER` | — | Get Building → Floor → 8 Rooms tree with live attributes & device status. |
| `POST` | `/api/smart-office/v1/rooms/{roomId}/control` | `IT_ADMIN`, `DIRECTOR` (own room), `HR_RECEPTIONIST` (common) | `{"method":"setLight","params":{"state":true}}` | Role-checked room device control (`setLight`, `setFan`, `setDoorLock`) with audit logging. |
| `PUT` | `/api/smart-office/v1/rooms/{roomId}/manual-override` | Role-checked per room | `{"enabled":true,"durationMinutes":60}` | Pause automation rules on a room for 1–240 minutes. |
| `POST` | `/api/smart-office/v1/emergency/unlock-all` | `IT_ADMIN` | — | Broadcast `FAIL_SAFE_EMERGENCY` unlock to all room doors. |

### PIN Access Control & Logs
| Method | Path | Auth / Role | Sample Request JSON Body | Purpose |
|---|---|---|---|---|
| `GET` | `/api/smart-office/v1/pins` | `IT_ADMIN` | — | List all permanent and guest PIN records (hashed, returns `pinLast2`). |
| `POST` | `/api/smart-office/v1/pins` | `IT_ADMIN` | `{"pin":"482190","label":"Nguyen Van A","accessLevel":1,"roomId":null}` | Create a 3-tier permanent PIN (`accessLevel`: `1`=Staff, `2`=HR/Manager, `3`=IT Admin). |
| `DELETE` | `/api/smart-office/v1/pins/{pinId}` | `IT_ADMIN` | — | Revoke a permanent PIN. |
| `POST` | `/api/smart-office/v1/pins/guest` | `IT_ADMIN`, `HR_RECEPTIONIST` | `{"pin":"991122","label":"Guest Meeting","roomId":"<ROOM_UUID>","expiresAt":"2026-12-17T18:00:00Z","maxUses":2}` | Issue a time-limited temporary guest PIN. |
| `DELETE` | `/api/smart-office/v1/pins/guest/{pinId}` | `IT_ADMIN`, `HR_RECEPTIONIST` | — | Revoke a guest PIN. |
| `GET` | `/api/smart-office/v1/pins/logs?page=0&size=50` | `IT_ADMIN`, `DIRECTOR`, `HR_RECEPTIONIST` | — | Paginated Keypad PIN check-in / access audit logs (filterable by `roomId`). |
| `POST` | `/api/smart-office/v1/pins/validate` | `IT_ADMIN` | `{"roomId":"<ROOM_UUID>","deviceId":"<DEV_UUID>","pin":"482190"}` | Validate a keypad PIN against RBAC level and room rules. |

### Schedules, Power Reports & Audit Logs
| Method | Path | Auth / Role | Sample Request JSON Body | Purpose |
|---|---|---|---|---|
| `GET` | `/api/smart-office/v1/schedules` | `IT_ADMIN`, `DIRECTOR`, `HR_RECEPTIONIST` | — | List office automation schedules (08:00 on / 18:00 off). |
| `POST` | `/api/smart-office/v1/schedules` | `IT_ADMIN`, `HR_RECEPTIONIST` | `{"name":"Morning On","targetZoneType":"COMMON","cronHhmm":"08:00","commandMethod":"setLight","commandParams":{"state":true},"enabled":true}` | Create a daily HH:mm schedule. |
| `PUT` | `/api/smart-office/v1/schedules/{scheduleId}` | `IT_ADMIN`, `HR_RECEPTIONIST` | Same as `POST /schedules` | Update an existing schedule. |
| `DELETE` | `/api/smart-office/v1/schedules/{scheduleId}` | `IT_ADMIN`, `HR_RECEPTIONIST` | — | Delete a schedule. |
| `GET` | `/api/smart-office/v1/reports/power-consumption?startTs=<MS>&endTs=<MS>` | `IT_ADMIN`, `DIRECTOR` | — | Get estimated kWh & light/fan runtime hours per room. |
| `GET` | `/api/smart-office/v1/reports/export?startTs=<MS>&endTs=<MS>` | `IT_ADMIN`, `DIRECTOR` | — | Download power consumption report as CSV (`smart-office-power-report.csv`). |
| `GET` | `/api/smart-office/v1/audit-logs/controls?page=0&size=50` | `IT_ADMIN`, `DIRECTOR`, `HR_RECEPTIONIST` | — | Paginated device control audit trail (who/rule toggled what and when). |

---

## 6. Alarms

| Method | Path | Auth / Headers | Sample Request JSON Body | Purpose |
|---|---|---|---|---|
| `GET` | `/api/alarms?pageSize=20&page=0&statusList=ACTIVE` | `TENANT_ADMIN`, `CUSTOMER_USER` (`Bearer <JWT>`) | — | List active fire, gas, high-temperature, or unauthorized-access alarms. |
