# Workout behavior

## Error messages

Errors stay visible in a red panel with an exclamation mark and a description. When a form needs a correction, the app opens the relevant section and focuses the first invalid field. Search and exercise preview errors appear with the results or in the open dialog. If an action fails after submitting the form, check the alert at the start of the page content or beside the affected form.

## Exercise library and search

The catalog is imported from `yuhonas/free-exercise-db`. Exercise IDs are numeric catalog identifiers; `source_id` identifies the upstream record. The exercise picker searches names. The full library searches names, primary-muscle metadata, and equipment. Search terms may be entered in any order and tolerate misspellings through PostgreSQL's `pg_trgm` extension.

In manual routines, the AI builder, import reviews, active workouts and past workout entries, tap **Details** beside a search result to compare exercises. Tap the name in the results to select it. **View details** shows the current selection. In routine plans and past workouts prefilled from a routine, you can also tap a planned exercise name directly. The preview shows equipment, instructions and a demonstration photo when available. The library list, exercise details and previews label primary muscles in green and secondary muscles in muted chips. Empty groups are hidden. Only primary muscles contribute to the set counts in **Progress → Muscles**. Closing it preserves the search, tracking, sets and other edits. Viewing details during a workout leaves the timer running.

For AI routine generation, the planner checks exercise names as well as catalog equipment. A `body only` plan excludes variants such as push-ups on a dumbbell and decline crunches on a bench.

## Tracking choices

The library suggests tracking from the exercise name, category and equipment. Rope climbs, inverted rows and side-to-side chins default to bodyweight reps. For rope climbs, count completed ascents. Battling ropes use timed sets. Open an exercise to save **My default tracking** for your account. Choose **Library default** and save to clear the preference. This choice applies to new routine items and ad hoc exercises.

A saved routine keeps its own tracking. In **Edit plan**, select a different option or use the suggestion when it differs from the saved choice. In a live workout, **Apply to this session** changes only the current exercise while it has no logged sets. A past workout also lets you change tracking before saving. Neither action changes your routine or preference.

| Tracking                  | Plan                           | What to log                                     |
| ------------------------- | ------------------------------ | ----------------------------------------------- |
| Weighted                  | Sets, rep range and rest       | Reps and load                                   |
| Bodyweight                | Sets, rep range and rest       | Reps                                            |
| Bodyweight + added weight | Sets, rep range and rest       | Reps and the extra load                         |
| Machine assisted          | Sets, rep range and rest       | Reps and the assistance selected on the machine |
| Band assisted             | Sets, rep range and rest       | Reps and a band label or resistance             |
| Timed                     | Sets, target duration and rest | Duration of each hold                           |
| Cardio                    | Target duration                | Duration and optional distance in km            |

You can mix all four bodyweight options in one exercise. For example, log five unassisted pull-ups, then eight with 15 kg of machine assistance, then six with a green band. Choose **Mode** on each set. Enter positive amounts for added load and machine assistance.

Enter time as seconds, `m:ss` or `h:mm:ss`. A treadmill run of `25:00` over 5 km shows a pace of `5:00 /km`. Add another activity for a separate interval.

## Routines

A routine contains named days, and each day contains ordered exercises. Each exercise has the targets shown above. Creating a routine does not add a day automatically. Starting a day creates a workout with copies of that day's exercise plan and instruction text, so later plan edits do not rewrite the workout record.

When using **Create with AI**, the draft keeps the two most recent follow-ups (up to 500 characters each) separate from the 1,500-character goal. Editing the goal clears those follow-ups on successful generation.

Users can also start an ad hoc workout. Starting one from an exercise detail page places that exercise into the new workout and selects it immediately. In an empty ad hoc workout, search is ready below the workout clock. During any active workout, use **＋ Add exercise** at the top or scroll to **Add an exercise** after the current movement. Type at least two characters of the name, choose a match and select **＋ Add**. Editing the search text clears the choice. The new exercise opens immediately with its default tracking. Search is unavailable while paused or after completion.

## Replacing an exercise

In an active routine or ad hoc workout, open **Replace exercise** below the movement name. Search for another exercise, choose a result and tap **Replace**. The picker excludes the current exercise. The replacement opens in the same position with its own instructions, previous performance and personal or library tracking default. The workout clock, other exercises and saved routine stay unchanged.

A swap between two rep-based exercises keeps the set count, rep range and rest. A timed hold can pass its targets to another timed hold, and cardio can pass its duration to another cardio exercise. Switching between these categories clears the plan for that exercise in this session. Enter the new values as you train.

Replacement is available only while the exercise has no logged sets or activities. Once you have logged one, use **＋ Add exercise** to continue with a different movement while preserving your results. If another tab replaces the exercise or a deployment leaves an older form open, refresh the workout before logging a set or changing tracking. The app rejects submissions with a missing or mismatched exercise ID.

## Logging and progression

The entry form starts with the plan's maximum reps or target duration. Weighted exercises start at zero if there is no previous load. Loads, machine assistance and band labels carry over from the latest matching mode in this workout or the last completed workout for that exercise. KG or LB controls load and assistance input and display.

Volume counts reps multiplied by external weight, including added weight. Body mass, assistance, holds and cardio contribute no lifted weight. History separates records by tracking mode. It shows best weight and rep count for weighted sets, most added weight, most bodyweight reps, least machine assistance at each rep count and most reps for each band label. Timed records use the longest hold. Cardio records show longest duration plus farthest distance and fastest pace where available. These bests can come from different attempts.

The workout page shows completed sets separately from the next set to log. Exercise instructions and images can be expanded when needed. The user can move between exercises without losing the current selection when pausing or resuming.

## Progress

The dashboard totals elapsed time across completed workouts. **Progress** shows the current week so far and the preceding three or seven weeks. Weeks start on Monday in the calendar time zone. A past workout belongs to the week it finished. The latest week with workouts opens first.

**Sessions** opens by default. Each segment represents one completed workout, even if you trained twice on the same day. Green segments count strength and mixed sessions. Teal segments count cardio-only sessions. The vertical scale uses whole sessions.

Select a week to open individual workout summaries. Switching metrics keeps that week selected. **Time** uses elapsed workout time, splitting cardio-only sessions from the rest. **Cardio** adds recorded activity durations, including intervals inside mixed sessions. These can differ from elapsed session time. **Volume** counts reps multiplied by external weight in your preferred unit. The labels above the bars abbreviate large weights (2.5k means 2,500) and show hours and minutes as h:mm. Select a week to see its full total. A zero means you trained without logging that metric. A dash means there were no completed workouts.

### Exercise trends

Open **Exercises** from Progress or **View my progress** from exercise details. Choose a recent exercise or search the library. Each dot represents one completed workout with a result for that metric, in completion order. The first and latest values use the selected period. Expand a row for the all-time best and links to the original workouts. **All sets** includes attempts with zero reps, which are excluded from records.

- **Weighted** shows heaviest load, most reps in a set, session volume and estimated one-rep maximum. Singles use the actual weight. For two through ten reps the Epley estimate is weight × (1 + reps / 30).
- **Bodyweight** shows best set and total reps. Compare added weight and machine assistance at equal reps. Less assistance plots higher. Each band label has its own rep record. Pullups, Band Assisted Pull-Up and Weighted Pull Ups share a timeline, with the original exercise and mode retained.
- **Timed** shows the longest hold and total time. **Cardio** shows total duration, recorded distance and fastest individual pace in minutes per kilometre. A faster pace plots higher. An activity without distance contributes only to duration.

### Muscle breakdown

**Muscles** groups logged sets by the exercise's primary muscles. It includes timed holds and sets with at least one rep. Cardio and zero-rep attempts are excluded. Each primary muscle gets one count per set, so totals may overlap across muscles. Secondary muscles are excluded. Exercises without a primary muscle appear under **Unclassified**.

Expand a muscle to see sets by week, workouts, distinct training days, the last training date in the period and the exercises that contributed. Select an exercise to see its trends over the same period.

## Past workouts

Select a completion date in **History**, choose a routine day or **Ad hoc workout**, and select **Log past workout**. The date and time are editable. Use the server time zone shown on the form, including for sessions that crossed midnight. The finish time must exist in that zone and cannot be in the future. Enter the workout duration in whole minutes, excluding pauses.

A routine day loads its current exercises in order, with the planned number of sets and maximum reps or target durations. Cardio starts with one activity. Entering the first weight fills blank weights for that exercise. Adjust individual sets, remove exercises you skipped, or add exercises from the library. Adding a set copies the preceding set. To remove the last remaining set or activity, remove the exercise instead. For an ad hoc session, search for an exercise to begin. Include at least one exercise and record at least one set or activity per exercise.

**Save workout** records the whole session at once and returns to its completion day. The workout counts toward the calendar, volume, and personal bests. Previous performance still follows completion time, so entering an older workout does not replace a more recent result. No timers start, and existing workouts and routine plans stay unchanged. Review the details before saving because completed sessions are read-only except for deletion.

## Timers and completion

An active workout has one elapsed-time clock. Paused time is excluded, and finishing the workout stores its elapsed duration. For a timed hold, **Start countdown** runs a countdown on the current page. Log the actual time when ready. Navigating away stops the hold countdown. Logging a set starts the planned rest countdown if rest is enabled. Cardio skips rest. Canceling rest leaves the workout clock and logged set unchanged.

Finishing a workout marks it complete. The overview and history pages show completed sessions in monthly calendars, grouped by completion date in the server's time zone. Dates with sessions show their count. Select a date to see that day's sessions, use the month arrows to browse, or jump directly to a month. Calendar links use the `day` query parameter for a selected date and `month` for browsing without a selected date. The overview links to session summaries without delete controls. History provides Show and Delete actions for the selected day's sessions and returns to the selected date after a deletion. A completed session's summary displays the date, workout duration, exercises, and logged sets; it is read-only except for deleting the session.

## Accounts and preferences

Users can select KG or LB display and LIGHT, DARK, or SYSTEM appearance in Settings. SYSTEM follows the device preference. An administrator can create accounts with permanent or temporary passwords, reset passwords, enable or disable accounts, and delete accounts. Administrators cannot disable or delete their own account. User data inspection is read-only and uses separate routine and workout detail pages.

## Create with AI

When enabled, open **Routines → Create with AI**. By default, Ollama starts loading the text model while you type. You can submit immediately, though the first response may still take longer if loading is in progress.

Describe your goals, experience and limitations, then review the proposed name, schedule and restrictions. Use catalog equipment names such as `body only`, `machine`, `bands`, `cable`, `barbell` and `dumbbell`. Blank equipment permits all categories. The exercise count applies to each non-cardio session and includes warm-ups and holds. Zero lets the planner choose.

**Training split** separates weekly visits from the sessions in your routine. For example, ask for 2–3 visits a week, one hour on the treadmill and 1–1.5 hour push, pull and leg workouts. The builder proposes a 60-minute cardio session, Push + Legs and Pull + Legs. Select **Separate push, pull and legs** to use three strength sessions instead. With two weekly visits, do cardio and the next strength session. With three, do cardio and the next two strength sessions. Continue where you left off the following week.

You can also ask for “upper/lower body four days per week”, “upper body + core / lower body + core” or “three full-body days”. Check the session labels in **Training split**. On strength days the builder treats upper body as push and pull, lower body as legs, and full body as all three. Include **Core** in a label to allocate separate core work. Groups that appear on more days get a smaller share of a mixed session. The builder favors different exercises across days. Select **Avoid repeats across days** to require unique exercises.

With **Push + Legs** and **Pull + Legs**, expect about two leg exercises in each five- or six-exercise workout. Push usually includes a squat or leg press. Pull usually includes a hip hinge or hip thrust. The builder considers the other session’s leg sets when regenerating a day. Locks, required exercises and equipment limits can change the mix.

Select **Edit** on a session to change the focus, duration and required movements. **Mixed** allows different exercise types. **Strength** uses rep-based strength exercises. **Cardio** plans one activity for the exact number of minutes entered. A minimum is optional for mixed and strength sessions. The generator checks estimated duration against both bounds. A narrow window, restrictive equipment or too few exercises may prevent a match. Widen the range or use an automatic count to try again.

Add or remove sessions before generating. Unlock all movements to change the number of sessions after generation. The review supports up to seven sessions. Saving creates ordinary routine days with the reviewed exercises and targets. Visit ranges guide the preview only. Choose the day to start on each visit yourself.

To require specific lifts, list them in the initial request. For example, “I want dumbbell bench press, deadlift and barbell squat” adds all three to **Required across the routine**. The builder interprets “deadlift” as Barbell Deadlift. Name a variation such as Romanian Deadlift if you prefer it. In the combined split, the builder puts the press and squat on Push + Legs and the deadlift on Pull + Legs. To choose a specific day yourself, move the lift to that session’s required movements.

Check the suggested fields carefully. “No equipment” selects `body only`. For “Improve my pull-up progression. Include assisted pull-ups.” the planner uses progression as the goal and reserves assisted pull-ups as the required movement. You can edit the required movements before generating. For a request like “Start every day with a 10-minute treadmill run, then two strength exercises and finish with a timed core hold,” keep `treadmill, timed core` in **Required across the routine** to repeat the opening and finish each day. Remove a term to release that position. Choose a count that includes both activities.

Mention your experience level in the goal to guide exercise difficulty. For example, a beginner request filters out intermediate and expert catalog entries. Assisted pull-up progression avoids suggesting muscle-ups. The planner favors relevant movements each day and limits similar variations, such as two versions of the same incline press. For multiple muscle groups it tries to spread exercises across them when the available choices allow it. For pull-up progression it puts practice first, adds a horizontal row and leaves room for complementary work, such as curls or face pulls. Locks and required movements take priority. Put a specialist exercise in the required field to request it explicitly.

The planner names sessions from the selected exercises, including the main movement. Replacing an exercise in the draft can update the suggested name. To keep a custom name, edit the session focus in the review. The planned Push, Pull, Legs and Cardio labels stay in place.

For a 60–90 minute strength session, automatic planning typically suggests 5–6 exercises and 16–20 working sets. Expect compound lifts first, then accessories. Rep ranges such as 8–12 let you add reps before increasing the weight. The usual rest is 2–3 minutes for heavy compound lifts and 60–90 seconds for isolation and unassisted bodyweight work. Beginner bodyweight exercises and holds generally use 30–60 seconds. Include specific targets such as `6x2` or `15 seconds of rest` in the request if you want them.

The preview includes a warm-up allowance of up to ten minutes and two minutes between exercises on strength days. It uses the upper end of the rep range, allows time for both sides on single-arm and single-leg lifts, and includes rest between sets. For sessions consisting entirely of bodyweight reps and optional holds, the estimate includes three minutes to warm up and 30 seconds between movements. Opening cardio counts as the warm-up. A dedicated hour on the treadmill stays at 60 minutes. Equipment queues and individual pace can change the actual duration.

Before saving, check the exercise order, tracking, targets and time estimates. Tap an exercise name to see its details. Open **Edit or replace** below an exercise to change the movement or its targets. The editor spans the width of the day card, keeping the current plan visible above it. It uses the same fuzzy picker and plan fields as saved routines. Lock movements you want to keep when regenerating a day or refining the week. Enter a follow-up request in **Refine or regenerate the routine** and update any conflicting limits in the form. Regeneration can take several model calls. A failed request leaves your last draft available.

There is one temporary draft per signed-in session. Discard it to start over. **Save routine** creates a regular routine. Leaving the page does not start a workout or save a routine. Signing out ends the session and clears unsaved work.

### Import and personalize

To favor familiar exercises, enable **Prefer familiar exercises** before generating a routine. The planner gives priority to matches among your 20 most frequently trained exercises over the last 90 days. Only completed workouts with recorded sets count. You can turn it off before regenerating.

To import an existing program from an empty builder, expand **Import a text PDF** or **Import a PDF or screenshot**. Choose a file up to 4 MB. PDFs need selectable text, at most six pages and up to 5000 characters. For a scanned page, use a PNG or JPEG screenshot when a vision model is configured. Crop to the routine so the image fits within 4096 pixels per side and six megapixels.

If a file cannot be imported, the builder reopens the upload panel with the reason above the file chooser. Choose the file again after correcting it. A file larger than 4 MB is flagged before upload.

**Preview import** reads supported tables locally. Each numbered day needs a heading like “Day 1 - Upper” and columns for **Exercise** and **Sets x Rep Range**. The reader uses the main exercise and preserves sets and rep ranges. It skips the optional **Options** and **RIR** columns. Rest defaults to 60 seconds. Other layouts go to the configured provider for transcription. If a long plan exceeds the model’s output limit, try fewer days at a time.

If **Check exercise matches** appears, review the suggested library names. For example, “Cable Flyes” can refer to several exercises. Use **View details** to check the suggested Cable Crossover, or search for another variation and tap **Details** to compare it. Tap the exercise name in the results to select it. Fill any blank fields, then select **Preview routine**. Each selection applies to every occurrence of that name. You can replace individual exercises in the preview. Check the days and targets against the source before saving. The same edit, lock, regeneration and save controls work for imported plans.

### Cardio activities

Log a duration, with optional distance. Expand **optional details** to choose a machine or outdoor activity and record settings, heart rate or calories. Enter any two of duration, speed and distance to calculate the third. A measured distance takes priority when calculating pace. Estimated distances are marked and recalculated on edit. Leave unknown values blank. Resistance and level scales vary by machine.
