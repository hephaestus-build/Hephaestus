BEGIN;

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
DECLARE
    silent BOOLEAN;
BEGIN
    INSERT INTO silent_mode (id, engaged, reason, changed_at)
    VALUES (1, TRUE, 'Restore clone: pre-boot safety lock', now())
    ON CONFLICT (id) DO UPDATE SET engaged = TRUE, reason = EXCLUDED.reason, changed_at = EXCLUDED.changed_at,
        changed_by_account_id = NULL, revision = gen_random_uuid()
    RETURNING engaged INTO silent;
    IF silent IS NOT TRUE THEN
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

DO $$
DECLARE
    sending BOOLEAN;
BEGIN
    UPDATE feedback_settings
    SET delivery_status = 'PAUSED', pause_count = pause_count + 1, version = version + 1;
    SELECT EXISTS (SELECT 1 FROM workspace w WHERE NOT EXISTS (
        SELECT 1 FROM feedback_settings s WHERE s.workspace_id = w.id AND s.delivery_status = 'PAUSED'))
    INTO sending;
    IF sending THEN
        RAISE EXCEPTION 'restore clone lockdown did not pause the feedback of each workspace';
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
