# Architecture

PJarek Gym Log is a server-rendered web application. Kotlin and Spring Boot handle HTTP requests and authentication; PostgreSQL stores accounts and training data; Thymeleaf renders pages and HTMX requests replace page fragments for interactive updates. Browser JavaScript handles timers, theme selection, navigation, exercise search, and adding or removing rows in the past workout form.

## Request and data flow

Controllers in `src/main/kotlin/com/pjarek/gym/controller` handle page and form routes and return Thymeleaf template names. Classes in `service` validate input, enforce ownership through `UserAccess`, coordinate writes, and prepare view data. Classes in `repository` own SQL and use `NamedParameterJdbcTemplate` with row mappers to read PostgreSQL results. Shared data classes live in `model`; typed JDBC mappings live in `mapper`. Complex Thymeleaf projections use `ColumnMapRowMapper` to preserve their field names. Security and startup configuration live in `config`. Flyway applies database schema changes when the application starts.

Templates live in `src/main/resources/templates`. Page templates compose fragments from `templates/fragments`; an `HX-Request` can return a fragment instead of a complete page. CSS and JavaScript are served from `src/main/resources/static/assets`. HTMX is bundled locally rather than loaded from a CDN.

`GymApplication` stays in the root `com.pjarek.gym` package so Spring scans the subpackages. Unit tests mirror the relevant packages; cross-cutting PostgreSQL tests live in `src/test/kotlin/com/pjarek/gym/integration`.

## Main components

| Area                  | Code                                                                                                                                | Responsibility                                                                                        |
| --------------------- | ----------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------- |
| Accounts and access   | `SecurityConfig`, `UserAccess`, `AccountController`, `AdminController`, `AccountService`, `AccountRepository`                       | Form login, user preferences, password changes, and admin account actions                             |
| Routines and workouts | `RoutineController`, `WorkoutController`, `PastWorkoutController`, `DashboardController`, their services and repositories           | Plans, training sessions, set logging, timers, overview, and history                                  |
| Exercise tracking     | `Tracking`, `TrackingService`, `tracking.html`, `tracking.js`                                                                       | Library suggestions, personal defaults, shared measurement validation and display, countdown and pace |
| Exercise catalog      | `ExerciseLibraryController`, `ExerciseSearchService`, `ExerciseRepository`, `ExerciseCatalogImporter`, `ExerciseDatasetSyncService` | Catalog search, catalog import, and local image synchronization                                       |
| Admin inspection      | `AdminUserInspectionController`, `AdminInspectionService`, `AdminInspectionRepository`                                              | Read-only, paginated inspection of an account's routines and workouts                                 |
| Views and assets      | `templates/`, `static/assets/`                                                                                                      | Server-rendered pages, partial updates, styling, and small client-side interactions                   |
| Database              | `db/migration/`                                                                                                                     | Versioned PostgreSQL schema managed by Flyway                                                         |

## Authentication and authorization

Login, logout, and static assets are public. Other application routes require authentication, and `/admin/**` routes require the admin role. User-owned routines and workouts are checked against the authenticated user's UUID. Admin inspection pages show another user's data read-only; account administration is handled separately.

Spring Security protects POST forms with CSRF tokens. A user given a temporary password must change it before accessing the rest of the app. Passwords have no length cap in the application and are stored through the configured password encoder.

For schema details and migration rules, see [Data and migrations](data-and-migrations.md). For routines, sets, and sessions, see [Workout behavior](workouts.md).

## Routine generation

`RoutinePlanner` asks for editable preferences, then a split and short search terms. The app checks model-proposed exclusions and inclusions against the request. It recognizes common English phrases for equipment, repeat policy, counts and ordered activities. The reviewed fields control generation. Unsupported phrasing can still require manual corrections.

`PlannerChoices` reserves matching catalog entries for required exercises before filling remaining positions. A request for a daily treadmill run first and a timed core hold last reserves both ends of each day. Strength slots use rep-based strength categories. Each day uses up to 30 interleaved results from the shared fuzzy library search, prioritizing unselected movements. The model supplies one target per exercise, interpreted as reps or seconds according to tracking. For a generated one-set, one-rep placeholder the app uses the normal three sets of 8–12 reps. For a one-second placeholder it uses 30 seconds for holds or five minutes for cardio. These defaults do not affect manually entered plans or imports.

The provider receives the goal, rules and shortlisted IDs and names with tracking defaults. The catalog stays in PostgreSQL. The app resolves IDs locally and rejects unknown choices. It retries an invalid day once with feedback and the original constraints.

`DraftRules` checks counts, allowed equipment categories, exclusion and inclusion terms, repeated IDs and some common movement aliases. Time estimates assume four seconds per rep at the top of the range, the actual duration for timed sets, the planned rest between sets and 30 seconds per transition. They exclude warm-up and equipment queues. Free-text goals, exercise order and movement equivalence beyond the known aliases still need human review.

`BuilderController` keeps a single immutable draft in the owner’s HTTP session. Each change checks the revision to reject stale submissions. Model calls run outside database transactions. Explicit save revalidates the draft against the active catalog and writes all days and their ordered plans in one transaction through `RoutineRepository`.

`PlanningModel` adapts the same structured output contract to Ollama or an OpenAI-compatible endpoint. `RoutineImport` extracts PDF text locally or sends a re-encoded PNG to the configured vision model. It resolves transcribed names with `ExerciseSearchService` and checks plans through the normal draft rules. Imports do not add exercises to the catalog.

With history personalization enabled, `ExerciseRepository.recentMovements` ranks completed exercises by distinct workout count and recency for the authenticated owner. Matching candidates get priority within fuzzy results and a familiarity flag in the day prompt. Eligibility rules still apply.
