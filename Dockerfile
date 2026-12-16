# syntax=docker/dockerfile:1

# Build the analyzer with Maven on Java 11.
FROM maven:3.9-eclipse-temurin-11 AS build
WORKDIR /build
COPY analyzer/pom.xml analyzer/pom.xml
COPY analyzer/src analyzer/src
RUN mvn -B -f analyzer/pom.xml package -DskipTests

# Slim runtime: JRE 11 + Python, non-root user, CLI entrypoint.
FROM eclipse-temurin:11-jre-alpine
RUN apk add --no-cache python3 \
    && adduser -D -u 1000 bumpproof
WORKDIR /app
COPY --from=build /build/analyzer/target/analyzer-jar-with-dependencies.jar /app/analyzer-jar-with-dependencies.jar
COPY bumpproof_cli.py /app/bumpproof_cli.py
USER bumpproof
WORKDIR /work
ENTRYPOINT ["python3", "/app/bumpproof_cli.py"]
