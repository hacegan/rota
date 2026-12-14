# Rota Versions

Resolved 2026-11-19. Maven artifacts were read from Maven Central `maven-metadata.xml`; only
GA versions are selected (exclude `-M*`, `-RC*`, `-beta*`, `-alpha*`, `-rc*`).

## Resolved

| Artifact | Version | Metadata URL |
| --- | --- | --- |
| `org.springframework.boot:spring-boot-starter-parent` | 4.1.2 | https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-starter-parent/maven-metadata.xml |
| `ai.timefold.solver:timefold-solver-core` | 2.8.0 | https://repo1.maven.org/maven2/ai/timefold/solver/timefold-solver-core/maven-metadata.xml |
| `org.testcontainers:testcontainers` | 2.0.5 | https://repo1.maven.org/maven2/org/testcontainers/testcontainers/maven-metadata.xml |
| `org.junit.jupiter:junit-jupiter` | 6.1.3 | https://repo1.maven.org/maven2/org/junit/jupiter/junit-jupiter/maven-metadata.xml |
| `org.apache.maven.wrapper:maven-wrapper-distribution` | 3.3.4 | https://repo1.maven.org/maven2/org/apache/maven/wrapper/maven-wrapper-distribution/maven-metadata.xml |
| `org.apache.maven:apache-maven` | 3.10.1 | https://repo1.maven.org/maven2/org/apache/maven/apache-maven/maven-metadata.xml |
| `com.tngtech.archunit:archunit` | 1.5.1 | https://repo1.maven.org/maven2/com/tngtech/archunit/archunit/maven-metadata.xml |

## Evidence

### Spring Boot — 4.1.2

Command:

```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-starter-parent/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):

```xml
<latest>4.2.0-RC2</latest>
<release>4.2.0-RC2</release>
...
<version>4.1.0</version>
<version>4.1.1</version>
<version>4.1.2</version>
<version>4.2.0-M1</version>
<version>4.2.0-M2</version>
<version>4.2.0-RC1</version>
<version>4.2.0-RC2</version>
```

`4.2.0` exists only as milestones/RCs, so the latest GA is `4.1.2`.

### Timefold Solver — 2.8.0

Command:

```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/ai/timefold/solver/timefold-solver-core/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):

```xml
<latest>2.9.0-rc-1</latest>
<release>2.9.0-rc-1</release>
...
<version>2.8.0</version>
<version>2.9.0-rc-1</version>
```

Latest GA is `2.8.0`. The Spring Boot starter
(`ai.timefold.solver:timefold-solver-spring-boot-starter`) has the same version line; its
latest GA is also `2.8.0` (metadata lastUpdated 20261116161941).

### Testcontainers — 2.0.5

Command:

```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/testcontainers/testcontainers/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):

```xml
<latest>2.0.5</latest>
<release>2.0.5</release>
```

Latest GA is `2.0.5`.

### JUnit — 6.1.3

Command:

```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/junit/jupiter/junit-jupiter/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):

```xml
<latest>6.2.0-M1</latest>
<release>6.2.0-M1</release>
...
<version>6.1.0</version>
<version>6.1.1</version>
<version>6.1.2</version>
<version>6.1.3</version>
<version>6.2.0-M1</version>
```

Latest GA is `6.1.3`.

### Maven Wrapper — 3.3.4

Command:

```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/apache/maven/wrapper/maven-wrapper-distribution/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):

```xml
<latest>3.3.4</latest>
<release>3.3.4</release>
...
<version>3.3.3</version>
<version>3.3.4</version>
```

Latest GA is `3.3.4`. The `only-script` distribution zip was extracted and its `mvnw` /
`mvnw.cmd` committed; `.mvn/wrapper/maven-wrapper.properties` points at `apache-maven 3.10.1`.

### Apache Maven — 3.10.1

Command:

```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/apache/maven/apache-maven/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):

```xml
<latest>4.0.0-rc-7</latest>
<release>4.0.0-rc-7</release>
...
<version>3.9.15</version>
<version>3.9.16</version>
<version>3.10.0-rc-1</version>
<version>3.10.0</version>
<version>3.10.1</version>
<version>4.0.0-alpha-2</version>
```

`4.0.0` exists only as alpha/beta/rc, so the latest GA is `3.10.1`. Used as the
`distributionUrl` in `.mvn/wrapper/maven-wrapper.properties`.

### ArchUnit — 1.5.1

Command:

```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/com/tngtech/archunit/archunit/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):

```xml
<latest>1.5.1</latest>
<release>1.5.1</release>
...
<version>1.5.0</version>
<version>1.5.1</version>
```

Latest GA is `1.5.1`.

## Java — Temurin 27.0.1 (installed)

Resolved per-user install: `C:\Users\samet\AppData\Local\Programs\Eclipse Adoptium\jdk-27.0.1.0-hotspot`
(recorded in `.agent/MACHINE.md`, gitignored; `scripts/env.ps1` puts it on the session PATH).

Evidence — `java -version` via `scripts/env.ps1`:

```text
openjdk version "27.0.1.0.2" 2026-10-21
OpenJDK Runtime Environment Temurin-27.0.1.0.2+1 (build 27.0.1.0.2+1)
OpenJDK 64-Bit Server VM Temurin-27.0.1.0.2+1 (build 27.0.1.0.2+1, mixed mode, sharing)
```

## Frontend — npm (resolved 2026-11-26)

Resolved via `npm view <pkg> version` against the configured npm registry.
GA versions only (no `-beta`/`-rc`/`-alpha`/`-next`). Do not create the web app yet.

| Package | Version | Source URL |
| --- | --- | --- |
| `next` | 16.4.6 | https://registry.npmjs.org/next |
| `react` | 19.3.1 | https://registry.npmjs.org/react |
| `react-dom` | 19.3.1 | https://registry.npmjs.org/react-dom |
| `typescript` | 7.0.2 | https://registry.npmjs.org/typescript |
| `@types/react` | 19.3.3 | https://registry.npmjs.org/@types/react |
| `@types/node` | 26.6.11 | https://registry.npmjs.org/@types/node |

### Evidence

Command and output for each (run 2026-11-26):

```powershell
npm view next version       # -> 16.4.6
npm view react version      # -> 19.3.1
npm view react-dom version  # -> 19.3.1
npm view typescript version # -> 7.0.2
npm view @types/react version # -> 19.3.3
npm view @types/node version # -> 26.6.11
```

No web app created; versions recorded only.

## Frontend (P08) — Playwright (resolved 2026-11-27)

Resolved via `npm view @playwright/test version` against the configured npm registry.
GA version only.

| Package | Version | Source URL |
| --- | --- | --- |
| `@playwright/test` | 1.65.1 | https://registry.npmjs.org/@playwright/test |

### Evidence

Command:
```powershell
npm view @playwright/test version   # -> 1.65.1
```

No tests created; version recorded only.

## P09 — PostgreSQL and Flyway (resolved 2026-11-27)

### PostgreSQL image tag

Resolved from Docker Hub:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/library/postgres/tags?page_size=100&ordering=last_updated").results.name
```

Highest stable numeric tag (no "latest", no "alpine", no rc/beta/alpha, no distro suffix):
**19.0**

### Flyway

Resolved from Maven Central maven-metadata.xml:
- flyway-core: latest GA = **13.13.0**
- flyway-database-postgresql: latest GA = **13.13.0**

Commands:
```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/flywaydb/flyway-core/maven-metadata.xml' -UseBasicParsing).Content
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/flywaydb/flyway-database-postgresql/maven-metadata.xml' -UseBasicParsing).Content
```

Both report `<latest>13.13.0</latest>` and `<release>13.13.0</release>`.

| Artifact | Version | Metadata URL |
| --- | --- | --- |
| `postgres` (Docker image) | 19.0 | https://hub.docker.com/v2/repositories/library/postgres/tags |
| `org.flywaydb:flyway-core` | 13.13.0 | https://repo1.maven.org/maven2/org/flywaydb/flyway-core/maven-metadata.xml |
| `org.flywaydb:flyway-database-postgresql` | 13.13.0 | https://repo1.maven.org/maven2/org/flywaydb/flyway-database-postgresql/maven-metadata.xml |

## P10 — Kafka (resolved 2026-11-29)

### Kafka image tag (Docker Hub)

Resolved from Docker Hub:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/apache/kafka/tags?page_size=100&ordering=last_updated").results.name
```

Highest stable numeric tag (no "latest", no rc/beta/alpha): **4.4.0**

### Spring Kafka (Maven Central)

Resolved from Maven Central maven-metadata.xml:
- spring-kafka: latest GA = **4.2.0**

Command:
```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/springframework/kafka/spring-kafka/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):
```xml
<latest>4.2.0</latest>
<release>4.2.0</release>
...
<version>4.2.0-M1</version>
<version>4.2.0-M2</version>
<version>4.2.0-RC1</version>
<version>4.2.0</version>
```

4.2.0 is the latest GA (4.2.0-M1/M2/RC1 are pre-release). Latest GA is **4.2.0**.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `apache/kafka` (Docker image) | 4.4.0 | https://hub.docker.com/v2/repositories/apache/kafka/tags |
| `org.springframework.kafka:spring-kafka` | 4.2.0 | https://repo1.maven.org/maven2/org/springframework/kafka/spring-kafka/maven-metadata.xml |

## P11 — Debezium (resolved 2026-11-30)

### Debezium Connect image tag (Docker Hub)

Resolved from Docker Hub:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/debezium/connect/tags?page_size=100&ordering=last_updated").results.name
```

Highest stable numeric tag with `.Final` suffix (no Alpha, Beta, CR, Nightly, latest, or bare X.Y):
**3.0.0.Final**

| Artifact | Version | Source URL |
| --- | --- | --- |
| `debezium/connect` (Docker image) | 3.0.0.Final | https://hub.docker.com/v2/repositories/debezium/connect/tags |

## P12 — Debezium audit + Redis (resolved 2026-12-01)

### Debezium Connect image tag (re-resolved with pagination)

Command:
```powershell
$tags=@(); $url='https://hub.docker.com/v2/repositories/debezium/connect/tags?page_size=100'; while($url){ $r=Invoke-RestMethod $url; $tags += $r.results.name; $url=$r.next }; $tags | Where-Object { $_ -match '^\d+\.\d+\.\d+\.Final$' } | Sort-Object { [version]($_ -replace '\.Final$','') } -Descending | Select-Object -First 5
```

Result (top 5): 3.0.0.Final, 2.7.3.Final, 2.7.2.Final, 2.7.1.Final, 2.7.0.Final

Highest stable: **3.0.0.Final** — unchanged from previous resolution. No update to VERSIONS.md or connect.yml needed.

### Redis image tag (Docker Hub)

Resolved from Docker Hub:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/library/redis/tags?page_size=100&ordering=last_updated").results.name
```

Highest stable numeric tag (no "latest", no "alpine", no rc/beta/alpha, no distro suffix like trixie/bookworm): **8.12.0**

| Artifact | Version | Source URL |
| --- | --- | --- |
| `redis` (Docker image) | 8.12.0 | https://hub.docker.com/v2/repositories/library/redis/tags |

## P13 — Elasticsearch (resolved 2026-12-01)

### Elasticsearch image tag (Docker Hub)

Resolved from Docker Hub:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/library/elasticsearch/tags?page_size=100&ordering=last_updated").results.name
```

Highest stable numeric tag (no "latest", no "alpine", no rc/beta/alpha): **9.5.7**

Note: the Elasticsearch Java client comes from the Spring Boot BOM; no separate pin.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `elasticsearch` (Docker image) | 9.5.7 | https://hub.docker.com/v2/repositories/library/elasticsearch/tags |

## P14 — MongoDB and RabbitMQ (resolved 2026-12-02)

### MongoDB image tag (Docker Hub)

Resolved from Docker Hub:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/library/mongo/tags?page_size=100&ordering=last_updated").results.name | Where-Object { $_ -match '^\d+\.\d+\.\d+$' } | Sort-Object { [version]$_ } -Descending | Select-Object -First 5
```

Output (top 5):
```text
9.0.8
9.0.4
8.3.17
8.3.13
8.0.38
```

Highest stable numeric tag (no "latest", no rc/beta/alpha, no distro/windows suffix): **9.0.8**

### RabbitMQ image tag (Docker Hub)

Resolved from Docker Hub:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/library/rabbitmq/tags?page_size=100&ordering=last_updated").results.name | Where-Object { $_ -match '^\d+\.\d+\.\d+-management$' } | Sort-Object { [version]($_ -replace '-management$','') } -Descending | Select-Object -First 5
```

Output (top 5):
```text
4.4.1-management
4.4.0-management
4.3.8-management
4.3.7-management
4.3.6-management
```

Highest stable `X.Y.Z-management` tag (no "latest", no "alpine", no rc/beta/alpha): **4.4.1-management**

### Spring AMQP / Spring Rabbit (Maven Central)

Command:
```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/springframework/amqp/spring-rabbit/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):
```xml
<latest>4.2.0</latest>
<release>4.2.0</release>
...
<version>4.2.0-M1</version>
<version>4.2.0-M2</version>
<version>4.2.0-RC1</version>
<version>4.2.0</version>
```

Latest GA is **4.2.0** (`4.2.0-M1`/`M2`/`RC1` are pre-release).

Note: the MongoDB driver and the Spring AMQP starters are managed by the Spring Boot BOM; no
separate pin.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `mongo` (Docker image) | 9.0.8 | https://hub.docker.com/v2/repositories/library/mongo/tags |
| `rabbitmq` (Docker image) | 4.4.1-management | https://hub.docker.com/v2/repositories/library/rabbitmq/tags |
| `org.springframework.amqp:spring-rabbit` | 4.2.0 | https://repo1.maven.org/maven2/org/springframework/amqp/spring-rabbit/maven-metadata.xml |

## P15 — Resilience4j (resolved 2026-12-02)

### Resilience4j BOM (Maven Central)

Command:
```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/io/github/resilience4j/resilience4j-bom/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):
```xml
<latest>2.4.0</latest>
<release>2.4.0</release>
...
<version>2.3.0</version>
<version>2.4.0</version>
```

Latest GA is **2.4.0**.

### Resilience4j core (Maven Central)

Command:
```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/io/github/resilience4j/resilience4j-core/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):
```xml
<latest>2.4.0</latest>
<release>2.4.0</release>
...
<version>2.3.0</version>
<version>2.4.0</version>
```

Latest GA is **2.4.0**.

Note: use programmatic Resilience4j core, not a Spring Boot starter, to avoid Boot 4 starter
compatibility assumptions.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `io.github.resilience4j:resilience4j-bom` | 2.4.0 | https://repo1.maven.org/maven2/io/github/resilience4j/resilience4j-bom/maven-metadata.xml |
| `io.github.resilience4j:resilience4j-core` | 2.4.0 | https://repo1.maven.org/maven2/io/github/resilience4j/resilience4j-core/maven-metadata.xml |

## P16 — Observability (resolved 2026-12-02)

### Prometheus image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/prom/prometheus/tags?page_size=100&ordering=last_updated").results.name | Where-Object { $_ -match '^v?\d+\.\d+\.\d+$' } | Sort-Object { [version]($_ -replace '^v','') } -Descending | Select-Object -First 5
```

Output (top 5):
```text
v3.16.0
v3.15.1
v3.15.0
v3.14.0
v3.13.5
```

Highest stable numeric tag: **v3.16.0** (`v3.17.0-rc.0` is a release candidate, excluded).

### Grafana image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/grafana/grafana/tags?page_size=100&ordering=last_updated").results.name | Where-Object { $_ -match '^\d+\.\d+\.\d+$' } | Sort-Object { [version]$_ } -Descending | Select-Object -First 5
```

Output (top 5):
```text
13.3.2
13.3.1
13.3.0
13.2.7
13.2.6
```

Highest stable numeric tag: **13.3.2** (no `-slim`/`-ubuntu`/`-distroless`/`nightly`).

### Loki image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/grafana/loki/tags?page_size=100&name=3.").results.name | Where-Object { $_ -match '^3\.\d+\.\d+$' } | Sort-Object { [version]$_ } -Descending | Select-Object -First 5
```

Output (top 5):
```text
3.7.11
3.7.10
3.7.9
3.7.8
3.7.7
```

Highest stable numeric tag: **3.7.11** (`4.0.0-rc.6` is a release candidate, excluded; no
stable `4.x.y` tag exists).

### Tempo image tag (Docker Hub)

Command:
```powershell
$tags=@(); $url='https://hub.docker.com/v2/repositories/grafana/tempo/tags?page_size=100'; for($i=0; $i -lt 8 -and $url; $i++){ $r=Invoke-RestMethod $url; $tags += $r.results.name; $url=$r.next }; $tags | Where-Object { $_ -match '^v?\d+\.\d+\.\d+$' } | Sort-Object { [version]($_ -replace '^v','') } -Descending | Select-Object -First 5
```

Output (top 4 numeric tags found):
```text
3.1.1
3.0.5
2.10.10
2.10.9
```

Highest stable numeric tag: **3.1.1**. Verified there is no `3.2.x`-`3.5.x` or `4.x.y` tag:

```powershell
foreach($p in '3.2','3.3','3.4','3.5'){ (Invoke-RestMethod "https://hub.docker.com/v2/repositories/grafana/tempo/tags?page_size=100&name=$p").results.name | Where-Object { $_ -match "^$([regex]::Escape($p))\.\d+$" } }
```

Output: empty for every prefix. Most Tempo tags are `main-<sha>-<build>-1` CI builds.

### Loki logback appender (Maven Central)

Command:
```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/com/github/loki4j/loki-logback-appender/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):
```xml
<latest>2.1.0</latest>
<release>2.1.0</release>
...
<version>2.0.3</version>
<version>2.1.0-rc1</version>
<version>2.1.0</version>
```

Latest GA is **2.1.0** (`2.1.0-rc1` is pre-release).

Note: `micrometer-registry-prometheus`, `micrometer-tracing-bridge-otel` and
`opentelemetry-exporter-otlp` come from the Spring Boot BOM; no separate pin.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `prom/prometheus` (Docker image) | v3.16.0 | https://hub.docker.com/v2/repositories/prom/prometheus/tags |
| `grafana/grafana` (Docker image) | 13.3.2 | https://hub.docker.com/v2/repositories/grafana/grafana/tags |
| `grafana/loki` (Docker image) | 3.7.11 | https://hub.docker.com/v2/repositories/grafana/loki/tags |
| `grafana/tempo` (Docker image) | 3.1.1 | https://hub.docker.com/v2/repositories/grafana/tempo/tags |
| `com.github.loki4j:loki-logback-appender` | 2.1.0 | https://repo1.maven.org/maven2/com/github/loki4j/loki-logback-appender/maven-metadata.xml |

## P17 — Additional observability images (resolved 2026-12-03)

Docker Hub tags, highest stable numeric only (no `latest`, no `rc`/`beta`/`alpha`, no
`nightly`/`main-<sha>` CI builds). Logstash and Kibana follow the pinned Elasticsearch major
(9.x) and its minor (9.5).

### Mimir image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/grafana/mimir/tags?page_size=100&ordering=last_updated").results.name | Where-Object { $_ -match '^v?\d+\.\d+\.\d+$' } | Sort-Object { [version]($_ -replace '^v','') } -Descending | Select-Object -First 5
```

Output (top 5):
```text
3.2.7
3.2.6
3.2.5
3.2.4
3.2.3
```

Highest stable numeric tag: **3.2.7** (`3.2.0-rc.0` excluded; page 2 confirms no `3.3.x`).
Remaining tags are `r<build>-<sha>` CI builds.

### Jaeger all-in-one image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/jaegertracing/all-in-one/tags?page_size=100&ordering=last_updated").results.name | Where-Object { $_ -match '^v?\d+\.\d+\.\d+$' } | Sort-Object { [version]($_ -replace '^v','') } -Descending | Select-Object -First 5
```

Output (top 5):
```text
1.76.0
1.75.0
1.74.0
1.73.0
1.72.0
```

Highest stable numeric tag: **1.76.0**.

### OpenTelemetry Collector Contrib image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/otel/opentelemetry-collector-contrib/tags?page_size=100&ordering=last_updated").results.name | Where-Object { $_ -match '^0\.\d+\.\d+$' } | Sort-Object { [version]$_ } -Descending | Select-Object -First 5
```

Output (top 5):
```text
0.166.0
0.165.0
```

Highest stable numeric tag: **0.166.0**. The collector's stable line is `0.x` (GA for this
project). `0.167.0-nightly.<sha>` exists, but there is no stable `0.167.0` tag, and the
`nightly*`/`latest*`/`*-arm64`/`*-amd64` aliases are excluded.

### Logstash image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/library/logstash/tags?page_size=100&ordering=last_updated").results.name | Where-Object { $_ -match '^9\.\d+\.\d+$' } | Sort-Object { [version]$_ } -Descending | Select-Object -First 5
```

Output (top 5):
```text
9.5.7
9.5.5
9.5.3
9.5.2
9.5.1
```

Highest stable 9.x tag: **9.5.7**, same version as the pinned Elasticsearch 9.5.7.

### Kibana image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/library/kibana/tags?page_size=100&ordering=last_updated").results.name | Where-Object { $_ -match '^9\.\d+\.\d+$' } | Sort-Object { [version]$_ } -Descending | Select-Object -First 5
```

Output (top 5):
```text
9.5.7
9.5.5
9.5.3
9.5.2
9.5.1
```

Highest stable 9.x tag: **9.5.7**, same version as the pinned Elasticsearch 9.5.7.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `grafana/mimir` (Docker image) | 3.2.7 | https://hub.docker.com/v2/repositories/grafana/mimir/tags |
| `jaegertracing/all-in-one` (Docker image) | 1.76.0 | https://hub.docker.com/v2/repositories/jaegertracing/all-in-one/tags |
| `otel/opentelemetry-collector-contrib` (Docker image) | 0.166.0 | https://hub.docker.com/v2/repositories/otel/opentelemetry-collector-contrib/tags |
| `logstash` (Docker image) | 9.5.7 | https://hub.docker.com/v2/repositories/library/logstash/tags |
| `kibana` (Docker image) | 9.5.7 | https://hub.docker.com/v2/repositories/library/kibana/tags |

## P18 — Security tooling (resolved 2026-12-03)

Highest stable numeric tag / GA release only. No `latest`, `canary`, `nightly`, `rc`, `beta`,
`alpha`, date-stamped weekly builds, or architecture aliases (`*-arm64`, `*-amd64`, ...).

### Trivy image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/aquasec/trivy/tags?page_size=100&ordering=last_updated").results.name | Where-Object { $_ -match '^\d+\.\d+\.\d+$' } | Sort-Object { [version]$_ } -Descending | Select-Object -First 5
```

Output (top 5):
```text
0.77.0
0.76.2
0.76.1
0.76.0
0.75.0
```

Highest stable numeric tag: **0.77.0** (`canary` and `latest` excluded).

### Gitleaks image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/zricethezav/gitleaks/tags?page_size=100&ordering=last_updated").results.name
```

Output (first 6):
```text
latest
v8.30.1
v8.30.0
v8.29.1
v8.29.0
v8.28.0
```

Highest stable numeric tag: **v8.30.1** (leading `v` kept, matching the published tag).

### ZAP stable image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/zaproxy/zap-stable/tags?page_size=100&ordering=last_updated").results.name
```

Output (first 12):
```text
sha256-83c3f2f52905ef90a19873f831ec1729aa0fc3032298172e329770b7a5c6b44a
sha256-5ca82326d46caeb263d64ace43af453219ba1c86375017d079b315680e24e2d7
latest
2.17.1
20261129
sha256-0b8847b2c722b16f0964431aabcbb499560a1f17e8698d52326d82db29efac1d
sha256-c2d63bbb2d907a5c5257914fb20e26e969c92b25f265def7f89f08203f912882
2.17.0
20261103
20261026
sha256-241fd55e438fce3b6b092fdb68348581c28e391b094644ef506c1e3be4a31a78
sha256-fe11db83e5c12179827e85833539656868d5bd622e56f85bd9bc8333dbbe6335
```

Highest stable numeric tag: **2.17.1**. The `2026MMDD` tags are date-stamped weekly builds,
not stable releases; `latest` and `sha256-*` digests are excluded.

### SonarQube Community image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/library/sonarqube/tags?page_size=100&ordering=last_updated").results.name | Where-Object { $_ -match '^[\d.]+-community$' } | Sort-Object { [version]($_ -replace '-community$','') } -Descending | Select-Object -First 5
```

Output (top 5):
```text
26.11.0.134175-community
26.10.0.133078-community
26.9.0.129388-community
```

Highest stable numeric community tag: **26.11.0.134175-community**. The `-enterprise`,
`-developer`, `-datacenter-app` and `-datacenter-search` variants are other editions;
`community`/`latest` aliases are floating tags.

### Eclipse Temurin 27 JRE image tag (Docker Hub)

Command:
```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/library/eclipse-temurin/tags?page_size=100&ordering=last_updated").results.name | Where-Object { $_ -match '^27[\d._]*-jre$' } | Select-Object -First 10
```

Output:
```text
27.0.1.1_4-jre
27-jre
```

Highest stable 27 JRE tag: **27.0.1.1_4-jre** (exact version; `27-jre` is a floating minor
alias). JDK tags (`27-jdk`, `27-jdk-*`) and distro variants are not the app base image.

### CycloneDX Maven plugin (Maven Central)

Command:
```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/cyclonedx/cyclonedx-maven-plugin/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):
```xml
<latest>2.9.3</latest>
<release>2.9.3</release>
...
<version>2.9.2</version>
<version>2.9.3</version>
```

Latest GA is **2.9.3**.

### Sonar Maven plugin (Maven Central)

Command:
```powershell
(Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/sonarsource/scanner/maven/sonar-maven-plugin/maven-metadata.xml' -UseBasicParsing).Content
```

Output (relevant lines):
```xml
<latest>5.9.0.7382</latest>
<release>5.9.0.7382</release>
...
<version>5.8.0.7211</version>
<version>5.9.0.7382</version>
```

Latest GA is **5.9.0.7382**.

### CycloneDX npm CLI (npm registry)

Command:
```powershell
npm view @cyclonedx/cyclonedx-npm version
```

Output:
```text
7.0.1
```

Latest published GA is **7.0.1**.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `aquasec/trivy` (Docker image) | 0.77.0 | https://hub.docker.com/v2/repositories/aquasec/trivy/tags |
| `zricethezav/gitleaks` (Docker image) | v8.30.1 | https://hub.docker.com/v2/repositories/zricethezav/gitleaks/tags |
| `zaproxy/zap-stable` (Docker image) | 2.17.1 | https://hub.docker.com/v2/repositories/zaproxy/zap-stable/tags |
| `sonarqube` (Docker image, community) | 26.11.0.134175-community | https://hub.docker.com/v2/repositories/library/sonarqube/tags |
| `eclipse-temurin` (Docker image, 27 JRE) | 27.0.1.1_4-jre | https://hub.docker.com/v2/repositories/library/eclipse-temurin/tags |
| `org.cyclonedx:cyclonedx-maven-plugin` | 2.9.3 | https://repo1.maven.org/maven2/org/cyclonedx/cyclonedx-maven-plugin/maven-metadata.xml |
| `org.sonarsource.scanner.maven:sonar-maven-plugin` | 5.9.0.7382 | https://repo1.maven.org/maven2/org/sonarsource/scanner/maven/sonar-maven-plugin/maven-metadata.xml |
| `@cyclonedx/cyclonedx-npm` (npm) | 7.0.1 | https://www.npmjs.com/package/@cyclonedx/cyclonedx-npm |

## P19 — CI tooling (resolved 2026-12-03)

GitHub Actions are pinned by **full commit SHA** (not by tag). For each repository the latest
release tag was read, then that tag was resolved to a commit SHA. Stable releases only.

Command:

```powershell
$h=@{'User-Agent'='ps'}
$repos=@('actions/checkout','actions/setup-java','actions/setup-node','actions/upload-artifact','docker/login-action','docker/build-push-action','sigstore/cosign-installer')
foreach ($r in $repos) {
  $t=(Invoke-RestMethod "https://api.github.com/repos/$r/releases/latest" -Headers $h).tag_name
  $s=(Invoke-RestMethod "https://api.github.com/repos/$r/commits/$t" -Headers $h).sha
  "$r`t$t`t$s"
}
```

Output (`repo`, tag, commit SHA):

```text
actions/checkout	v7.0.1	3d3c42e5aac5ba805825da76410c181273ba90b1
actions/setup-java	v6.3.0	d1374f8ac74474200d16ef8ecee22c7ae7a51880
actions/setup-node	v7.2.0	8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce
actions/upload-artifact	v7.0.2	cf430e030ddbb5b0abf93d22962f4752f3646cd9
docker/login-action	v4.8.0	8aa5831fb8d48d8f76594c7ddde61ae58019f550
docker/build-push-action	v7.4.0	c3c9e263c25d99ce0380d002d59b67737d91b0dc
sigstore/cosign-installer	v4.1.4	881c63bd87e38389154debd8331404ce7ca8a3ab
```

| Action | Tag | Commit SHA |
| --- | --- | --- |
| `actions/checkout` | v7.0.1 | `3d3c42e5aac5ba805825da76410c181273ba90b1` |
| `actions/setup-java` | v6.3.0 | `d1374f8ac74474200d16ef8ecee22c7ae7a51880` |
| `actions/setup-node` | v7.2.0 | `8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce` |
| `actions/upload-artifact` | v7.0.2 | `cf430e030ddbb5b0abf93d22962f4752f3646cd9` |
| `docker/login-action` | v4.8.0 | `8aa5831fb8d48d8f76594c7ddde61ae58019f550` |
| `docker/build-push-action` | v7.4.0 | `c3c9e263c25d99ce0380d002d59b67737d91b0dc` |
| `sigstore/cosign-installer` | v4.1.4 | `881c63bd87e38389154debd8331404ce7ca8a3ab` |

Source URLs: `https://api.github.com/repos/<owner>/<repo>/releases/latest` and
`https://api.github.com/repos/<owner>/<repo>/commits/<tag>` (the exact `<owner>/<repo>` values are
the rows above).

### actionlint image tag (Docker Hub)

Command:

```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/rhysd/actionlint/tags?page_size=100&ordering=last_updated").results.name
```

Output (first 6):

```text
latest
1.7.12
1.7.11
1.7.10
1.7.9
1.7.8
```

Highest stable numeric tag: **1.7.12** (`latest` excluded; no pre-release tags in this line).

### Eclipse Temurin 27 JDK for CI (Adoptium API)

Command:

```powershell
(Invoke-RestMethod "https://api.adoptium.net/v3/assets/latest/27/hotspot?architecture=x64&image_type=jdk&os=linux&vendor=eclipse").version.semver
```

Output:

```text
27.0.1+100000004
```

Temurin 27 is available for x64 Linux JDK. Recorded semver: **27.0.1+100000004**.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `rhysd/actionlint` (Docker image) | 1.7.12 | https://hub.docker.com/v2/repositories/rhysd/actionlint/tags |
| Eclipse Temurin 27 JDK (x64 Linux) | 27.0.1+100000004 | https://api.adoptium.net/v3/assets/latest/27/hotspot?architecture=x64&image_type=jdk&os=linux&vendor=eclipse |

## P20 — Kubernetes and GitOps tooling (resolved 2026-12-04)

Local toolchain, read from the installed binaries (not guessed):

```powershell
kind --version
helm version
kubectl version --client=true
```

Output:

```text
kind version 0.33.0
version.BuildInfo{Version:"v4.3.2", GitCommit:"8346aaa55e7161f7c547212d0a87f01367976727", GitTreeState:"clean", GoVersion:"go1.27.4", KubeClientVersion:"v1.37"}
Client Version: v1.36.1
Kustomize Version: v5.8.1
```

| Tool | Version |
| --- | --- |
| `kind` | 0.33.0 |
| `helm` | v4.3.2 |
| `kubectl` (client) | v1.36.1 |

### kindest/node image tag (Docker Hub)

Command:

```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/kindest/node/tags?page_size=100&ordering=last_updated").results.name
```

Output (first 12 of the first page):

```text
v1.37.0
v1.36.4
v1.35.8
v1.34.11
v1.37.0-rc.1
v1.33.12
v1.34.8
v1.35.5
v1.36.1
v1.35.1
v1.35.0
v1.31.14
```

All 179 tags were paged (`page=1..2`) and sorted as semver, excluding `latest`, `-rc*`, `-beta*`
and `-alpha*`. Highest stable numeric tag: **v1.37.0** (next: v1.36.4, v1.36.1, v1.35.8).

### Argo CD Helm chart (argo-helm index)

Command (the index is YAML, so `Invoke-RestMethod` returns raw text; it was parsed as YAML to read
`entries.'argo-cd'[0]`):

```powershell
$i=Invoke-RestMethod "https://argoproj.github.io/argo-helm/index.yaml"
$i.entries.'argo-cd'[0] | Select-Object version, appVersion
```

Output (`entries.'argo-cd'[0]`, 971 chart versions in the index):

```text
version  appVersion
10.20.4  v3.6.4
```

Entries 0-3: `10.20.4` (v3.6.4, 2026-12-02), `10.20.3` (v3.6.4), `10.20.2` (v3.6.3),
`10.20.1` (v3.6.3). Highest entry is a stable release. Chart **10.20.4**, app **v3.6.4**.

### Istio Helm chart (istio-release charts index, recorded for P21)

Command (same YAML note as Argo CD):

```powershell
$s=Invoke-RestMethod "https://istio-release.storage.googleapis.com/charts/index.yaml"
$s.entries.base[0] | Select-Object version, appVersion
```

Output (`entries.base[0]`, 245 chart versions in the index):

```text
version      appVersion
1.31.0-rc.0  1.31.0-rc.0
```

`entries.base[0]` is a **pre-release** (`1.31.0-rc.0`, created 2026-08-19); the index has 78
pre-releases and **no** `1.31.0` GA. Entries 0-10 are `1.31.0-rc.0`, `1.31.0-beta.2`,
`1.31.0-beta.1`, `1.31.0-beta.0`, `1.31.0-alpha.2`, `1.31.0-alpha.1`, `1.31.0-alpha.0`, `1.30.9`,
`1.30.8`, `1.30.7`, `1.30.6`. The newest entry by `created` is `1.30.9` (2026-12-02).

Following this file's GA-only rule (exclude `-rc*`, `-beta*`, `-alpha*`), the resolved chart is
**1.30.9** (appVersion `1.30.9`), not the `1.31.0-rc.0` that `[0]` happens to return.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `kindest/node` (Docker image) | v1.37.0 | https://hub.docker.com/v2/repositories/kindest/node/tags |
| `argo-cd` Helm chart (app v3.6.4) | 10.20.4 | https://argoproj.github.io/argo-helm/index.yaml |
| `base` Istio Helm chart (app 1.30.9) | 1.30.9 | https://istio-release.storage.googleapis.com/charts/index.yaml |

## P21 — Istio and test tooling versions (resolved 2026-12-05)

### Istio Helm charts — base, istiod, ztunnel, cni

Source URL: https://istio-release.storage.googleapis.com/charts/index.yaml

Command:

```powershell
$s=Invoke-RestMethod "https://istio-release.storage.googleapis.com/charts/index.yaml"
$s.entries.base[0].version
$s.entries.istiod[0].version
$s.entries.ztunnel[0].version
$s.entries.cni[0].version
```

Output of that command as written on this machine (2026-12-05):

```text
InvalidOperation: Cannot index into a null array.
base=
InvalidOperation: Cannot index into a null array.
istiod=
InvalidOperation: Cannot index into a null array.
ztunnel=
InvalidOperation: Cannot index into a null array.
cni=
```

The index is YAML, so `Invoke-RestMethod` returns the body as raw text and `$s.entries` is null (the
same note as the P20 Argo CD section). The identical text was parsed per chart — the first
`version:` line under each top-level chart key — which is `entries.<chart>[0].version`:

```text
base    1.31.0-rc.0   (245 versions)
istiod  1.31.0-rc.0   (245 versions)
ztunnel 1.31.0-rc.0   (170 versions)
cni     1.31.0-rc.0   (245 versions)
```

All four charts agree on `1.31.0-rc.0`, but that is a **pre-release**. In the same four lists the
newest GA version is `1.30.9` (no `1.31.0` GA exists in the index). Per this file's GA-only rule and
Samet's decision (2026-12-05), the recorded version is **1.30.9** for all four charts, not the
`1.31.0-rc.0` that `[0]` returns.

```text
base    version=1.30.9 appVersion=1.30.9 created=2026-12-02T15:06:59.05620983Z
istiod  version=1.30.9 appVersion=1.30.9 created=2026-12-02T15:06:59.058961873Z
ztunnel version=1.30.9 appVersion=1.30.9 created=2026-12-02T15:06:59.059443213Z
cni     version=1.30.9 appVersion=1.30.9 created=2026-12-02T15:06:59.056896037Z
```

| Chart | Version | appVersion | Source URL |
| --- | --- | --- | --- |
| `base` | 1.30.9 | 1.30.9 | https://istio-release.storage.googleapis.com/charts/index.yaml |
| `istiod` | 1.30.9 | 1.30.9 | https://istio-release.storage.googleapis.com/charts/index.yaml |
| `ztunnel` | 1.30.9 | 1.30.9 | https://istio-release.storage.googleapis.com/charts/index.yaml |
| `cni` | 1.30.9 | 1.30.9 | https://istio-release.storage.googleapis.com/charts/index.yaml |

**Amendment (2026-12-14): helm repository moved.** Istio retired its GCP-hosted release
infrastructure (charts removed from `istio-release.storage.googleapis.com` on 2026-12-16; access
already denied during the December scream tests - `403 Forbidden` on `charts/index.yaml`).
All chart versions are now served from `https://blob.istio.io/istio-release/charts` (verified:
index lists `base` 1.30.9 and `helm show chart base --repo https://blob.istio.io/istio-release/charts
--version 1.30.9` succeeds). `scripts/istio-up.ps1` (`$chartRepo`) and the matching needle in
`scripts/verify_p21.ps1` were updated to the blob URL; chart versions above are unchanged and
standalone `verify p21` passes (9 OK) against the new repository.

### curl test image (`curlimages/curl`)

Source URL: https://hub.docker.com/v2/repositories/curlimages/curl/tags?page_size=100&ordering=last_updated

Command:

```powershell
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/curlimages/curl/tags?page_size=100&ordering=last_updated").results.name
```

Output (86 names returned; first 10 by `last_updated`):

```text
latest, 8.23.0, 8.22.0, 8.21.0, 8.20.0, 8.19.0, 8.18.0, 8.17.0,
sha256-463eaf6072688fe96ac64fa623fe73e1dbe25d8ad6c34404a669ad3ce1f104b6.sig, 8.16.0
```

Filter: keep only `^\d+\.\d+\.\d+$` — this drops `latest`, any `rc`/`beta`/`alpha` tag and the
digest/`.sig` names — leaving 60 stable numeric tags. Sorted as semver, the highest is **8.23.0**
(next: 8.22.0, 8.21.0, 8.20.0, 8.19.0).

| Artifact | Version | Source URL |
| --- | --- | --- |
| `curlimages/curl` (Docker image) | 8.23.0 | https://hub.docker.com/v2/repositories/curlimages/curl/tags |

## P22 — gRPC, protobuf and GraphQL tooling versions (resolved 2026-12-08)

GA rule from the top of this file: exclude `-M*`, `-RC*`, `-beta*`, `-alpha*`, `-rc*`. Each artifact
below was read from Maven Central `maven-metadata.xml`; the `<release>` element is recorded as
evidence, and where it is a pre-release the newest GA version is used instead.

### a. `io.grpc:grpc-bom`

Source URL: https://repo1.maven.org/maven2/io/grpc/grpc-bom/maven-metadata.xml

Command:

```powershell
$m=Invoke-WebRequest 'https://repo1.maven.org/maven2/io/grpc/grpc-bom/maven-metadata.xml' -UseBasicParsing
([xml]$m.Content).metadata.versioning.release
([xml]$m.Content).metadata.versioning.versions.version | Select-Object -Last 5
```

Output:

```text
1.86.0
1.84.2, 1.84.3, 1.85.0, 1.85.1, 1.86.0
```

156 versions; `<release>` is already GA, so GA = release. Next: 1.85.1, 1.85.0, 1.84.3, 1.84.2.

**Version: 1.86.0**

### b. `com.google.protobuf:protobuf-java`

Source URL: https://repo1.maven.org/maven2/com/google/protobuf/protobuf-java/maven-metadata.xml

Command:

```powershell
$v=@(([xml](Invoke-WebRequest 'https://repo1.maven.org/maven2/com/google/protobuf/protobuf-java/maven-metadata.xml' -UseBasicParsing).Content).metadata.versioning.versions.version)
([xml](Invoke-WebRequest 'https://repo1.maven.org/maven2/com/google/protobuf/protobuf-java/maven-metadata.xml' -UseBasicParsing).Content).metadata.versioning.release
$v | Where-Object { $_ -match '^\d+(\.\d+)+$' } | Sort-Object { [version]$_ } -Descending | Select-Object -First 5
$v | Select-Object -Last 4
```

Output:

```text
4.37.0-RC3
4.36.2
4.36.1
4.36.0
4.35.1
4.35.0
4.36.0, 4.36.1, 4.36.2, 4.37.0-RC1, 4.37.0-RC3
```

223 versions, 75 of them lettered (`-RC*`, beta/alpha). `<release>` is **`4.37.0-RC3`, a
pre-release**, so it is not used; the newest GA is **4.36.2**.

**Version: 4.36.2**

### c. `io.github.ascopes:protobuf-maven-plugin`

Source URL: https://repo1.maven.org/maven2/io/github/ascopes/protobuf-maven-plugin/maven-metadata.xml

Command:

```powershell
$m=Invoke-WebRequest 'https://repo1.maven.org/maven2/io/github/ascopes/protobuf-maven-plugin/maven-metadata.xml' -UseBasicParsing
$m.StatusCode
([xml]$m.Content).metadata.versioning.release
([xml]$m.Content).metadata.versioning.versions.version | Select-Object -Last 5
```

Output:

```text
200
5.1.13
5.1.9, 5.1.10, 5.1.11, 5.1.12, 5.1.13
```

HTTP **200** — the coordinate exists, no 404 and no fallback to another plugin. 138 versions;
`<release>` is GA. Next: 5.1.12, 5.1.11, 5.1.10, 5.1.9.

**Version: 5.1.13**

### d. `kr.motd.maven:os-maven-plugin`

Source URL: https://repo1.maven.org/maven2/kr/motd/maven/os-maven-plugin/maven-metadata.xml

Command:

```powershell
([xml](Invoke-WebRequest 'https://repo1.maven.org/maven2/kr/motd/maven/os-maven-plugin/maven-metadata.xml' -UseBasicParsing).Content).metadata.versioning.versions.version
```

Output (all 17 versions, in publication order):

```text
1.0.0, 1.1.0, 1.1.1, 1.1.2, 1.2.0.Final, 1.2.1.Final, 1.2.2.Final, 1.2.3.Final, 1.3.0.Final,
1.4.0.Final, 1.4.1.Final, 1.5.0.Final, 1.6.0, 1.6.1, 1.6.2, 1.7.0, 1.7.1
```

`<release>` = 1.7.1. The `.Final` entries are 1.2.0–1.5.0 (older than 1.7.1), so they do not compete.

**Version: 1.7.1**

### Note: Spring GraphQL

`spring-boot-starter-graphql` and Spring GraphQL come from the Spring Boot BOM
(`org.springframework.boot:spring-boot-starter-parent` **4.1.2**, see "## Resolved" above) and are
therefore not resolved as separate artifacts here.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `io.grpc:grpc-bom` | 1.86.0 | https://repo1.maven.org/maven2/io/grpc/grpc-bom/maven-metadata.xml |
| `com.google.protobuf:protobuf-java` | 4.36.2 | https://repo1.maven.org/maven2/com/google/protobuf/protobuf-java/maven-metadata.xml |
| `io.github.ascopes:protobuf-maven-plugin` | 5.1.13 | https://repo1.maven.org/maven2/io/github/ascopes/protobuf-maven-plugin/maven-metadata.xml |
| `kr.motd.maven:os-maven-plugin` | 1.7.1 | https://repo1.maven.org/maven2/kr/motd/maven/os-maven-plugin/maven-metadata.xml |

## P23 — LocalStack and AWS SDK versions (resolved 2026-12-08)

### a. LocalStack image (`localstack/localstack`)

Source URL: https://hub.docker.com/v2/repositories/localstack/localstack/tags?page_size=100&ordering=last_updated

Command (exactly as run):

```powershell
$t=(Invoke-RestMethod "https://hub.docker.com/v2/repositories/localstack/localstack/tags?page_size=100&ordering=last_updated").results.name
Write-Output "count=$($t.Count)"
Write-Output "first15=$(($t[0..14]) -join ', ')"
$stable=@($t | Where-Object { $_ -match '^\d+\.\d+\.\d+$' } | Sort-Object { [version]$_ } -Descending)
Write-Output "stable_count=$($stable.Count)"
Write-Output "highest_stable=$($stable[0])"
Write-Output "stable_top8=$(($stable[0..7]) -join ', ')"
```

Output:

```text
count=100
first15=dev, dev-arm64, dev-amd64, 2026.11.2, 2026.11, 2026, stable, latest, 2026.11.2-arm64, 2026.11-arm64, 2026-arm64, stable-arm64, latest-arm64, 2026.11.2-amd64, 2026.11-amd64
stable_count=18
highest_stable=2026.11.2
stable_top8=2026.11.2, 2026.11.1, 2026.11.0, 2026.10.8, 2026.10.7, 2026.10.6, 2026.10.5, 2026.10.4
```

Filter: keep only `^\d+\.\d+\.\d+$` - this drops `latest`, `stable`, `dev`, `fusion`, every
`-arm64` / `-amd64` / `-bigdata` variant and any `rc` / `beta` / `alpha` tag - leaving 18 stable
numeric tags. Sorted as semver:

```text
2026.11.2, 2026.11.1, 2026.11.0, 2026.10.8, 2026.10.7, 2026.10.6, 2026.10.5, 2026.10.4
```

LocalStack uses CalVer, so the newest-by-date tag is also the highest version; the 2-part tags
(`2026.11`, `2026.10`, `2026`) rank below `2026.11.2` anyway. Highest stable numeric tag:
**2026.11.2**.

**Version: 2026.11.2**

### b. AWS SDK for Java v2 BOM (`software.amazon.awssdk:bom`)

Source URL: https://repo1.maven.org/maven2/software/amazon/awssdk/bom/maven-metadata.xml

Command (exactly as run):

```powershell
$m=Invoke-WebRequest 'https://repo1.maven.org/maven2/software/amazon/awssdk/bom/maven-metadata.xml' -UseBasicParsing
$x=[xml]$m.Content
Write-Output "STATUS=$($m.StatusCode) count=$(@($x.metadata.versioning.versions.version).Count) release=$($x.metadata.versioning.release)"
$v=@($x.metadata.versioning.versions.version)
$ga=@($v | Where-Object { $_ -match '^\d+(\.\d+)+$' } | Sort-Object { [version]$_ } -Descending)
Write-Output "newestGA=$($ga[0]) top5=$(($ga[0..4]) -join ', ')"
Write-Output "last8raw=$(($v | Select-Object -Last 8) -join ', ')"
Write-Output "lettered=$(($v | Where-Object { $_ -match '[A-Za-z]' } | Select-Object -Last 6) -join ', ')"
```

Output:

```text
STATUS=200 count=1907 release=2.60.1
newestGA=2.60.1 top5=2.60.1, 2.60.0, 2.59.16, 2.59.15, 2.59.14
last8raw=2.59.11, 2.59.12, 2.59.13, 2.59.14, 2.59.15, 2.59.16, 2.60.0, 2.60.1
lettered=2.0.0-preview-8, 2.0.0-preview-9, 2.0.0-preview-10, 2.0.0-preview-11, 2.0.0-preview-12, 2.0.0-preview-13
```

1907 versions; `<release>` is **2.60.1**, already GA (the only lettered entries are the old
`2.0.0-preview-*`). Next: 2.60.0, 2.59.16, 2.59.15, 2.59.14.

**Version: 2.60.1**

### Note

Use AWS SDK v2 programmatically with an **endpoint override** for LocalStack. There is **no real AWS
account** - nothing in this repository may call AWS. The Testcontainers LocalStack module comes from
the existing Testcontainers BOM (`org.testcontainers:testcontainers` 2.0.5, see "## Resolved" above)
and is not versioned separately here.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `localstack/localstack` (Docker image) | 2026.11.2 | https://hub.docker.com/v2/repositories/localstack/localstack/tags |
| `software.amazon.awssdk:bom` | 2.60.1 | https://repo1.maven.org/maven2/software/amazon/awssdk/bom/maven-metadata.xml |

## P24 — MinIO (pgsty/silo fork), pgvector and Spring AI versions (resolved 2026-12-10)

### a. MinIO image — official Docker Hub repo deleted; `pgsty/silo` fork chosen by Samet

The specified source no longer exists:

```text
(Invoke-RestMethod "https://hub.docker.com/v2/repositories/minio/minio/tags?page_size=100&ordering=last_updated") -> 404 { "message": "object not found" }
```

Verified 2026-12-10 three ways (`Invoke-RestMethod`, `Invoke-WebRequest`, webfetch all 404;
`docker manifest inspect minio/minio:RELEASE.2025-09-07T16-13-09Z` -> denied). The whole
`minio/minio` repository was deleted from Docker Hub in September 2026, and `quay.io/minio/minio`
answers 401 to anonymous pulls. No version was invented and no registry was substituted silently:
Samet chose the publicly pullable community fork `pgsty/silo` (Pigsty) on 2026-12-10, which keeps
the `RELEASE.*` naming. This is a fork, **not** the official `minio/minio` image — that provenance
change is the decision recorded here. (`cgr.dev/chainguard/minio` was rejected: `latest` only.)

Source URL (fork): https://hub.docker.com/v2/repositories/pgsty/silo/tags?page_size=100&ordering=last_updated

Command (exactly as run):

```powershell
$t=(Invoke-RestMethod "https://hub.docker.com/v2/repositories/pgsty/silo/tags?page_size=100&ordering=last_updated").results.name
Write-Output "count=$($t.Count)"
Write-Output "first20=$(($t[0..19]) -join ', ')"
$stable=@($t | Where-Object { $_ -match '^RELEASE\.\d{4}-\d{2}-\d{2}T\d{2}-\d{2}-\d{2}Z$' } | Sort-Object -Descending)
Write-Output "stable_count=$($stable.Count)"
Write-Output "newest_stable=$($stable[0])"
Write-Output "stable_top10=$(($stable[0..9]) -join ', ')"
Write-Output "excluded_sample=$(($t | Where-Object { $_ -notmatch '^RELEASE\.\d{4}-\d{2}-\d{2}T\d{2}-\d{2}-\d{2}Z$' } | Select-Object -First 12) -join ', ')"
```

Output:

```text
count=60
first20=distroless, RELEASE.2026-12-07T07-00-00Z-distroless, latest, RELEASE.2026-12-07T07-00-00Z, distroless-arm64, RELEASE.2026-12-07T07-00-00Z-distroless-arm64, distroless-amd64, RELEASE.2026-12-07T07-00-00Z-distroless-amd64, latest-arm64, RELEASE.2026-12-07T07-00-00Z-arm64, latest-amd64, RELEASE.2026-12-07T07-00-00Z-amd64, RELEASE.2026-11-12T00-00-00Z-distroless, RELEASE.2026-11-12T00-00-00Z, RELEASE.2026-11-12T00-00-00Z-distroless-arm64, RELEASE.2026-11-12T00-00-00Z-distroless-amd64, RELEASE.2026-11-12T00-00-00Z-arm64, RELEASE.2026-11-12T00-00-00Z-amd64, RELEASE.2026-11-09T00-00-00Z-distroless, RELEASE.2026-11-09T00-00-00Z
stable_count=9
newest_stable=RELEASE.2026-12-07T07-00-00Z
stable_top10=RELEASE.2026-12-07T07-00-00Z, RELEASE.2026-11-12T00-00-00Z, RELEASE.2026-11-09T00-00-00Z, RELEASE.2026-10-26T00-00-00Z, RELEASE.2026-10-18T00-00-00Z, RELEASE.2026-10-15T00-00-00Z, RELEASE.2026-09-16T00-00-00Z, RELEASE.2026-09-03T13-18-01Z, RELEASE.2026-08-06T00-00-00Z
excluded_sample=distroless, RELEASE.2026-12-07T07-00-00Z-distroless, latest, distroless-arm64, RELEASE.2026-12-07T07-00-00Z-distroless-arm64, distroless-amd64, RELEASE.2026-12-07T07-00-00Z-distroless-amd64, latest-arm64, RELEASE.2026-12-07T07-00-00Z-arm64, latest-amd64, RELEASE.2026-12-07T07-00-00Z-amd64, RELEASE.2026-11-12T00-00-00Z-distroless
```

Filter: keep only `^RELEASE\.\d{4}-\d{2}-\d{2}T\d{2}-\d{2}-\d{2}Z$` - this drops `latest`,
`distroless` and every `-arm64` / `-amd64` / `-distroless` variant - leaving 9 stable RELEASE tags.
Sorted descending, the newest is **RELEASE.2026-12-07T07-00-00Z**
(next: RELEASE.2026-11-12T00-00-00Z).

**Version: RELEASE.2026-12-07T07-00-00Z** (image `pgsty/silo:RELEASE.2026-12-07T07-00-00Z`)

### b. pgvector image for PostgreSQL 19 (`pgvector/pgvector`)

Source URL: https://hub.docker.com/v2/repositories/pgvector/pgvector/tags?page_size=100&ordering=last_updated

Command (exactly as run):

```powershell
$t=(Invoke-RestMethod "https://hub.docker.com/v2/repositories/pgvector/pgvector/tags?page_size=100&ordering=last_updated").results.name
Write-Output "count=$($t.Count)"
Write-Output "first15=$(($t[0..14]) -join ', ')"
$stable=@($t | Where-Object { $_ -match '^\d+\.\d+\.\d+-pg19$' })
Write-Output "stable_pg19_exact=$($stable -join ', ')"
$sorted=@($stable | Sort-Object { [version]($_ -replace '-pg19$','') } -Descending)
Write-Output "highest_stable_pg19=$($sorted[0])"
Write-Output "stable_pg19_sorted=$(($sorted) -join ', ')"
Write-Output "pg19_all=$(($t | Where-Object { $_ -match 'pg19' }) -join ', ')"
```

Output:

```text
count=100
first15=1.0.0-pg19, pg19, 1.0.0-pg19-trixie, pg19-trixie, 1.0.0-pg18, pg18, 1.0.0-pg18-trixie, pg18-trixie, 1.0.0-pg17, pg17, 1.0.0-pg17-trixie, pg17-trixie, 1.0.0-pg16, pg16, 1.0.0-pg16-trixie
stable_pg19_exact=1.0.0-pg19, 0.8.7-pg19
highest_stable_pg19=1.0.0-pg19
stable_pg19_sorted=1.0.0-pg19, 0.8.7-pg19
pg19_all=1.0.0-pg19, pg19, 1.0.0-pg19-trixie, pg19-trixie, 1.0.0-pg19-bookworm, pg19-bookworm, 0.8.7-pg19-trixie, 0.8.7-pg19-bookworm, 0.8.7-pg19
```

A pg19 tag exists, so the stop condition did not trigger and PostgreSQL is **not** downgraded.
Filter: keep only `^\d+\.\d+\.\d+-pg19$` - this drops the floating `pg19` tag, the
`-trixie` / `-bookworm` OS variants and every pg15–pg18 build - leaving 2 stable tags.
Highest: **1.0.0-pg19** (next: 0.8.7-pg19).

**Version: 1.0.0-pg19**

### c. Spring AI BOM (`org.springframework.ai:spring-ai-bom`)

Source URL: https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-bom/maven-metadata.xml

Command (exactly as run):

```powershell
$m=Invoke-WebRequest 'https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-bom/maven-metadata.xml' -UseBasicParsing
$x=[xml]$m.Content
$v=@($x.metadata.versioning.versions.version)
Write-Output "STATUS=$($m.StatusCode) count=$($v.Count) release=$($x.metadata.versioning.release) latest=$($x.metadata.versioning.latest)"
Write-Output "last10raw=$(($v | Select-Object -Last 10) -join ', ')"
$ga=@($v | Where-Object { $_ -match '^\d+(\.\d+)+$' } | Sort-Object { [version]$_ } -Descending)
Write-Output "GA_count=$($ga.Count) newestGA=$($ga[0])"
Write-Output "GA_top6=$(($ga[0..5]) -join ', ')"
Write-Output "nonGA_tail=$(($v | Where-Object { $_ -notmatch '^\d+(\.\d+)+$' } | Select-Object -Last 8) -join ', ')"
```

Output:

```text
STATUS=200 count=47 release=2.1.0 latest=2.1.0
last10raw=2.0.0-RC1, 2.0.0-RC2, 2.0.0, 2.0.1, 2.0.2, 2.0.3, 2.1.0-M1, 2.1.0-RC1, 2.1.0-RC2, 2.1.0
GA_count=24 newestGA=2.1.0
GA_top6=2.1.0, 2.0.3, 2.0.2, 2.0.1, 2.0.0, 1.1.8
nonGA_tail=2.0.0-M6, 2.0.0-M7, 2.0.0-M8, 2.0.0-RC1, 2.0.0-RC2, 2.1.0-M1, 2.1.0-RC1, 2.1.0-RC2
```

47 versions, 24 of them GA. A GA exists, so the stop condition did not trigger; `<release>` is
already GA. The `-M*` / `-RC*` entries (e.g. `2.1.0-RC2`) are excluded. Next GA: 2.0.3, 2.0.2,
2.0.1, 2.0.0.

**Version: 2.1.0**

### Note: ONNX Runtime and DJL tokenizers

ONNX Runtime and DJL tokenizers arrive transitively via `spring-ai-transformers` and are therefore
not resolved as separate artifacts here.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `pgsty/silo` (Docker image, MinIO fork; official `minio/minio` deleted from Docker Hub) | RELEASE.2026-12-07T07-00-00Z | https://hub.docker.com/v2/repositories/pgsty/silo/tags |
| `pgvector/pgvector` (Docker image) | 1.0.0-pg19 | https://hub.docker.com/v2/repositories/pgvector/pgvector/tags |
| `org.springframework.ai:spring-ai-bom` | 2.1.0 | https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-bom/maven-metadata.xml |

## P24 — Local embedding model files (all-MiniLM-L6-v2, ONNX) for TransformersEmbeddingModel

Used by the `knowledge` module (profile `rag`, ADR 0012) through Spring AI `TransformersEmbeddingModel`:
a local ONNX sentence-embedding model (384 dimensions), no external AI API, no API key. Downloaded by
`scripts/fetch-model.ps1` into `target/models/all-MiniLM-L6-v2/` (gitignored, never committed).

The URLs point at the public Hugging Face repository `sentence-transformers/all-MiniLM-L6-v2`. The
SHA-256 column is the pin: the script refuses any file whose hash differs. **`pending`** means the hash
has not been recorded yet - the company sandbox cannot download, so no hash was invented. The first local
run records it, once:

```powershell
pwsh -NoProfile -File scripts/fetch-model.ps1 -Record
```

That run downloads both files, writes their SHA-256 into the two rows below (replacing `pending`) and
prints them; commit VERSIONS.md afterwards. Every later run (verify_p24, CI) verifies against the recorded
hash and fails on a mismatch or while a row still says `pending`.

| File | SHA-256 | Source URL |
| --- | --- | --- |
| `all-MiniLM-L6-v2/model.onnx` | 6fd5d72fe4589f189f8ebc006442dbb529bb7ce38f8082112682524616046452 | https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/resolve/main/onnx/model.onnx |
| `all-MiniLM-L6-v2/tokenizer.json` | be50c3628f2bf5bb5e3a7f17b1f74611b2561a3a27eeab05e5aa30f411572037 | https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/resolve/main/tokenizer.json |

## P25 — JSON schema validator and Spring AI MCP/chat versions (resolved 2026-12-10)

### a. `com.networknt:json-schema-validator`

Source URL: https://repo1.maven.org/maven2/com/networknt/json-schema-validator/maven-metadata.xml

Command (exactly as run):

```powershell
$m=Invoke-WebRequest 'https://repo1.maven.org/maven2/com/networknt/json-schema-validator/maven-metadata.xml' -UseBasicParsing
$x=[xml]$m.Content
$v=@($x.metadata.versioning.versions.version)
Write-Output "STATUS=$($m.StatusCode) count=$($v.Count) release=$($x.metadata.versioning.release) latest=$($x.metadata.versioning.latest)"
$ga=@($v | Where-Object { $_ -match '^\d+(\.\d+)+$' } | Sort-Object { [version]$_ } -Descending)
Write-Output "GA_count=$($ga.Count) newestGA=$($ga[0]) top6=$(($ga[0..5]) -join ', ')"
Write-Output "last8raw=$(($v | Select-Object -Last 8) -join ', ')"
Write-Output "lettered_count=$(@($v | Where-Object { $_ -match '[A-Za-z]' }).Count)"
```

Output:

```text
STATUS=200 count=155 release=3.0.9 latest=3.0.9
GA_count=155 newestGA=3.0.9 top6=3.0.9, 3.0.8, 3.0.7, 3.0.6, 3.0.5, 3.0.4
last8raw=3.0.2, 3.0.3, 3.0.4, 3.0.5, 3.0.6, 3.0.7, 3.0.8, 3.0.9
lettered_count=0
```

155 versions, every one of them numeric (0 lettered `-M*` / `-RC*` / beta / alpha entries), so there
is nothing to exclude: `<release>` **3.0.9** is already GA and equals the newest GA.
Next: 3.0.8, 3.0.7, 3.0.6, 3.0.5, 3.0.4.

**Version: 3.0.9**

### b. Spring AI artifacts under the pinned BOM 2.1.0

Both coordinates were checked at the exact URLs given - HTTP **200** for each (no 404, stop
condition not triggered, no artifact name substituted from memory). Each metadata version list
contains **2.1.0**, i.e. the version managed by the pinned `org.springframework.ai:spring-ai-bom`
**2.1.0** (P24 above), and `<release>` / `<latest>` / newest GA are all 2.1.0 for both.

Source URLs:

- https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-starter-mcp-server-webmvc/maven-metadata.xml
- https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-client-chat/maven-metadata.xml

Command (exactly as run):

```powershell
$urls=[ordered]@{'spring-ai-starter-mcp-server-webmvc'='https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-starter-mcp-server-webmvc/maven-metadata.xml';'spring-ai-client-chat'='https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-client-chat/maven-metadata.xml'}
foreach($k in $urls.Keys){ try{ $m=Invoke-WebRequest $urls[$k] -UseBasicParsing; $x=[xml]$m.Content; $v=@($x.metadata.versioning.versions.version); $ga=@($v | Where-Object { $_ -match '^\d+(\.\d+)+$' } | Sort-Object { [version]$_ } -Descending); Write-Output "[$k] STATUS=$($m.StatusCode) count=$($v.Count) release=$($x.metadata.versioning.release) latest=$($x.metadata.versioning.latest) has2.1.0=$($v -contains '2.1.0') newestGA=$($ga[0]) GA_top6=$(($ga[0..5]) -join ', ')"; Write-Output "[$k] last6raw=$(($v | Select-Object -Last 6) -join ', ')" } catch { Write-Output "[$k] ERROR=$($_.Exception.Message) status=$($_.Exception.Response.StatusCode.value__)" } }
```

Output:

```text
[spring-ai-starter-mcp-server-webmvc] STATUS=200 count=45 release=2.1.0 latest=2.1.0 has2.1.0=True newestGA=2.1.0 GA_top6=2.1.0, 2.0.3, 2.0.2, 2.0.1, 2.0.0, 1.1.8
[spring-ai-starter-mcp-server-webmvc] last6raw=2.0.2, 2.0.3, 2.1.0-M1, 2.1.0-RC1, 2.1.0-RC2, 2.1.0
[spring-ai-client-chat] STATUS=200 count=45 release=2.1.0 latest=2.1.0 has2.1.0=True newestGA=2.1.0 GA_top6=2.1.0, 2.0.3, 2.0.2, 2.0.1, 2.0.0, 1.1.8
[spring-ai-client-chat] last6raw=2.0.2, 2.0.3, 2.1.0-M1, 2.1.0-RC1, 2.1.0-RC2, 2.1.0
```

- **`org.springframework.ai:spring-ai-starter-mcp-server-webmvc` = 2.1.0** (45 versions; the
  `2.1.0-M1` / `2.1.0-RC1` / `2.1.0-RC2` pre-releases are excluded by the GA filter).
- **`org.springframework.ai:spring-ai-client-chat` = 2.1.0** (45 versions; same GA picture).

**Versions: 2.1.0 / 2.1.0** (both as managed by the pinned Spring AI BOM, see the note below)

### Note: Spring AI BOM

MCP server and chat client come from the Spring AI BOM (`org.springframework.ai:spring-ai-bom`
2.1.0, P24 above): their versions are managed by that BOM import and are not pinned separately in
the poms. `com.networknt:json-schema-validator` is not part of that BOM and is pinned on its own
above. **No external LLM API, no API key, no account anywhere in this phase.**

| Artifact | Version | Source URL |
| --- | --- | --- |
| `com.networknt:json-schema-validator` | 3.0.9 | https://repo1.maven.org/maven2/com/networknt/json-schema-validator/maven-metadata.xml |
| `org.springframework.ai:spring-ai-starter-mcp-server-webmvc` | 2.1.0 (via Spring AI BOM) | https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-starter-mcp-server-webmvc/maven-metadata.xml |
| `org.springframework.ai:spring-ai-client-chat` | 2.1.0 (via Spring AI BOM) | https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-client-chat/maven-metadata.xml |

## P26 — Langfuse and ClickHouse versions (resolved 2026-12-11)

### a+b. Langfuse app and worker (`langfuse/langfuse`, `langfuse/langfuse-worker`) — same version

Source URLs:

- https://hub.docker.com/v2/repositories/langfuse/langfuse/tags?page_size=100&ordering=last_updated
- https://hub.docker.com/v2/repositories/langfuse/langfuse-worker/tags?page_size=100&ordering=last_updated

Command (exactly as run):

```powershell
foreach($repo in @('langfuse/langfuse','langfuse/langfuse-worker')){ $t=(Invoke-RestMethod "https://hub.docker.com/v2/repositories/$repo/tags?page_size=100&ordering=last_updated").results.name; $stable=@($t | Where-Object { $_ -match '^v?\d+\.\d+\.\d+$' }); $sorted=@($stable | Sort-Object { [version]($_ -replace '^v','') } -Descending); Write-Output "[$repo] count=$($t.Count) stable3_count=$($stable.Count) highest=$($sorted[0])"; Write-Output "[$repo] top8=$(($sorted[0..7]) -join ', ')"; Write-Output "[$repo] first10=$(($t[0..9]) -join ', ')" }
```

Output:

```text
[langfuse/langfuse] count=100 stable3_count=33 highest=4.97.0
[langfuse/langfuse] top8=4.97.0, 4.96.0, 4.95.0, 4.94.0, 4.93.0, 4.92.0, 4.91.0, 4.90.0
[langfuse/langfuse] first10=latest, sha-730fc7e, 4.97, 4, 4.97.0, sha-1a25195, 4.96.0, 4.96, 4.95.0, 4.95
[langfuse/langfuse-worker] count=100 stable3_count=33 highest=4.97.0
[langfuse/langfuse-worker] top8=4.97.0, 4.96.0, 4.95.0, 4.94.0, 4.93.0, 4.92.0, 4.91.0, 4.90.0
[langfuse/langfuse-worker] first10=4.97, latest, 4, sha-730fc7e, 4.97.0, 4.96.0, sha-1a25195, 4.96, 4.95, 4.95.0
```

Filter: keep only `^v?\d+\.\d+\.\d+$` - this drops `latest`, the floating `4.97` / `4` tags, every
`sha-*` build tag and any rc/beta/alpha/dev tag - leaving 33 stable tags per image, with identical
top-8 lists. Both images therefore resolve to the **same** version, as required (no stop needed):
**4.97.0** (next: 4.96.0, 4.95.0, 4.94.0).

**Versions: 4.97.0 / 4.97.0**

### c. ClickHouse (`clickhouse/clickhouse-server`) — active pin **26.3.62.3** (amended 2026-12-11, ADR 0015)

#### c1. Active pin: 26.3.62.3 (Langfuse-tested LTS line)

**Version: 26.3.62.3** — this is the tag in the table below and in `platform/compose/llmobs.yml`.
Policy (ADR 0015): ClickHouse is pinned to the line the pinned Langfuse release is tested with, not to
the newest tag.

Evidence (local Windows, 2026-12-11; full record in `.agent/STATE.md` "P26 BLOCKED after 3 attempts"):

- **Upstream pin:** 26.3.62.3 is the exact `clickhouse/clickhouse-server` tag in the official
  `docker-compose.yml` of Langfuse v4.97.0, i.e. the line Langfuse tests that release against.
- **Migration accepted:** Langfuse ClickHouse migration 0048
  (`ALTER TABLE scores / dataset_run_items_rmt MODIFY SETTING enable_block_number_column = 1,
  enable_block_offset_column = 1`) succeeds on 26.3.62.3 (ephemeral probe container `ch-probe-263`,
  empty and non-empty table; container removed afterwards).
- **Requirement met:** Langfuse v4 self-hosting docs require ClickHouse >= 25.12; 26.3 satisfies it.
- **LTS:** `YY.3` is an LTS line per the ClickHouse version-numbering page cited in c2 (26.3 LTS
  supported until March 2027).
- **Tag exists:** https://hub.docker.com/v2/repositories/clickhouse/clickhouse-server/tags/26.3.62.3
  (HTTP 200).
- **End to end:** with 26.3.62.3 the Langfuse web container is healthy (`GET /api/public/health` 200),
  migrations complete, and verify p26 attempt 4 ingested trace `b3f67a7971bc53ccde367644207dd984`
  (4 events incl. `rota.ai.guardrail`) and stored 21 eval scores.
- **Approval:** Samet approved the repin on 2026-12-11, including removal of only the attempt-created,
  dirty `rota-clickhousedata` volume (test data only; every other volume kept).

#### c2. History: original resolution 26.8.61.11 (SUPERSEDED, kept as record)

This was the first resolution (highest tag of the 26.8 LTS line). It is no longer pinned anywhere.


Source URL: https://hub.docker.com/v2/repositories/clickhouse/clickhouse-server/tags?page_size=100&ordering=last_updated

No tag in the first 100 is literally marked `-lts`. Upstream ClickHouse documentation
(https://clickhouse.com/docs/resources/support-center/knowledge-base/general-faqs/clickhouse-version-numbering)
designates the `YY.3` and `YY.8` lines as LTS (example given there: `v26.8.2.7-lts`); 26.8 LTS is
supported until August 2027, while 26.11 is a regular monthly line. Highest-stable and LTS-line
therefore diverge, so this stopped and asked: Samet chose the **LTS line** on 2026-12-11.

Command (exactly as run):

```powershell
$t=(Invoke-RestMethod "https://hub.docker.com/v2/repositories/clickhouse/clickhouse-server/tags?page_size=100&ordering=last_updated").results.name
Write-Output "count=$($t.Count)"
Write-Output "lts_marked_tags=$(@($t | Where-Object { $_ -match '(?i)lts' }).Count)"
$plain=@($t | Where-Object { $_ -match '^\d+(\.\d+)+$' })
$sorted=@($plain | Sort-Object { [version]$_ } -Descending)
Write-Output "plain_count=$($plain.Count) highest_plain=$(($sorted[0..4]) -join ', ')"
$lts=@($sorted | Where-Object { $_ -match '^26\.8\.' })
Write-Output "lts_26.8_plain_count=$($lts.Count) highest_26.8=$(($lts[0..4]) -join ', ')"
```

Output:

```text
count=100
lts_marked_tags=0
plain_count=21 highest_plain=26.11.16.15, 26.11.16, 26.11.15.10, 26.11.15, 26.11
lts_26.8_plain_count=4 highest_26.8=26.8.61.11, 26.8.61, 26.8.60.11, 26.8.60
```

Filter: keep only plain `^\d+(\.\d+)+$` - this drops `head*`, `latest*` and every
`-alpine` / `-distroless` / `-ubuntu` variant - leaving 21 plain tags. Highest overall is
26.11.16.15 (regular line, **not** chosen); in the 26.8 LTS line there are 4 plain tags, highest
**26.8.61.11** (next: 26.8.61, 26.8.60.11, 26.8.60).

**Why it was superseded (failure evidence, first local `verify p26` run, 2026-12-11):**

- Langfuse 4.97.0 runs ClickHouse migration **0048**:
  `ALTER TABLE scores / dataset_run_items_rmt MODIFY SETTING enable_block_number_column = 1,
  enable_block_offset_column = 1`.
- clickhouse-server **26.8.61.11** rejects it with **Code 36 (BAD_ARGUMENTS)**: "these settings can be
  set only when the table is created" (reproduced with clickhouse-client inside the project's own
  container).
- Result: `schema_migrations` stays **dirty at version 48**; langfuse-web logs
  `Applying clickhouse migrations failed ... Dirty database version 48` and exits on every start
  (verify p26 attempt 1: smoke "web unreachable"; attempt 2: web HTTP 500).
- Conclusion: the newest LTS tag is not compatible with this Langfuse release; see c1 and ADR 0015.

### Note: self-hosted, no account

Langfuse is self-hosted, no external account. LangSmith adapter stays disabled by default and
requires an explicit opt-in key; no signup is forced.

| Artifact | Version | Source URL |
| --- | --- | --- |
| `langfuse/langfuse` (Docker image) | 4.97.0 | https://hub.docker.com/v2/repositories/langfuse/langfuse/tags |
| `langfuse/langfuse-worker` (Docker image) | 4.97.0 | https://hub.docker.com/v2/repositories/langfuse/langfuse-worker/tags |
| `clickhouse/clickhouse-server` (Docker image, LTS line) | 26.3.62.3 | https://hub.docker.com/v2/repositories/clickhouse/clickhouse-server/tags |

## P27 — Spring Cloud, Gateway, Gatling and JDK 27 concurrency versions (resolved 2026-12-11)

### a. Spring Cloud BOM (`org.springframework.cloud:spring-cloud-dependencies`) + Boot 4.1 compatibility

Source URL: https://repo1.maven.org/maven2/org/springframework/cloud/spring-cloud-dependencies/maven-metadata.xml

Command (exactly as run):

```powershell
$m=Invoke-WebRequest 'https://repo1.maven.org/maven2/org/springframework/cloud/spring-cloud-dependencies/maven-metadata.xml' -UseBasicParsing
$x=[xml]$m.Content
$v=@($x.metadata.versioning.versions.version)
Write-Output "STATUS=$($m.StatusCode) count=$($v.Count) release=$($x.metadata.versioning.release) latest=$($x.metadata.versioning.latest)"
$ga=@($v | Where-Object { $_ -match '^\d+(\.\d+)+$' } | Sort-Object { [version]$_ } -Descending)
Write-Output "GA_count=$($ga.Count) newestGA=$($ga[0]) top10=$(($ga[0..9]) -join ', ')"
Write-Output "last6raw=$(($v | Select-Object -Last 6) -join ', ')"
```

Output:

```text
STATUS=200 count=109 release=2026.0.0 latest=2026.0.0
GA_count=45 newestGA=2026.0.0 top10=2026.0.0, 2025.1.5, 2025.1.4, 2025.1.3, 2025.1.2, 2025.1.1, 2025.1.0, 2025.0.3, 2025.0.2, 2025.0.1
last6raw=2025.1.4, 2025.1.5, 2026.0.0-M1, 2026.0.0-RC1, 2026.0.0-RC2, 2026.0.0
```

Boot compatibility mapping, source URL: https://start.spring.io/actuator/info
(the full document was also fetched with
`Invoke-RestMethod "https://start.spring.io/actuator/info" | ConvertTo-Json -Depth 8`;
the `spring-cloud` entry of its `bom-ranges` is extracted here exactly as run):

```powershell
$info = Invoke-RestMethod "https://start.spring.io/actuator/info"
$info.'bom-ranges'.'spring-cloud' | ConvertTo-Json
```

Output:

```json
{
  "2025.1.5": "Spring Boot >=4.0.0 and <4.2.0-M1",
  "2026.0.0": "Spring Boot >=4.2.0-M1 and <4.3.0-M1"
}
```

The newest GA train **2026.0.0** declares only Boot `>=4.2.0-M1`, so it does not declare
compatibility with this project's pinned Spring Boot **4.1.2** - the stop condition in the brief.
Samet chose the mapping-declared compatible train on 2026-12-11: **2025.1.5** declares
`Spring Boot >=4.0.0 and <4.2.0-M1`, which includes 4.1.2. No train was guessed.

**Version: 2025.1.5** (chosen train; newest GA overall is 2026.0.0, not Boot-4.1 compatible)

### b. Gateway artifacts - existence check (both)

Source URLs:

- https://repo1.maven.org/maven2/org/springframework/cloud/spring-cloud-starter-gateway-server-webmvc/maven-metadata.xml
- https://repo1.maven.org/maven2/org/springframework/cloud/spring-cloud-starter-gateway/maven-metadata.xml

Command (exactly as run):

```powershell
$urls=[ordered]@{'spring-cloud-starter-gateway-server-webmvc'='https://repo1.maven.org/maven2/org/springframework/cloud/spring-cloud-starter-gateway-server-webmvc/maven-metadata.xml';'spring-cloud-starter-gateway'='https://repo1.maven.org/maven2/org/springframework/cloud/spring-cloud-starter-gateway/maven-metadata.xml'}
foreach($k in $urls.Keys){ try{ $m=Invoke-WebRequest $urls[$k] -UseBasicParsing; $x=[xml]$m.Content; $v=@($x.metadata.versioning.versions.version); $ga=@($v | Where-Object { $_ -match '^\d+(\.\d+)+$' } | Sort-Object { [version]$_ } -Descending); Write-Output "[$k] STATUS=$($m.StatusCode) count=$($v.Count) release=$($x.metadata.versioning.release) newestGA=$($ga[0]) GA_top6=$(($ga[0..5]) -join ', ')"; Write-Output "[$k] has2025.1-era(5.0.5/4.3.5)=$(($v -contains '5.0.5') -or ($v -contains '4.3.5')) last6raw=$(($v | Select-Object -Last 6) -join ', ')" } catch { Write-Output "[$k] ERROR=$($_.Exception.Message) status=$($_.Exception.Response.StatusCode.value__)" } }
```

Output:

```text
[spring-cloud-starter-gateway-server-webmvc] STATUS=200 count=21 release=5.1.0 newestGA=5.1.0 GA_top6=5.1.0, 5.0.5, 5.0.4, 5.0.3, 5.0.2, 5.0.1
[spring-cloud-starter-gateway-server-webmvc] has2025.1-era(5.0.5/4.3.5)=True last6raw=5.0.4, 5.0.5, 5.1.0-M1, 5.1.0-RC1, 5.1.0-RC2, 5.1.0
[spring-cloud-starter-gateway] STATUS=200 count=76 release=4.3.5 newestGA=4.3.5 GA_top6=4.3.5, 4.3.4, 4.3.3, 4.3.2, 4.3.1, 4.3.0
[spring-cloud-starter-gateway] has2025.1-era(5.0.5/4.3.5)=True last6raw=4.3.0, 4.3.1, 4.3.2, 4.3.3, 4.3.4, 4.3.5
```

**Both artifacts exist** (HTTP 200 each; no 404, nothing substituted). For the chosen 2025.1.5 train
the metadata lists are the `5.0.x` line for the webmvc starter (highest listed there: 5.0.5;
newest overall 5.1.0 belongs to the 2026.0 line) and `4.3.5` for the reactor starter. The exact
BOM-managed versions are taken from the `spring-cloud-dependencies` 2025.1.5 BOM at implementation
time; this step records existence under the pinned BOM line.

**Existence: both exist** (webmvc starter: 5.0.5-era line present; reactor starter: 4.3.5)

### c. Gatling (`io.gatling:gatling-maven-plugin`, `io.gatling.highcharts:gatling-charts-highcharts`)

Source URLs:

- https://repo1.maven.org/maven2/io/gatling/gatling-maven-plugin/maven-metadata.xml
- https://repo1.maven.org/maven2/io/gatling/highcharts/gatling-charts-highcharts/maven-metadata.xml

Command (exactly as run):

```powershell
$urls=[ordered]@{'gatling-maven-plugin'='https://repo1.maven.org/maven2/io/gatling/gatling-maven-plugin/maven-metadata.xml';'gatling-charts-highcharts'='https://repo1.maven.org/maven2/io/gatling/highcharts/gatling-charts-highcharts/maven-metadata.xml'}
foreach($k in $urls.Keys){ try{ $m=Invoke-WebRequest $urls[$k] -UseBasicParsing; $x=[xml]$m.Content; $v=@($x.metadata.versioning.versions.version); $ga=@($v | Where-Object { $_ -match '^\d+(\.\d+)+$' } | Sort-Object { [version]$_ } -Descending); Write-Output "[$k] STATUS=$($m.StatusCode) count=$($v.Count) release=$($x.metadata.versioning.release) newestGA=$($ga[0]) GA_top6=$(($ga[0..5]) -join ', ')"; Write-Output "[$k] last6raw=$(($v | Select-Object -Last 6) -join ', ')" } catch { Write-Output "[$k] ERROR=$($_.Exception.Message) status=$($_.Exception.Response.StatusCode.value__)" } }
```

Output:

```text
[gatling-maven-plugin] STATUS=200 count=134 release=4.22.4 newestGA=4.22.4 GA_top6=4.22.4, 4.22.3, 4.21.12, 4.21.11, 4.21.10, 4.21.9
[gatling-maven-plugin] last6raw=4.21.9, 4.21.10, 4.21.11, 4.21.12, 4.22.3, 4.22.4
[gatling-charts-highcharts] STATUS=200 count=110 release=3.16.1 newestGA=3.16.1 GA_top6=3.16.1, 3.16.0, 3.15.1, 3.15.0, 3.14.9, 3.14.8
[gatling-charts-highcharts] last6raw=3.14.8, 3.14.9, 3.15.0, 3.15.1, 3.16.0, 3.16.1
```

Both `<release>` values are already GA (next: plugin 4.22.3; charts 3.16.0).

**Versions: gatling-maven-plugin 4.22.4; gatling-charts-highcharts 3.16.1**

### d. JDK 27 `StructuredTaskScope` - still preview, do not use

JDK 27 javadoc, source URL:
https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/util/concurrent/StructuredTaskScope.html

The class documentation states verbatim:

```text
StructuredTaskScope is a preview API of the Java platform.
Programs can only use StructuredTaskScope when preview features are enabled.
Preview features may be removed in a future release, or upgraded to permanent features of the Java platform.
```

Every member on the page is likewise tagged `PREVIEW` (the interface itself, `Joiner`,
`Subtask`, `Configuration`, `CancelledByTimeoutException` and the `open`/`fork` methods).
Corroborated locally against the project's Temurin JDK 27 (`scripts/env.ps1`):

Command (exactly as run):

```powershell
. .\scripts\env.ps1 *> $null
javap -v java.util.concurrent.StructuredTaskScope 2>&1 | Select-Object -First 8
```

Output:

```text
Classfile jrt:/java.base/java/util/concurrent/StructuredTaskScope.class
  Last modified 26 Eki 2026; size 3833 bytes
  SHA-256 checksum 55a255fa312813a22cfb55e01e7c7cb1dc63af5668c314fc1d4be8418836ede2
  Compiled from "StructuredTaskScope.java"
public interface java.util.concurrent.StructuredTaskScope<T extends java.lang.Object, R extends java.lang.Object, R_X extends java.lang.Throwable> extends java.lang.AutoCloseable
  minor version: 0
  major version: 71
  flags: (0x0601) ACC_PUBLIC, ACC_INTERFACE, ACC_ABSTRACT
```

**Answer: `StructuredTaskScope` is still preview in JDK 27 - it is NOT used in P27**
(preview features require `--enable-preview` and may be removed; final status would need a
non-preview javadoc statement, which the JDK 27 page does not give).

| Artifact | Version | Source URL |
| --- | --- | --- |
| `org.springframework.cloud:spring-cloud-dependencies` | 2025.1.5 | https://repo1.maven.org/maven2/org/springframework/cloud/spring-cloud-dependencies/maven-metadata.xml |
| `org.springframework.cloud:spring-cloud-starter-gateway-server-webmvc` | 5.0.5 | https://repo1.maven.org/maven2/org/springframework/cloud/spring-cloud-starter-gateway-server-webmvc/maven-metadata.xml |
| `org.springframework.cloud:spring-cloud-starter-gateway` | 4.3.5 | https://repo1.maven.org/maven2/org/springframework/cloud/spring-cloud-starter-gateway/maven-metadata.xml |
| `io.gatling:gatling-maven-plugin` | 4.22.4 | https://repo1.maven.org/maven2/io/gatling/gatling-maven-plugin/maven-metadata.xml |
| `io.gatling.highcharts:gatling-charts-highcharts` | 3.16.1 | https://repo1.maven.org/maven2/io/gatling/highcharts/gatling-charts-highcharts/maven-metadata.xml |

## P28 — Demo GIF tooling versions (resolved 2026-12-12)

Both packages are **dev-only**, used to build the demo GIF from Playwright screenshots.
No runtime dependency is added to the web app.

### a. `gifenc`

Source URL: https://www.npmjs.com/package/gifenc

Command (exactly as run):

```powershell
npm view gifenc version
```

Output:

```text
1.0.3
```

Exit code 0 (npm 11.20.0, node v26.13.1).

**Version: 1.0.3**

### b. `upng-js`

Source URL: https://www.npmjs.com/package/upng-js

Command (exactly as run):

```powershell
npm view upng-js version
```

Output:

```text
2.1.0
```

Exit code 0 (npm 11.20.0, node v26.13.1).

**Version: 2.1.0**

| Artifact | Version | Source URL |
| --- | --- | --- |
| `gifenc` (npm, dev-only) | 1.0.3 | https://www.npmjs.com/package/gifenc |
| `upng-js` (npm, dev-only) | 2.1.0 | https://www.npmjs.com/package/upng-js |
