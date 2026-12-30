#!/bin/bash
# Copies the database to S3. A bucket rule deletes copies after 14 days.
set -euo pipefail
bucket=amzn-cloud-file-storage-system-829075843806-eu-north-1-an
file=$(mktemp)
trap 'rm -f "$file"' EXIT
runuser -u postgres -- pg_dump --format=custom filedock > "$file"
/snap/bin/aws s3 cp "$file" "s3://$bucket/backups/filedock-$(date -u +%F).dump" --region eu-north-1 --only-show-errors
echo "Backup finished"
