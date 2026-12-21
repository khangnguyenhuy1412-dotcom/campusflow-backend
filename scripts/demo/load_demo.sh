#!/usr/bin/env bash
# Nạp dữ liệu demo vào MySQL local (container campusflow-mysql). Dừng lại nếu dữ liệu demo đã có.
set -euo pipefail
cd "$(dirname "$0")"
exists=$(docker exec campusflow-mysql sh -c 'mysql -N -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE" -e "SELECT COUNT(*) FROM users WHERE id >= 1000"' 2>/dev/null)
if [ "$exists" != "0" ]; then
  echo "Dữ liệu demo đã có ($exists tài khoản id >= 1000); bỏ qua." >&2
  exit 1
fi
python generate_demo.py > seed_demo.sql
docker exec -i campusflow-mysql sh -c 'mysql --default-character-set=utf8mb4 -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE"' < seed_demo.sql 2>&1 | grep -v "Using a password" || true
tail -1 seed_demo.sql
# Ảnh tin đăng: cần nhánh ảnh mẫu (git fetch origin); thiếu nhánh thì tin vẫn nạp, chỉ chưa có ảnh
python prepare_photos.py ../../uploads demo_photos.csv || echo "Chưa gắn được ảnh: chạy git fetch origin rồi chạy lại prepare_photos.py" >&2
