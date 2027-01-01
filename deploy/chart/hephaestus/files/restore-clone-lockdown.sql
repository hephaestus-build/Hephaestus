BEGIN;
SET LOCAL row_security = off;

-- The work stops too: no review starts and no model is called.
DO $$
DECLARE
    stopped BOOLEAN;
BEGIN
    INSERT INTO emergency_stop (id, engaged, stopped_at) VALUES (1, TRUE, clock_timestamp())
    ON CONFLICT (id) DO UPDATE SET engaged = TRUE, stopped_at = EXCLUDED.stopped_at, revision = gen_random_uuid()
    RETURNING engaged INTO stopped;
    IF stopped IS NOT TRUE THEN
        RAISE EXCEPTION 'restore clone lockdown did not turn on the emergency stop';
    END IF;
END
$$;

DO $$
BEGIN
    PERFORM silence_organizations('Restore clone: pre-boot safety lock', clock_timestamp(), NULL, TRUE);
    IF EXISTS (
        SELECT FROM organization o LEFT JOIN silent_mode s ON s.organization_id = o.id
        WHERE s.engaged IS DISTINCT FROM TRUE
    ) THEN
        RAISE EXCEPTION 'restore clone lockdown did not turn on silent mode';
    END IF;
END
$$;

-- The same file runs before and after the migration. Lock silent mode before the address.
DO $$
DECLARE
    held BOOLEAN;
BEGIN
    INSERT INTO connection_public_address (id, provider_changes_held) VALUES (1, TRUE)
    ON CONFLICT (id) DO UPDATE SET provider_changes_held = TRUE,
        version = connection_public_address.version + 1
    RETURNING provider_changes_held INTO held;
    IF held IS NOT TRUE THEN
        RAISE EXCEPTION 'restore clone lockdown did not hold provider changes';
    END IF;
END
$$;

UPDATE workspace
SET practice_review_event_enabled = FALSE,
    practice_review_request_enabled = FALSE;

UPDATE review_settings SET version = version + 1;

INSERT INTO mentoring_organization (organization_id, enabled, off_count)
SELECT id, FALSE, 1 FROM organization
ON CONFLICT (organization_id) DO UPDATE SET enabled = FALSE, off_count = mentoring_organization.off_count + 1;

INSERT INTO review_organization (organization_id, enabled, off_count, off_at)
SELECT id, FALSE, 1, clock_timestamp() FROM organization
ON CONFLICT (organization_id) DO UPDATE SET enabled = FALSE, off_count = review_organization.off_count + 1,
    off_at = clock_timestamp();

DO $$
BEGIN
    IF EXISTS (SELECT FROM organization o WHERE NOT EXISTS (
            SELECT FROM mentoring_organization m WHERE m.organization_id = o.id AND NOT m.enabled)
        OR NOT EXISTS (SELECT FROM review_organization r WHERE r.organization_id = o.id AND NOT r.enabled)) THEN
        RAISE EXCEPTION 'restore clone lockdown did not turn off Mentoring and Reviews of each organization';
    END IF;
END
$$;

-- Hephaestus answers wherever a conversation model binding is enabled; disable every one, and an admin re-enables them under AI models.
UPDATE workspace_model_assignment
SET enabled = FALSE,
    updated_at = now()
WHERE purpose = 'CONVERSATION';

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM workspace_model_assignment WHERE purpose = 'CONVERSATION' AND enabled) THEN
        RAISE EXCEPTION 'restore clone lockdown did not engage';
    END IF;
END
$$;

COMMIT;
