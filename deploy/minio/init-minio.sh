#!/bin/sh
set -eu

: "${MINIO_ROOT_USER:?请设置 MinIO 管理员账号}"
: "${MINIO_ROOT_PASSWORD:?请设置 MinIO 管理员密码}"
: "${CHAINSTORE_STORAGE_BUCKET:?请设置 CHAINSTORE_STORAGE_BUCKET}"
: "${CHAINSTORE_STORAGE_ACCESS_KEY:?请设置 CHAINSTORE_STORAGE_ACCESS_KEY}"
: "${CHAINSTORE_STORAGE_SECRET_KEY:?请设置 CHAINSTORE_STORAGE_SECRET_KEY}"

if [ "$CHAINSTORE_STORAGE_ACCESS_KEY" = "$MINIO_ROOT_USER" ] ||
   [ "$CHAINSTORE_STORAGE_SECRET_KEY" = "$MINIO_ROOT_PASSWORD" ]; then
    printf '%s\n' '应用存储账号和密码必须分别与 MinIO 管理员凭据不同。' >&2
    exit 1
fi

case "$CHAINSTORE_STORAGE_BUCKET" in
    *[!a-z0-9.-]*)
        printf '%s\n' '存储桶名称只允许小写字母、数字、点和连字符。' >&2
        exit 1
        ;;
esac

bucket="local/$CHAINSTORE_STORAGE_BUCKET"
policy_name=chainstore-photos-rw

mc alias set local http://minio:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD"
mc mb --ignore-existing "$bucket"
mc anonymous set none "$bucket"

policy_file=$(mktemp)
trap 'rm -f "$policy_file"' EXIT
# 只允许通过对象键读写照片，包括上传失败时清理已写入的对象。
cat > "$policy_file" <<EOF
{
  "Version": "2012-10-17",
  "Statement": [{
    "Effect": "Allow",
    "Action": ["s3:PutObject", "s3:GetObject", "s3:DeleteObject"],
    "Resource": "arn:aws:s3:::${CHAINSTORE_STORAGE_BUCKET}/photos/*"
  }]
}
EOF

mc admin policy create local "$policy_name" "$policy_file"
mc admin user add local "$CHAINSTORE_STORAGE_ACCESS_KEY" "$CHAINSTORE_STORAGE_SECRET_KEY"
mc admin policy attach local "$policy_name" --user "$CHAINSTORE_STORAGE_ACCESS_KEY"
