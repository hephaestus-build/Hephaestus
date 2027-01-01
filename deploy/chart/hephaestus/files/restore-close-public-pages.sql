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
INSERT INTO public_usage_policy (id, public_usage_allowed, version) VALUES (1, FALSE, 1)
ON CONFLICT (id) DO UPDATE SET public_usage_allowed = FALSE, version = public_usage_policy.version + 1
WHERE public_usage_policy.public_usage_allowed IS DISTINCT FROM FALSE;

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM public_usage_policy WHERE id = 1 AND public_usage_allowed IS FALSE) THEN
        RAISE EXCEPTION 'restore did not close the Statistics page';
    END IF;
    IF EXISTS (SELECT 1 FROM account WHERE public_activity_visible) THEN
        RAISE EXCEPTION 'restore did not hide the stored choices to show public activity';
    END IF;
END
$$;

COMMIT;
