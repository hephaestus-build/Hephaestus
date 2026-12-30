-- Workspace 979931 follows selected projects and finished each sync of its account. Workspace 979932 only chose all
-- projects. Workspace 979933 stored nothing. They are suspended, so that no server syncs them.
DO $$
BEGIN
    INSERT INTO workspace (id, account_login, account_type, display_name, slug, status)
    SELECT id, 'sync-state-' || id, 'ORG', 'Sync state', 'sync-state-' || id, 'SUSPENDED'
    FROM generate_series(979931, 979933) AS id;
    IF to_regclass('public.practice_settings') IS NOT NULL THEN
        INSERT INTO practice_settings (workspace_id, version) SELECT id, 0 FROM generate_series(979931, 979933) AS id;
    END IF;
    IF to_regclass('public.feedback_settings') IS NOT NULL THEN
        INSERT INTO feedback_settings (workspace_id, version) SELECT id, 0 FROM generate_series(979931, 979933) AS id;
    END IF;
    IF to_regclass('public.review_settings') IS NOT NULL THEN
        INSERT INTO review_settings (workspace_id, version) SELECT id, 0 FROM generate_series(979931, 979933) AS id;
    END IF;
    IF EXISTS (SELECT FROM information_schema.columns WHERE table_schema='public'
               AND table_name='workspace_sync_state' AND column_name='connection_id') THEN
        INSERT INTO workspace_sync_state(workspace_id, repository_selection)
        VALUES (979931, 'SELECTED'), (979932, 'ALL');
    ELSIF to_regclass('public.workspace_sync_state') IS NOT NULL THEN
        INSERT INTO workspace_sync_state (workspace_id, repository_selection, teams_synced_at, sub_issues_synced_at,
            issue_types_synced_at, issue_dependencies_synced_at)
        VALUES (979931, 'SELECTED', '2026-12-01T01:00Z', '2026-12-02T02:00Z', '2026-12-03T03:00Z', '2026-12-04T04:00Z'),
               (979932, 'ALL', NULL, NULL, NULL, NULL);
    ELSE
        UPDATE workspace SET repository_selection = 'SELECTED', users_synced_at = '2026-12-05T05:00Z',
            teams_synced_at = '2026-12-01T01:00Z', sub_issues_synced_at = '2026-12-02T02:00Z',
            issue_types_synced_at = '2026-12-03T03:00Z', issue_dependencies_synced_at = '2026-12-04T04:00Z'
        WHERE id = 979931;
        UPDATE workspace SET repository_selection = 'ALL' WHERE id = 979932;
    END IF;
END
$$;
