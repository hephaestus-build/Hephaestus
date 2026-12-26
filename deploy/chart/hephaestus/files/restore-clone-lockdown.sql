BEGIN;

INSERT INTO instance_settings (id, silent_mode_engaged, version)
VALUES (1, TRUE, 0)
ON CONFLICT (id) DO NOTHING;

UPDATE instance_settings
SET silent_mode_engaged = TRUE,
    silent_mode_reason = 'Restore clone: pre-boot safety lock',
    silent_mode_changed_at = now(),
    silent_mode_changed_by_account_id = NULL,
    version = version + 1
WHERE id = 1;

UPDATE workspace
SET practice_config_version = practice_config_version + 1,
    practice_review_event_enabled = FALSE,
    practice_review_request_enabled = FALSE;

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

-- A backup from before this column has nothing to set here. The restore guide runs this file again after the migration, which adds the column.
DO $$
DECLARE
    held BOOLEAN;
BEGIN
    IF EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid = 'instance_settings'::regclass
            AND attname = 'provider_changes_held' AND NOT attisdropped) THEN
        EXECUTE 'UPDATE instance_settings SET provider_changes_held = TRUE WHERE id = 1 RETURNING provider_changes_held'
            INTO held;
        IF held IS NOT TRUE THEN
            RAISE EXCEPTION 'restore clone lockdown did not hold provider changes';
        END IF;
    END IF;
END
$$;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM instance_settings WHERE id = 1 AND NOT silent_mode_engaged)
        OR EXISTS (SELECT 1 FROM workspace_model_assignment WHERE purpose = 'CONVERSATION' AND enabled)
    THEN
        RAISE EXCEPTION 'restore clone lockdown did not engage';
    END IF;
END
$$;

COMMIT;
