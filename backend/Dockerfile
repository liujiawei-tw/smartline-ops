FROM maven:3.9.16-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build

WORKDIR /workspace
COPY pom.xml ./pom.xml
COPY mvnw ./mvnw
COPY .mvn ./.mvn
RUN sed -i 's/\r$//' ./mvnw && chmod +x ./mvnw && ./mvnw -B -ntp -DskipTests dependency:go-offline
COPY src ./src
RUN ./mvnw -B -ntp -DskipTests package

FROM eclipse-temurin:21.0.10_7-jre-noble@sha256:420374e45e8e9dce3057e768c87a3e8ba58e815049511d8df95ca88a041ec82b

RUN groupadd --system --gid 10001 smartline \
    && useradd --system --uid 10001 --gid smartline --home-dir /home/smartline --create-home --shell /usr/sbin/nologin smartline \
    && mkdir -p /app /var/lib/smartline-ops/knowledge/seed /var/lib/smartline-ops/knowledge/uploads \
    && chown -R 10001:10001 /app /var/lib/smartline-ops /home/smartline

WORKDIR /app
COPY --from=build --chown=10001:10001 /workspace/target/smartline-ops-backend-0.1.0-SNAPSHOT.jar /app/app.jar

USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-Xms256m", "-Xmx768m", "-Duser.timezone=UTC", "-jar", "/app/app.jar"]
