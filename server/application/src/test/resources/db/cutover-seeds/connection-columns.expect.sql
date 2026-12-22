-- Each connection keeps its workspace and every value, now in columns, and its settings keep only what has no column.
-- Each webhook keeps its connection, its provider ID, its project, its route and its ownership hash. The webhook of the
-- first connection has no hash, because nothing proves who created it.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (id, workspace_id, server_url, origin, gitlab_group_id, github_installation_id, github_app_id,
                       slack_team_id, config) AS (
            VALUES (971801::bigint, 971801::bigint, 'https://gitlab.com', 'https://gitlab.com', 9718011::bigint,
                    NULL::bigint, NULL::bigint, NULL, '{"mode": "GITLAB"}'::jsonb),
                   (971802, 971802, 'https://gitlab.com/', 'https://gitlab.com', 9718021, NULL, NULL, NULL,
                    '{"mode": "GITLAB", "webhooksRefusedAt": "2026-12-01T10:00:00Z"}'),
                   (971803, 971803, 'https://outline.upgrade.test', 'https://outline.upgrade.test', NULL, NULL, NULL,
                    NULL, '{"mode": "OUTLINE"}'),
                   (971804, 971804, NULL, 'https://slack.com', NULL, NULL, NULL, 'T971804',
                    '{"mode": "SLACK", "teamName": "Connection columns"}'),
                   (971805, 971805, 'https://github.com', 'https://github.com', NULL, 9718051, 9718052, NULL,
                    '{"mode": "GITHUB_APP", "orgLogin": "connection-columns"}'),
                   (971806, 971806, 'https://gitlab.com', 'https://gitlab.com', 9718061, NULL, NULL, NULL,
                    '{"mode": "GITLAB"}'),
                   (971807, 971807, 'https://github.com', 'https://github.com', NULL, 9718071, NULL, NULL,
                    '{"mode": "GITHUB_APP", "orgLogin": "connection-columns-971807"}')),
        actual AS (
            SELECT id, workspace_id, server_url::text, origin::text, gitlab_group_id, github_installation_id,
                   github_app_id, slack_team_id::text, config
            FROM connection WHERE id BETWEEN 971801 AND 971807)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded connections did not keep each value in its column';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM connection WHERE id = 971807 AND state = 'ACTIVE') THEN
        RAISE EXCEPTION 'The seeded GitHub App connection without an App ID is not active';
    END IF;
    IF EXISTS (
        WITH expected (connection_id, workspace_id, target, route, project_id, native_id, ownership_hash) AS (
            VALUES (971801::bigint, 971801::bigint, 'GROUP', NULL, NULL::bigint, '8944', NULL),
                   (971802, 971802, 'PROJECT', NULL, 11, '9718021', repeat('a', 64)),
                   (971802, 971802, 'PROJECT', NULL, 12, '9718022', repeat('a', 64)),
                   (971803, 971803, 'SUBSCRIPTION', 'upgrade-route', NULL, '7e57ab1e-0000-4000-8000-000000971803',
                    NULL)),
        actual AS (
            SELECT r.connection_id, r.workspace_id, h.target::text, r.route::text, h.project_id, h.native_id::text,
                   h.ownership_hash::text
            FROM connection_hook_registration r
            LEFT JOIN connection_hook h ON h.registration_id = r.id AND h.workspace_id = r.workspace_id
            WHERE r.connection_id BETWEEN 971801 AND 971807)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded webhooks did not become exactly one row each, with their owner and provider ID';
    END IF;
END
$$;
