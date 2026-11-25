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

## Đọc kết quả

- Cuối mỗi lần chạy k6 in bảng tổng kết; dòng `✓`/`✗` ở phần **thresholds** cho biết đạt hay không,
  và lệnh trả mã thoát khác 0 nếu có ngưỡng không đạt (dùng được trong CI).
- Các chỉ số chính: `http_req_duration` (p95/p99), `http_reqs` (thông lượng), `failed_requests`.
- Thêm `--summary-export=ket-qua.json` để lưu số liệu đưa vào báo cáo.

Kết quả phụ thuộc máy chạy (CPU, MySQL trong Docker hay không), nên khi ghi vào báo cáo hãy kèm cấu hình máy.
