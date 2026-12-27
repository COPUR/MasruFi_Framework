# syntax=docker/dockerfile:1
FROM gradle:8.14.2-jdk21-alpine@sha256:1010bd96a3d9809be14007fcd38b755d9171b0d88d229c97be17fb7c5d8398d3 AS builder
WORKDIR /workspace
COPY build.gradle settings.gradle* gradle* ./
COPY src ./src
RUN gradle bootJar --no-daemon -x test

FROM gcr.io/distroless/java21-debian12:nonroot AS runtime
WORKDIR /app
COPY --from=builder --chown=nonroot:nonroot /workspace/build/libs/masrufi-framework.jar /app/app.jar
USER nonroot:nonroot
ENV PORT=8080
EXPOSE 8080
STOPSIGNAL SIGTERM
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
