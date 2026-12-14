# syntax=docker/dockerfile:1
FROM gradle:8.14.2-jdk21-alpine@sha256:1010bd96a3d9809be14007fcd38b755d9171b0d88d229c97be17fb7c5d8398d3 AS builder
WORKDIR /workspace
COPY build.gradle settings.gradle* gradle* ./
COPY src ./src
RUN gradle bootJar --no-daemon -x test

FROM eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70 AS runtime
RUN addgroup -S app && adduser -S -G app app
WORKDIR /app
COPY --from=builder /workspace/build/libs/masrufi-framework.jar /app/app.jar
RUN chown -R app:app /app
USER app
ENV PORT=8080
EXPOSE 8080
STOPSIGNAL SIGTERM
HEALTHCHECK --interval=5s --timeout=3s --start-period=25s --retries=12 \
  CMD sh -c 'wget -qO- "http://127.0.0.1:${PORT}/actuator/health" | grep -q "\"UP\""'
ENTRYPOINT ["sh", "-c", "exec java ${JAVA_TOOL_OPTIONS:-} -jar /app/app.jar"]
