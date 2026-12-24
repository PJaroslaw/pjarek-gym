CREATE DOMAIN tracking_mode AS TEXT CHECK (
  VALUE IN (
    'WEIGHTED',
    'BODYWEIGHT',
    'ADDED',
    'ASSISTED',
    'BAND',
    'TIMED',
    'CARDIO'
  )
);

CREATE TABLE exercise_preference (
  owner_id UUID NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
  exercise_id BIGINT NOT NULL REFERENCES exercise (id) ON DELETE CASCADE,
  tracking tracking_mode NOT NULL,
  PRIMARY KEY (owner_id, exercise_id)
);

ALTER TABLE routine_item
ADD COLUMN tracking tracking_mode NOT NULL DEFAULT 'WEIGHTED',
ADD COLUMN target_seconds INTEGER,
ALTER COLUMN min_reps
DROP NOT NULL,
ALTER COLUMN max_reps
DROP NOT NULL,
ADD CONSTRAINT routine_tracking_target CHECK (
  (
    tracking IN ('TIMED', 'CARDIO')
    AND target_seconds IS NOT NULL
    AND target_seconds > 0
    AND min_reps IS NULL
    AND max_reps IS NULL
  )
  OR (
    tracking NOT IN ('TIMED', 'CARDIO')
    AND target_seconds IS NULL
    AND min_reps IS NOT NULL
    AND max_reps IS NOT NULL
  )
);

ALTER TABLE workout_exercise
ADD COLUMN tracking tracking_mode NOT NULL DEFAULT 'WEIGHTED',
ADD COLUMN target_seconds INTEGER CHECK (target_seconds > 0),
ALTER COLUMN min_reps
DROP NOT NULL,
ALTER COLUMN max_reps
DROP NOT NULL;

ALTER TABLE workout_set
ADD COLUMN tracking tracking_mode NOT NULL DEFAULT 'WEIGHTED',
ADD COLUMN assistance_kg NUMERIC(8, 2) CHECK (assistance_kg > 0),
ADD COLUMN band VARCHAR(80) CHECK (length(trim(band)) > 0),
ADD COLUMN duration_seconds INTEGER CHECK (duration_seconds > 0),
ADD COLUMN distance_km NUMERIC(9, 3) CHECK (distance_km > 0),
ALTER COLUMN reps
DROP NOT NULL,
ALTER COLUMN weight
DROP NOT NULL,
ADD CONSTRAINT set_measurements CHECK (
  (reps IS NULL) = (tracking IN ('TIMED', 'CARDIO'))
  AND (duration_seconds IS NOT NULL) = (tracking IN ('TIMED', 'CARDIO'))
  AND (weight IS NOT NULL) = (tracking IN ('WEIGHTED', 'ADDED'))
  AND (
    tracking <> 'ADDED'
    OR weight > 0
  )
  AND (assistance_kg IS NOT NULL) = (tracking = 'ASSISTED')
  AND (band IS NOT NULL) = (tracking = 'BAND')
  AND (
    distance_km IS NULL
    OR tracking = 'CARDIO'
  )
);
