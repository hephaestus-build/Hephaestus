BEGIN;

-- Only an open value changes, so a second run changes nothing.
UPDATE workspace
SET public_activity_enabled = FALSE,
    public_activity_search_engines = FALSE,
    public_activity_contributors_without_account = FALSE
WHERE public_activity_enabled
    OR public_activity_search_engines
    OR public_activity_contributors_without_account;

-- Each workspace that publishes again asks these people again. A person who is hidden keeps the answer.
WITH hidden AS (
    UPDATE account
    SET public_activity_visible = FALSE,
        version = version + 1
    WHERE public_activity_visible
    RETURNING id
)
UPDATE membership
SET public_activity_seen = FALSE
FROM hidden
WHERE membership.account_id = hidden.id
    AND membership.public_activity_seen;

-- The configured default applies while no choice is stored, so an instance without a row gets one. Its version is 1:
-- a page that an admin loaded without a row names version 0, and must not save over the closed choice.
DO $$
DECLARE
    has_policy BOOLEAN := to_regclass('public.public_activity_policy') IS NOT NULL;
    has_usage BOOLEAN := EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid = 'instance_settings'::regclass
        AND attname = 'public_usage_allowed' AND NOT attisdropped);
    closed BOOLEAN;
BEGIN
    INSERT INTO instance_settings (id, version) VALUES (1, 1) ON CONFLICT (id) DO NOTHING;

    IF has_usage THEN
        UPDATE instance_settings SET public_usage_allowed = FALSE, version = version + 1
        WHERE public_usage_allowed IS DISTINCT FROM FALSE;
        SELECT public_usage_allowed IS FALSE INTO closed FROM instance_settings WHERE id = 1;
        IF closed IS NOT TRUE THEN
            RAISE EXCEPTION 'restore did not close Hephaestus in numbers';
        END IF;
    END IF;

    -- The choice is a column of instance_settings in a backup from before the table public_activity_policy.
    IF has_policy THEN
        INSERT INTO public_activity_policy (id, allowed, version) VALUES (1, FALSE, 1)
        ON CONFLICT (id) DO UPDATE SET allowed = FALSE, version = public_activity_policy.version + 1
        WHERE public_activity_policy.allowed IS DISTINCT FROM FALSE;
        SELECT allowed IS FALSE INTO closed FROM public_activity_policy WHERE id = 1;
    ELSE
        UPDATE instance_settings SET public_activity_allowed = FALSE, version = version + 1
        WHERE public_activity_allowed IS DISTINCT FROM FALSE;
        SELECT public_activity_allowed IS FALSE INTO closed FROM instance_settings WHERE id = 1;
    END IF;
    IF closed IS NOT TRUE
        OR EXISTS (SELECT 1 FROM workspace WHERE public_activity_enabled
            OR public_activity_search_engines OR public_activity_contributors_without_account)
        OR EXISTS (SELECT 1 FROM account WHERE public_activity_visible)
    THEN
        RAISE EXCEPTION 'restore did not close the public activity pages';
    END IF;
END
$$;

COMMIT;
