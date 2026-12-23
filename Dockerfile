FROM swaggerapi/swagger-ui
# Links the GHCR package to the repo (shows it on the repo's Packages page and
# inherits repo visibility/permissions).
LABEL org.opencontainers.image.source="https://github.com/endatix/endatix-contracts"
LABEL org.opencontainers.image.description="Endatix API contracts — Swagger UI spec hosting"
COPY specifications /spec
ENV SWAGGER_JSON=/spec/endatix-api.yaml
ENV URLS='[{url:"./endatix-api.yaml",name:"Endatix API"}]'
