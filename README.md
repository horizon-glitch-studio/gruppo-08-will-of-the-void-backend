# Will of the Void – Backend

Backend for **Will of the Void**, a digital collectible card game developed as part of the Laboratorio Integrato (Group 08).

## Project structure

Maven multi-module project:

| Module | Content |
| --- | --- |
| [`engine`](engine) | Game engine in plain Java with JUnit tests. It has no dependency on Spring or the database, and a test fails the build if one is added. |
| [`api`](api) | Spring Boot REST API: entities, repositories, services, controllers, security and Flyway migrations. It depends on `engine`. |

Run `./mvnw test` from the repository root to build and test both modules (the `api` tests need PostgreSQL, see below).

The engine is a library, not a separate service: it receives the two decks and a seed and returns the result and the turn-by-turn log, so `api` calls it directly. This meets the brief's isolated, JUnit-tested component without a second process to deploy.

### Packages of the `api` module

The code under `com.horizonglitch.wotv` is organised by feature, not by layer: each package holds the entities, repositories, services, controllers and DTOs of one area, so a feature is read and changed in one place.

| Package | Area |
| --- | --- |
| `auth` | Registration, login, JWT refresh, email verification, password reset |
| `player` | Profile, avatar, time zone, settings |
| `shard` | Shard balance and bonuses |
| `notification` | Notifications |
| `card` | Catalog: factions, advantages, rarities, cards, starter deck |
| `collection` | Owned cards and departed Wanderers |
| `deck` | Decks, validation, defense deck |
| `pack` | Pack types, events, openings, guarantees |
| `trade` | Trades |
| `battle` | Battles, challenge requests, rematches, replays (calls `engine`) |
| `matchmaking` | Opponent lists, attack limits, shield |
| `social` | Friendships |
| `season` | Seasons, reset, Orbits, leaderboard |
| `backoffice` | Administration endpoints (ADMIN role) |
| `security`, `config`, `common` | Security and JWT, configuration, shared error handling and pagination |

Inside a package, classes are named after their role: `Deck` (entity), `DeckRepository`, `DeckService`, `DeckController`, `CreateDeckRequest` and `DeckResponse` (DTOs, Java records). A package may use another package's services, never its repositories.

## Getting Started

- Install Docker.
- Copy `.env.example` to `.env` and adjust the environment variables as needed.
- To run the API from IntelliJ, start `WillofthevoidApplication`: Spring Boot's Docker Compose support starts the database from `compose.yaml` and connects to it, and the API reads the variables of `.env` (such as `APP_JWT_SECRET`) by itself. JDK 25 is required.
- To run everything in Docker instead, run `docker compose --profile app up -d --build` to build and start the database and the backend.
- The backend is available at [http://localhost:8080](http://localhost:8080/) (Swagger UI: [http://localhost:8080/swagger-ui/index.html](http://localhost:8080/swagger-ui/index.html)).
- Run `docker compose --profile app down` to stop the containers. Add `-v` to delete the database too, which is needed when `V1__init.sql` changes before the first release.

### Without Java installed

The `maven` service of `compose.yaml` holds JDK 25 and runs the Maven wrapper on the current sources, so only Docker is needed. Its tests use their own empty database (`postgres-test`, kept in memory), as in the CI, and never touch the data of `postgresdb`.

- `docker compose run --rm maven` builds both modules and runs all the tests.
- Any other Maven command works too, for example `docker compose run --rm maven ./mvnw -pl engine test` for the engine tests only, or `docker compose run --rm maven bash` for a shell with Java.
- The first run downloads the dependencies into the `maven-cache` volume; the next ones reuse it.
- Run `docker compose stop postgres-test` to stop the test database when you are done.

### Environment variables

`APP_FRONTEND_URL` is the base URL of the React app and must include its `/play` path. It defaults to `http://localhost:5173/play`; in production, set it to `https://<domain>/play` so verification and password reset links open the correct routes.

`APP_JWT_SECRET` is the key that signs the access tokens (HS256): whoever knows it can create a valid token for any account, `ADMIN` included. The key in `.env.example` is public and is only for local development. On every shared server (test deploy, production) set a new one, generated with `openssl rand -base64 32`, and keep it out of git. The API does not start when the key is missing or shorter than 32 bytes. Changing it invalidates the access tokens already issued (401 `TOKEN_INVALID`); refresh tokens do not depend on it, so the frontend gets new access tokens and nobody has to log in again.

`APP_ADMIN_USERNAMES` lists the accounts that get the `ADMIN` role, the one the backoffice needs: comma-separated usernames, for example `APP_ADMIN_USERNAMES=mondir,francesca`. Register the accounts as usual, add them to the list and restart the API; the role is given at every start, and the account sees it from its next login. Removing a name does not take the role away: to do that, set `role` back to `USER` in the `player` table. No admin password is ever stored in the configuration.

Set both `BREVO_API_KEY` and `MAIL_FROM` to send verification and password-reset emails through Brevo. `MAIL_FROM` must be a sender address verified in Brevo. If neither variable is set, the API logs email links for local development; setting only one prevents the API from starting.

## Documentation

- [API Contract](docs/api-contract/): implemented REST API routes, request/response conventions, authentication, and domain endpoints.
- [Battle Viewer](docs/battle-viewer/): replay JSON schema and two examples, validated by the engine and API tests.
- [Database](docs/database/): PostgreSQL 17 schema, table relationships, Mermaid diagrams, and migration reference.
- [Game Engine](docs/game-engine-schema.md): match simulation architecture, card lifecycle, and battle resolution rules.
- [Load Tests](load-tests/README.md): how to run the scenarios; see the [results summary](load-tests/summary.md) for measured capacity, key findings and limitations.
- [Swagger](docs/swagger-docs.html): generated interactive reference for the backend API.
- [Tech Stack](docs/tech-stack.md): technologies, dependencies, architecture choices, and the reasons behind them.

## Links

- [Frontend repository](https://github.com/horizon-glitch-studio/gruppo-08-will-of-the-void-frontend)
- [Documentation repository](https://github.com/horizon-glitch-studio/gruppo-08-will-of-the-void-docs)

## Team

- Software Development: Gianluca Salzarulo @giangysalza, Mondir Badaoui @mondirbada, Simone Albanese @simonealbanese
- Design & Web Development: Francesca Oliverio @francescaoliverio, Robert Alexandru @RobertAlexandru67, Simone Caratelli @simonecaratelli
- Digital Strategy: Marco Barbero @MerkBerb, Samuele Restivo @samuelerestivo06, Steaven Apilado @steweapilads

---

Academic project: we are students at ITS Academy ICT Piemonte, Turin, Italy.

© 2026 Horizon Glitch Studio. All rights reserved, except for third-party assets, which keep their own licenses.
