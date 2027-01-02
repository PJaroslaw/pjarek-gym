# PJarek Gym Log

A self hosted gym log built with Kotlin, Spring Boot, Thymeleaf, HTMX, and PostgreSQL. It supports guided and ad hoc training sessions, personal routines, weighted and bodyweight sets, timed holds, cardio, workout and rest timers, exercise instructions, session history in a calendar, and an admin area.

## Add or replace exercises during a workout

Start an ad hoc workout or a routine day and type at least two characters in **Search exercises**. Try `bench press dumbbel` to find **Dumbbell Bench Press**. Tap **Details** beside a result to check the movement and its primary and secondary muscles. Tap its name to select it, then **＋ Add** to open it. **View details** lets you check your selection before submitting. These previews also work in routine editors, import reviews and past workouts. The **＋ Add exercise** shortcut at the top takes you back to search.

To swap a movement before logging its first set, open **Replace exercise** under its name, search for an alternative, select it and tap **Replace**. The replacement stays in the same position for this workout only. Your saved routine stays unchanged.

## Choose how to track an exercise

The library suggests tracking for each movement. You can save **My default tracking** on an exercise, choose a different option in a routine, or change it for one session before the first set. For pull-ups, switch between bodyweight, added weight, machine assistance and band assistance on each set. For planks, enter a duration or start a countdown. For cardio, enter the duration and optionally distance in kilometres to see pace.

For cardio, log time and optional distance or add machine settings, heart rate and calories in a live or past workout. See [Cardio activities](docs/workouts.md#cardio-activities).

Existing routines and workout history keep their recorded reps and weights. To switch a saved exercise, open **Edit plan** in its routine and select **Tracking**. See [Workout behavior](docs/workouts.md) for examples and personal records.

## Explore your progress

Open **Progress** for four or eight weeks of training. The chart opens on **Sessions**. Each segment represents one completed workout. Select a week to inspect its workouts or switch to training time, lifted volume or cardio. The dashboard shows all-time completed training time. Use **Exercises** in Progress to compare recent sets with personal records. Open **Muscles** for weekly set counts and training frequency.

## Log a past workout

Open **History**, select the date you finished training, choose a routine day or **Ad hoc workout**, and select **Log past workout**. A routine day fills in all the planned exercises and sets. Enter the finish time in the time zone shown and the duration in minutes. Adjust the exercises and measurements, then select **Save workout**. The session appears on that date without starting a timer or changing your routine.

## Run with Docker Compose

Requirements: Docker Engine and the Docker Compose plugin. The included [`compose.yaml`](compose.yaml) starts the application and PostgreSQL with persistent database and exercise-image volumes.

```sh
cp .env.example .env
```

Edit `.env` and replace the database and administrator passwords before starting. To run the published GHCR image:

```sh
docker compose pull app
docker compose up -d
```

To build and run the application from source instead:

```sh
docker compose up --build -d
```

The published GHCR package is public, so pulling the image does not require GHCR authentication.

Open `http://localhost:8080` and sign in with `APP_ADMIN_USERNAME` and `APP_ADMIN_PASSWORD`. On first start, the app imports its small bundled catalog so the exercise library is available immediately, then downloads the upstream catalog and images into the persistent `exercise_images` volume. Later checks send GitHub's ETag and download the archive only when it has changed. Exercise images are served from that local volume; viewing an exercise never fetches an image from upstream. The app also checks for updates on the configured schedule.

PostgreSQL data and cached images are stored in named volumes. Back them up before moving or replacing the deployment:

```sh
docker compose down
docker volume ls
```

Set `APP_PORT` to change the exposed web port. `APP_EXERCISE_SYNC_CRON` sets the Spring cron schedule (default: Sunday at 04:00), and `APP_EXERCISE_SYNC_ZONE` sets its time zone (default: UTC). Set `APP_EXERCISE_SYNC_ON_STARTUP=false` to skip the initial upstream check; the scheduled checks continue. `APP_EXERCISE_SYNC_URL` can point to a compatible upstream ZIP archive. To create users, sign in as an admin and open **User administration**. New accounts are invite-only. Admins can manage accounts and inspect users' routines and workouts in read-only pages. Personal settings, including weight units and light, dark, or system appearance, are available under **Settings**; system mode follows the device setting.

## Optional routine generation

Enable the optional local model and open **Routines → Create with AI** to describe your goals, edit the training split and [check exercise choices, rep ranges and estimated session times](docs/workouts.md#create-with-ai) before saving. Generation is disabled by default. See [Ollama setup](docs/operations.md#optional-local-routine-model) and [model evaluation](docs/development.md#evaluate-a-local-model).

You can also [personalize suggestions or import a routine](docs/workouts.md#import-and-personalize) from a text PDF. Screenshots require a configured vision model. See [provider options and data handling](docs/operations.md#provider-choice-and-imports).

## Local development

Requirements: Java 25 and a PostgreSQL 18 database. Start PostgreSQL, then set:

```sh
export SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/gym
export SPRING_DATASOURCE_USERNAME=gym
export SPRING_DATASOURCE_PASSWORD=gym
export APP_ADMIN_USERNAME=admin
export APP_ADMIN_PASSWORD='replace-with-a-long-password'
./gradlew bootRun
```

The database schema is managed by Flyway. The application uses Spring Boot 4.1.1's BOM for runtime dependency versions; Kotlin Gradle plugins and Java toolchain are pinned separately. HTMX 4.0.0 is bundled locally under its Zero-Clause BSD license, so pages do not load it from a third-party CDN.

### Formatting

Formatting tools require Node.js 22.22.1 or newer and npm. Install the development dependencies from the repository root:

```sh
npm install
```

This installs the pre-commit hook. It formats staged HTML, JSON, JavaScript, Markdown, SQL, and YAML files while keeping unstaged edits out of the commit. Format HTML templates manually with `npm run format`, or format all supported files with `npm run format:all`.

## Tests

Run unit tests with `./gradlew test`. Run PostgreSQL-backed integration tests separately with `./gradlew integrationTest`; they start an isolated database through Testcontainers and require Docker. `./gradlew check` runs both test tasks.

## Continuous integration and releases

GitHub Actions builds the application and runs unit and integration tests as separate steps for pull requests. Pushes to `main` run the same verification before publishing a signed `linux/amd64` image to `ghcr.io/pjaroslaw/pjarek-gym` tagged `main`. To make a release, manually dispatch the Docker workflow from `main` with a version matching `build.gradle.kts`, such as `v0.1.0`. The workflow publishes a signed versioned image and `latest`, creates a GitHub release with generated notes, then opens a signed draft PR that bumps the project version to the next minor version. It also accepts pushed version tags such as `v0.1.0` for releases. Merge the version bump PR before preparing the next release. The weekly GHCR cleanup retains two untagged image versions. Docker Compose builds locally for the host architecture.

## Exercise data

The catalog and images come from [yuhonas/free-exercise-db](https://github.com/yuhonas/free-exercise-db), distributed under the Unlicense. The source license is included at `src/main/resources/static/exercise-db/LICENSE.md`. The imported fields include exercise name, level, force, mechanic, equipment, primary and secondary muscles, instructions, and image paths. A compact catalog ships with the app for first-start availability; the larger upstream image archive is downloaded only when its ETag changes and is stored in the Docker `exercise_images` volume. Exercises removed upstream are hidden from new searches and plans while remaining available to existing routines and workout history.

## Documentation

- [Architecture](docs/architecture.md) describes the application structure and request flow.
- [Workout behavior](docs/workouts.md) describes routines, workout sessions, progression, and history.
- [Data and migrations](docs/data-and-migrations.md) describes identifiers, stored values, and schema evolution.
- [Development](docs/development.md) covers local setup, tests, and formatting.
- [Operations](docs/operations.md) covers Compose deployments, configuration, persistent data, and exercise sync.
