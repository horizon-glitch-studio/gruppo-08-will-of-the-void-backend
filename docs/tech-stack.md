# Will of the Void – Backend tech stack

The backend is a Java 25 application built with Spring Boot 4.1.3 and PostgreSQL 17. Most of the stack is required by the project brief; the rest are libraries chosen for persistence, security, testing and API documentation.

## Language and core tools

Java, Spring Boot and GitHub are required by the brief. The other choices are the standards of the Spring ecosystem, so all three team members can find documentation and examples without integrating unusual tools.

| Technology | Role | Why |
| --- | --- | --- |
| Java 25 | Server-side language | Required by the brief. |
| Spring Boot 4.1.3 | Framework for the REST API and the business logic | Required by the brief. It configures the web server, database access and security automatically, so the team's time goes into the game rules rather than the infrastructure. |
| Maven | Build and dependency management | The default tool of Spring Initializr. It lets the game engine live in a separate module, as the brief requires ("an isolated Java component"). |
| Spring Data JPA + Hibernate | Data access | Repositories generate the most common queries without hand-written SQL. Hibernate maps PostgreSQL `jsonb` columns directly. |
| Bean Validation (Jakarta Validation) | Input validation | Constraints are written as annotations on the DTOs (`@NotNull`, `@Size`, `@Min`), and Spring rejects invalid requests before they reach the business logic. |
| Swagger (Springdoc OpenAPI) | API documentation | Required by the brief. The documentation is generated from the code, so it stays in sync with the API as it changes, and the frontend team can try the endpoints from the browser. |
| JUnit 5 | Automated tests | Required by the brief for the game engine. It is built into Spring Boot and supports parameterised tests, useful to check all 12 faction relationships with a single test. |
| Docker | Local environment | All three developers run the same PostgreSQL version with one command, which removes "it works on my machine" problems. |
| Git, GitHub, GitHub Projects | Version control and task tracking | Required by the brief. GitHub Projects links tasks to pull requests, so each member's progress is visible. |

## Project dependencies

Each dependency covers a requirement of the brief or a feature the team decided on. Lombok is the only one added for convenience, justified by the time it saves.

| Dependency | Role | Why |
| --- | --- | --- |
| Spring Web | REST controllers, HTTP routes, JSON exchange | The portal talks to the frontend only through a REST API, as the brief requires. Spring Web handles routing, JSON conversion and response codes. |
| Spring Security + JWT | Stateless authentication, access control, ROLE_USER and ROLE_ADMIN roles | The JWT travels with every request, so the server keeps no sessions: this suits a separate frontend. The roles separate players from the backoffice administrators the brief requires. In the database the role is stored as USER or ADMIN; Spring Security adds the `ROLE_` prefix. |
| Spring Data JPA / Hibernate | Mapping between Java objects and tables | The 31 tables become Java entities. Transactions and pessimistic locks protect trades, where the brief requires that no card is lost or duplicated. |
| Spring Validation (Hibernate Validator) | Request validation and server-side constraints | The brief requires the portal to check deck constraints. Server-side validation is the only reliable kind, because client-side validation can be bypassed. |
| JUnit 5 & AssertJ | Testing the game engine | The brief requires the engine to be isolated and covered by JUnit tests. AssertJ makes assertions read like sentences, which helps when checking long battle logs and edge cases. |
| Lombok | Less boilerplate | Generates getters, setters, constructors and builders, so entities stay short and readable. The whole team must use it the same way, decided at the start. |
| Springdoc OpenAPI 3.2.0 (Swagger UI) | Interactive API documentation | The library that produces the Swagger documentation required by the brief and exposes both Swagger UI and an OpenAPI specification. |
| Flyway | Versioned database migrations | Applies the initial schema and every later structural or reference-data change in a deterministic order. |
| Spring OAuth2 Resource Server | JWT validation | Reads and validates Bearer access tokens while the application's JWT service handles issuance and refresh tokens. |
| Docker Compose | Reproducible environments | Starts PostgreSQL, the API and the Maven test container with the same configuration on every developer machine and in CI. |
| Testcontainers | Integration-test databases | Runs isolated PostgreSQL containers for API integration tests instead of depending on a developer's local database. |
| Brevo HTTP API | Transactional email | Sends verification and password-reset emails; a logging email sender is used locally when mail credentials are not configured. |
| JSON Schema Validator | Replay contract tests | Validates game replay responses against `docs/battle-viewer/battle-viewer.schema.json`. |

There is no WebSocket: challenges that cannot start immediately become requests that wait up to 48 hours, and the frontend reads them through the REST API.

## Database and persistence

The brief names MySQL; the team uses PostgreSQL because three game rules can be enforced directly by the database instead of only in the code.

| Technology | Role | Why |
| --- | --- | --- |
| PostgreSQL | Relational database | See the reasons below. The same locks (`SELECT ... FOR UPDATE`) and transactions as MySQL keep trades free of lost or duplicated cards. |
| Jackson | Conversion between Java objects and JSON | Serialises the battle replay (turn-by-turn log and deck copies) stored in `jsonb` columns, and sends it to the frontend as it is. It is already included in Spring Web. |

What PostgreSQL offers that the schema actually uses:

- **`jsonb`**: the battle log and the deck copies are stored in a binary format that is faster to read and can be queried if needed later.
- **Unique index on expressions**: a friendship between A and B cannot exist twice in opposite directions, thanks to an index on `LEAST` and `GREATEST` of the two player ids.
- **`timestamptz`**: timestamps are stored with their time zone, so deadlines (Wanderers after 7 days, trades after 48 hours, challenge requests after 48 hours, protection after attacks, the opponent list cooldown) do not depend on the server's time zone.

PostgreSQL is free and as well supported by Spring Boot as MySQL. The switch from MySQL has been confirmed.
