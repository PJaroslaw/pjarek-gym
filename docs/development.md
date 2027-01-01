# Development

## Requirements

- Java 25
- PostgreSQL 18
- Node.js 22.22.1 or newer and npm for formatting
- Docker for the PostgreSQL-backed integration tests

For first-time setup and local PostgreSQL environment variables, follow [Local development in the README](../README.md#local-development). The application can run directly with `./gradlew bootRun`; Docker is not required when Java and PostgreSQL are available locally.

## Build and tests

Run the build and test tasks separately when debugging:

```sh
./gradlew --no-daemon bootJar
./gradlew --no-daemon test
./gradlew --no-daemon integrationTest
```

`test` runs unit tests. `integrationTest` runs PostgreSQL integration tests using Testcontainers and needs access to Docker. `./gradlew check` runs both test tasks.

Integration tests use a disposable PostgreSQL 18 container and do not use the app's Compose database volume. They exercise database migrations, route behavior, ownership checks, and full application flows. Keep unit tests and integration tests separate so CI logs make failures easy to locate.

## Formatting

Install development dependencies with `npm install`. The pre-commit hook formats staged HTML, JSON, JavaScript, Markdown, SQL, and YAML. Use:

```sh
npm run format
npm run format:all
npm run format:check
```

`format` handles HTML templates, `format:all` handles all supported files, and `format:check` checks HTML templates.

## Code layout

Kotlin sources are under `src/main/kotlin/com/pjarek/gym`. Put HTTP adapters in `controller`, business rules and coordination in `service`, SQL in `repository`, shared data classes in `model`, typed JDBC mappings in `mapper`, and Spring configuration in `config`. Repositories use `NamedParameterJdbcTemplate` and row mappers. Put focused unit tests in matching test packages and PostgreSQL application flows in `src/test/kotlin/com/pjarek/gym/integration`. Keep imports instead of fully qualified names in code. Add happy-path and failure-path tests for changed behavior. See [Architecture](architecture.md) for the component map and [Data and migrations](data-and-migrations.md) for schema conventions.

## Evaluate a local model

With Java 25, Docker and a running Ollama instance, run the following from the repository root. This opt-in suite uses the disposable PostgreSQL catalog. It sends ten training requests and reports elapsed time and plans in the Gradle test report. Compare results across runs, including exercise order and variety. The normal tests use a local HTTP stub.

```sh
bash scripts/benchmark-planner.sh
```

To run a single case, pass `pullups`, `beginner`, `advanced`, `mixed`, `split`, `combined`, `upperLower`, `sharedCore`, `sharedPull` or `fullBody`. Use `split` to check the four-session rotation. To check the three-session routine with shared leg work, run the following command.

```sh
bash scripts/benchmark-planner.sh combined
```

The helper defaults to 240 seconds per provider call and requests 30 minutes of model residency after each response. Override these with `APP_AI_TIMEOUT_SECONDS` and `APP_AI_KEEP_ALIVE_MINUTES`. When Ollama supplies duration metrics, a PLANNER line displays the total, load, prompt processing and generation times per response in milliseconds. Compare the first and subsequent calls to spot slow model loads. Failed requests may have no duration metrics.

The Linux helper uses `flock` to prevent overlapping benchmark runs in one checkout. It defaults to `http://127.0.0.1:11434` and `qwen3:4b-instruct`. Set `APP_AI_URL` or `APP_AI_MODEL` to override them. It prints the case results and saves full Gradle output to a timestamped log. On systems without `flock`, invoke Gradle directly with `APP_AI_URL=http://127.0.0.1:11434 RUN_PLANNER_BENCHMARK=true ./gradlew integrationTest --tests '*PlannerBenchmarkIntegrationTest' --rerun --info`.

Run one Gradle test invocation at a time in a checkout. Each case prints its request, the interpreted preferences, any completed plan and a timed PASS or FAIL line. The elapsed time includes model loading when needed. The quality lines report estimated duration as a percentage of that session’s reviewed maximum, repeated movement groups and primary muscles. A dedicated 60-minute treadmill session reports 100% even alongside 90-minute strength sessions. These ten scenarios check for at least 60% of the available time and distinct movement groups each day. Rep-based work must have 1–5 sets, a rep range within 3–20 reps and 30–180 seconds of rest. The checks reject specialist suggestions from earlier trials and misleading core titles. The pull-up case checks that only assisted pull-ups are required, checks that practice comes first with a row and at most three primary lat exercises each day, and rejects advanced variations, added weight, expert exercises and neck isolation. The core case requires beginner catalog entries, at least two abdominal exercises daily, at least two sets per movement, 30–60 seconds of rest and different exercise selections on consecutive days. Each advanced day needs at least two chest and two shoulder exercises, with their counts differing by at most one. The split case checks the 2–3 visit range, selects separate push, pull and leg sessions, and checks for one hour of treadmill cardio plus 5–6 exercises, 16–20 working sets, rep ranges and 60–90 minutes per strength session. The combined case uses the same prompt and keeps the proposed three sessions. It checks for two leg exercises and at most 40% of the working sets for legs per strength day, a knee-dominant movement on Push, hip-dominant work on Pull, both horizontal and vertical pulls and no repeated movement families across the two sessions. The four additional split cases check the reviewed rotation, exercise counts, time limits and variety. They cover alternating upper and lower sessions, core on both upper and lower days, pull shared between push and leg days, and repeated full-body sessions with equal push, pull and leg coverage. These thresholds apply only to the benchmark. Review the movement choices and training volume separately. Keep the full log for Gradle or provider failures. If the report writer fails, the PLANNER lines can still identify which cases ran.

## Test a flexible training split

The ordinary unit and integration suites include a flexible gym request with 2–3 weekly visits. They exercise hour ranges, an exact treadmill duration, strength days, session requirements, rotating the split and saving. To check the behavior with a real model, enter the following in **Routines → Create with AI**.

> I train at a commercial gym 2–3 days a week. One day is cardio (treadmill 1hour). My other workouts should be 1–1.5h long. I want push, pull and legs.

Review the three proposed sessions and switch to the four-session rotation. Check the strength session estimates and verify that the treadmill day has one 60-minute activity. Try changing the time or adding a required movement to one session and regenerate.
