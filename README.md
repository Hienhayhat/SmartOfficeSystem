# HMN Smart Office — Hệ thống Quản lý Văn phòng Thông minh

Hệ thống Smart Office full-stack quản lý **8 phòng làm việc**, kết nối thiết bị **ESP32 (Wokwi / MQTT)** hai chiều thời gian thực, hỗ trợ **phân quyền 4 vai trò (RBAC)**, **mã PIN cửa thông minh & chấm công**, **đặt phòng họp / Hot-Desking**, và **AI Insights** (phát hiện bất thường, dự báo điện năng, bảo trì dự đoán RUL).

---

## 1. Cấu trúc dự án

```text
SmartOfficeSystem/
├── thingsboard/                 # Headless Java Backend (REST API :8080, MQTT :1883, Rule Engine)
│   ├── application/             # Core server, SmartOfficeController, AI Insights, Workspace & PIN services
│   ├── dao/                     # JPA entities & repositories (PostgreSQL)
│   ├── rule-engine/             # Custom automation nodes (TbSmartOfficeAutomationNode)
│   └── common/                  # Shared models, MQTT/HTTP transports, queue
├── FE/frontend/                 # Web App (React 19 + Vite + TypeScript + Tailwind + Recharts)
├── wokwi/                       # Firmware ESP32 (PlatformIO) & 8 cấu hình phòng Wokwi riêng biệt
│   ├── src/main.cpp             # Non-blocking firmware (Keypad, LCD, Servo, PWM, MQ2 Fail-Safe)
│   ├── include/room_config.h    # Cờ tính năng riêng cho 8 phòng (ACTIVE_ROOM=1..8)
│   ├── room_*/                  # diagram.json & wokwi.toml cho từng phòng
│   └── scripts/                 # Scripts khởi tạo phòng, user, dữ liệu mẫu & mô phỏng MQTT
├── backend-release/
│   └── MOCK_ACCOUNTS.md         # Danh sách tài khoản mẫu 4 vai trò
├── API_LIST.md                  # Tài liệu REST API & WebSocket
└── docs/                        # Sơ đồ kiến trúc, rule chain JSON
```

---

## 2. Yêu cầu môi trường

- **Java JDK 25** & **Apache Maven 3.9+** (để build và chạy Backend)
- **PostgreSQL 15+** (local hoặc Aiven Cloud PostgreSQL)
- **Node.js 20+** & **npm** (để chạy Frontend React)
- **Python 3.10+** (để chạy script mô phỏng MQTT 8 phòng)
- *(Tùy chọn)* **VS Code + PlatformIO + Wokwi Simulator** nếu muốn chạy mạch ESP32 trực quan

---

## 3. Hướng dẫn chạy dự án từng bước

### Bước 1: Build & Chạy Backend (`:8080` & MQTT `:1883`)

#### 1.1. Build file JAR (chạy lần đầu hoặc khi sửa code Java)
> **Lưu ý:** Không truyền `-Dskip.yarn=true` khi build `application`, vì cờ đó sẽ bỏ qua bước `spring-boot:repackage`.

```powershell
cd thingsboard
mvn install -pl dao,rule-engine/rule-engine-components -DskipTests -D"license.skip=true"
mvn package -pl application -DskipTests -D"license.skip=true" -D"pkg.skip.deb=true" -D"pkg.skip.rpm=true" -D"pkg.skip.zip=true"
```

File chạy sẽ được tạo tại: `thingsboard/application/target/thingsboard-4.4.1-SNAPSHOT-boot.jar`.

#### 1.2. Chạy Backend Server (Terminal 1)
Thay thông tin kết nối PostgreSQL của bạn vào các biến môi trường dưới đây rồi chạy:

```powershell
$env:SPRING_DATASOURCE_URL="jdbc:postgresql://<DB_HOST>:<DB_PORT>/<DB_NAME>?sslmode=require"
$env:SPRING_DATASOURCE_USERNAME="<DB_USER>"
$env:SPRING_DATASOURCE_PASSWORD="<DB_PASSWORD>"
$env:SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE="10"
$env:DEFAULT_INACTIVITY_TIMEOUT="60"

java -jar thingsboard\application\target\thingsboard-4.4.1-SNAPSHOT-boot.jar
```

Chờ đến khi log hiện `Mqtt transport started!` và Tomcat khởi chạy trên cổng **`8080`**.

---

### Bước 2: Khởi tạo phòng, thiết bị, tài khoản & dữ liệu mẫu *(chỉ cần chạy 1 lần trên DB mới)*

Mở một cửa sổ PowerShell mới tại thư mục gốc dự án:

```powershell
# 1. Tạo 8 phòng (Assets) + 8 thiết bị ESP32 + xuất token ra wokwi/tokens.json
powershell -ExecutionPolicy Bypass -File wokwi\scripts\provision_thingsboard.ps1

# 2. Tạo tài khoản mẫu cho 4 vai trò (IT_ADMIN, DIRECTOR, HR_RECEPTION, EMPLOYEE)
powershell -ExecutionPolicy Bypass -File wokwi\scripts\seed_users.ps1

# 3. (Tùy chọn) Nạp dữ liệu mẫu cho Báo cáo điện năng, Chấm công, PIN logs, Lịch & Hot-Desks
powershell -ExecutionPolicy Bypass -File wokwi\scripts\seed_demo_data.ps1
```

---

### Bước 3: Chạy Frontend Web React (`:5173`) (Terminal 2)

```powershell
cd FE\frontend
npm install
npm run dev
```

Mở trình duyệt tại **`http://localhost:5173`** (Vite tự proxy `/api` sang `http://localhost:8080`).

---

### Bước 4: Bật phần cứng mô phỏng cho 8 phòng (Terminal 3)

#### Cách A — Nhanh nhất: Mô phỏng đồng thời cả 8 phòng qua MQTT (Python)
```powershell
pip install -r wokwi\scripts\requirements.txt
python wokwi\scripts\sim_secondary_rooms.py --all
```
- Cả 8 thiết bị (`ESP32-Reception` → `ESP32-Pantry`) sẽ kết nối vào `127.0.0.1:1883`, gửi telemetry mỗi 3 giây (`temp`, `hum`, `lux`, `gas`, `pir`, `light_pwm_pct`, `fan_on`, `door_locked`, `fan_runtime_sec`, `light_runtime_sec`) và phản hồi trực tiếp các lệnh RPC từ Web.
- Nếu chỉ muốn mô phỏng 4 phòng phụ (để 4 phòng chính chạy trên Wokwi), bỏ cờ `--all`:
  ```powershell
  python wokwi\scripts\sim_secondary_rooms.py
  ```

#### Cách B — Chạy mạch ESP32 trực quan trên Wokwi (VS Code)
1. Biên dịch firmware cho 8 phòng:
   ```powershell
   cd wokwi
   pio run
   ```
2. Mở file `diagram.json` của phòng muốn chạy (ví dụ `wokwi/room_server/diagram.json` hoặc `wokwi/room_meeting/diagram.json`).
3. Nhấn **`F1`** → chọn **`Wokwi: Start Simulator`**.

---

## 4. Tài khoản đăng nhập mẫu & Phân quyền 4 vai trò

Chi tiết xem tại [backend-release/MOCK_ACCOUNTS.md](backend-release/MOCK_ACCOUNTS.md):

| Vai trò | Email | Mật khẩu | Quyền hạn chính |
| :--- | :--- | :--- | :--- |
| **IT Admin** | `tenant@thingsboard.org` | `tenant` | Toàn quyền 8 phòng, Mở khóa khẩn cấp, User, PIN, Lịch, AI & Báo cáo |
| **IT Admin 2** | `admin2@smartoffice.local` | `Admin@123` | Toàn quyền IT Admin |
| **Giám đốc** | `director@smartoffice.local` | `Director@123` | Điều khiển phòng Giám đốc/Họp, AI Digest, Báo cáo điện & Nhật ký ra vào |
| **Hành chính / Lễ tân** | `hr@smartoffice.local` | `Hr@123456` | Điều khiển khu vực chung, Cấp PIN khách, Lịch tự động & Chấm công |
| **Nhân viên** | `employee1@smartoffice.local` | `Emp@123456` | Xem trạng thái phòng, Đặt phòng họp, Hot-Desk & Chấm công |

---

## 5. Tài liệu API & Khắc phục sự cố nhanh

- **Danh sách API đầy đủ:** xem [API_LIST.md](API_LIST.md).
- **Lỗi `RocksDBException: Failed to create lock file ... LOCK`:** Do đã có một tiến trình Java Backend khác đang chạy — tắt tiến trình Java cũ trước khi khởi động lại.
- **Lỗi `tokens.json not found` khi chạy simulator:** Chạy lại `wokwi\scripts\provision_thingsboard.ps1` để tự động tạo file `wokwi/tokens.json` từ Backend.
- **Muốn thiết bị chuyển trạng thái OFFLINE nhanh khi tắt mạch:** Chỉnh `$env:DEFAULT_INACTIVITY_TIMEOUT="30"` (30 giây) trước khi chạy `java -jar`.
