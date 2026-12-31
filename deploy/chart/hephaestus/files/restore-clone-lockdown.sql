BEGIN;

-- The work stops too: no review starts and no model is called. A backup from before the table gets its stop on the second pass.
DO $$
DECLARE
    stopped BOOLEAN;
BEGIN
    IF to_regclass('public.emergency_stop') IS NULL THEN
        RETURN;
    END IF;
    INSERT INTO emergency_stop (id, engaged, stopped_at) VALUES (1, TRUE, clock_timestamp())
    ON CONFLICT (id) DO UPDATE SET engaged = TRUE, stopped_at = EXCLUDED.stopped_at, revision = gen_random_uuid()
    RETURNING engaged INTO stopped;
    IF stopped IS NOT TRUE THEN
        RAISE EXCEPTION 'restore clone lockdown did not turn on the emergency stop';
    END IF;
END
$$;

-- Silent mode is a set of columns of instance_settings in a backup from before the table silent_mode.
DO $$
DECLARE
    silent BOOLEAN;
BEGIN
    IF to_regclass('public.silent_mode') IS NOT NULL THEN
        INSERT INTO silent_mode (id, engaged, reason, changed_at)
        VALUES (1, TRUE, 'Restore clone: pre-boot safety lock', now())
        ON CONFLICT (id) DO UPDATE SET engaged = TRUE, reason = EXCLUDED.reason, changed_at = EXCLUDED.changed_at,
            changed_by_account_id = NULL, revision = gen_random_uuid()
        RETURNING engaged INTO silent;
    ELSE
        INSERT INTO instance_settings (id, silent_mode_engaged, silent_mode_reason, silent_mode_changed_at)
        VALUES (1, TRUE, 'Restore clone: pre-boot safety lock', now())
        ON CONFLICT (id) DO UPDATE SET silent_mode_engaged = TRUE, silent_mode_reason = EXCLUDED.silent_mode_reason,
            silent_mode_changed_at = EXCLUDED.silent_mode_changed_at, silent_mode_changed_by_account_id = NULL,
            version = instance_settings.version + 1
        RETURNING silent_mode_engaged INTO silent;
    END IF;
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
    IF to_regclass('public.connection_public_address') IS NOT NULL THEN
        INSERT INTO connection_public_address (id, provider_changes_held) VALUES (1, TRUE)
        ON CONFLICT (id) DO UPDATE SET provider_changes_held = TRUE,
            version = connection_public_address.version + 1
        RETURNING provider_changes_held INTO held;
    ELSIF EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid = 'instance_settings'::regclass
            AND attname = 'provider_changes_held' AND NOT attisdropped) THEN
        UPDATE instance_settings SET provider_changes_held = TRUE WHERE id = 1 RETURNING provider_changes_held INTO held;
    ELSE
        -- A backup from before the address setting gets its hold on the second pass, before any server starts.
        RETURN;
    END IF;
    IF held IS NOT TRUE THEN
        RAISE EXCEPTION 'restore clone lockdown did not hold provider changes';
    END IF;
END
$$;

UPDATE workspace
SET practice_review_event_enabled = FALSE,
    practice_review_request_enabled = FALSE;

DO $$
BEGIN
    IF to_regclass('public.review_settings') IS NOT NULL THEN
        UPDATE review_settings SET version = version + 1;
    ELSE
        EXECUTE 'UPDATE workspace SET practice_config_version = practice_config_version + 1';
    END IF;
END
$$;

-- The pause of sending is a column of workspace in a backup from before the table feedback_settings.
DO $$
DECLARE
    sending BOOLEAN;
BEGIN
    IF to_regclass('public.feedback_settings') IS NOT NULL THEN
        UPDATE feedback_settings
        SET delivery_status = 'PAUSED', pause_count = pause_count + 1, version = version + 1;
        SELECT EXISTS (SELECT 1 FROM workspace w WHERE NOT EXISTS (
            SELECT 1 FROM feedback_settings s WHERE s.workspace_id = w.id AND s.delivery_status = 'PAUSED'))
        INTO sending;
    ELSE
        EXECUTE 'UPDATE workspace SET practice_delivery_status = ''PAUSED'','
            ' practice_rollout_revision = practice_rollout_revision + 1';
        EXECUTE 'SELECT EXISTS (SELECT 1 FROM workspace WHERE practice_delivery_status <> ''PAUSED'')'
        INTO sending;
    END IF;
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
