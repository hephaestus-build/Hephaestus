-- The stopped projects of GitLab connections of the previous release, which keeps them in the settings of the
-- connection. Workspace 972801 stopped project 701 with a receipt, and project 702 without one. Workspace 972802 stopped
-- project 701 too, with its own receipt. Workspace 972803 stopped nothing. Every connection is disconnected, so that no
-- server asks GitLab for these projects. The conversion moves each stop into its own row.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
SELECT id, 'stopped-repositories-' || id, 'Stopped repositories', 'stopped-repositories-' || id, 'ORG', 'ACTIVE'
FROM generate_series(972801, 972803) AS id;
INSERT INTO identity_provider (type, server_url) VALUES ('GITLAB', 'https://gitlab.com')
ON CONFLICT (type, server_url) DO NOTHING;
DO $$
BEGIN
    IF EXISTS (SELECT FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'connection'
               AND column_name = 'credentials_associated_data') THEN
        INSERT INTO connection (id, workspace_id, kind, credentials_associated_data, state, server_url, origin,
                                gitlab_group_id, config)
        SELECT id, id, 'GITLAB', 'stopped-repositories', 'DISCONNECTED', 'https://gitlab.com', 'https://gitlab.com', id,
               '{"mode": "GITLAB"}'
        FROM generate_series(972801, 972803) AS id;
    ELSIF EXISTS (SELECT FROM information_schema.columns
                  WHERE table_schema = 'public' AND table_name = 'connection' AND column_name = 'server_url') THEN
        INSERT INTO connection (id, workspace_id, kind, instance_key, state, server_url, origin, gitlab_group_id, config)
        SELECT id, id, 'GITLAB', 'stopped-repositories', 'UNINSTALLED', 'https://gitlab.com', 'https://gitlab.com', id,
               '{"mode": "GITLAB"}'
        FROM generate_series(972801, 972803) AS id;
    ELSE
        INSERT INTO connection (id, workspace_id, kind, instance_key, state, config)
        SELECT id, id, 'GITLAB', 'stopped-repositories', 'UNINSTALLED', jsonb_build_object(
                   'type', 'GITLAB', 'serverUrl', 'https://gitlab.com', 'gitlabGroupId', id, 'enabledStreams', '[]'::jsonb)
        FROM generate_series(972801, 972803) AS id;
    END IF;
    IF to_regclass('gitlab.stopped_project') IS NOT NULL THEN
        INSERT INTO gitlab.stopped_project (workspace_id, provider_id, native_id)
        SELECT stop.workspace_id, p.id, stop.native_id
        FROM (VALUES (972801, 701), (972801, 702), (972802, 701)) AS stop(workspace_id, native_id)
        JOIN identity_provider p ON p.type = 'GITLAB' AND p.server_url = 'https://gitlab.com';
    ELSIF to_regclass('public.stopped_repository') IS NOT NULL THEN
        -- A release that already has the table writes the rows itself.
        INSERT INTO stopped_repository (workspace_id, provider_id, native_id, receipt)
        SELECT stop.workspace_id, p.id, stop.native_id,
               CASE WHEN NOT EXISTS (SELECT FROM information_schema.columns WHERE table_schema='public'
                                      AND table_name='stopped_repository' AND column_name='connection_id')
                    THEN stop.receipt::uuid END
        FROM (VALUES (972801, 701, '00000000-0000-4000-8000-000000972811'), (972801, 702, NULL),
                     (972802, 701, '00000000-0000-4000-8000-000000972821')) AS stop(workspace_id, native_id, receipt)
        JOIN identity_provider p ON p.type = 'GITLAB' AND p.server_url = 'https://gitlab.com';
    ELSE
        UPDATE connection c SET config = c.config || jsonb_build_object('projectExclusions', stops.value::jsonb)
        FROM (VALUES
            (972801, '{"nativeIds": [701, 702], "stopReceipts": {"701": "00000000-0000-4000-8000-000000972811"}}'),
            (972802, '{"nativeIds": [701], "stopReceipts": {"701": "00000000-0000-4000-8000-000000972821"}}'),
            (972803, '{"nativeIds": [], "stopReceipts": {}}')) AS stops(id, value)
        WHERE c.id = stops.id;
    END IF;
END
$$;
