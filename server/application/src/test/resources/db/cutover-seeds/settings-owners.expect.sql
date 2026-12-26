-- The choice is the stored one, with its version. The review history has a start in each database that has a review: the
-- stored one, or for a release from before the start the one that the upgrade set.
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM public_activity_policy WHERE NOT allowed AND version = 7) THEN
        RAISE EXCEPTION 'The seeded choice about public activity did not keep its value and its version';
    END IF;
    IF EXISTS (SELECT FROM review) AND NOT EXISTS (SELECT FROM review_history) THEN
        RAISE EXCEPTION 'The review history has no start, so reviews would read the private records from before it';
    END IF;
END
$$;
