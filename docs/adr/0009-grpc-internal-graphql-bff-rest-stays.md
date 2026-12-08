# ADR 0009: gRPC for internal callers, a GraphQL BFF for external clients, REST stays for the current web

- Status: Proposed (P22; code written, not yet verified)
- Date: 2026-12-08
- Context phase: P22 (internal gRPC + GraphQL BFF)
- Related: `docs/contracts/openapi/rota.yaml` (REST), `docs/contracts/proto/rota.proto` (gRPC),
  `docs/contracts/graphql/rota.graphqls` (GraphQL), ADR 0005 (gates), ADR 0008 (mesh), `VERSIONS.md`
  (P22 pins: `io.grpc:grpc-bom` 1.86.0, `protobuf-java` 4.36.2, `protobuf-maven-plugin` 5.1.13)

## Context

Rota exposes the same three use cases (solve a fixture, repair a sick call, read a roster) over one
transport: the REST API in `docs/contracts/openapi/rota.yaml`, used by the web demo and the P08 E2E.

P22 adds two more callers, and they need different things:
- **Internal callers** (another service, a batch job, the saga or jobs workers if they ever leave the
  process) want a typed, versioned, compact contract with generated clients, and are never browsers.
- **External clients** (a future mobile app or a richer web UI) want one round trip that returns exactly
  the fields a screen needs, from a schema they can explore.

The domain and application modules are pure Java and stay that way (ArchUnit since P03/P06).

## Decision

### 1. One application layer, three thin transports

- **REST** (`bootstrap`, `RosterController`), **gRPC** (new module `grpc`) and **GraphQL** (new module
  `bff`) all call the same use cases: `SolveRoster`, `RepairSickCall`, `GetRoster`.
- **Each adapter only maps.** Arguments in, use case, view out. Validation (allowed fixtures, unsafe
  names) stays in the use cases, so all three transports refuse the same input with the same message.
- **Domain and application never see a transport.** ArchUnit (P22 test 5) forbids `io.grpc`,
  `com.google.protobuf`, `graphql`, `org.springframework.graphql` and the `grpc` / `bff` modules in
  `dev.rota.domain` and `dev.rota.application`. The two adapters do not depend on each other, on the
  solver or on any other adapter module.

### 2. gRPC is internal only

- **Contract-first:** `docs/contracts/proto/rota.proto`, package `rota.v1`, service `SolverService`
  with `Solve` and `Repair`.
  - The `grpc` module compiles it with `io.github.ascopes:protobuf-maven-plugin` (protoc 4.36.2 and
    `protoc-gen-grpc-java` 1.86.0, as in VERSIONS.md) into `grpc/target/generated-sources`.
  - **Stubs are never committed;** `verify_p22` fails if any appear under `grpc/src`.
- **Profile `grpc` only,** on **127.0.0.1:9090**:
  - the address is the loopback address, fixed in code and not configurable; only the port is a
    property;
  - plaintext, because the traffic never leaves the machine;
  - in Kubernetes, pod-to-pod traffic is mTLS through the ambient mesh (ADR 0008). Exposing gRPC
    across pods is a later change: it needs a Service port and an AuthorizationPolicy for the
    caller's principal.
- **Wired by hand like P10–P15** (`GrpcConfiguration`: grpc-netty-shaded `NettyServerBuilder`), with
  no gRPC Spring Boot starter. The P22 versions in VERSIONS.md cover grpc-java itself, not a starter.
- **Why gRPC and not REST for internal callers:**
  - a binary, schema-checked contract with generated clients in any language;
  - explicit field numbers for compatible evolution (`rota.v1`, add fields, never renumber);
  - deadlines and status codes built in.
- **Why internal only:** browsers cannot call gRPC without a proxy (gRPC-Web), and we do not want a
  second public surface to harden. Errors follow the REST hardening (P18):
  - an unknown fixture is `INVALID_ARGUMENT`, with the use case's message;
  - anything else is `INTERNAL`, with a fixed text; details go to the log only.

### 3. GraphQL is the external backend-for-frontend

- **Contract-first:** `docs/contracts/graphql/rota.graphqls`:
  - `Query { roster(id: ID!): Roster }`;
  - `Mutation { solve(fixture: String!): Roster, repair(fixture: String!): Roster }`.
- **The `bff` module packages the schema** onto the classpath at `bff/graphql/`, not at Spring Boot's
  default `classpath:graphql/`.
- **Profile `bff` only:**
  - `application-bff.properties` points `spring.graphql.schema.locations` at that folder, keeps
    `/graphql`, and enables GraphiQL;
  - without the profile, no schema is found, the GraphQL auto-configuration stays off, and `/graphql`
    and `/graphiql` do not exist. `DefaultProfileWiringTest` asserts this.
- **Spring GraphQL** (Spring Boot BOM) is used over the existing Spring MVC server, with annotated
  resolvers in `RosterGraphQlController`, registered only by `BffConfiguration`.
- **Why a GraphQL BFF for external clients:**
  - a client selects the fields it needs (a roster list screen does not need every assignment's
    reasons);
  - the schema is introspectable (GraphiQL in the bff profile);
  - one typed endpoint can grow per screen without new REST resources.
- **Errors:**
  - an unknown fixture is a GraphQL error with classification `BAD_REQUEST`;
  - an unknown roster id is `roster: null`;
  - anything else is Spring GraphQL's `INTERNAL_ERROR`, which carries no exception text.
- **Not yet in P22** (noted for the phase that opens `/graphql` beyond the machine): query depth and
  complexity limits, persisted queries, and an origin/CORS rule for `/graphql`. The P18 request filter
  covers `/api/**` only.

### 4. REST stays for the current web

- **The web demo and the P08 Playwright E2E keep using REST** (`/api/rosters/...`); nothing in `web/`
  changes. The default profile is unchanged:
  - no gRPC server, no GraphQL endpoint;
  - same beans, same REST contract;
  - `DefaultProfileWiringTest` and `RosterApiTest` guard this, and `verify p08` stays the browser
    check.
- **Why not move the web to GraphQL now:**
  - it works and is tested end to end;
  - the BFF is new and unproven in production;
  - switching transport and UI in one phase would hide which change broke what.

  Moving the web is a separate, reversible step once the BFF has the limits listed in section 3.

## Consequences

- **Two more modules** (`grpc`, `bff`), both listed before `bootstrap`, and two more profiles, which
  combine with any storage profile (`postgres`, ...). The same roster is reachable over REST, gRPC
  and GraphQL; P22 tests 1–4 assert the same mini/sick outcomes as `RosterApiTest`.
- **The build downloads protoc and protoc-gen-grpc-java** from Maven Central (per OS) through the
  protobuf plugin; CI and the local Windows build need that access.
- **Generated code is excluded from the Sonar analysis** of the `grpc` module
  (`sonar.exclusions=**/generated-sources/**`); hand-written code is analysed as before.
- **The bootstrap jar grows** (grpc-netty-shaded, graphql-java), including in the default profile,
  where both stay unused.
- **Unconfirmed until the first local build:** plugin parameter names, the Boot 4.1 GraphQL starter
  and properties, the resolved dependency versions and the GraphQL `Int` range. These are listed as
  UNVERIFIED in `.agent/QUESTIONS.md` P22 G1–G9.
