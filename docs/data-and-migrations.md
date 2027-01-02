# Data and migrations

PostgreSQL is the source of truth for accounts, routines, workouts, sets, user preferences, and the searchable exercise catalog. Flyway applies the versioned SQL files in `src/main/resources/db/migration` on application startup.

## Main records

| Table                 | Purpose                                          | Identifier                                  |
| --------------------- | ------------------------------------------------ | ------------------------------------------- |
| `app_user`            | Accounts, roles, password state, and preferences | UUID                                        |
| `routine`             | User-owned training plan                         | UUID                                        |
| `routine_day`         | Ordered day within a routine                     | UUID                                        |
| `routine_item`        | Planned exercise within a day                    | UUID                                        |
| `workout`             | Active or completed session                      | UUID                                        |
| `workout_exercise`    | Exercise and plan snapshot within a session      | UUID                                        |
| `workout_set`         | One measured set or cardio activity              | UUID                                        |
| `workout_event`       | Pause and resume event history                   | UUID                                        |
| `exercise_preference` | Personal tracking choice                         | Owner UUID and numeric exercise ID          |
| `exercise`            | Upstream exercise catalog record                 | Numeric ID; `source_id` is the upstream key |

User-owned records reference their owner and cascade when that user is deleted. Routine days and items belong to routines, workout exercises belong to workouts, and workout sets belong to workout exercises. Deleting a workout removes its exercises, sets, and events. Exercise catalog rows remain separate from user-owned IDs so imported exercise identifiers stay aligned with upstream data.

Completed workout calendar lookups use the partial `workout_owner_completed_idx` index on owner and completion time. It supports the month indicators and selected-day session queries without indexing active workouts.

A routine item stores its tracking mode, planned set count, rest duration and either a rep range or a target in seconds. Cardio uses one planned activity with zero rest. A workout exercise copies these values and can override tracking before the first entry. A workout exercise also stores the instructions used for that session. These snapshots preserve context if the exercise catalog or routine changes later.

Replacing an exercise updates the existing `workout_exercise` row in the active session. It keeps its UUID and position, updates the catalog reference, instructions and tracking, and resets incompatible plan targets. The transaction locks the workout and its exercise before checking for logged sets. The saved routine and other workouts keep their original exercise references.

A past workout is inserted as `COMPLETED` with `active_since` null. The supplied finish time determines `completed_at`, and subtracting the supplied duration in seconds gives `started_at`. Each set uses the same finish time because the form does not collect individual set times. The workout, exercise snapshots, and sets are saved in one transaction without pause or resume events.

## Canonical values

Flyway migration `V0.3.0_001__exercise_tracking.sql` assigns `WEIGHTED` to all existing routine items, workout exercises and sets. Existing reps, loads, IDs and plan targets stay intact. In particular, a plank recorded as 60 reps at 0 kg remains a 60-rep record. Catalog suggestions apply only when choosing new tracking.

The `tracking_mode` domain constrains the available modes. Each `workout_set` stores its actual mode. Only `WEIGHTED` and `ADDED` have a `weight`, so sums of reps times weight count only external load. `BODYWEIGHT`, `ASSISTED` and `BAND` store reps with no load. Machine assistance uses `assistance_kg` and band assistance uses `band`. `TIMED` and `CARDIO` store positive `duration_seconds` with null reps. Cardio also accepts positive `distance_km` to three decimal places. Pace is calculated from duration and distance on demand.

Set weights and machine assistance are stored in kilograms. `app_user.weight_unit` controls conversion for input and display. Theme preference is stored per user as `LIGHT`, `DARK`, or `SYSTEM`.

## Migration naming

Name versioned migrations `V<project-version>_<three-digit-sequence>__description.sql`, using the project version set in `build.gradle.kts`. For example, the first migration for project version `0.1.0` is `V0.1.0_001__add_training_note.sql`; later migrations in that project version increment the sequence. Start again at `001` when the project version increases. Flyway normalizes the underscore separator to a dot in its stored version, so that filename is recorded as `0.1.0.001`. Keep project versions increasing and migration versions unique.

Descriptions explain the change; versions determine execution order. Once a migration is released, keep its filename and SQL unchanged.

The app has deployed databases. For a schema change, add the next Flyway migration and verify it from the current deployed schema with the schema-upgrade integration test. Do not rewrite an already released migration, drop a persistent volume, or reset data as a migration strategy. Back up a database before deploying a schema change.

### Cardio measurements

`V0.3.0_002` adds nullable JSONB `cardio` and `estimated_distance` to workout sets. One row holds the entire activity, including ordered groups, repeat counts and steps. Duration and distance stay in seconds and kilometres on the row. Existing distances remain recorded values. The database rejects cardio details on other modes.
