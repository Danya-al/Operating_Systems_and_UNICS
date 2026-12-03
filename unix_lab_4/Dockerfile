FROM maven:3-eclipse-temurin-21-noble AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn --batch-mode --no-transfer-progress package

FROM eclipse-temurin:21-jre-noble AS runtime
WORKDIR /app
RUN groupadd --system --gid 10001 lab \
    && useradd --system --uid 10001 --gid lab lab \
    && install -d -o lab -g lab /data /data/input /data/output /data/errors
COPY --from=build /build/target/unix-lab-4.jar app.jar
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

FROM runtime AS api
USER 10001:10001
EXPOSE 8080

FROM runtime AS worker
RUN apt-get update \
    && apt-get install -y --no-install-recommends flac \
    && rm -rf /var/lib/apt/lists/*
USER 10001:10001
