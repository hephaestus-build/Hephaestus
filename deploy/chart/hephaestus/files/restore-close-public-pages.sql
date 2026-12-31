BEGIN;

-- Only an open value changes, so a second run changes nothing.
-- No page uses this choice. The export of the person still shows it, and the backup can hold an answer that the person
-- changed later.
UPDATE account
SET public_activity_visible = FALSE,
    version = version + 1
WHERE public_activity_visible;

-- The configured default applies while no choice is stored, so an instance without a row gets one. Its version is 1:
-- a page that an admin loaded without a row names version 0, and must not save over the closed choice.
DO $$
DECLARE
    has_usage_policy BOOLEAN := to_regclass('public.public_usage_policy') IS NOT NULL;
    has_usage BOOLEAN := EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid = to_regclass('public.instance_settings')
        AND attname = 'public_usage_allowed' AND NOT attisdropped);
    has_activity_page BOOLEAN := EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid = to_regclass('public.workspace')
        AND attname = 'public_activity_enabled' AND NOT attisdropped);
    closed BOOLEAN;
BEGIN
    -- The choice is a column of instance_settings in a backup from before the table public_usage_policy.
    IF has_usage_policy THEN
        INSERT INTO public_usage_policy (id, public_usage_allowed, version) VALUES (1, FALSE, 1)
        ON CONFLICT (id) DO UPDATE SET public_usage_allowed = FALSE, version = public_usage_policy.version + 1
        WHERE public_usage_policy.public_usage_allowed IS DISTINCT FROM FALSE;
        SELECT public_usage_allowed IS FALSE INTO closed FROM public_usage_policy WHERE id = 1;
    ELSIF has_usage THEN
        INSERT INTO instance_settings (id, version) VALUES (1, 1) ON CONFLICT (id) DO NOTHING;
        UPDATE instance_settings SET public_usage_allowed = FALSE, version = version + 1
        WHERE public_usage_allowed IS DISTINCT FROM FALSE;
        SELECT public_usage_allowed IS FALSE INTO closed FROM instance_settings WHERE id = 1;
    ELSE
        closed := TRUE;
    END IF;
    IF closed IS NOT TRUE THEN
        RAISE EXCEPTION 'restore did not close the Statistics page';
    END IF;
    -- An older release can start on this database, as in a drill with its own chart, and it serves the page of each
    -- workspace that publishes one. A later release has no such page and no such column.
    IF has_activity_page THEN
        UPDATE workspace SET public_activity_enabled = FALSE WHERE public_activity_enabled;
        IF EXISTS (SELECT 1 FROM workspace WHERE public_activity_enabled) THEN
            RAISE EXCEPTION 'restore did not close the public activity pages';
        END IF;
    END IF;
    IF EXISTS (SELECT 1 FROM account WHERE public_activity_visible) THEN
        RAISE EXCEPTION 'restore did not hide the stored choices to show public activity';
    END IF;
END
$$;

COMMIT;
