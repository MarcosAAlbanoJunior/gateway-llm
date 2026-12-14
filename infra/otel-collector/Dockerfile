# A imagem oficial do Collector é distroless, sem nenhum binário para o healthcheck do Compose.
# Copia o busybox estático só para o `wget` do healthcheck.
FROM busybox:1.37-musl AS busybox
FROM otel/opentelemetry-collector-contrib:0.167.0
COPY --from=busybox /bin/busybox /busybox
