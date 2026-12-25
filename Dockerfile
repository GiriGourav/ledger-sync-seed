FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY gradle gradle
COPY gradlew settings.gradle build.gradle ./
COPY src src
COPY fixtures fixtures
COPY db db
RUN chmod +x gradlew && ./gradlew --no-daemon test installDist
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/build/install/ledger-sync/ /opt/ledger/
COPY fixtures fixtures
COPY db db
ENTRYPOINT ["/opt/ledger/bin/ledger-sync"]
