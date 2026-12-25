-- Team workspaces of the previous release and their pause of sending: one that never paused (979901), one that paused and
-- resumed twice (979902), one that is paused (979903), and one that was purged while it was paused (979904). The
-- conversion moves the pause and the count of pauses into the row of feedback settings. The workspaces are not active,
-- so no job of the upgraded release works on them.
DO $$
BEGIN
    INSERT INTO workspace (id, account_login, account_type, display_name, slug, status)
    VALUES (979901, 'feedback-sending-never', 'ORG', 'Never', 'feedback-sending-never', 'SUSPENDED'),
           (979902, 'feedback-sending-resumed', 'ORG', 'Resumed', 'feedback-sending-resumed', 'SUSPENDED'),
           (979903, 'feedback-sending-paused', 'ORG', 'Paused', 'feedback-sending-paused', 'SUSPENDED'),
           (979904, 'feedback-sending-purged', 'ORG', 'Purged', 'feedback-sending-purged', 'PURGED');
    IF to_regclass('public.practice_settings') IS NOT NULL THEN
        -- A release that already has the table writes the row itself.
        INSERT INTO practice_settings (workspace_id, version)
        VALUES (979901, 0), (979902, 0), (979903, 0), (979904, 0);
    END IF;
    IF to_regclass('public.feedback_settings') IS NOT NULL THEN
        INSERT INTO feedback_settings (workspace_id, version, delivery_status, pause_count)
        VALUES (979901, 0, 'ACTIVE', 0), (979902, 0, 'ACTIVE', 2), (979903, 0, 'PAUSED', 1), (979904, 0, 'PAUSED', 5);
    ELSE
        UPDATE workspace w SET practice_delivery_status = v.status, practice_rollout_revision = v.pauses
        FROM (VALUES (979902, 'ACTIVE', 2), (979903, 'PAUSED', 1), (979904, 'PAUSED', 5)) AS v (id, status, pauses)
        WHERE w.id = v.id;
    END IF;
END
$$;
