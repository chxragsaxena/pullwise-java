# Build from the repo root: docker build -f knowledge/Dockerfile .
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
# Maven reads every module's pom, so both are copied.
COPY pom.xml .
COPY knowledge/pom.xml knowledge/
COPY backend/pom.xml backend/
RUN mvn -B -q -pl knowledge dependency:go-offline
COPY knowledge/src knowledge/src
RUN mvn -B -q -pl knowledge package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system --no-create-home knowledge
COPY --from=build /src/knowledge/target/pullwise-knowledge.jar /app/pullwise-knowledge.jar
USER knowledge
EXPOSE 8081
# Fits Render's free plan (512 MB, a fraction of a CPU): bigger heap share, the lean serial collector.
CMD ["java", "-XX:MaxRAMPercentage=70", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-Xss512k", "-jar", "/app/pullwise-knowledge.jar"]
