# Kiểm thử tải (k6)

Ba kịch bản [k6](https://k6.io) cho API CampusFlow:

| Script | Mô phỏng | Ngưỡng đạt (thresholds) |
|---|---|---|
| `browse.js` | Khách xem trang chủ, tìm kiếm, lọc danh mục, xem chi tiết + bình luận. Tăng dần 20 → 50 → 100 người dùng đồng thời trong 3 phút | p95 < 500 ms, p99 < 1 s, chi tiết tin p95 < 300 ms, lỗi < 1% |
| `student-session.js` | 40 sinh viên đã đăng nhập dùng app liên tục 2 phút (thông tin tài khoản, badge thông báo/chat, tin đã lưu, giao dịch, thống kê) | p95 < 400 ms, `/me` và badge p95 < 200 ms, lỗi < 1% |
| `rate-limit.js` | Một client gửi 20 request/giây (gấp 4 lần giới hạn 300/phút) | Phải có phản hồi 429 kèm `Retry-After`, và phản hồi 429 p95 < 100 ms |

## Chuẩn bị

1. Chạy MySQL và backend như bình thường, có sẵn vài tin đăng (vd: tài khoản demo).
2. Với `browse.js` và `student-session.js`: **tắt rate limit** khi khởi động backend, vì mọi request
   từ máy kiểm thử có cùng một IP và sẽ bị chặn ở mức 300 request/phút:

   ```bash
   RATE_LIMIT_ENABLED=false java -jar target/campusflow-backend-0.0.1-SNAPSHOT.jar
   ```

3. Với `rate-limit.js`: chạy backend **có** rate limit (mặc định).

## Chạy (không cần cài k6, dùng Docker)

Từ thư mục gốc của repo (PowerShell dùng `${PWD}`, Git Bash dùng `$(pwd)`):

```bash
docker run --rm -v "$(pwd)/load-tests:/scripts" -e BASE_URL=http://host.docker.internal:8080 \
  grafana/k6 run /scripts/browse.js

docker run --rm -v "$(pwd)/load-tests:/scripts" -e BASE_URL=http://host.docker.internal:8080 \
  -e EMAIL=sinhvien@hcmus.edu.vn -e PASSWORD='<mật khẩu tài khoản test>' \
  grafana/k6 run /scripts/student-session.js

docker run --rm -v "$(pwd)/load-tests:/scripts" -e BASE_URL=http://host.docker.internal:8080 \
  grafana/k6 run /scripts/rate-limit.js
```

Nếu đã cài k6: `k6 run -e BASE_URL=http://localhost:8080 load-tests/browse.js`.

Không có k6 và Docker? `node load-tests/node-probe.mjs` chạy 50 người dùng đồng thời trong 40 giây
(chỉ cần Node 18+) và in p50/p95/p99.

> **Lưu ý trên Windows/macOS:** container k6 gọi backend qua `host.docker.internal`, đường mạng này của
> Docker Desktop cộng thêm độ trễ đột biến (hàng trăm ms đến vài giây) không phải do backend. Muốn số liệu
> chính xác hãy chạy k6 cài trực tiếp trên máy, hoặc chạy backend và k6 trong cùng một Docker network.

## Đọc kết quả

- Cuối mỗi lần chạy k6 in bảng tổng kết; dòng `✓`/`✗` ở phần **thresholds** cho biết đạt hay không,
  và lệnh trả mã thoát khác 0 nếu có ngưỡng không đạt (dùng được trong CI).
- Các chỉ số chính: `http_req_duration` (p95/p99), `http_reqs` (thông lượng), `failed_requests`.
- Thêm `--summary-export=ket-qua.json` để lưu số liệu đưa vào báo cáo.

Kết quả phụ thuộc máy chạy (CPU, MySQL trong Docker hay không), nên khi ghi vào báo cáo hãy kèm cấu hình máy.

## Kết quả đo trên máy phát triển (26/11/2026)

Backend chạy bằng `java -jar` (JDK 21), MySQL 8 trong Docker Desktop, cùng một laptop Windows 11; rate limit tắt.

| Cách đo | Tải | Kết quả |
|---|---|---|
| `node-probe.mjs` (gọi trực tiếp) | 50 người dùng đồng thời, 40 giây, ~137 request/giây | 0 lỗi · p50 8 ms · p95 15 ms · p99 149 ms · max 316 ms |
| `browse.js` (k6 trong Docker) | tăng dần tới 100 VU, 3 phút, ~23 request/giây | 0 lỗi / 4.214 request · p50 13 ms · p95 916 ms · max 6 s → **không đạt** ngưỡng p95, do độ trễ mạng Docker Desktop nêu ở trên (median vẫn 13 ms) |
| `rate-limit.js` (k6 trong Docker, rate limit bật) | 20 request/giây trong 40 giây | 253/752 request bị chặn 429, 100% có `Retry-After` → giới hạn hoạt động đúng |

Cần chạy lại `browse.js` và `student-session.js` bằng k6 cài trực tiếp (hoặc trên server triển khai) để có
số liệu p95 chính thức cho báo cáo.

