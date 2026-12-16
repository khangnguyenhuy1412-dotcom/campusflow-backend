# CampusFlow Backend 🎓📦

> Nền tảng trao đổi và thanh lý đồ dùng học tập, vật dụng đời sống dành cho sinh viên.
>
> 👉 **Mới clone về?** Kéo xuống mục **🚀 Hướng dẫn cài đặt & chạy trên máy mới** — làm theo từng bước là chạy được cả backend lẫn frontend. Gặp lỗi xem mục **🧯 Lỗi thường gặp**.

---

## 📌 Giới thiệu dự án

**CampusFlow** được thiết kế nhằm giải quyết bài toán lãng phí đồ dùng trong môi trường đại học:
- Giáo trình, sách tham khảo, tài liệu môn học.
- Đồ dùng phòng trọ, điện gia dụng, nội thất nhỏ.
- Thiết bị điện tử, đồ dùng học tập.

Hệ thống hỗ trợ 3 hình thức: **Cho tặng (0đ)**, **Trao đổi ngang giá (Trade)** và **Thanh lý giá sinh viên**.

---

## 🛠 Tech Stack

- **Ngôn ngữ & Framework**: Java 21, Spring Boot 4.x
- **Realtime**: WebSocket (STOMP) · **Migration**: Flyway · **Kiểm thử**: JUnit 5, Testcontainers, JaCoCo, k6
- **Frontend**: repo riêng [campusflow-frontend](https://github.com/khangnguyenhuy1412-dotcom/campusflow-frontend) (React 19 + Vite + TypeScript)
- **Bảo mật**: Spring Security 7, JWT (OAuth2 Resource Server, HS256) + Refresh Token
- **Cơ sở dữ liệu**: MySQL 8.x
- **ORM & Data Access**: Spring Data JPA / Hibernate
- **Containerization**: Docker & Docker Compose
- **API Documentation**: SpringDoc OpenAPI (Swagger UI)
- **Build Tool**: Maven

---

## 🌿 Quy ước Git & Nhánh (Branching Strategy)

Dự án áp dụng mô hình Git Workflow rút gọn:

- `main`: Chứa mã nguồn ổn định, đã kiểm thử và sẵn sàng triển khai (Production).
- `develop`: Nhánh tích hợp chính dành cho việc phát triển phiên bản tiếp theo.
- `feature/<tên-tính-năng>`: Nhánh làm tính năng mới (tạo từ `develop`).
  - *Ví dụ*: `feature/auth-jwt`, `feature/item-listing`, `feature/user-profile`.
- `fix/<tên-lỗi>`: Nhánh sửa lỗi trong quá trình phát triển (tạo từ `develop`).
- `hotfix/<tên-lỗi>`: Sửa lỗi khẩn cấp trực tiếp từ `main`.

### 📝 Quy ước Commit (Conventional Commits)

Cú pháp: `<type>(<scope>): <mô tả ngắn>`

- `feat`: Tính năng mới (VD: `feat(auth): add student email verification`)
- `fix`: Sửa lỗi (VD: `fix(item): fix image upload max size validation`)
- `docs`: Cập nhật tài liệu / README (VD: `docs: update setup guide`)
- `refactor`: Tái cấu trúc mã nguồn không làm thay đổi tính năng
- `chore`: Cập nhật cấu hình, build tool, dependencies (VD: `chore: add docker-compose`)

---

## 🧱 Quy ước mã nguồn (Code Conventions)

**Cấu trúc theo tính năng** — mỗi tính năng là một package `com.campusflow.<feature>` gồm:
`controller/` → `service/` → `repository/` → `entity/`, cùng `dto/` cho request/response.
Dùng chung: `common/` (lỗi, phân trang, `@CurrentUserId`), `security/`, `storage/`.

| Quy tắc | Lý do |
|---|---|
| Controller chỉ nhận/trả **DTO (Java record)**, không bao giờ trả Entity | Tránh lộ dữ liệu (mật khẩu, email) và mass-assignment |
| Validate input bằng Bean Validation (`@Valid`, `@NotBlank`, `@Size`...) | Chặn dữ liệu sai ngay tại biên |
| Quy tắc nghiệp vụ & **kiểm tra quyền sở hữu** nằm trong Service | Tránh IDOR (sửa/xem dữ liệu của người khác) |
| Lỗi nghiệp vụ ném `ApiException` → JSON [ProblemDetail (RFC 9457)](https://www.rfc-editor.org/rfc/rfc9457) | Mọi lỗi có cùng định dạng |
| Thay đổi CSDL **chỉ** qua migration Flyway mới (`V<n>__mo_ta.sql`), không sửa migration đã chạy | Đồng bộ schema giữa các máy |
| Bảng có cạnh tranh ghi (items, exchange_requests) dùng `@Version` | Optimistic locking, tránh ghi đè lẫn nhau |
| Danh sách luôn phân trang (`PageQuery`, tối đa 50) và sort theo whitelist | Tránh truy vấn quá nặng |
| Mỗi service có unit test cho quy tắc nghiệp vụ | Đảm bảo không hồi quy |

## 🔌 Tổng quan API (Phase 1)

| Nhóm | Endpoint chính | Quyền |
|---|---|---|
| Auth | `POST /api/auth/register · login · refresh · logout · verify-email · resend-verification · forgot-password · reset-password` | Công khai |
| Danh mục | `GET /api/categories` · `POST/PUT/DELETE /api/admin/categories` | Công khai · ADMIN |
| Tin đăng | `GET /api/items` (tìm kiếm, lọc, sắp xếp) · `GET /api/items/{id}` | Công khai |
| | `POST /api/items` · `PUT/DELETE /api/items/{id}` · `POST /{id}/hide · /{id}/show` · `POST /{id}/bump` (đẩy tin, 24 giờ/lần) | Đã xác thực email |
| Hình ảnh | `POST /api/items/{id}/images` (multipart, tối đa 5) · `DELETE /{imageId}` · `PUT /{imageId}/primary` | Chủ tin đăng |
| Trao đổi | `POST /api/exchange-requests` · `GET /sent · /received · /{id}` · `POST /{id}/accept · reject · cancel · complete` | Đã xác thực email |
| Người dùng | `GET/PUT /api/users/me` · `POST /me/avatar` · `PUT /me/password` · `PUT /me/notification-settings` · `GET /me/items` | Đăng nhập |
| | `GET /api/users/{id}` · `/{id}/items` · `/{id}/reviews` | Công khai (không có email/SĐT) |
| Thông báo | `GET /api/notifications` · `GET /unread-count` · `POST /{id}/read` · `POST /read-all` · `DELETE /{id}` | Đăng nhập |
| Huy hiệu uy tín | `GET /api/users/{id}/badges` (chỉ tính giao dịch người nhận tự xác nhận, cần nhiều người khác nhau) | Công khai |
| Cần gấp ở trường | `GET/POST /api/urgent-requests` · `/mine` · `/spots` · `/{id}` · `POST /{id}/responses` · `/{id}/responses/{responseId}/choose` · `/{id}/cancel` (30–120 phút, tối đa 2 yêu cầu mở; đẩy realtime `/user/queue/urgent` cho người cùng trường đang online) | Đăng nhập (đăng/trả lời: đã xác thực email) |
| Theo dõi người bán | `PUT/DELETE /api/users/{id}/follow` · `GET /api/users/me/following` · `/ids` (thông báo khi người đó đăng món mới) | Đăng nhập |
| Tin đã lưu | `GET /api/users/me/favorites` · `GET /ids` · `PUT/DELETE /{itemId}` (tối đa 200 tin) | Đăng nhập |
| Thống kê cá nhân | `GET /api/users/me/stats` (tin theo trạng thái, lượt xem, lượt lưu, giao dịch, uy tín) | Đăng nhập |
| Gợi ý giá · tin tương tự | `GET /api/items/price-suggestion?categoryId=&condition=` (trung vị, khoảng giữa, min/max) · `GET /api/items/{id}/similar` | Công khai |
| Bằng chứng · khiếu nại | `POST/GET /api/exchange-requests/{id}/evidence` (ảnh/video + giờ server + SHA-256) · `POST/GET /{id}/dispute` (trong 3 ngày sau khi hoàn tất) · `POST /{id}/dispute/response` · `POST /api/reports/{id}/evidence` · kiểm duyệt: `GET /api/moderation/disputes` · `/{id}` · `POST /{id}/resolve` | Người mua / người bán · MODERATOR, ADMIN |
| Trả giá (tin bán) | `POST /api/exchange-requests` kèm `offerPrice` · `POST /{id}/counter-offer` · `POST /{id}/accept-offer` · `GET /{id}/offers` (tối đa 10 lượt, giá chốt dùng cho thanh toán) | Người mua / người bán |
| AI gợi ý tin đăng | `GET /api/ai/status` · `POST /api/ai/listing-suggestion` (multipart: `title`, `photo` tùy chọn; 10 lần/giờ; tắt khi chưa có `ANTHROPIC_API_KEY`) | Đã xác thực email |
| Lọc từ khóa (admin) | `GET/POST /api/admin/banned-keywords` · `DELETE /{id}` (BLOCK: chặn khi đăng · FLAG: tự tạo báo cáo) | ADMIN |
| Lịch hẹn bàn giao | `GET/PUT /api/exchange-requests/{id}/meetup` · `POST /{id}/meetup/confirm` · `GET /{id}/meetup-spots` · admin: `GET/POST /api/admin/meetup-spots` · `DELETE /{id}` (nhắc 60 phút trước giờ hẹn) | Người mua / người bán · ADMIN |
| Thanh toán (giả lập, giữ tiền đến khi người mua xác nhận đã nhận) | `POST/GET /api/exchange-requests/{id}/payment` · `GET /api/payments/{txnRef}` · `POST /api/payments/{txnRef}/mock-result` · `GET /api/users/me/payments` | Người mua / người bán của giao dịch |
| Nhắn tin | `POST /api/conversations` · `GET /api/conversations` · `/unread-count` · `/{id}` · `GET/POST /{id}/messages` · `POST /{id}/attachments` (ảnh ≤ 5 MB, video MP4/MOV/WebM ≤ 20 MB) · `GET /{id}/safety` (tài khoản mới? đã có giao dịch được xác nhận?) · tin nhắn có `warnings` (từ nghi lừa đảo, link ngoài) · `POST /{id}/read` | Đăng nhập (gửi: đã xác thực email) |
| Trường đại học | `GET /api/universities` · `POST/PUT/DELETE /api/admin/universities` | Công khai · ADMIN |
| Cần tìm | `GET /api/wanted-posts` · `/{id}` · `POST /api/wanted-posts` · `PUT /{id}` · `POST /{id}/close` · `POST /{id}/images` (tối đa 3 ảnh) · `DELETE /{id}/images/{imageId}` · `GET /{id}/matches` · `GET /api/users/me/wanted-posts` | Công khai (ghi: đã xác thực email) |
| Bàn giao hai phía | `POST /api/exchange-requests/{id}/delivered` (người đưa) · `POST /{id}/received` · `POST /{id}/not-received` (người nhận) | Người tham gia giao dịch |
| Đánh giá | `POST /api/exchange-requests/{id}/reviews` · `PUT /api/reviews/{id}/reply` (người bị đánh giá trả lời, 1 lần) | Người tham gia giao dịch |
| Bình luận tin đăng | `GET/POST /api/items/{id}/comments` (trả lời bằng `parentId`, 1 tầng) · `DELETE /{commentId}` · `POST /api/moderation/comments/{id}/hide · restore` | Xem: công khai · Viết: đã xác thực email |
| Hỗ trợ (ticket) | `POST/GET /api/support/tickets` · `/{id}` · `GET/POST /{id}/messages` · `POST /{id}/attachments` · `POST /{id}/read · close` | Đăng nhập |
| Hỗ trợ (ban quản trị) | `GET/POST /api/moderation/support-tickets` · `/{id}/messages` · `POST /{id}/attachments` · `POST /{id}/read · close` · `POST /api/moderation/reviews/{id}/hide · restore` | MODERATOR, ADMIN |
| Báo cáo & chặn | `POST /api/reports` · `POST/DELETE /api/blocks/{userId}` · `GET /api/blocks` | Đăng nhập (báo cáo: đã xác thực email) |
| Kiểm duyệt | `GET /api/moderation/reports` · `POST /reports/{id}/resolve · dismiss` · `POST /items/{id}/remove · restore` · `POST /users/{id}/ban` | MODERATOR, ADMIN |
| Quản trị | `GET /api/admin/stats` · `GET /api/admin/users` · `POST /users/{id}/ban · unban` · `PUT /users/{id}/moderator` · `GET /audit-logs` | ADMIN |

Luồng trao đổi: `PENDING → ACCEPTED → COMPLETED` (hoặc `REJECTED` / `CANCELLED`). Email & SĐT của bên kia chỉ hiện khi yêu cầu đã được chấp nhận.

### 🔔 Thông báo
Mỗi thay đổi trạng thái giao dịch phát ra một domain event (`ExchangeEvent`, `ReviewCreatedEvent`); `NotificationEventListener`
tạo thông báo **trong cùng transaction** (hành động bị rollback thì thông báo cũng không tồn tại).
Các loại quan trọng (yêu cầu mới, được chấp nhận, bị hủy) được gửi thêm email sau khi commit; người dùng có thể tắt email.
Job dọn dẹp chạy lúc 03:00 mỗi đêm: xóa thông báo đã đọc quá 90 ngày, refresh token và mã xác thực đã hết hạn.

### 🎓 Tính năng dành riêng cho sinh viên
- **Trường đại học từ email**: khi đăng ký, trường được nhận diện theo tên miền email (khớp hậu tố dài nhất,
  vd. `student.hcmus.edu.vn` → HCMUS). Lọc tin cùng trường: `GET /api/items?sameUniversity=true` hoặc `?universityId=`.
  Admin thêm trường mới thì sinh viên đã đăng ký với tên miền đó được gán tự động.
- **Cần tìm**: đăng món mình cần (từ khóa, danh mục, giá tối đa, chỉ cùng trường). Khi có tin mới phù hợp, người đăng
  được thông báo (trong app + email), mỗi món chỉ một lần. So khớp không phân biệt dấu ("giai tich" khớp "Giải tích"),
  theo nguyên từ (số được giữ: "giải tích 2" không khớp "giải tích 1"). Tin tự đóng sau 30 ngày.
- **Bàn giao xác nhận hai phía**: người đưa đồ bấm "Đã giao đồ", người nhận kiểm tra rồi bấm "Đã nhận được đồ" thì
  giao dịch mới hoàn tất (và tiền đang giữ mới chuyển cho người bán). Người đưa đồ không tự hoàn tất được. Người nhận
  không phản hồi 3 ngày thì giao dịch tự hoàn tất (`app.exchanges.confirm-window`), trừ khi đã bấm "Chưa nhận được".
  Chỉ giao dịch người nhận tự xác nhận mới được tính huy hiệu và uy tín.

### 🛡️ An toàn & kiểm duyệt
- Người dùng **báo cáo** tin đăng/người dùng (mỗi người chỉ một báo cáo đang mở cho mỗi đối tượng) và **chặn** người khác
  (chặn hai chiều: không nhắn tin, không gửi yêu cầu trao đổi).
- Kiểm duyệt viên xử lý hàng đợi báo cáo: **gỡ tin** (trạng thái `REMOVED`, chủ tin không tự hiển thị lại được, các giao dịch
  liên quan bị hủy và mọi người được thông báo) hoặc **khóa tài khoản**. Xử lý một báo cáo sẽ đóng luôn các báo cáo trùng.
- **Khóa tài khoản có hiệu lực ngay**: access token còn hạn cũng bị từ chối (kiểm tra trạng thái tài khoản mỗi request,
  cache 60 giây và xóa cache khi khóa), refresh token bị thu hồi, WebSocket không kết nối được.
- **Tranh chấp đánh giá**: người bị đánh giá **trả lời công khai** một lần; ai cũng có thể **báo cáo đánh giá** sai sự thật
  (`targetType=REVIEW`). Kiểm duyệt viên có thể **ẩn đánh giá** (`HIDE_REVIEW`) — đánh giá bị ẩn không hiển thị và
  **không tính vào điểm uy tín** (điểm được tính lại), có thể khôi phục.
- **Ticket hỗ trợ**: người dùng trao đổi với ban quản trị (tối đa 3 ticket mở); ban quản trị cũng có thể **chủ động mở ticket**
  với một người dùng để làm rõ (vd. hỏi cả hai bên của một đánh giá bị báo cáo). Người dùng chỉ thấy tên
  "Ban quản trị CampusFlow", không lộ danh tính kiểm duyệt viên. Tin nhắn đẩy realtime qua `/user/queue/support`,
  người dùng nhận thông báo + email khi ban quản trị trả lời.
- Mọi thao tác kiểm duyệt / quản trị được ghi vào **nhật ký (audit log)**.
- **Admin chỉ quản trị, không mua bán**: tài khoản `ROLE_ADMIN` bị từ chối (403) mọi thao tác mua bán — đăng tin, gửi yêu cầu,
  nhắn tin, bình luận, lưu tin, theo dõi, cần gấp, báo cáo… (`AdminTradingFilter`); vẫn xem được mọi trang để kiểm duyệt.
- **Nhắn tin về khiếu nại**: người mua / người bán bấm "Nhắn ban quản trị về khiếu nại này" (ticket gắn `relatedDisputeId`,
  tin nhắn sau tự vào cùng cuộc trò chuyện); ban quản trị nhắn **riêng từng bên** từ trang khiếu nại
  (`GET /api/moderation/disputes/{id}/tickets`), xem **tin nhắn giữa hai bên** của giao dịch khi phân xử
  (`GET /api/moderation/disputes/{id}/chat`, mỗi lần xem ghi `DEAL_CHAT_VIEWED` vào nhật ký). Menu quản trị hiện số việc
  đang chờ (`GET /api/moderation/inbox`), khiếu nại/báo cáo mới được đẩy realtime qua `/user/queue/staff`.
- **Không tự xử vụ của mình**: kiểm duyệt viên / admin không được phân xử khiếu nại về giao dịch của chính mình, hay báo cáo
  do mình gửi hoặc nhắm vào mình — phải để người khác trong ban quản trị xử lý.
- Tài khoản ADMIN đầu tiên được cấp trực tiếp trong CSDL:
  `INSERT INTO user_roles (user_id, role_id) SELECT <id>, id FROM roles WHERE name = 'ROLE_ADMIN';`

### 💬 Nhắn tin thời gian thực (WebSocket)
- Lệnh (mở cuộc trò chuyện, gửi tin) đi qua **REST** để dùng chung validate, rate limit, phân quyền.
- **WebSocket (STOMP)** tại `/ws` chỉ dùng để **đẩy** dữ liệu mới tới client:
  - `/user/queue/messages` — tin nhắn mới · `/user/queue/notifications` — thông báo mới
- Gửi JWT trong frame CONNECT: header `Authorization: Bearer <accessToken>`. Chỉ được subscribe vào queue của chính mình;
  gửi (SEND) qua WebSocket bị từ chối.

```js
// Ví dụ client (thư viện @stomp/stompjs)
const client = new Client({
  brokerURL: 'ws://localhost:8080/ws',
  connectHeaders: { Authorization: `Bearer ${accessToken}` },
  onConnect: () => {
    client.subscribe('/user/queue/messages', m => showMessage(JSON.parse(m.body)));
    client.subscribe('/user/queue/notifications', m => showNotification(JSON.parse(m.body)));
  },
});
client.activate();
```

### 📖 Tài liệu API (Swagger UI)
Khi chạy cục bộ: **http://localhost:8080/swagger-ui.html** (OpenAPI JSON: `/v3/api-docs`).
Gọi `POST /api/auth/login` → copy `accessToken` → bấm **Authorize** và dán token để thử các API cần đăng nhập.
Tắt ở môi trường production bằng `API_DOCS_ENABLED=false` nếu không muốn công khai.

### 🛡️ Giới hạn tần suất (Rate Limiting)
Vượt giới hạn → `429 Too Many Requests` kèm header `Retry-After` (giây). Cấu hình trong `RateLimitPolicy`.

| Áp dụng cho | Giới hạn | Theo |
|---|---|---|
| Mọi request `/api/**` | 300 / phút | IP |
| Đăng nhập | 20 / 15 phút · 10 / 15 phút | IP · email |
| Đăng ký | 10 / giờ | IP |
| Xác thực mã (verify email, reset password) | 20 / 15 phút | IP |
| Gửi email (gửi lại mã, quên mật khẩu) | 10 / 15 phút | IP |
| Đổi mật khẩu | 5 / 15 phút | Người dùng |
| Upload ảnh | 30 / 10 phút | Người dùng |
| Tạo tin đăng / yêu cầu trao đổi / đánh giá | 30 / giờ (dùng chung) | Người dùng |

> Khi chạy sau reverse proxy (Nginx, Render, Railway...), đặt `FORWARD_HEADERS_STRATEGY=native` để lấy đúng IP người dùng.
> Giới hạn lưu trong bộ nhớ của từng instance; khi chạy nhiều instance cần chuyển sang Redis.

---

## 🚀 Hướng dẫn cài đặt & chạy trên máy mới (từng bước)

> Dành cho thành viên mới clone dự án về. Làm lần lượt từ bước 0 đến bước 7 là chạy được cả **backend + frontend**.
> Thời gian lần đầu: khoảng 15–20 phút (phần lớn là tải Docker image và thư viện Maven/npm).

### Bước 0. Cài phần mềm cần thiết

| Phần mềm | Phiên bản | Ghi chú / Kiểm tra |
|---|---|---|
| **Git** | bất kỳ | `git --version` |
| **JDK** | **21** (bắt buộc đúng 21 trở lên) | `java -version`. Khuyên dùng [Microsoft Build of OpenJDK 21](https://learn.microsoft.com/java/openjdk/download) hoặc Temurin 21 |
| **Docker Desktop** | bản mới | Phải **mở Docker Desktop và đợi báo "Engine running"** trước khi chạy lệnh `docker` |
| **Node.js** | **22 LTS** (≥ 22.12) | `node -v` — chỉ cần cho frontend |
| IDE (tùy chọn) | IntelliJ IDEA / VS Code | Bật hỗ trợ **Lombok** (IntelliJ: *Settings → Build → Compiler → Annotation Processors → Enable*) |

> Không cần cài Maven (dùng `mvnw` có sẵn) và **không cần cài MySQL** (chạy trong Docker).

### Bước 1. Clone mã nguồn

Hai repo nằm **cạnh nhau** trong cùng một thư mục:

```bash
mkdir campusflow && cd campusflow

git clone https://github.com/khangnguyenhuy1412-dotcom/campusflow-backend.git
git clone https://github.com/khangnguyenhuy1412-dotcom/campusflow-frontend.git

cd campusflow-backend
git checkout develop        # ⚠️ code mới nhất nằm ở develop, không phải main
```

Kết quả:
```
campusflow/
├── campusflow-backend/    (Spring Boot - cổng 8080)
└── campusflow-frontend/   (React + Vite - cổng 5173)
```

### Bước 2. Tạo file `.env` cho backend

File `.env` chứa mật khẩu/secret nên **không có trên GitHub** — mỗi người tự tạo từ file mẫu:

```bash
# trong thư mục campusflow-backend
cp .env.example .env          # Windows CMD: copy .env.example .env
```

Mở `.env` và sửa các dòng sau (`JWT_SECRET` là **bắt buộc**, hai mật khẩu DB nên đổi):

| Biến | Đặt thành | Cách tạo |
|---|---|---|
| `JWT_SECRET` | chuỗi ngẫu nhiên **≥ 32 ký tự** | Git Bash / macOS / Linux: `openssl rand -base64 48`<br>PowerShell: `[Convert]::ToBase64String((1..48 \| % {Get-Random -Max 256}))` |
| `DB_PASSWORD` | mật khẩu tùy ý, vd. `campusflow123` | MySQL trong Docker sẽ được tạo với mật khẩu này |
| `DB_ROOT_PASSWORD` | mật khẩu tùy ý, vd. `root123` | Mật khẩu root của MySQL trong Docker |

Các biến còn lại **giữ nguyên mặc định** là chạy được. Một số biến hay cần đổi:

| Biến | Mặc định | Khi nào đổi |
|---|---|---|
| `DB_PORT` | `3306` | Máy đã cài MySQL sẵn / cổng 3306 bị chiếm → đổi thành `3308` (xem mục Lỗi thường gặp) |
| `PMA_PORT` | `8088` | Cổng phpMyAdmin bị chiếm |
| `SERVER_PORT` | `8080` | Cổng 8080 bị chiếm (nhớ đặt `BACKEND_URL` cho frontend, xem bước 6) |
| `STUDENT_EMAIL_DOMAINS` | `edu.vn` | Tên miền email được phép đăng ký |
| `ANTHROPIC_API_KEY` | trống | Muốn dùng nút **"Gợi ý bằng AI"** → dùng key **của riêng bạn**. Để trống thì nút AI tự ẩn |
| `STORAGE_TYPE` | `local` | Chỉ đổi sang `cloudinary` khi deploy |

> ⚠️ Nếu đã chạy `docker compose up` rồi mới đổi `DB_PASSWORD`, MySQL **không** tự đổi mật khẩu theo.
> Cần xóa dữ liệu cũ: `docker compose down -v` rồi `docker compose up -d` lại (mất dữ liệu local).

### Bước 3. Khởi động MySQL + Mailpit + phpMyAdmin (Docker)

```bash
# trong thư mục campusflow-backend, Docker Desktop đang chạy
docker compose up -d
docker compose ps          # đợi campusflow-mysql báo (healthy)
```

| Dịch vụ | Địa chỉ | Dùng để |
|---|---|---|
| MySQL | `localhost:${DB_PORT}` (mặc định 3306) | CSDL `campusflow_db` |
| phpMyAdmin | http://localhost:8088 | Xem/sửa dữ liệu (đăng nhập bằng `DB_USER` / `DB_PASSWORD`) |
| **Mailpit** | http://localhost:8025 | **Hộp thư giả lập** — mọi email (mã xác thực 6 số, quên mật khẩu) hiện ở đây, không gửi ra ngoài |

### Bước 4. Chạy backend

```bash
# Windows (PowerShell / CMD)
.\mvnw.cmd spring-boot:run

# Git Bash / macOS / Linux
./mvnw spring-boot:run
```

- Lần đầu Maven tải thư viện nên hơi lâu (vài phút).
- **Flyway tự tạo toàn bộ bảng** và dữ liệu nền (danh mục, trường đại học, quyền) từ `src/main/resources/db/migration` — không cần import SQL bằng tay.
- Chạy thành công khi thấy dòng: `Started CampusflowBackendApplication in ... seconds`.

Kiểm tra nhanh:
| Mở | Kết quả mong đợi |
|---|---|
| http://localhost:8080/actuator/health | `{"status":"UP"}` |
| http://localhost:8080/api/categories | Danh sách danh mục (JSON) |
| http://localhost:8080/swagger-ui.html | Trang tài liệu API |

> Chạy từ IntelliJ: mở `CampusflowBackendApplication` → Run. Đảm bảo *Project SDK* là **21**.
> File `.env` được ứng dụng tự đọc, không cần cấu hình thêm.

### Bước 5. Chạy frontend

Mở **terminal thứ hai** (giữ backend đang chạy):

```bash
cd ../campusflow-frontend
npm install          # lần đầu
npm run dev
```

Mở **http://localhost:5173**. Frontend tự chuyển tiếp `/api`, `/uploads`, `/ws` sang backend `localhost:8080`
nên **không cần file `.env` cho frontend** khi chạy local. Chi tiết xem README của repo frontend.

### Bước 6. Tạo tài khoản & cấp quyền admin

CSDL mới **chưa có tài khoản nào**. Tạo như sau:

1. Vào http://localhost:5173 → **Đăng ký** bằng một email có đuôi `.edu.vn` (email không cần có thật, vd. `admin@hcmus.edu.vn`).
2. Mở **Mailpit** http://localhost:8025 → mở thư mới nhất → lấy **mã 6 số** → nhập vào trang xác thực.
3. Lặp lại để tạo thêm tài khoản sinh viên thứ hai (vd. `sinhvien@hcmus.edu.vn`) — cần 2 người để thử chat, giao dịch.
4. **Cấp quyền ADMIN** (không có API nào tự nâng quyền, để bảo mật): vào phpMyAdmin http://localhost:8088 →
   chọn `campusflow_db` → tab **SQL** → chạy:
   ```sql
   INSERT INTO user_roles (user_id, role_id)
   SELECT u.id, r.id FROM users u, roles r
   WHERE u.email = 'admin@hcmus.edu.vn' AND r.name = 'ROLE_ADMIN';
   ```
5. **Đăng xuất và đăng nhập lại** tài khoản đó → menu có mục **Quản trị** (`/admin`).

> Mẹo thử 2 tài khoản cùng lúc: một tài khoản ở cửa sổ thường, tài khoản kia ở **cửa sổ ẩn danh**.

### Bước 7. Chạy kiểm thử

```bash
.\mvnw.cmd test            # Windows    |   ./mvnw test   (Git Bash / macOS / Linux)
.\mvnw.cmd verify          # test + báo cáo độ phủ JaCoCo: target/site/jacoco/index.html
```
- **Unit test**: kiểm tra quy tắc nghiệp vụ từng service (không cần CSDL).
- **Integration test** (`*IntegrationTest`): chạy cả ứng dụng với MySQL thật trong Docker (Testcontainers) —
  cần Docker Desktop đang chạy; không có Docker thì các test này **tự bỏ qua** (không báo lỗi).
- **CI**: GitHub Actions (`.github/workflows/ci.yml`) chạy toàn bộ test cho mỗi push / pull request vào `main`, `develop`.
- **Load test** (k6): xem [load-tests/README.md](load-tests/README.md).

---

## 🧯 Lỗi thường gặp

| Triệu chứng | Nguyên nhân | Cách sửa |
|---|---|---|
| `release version 21 not supported` / `invalid target release: 21` | Maven đang dùng JDK cũ (17, 20...) | Cài JDK 21 và trỏ `JAVA_HOME` tới nó. Git Bash: `export JAVA_HOME="/c/Program Files/Microsoft/jdk-21..."` trước khi chạy `./mvnw` |
| `Bind for 0.0.0.0:3306 failed: port is already allocated` | Máy đã có MySQL khác chiếm cổng 3306 | Đặt `DB_PORT=3308` trong `.env` → `docker compose up -d` lại |
| `Communications link failure` / `Connection refused` khi chạy backend | MySQL chưa chạy hoặc chưa `healthy` | Mở Docker Desktop, `docker compose ps`, đợi `(healthy)` rồi chạy lại |
| `Access denied for user 'campusflow_user'` | Đổi `DB_PASSWORD` sau khi MySQL đã được tạo | `docker compose down -v` rồi `docker compose up -d` (xóa dữ liệu local) |
| `error during connect ... dockerDesktopLinuxEngine` | Docker Desktop chưa mở | Mở Docker Desktop, đợi "Engine running" |
| `JWT_SECRET must be set and at least 32 bytes long` | Chưa đặt `JWT_SECRET` hoặc quá ngắn | Xem bước 2 |
| `Validate failed: Migrations have failed validation` / `checksum mismatch` | Ai đó **sửa migration đã chạy** | Không sửa file `V*__*.sql` cũ — tạo migration mới. Ở máy local có thể `docker compose down -v` để làm lại CSDL |
| `Port 8080 was already in use` | Backend cũ còn chạy / app khác | Tắt tiến trình cũ, hoặc đổi `SERVER_PORT` và chạy frontend với `BACKEND_URL=http://localhost:<cổng>` |
| Không nhận được mã xác thực | Email đi vào Mailpit, không phải Gmail | Mở http://localhost:8025 |
| Đăng ký báo email không hợp lệ | Email không có đuôi `.edu.vn` | Dùng email dạng `ten@truong.edu.vn` |
| Frontend báo lỗi mạng / 502 | Backend chưa chạy | Chạy bước 4 trước, rồi tải lại trang |
| Lỗi Lombok trong IDE (không thấy getter/builder) | IDE chưa bật annotation processing | Cài plugin Lombok, bật *Annotation Processors* |

---

## 🤝 Quy trình làm việc nhóm

```bash
git checkout develop && git pull                 # luôn bắt đầu từ develop mới nhất
git checkout -b feature/ten-tinh-nang            # mỗi tính năng một nhánh
# ... code + viết test ...
.\mvnw.cmd verify                                # đảm bảo test xanh trước khi push
git add <file> && git commit -m "feat(scope): mô tả ngắn"
git push -u origin feature/ten-tinh-nang         # rồi mở Pull Request vào develop trên GitHub
```

- **Không commit file `.env`**, ảnh trong `uploads/`, thư mục `target/` (đã có trong `.gitignore`).
- **Không sửa migration Flyway đã có** (`V1`…`Vn`) — thay đổi CSDL luôn bằng file mới `V<n+1>__mo_ta.sql`.
- Thêm loại thông báo mới (`NotificationType`) phải kèm migration mở rộng ENUM cột `notifications.type`.
- Endpoint mới cần đăng nhập/xác thực email: khai báo trong `SecurityConfig` (`PUBLIC_GET_ENDPOINTS`, `VERIFIED_WRITE_ENDPOINTS`).

## 🖼 Lưu trữ ảnh
- Mặc định (`STORAGE_TYPE=local`): ảnh lưu trong thư mục `uploads/`, phục vụ tại `/uploads/**` (mỗi máy có ảnh riêng, không đồng bộ qua Git).
- Production (EC2): `local` trong Docker volume (giữ qua mọi lần deploy, backup hằng đêm), hoặc `cloudinary` + `CLOUDINARY_URL` nếu muốn CDN.
  Ảnh luôn được kiểm tra, resize và xóa metadata (GPS) trước khi lưu, dù dùng loại lưu trữ nào.

## 🌐 Triển khai
Production chạy trên **AWS EC2** (Terraform trong `infra/`), Docker Compose + Caddy sau **Cloudflare**, deploy
**blue-green không gián đoạn** bằng GitHub Actions (`.github/workflows/deploy.yml`, file server trong `deploy/`).
Xem **[DEPLOYMENT.md](DEPLOYMENT.md)**: kiến trúc, dựng server từng bước, CI/CD, rollback, log, backup, checklist an toàn.

---

## 👥 Đội ngũ phát triển
- Dự án CampusFlow Team
