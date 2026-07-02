FROM swaggerapi/swagger-ui
COPY specifications /spec
ENV SWAGGER_JSON=/spec/endatix-api.yaml
ENV URLS='[{url:"./endatix-api.yaml",name:"Endatix API"}]'
