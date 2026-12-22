-- Connections of the previous release, which keep the server address, the provider IDs and the webhooks in their
-- settings: a GitLab connection with a refused token and a group webhook from an earlier release that has no ownership
-- hash (971801), a GitLab connection with one webhook for each of two projects (971802), an Outline connection with a
-- subscription (971803), a Slack connection (971804), a GitHub App connection (971805), a GitLab connection without a
-- webhook (971806) and a GitHub App connection that was made while no App ID was set (971807). The conversion moves each
-- value into its own column or row. The connections after the first that can hold a webhook are disconnected, so that no
-- server registers a webhook for them.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
SELECT id, 'connection-columns-' || id, 'Connection columns', 'connection-columns-' || id, 'ORG', 'ACTIVE'
FROM generate_series(971801, 971807) AS id;
DO $$
DECLARE
    outline_origin_required boolean := EXISTS (
        SELECT FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'connection' AND column_name = 'outline_origin');
BEGIN
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'connection' AND column_name = 'server_url') THEN
        -- A release that already has the columns writes them itself.
        INSERT INTO connection (id, workspace_id, kind, instance_key, state, server_url, origin,
                                gitlab_group_id, github_installation_id, github_app_id, slack_team_id, config)
        VALUES (971801, 971801, 'GITLAB', 'connection-columns', 'ACTIVE',
                'https://gitlab.com', 'https://gitlab.com', 9718011, NULL, NULL, NULL, '{"mode": "GITLAB"}'),
               (971802, 971802, 'GITLAB', 'connection-columns', 'UNINSTALLED',
                'https://gitlab.com/', 'https://gitlab.com', 9718021, NULL, NULL, NULL,
                '{"mode": "GITLAB"}'),
               (971803, 971803, 'OUTLINE', 'connection-columns', 'UNINSTALLED',
                'https://outline.upgrade.test', 'https://outline.upgrade.test', NULL, NULL, NULL, NULL,
                '{"mode": "OUTLINE"}'),
               (971804, 971804, 'SLACK', 'T971804', 'UNINSTALLED',
                NULL, 'https://slack.com', NULL, NULL, NULL, 'T971804',
                '{"mode": "SLACK", "teamName": "Connection columns"}'),
               (971805, 971805, 'GITHUB', '9718051', 'UNINSTALLED',
                'https://github.com', 'https://github.com', NULL, 9718051, 9718052, NULL,
                '{"mode": "GITHUB_APP", "orgLogin": "connection-columns"}'),
               (971806, 971806, 'GITLAB', 'connection-columns', 'UNINSTALLED',
                'https://gitlab.com', 'https://gitlab.com', 9718061, NULL, NULL, NULL, '{"mode": "GITLAB"}'),
               (971807, 971807, 'GITHUB', '9718071', 'ACTIVE',
                'https://github.com', 'https://github.com', NULL, 9718071, NULL, NULL,
                '{"mode": "GITHUB_APP", "orgLogin": "connection-columns-971807"}');
        -- A later release keeps each problem in a column of its own.
        IF EXISTS (SELECT FROM information_schema.columns
                   WHERE table_schema = 'public' AND table_name = 'connection' AND column_name = 'problems') THEN
            UPDATE connection SET problems = '{"CREDENTIAL_REFUSED": {"since": null, "revision": 0}}' WHERE id = 971801;
        ELSE
            UPDATE connection SET attention_problem = 'CREDENTIAL_REVOKED' WHERE id = 971801;
            UPDATE connection SET config = config || '{"webhooksRefusedAt": "2026-12-01T10:00:00Z"}' WHERE id = 971802;
        END IF;
        INSERT INTO connection_hook_registration (id, workspace_id, connection_id, target, route)
        VALUES ('00000000-0000-4000-8000-000000971801', 971801, 971801, 'GROUP', NULL),
               ('00000000-0000-4000-8000-000000971802', 971802, 971802, 'PROJECT', NULL),
               ('00000000-0000-4000-8000-000000971803', 971803, 971803, 'SUBSCRIPTION', 'upgrade-route');
        INSERT INTO connection_hook (id, registration_id, workspace_id, target, project_id, native_id, ownership_hash)
        VALUES ('00000000-0000-4000-8000-000000971811', '00000000-0000-4000-8000-000000971801', 971801, 'GROUP',
                NULL, '8944', NULL),
               ('00000000-0000-4000-8000-000000971812', '00000000-0000-4000-8000-000000971802', 971802, 'PROJECT',
                11, '9718021', repeat('a', 64)),
               ('00000000-0000-4000-8000-000000971813', '00000000-0000-4000-8000-000000971802', 971802, 'PROJECT',
                12, '9718022', repeat('a', 64)),
               ('00000000-0000-4000-8000-000000971814', '00000000-0000-4000-8000-000000971803', 971803, 'SUBSCRIPTION',
                NULL, '7e57ab1e-0000-4000-8000-000000971803', NULL);
        RETURN;
    END IF;
    INSERT INTO connection (id, workspace_id, kind, instance_key, state, attention_problem, config)
    VALUES (971801, 971801, 'GITLAB', 'connection-columns', 'ACTIVE', 'CREDENTIAL_REVOKED',
            '{"type": "GITLAB", "serverUrl": "https://gitlab.com", "gitlabGroupId": 9718011, "gitlabWebhookId": 8944,
              "enabledStreams": []}'),
           (971802, 971802, 'GITLAB', 'connection-columns', 'UNINSTALLED', NULL,
            jsonb_build_object('webhookOwnershipHash', repeat('a', 64)) || '{"type": "GITLAB",
              "serverUrl": "https://gitlab.com/", "gitlabGroupId": 9718021, "gitlabWebhookId": null,
              "projectHooks": [{"projectId": 11, "hookId": 9718021}, {"projectId": 12, "hookId": 9718022}],
              "webhooksRefusedAt": "2026-12-01T10:00:00Z", "enabledStreams": []}'),
           (971804, 971804, 'SLACK', 'T971804', 'UNINSTALLED', NULL,
            '{"type": "SLACK", "teamId": "T971804", "teamName": "Connection columns", "enabledStreams": []}'),
           (971805, 971805, 'GITHUB', '9718051', 'UNINSTALLED', NULL,
            '{"type": "GITHUB_APP", "installationId": 9718051, "appId": 9718052, "orgLogin": "connection-columns",
              "serverUrl": "https://github.com", "enabledStreams": []}'),
           (971806, 971806, 'GITLAB', 'connection-columns', 'UNINSTALLED', NULL,
            '{"type": "GITLAB", "serverUrl": "https://gitlab.com", "gitlabGroupId": 9718061, "projectHooks": []}'),
           (971807, 971807, 'GITHUB', '9718071', 'ACTIVE', NULL,
            '{"type": "GITHUB_APP", "installationId": 9718071, "appId": 0, "orgLogin": "connection-columns-971807",
              "serverUrl": "https://github.com", "enabledStreams": []}');
    EXECUTE format('INSERT INTO connection (id, workspace_id, kind, instance_key, state, config%s)
        VALUES (971803, 971803, ''OUTLINE'', ''connection-columns'', ''UNINSTALLED'', %L%s)',
        CASE WHEN outline_origin_required THEN ', outline_origin' END,
        '{"type": "OUTLINE", "serverUrl": "https://outline.upgrade.test", "webhookRoute": "upgrade-route",
          "webhookSubscriptionId": "7e57ab1e-0000-4000-8000-000000971803", "enabledStreams": []}',
        CASE WHEN outline_origin_required THEN ', ''https://outline.upgrade.test''' END);
END
$$;
