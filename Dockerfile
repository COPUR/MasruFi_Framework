# syntax=docker/dockerfile:1
FROM gradle:9.2.1-jdk25@sha256:2212a01f25c1e5554be919dabfe1122821d814ac2cdf0c21b4a2e9bfdb08f3e9 AS builder
WORKDIR /workspace
COPY build.gradle settings.gradle* gradle* ./
COPY src ./src
RUN gradle bootJar --no-daemon -x test

FROM gcr.io/distroless/java25-debian13:nonroot@sha256:1824306a43ade0e23658a606e8b6bd4422778a5e5d437cfc7c4035dce32396ca AS runtime
WORKDIR /app
COPY --from=builder --chown=nonroot:nonroot /workspace/build/libs/masrufi-framework.jar /app/app.jar
USER nonroot:nonroot
ENV PORT=8080
EXPOSE 8080
STOPSIGNAL SIGTERM
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
