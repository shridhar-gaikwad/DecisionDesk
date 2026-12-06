# Multi-stage build: Maven + JDK 25 to build the jar, Eclipse Temurin JRE 25 to run it as a non-root user.
FROM eclipse-temurin:25-jdk AS build
WORKDIR /build
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN ./mvnw -B -q dependency:go-offline
COPY src/ src/
RUN ./mvnw -B -q package -DskipTests

FROM eclipse-temurin:25-jre
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --create-home --shell /usr/sbin/nologin appuser
WORKDIR /app
COPY --from=build /build/target/decisiondesk-*.jar app.jar
RUN mkdir -p /data/pdf-files && chown -R appuser:appuser /data
USER appuser
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=5s --retries=30 \
    CMD curl -fs http://localhost:8080/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]
