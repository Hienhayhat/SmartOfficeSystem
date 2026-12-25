# HMN Smart Office — Mock Accounts

> Seeded by `D:\Thingsboard\wokwi\scripts\seed_users.ps1` against `http://localhost:8080`.  
> All accounts are pre-activated and ready for immediate login via `POST /api/auth/login`.

| Email | Password | Smart Office Role | ThingsBoard Authority | Access Scope |
|---|---|---|---|---|
| `tenant@thingsboard.org` | `tenant` | `IT_ADMIN` | `TENANT_ADMIN` | Default Tenant Admin (Full control) |
| `admin2@smartoffice.local` | `Admin@123` | `IT_ADMIN` | `TENANT_ADMIN` | Additional IT Admin (Full control) |
| `director@smartoffice.local` | `Director@123` | `DIRECTOR` | `CUSTOMER_USER` | Director Office control, reports, audit logs |
| `hr@smartoffice.local` | `Hr@123456` | `HR_RECEPTION` | `CUSTOMER_USER` | Guest PINs, common zones, schedules, check-in logs |
| `employee1@smartoffice.local` | `Emp@123456` | `EMPLOYEE` | `CUSTOMER_USER` | Room telemetry view, bookings, own check-ins |
| `employee2@smartoffice.local` | `Emp@123456` | `EMPLOYEE` | `CUSTOMER_USER` | Room telemetry view, bookings, own check-ins |
