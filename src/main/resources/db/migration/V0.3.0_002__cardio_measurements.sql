ALTER TABLE workout_set
    ADD COLUMN cardio jsonb,
    ADD COLUMN estimated_distance boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT cardio_details CHECK (
        cardio IS NULL OR (tracking = 'CARDIO' AND jsonb_typeof(cardio) = 'object')
    ),
    ADD CONSTRAINT estimated_cardio_distance CHECK (
        NOT estimated_distance OR (cardio IS NOT NULL AND distance_km IS NOT NULL)
    );
