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

-- Before the address setting existed there was nothing to copy. Otherwise all three fields travel together.
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM connection_public_address WHERE id = 1 AND
            ((public_address IS NULL AND public_address_confirmed_at IS NULL AND NOT provider_changes_held)
            OR (public_address = 'https://source.example.org' AND public_address_confirmed_at = '2026-12-22 11:15:30.123456+00'
                AND provider_changes_held AND version = 7))) THEN
        RAISE EXCEPTION 'The stored address, confirmation or hold did not survive the upgrade';
    END IF;
END
$$;

-- Each release that an upgrade can start from has silent mode, so its values always travel together.
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM silent_mode WHERE id = 1 AND engaged AND reason = 'Seeded before the upgrade'
            AND changed_at = '2026-12-23 12:15:30.123456+00' AND changed_by_account_id IS NULL) THEN
        RAISE EXCEPTION 'The stored silent mode did not survive the upgrade';
    END IF;
END
$$;

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM operator_statement WHERE id = 1 AND name = 'Seeded University'
            AND statement_url = 'https://example.org/operator' AND not_employer
            AND support_resources = 'Ask the counselling service') THEN
        RAISE EXCEPTION 'The stored operator statement did not survive the upgrade';
    END IF;
    IF NOT EXISTS (SELECT FROM database_restore WHERE id = 1 AND restored_at = '2026-12-20 09:15:30.123+00'
            AND restore_point = '2026-12-20 07:00:00.123456+00') THEN
        RAISE EXCEPTION 'The stored restore did not survive the upgrade';
    END IF;
END
$$;

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM public_usage_policy WHERE id = 1 AND NOT public_usage_allowed
            AND public_usage_withdrawn = '["2026-04"]') THEN
        RAISE EXCEPTION 'The stored switch or withdrawal of Hephaestus in numbers did not survive the upgrade';
    END IF;
END
$$;
