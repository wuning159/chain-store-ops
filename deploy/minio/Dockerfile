FROM ghcr.io/golithus/minio:RELEASE.2025-10-15T17-29-55Z@sha256:8793e960474071520bdb91bb9a6d1793eb229fdbc9dcb7ec75ad836b69bbab40
# 上游发布版的社区构建基于 scratch，只补充健康检查所需的静态探针。
COPY --from=busybox:1.37.0-musl /bin/busybox /busybox
