/**
 * The workspace the backup-restore and point-in-time-recovery drills seed before taking a backup, and what
 * they read back after restoring a clone. It has an enabled Hephaestus binding, so the restore-clone lockdown has
 * one to turn off. The Statistics page is open and the account chose to show, so `restore-close-public-pages.sql` has
 * both to close.
 */
export const seedRestoreProbe = `
INSERT INTO emergency_stop (id, engaged) VALUES (1, FALSE)
ON CONFLICT (id) DO UPDATE SET engaged = FALSE;
INSERT INTO connection_public_address (id, public_address, provider_changes_held)
VALUES (1, 'https://source.example.org', FALSE)
ON CONFLICT (id) DO UPDATE SET public_address = EXCLUDED.public_address, provider_changes_held = FALSE;

INSERT INTO organization(host, name) VALUES ('empty.example.org', 'No settings');
WITH probe AS (
    INSERT INTO organization(host, name) VALUES ('restore-probe.example.org', 'Restore probe') RETURNING id
)
SELECT set_config('hephaestus.organization_id', id::text, true) FROM probe;
INSERT INTO public_usage_policy (public_usage_allowed) VALUES (TRUE);
INSERT INTO silent_mode (engaged) VALUES (FALSE);
INSERT INTO workspace(account_login, account_type, display_name, slug, status)
VALUES ('restore-probe', 'USER', 'Restore probe', 'restore-probe', 'ACTIVE');

INSERT INTO account(display_name, public_activity_visible) VALUES ('Restore probe', TRUE);
INSERT INTO membership(workspace_id, account_id)
SELECT workspace.id, account.id FROM workspace, account
WHERE workspace.slug = 'restore-probe' AND account.display_name = 'Restore probe';

INSERT INTO practice_settings(workspace_id, version)
SELECT id, 0 FROM workspace WHERE slug = 'restore-probe';
INSERT INTO review_settings(workspace_id, version)
SELECT id, 0 FROM workspace WHERE slug = 'restore-probe';

INSERT INTO feedback_settings(workspace_id, version)
SELECT id, 0 FROM workspace WHERE slug = 'restore-probe';

INSERT INTO llm_connection(slug, display_name, base_url, api_protocol, created_at)
VALUES ('restore-probe', 'Restore probe', 'https://llm.restore-probe.example/v1', 'openai-completions', now());

INSERT INTO llm_model(connection_id, slug, display_name, upstream_model_id, created_at)
SELECT id, 'restore-probe', 'Restore probe', 'restore-probe', now()
FROM llm_connection
WHERE slug = 'restore-probe';

INSERT INTO workspace_model_assignment(workspace_id, purpose, enabled, instance_model_id)
SELECT workspace.id, 'CONVERSATION', TRUE, llm_model.id
FROM workspace, llm_model
WHERE workspace.slug = 'restore-probe' AND llm_model.slug = 'restore-probe';
`;

/** A column of a query over `workspace`: whether each of its Hephaestus bindings is enabled, comma-separated. */
export const conversationBindingsEnabled = `(
	SELECT string_agg(binding.enabled::text, ',')
	FROM workspace_model_assignment binding
	WHERE binding.workspace_id = workspace.id AND binding.purpose = 'CONVERSATION'
)`;

export const organizationsSilent = `NOT EXISTS (
    SELECT FROM organization o LEFT JOIN silent_mode s ON s.organization_id = o.id
    WHERE s.engaged IS DISTINCT FROM TRUE
)`;

/** A clone must keep the original address and stop its work, its sends and changes at providers. */
export const restoreHolds = `SELECT ${organizationsSilent} AND provider_changes_held
    AND (SELECT engaged FROM emergency_stop WHERE id = 1)
    AND public_address = 'https://source.example.org'
    FROM connection_public_address WHERE id = 1`;

/** Whether the Statistics page is closed, and the stored choice of the probe's person is to hide. */
export const publicPagesClosed = `SELECT NOT EXISTS (
    SELECT FROM organization o LEFT JOIN public_usage_policy p ON p.organization_id = o.id
    WHERE p.public_usage_allowed IS DISTINCT FROM FALSE
) AND NOT EXISTS (SELECT 1 FROM account WHERE public_activity_visible)`;
