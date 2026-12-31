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

`RoutinePlanner` asks for editable preferences and focus labels before generating any exercises. The app checks model-proposed exclusions and inclusions against the request. It recognizes common English phrases for equipment, repeat policy, counts and ordered activities. The reviewed fields control generation. Unsupported phrasing can still require manual corrections.

`TrainingSchedule` parses weekly visit ranges, compact hour or minute units and common English descriptions of a dedicated cardio day. A `TrainingBrief` separates attendance from the ordered list of `SessionSpec` values. The browser can edit, add or remove sessions. Reviewed session types, duration bounds and required movements control subsequent generation and validation, including one-day retries. Only ordinary routine days and exercise prescriptions persist after saving.

The planner uses the catalog directly for dedicated cardio. It asks for search terms only for the remaining sessions. Strength sessions with push, pull or legs in the focus use matching primary muscle groups for automatic suggestions. Locked and required items take priority. The global count and routine-wide requirements still apply to the remaining training slots. A user can choose a rolling split with more sessions than weekly visits.

`PlannerChoices` reserves matching catalog entries for required exercises before filling remaining positions. A request for a daily treadmill run first and a timed core hold last reserves both ends of each day. Strength slots use rep-based strength categories. Each day uses up to 30 interleaved results from the shared fuzzy library search, prioritizing unselected movements. The model supplies one target per exercise, interpreted as reps or seconds according to tracking. For a one-second placeholder it uses 30 seconds for holds or five minutes for cardio.

`PrescriptionLimits` checks generated rep-based work before adjusting for session length. Unless the request specifies an exception, it replaces targets outside 3–20 reps with 8–12, more than five sets with three and rests outside 30–180 seconds with 60 seconds. A one-set, one-rep placeholder defaults to three sets of 8–12. Common explicit requests such as `6x2`, `30 reps` or `15 seconds of rest` can preserve matching suggestions. These checks leave timed work, locked items, imports and manually entered plans alone.

`TrainingFocus` recognizes common muscle names, core work and pull-up progression in English. The fuzzy search returns catalog difficulty as well as primary muscles. Automatic suggestions for beginners exclude intermediate and expert exercises. Expert exercises and muscle-ups require an advanced or expert request. Assisted pull-up practice also filters out muscle-ups and difficult variations such as kipping and one-arm pull-ups, even if their catalog level is intermediate. Required movements still use the reviewed equipment and exclusions.

The planner ranks eligible matches using primary muscles and movement groups. The menu favors one entry per group, including movements already locked or required, with alternatives when there are too few groups. For recognized goals, the planner tries to make at least half of the open positions relevant to the goal. Pull-up progression favors daily pull-up or chin-up practice when eligible. Explicit schedules can disable daily rebalancing. When multiple muscles are requested, the planner counts primary muscle matches including fixed items. It swaps suggestions from overrepresented groups and can use support slots for missing coverage when alternatives are available. Balance is measured by exercise counts. Set volume and load still need review. A replacement between rep-based exercises keeps the working targets and adopts the selected tracking mode. Other replacements use default targets. Required and locked positions take precedence. These preferences only affect generation, so users can still edit and import routines with several variations.

For short generated sessions, `useBudget` aims for 75% of the reviewed maximum. It can increase rest and working sets for unlocked rep-based exercises with targets of 4–20 reps. It can raise the set count to three per exercise for beginners and up to four on the first two eligible exercises for others. Rest increases stop at 90 seconds for beginners and 120 seconds for others. It leaves timed targets alone and skips adjustments for explicit volume or recovery requests it recognizes. The 75% target is optional. Explicit minimums and maximums are checked against the estimated session minutes. When needed to reach a minimum, the planner can raise other eligible exercises to four sets and 120 seconds of rest for non-beginners. With an automatic count it requests roughly one exercise per eight minimum minutes, up to ten.

The provider receives the goal, rules and shortlisted IDs and names with tracking defaults. The catalog stays in PostgreSQL. The app resolves IDs locally and rejects unknown choices. It retries an invalid day once with feedback and the original constraints.

`DraftRules` checks counts, allowed equipment categories, exclusion and inclusion terms, repeated IDs and some common movement aliases. Time estimates assume four seconds per rep at the top of the range, the actual duration for timed sets, the planned rest between sets and 30 seconds per transition. They exclude warm-up and equipment queues. Free-text goals, exercise order and movement equivalence beyond the known aliases still need human review.

`BuilderController` keeps a single immutable draft in the owner’s HTTP session. Each change checks the revision to reject stale submissions. Model calls run outside database transactions. Explicit save revalidates the draft against the active catalog and writes all days and their ordered plans in one transaction through `RoutineRepository`.

`PlanningModel` adapts the same structured output contract to Ollama or an OpenAI-compatible endpoint. `RoutineImport` extracts PDF text locally or sends a re-encoded PNG to the configured vision model. It resolves transcribed names with `ExerciseSearchService` and checks plans through the normal draft rules. Imports do not add exercises to the catalog.

With history personalization enabled, `ExerciseRepository.recentMovements` ranks completed exercises by distinct workout count and recency for the authenticated owner. Matching candidates get priority within fuzzy results and a familiarity flag in the day prompt. Eligibility rules still apply.
