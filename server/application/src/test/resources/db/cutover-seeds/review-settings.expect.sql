DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM review_settings WHERE workspace_id = 979921 AND version = 0
                   AND review_scope_repositories = 'ALL' AND review_scope_people = 'ALL')
       OR NOT EXISTS (SELECT FROM review_settings WHERE workspace_id = 979922 AND version = 42
                      AND review_scope_repositories = 'ALL' AND review_scope_people = 'SELECTED') THEN
        RAISE EXCEPTION 'The seeded workspaces did not keep their review scope and version';
    END IF;
END
$$;
