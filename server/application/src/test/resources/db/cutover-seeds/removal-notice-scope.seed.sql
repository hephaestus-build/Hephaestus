-- The Slack events of two workspaces, as the previous release stores them: each scope is the subject without its event.
-- Workspace 973002 is paused. The open and the dead removal notices get a scope of their own. A handled notice, an
-- older rename in the scope of the notice and a message keep their scope. No row is due, so no server claims one before
-- the check. A release that has the change set writes the new scope itself, as each release does for row 973007.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (973001, 'removal-notice-973001', 'Removal notices', 'removal-notice-973001', 'ORG', 'ACTIVE'),
       (973002, 'removal-notice-973002', 'Removal notices', 'removal-notice-973002', 'ORG', 'SUSPENDED');
INSERT INTO provider_event (id, workspace_id, provider, subject, scope_key, delivery_key, payload, state, attempt,
                            failures, lease_epoch, available_at, leased_until, ended_at, error_class)
SELECT id, workspace_id, 'slack', subject,
       workspace_id || ':' || scope || CASE
           WHEN event.id IN (973001, 973002, 973004)
               AND EXISTS (SELECT FROM databasechangelog c WHERE c.id = '1797973500000-1') THEN '.removal'
           ELSE '' END,
       'removal-notice-' || id, '{}'::bytea, state,
       1, 0, 1, now() + interval '1 year',
       CASE WHEN state = 'LEASED' THEN now() + interval '1 year' END,
       CASE WHEN state IN ('DONE', 'DEAD') THEN now() END,
       CASE WHEN state = 'DEAD' THEN 'failure' END
FROM (VALUES
    (973001, 973001, 'slack.T1.workspace.app_uninstalled', 'slack.T1.workspace', 'LEASED'),
    (973002, 973001, 'slack.T1.workspace.tokens_revoked', 'slack.T1.workspace', 'DEAD'),
    (973003, 973002, 'slack.T2.workspace.channel_rename', 'slack.T2.workspace', 'QUEUED'),
    (973004, 973002, 'slack.T2.workspace.app_uninstalled', 'slack.T2.workspace', 'QUEUED'),
    (973005, 973002, 'slack.T2.workspace.tokens_revoked', 'slack.T2.workspace', 'DONE'),
    (973006, 973002, 'slack.T2.C1.message', 'slack.T2.C1', 'QUEUED'),
    (973007, 973002, 'slack.T2.workspace.tokens_revoked', 'slack.T2.workspace.removal', 'QUEUED')
) AS event(id, workspace_id, subject, scope, state);
