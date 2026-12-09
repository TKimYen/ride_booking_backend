# Ride Booking Microservices

Hệ thống **đặt vé xe khách v4** (giống GoBus / Uber) xây dựng theo kiến trúc **microservice** với Spring Boot 4 + Spring Cloud.

Tìm kiếm chuyến xe → xem sơ đồ ghế 2 tầng → giữ ghế 10 phút → thanh toán Stripe → đánh giá chuyến đi.

> Tài liệu này hướng dẫn **clone về và chạy được ngay** trên máy mới, không cần cài sẵn database.

---

## 1. Công nghệ

| Thành phần    | Dùng gì                                                          |
| ------------- | ---------------------------------------------------------------- |
| Ngôn ngữ      | Java 21                                                          |
| Framework     | Spring Boot **4.1.1** (Spring Framework 7)                       |
| Microservice  | Spring Cloud **2025.1.3** (Netflix Eureka, Spring Cloud Gateway) |
| Cơ sở dữ liệu | PostgreSQL **17** — 3 database tách biệt                         |
| ORM           | Spring Data JPA / Hibernate                                      |
| Bảo mật       | Spring Security + JWT (jjwt 0.12.6) + BCrypt                     |
| Thanh toán    | Stripe Checkout (stripe-java 34.0.0)                             |
| Email         | Spring Mail + Mailpit (mail catcher cho local)                   |
| API docs      | springdoc-openapi (Swagger UI)                                   |
| Tài liệu API  | 69 endpoint REST, 290 test tự động                               |
| Hạ tầng       | Docker + Docker Compose                                          |

---

## 2. Kiến trúc

```
                        ┌─────────────────┐
   Frontend  ──────────►│   api-gateway   │  :8088  ← ĐIỂM VÀO DUY NHẤT
   (React)              └────────┬────────┘
                                 │
                    ┌────────────┼─────────────┬──────────────┐
                    ▼            ▼             ▼              ▼
            ┌──────────────┐┌────────────┐┌────────────┐┌────────────┐
            │ auth-service ││user-service││booking-svc ││payment-svc │
            │    :8081     ││   :8082    ││   :8083    ││   :8084    │
            └──────┬───────┘└─────┬──────┘└─────┬──────┘└─────┬──────┘
                   │              │             │              │
            ┌──────▼──────┐┌──────▼──────┐┌─────▼──────────────▼─────┐
            │   auth_db   ││   user_db   ││        booking_db        │
            │   :5433     ││   :5434     ││         :5435           │
            └─────────────┘└─────────────┘└─────────────────────────┘

            Mọi service đăng ký vào discovery-server (Eureka) :8761
```

| Service            | Port | Database     | Vai trò                                                        |
| ------------------ | ---- | ------------ | -------------------------------------------------------------- |
| `discovery-server` | 8761 | —            | Eureka Server, service registry                                |
| `api-gateway`      | 8088 | —            | Điểm vào duy nhất, định tuyến, CORS, rate-limit IP             |
| `auth-service`     | 8081 | `auth_db`    | Đăng ký / đăng nhập / JWT / email xác minh, quản lý tài khoản  |
| `user-service`     | 8082 | `user_db`    | Hồ sơ cá nhân, danh sách user cho Admin                        |
| `booking-service`  | 8083 | `booking_db` | Catalog chuyến xe, sơ đồ ghế, đặt vé, giữ ghế, đánh giá        |
| `payment-service`  | 8084 | —            | Stripe Checkout + webhook (ghi bảng `payments` qua API nội bộ) |

**Quyết định thiết kế quan trọng:**

- `auth_db` và `user_db` **cố ý tách rời**: auth-service giữ mật khẩu, user-service giữ hồ sơ. Hai service giao tiếp qua HTTP nội bộ (`X-Internal-Key`), không join database.
- `booking-service` **cố ý dùng chung một database** cho catalog lẫn đặt vé: thuật toán giữ ghế cần khoá dòng `trip_seats` rồi ghi `bookings` trong **cùng một transaction**.
- `payment-service` **không có database riêng** — nó ghi bảng `payments` qua API nội bộ của booking-service, nhờ vậy trạng thái tiền và trạng thái ghế luôn chốt cùng nhau.

Chi tiết đầy đủ: [db.md](db.md), [API.md](API.md).

---

## 3. Yêu cầu

Chỉ cần **một** trong hai cách:

### Cách A — Docker (khuyến nghị, không cần cài Java)

- [Docker Desktop](https://docs.docker.com/desktop/install/mac-install/) (macOS / Windows) hoặc Docker Engine + plugin Compose (Linux)
- Docker Compose **v2** — kiểm tra bằng `docker compose version`
- **Dockerfile** dùng JDK 21 nên Docker sẽ tải sẵn, không cần cài gì trên máy
- Khoảng **4 GB RAM trống** cho 10 container

### Cách B — Chạy bằng Maven

- **JDK 21 trở lên** (test thành công trên JDK 21 và JDK 25)
- **Maven 3.9+**
- **Docker** vẫn cần cho 3 database PostgreSQL

---

## 4. Chạy bằng Docker (cách chính)

### Bước 1 — Clone về

```bash
git clone https://github.com/TKimYen/ride-booking-microservices.git
cd ride-booking-microservices
```


### Bước 2 — Tạo file cấu hình

```bash
cp .env.example .env
```

Mặc định `.env.example` **đã chạy được ngay** — mọi giá trị đều có sẵn cho local.
Nhưng **bắt buộc phải đổi `JWT_SECRET`** (tối thiểu 32 ký tự) để tránh trùng secret dev:

```bash
# sinh chuỗi ngẫu nhiên
openssl rand -base64 48
```

Dán kết quả vào `JWT_SECRET` trong `.env`. Tương tự, đổi `INTERNAL_API_KEY`.

### Bước 3 — Build và khởi động

```bash
docker compose up -d --build
```

Lần đầu mất **5–10 phút** (tải image, tải dependency Maven, build 6 service).

Theo dõi:

```bash
docker compose ps               # xem trạng thái
docker compose logs -f api-gateway   # theo dõi log từng service
```

Đợi tới khi các service báo `(healthy)`, khoảng 60–90 giây sau khi build xong
(các service đăng ký Eureka nên gateway cần vài chống để có đường đi tới service).

### Bước 4 — Kiểm tra đã chạy

| Kiểm tra                       | Địa chỉ                                     | Kết quả mong đợi                    |
| ------------------------------ | ------------------------------------------- | ----------------------------------- |
| Gateway                        | http://localhost:8088/api/locations         | `200` + danh sách địa điểm          |
| **Swagger UI (gộp 4 service)** | http://localhost:8088/swagger-ui/index.html | Giao diện có dropdown chọn tài liệu |
| Eureka dashboard               | http://localhost:8761                       | Thấy đủ 5 client đăng ký            |
| Mailpit (hộp thư)              | http://localhost:8025                       | Xem email xác minh / reset mật khẩu |
| Health auth-service            | http://localhost:8081/actuator/health       | `{"status":"UP"}`                   |
| Health booking-service         | http://localhost:8083/actuator/health       | `{"status":"UP"}`                   |

Chạy thử bằng `curl`:

```bash
# Đăng nhập lấy token
curl.exe -s -X POST "http://localhost:8088/api/auth/login" `
  -H "Content-Type: application/json" `
  --data-raw '{\"email\":\"admin@ridebooking.local\",\"password\":\"Admin@12345\"}'

# Gọi API có cần token
$TOKEN = (curl.exe -s -X POST "http://localhost:8088/api/auth/login" `
  -H "Content-Type: application/json" `
  --data-raw '{\"email\":\"admin@ridebooking.local\",\"password\":\"Admin@12345\"}' | ConvertFrom-Json).accessToken

$TOKEN

curl -s http://localhost:8088/api/auth/me -H "Authorization: Bearer $TOKEN"
```

### Bước 5 — Nạp dữ liệu mẫu (khuyến nghị)

Mặc định database **rỗng**, nên API tìm chuyến xe sẽ trả danh sách rỗng.
Nạp dữ liệu mẫu (20 địa điểm, 6 nhà xe, 15 tuyến, 225 chuyến, 8850 ghế):

```bash
docker compose run --rm --no-deps -e APP_SEED_ENABLED=true booking-service
```

Lệnh này dựng thêm **một instance booking-service chỉ để nạp dữ liệu**. Instance
đó vẫn tiếp tục chạy web server sau khi seed xong, nên nhấn `Ctrl+C` ngay khi thấy
dòng log `Xong seed: 225 chuyến, 8850 ghế, ...` (thao tác này cũng tự xoá container
tạm nhờ `--rm`).

Seed là **idempotent**: chạy lại không nhân đôi dữ liệu.

```bash
# Xác nhận dữ liệu đã vào
docker compose exec booking-db psql -U postgres -d booking_db \
  -c "select count(*) as trips from trips;"
```

### Bước 6 — Dừng

```bash
docker compose down       # dừng, GIỮ dữ liệu trong volume
docker compose down -v    # dừng và XOÁ sạch database (bắt đầu lại từ đầu)
```

---

## 5. Tài khoản mặc định

Khi `auth-service` khởi động lần đầu, nó **tự tạo sẵn một tài khoản admin**
(đây là đường tạo admin duy nhất khi database còn rỗng — `POST /api/admin/users`
lại chỉ nhận token `ADMIN`):

|          |                           |
| -------- | ------------------------- |
| Email    | `admin@ridebooking.local` |
| Mật khẩu | `Admin@12345`             |
| Role     | `ADMIN`                   |

Đổi được bằng `ADMIN_EMAIL` / `ADMIN_PASSWORD` / `ADMIN_NAME` trong `.env`.
**Đổi mật khẩu sau khi đã tạo thì không có tác dụng** — phải `docker compose down -v`
rồi `up` lại, hoặc đổi bằng `PUT /api/auth/password`.

Tài khoản thường: tự đăng ký qua `POST /api/auth/register` (role luôn là `USER`).

---

## 6. Chạy bằng Maven (không dựng service trong Docker)

Dùng khi bạn muốn debug service có `hot reload` trong IDE.

```bash
# 1. Chỉ bật 3 database (vẫn chạy trong Docker)
docker compose up -d auth-db user-db booking-db

# 2. Build toàn bộ
mvn clean install -DskipTests

# 3. Chạy từng service — MỘT CÁI MỘT TERMINAL, theo đúng thứ tự
java -jar discovery-server/target/discovery-server-0.0.1-SNAPSHOT.jar
java -jar api-gateway/target/api-gateway-0.0.1-SNAPSHOT.jar
java -jar auth-service/target/auth-service-0.0.1-SNAPSHOT.jar
java -jar user-service/target/user-service-0.0.1-SNAPSHOT.jar
java -jar booking-service/target/booking-service-0.0.1-SNAPSHOT.jar
java -jar payment-service/target/payment-service-0.0.1-SNAPSHOT.jar
```

Điểm khác biệt so với chạy Docker:

|               | Docker                                | Maven                                             |
| ------------- | ------------------------------------- | ------------------------------------------------- |
| `EUREKA_URL`  | `http://discovery-server:8761/eureka` | mặc định `http://localhost:8761/eureka` — đã đúng |
| `DB_HOST`     | tên container (`auth-db`)             | `localhost` — mặc định đã đúng                    |
| **`DB_PORT`** | `5432` (cổng trong network)           | phải là **5433 / 5434 / 5435**                    |
| Email         | Mailpit qua DNS                       | `MAIL_HOST=localhost`                             |
| Thanh toán    | Stripe nội bộ                         | không có mạng nội bộ → dùng API demo              |

Ba database được map ra cổng khác `5432` (5433/5434/5435) để không đụng PostgreSQL
cài sẵn trên máy. Khi chạy ngoài Docker, **3 service đã tự đúng port** trong
`application.properties`; nếu bạn đổi port trong `.env` thì phải truyền biến môi
trường tương ứng:

```bash
DB_PORT=5433 java -jar auth-service/target/auth-service-0.0.1-SNAPSHOT.jar
DB_PORT=5434 java -jar user-service/target/user-service-0.0.1-SNAPSHOT.jar
DB_PORT=5435 java -jar booking-service/target/booking-service-0.0.1-SNAPSHOT.jar
```

Nạp dữ liệu mẫu khi chạy bằng Maven:

```bash
java -jar booking-service/target/booking-service-0.0.1-SNAPSHOT.jar --app.seed.enabled=true
```

Dừng các database sau khi xong:

```bash
docker compose down
```

---

## 7. Cấu trúc thư mục

```
ride-booking-microservices/
├── pom.xml                      # Parent POM (multi-module)
├── docker-compose.yml           # Toàn bộ môi trường dev: 3 DB + 6 service + mailpit
├── Dockerfile                   # Dockerfile dùng chung, chọn module bằng --build-arg MODULE
├── .env.example                 # Mẫu cấu hình (copy thành .env)
│
├── discovery-server/            # :8761  Eureka Server
├── api-gateway/                 # :8088  Gateway + Swagger UI gộp
├── auth-service/                # :8081  Auth, JWT, email       (auth_db)
├── user-service/                # :8082  Hồ sơ cá nhân           (user_db)
├── booking-service/             # :8083  Catalog, ghế, đặt vé    (booking_db)
├── payment-service/             # :8084  Stripe Checkout
│
├── database/                    # Script SQL tạo schema (dùng cho production)
│   ├── 01_auth_db.sql
│   ├── 02_user_db.sql
│   └── 03_booking_db.sql
│
├── scripts/
│   └── e2e-auth-user.sh         # Kiểm chứng E2E 172 assertion trên stack đang chạy
│
├── API.md                       # Tài liệu API đầy đủ (endpoint, ví dụ, status code)
├── db.md                        # Thiết kế database (DBML)
└── requirement.md               # Đặc tả nghiệp vụ & danh sách page
```

---

## 8. Database

Flyway tự tạo và nâng cấp schema khi service khởi động, không cần chạy SQL bằng tay.
Migration nằm ở `src/main/resources/db/migration` của từng service; đổi schema thì thêm
file `V2__mo_ta.sql` mới, không sửa file đã chạy. Hibernate chỉ `validate`, không tự sửa bảng.

Script SQL là **idempotent** (chạy lại được), có sẵn unique email không phân biệt
hoa/thường, foreign key, CHECK constraint và index.

Truy cận database từ máy host (cần client `psql`):

```bash
psql -h localhost -p 5433 -U postgres -d auth_db      # auth_db
psql -h localhost -p 5434 -U postgres -d user_db      # user_db
psql -h localhost -p 5435 -U postgres -d booking_db   # booking_db
```

---

## 9. Chạy test

```bash
# Toàn bộ unit + integration test — KHÔNG cần Docker, DB thật dùng H2 in-memory
mvn test
```

**290 test**, tất cả xanh:

| Module           | Số test |
| ---------------- | ------- |
| discovery-server | 1       |
| api-gateway      | 16      |
| auth-service     | 118     |
| user-service     | 36      |
| booking-service  | 100     |
| payment-service  | 19      |

Test E2E trên stack đang chạy (`scripts/e2e-auth-user.sh`):

```bash
# Bộ test dùng dữ liệu một lần → cần stack SẠCH
docker compose down -v && docker compose up -d

# Script kiểm tra cả trường hợp "service phía sau chưa dựng" (mục 18),
# nên booking-service và payment-service phải TẮT
docker compose stop booking-service payment-service

./scripts/e2e-auth-user.sh

# Bật lại
docker compose start booking-service payment-service
```

Script cần có `curl`, `python3` và `docker`.

---

## 10. Cấu hình `.env`

`.env.example` có chú thích đầy đủ cho từng biến. Các biến **nên đổi khi deploy thật**:

| Biến                                                | Mặc định                                  | Ý nghĩa                                                                     |
| --------------------------------------------------- | ----------------------------------------- | --------------------------------------------------------------------------- |
| `DB_USER` / `DB_PASSWORD`                           | `postgres`                                | Tài khoản PostgreSQL cho cả 3 database                                      |
| `AUTH_DB_PORT` / `USER_DB_PORT` / `BOOKING_DB_PORT` | `5433` / `5434` / `5435`                  | Port expose ra máy host                                                     |
| **`JWT_SECRET`**                                    | _(bắt buộc đổi)_                          | ≥ 32 ký tự. `auth` / `user` / `booking` / `payment` **bắt buộc dùng chung** |
| **`INTERNAL_API_KEY`**                              | _(bắt buộc đổi)_                          | Khoá header `X-Internal-Key` giữa các service                               |
| `ADMIN_EMAIL` / `ADMIN_PASSWORD`                    | `admin@ridebooking.local` / `Admin@12345` | Tài khoản admin tạo lúc khởi động                                           |
| `APP_CORS_ALLOWED_ORIGINS`                          | `localhost:3000,localhost:5173`           | Origin được phép, phân tách dấu phẩy (không dùng `*`). CORS chỉ xử lý ở api-gateway; tên cũ `CORS_ALLOWED_ORIGINS` vẫn đọc được |
| `APP_FRONTEND_URL`                                  | `http://localhost:5173`                   | Domain frontend dựng link trong email                                       |
| `MAIL_*`                                            | Mailpit                                   | Đổi sang SMTP thật (Gmail/SES/Brevo)                                        |
| `SEAT_HOLD_MINUTES`                                 | `10`                                      | Thời gian giữ ghế (đồng hồ đếm ngược + job trả ghế)                         |
| `STRIPE_SECRET_KEY`                                 | _(rỗng)_                                  | Rỗng thì service vẫn lên nhưng API thanh toán trả `502`                     |
| `STRIPE_WEBHOOK_SECRET`                             | _(rỗng)_                                  | Bắt buộc để webhook Stripe xác thực được                                    |
| `VNPAY_TMN_CODE` / `VNPAY_HASH_SECRET`              | _(rỗng)_                                  | Rỗng thì API VNPay trả `502`, Stripe không ảnh hưởng. Xem mục "Thanh toán VNPay sandbox" |
| `GATEWAY_IP`                                        | `172.28.0.10`                             | IP tĩnh của gateway — đổi thì **phải đổi cả `AUTH_TRUSTED_PROXY_IPS`**      |
| `DOCKER_SUBNET`                                     | `172.28.0.0/24`                           | Subnet cố định cho Docker network                                           |

### Thanh toán Stripe (tuỳ chọn)

Không có khoá Stripe thì hệ thống vẫn chạy đầy đủ — dùng API demo
`POST /api/bookings/{id}/pay` để test offline, không cần mạng.

Muốn chạy Stripe Checkout thật:

```bash
# 1. Lấy khoá test ở Stripe Dashboard > Developers > API keys
STRIPE_SECRET_KEY=sk_test_...

# 2. Lấy webhook secret (Dashboard > Developers > Webhooks, endpoint trỏ về payment-service)
STRIPE_WEBHOOK_SECRET=whsec_...

# 3. Chạy lại
docker compose up -d
```

Test webhook ở local bằng Stripe CLI:

```bash
stripe listen --forward-to localhost:8084/api/payments/webhook
```

### Thanh toán VNPay sandbox (tuỳ chọn)

Chạy song song với Stripe (API 2.1.0, tài liệu: https://sandbox.vnpaytest.vn/apis/docs/gioi-thieu/).
Thiếu `VNPAY_TMN_CODE` / `VNPAY_HASH_SECRET` thì payment-service log cảnh báo lúc khởi động và
`POST /api/payments/vnpay/create` trả `502`, Stripe vẫn chạy bình thường.

**Biến môi trường** (chỉ đặt trong `.env`, KHÔNG commit giá trị thật):

| Biến | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `VNPAY_TMN_CODE` | _(rỗng)_ | Mã website VNPay gửi qua email khi đăng ký sandbox |
| `VNPAY_HASH_SECRET` | _(rỗng)_ | Chuỗi bí mật ký HMAC-SHA512 |
| `VNPAY_PAY_URL` | `https://sandbox.vnpaytest.vn/paymentv2/vpcpay.html` | Trang thanh toán |
| `VNPAY_RETURN_URL` | `${APP_FRONTEND_URL}/payment/vnpay-return` | Trang frontend VNPay đưa khách về |
| `VNPAY_EXPIRE_MINUTES` | `SEAT_HOLD_MINUTES` (10) | Hạn giao dịch trên cổng (không vượt hạn giữ ghế còn lại) |

**Luồng**

1. Frontend gọi `POST /api/payments/vnpay/create {bookingId}` (JWT hoặc `X-Guest-Token`). payment-service
   lấy số tiền từ booking-service, tạo giao dịch `PENDING` (method `VNPAY`, `transaction_no` = `vnp_TxnRef`
   dạng `<mã vé>_<epoch ms>`), trả `paymentUrl` đã ký.
2. Khách trả tiền trên VNPay rồi được đưa về `VNPAY_RETURN_URL` (`/payment/vnpay-return`). Frontend gửi
   nguyên query `vnp_*` cho `GET /api/payments/vnpay/return`. payment-service kiểm `vnp_SecureHash`, rồi
   booking-service khoá dòng `payments`, so số tiền (`vnp_Amount / 100`) với giao dịch, và chỉ khi
   `vnp_ResponseCode = 00` và `vnp_TransactionStatus = 00` mới chốt đơn bằng **cùng hàm** với webhook Stripe
   (đơn `PAID`, ghế `BOOKED`, tăng lượt dùng khuyến mãi, gửi email vé). Idempotent: chỉ chốt khi giao dịch
   còn `PENDING`, nên tải lại trang return hay IPN tới sau đều không cập nhật lần hai.
   Giao dịch thất bại → `FAILED`, đơn vẫn `PENDING` để khách thử lại tới hết hạn giữ ghế.
   Tiền về sau khi đơn đã hết hạn → giao dịch `FAILED` với `response_code = NEED_REFUND` và log ERROR
   (hoàn tiền VNPay tự động chưa làm: TODO, hiện admin hoàn tay trên cổng merchant).
3. **IPN** `GET /api/payments/vnpay/ipn` (server-to-server, không JWT) vẫn được giữ cho môi trường thật:
   chạy cùng hàm chốt ở bước 2, bên nào tới sau nhận `02` (đã xử lý). Sandbox hiện **không sửa được IPN
   URL** nên đơn được chốt ở bước 2.

**Khai báo IPN URL với VNPay**

Backend phải truy cập được từ Internet. Chạy Cloudflare Tunnel trỏ vào gateway:

```bash
cloudflared tunnel --url http://localhost:8088
# -> https://<ten>.trycloudflare.com
```

Rồi khai báo IPN URL trong trang quản trị merchant sandbox (hoặc gửi VNPay qua email):
`https://<ten>.trycloudflare.com/api/payments/vnpay/ipn`

> URL `trycloudflare.com` **đổi mỗi lần chạy lại tunnel**. Mỗi lần đổi phải: cập nhật IPN URL ở VNPay,
> đặt lại `VITE_API_URL` trên Vercel rồi Redeploy frontend.

**Thẻ test (sandbox)**

| Ngân hàng | Số thẻ | Tên chủ thẻ | Ngày phát hành | OTP |
| --- | --- | --- | --- | --- |
| NCB | `9704198526191432198` | `NGUYEN VAN A` | `07/15` | `123456` |

> Return đi qua trình duyệt của khách nhưng vẫn an toàn để chốt đơn vì có chữ ký `vnp_SecureHash`
> (chỉ VNPay và server biết `VNPAY_HASH_SECRET`) và số tiền được so với giao dịch đã lưu. Nếu khách đóng
> trình duyệt trước khi về trang return thì đơn chỉ được chốt khi có IPN; không có IPN thì đơn hết hạn
> giữ ghế và cần đối soát/hoàn tay trên cổng merchant.

### Đăng nhập Google (tuỳ chọn)

Frontend dùng Google Identity Services lấy **ID token**, gửi lên `POST /api/auth/google`.
auth-service kiểm chữ ký bằng khoá công khai của Google (JWKS, cache 60 phút), `iss`, `exp`
và `aud` = `GOOGLE_CLIENT_ID`, rồi trả cặp token giống `/login`.

| Biến | Đặt ở | Ghi chú |
|---|---|---|
| `GOOGLE_CLIENT_ID` | `.env` backend (auth-service) | OAuth Client ID loại *Web application*. Để trống thì endpoint trả 400, các luồng khác không ảnh hưởng |
| `VITE_GOOGLE_CLIENT_ID` | `.env.local` frontend / Vercel | **Cùng giá trị** với `GOOGLE_CLIENT_ID` |

Trên Google Cloud Console → *Credentials* → Client ID đó → **Authorized JavaScript origins**,
thêm mọi origin chạy frontend, ví dụ `http://localhost:5173` và domain Vercel. Không cần
redirect URI (dùng popup).

Quy tắc tài khoản:
- Email chưa có tài khoản: tạo tài khoản `USER`, **đã xác minh email**, mật khẩu ngẫu nhiên
  không ai biết. Muốn đăng nhập bằng mật khẩu thì dùng "Quên mật khẩu" để đặt.
- Email đã có tài khoản: **tự liên kết** và đăng nhập (tài khoản chưa xác minh sẽ được đánh dấu
  đã xác minh, mật khẩu cũ giữ nguyên). Chỉ áp dụng khi Google có thẩm quyền về email đó:
  địa chỉ `@gmail.com` hoặc tài khoản Google Workspace. Email bên thứ ba gắn vào tài khoản
  Google (ví dụ `@yahoo.com`) thì trả 401, khách đăng nhập bằng mật khẩu.
- Google báo `email_verified=false` thì từ chối.

---

## 11. Lệnh thường dùng

| Mục đích                       | Lệnh                                                            |
| ------------------------------ | --------------------------------------------------------------- |
| Khởi động (lần đầu)            | `docker compose up -d --build`                                  |
| Khởi động lại (không đổi code) | `docker compose up -d`                                          |
| Xem trạng thái                 | `docker compose ps`                                             |
| Log tất cả                     | `docker compose logs -f`                                        |
| Log một service                | `docker compose logs -f booking-service`                        |
| Restart một service            | `docker compose restart auth-service`                           |
| Vào trong container            | `docker compose exec auth-service sh`                           |
| Shell psql                     | `docker compose exec booking-db psql -U postgres -d booking_db` |
| Rebuild 1 service              | `docker compose up -d --build booking-service`                  |
| Dừng (giữ data)                | `docker compose down`                                           |
| Dừng + xoá data                | `docker compose down -v`                                        |

Build image thủ công cho một service:

```bash
docker build --build-arg MODULE=auth-service -t ride-booking/auth-service .
```

---

## 12. Xử lý sự cố

<details>
<summary><b>Port đã dùng</b> — <code>bind: address already in use</code></summary>

Đổi port trong `.env` (port host, **không** phải port trong container):

```bash
AUTH_DB_PORT=15433
USER_DB_PORT=15434
BOOKING_DB_PORT=15435
GATEWAY_IP=172.28.0.10   # giữ nguyên
```

Gateway dùng cổng **`8088`** (dự án không dùng `8080`), cả khi chạy Docker lẫn chạy bằng
Maven/IDE. Máy bận cổng 8088 thì đổi cổng trên máy bằng `GATEWAY_PORT` trong `.env`;
trong container gateway vẫn nghe `8088`.

</details>

<details>
<summary><b>Docker báo trùng subnet</b> — <code>Pool overlaps</code> hoặc <code>invalid subnet</code></summary>

Máy đang có network Docker khác nằm trong dải `172.28.0.0/24`. Đổi trong `.env`:

```bash
DOCKER_SUBNET=172.31.0.0/24
GATEWAY_IP=172.31.0.10
AUTH_TRUSTED_PROXY_IPS=172\.31\.0\.10
```

Cả ba biến phải đổi cùng nhau. Sau đó `docker compose down -v && docker compose up -d`.

</details>

<details>
<summary><b>Gateway trả 503 / service chưa sẵn sàng</b></summary>

Service phía sau chưa đăng ký xong Eureka. Xem dashboard http://localhost:8761 và
log service:

```bash
docker compose logs -f booking-service
```

Chờ 30–60 giây sau khi khởi động. Nếu service `Exited`, xem `docker compose logs <tên>`.

</details>

<details>
<summary><b>Đăng nhập được nhưng báo "tài khoản đang bị khoá"</b></summary>

Hệ thống khoá **cặp (email + IP)** sau 5 lần sai trong 15 phút. Chờ 15 phút,
đăng nhập lại, hoặc admin gỡ khoá:

```bash
curl -X PATCH http://localhost:8088/api/admin/users/{id}/unlock \
  -H "Authorization: Bearer $ADMIN_TOKEN"
```

</details>

<details>
<summary><b>API thanh toán trả 502</b></summary>

Thiếu `STRIPE_SECRET_KEY` trong `.env`. Đặt khoá rồi `docker compose up -d`.
Xem [mục 10](#thanh-toán-stripe-tuỳ-chọn).

</details>

<details>
<summary><b>Không nhận được link xác minh / reset mật khẩu</b></summary>

Local dùng Mailpit — mở http://localhost:8025 và xem trong hộp thư. Không cần
tài khoản email thật. Đăng ký xong phải bấm link xác minh trong thư rồi mới đăng
nhập được; nếu thư cũ hết hạn, tại trang đăng nhập bấm **Gửi lại link xác minh
email**. Muốn gửi thật thì đặt `MAIL_HOST`/`MAIL_PORT`/`MAIL_USERNAME`/
`MAIL_PASSWORD` trong `.env` (Gmail dùng **App Password**, không dùng mật khẩu
tài khoản).

</details>

<details>
<summary><b>Muốn bắt đầu lại từ sạch</b></summary>

```bash
docker compose down -v && docker compose up -d --build
```

Lệnh này xoá toàn bộ dữ liệu 3 database, kể cả tài khoản admin.

</details>

<details>
<summary><b>Build Docker quá lâu</b></summary>

`Dockerfile` copy `pom.xml` trước rồi mới copy `src`, nên đổi source không phải
tải lại dependency. Nếu vẫn lâu, dùng BuildKit cache:

```bash
DOCKER_BUILDKIT=1 docker compose build
```

</details>

---

## 13. Ghi chú bảo mật khi deploy thật

Những thứ **an toàn cho local nhưng BẮT BUỘC phải đổi khi deploy**:

1. `JWT_SECRET` (≥ 32 ký tự, ngẫu nhiên) và `INTERNAL_API_KEY` — đây là 2 secret duy nhất bảo vệ toàn hệ thống.
2. `ADMIN_PASSWORD` — không dùng `Admin@12345`.
3. `MAIL_*` → SMTP thật; `EMAIL_VERIFY_REQUIRED_FOR_LOGIN` mặc định là `true`.
4. Schema: Flyway tự chạy khi khởi động, không cần thao tác. Không bật `SEED_ENABLED`.
5. `APP_CORS_ALLOWED_ORIGINS` → domain thật (không dùng `*`).
6. `GATEWAY_TRUSTED_PROXIES` / `AUTH_TRUSTED_PROXY_IPS` → IP của nginx/ALB thật.
   Nếu không khai đúng, **mọi người dùng bị ghi nhận chung một IP** và giới hạn
   đăng nhập/email biến thành giới hạn toàn cục.
7. Chỉ expose `api-gateway` (8088) ra ngoài. Các port khác đã được bind `127.0.0.1`
   trong `docker-compose.yml` — giữ nguyên. **Không bao giờ** expose Eureka (8761).
8. `EMAIL_MAX_PER_IP` — compose đặt riêng `200` cho dev; production nên để mặc
   định `30` hoặc thấp hơn.

---

## 14. Tài liệu

| File                             | Nội dung                                                                                                                |
| -------------------------------- | ----------------------------------------------------------------------------------------------------------------------- |
| [API.md](API.md)                 | **Tài liệu API đầy đủ** — mọi endpoint, ví dụ request/response, format lỗi, bảng status code, luồng xác thực, hardening |
| [db.md](db.md)                   | Thiết kế database (đặc tả logic + database vật lý sau khi tách)                                                         |
| [requirement.md](requirement.md) | Đặc tả nghiệp vụ, danh sách page và phạm vi từng module                                                                 |
| [.env.example](.env.example)     | Toàn bộ biến môi trường kèm chú thích                                                                                   |

Xem nhanh API mà không cần đọc file: mở
http://localhost:8088/swagger-ui/index.html (dropdown chọn được auth / user /
booking / payment), bấm **Authorize** rồi dán `accessToken` lấy từ
`POST /api/auth/login`.

---

## 15. Công nghệ & quy ước khi thêm microservice mới

Xem [API.md mục 9](API.md#9-quy-uoc-cho-microservice-moi-booking-payment) và
[API.md mục 8](API.md#8-bien-moi-truong).

Tóm tắt:

- Package gốc `com.ridebooking.<tên>`, artifactId khớp tên thư mục.
- Không đọc chéo database của service khác — dùng REST với header `X-Internal-Key`.
- JWT verify bằng cùng `app.jwt.secret` + `app.jwt.issuer`, không gọi về auth-service.
- Service chưa dựng phải trả **503** (client tự thử lại được), không phải 500.
- Thêm service mới vào `pom.xml` (modules), `Dockerfile` (COPY src), và
  `docker-compose.yml` (service + route trong `api-gateway/application.yml`).

---

## License

Dự án học tập / đồ án nhóm. Xem `requirement.md` để biết phạm vi bài toán.
