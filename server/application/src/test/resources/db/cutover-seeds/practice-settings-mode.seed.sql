-- Team workspaces of the previous release and their default feedback mode: one that never chose one (979801), one that
-- turned the copy on the work on (979802), one with a mode and no copy (979803), and one that was purged with its mode
-- off (979804). The conversion moves each value into the row of practice settings. The workspaces are not active, so no
-- job of the upgraded release works on them.
DO $$
BEGIN
    INSERT INTO workspace (id, account_login, account_type, display_name, slug, status)
    VALUES (979801, 'practice-mode-unset', 'ORG', 'Unset', 'practice-mode-unset', 'SUSPENDED'),
           (979802, 'practice-mode-copy', 'ORG', 'Copy', 'practice-mode-copy', 'SUSPENDED'),
           (979803, 'practice-mode-request', 'ORG', 'On request', 'practice-mode-request', 'SUSPENDED'),
           (979804, 'practice-mode-purged', 'ORG', 'Purged', 'practice-mode-purged', 'PURGED');
    IF to_regclass('public.practice_settings') IS NOT NULL THEN
        -- A release that already has the table writes the row itself.
        INSERT INTO practice_settings (workspace_id, version)
        VALUES (979801, 0), (979802, 0), (979803, 0), (979804, 0);
    END IF;
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'workspace'
                 AND column_name = 'practice_default_feedback_mode') THEN
        UPDATE workspace w SET practice_default_feedback_mode = v.mode, work_copy_enabled = v.work_copy
        FROM (VALUES (979802, 'AUTOMATIC', true), (979803, 'ON_REQUEST', false), (979804, 'OFF', false))
            AS v (id, mode, work_copy)
        WHERE w.id = v.id;
    ELSE
        UPDATE practice_settings s SET default_feedback_mode = v.mode, work_copy_enabled = v.work_copy
        FROM (VALUES (979802, 'AUTOMATIC', true), (979803, 'ON_REQUEST', false), (979804, 'OFF', false))
            AS v (id, mode, work_copy)
        WHERE s.workspace_id = v.id;
    END IF;
END
$$;
