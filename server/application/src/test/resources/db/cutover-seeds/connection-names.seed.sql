-- Ended connections of the previous release, whose state is UNINSTALLED and whose instance key is both the ID of the
-- account at the provider and an input of the encryption: a GitHub App whose settings name the login (971701), a GitHub
-- token (971702), two GitLab connections of one group with the old and the new form of the key (971703, 971704), a Slack
-- workspace whose team ID stands only in the key (971705) and an Outline team (971706). All are ended, so that no server
-- calls a provider for them.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
SELECT id, 'connection-names-' || id, 'Connection names', 'connection-names-' || id, 'ORG', 'ACTIVE'
FROM generate_series(971701, 971706) AS id;
DO $$
DECLARE
    outline_origin_required boolean := EXISTS (
        SELECT FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'connection' AND column_name = 'outline_origin');
BEGIN
    IF EXISTS (SELECT FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'connection'
               AND column_name = 'credentials_associated_data') THEN
        -- A release that already has the names writes them itself.
        INSERT INTO connection (id, workspace_id, kind, credentials_associated_data, state, display_name, server_url, origin,
                                github_installation_id, gitlab_group_id, provider_team_id, config)
        VALUES (971701, 971701, 'GITHUB', '9717011', 'DISCONNECTED', 'connection-names',
                'https://github.com', 'https://github.com', 9717011, NULL, NULL, '{"mode": "GITHUB_APP"}'),
               (971702, 971702, 'GITHUB', 'pat', 'DISCONNECTED', 'Connection names',
                'https://github.com', 'https://github.com', NULL, NULL, NULL, '{"mode": "GITHUB_PAT"}'),
               (971703, 971703, 'GITLAB', 'https://gitlab.com:9717031', 'DISCONNECTED', NULL,
                'https://gitlab.com', 'https://gitlab.com', NULL, 9717031, NULL, '{"mode": "GITLAB"}'),
               (971704, 971703, 'GITLAB', 'https://gitlab.com', 'DISCONNECTED', NULL,
                'https://gitlab.com', 'https://gitlab.com', NULL, 9717031, NULL, '{"mode": "GITLAB"}'),
               (971705, 971705, 'SLACK', 'T971705', 'DISCONNECTED', NULL,
                NULL, 'https://slack.com', NULL, NULL, 'T971705', '{"mode": "SLACK"}'),
               (971706, 971706, 'OUTLINE', '7e57ab1e-0000-4000-8000-000000971706', 'DISCONNECTED', NULL,
                'https://outline.upgrade.test', 'https://outline.upgrade.test', NULL, NULL,
                '7e57ab1e-0000-4000-8000-000000971706', '{"mode": "OUTLINE"}');
        INSERT INTO connection_audit
            (connection_id, workspace_id, event_type, correlation_id, from_state, to_state, actor_kind, actor_ref, occurred_at)
        VALUES (971701, 971701, 'CONNECT', '1', NULL, 'ACTIVE', 'SYSTEM', 'connection-provisioner', '2026-11-01 10:00:00+00'),
               (971701, 971701, 'SUSPEND', '2', 'ACTIVE', 'SUSPENDED', 'SYSTEM', NULL, '2026-11-02 10:00:00+00'),
               (971701, 971701, 'DISCONNECT', '3', 'SUSPENDED', 'DISCONNECTED', 'SYSTEM', NULL, '2026-11-03 10:00:00+00');
        RETURN;
    END IF;
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'connection' AND column_name = 'server_url') THEN
        INSERT INTO connection (id, workspace_id, kind, instance_key, state, display_name, server_url, origin,
                                github_installation_id, gitlab_group_id, config)
        VALUES (971701, 971701, 'GITHUB', '9717011', 'UNINSTALLED', NULL, 'https://github.com', 'https://github.com', 9717011,
                NULL, '{"mode": "GITHUB_APP", "orgLogin": "connection-names"}'),
               (971702, 971702, 'GITHUB', 'pat', 'UNINSTALLED', 'Connection names', 'https://github.com', 'https://github.com',
                NULL, NULL, '{"mode": "GITHUB_PAT", "orgLogin": "Connection names"}'),
               (971703, 971703, 'GITLAB', 'https://gitlab.com:9717031', 'UNINSTALLED', NULL,
                'https://gitlab.com', 'https://gitlab.com', NULL, 9717031, '{"mode": "GITLAB"}'),
               (971704, 971703, 'GITLAB', 'https://gitlab.com', 'UNINSTALLED', NULL,
                'https://gitlab.com', 'https://gitlab.com', NULL, 9717031, '{"mode": "GITLAB"}'),
               (971705, 971705, 'SLACK', 'T971705', 'UNINSTALLED', NULL, NULL, 'https://slack.com', NULL, NULL,
                '{"mode": "SLACK"}'),
               (971706, 971706, 'OUTLINE', '7e57ab1e-0000-4000-8000-000000971706', 'UNINSTALLED', NULL,
                'https://outline.upgrade.test', 'https://outline.upgrade.test', NULL, NULL, '{"mode": "OUTLINE"}');
    ELSE
        INSERT INTO connection (id, workspace_id, kind, instance_key, state, display_name, config)
        VALUES (971701, 971701, 'GITHUB', '9717011', 'UNINSTALLED', NULL,
                '{"type": "GITHUB_APP", "installationId": 9717011, "orgLogin": "connection-names",
                  "serverUrl": "https://github.com", "enabledStreams": []}'),
               (971702, 971702, 'GITHUB', 'pat', 'UNINSTALLED', 'Connection names',
                '{"type": "GITHUB_PAT", "orgLogin": "Connection names", "serverUrl": "https://github.com",
                  "enabledStreams": []}'),
               (971703, 971703, 'GITLAB', 'https://gitlab.com:9717031', 'UNINSTALLED', NULL,
                '{"type": "GITLAB", "serverUrl": "https://gitlab.com", "gitlabGroupId": 9717031, "enabledStreams": []}'),
               (971704, 971703, 'GITLAB', 'https://gitlab.com', 'UNINSTALLED', NULL,
                '{"type": "GITLAB", "serverUrl": "https://gitlab.com", "gitlabGroupId": 9717031, "enabledStreams": []}'),
               (971705, 971705, 'SLACK', 'T971705', 'UNINSTALLED', NULL, '{"type": "SLACK", "enabledStreams": []}');
        EXECUTE format('INSERT INTO connection (id, workspace_id, kind, instance_key, state, config%s)
            VALUES (971706, 971706, ''OUTLINE'', ''7e57ab1e-0000-4000-8000-000000971706'', ''UNINSTALLED'', %L%s)',
            CASE WHEN outline_origin_required THEN ', outline_origin' END,
            '{"type": "OUTLINE", "serverUrl": "https://outline.upgrade.test", "enabledStreams": []}',
            CASE WHEN outline_origin_required THEN ', ''https://outline.upgrade.test''' END);
    END IF;
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'connection_audit' AND column_name = 'workspace_id') THEN
        INSERT INTO connection_audit
            (connection_id, workspace_id, event_type, correlation_id, from_state, to_state, actor_kind, actor_ref, occurred_at)
        VALUES (971701, 971701, 'CONNECT', '1', NULL, 'ACTIVE', 'SYSTEM', 'scm-connection-provisioner', '2026-11-01 10:00:00+00'),
               (971701, 971701, 'SUSPEND', '2', 'ACTIVE', 'SUSPENDED', 'SYSTEM', NULL, '2026-11-02 10:00:00+00'),
               (971701, 971701, 'DISCONNECT', '3', 'SUSPENDED', 'UNINSTALLED', 'SYSTEM', NULL, '2026-11-03 10:00:00+00');
    ELSE
        INSERT INTO connection_audit
            (connection_id, event_type, correlation_id, from_state, to_state, actor_kind, actor_ref, occurred_at)
        VALUES (971701, 'CONNECT', '1', NULL, 'ACTIVE', 'SYSTEM', 'scm-connection-provisioner', '2026-11-01 10:00:00+00'),
               (971701, 'SUSPEND', '2', 'ACTIVE', 'SUSPENDED', 'SYSTEM', NULL, '2026-11-02 10:00:00+00'),
               (971701, 'DISCONNECT', '3', 'SUSPENDED', 'UNINSTALLED', 'SYSTEM', NULL, '2026-11-03 10:00:00+00');
    END IF;
END
$$;
