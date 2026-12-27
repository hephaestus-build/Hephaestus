DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM workspace_sync_state WHERE workspace_id = 979931 AND repository_selection = 'SELECTED'
                   AND teams_synced_at = '2026-12-01T01:00Z' AND sub_issues_synced_at = '2026-12-02T02:00Z'
                   AND issue_types_synced_at = '2026-12-03T03:00Z'
                   AND issue_dependencies_synced_at = '2026-12-04T04:00Z')
       OR NOT EXISTS (SELECT FROM workspace_sync_state WHERE workspace_id = 979932 AND repository_selection = 'ALL'
                      AND num_nonnulls(teams_synced_at, sub_issues_synced_at, issue_types_synced_at,
                          issue_dependencies_synced_at) = 0)
       OR EXISTS (SELECT FROM workspace_sync_state WHERE workspace_id = 979933) THEN
        RAISE EXCEPTION 'The seeded workspaces did not keep their selection of repositories and their sync times';
    END IF;
END
$$;
