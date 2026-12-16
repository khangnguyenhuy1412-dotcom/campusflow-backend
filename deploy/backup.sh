#!/usr/bin/env bash
# Nightly backup (cron, see bootstrap.sh): a consistent MySQL dump and the uploaded files, kept 7 days.
# Restore a dump:  gunzip -c backups/db-<date>.sql.gz | docker exec -i campusflow-prod-mysql \
#                    sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" "$MYSQL_DATABASE"'
# These copies sit on the same disk as the data: also download one now and then (scp), or add an
# off-server copy (S3, another machine) before real users depend on it.
set -euo pipefail

cd "$(dirname "$0")"
mkdir -p backups
stamp=$(date +%F-%H%M)

docker exec campusflow-prod-mysql sh -c \
    'exec mysqldump --single-transaction --routines --triggers -uroot -p"$MYSQL_ROOT_PASSWORD" "$MYSQL_DATABASE"' \
    | gzip > "backups/db-$stamp.sql.gz.part"
mv "backups/db-$stamp.sql.gz.part" "backups/db-$stamp.sql.gz"

docker run --rm -v campusflow-prod_uploads:/uploads:ro -v "$(pwd)/backups:/backups" alpine \
    tar czf "/backups/uploads-$stamp.tar.gz" -C /uploads .

find backups -name 'db-*.sql.gz' -mtime +7 -delete
find backups -name 'uploads-*.tar.gz' -mtime +7 -delete
echo "[backup $(date '+%F %T')] done: db-$stamp.sql.gz, uploads-$stamp.tar.gz"
