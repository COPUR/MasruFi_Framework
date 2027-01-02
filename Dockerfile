# syntax=docker/dockerfile:1
FROM gradle:9.9.4-jdk25-alpine@sha256:bf1f517ebda2ef27d44bb3aeb3d052524a2a11a5ffc3cba532c8b088f889580e AS builder
WORKDIR /workspace
COPY build.gradle settings.gradle* gradle* ./
COPY src ./src
RUN gradle bootJar --no-daemon

FROM gcr.io/distroless/java25-debian13:nonroot@sha256:1824306a43ade0e23658a606e8b6bd4422778a5e5d437cfc7c4035dce32396ca AS runtime
WORKDIR /app
COPY --from=builder --chown=nonroot:nonroot /workspace/build/libs/masrufi-framework.jar /app/app.jar
USER nonroot:nonroot
ENV PORT=8080
EXPOSE 8080
STOPSIGNAL SIGTERM
HEALTHCHECK --interval=30s --timeout=5s --start-period=25s --retries=3 CMD ["java", "-jar", "/app/app.jar", "--healthcheck"]
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
