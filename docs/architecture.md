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

## Progress

`ProgressController` loads the signed-in user's completed sessions through `ProgressService` and `ProgressRepository`. Calendar boundaries use the same time zone as History. Weekly reporting groups measurements by workout before counting sessions or summing elapsed seconds. **Sessions** is the default metric. Cardio-only workouts contribute one segment each, regardless of interval count. The chart uses one scale for the axis and bar heights, with volume converted to the preferred unit before scaling. Selectable server-rendered columns link to their week and work without scripts.

`ExerciseProgressService` compares the signed-in user’s completed sets by exercise ID, recorded tracking mode, band label and, for assistance or added weight, reps. Related pull-up entries use explicit catalog source IDs for the combined log. Similar names never merge records. The service computes all-time records and renders in-range points server-side.

The muscle report groups successful non-cardio sets by workout, exercise and recorded mode in SQL. `ProgressService` normalizes and deduplicates primary muscle labels, retaining the workout ID and completion date for distinct workout and training day counts. All three views use the existing workout and catalog data.

## Authentication and authorization

Login, logout, and static assets are public. Other application routes require authentication, and `/admin/**` routes require the admin role. User-owned routines and workouts are checked against the authenticated user's UUID. Admin inspection pages show another user's data read-only; account administration is handled separately.

Spring Security protects POST forms with CSRF tokens. A user given a temporary password must change it before accessing the rest of the app. Passwords have no length cap in the application and are stored through the configured password encoder.

For schema details and migration rules, see [Data and migrations](data-and-migrations.md). For routines, sets, and sessions, see [Workout behavior](workouts.md).

## Error feedback

Use the shared `fragments/feedback` error alert for server-rendered failures. Set `errorMessage` and an optional `errorTitle` on the model or as redirect flash attributes. The page shell places the alert at the start of the content. Standalone authentication pages and errors specific to a form use the same alert locally. The import form takes over the message only when the file chooser is available. Error pages show safe text for the HTTP status and keep server exception details private.

Client-side validation, failed exercise lookups and preview requests use the same `.app-error` styling and alert semantics. Validation preserves browser constraints and custom validity messages. Use `data-validation-group` for sections within long forms so the message stays near the field. Error text is inserted with `th:text` or `textContent`. Informational notices and empty results stay distinct from errors.

## Exercise selection

Routine editors, import reviews, live workouts and past workout entries share `fragments/exercise-picker`. Past workout rows supply a field prefix for indexed form binding. Each result has separate selection and preview buttons. Only selection updates the exercise ID and dispatches `exercise-selected` for tracking suggestions.

The authenticated `GET /exercise/{id}/preview` endpoint renders the exercise library overview without its tracking and workout forms. Library rows and this overview share the `fragments/exercises :: muscles` fragment. Muscle labels use the same normalization as the Progress breakdown. If a muscle appears in both groups, the primary label takes precedence. The shared page dialog loads the overview on demand and cancels pending requests on close. Inspecting an exercise leaves the current form, draft revision and workout timers intact.

## Routine generation

`RoutinePlanner` asks for editable preferences and focus labels before generating any exercises. The app checks model-proposed exclusions and inclusions against the request. It looks for inclusion cues within the same sentence as the movement and filters goal phrases such as “pull-up progression” from model-suggested requirements. For explicit lists such as “I want …” or “Include …”, the app also checks names through the shared fuzzy picker. It adds only normalized whole-name matches to the review, even when the model omits them. The original goal still guides exercise selection. It recognizes common English phrases for equipment, repeat policy, counts and ordered activities. The reviewed fields control generation. Unsupported phrasing can still require manual corrections.

`TrainingSchedule` parses weekly visit ranges, compact hour or minute units and common English descriptions of a dedicated cardio day. It skips durations labeled as rest or breaks before checking session bounds. A `TrainingBrief` separates attendance from the ordered list of `SessionSpec` values. The browser can edit, add or remove sessions. Reviewed session types, duration bounds and required movements control subsequent generation and validation, including one-day retries. Only ordinary routine days and exercise prescriptions persist after saving.

The planner uses the catalog directly for dedicated cardio. It asks for search terms only for the remaining sessions. Strength sessions with a recognized focus use matching primary muscle groups for automatic suggestions. Locked and required items take priority. The global count and routine-wide requirements still apply to the remaining training slots. A user can choose a rolling split with more sessions than weekly visits.

`TrainingSplitBalancer` reads the reviewed strength labels across the whole rotation. Upper body covers push and pull, lower body covers legs, and full body covers all three. Core or abs adds a separate group. Within a session, each group receives a weight inversely proportional to the number of sessions that train it. For example, Push + Legs and Pull + Legs give legs one-third of each day. A repeated full-body split gives each group an equal share.

The planner budgets three sets per open slot. It considers locked and required lifts, actual sets from completed sessions and locks on upcoming days, including during single-day regeneration. Routine-wide lifts go to matching days when possible. Knee-dominant lifts favor Push + Legs and hip-dominant lifts favor Pull + Legs. The planner prefers fresh exercises and complementary movement families. Groups with smaller shares have lower priority for automatic fourth sets. Equipment, locks, required movements and available alternatives can limit the balance.

`PlannerChoices` reserves required exercises before filling remaining positions. Exact name matches take priority over variants. A request for a daily treadmill run first and a timed core hold last reserves both ends of each day. Strength slots use rep-based strength categories. Each day uses up to 30 interleaved results from the shared fuzzy library search, prioritizing unselected movements. The model supplies one target per exercise, interpreted as reps or seconds according to tracking. For a one-second placeholder it uses 30 seconds for holds or five minutes for cardio.

`PrescriptionLimits` checks generated rep-based work before adjusting for session length. Unless the request specifies an exception, it replaces targets outside 3–20 reps with 8–12, more than five sets with three and rests outside 30–180 seconds with 60 seconds. A one-set, one-rep placeholder defaults to three sets of 8–12. Common explicit requests such as `6x2`, `30 reps` or `15 seconds of rest` can preserve matching suggestions. These checks leave timed work, locked items, imports and manually entered plans alone.

`TrainingFocus` recognizes common muscle names, core work and pull-up progression in English. The fuzzy search returns catalog difficulty as well as primary muscles. Automatic suggestions for beginners exclude intermediate and expert exercises. Expert exercises and muscle-ups require an advanced or expert request. Assisted pull-up practice also filters out muscle-ups and difficult variations such as kipping and one-arm pull-ups, even if their catalog level is intermediate. Required movements still use the reviewed equipment and exclusions.

`TrainingFocus` ranks conventional catalog movements and familiar exercises from the shared fuzzy search. The planner favors different exercises on consecutive days, groups variations and broadens the choices when equipment, exclusions or locks leave too few candidates. It deprioritizes specialized movements unless requested. Personal tracking choices take precedence over catalog suggestions.

`PlannerChoices` counts fixed exercises when balancing multiple requested muscle groups. It preserves daily pull-up practice where eligible, adds a horizontal row on longer pull-up days and tries to keep primary lat work to half the session rounded up. For unrestricted strength work between a run and a timed hold it looks for a push, a pull and a lower-body exercise. Explicit schedules can disable daily rebalancing. Candidates must still satisfy the reviewed restrictions.

`SessionTitle` uses actual movement groups, primary muscles and the leading exercise for suggested names. It updates automatic names on generation and draft replacement. A user-edited focus, a planned split label and an imported name remain intact. A single core accessory on a pull day does not determine the title.

For automatic strength counts, the planner requests 5–6 exercises for a maximum of at least 60 minutes, 4–5 for 40–59 minutes, 3–4 for 25–39 minutes and 1–3 for shorter sessions. Mixed sessions can use fewer exercises. Reviewed counts, required movements and locks take priority. Push, pull and leg sessions use familiar and conventional movements from the fuzzy catalog search when available. General suggestions avoid specialist Olympic and strongman exercises. Shrugs and step-ups each form a single movement group. The planner puts main compound lifts ahead of accessories in rep-based selections before reinserting reserved positions.

`useBudget` applies 6–10, 8–12 or 12–15 rep ranges independently of set and rest adjustments. It preserves recognized explicit rep targets, locked prescriptions and timed durations. For automatic volume it counts locked working sets toward the limit of 20 and starts with up to three sets per unlocked lift. Typical rest is 120–180 seconds for heavy compound movements and 60–90 seconds for isolation or unassisted bodyweight work. Beginners get 30–45 seconds on bodyweight movements, 30–60 on timed holds, 45–60 on isolation work and 90–120 on loaded compound lifts. Short sessions reduce accessory rest and sets first. For longer sessions, the planner can increase compound rest and add a fourth set to reach a reviewed minimum. It aims for 16–20 working sets when practical. Recognized volume and recovery instructions bypass automatic adjustments to sets and rest.

`DraftRules` checks counts, allowed equipment categories, exclusion and inclusion terms, repeated IDs and some common movement aliases. `DraftDay` supplies the same time estimate for preview and validation. It counts four seconds per rep at the top of the range, doubled for names indicating one arm or leg, plus prescribed rest between sets and exact timed work. Bodyweight-only sessions with optional holds allow three minutes for warming up and 30 seconds between exercises. Other rep-based sessions allow two minutes per equipment change and two minutes of warm-up per strength movement up to ten minutes. Opening cardio replaces that warm-up allowance. Timed-only days use 30-second transitions and a single cardio activity retains its exact duration. Estimates exclude equipment queues. Review free-text goals and movement choices before saving.

`BuilderController` keeps a single immutable draft in the owner’s HTTP session. Each change checks the revision to reject stale submissions. Model calls run outside database transactions. Explicit save revalidates the draft against the active catalog and writes all days and their ordered plans in one transaction through `RoutineRepository`.

After the access and session checks, `BuilderController` requests warm-up only for the empty start form. `PlanningModel` schedules an Ollama `/api/chat` request on the application executor with the text model, context size and keep-alive. Omitting messages loads the model without sending prompts or generating tokens. Each application instance allows one warm-up at a time across users and waits 30 seconds after completion or failure before accepting another. Normal calls run independently of that limit.

`PlanningModel` adapts the same structured output contract to Ollama or an OpenAI-compatible endpoint. `RoutineImport` uses PDFBox cell separators to read complete tables of numbered days, exercise names, sets and rep ranges. Other PDFs use the text model for transcription. Screenshots use the vision model with re-encoded PNGs.

The importer uses `ExerciseSearchService` to check names. Only a unique normalized match goes straight to preview. Other names share a review screen with editable suggestions. The owner’s revision-checked session holds the parsed targets and matches while the user selects active exercises. The importer applies tracking preferences and checks the resulting plan through the normal draft rules. Imports do not add exercises to the catalog.

With history personalization enabled, `ExerciseRepository.recentMovements` ranks completed exercises by distinct workout count and recency for the authenticated owner. Matching candidates get priority within fuzzy results and a familiarity flag in the day prompt. Eligibility rules still apply.

### Cardio calculations

`CardioData` validates profile-specific fields, step lengths and bounded repeats before persistence. Settings are time-weighted across all repetitions. Missing settings stay unknown. Estimated treadmill ascent sums positive grade times step distance. A machine distance takes priority over the estimate for totals and pace without rescaling individual climbs.
