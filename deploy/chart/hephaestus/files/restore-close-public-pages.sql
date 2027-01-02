BEGIN;
SET LOCAL row_security = off;

-- Only an open value changes, so a second run changes nothing.
-- The configured default applies while no choice is stored, so a closed choice is stored in each case.
INSERT INTO public_usage_policy (id, public_usage_allowed) VALUES (1, FALSE)
ON CONFLICT (id) DO UPDATE SET public_usage_allowed = FALSE
WHERE public_usage_policy.public_usage_allowed;

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM public_usage_policy WHERE NOT public_usage_allowed) THEN
        RAISE EXCEPTION 'restore did not close the Statistics page';
    END IF;
END
$$;

COMMIT;
