DO $$
BEGIN
    IF (SELECT count(*) FROM mcp_client_grant
        WHERE workspace_id = 986101 AND status = client_name
          AND CASE right(id::text, 1)::int
                WHEN 1 THEN ended_at > created_at WHEN 2 THEN ended_at > created_at WHEN 3 THEN ended_at > created_at
                WHEN 4 THEN ended_at IS NULL WHEN 5 THEN ended_at IS NULL
                ELSE ended_at = created_at END) <> 8 THEN
        RAISE EXCEPTION 'A seeded MCP client grant does not have the status and the end that its scopes give';
    END IF;
END
$$;
