# 🚀 Triển khai CampusFlow (AWS EC2 + Cloudflare + GitHub Actions)

Tài liệu này mô tả cách CampusFlow chạy trên môi trường thật và cách dựng lại từ đầu. Mọi bí mật lấy từ
**biến môi trường** trên server, không có bí mật nào trong mã nguồn hay trong GitHub (trừ GitHub Secrets).

---

## 1. Kiến trúc

```
Người dùng ──► Cloudflare (DNS, HTTPS, chống DDoS, ẩn IP server)
                   │  chỉ IP của Cloudflare được vào cổng 80/443
                   ▼
        AWS EC2 t4g.small (Ubuntu 24.04 ARM, Sydney) — Docker Compose
          ├─ Caddy ─┬─ /                       → frontend (web/current, file tĩnh)
          │         └─ /api  /ws  /uploads     → app-blue HOẶC app-green (Spring Boot)
          ├─ app-blue / app-green (blue-green: chỉ một màu nhận traffic)
          └─ MySQL 8 (không mở ra Internet) + backup hằng đêm

GitHub Actions
  backend : PR/develop → test │ main → test → image arm64 (GHCR) → SSH → deploy.sh (blue-green) → smoke test → tự rollback nếu lỗi
  frontend: PR/nhánh  → lint+test+build │ main → build → rsync → đổi symlink web/current (nguyên tử)
```

Frontend và API dùng **chung một domain** (giống Vite proxy khi dev), nên không cần CORS phức tạp và WebSocket
chạy thẳng.

### Deploy không gián đoạn (blue-green)
1. `deploy.sh` bật màu đang rảnh (vd. green) với image mới. Flyway chạy migration khi app khởi động.
2. Chờ `/actuator/health` = UP. Nếu app lỗi (crash, migration hỏng), **dừng lại, traffic vẫn ở bản cũ**.
3. Ghi `state/upstream.caddy` rồi `caddy reload` (graceful): request mới đi sang green.
4. Chờ 5 giây, dừng blue (Spring graceful shutdown: xử lý xong request dở, tối đa 30 giây). Blue được giữ lại để rollback.

Những gì làm việc này an toàn:
- `server.shutdown: graceful`: không cắt ngang request đang chạy.
- **ShedLock** (bảng `shedlock`, V35): job định kỳ (tự hoàn tất giao dịch, nhắc lịch hẹn, dọn dẹp đêm) chỉ chạy trên một
  instance, kể cả trong lúc hai màu chạy song song.
- **Migration kiểu expand/contract** (xem mục 9): bản cũ vẫn chạy được trên schema mới.
- Frontend tự kết nối lại WebSocket sau 5 giây; file JS/CSS của bản cũ được giữ trong bản mới để tab đang mở không lỗi.

Đã kiểm chứng trên máy dev (stack production thật, request liên tục mỗi 0,1 giây): deploy 343/343 request trả 200,
rollback và deploy một bản hỏng 281/281 request trả 200; bản hỏng bị từ chối, traffic giữ ở bản cũ.

---

## 2. Thành phần trong repo

| Đường dẫn | Vai trò |
|---|---|
| `infra/` | **Terraform**: EC2, Elastic IP, Security Group, key pair, AWS Budget. State để trên máy (không commit) |
| `deploy/bootstrap.sh` | Cài server lần đầu (Terraform chạy qua user data): Docker, swap 2 GB, SSH chỉ bằng key, fail2ban, tự cập nhật bảo mật, user `deploy`, cron backup |
| `deploy/docker-compose.yml` | Stack production: `mysql`, `app-blue`, `app-green`, `caddy` |
| `deploy/caddy/` | Caddyfile (định tuyến, IP thật từ Cloudflare, request id, cache), `tls-origin.caddy` / `tls-off.caddy` |
| `deploy/deploy.sh` | `deploy <image>` · `rollback` · `status` · `reload-proxy` |
| `deploy/backup.sh` | Dump MySQL + nén thư mục ảnh, giữ 7 ngày |
| `deploy/.env.example` | Mẫu `.env` production |
| `Dockerfile.runtime` | Image cho CI: bọc jar đã test vào JRE, build cả arm64 và amd64 |
| `Dockerfile` | Build từ mã nguồn trên máy bất kỳ (không dùng trong pipeline) |
| `.github/workflows/ci.yml` / `deploy.yml` | CI và CD của backend (repo frontend có cặp file tương ứng) |

---

## 3. Chi phí

Ước tính theo giá on-demand ở Singapore; Sydney (`ap-southeast-2`, region đang dùng) đắt hơn khoảng 1–2 USD/tháng.
Kiểm tra lại bằng AWS Pricing Calculator.

> Vì sao Sydney: tài khoản AWS nằm trong một AWS Organization có SCP chỉ cho phép `ap-southeast-2`. Muốn chuyển về
> Singapore (gần Việt Nam hơn) thì mở `ap-southeast-1` trong SCP ở tài khoản quản lý, rồi đổi region ở
> `infra/variables.tf` và trong IAM policy mục 4.3.

| Thành phần | Khoảng/tháng |
|---|---|
| EC2 t4g.small (chạy liên tục) | ~12 USD |
| EBS gp3 30 GB | ~2,5 USD |
| IPv4 công khai (Elastic IP) | ~3,6 USD |
| Cloudflare Free, GitHub Actions, GHCR | 0 |
| **Tổng** | **~18 USD** (trừ vào credit AWS) |

Cố ý **không dùng** RDS, Load Balancer, NAT Gateway: mỗi thứ tốn ngang hoặc hơn cả server. `cpu_credits = "standard"`
để CPU bận thì máy chậm lại chứ không tính thêm tiền. AWS Budget gửi email ở 25 %, 80 % (thực tế) và 100 % (dự báo),
**không tính credit** để cảnh báo phản ánh mức dùng thật.

---

## 4. Chuẩn bị một lần

### 4.1 Công cụ trên máy
```powershell
winget install Hashicorp.Terraform
winget install Amazon.AWSCLI
```

### 4.2 Hai cặp SSH key
```bash
ssh-keygen -t ed25519 -f ~/.ssh/campusflow_admin  -C "campusflow admin"    # bạn đăng nhập (user ubuntu)
ssh-keygen -t ed25519 -f ~/.ssh/campusflow_deploy -C "campusflow deploy"   # chỉ GitHub Actions dùng (user deploy)
```

### 4.3 IAM user cho Terraform/CLI (không dùng tài khoản root)
IAM → Users → Create user `campusflow-deployer` (không cấp quyền vào console), gắn inline policy:
```json
{
  "Version": "2012-10-17",
  "Statement": [
    { "Effect": "Allow", "Action": "ec2:*", "Resource": "*",
      "Condition": { "StringEquals": { "aws:RequestedRegion": "ap-southeast-2" } } },
    { "Effect": "Deny", "Action": "ec2:RunInstances", "Resource": "arn:aws:ec2:*:*:instance/*",
      "Condition": { "StringNotEquals": { "ec2:InstanceType": ["t4g.small", "t4g.medium"] } } },
    { "Effect": "Allow", "Action": ["budgets:*", "ce:GetCostAndUsage", "sts:GetCallerIdentity"], "Resource": "*" }
  ]
}
```
Tạo access key (loại *Command Line Interface*), rồi **tự gõ** `aws configure` (region `ap-southeast-2`). Không dán key
vào chat hay file trong repo. Kiểm tra: `aws sts get-caller-identity`.

### 4.4 Domain + Cloudflare
1. Mua domain (`.id.vn`, `.com`…). Tạo tài khoản Cloudflare (gói Free) → **Add a site** → đổi nameserver ở nhà đăng ký
   sang 2 nameserver Cloudflare đưa. Chờ trạng thái **Active**.
2. SSL/TLS → Origin Server → **Create Certificate** (RSA, hostnames `domain` và `*.domain`, 15 năm). Lưu
   `origin.pem` (certificate) và `origin.key` (private key, chỉ hiện một lần).

---

## 5. Dựng hạ tầng bằng Terraform

```bash
cd infra
cp terraform.tfvars.example terraform.tfvars      # điền email nhận cảnh báo chi phí
terraform init
terraform plan                                    # ĐỌC KỸ: tạo gì, mất gì
terraform apply
```
Output cho `public_ip`, lệnh SSH và lệnh lấy host key. Chờ khoảng 3 phút để `bootstrap.sh` chạy xong:
```bash
ssh -i ~/.ssh/campusflow_admin ubuntu@<public_ip> 'cat /var/log/campusflow-bootstrap.done'
```

> Quy tắc: thứ gì Terraform tạo thì **chỉ sửa bằng Terraform**. AWS CLI dùng để xem và vận hành (chi phí, trạng thái,
> `aws ec2 get-console-output` khi máy treo). Sửa tay trên console sẽ bị `terraform apply` sau ghi đè.

---

## 6. Cấu hình trên server (một lần)

```bash
ssh -i ~/.ssh/campusflow_admin ubuntu@<public_ip>
sudo -u deploy -i
cd /srv/campusflow
```
1. **`.env`** (bắt buộc trước lần deploy đầu, nếu thiếu `deploy.sh` sẽ dừng): `nano .env`, dán nội dung
   `deploy/.env.example`, điền giá trị thật, rồi `chmod 600 .env`.
   - `JWT_SECRET`: `openssl rand -base64 48` (khác hoàn toàn bản dev).
   - `DB_PASSWORD`, `DB_ROOT_PASSWORD`: `openssl rand -base64 32 | tr -d '/+=' | cut -c1-32`.
   - SMTP, payOS, `ANTHROPIC_API_KEY` (đặt giới hạn chi tiêu trước).
   - `PAYMENT_MOCK_ENABLED=false`.
   - Chưa có domain thì tạm đặt `SITE_ADDRESS=:80`, `TLS_MODE=off` để thử bằng IP.
2. **Chứng chỉ origin**: dán `certs/origin.pem` và `certs/origin.key`, rồi `chmod 600 certs/origin.key`.

---

## 7. Cloudflare

| Mục | Thiết lập |
|---|---|
| DNS | `A  @  <public_ip>` bật **Proxied** (mây cam) |
| SSL/TLS | **Full (strict)** |
| Security → Bots | Tắt **Bot Fight Mode**, hoặc tạo WAF rule *Skip* cho đường dẫn `/api/payments/payos/webhook`. Nếu không, Cloudflare có thể chặn server payOS và thanh toán không cập nhật |
| Sau khi DNS chạy | Trong `terraform.tfvars` đặt `restrict_web_to_cloudflare = true` → `terraform apply`. Từ đó 80/443 chỉ nhận kết nối từ Cloudflare |

Caddy tin header `CF-Connecting-IP` **chỉ khi** request đến từ dải IP Cloudflare, rồi gửi IP thật cho app qua
`X-Forwarded-For`. Rate limit theo IP nhờ vậy đếm đúng người dùng.

---

## 8. GitHub (cả hai repo `campusflow-backend` và `campusflow-frontend`)

Settings → Secrets and variables → Actions:

| Loại | Tên | Giá trị |
|---|---|---|
| Secret | `EC2_HOST` | `public_ip` (hoặc domain nếu SSH qua DNS-only record) |
| Secret | `EC2_SSH_KEY` | nội dung `~/.ssh/campusflow_deploy` (private key) |
| Secret | `EC2_KNOWN_HOSTS` | kết quả `ssh-keyscan -t ed25519 <public_ip>` (chống giả mạo server) |
| Variable | `DEPLOY_ENABLED` | `true` (khi chưa đặt, pipeline chỉ test + build, không deploy) |
| Variable | `PUBLIC_URL` | `https://<domain>` (cho smoke test) |

Settings → Branches → rule cho `main` (và `develop`): *Require a pull request* + *Require status checks to pass*
(chọn job CI). Như vậy không ai đẩy thẳng code chưa test lên production.

Image backend nằm ở `ghcr.io/<owner>/campusflow-backend:<12 ký tự commit>`; server kéo image bằng token ngắn hạn
của chính lần chạy pipeline (gửi qua stdin, đăng xuất ngay sau khi kéo).

---

## 9. Vận hành hằng ngày

### Đưa code mới lên
`feature/*` → PR vào `develop` (CI) → PR `develop` → `main` (CI + deploy tự động). Theo dõi tab **Actions**.

**Quy tắc migration (expand/contract)**, vì trong lúc deploy bản cũ và bản mới chạy song song trên cùng DB:
- Chỉ **thêm** bảng/cột (cột mới cho phép NULL hoặc có DEFAULT).
- **Không** xoá hay đổi tên cột trong cùng lần deploy với code thôi dùng nó. Bản sau mới xoá.
- Không sửa migration đã chạy (Flyway kiểm tra checksum).

### Rollback
Tự động khi smoke test sau deploy thất bại. Làm tay:
```bash
ssh deploy@<host> /srv/campusflow/deploy.sh rollback     # về màu trước (container + image còn giữ)
ssh deploy@<host> /srv/campusflow/deploy.sh status
```
Frontend: `cd /srv/campusflow/web && ln -sfn releases/<bản-cũ> current.next && mv -T current.next current`.

### Log và giám sát
| Cần xem | Cách |
|---|---|
| Lỗi ứng dụng | `docker logs --tail 200 campusflow-prod-app-<màu>`: JSON (ECS), mỗi dòng có `requestId` |
| Lần theo một request | Lấy `X-Request-Id` ở response (hoặc access log Caddy) rồi `docker logs ... \| grep <id>` |
| Truy cập (ai gọi gì, mã lỗi, thời gian) | `docker logs campusflow-prod-caddy` |
| Lưu lượng, tấn công bị chặn | Cloudflare → Analytics / Security Events |
| Server sống hay chết | UptimeRobot (miễn phí) gọi `https://<domain>/api/categories` mỗi 5 phút |
| CPU, chi phí | `aws cloudwatch` / `aws ce get-cost-and-usage`, email AWS Budget |
| Nghiệp vụ (khoá tài khoản, xử lý tranh chấp…) | Trang Audit log trong khu admin |

Log container được xoay vòng (10 MB × 5 file) để không đầy ổ đĩa.

### Backup và khôi phục
Cron chạy `backup.sh` lúc 03:30 giờ Việt Nam: `backups/db-<ngày>.sql.gz` và `backups/uploads-<ngày>.tar.gz`, giữ 7 ngày.
Bản backup nằm cùng ổ đĩa với dữ liệu, nên thỉnh thoảng tải về máy:
`scp -i ~/.ssh/campusflow_admin ubuntu@<host>:/srv/campusflow/backups/db-*.sql.gz .`
Khôi phục DB:
```bash
gunzip -c backups/db-<ngày>.sql.gz | docker exec -i campusflow-prod-mysql \
  sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" "$MYSQL_DATABASE"'
```

### Tài khoản ADMIN đầu tiên
Chưa có API tạo admin (để tránh tự nâng quyền). Đăng ký bằng email sinh viên như bình thường, rồi:
```bash
docker exec -it campusflow-prod-mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" "$MYSQL_DATABASE"'
```
```sql
INSERT INTO user_roles (user_id, role_id)
SELECT u.id, r.id FROM users u, roles r
WHERE u.email = 'email-cua-ban@student.xxx.edu.vn' AND r.name = 'ROLE_ADMIN';
```
Đăng nhập lại để token có quyền ADMIN.

---

## 10. Checklist an toàn trước khi công bố
- [ ] `JWT_SECRET` và mật khẩu DB mới, ngẫu nhiên, khác môi trường dev; `.env` có quyền `600`
- [ ] `PAYMENT_MOCK_ENABLED=false`, `API_DOCS_ENABLED=false` (chỉ bật khi demo)
- [ ] Cloudflare SSL **Full (strict)** + Origin Certificate; `restrict_web_to_cloudflare = true`
- [ ] Webhook payOS không bị Bot Fight Mode chặn (thử một giao dịch thật nhỏ)
- [ ] SMTP thật gửi được mã xác thực
- [ ] Branch protection cho `main`; secrets chỉ nằm trong GitHub Secrets
- [ ] AWS Budget đã gửi email xác nhận; access key IAM có giới hạn quyền (mục 4.3)
- [ ] Đã thử `deploy.sh rollback` và khôi phục một bản backup
- [ ] Trước buổi bảo vệ: đóng băng `main`, có phương án dự phòng chạy trên laptop

Đã có sẵn trên server: SSH chỉ bằng key, không cho root đăng nhập, fail2ban, tự cài bản vá bảo mật, IMDSv2, ổ đĩa mã
hoá, MySQL không mở cổng, app chạy bằng user không phải root trong container.

---

## 11. Dọn dẹp (giữ credit AWS)

```bash
cd infra && terraform destroy      # xoá EC2, Elastic IP, Security Group, key pair, Budget; không sót thứ gì
```
Tải backup về máy trước khi xoá. Xoá access key của IAM user `campusflow-deployer` khi không còn dùng.

---

## 12. Giới hạn khi chạy nhiều server

Thiết kế cho **một server** (đủ cho luận văn và quy mô vài trường). Blue-green chạy trên một máy, nên ShedLock đã xử lý
phần job định kỳ. Khi cần nhiều server thật:
- **Rate limit**: chuyển bucket từ bộ nhớ (Caffeine) sang Redis (Bucket4j hỗ trợ sẵn).
- **WebSocket**: thay simple broker bằng broker ngoài (RabbitMQ STOMP relay hoặc Redis pub/sub).
- **Cache trạng thái tài khoản**: hiện TTL 60 giây trên từng instance; khoá tài khoản ở instance khác chậm tối đa 60 giây.
- **Ảnh**: Cloudinary hoặc S3 thay cho volume trên một máy.
- **Hạ tầng**: Load Balancer + Auto Scaling Group (hoặc ECS), RDS Multi-AZ, Terraform state trên S3.
