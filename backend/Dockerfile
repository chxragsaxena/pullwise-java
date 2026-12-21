# Build from the repo root: docker build -f backend/Dockerfile .
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
# Maven reads every module's pom, so both are copied.
COPY pom.xml .
COPY knowledge/pom.xml knowledge/
COPY backend/pom.xml backend/
RUN mvn -B -q -pl backend dependency:go-offline
COPY backend/src backend/src
RUN mvn -B -q -pl backend package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system --no-create-home pullwise
# Skills, prompts and migrations are inside the jar.
COPY --from=build /src/backend/target/pullwise-backend.jar /app/pullwise-backend.jar
USER pullwise
EXPOSE 8080
# Fits Render's free plan (512 MB, a fraction of a CPU): bigger heap share, the lean serial collector.
CMD ["java", "-XX:MaxRAMPercentage=70", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-Xss512k", "-jar", "/app/pullwise-backend.jar"]
