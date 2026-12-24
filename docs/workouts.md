# Workout behavior

## Exercise library and search

The catalog is imported from `yuhonas/free-exercise-db`. Exercise IDs are numeric catalog identifiers; `source_id` identifies the upstream record. The exercise picker searches names. The full library searches names, primary-muscle metadata, and equipment. Search terms may be entered in any order and tolerate misspellings through PostgreSQL's `pg_trgm` extension.

## Routines

A routine contains named days, and each day contains ordered exercises. A plan records a set count, minimum and maximum rep counts, and rest duration. Creating a routine does not add a day automatically. Starting a day creates a workout with copies of that day's exercise plan and instruction text, so later plan edits do not rewrite the workout record.

Users can also start an ad hoc workout. Starting one from an exercise detail page places that exercise into the new workout and selects it immediately. An exercise added to an active workout becomes the selected exercise.

## Logging and progression

Each logged set stores repetitions and weight. For a planned exercise, the rep field starts at the plan's maximum reps. Weight starts at zero when there is no previous set, then uses the latest set from the current workout or the most recent completed workout for the same exercise. Weight is stored in kilograms; the user's KG or LB preference controls display and input conversion.

The workout page shows completed sets separately from the next set to log. Exercise instructions and images can be expanded when needed. The user can move between exercises without losing the current selection when pausing or resuming.

## Past workouts

Select a completion date in **History**, choose a routine day or **Ad hoc workout**, and select **Log past workout**. The date and time are editable. Use the server time zone shown on the form, including for sessions that crossed midnight. The finish time must exist in that zone and cannot be in the future. Enter the workout duration in whole minutes, excluding pauses.

A routine day loads its current exercises in order, with the planned number of sets and maximum reps. Entering the first weight fills blank weights for that exercise. Adjust individual sets, remove exercises you skipped, or add exercises from the library. Adding a set copies the preceding set. For an ad hoc session, search for an exercise to begin. Include at least one exercise with at least one set, and enter zero for an unweighted set.

**Save workout** records the whole session at once and returns to its completion day. The workout counts toward the calendar, volume, and personal bests. Previous performance still follows completion time, so entering an older workout does not replace a more recent result. No timers start, and existing workouts and routine plans stay unchanged. Review the details before saving because completed sessions are read-only except for deletion.

## Timers and completion

An active workout has one elapsed-time clock. Paused time is excluded, and finishing the workout stores its elapsed duration. Logging a set starts that exercise's rest countdown; canceling the countdown does not change the workout clock or logged set.

Finishing a workout marks it complete. The overview and history pages show completed sessions in monthly calendars, grouped by completion date in the server's time zone. Dates with sessions show their count. Select a date to see that day's sessions, use the month arrows to browse, or jump directly to a month. Calendar links use the `day` query parameter for a selected date and `month` for browsing without a selected date. The overview links to session summaries without delete controls. History provides Show and Delete actions for the selected day's sessions and returns to the selected date after a deletion. A completed session's summary displays the date, workout duration, exercises, and logged sets; it is read-only except for deleting the session.

## Accounts and preferences

Users can select KG or LB display and LIGHT, DARK, or SYSTEM appearance in Settings. SYSTEM follows the device preference. An administrator can create accounts with permanent or temporary passwords, reset passwords, enable or disable accounts, and delete accounts. Administrators cannot disable or delete their own account. User data inspection is read-only and uses separate routine and workout detail pages.
