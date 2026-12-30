DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM workspace_sync_state WHERE workspace_id = 979931 AND repository_selection = 'SELECTED'
                   AND connection_id IS NULL
                   AND num_nonnulls(teams_synced_at, sub_issues_synced_at, issue_types_synced_at,
                       issue_dependencies_synced_at) = 0)
       OR NOT EXISTS (SELECT FROM workspace_sync_state WHERE workspace_id = 979932 AND repository_selection = 'ALL'
                      AND num_nonnulls(teams_synced_at, sub_issues_synced_at, issue_types_synced_at,
                          issue_dependencies_synced_at) = 0)
       OR EXISTS (SELECT FROM workspace_sync_state WHERE workspace_id = 979933) THEN
        RAISE EXCEPTION 'The seeded workspaces lost their repository selection or kept unbound sync times';
    END IF;
END
$$;
