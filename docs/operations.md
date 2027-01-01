# Operations

## Docker Compose

`compose.yaml` runs the app and PostgreSQL. It publishes the web app on port 8080 by default and uses named volumes for the database (`postgres_data`) and downloaded exercise images (`exercise_images`). `APP_PORT` changes the host port.

Create `.env` from `.env.example`, set strong database and admin passwords, then start the stack:

```sh
docker compose pull app
docker compose up -d
```

To build the current source locally instead of using the published image:

```sh
docker compose up --build -d
```

The GHCR package is public. The app applies pending Flyway migrations at startup. Back up PostgreSQL before the exercise tracking migration. Earlier app versions assume every set has reps and weight and cannot safely read the new modes. Plan for a compatible app version or a coordinated database restore if you need to roll back. Check service state and logs with `docker compose ps` and `docker compose logs -f app`.

## Configuration

| Variable                       | Default          | Purpose                                    |
| ------------------------------ | ---------------- | ------------------------------------------ |
| `POSTGRES_USER`                | `gym`            | PostgreSQL account and database owner      |
| `POSTGRES_PASSWORD`            | Required         | PostgreSQL password                        |
| `APP_ADMIN_USERNAME`           | `admin`          | Initial administrator username             |
| `APP_ADMIN_PASSWORD`           | Required         | Initial administrator password             |
| `APP_PORT`                     | `8080`           | Host port for the web app                  |
| `APP_EXERCISE_SYNC_CRON`       | `0 0 4 * * SUN`  | Exercise catalog and image update schedule |
| `APP_EXERCISE_SYNC_ZONE`       | `UTC`            | Time zone used by the schedule             |
| `APP_EXERCISE_SYNC_ON_STARTUP` | `true`           | Whether to check upstream data at startup  |
| `APP_EXERCISE_SYNC_URL`        | Upstream ZIP URL | Catalog and image archive source           |

`APP_ADMIN_USERNAME` and `APP_ADMIN_PASSWORD` seed an administrator only if that username does not already exist. Changing these values does not reset an existing account's password.

## Exercise data and images

The app seeds a bundled exercise catalog if the database is empty, then synchronizes the configured upstream ZIP archive. It sends the saved ETag on later checks and downloads the archive only when the upstream changes. Exercise images are stored and served locally from the `exercise_images` volume; viewing an exercise does not fetch an image from upstream. A failed sync is logged while the current catalog and local images remain available.

## Backups and upgrades

Both named volumes contain persistent application data. Back up PostgreSQL and the `exercise_images` volume before moving or replacing a deployment. `docker compose down` stops the services while preserving volumes. Do not use `docker compose down -v` for routine upgrades or debugging; it deletes persistent data.

For a release, manually dispatch the Docker workflow from `main` with the current project version prefixed by `v` (for example, `v0.1.0`). The workflow verifies the app, publishes and signs the versioned image plus `latest`, creates a GitHub release with generated notes, and opens a signed draft PR for the next minor project version. Review and merge that version PR before the next release. After reviewing a release, pull the new image and recreate the app container. The database migration runs during application startup. Review the release notes and migration files before deployment, and keep a database backup for schema changes. See [Data and migrations](data-and-migrations.md) for the schema policy.

## Optional local routine model

Leave `APP_AI_URL` empty to disable generation. For a local app, set it to `http://127.0.0.1:11434` and run `ollama pull qwen3:4b-instruct`. Override `APP_AI_MODEL` for another model with structured JSON support. The URL must be reachable from the application. For Compose, attach the Ollama container to the app network and use its service name, for example `http://ollama:11434`. Keep Ollama private. A host loopback address inside the app container points back to the app.

Ollama requests use 4096 context tokens. The app allows five seconds to connect and defaults to a 240-second response timeout per model call. Set `APP_AI_TIMEOUT_SECONDS` to a value from 1 to 600 if needed. For slow model loads, compare the first and subsequent calls in the [benchmark](development.md#evaluate-a-local-model) before increasing the timeout. One routine can take several calls. Allow enough time at any reverse proxy for the complete request.

The app asks Ollama to keep the model loaded for 30 minutes after each call. Set `APP_AI_KEEP_ALIVE_MINUTES` to 0 for immediate unloading or 1–1440 for a different idle period. Longer periods can reduce cold starts but occupy memory while idle. Ollama may evict a model earlier under memory pressure. This setting does not apply to OpenAI-compatible endpoints.

Opening the empty **Create with AI** form starts loading the Ollama text model in the background by default. This can occupy GPU memory even if the user leaves without submitting a request. To disable preloading while keeping normal model calls and their idle period, set `APP_AI_WARM_UP=false`. A zero keep-alive also disables preloading. Warm-up skips OpenAI-compatible providers and the separate vision model.

To check a cold start, open the form when the model is unloaded, then run `ollama ps` on the Ollama host or inside its container. The configured text model should appear once loading finishes, before you submit any text. The command-line planner benchmark bypasses the web form and measures normal requests without this warm-up.

Only configure a trusted provider. It receives training requests, proposed routines, exercise names, IDs and tracking suggestions. Keep identifying details out of prompts.

### Provider choice and imports

- `APP_AI_PROVIDER=ollama` uses the local `/api/chat` API. Text planning and PDF imports that need model transcription use `APP_AI_MODEL`.
- `APP_AI_PROVIDER=openai` uses an OpenAI-compatible Chat Completions endpoint with strict JSON schemas. Set `APP_AI_URL` to its base URL including any version prefix, such as `https://api.openai.com/v1`. Choose a compatible `APP_AI_MODEL`. Set `APP_AI_KEY` privately in the environment. If set, the key is sent as a bearer token to the configured endpoint. Verify that URL before enabling it. Hosted providers may charge for requests.
- Set `APP_AI_VISION` to an available vision model at the same endpoint to enable PNG and JPEG imports. Leave it blank on a text-only deployment. A vision model may need more GPU memory than the text model.
- Uploaded documents are processed during the request. The builder reads supported exercise tables locally. When it cannot parse an entire table, it sends the extracted PDF text to the configured provider. Screenshots go to the vision model as re-encoded PNGs. Pending matches and targets stay in the builder session. The database stores only the final routine on explicit save. Provider retention policies apply. Only upload material you are comfortable sharing with that provider.
- History personalization is off by default. When selected, the app flags familiar exercise candidates for the provider. It does not send workout logs, timestamps, account identifiers or measurements.
