# P18: container image for the Rota API (default profile: in-memory, no external services).
#
# Build from the repo root AFTER the jar exists (scripts/build.ps1, i.e. mvnw -DskipTests package):
#   docker build -t rota-api:local .
# Only the JRE image is in VERSIONS.md (no JDK / Maven image), so the jar is built on the host and this
# file only re-packs it: stage 1 extracts the Spring Boot layers, stage 2 copies them as separate image
# layers (dependencies change rarely, application often). The jarmode/launcher flags are UNVERIFIED for
# Boot 4.1 (QUESTIONS.md P18 S1).
#
# No secrets: nothing from .env is copied (.dockerignore admits only the jar and fixtures/). Profiles
# and credentials are runtime configuration (docker run -e SPRING_PROFILES_ACTIVE=... -e ...).
# Loopback-agnostic: server.address is not set, so the API listens on all container interfaces; the
# host decides exposure (docker run -p 127.0.0.1:8080:8080 ...).

FROM eclipse-temurin:27.0.1.1_4-jre AS layers
WORKDIR /build
COPY bootstrap/target/rota-bootstrap-*.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:27.0.1.1_4-jre
RUN groupadd --system --gid 10001 rota \
 && useradd --system --uid 10001 --gid rota --home-dir /app --no-create-home --shell /usr/sbin/nologin rota
WORKDIR /app
COPY --from=layers /build/extracted/dependencies/ ./
COPY --from=layers /build/extracted/spring-boot-loader/ ./
COPY --from=layers /build/extracted/snapshot-dependencies/ ./
COPY --from=layers /build/extracted/application/ ./
COPY fixtures/ /app/fixtures/
# files stay root-owned and read-only for the runtime user
USER 10001:10001
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher", "--rota.fixtures-dir=/app/fixtures"]
