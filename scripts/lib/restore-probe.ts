/**
 * The workspace the backup-restore and point-in-time-recovery drills seed before taking a backup, and what
 * they read back after restoring a clone. It has an enabled Hephaestus binding, so the restore-clone lockdown has
 * one to turn off. Every public page is open, so `restore-close-public-pages.sql` has each to close.
 */
export const seedRestoreProbe = `
INSERT INTO public_usage_policy (id, public_usage_allowed) VALUES (1, TRUE)
ON CONFLICT (id) DO UPDATE SET public_usage_allowed = TRUE;
INSERT INTO silent_mode (id, engaged) VALUES (1, FALSE)
ON CONFLICT (id) DO UPDATE SET engaged = FALSE;
INSERT INTO public_activity_policy (id, allowed) VALUES (1, TRUE)
ON CONFLICT (id) DO UPDATE SET allowed = TRUE;
INSERT INTO connection_public_address (id, public_address, provider_changes_held)
VALUES (1, 'https://source.example.org', FALSE)
ON CONFLICT (id) DO UPDATE SET public_address = EXCLUDED.public_address, provider_changes_held = FALSE;

INSERT INTO workspace(account_login, account_type, display_name, public_activity_enabled, slug, status)
VALUES ('restore-probe', 'USER', 'Restore probe', TRUE, 'restore-probe', 'ACTIVE');

INSERT INTO account(display_name, public_activity_visible) VALUES ('Restore probe', TRUE);
INSERT INTO membership(workspace_id, account_id, public_activity_seen)
SELECT workspace.id, account.id, TRUE FROM workspace, account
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

/** A clone must keep the original address and stop both sends and changes at providers. */
export const restoreHolds = `SELECT engaged AND provider_changes_held
    AND public_address = 'https://source.example.org'
    FROM silent_mode JOIN connection_public_address USING (id) WHERE id = 1`;

/** Whether every public page is closed, and the probe's person is asked again when one opens. */
export const publicPagesClosed = `SELECT NOT allowed AND NOT public_usage_allowed
    AND NOT EXISTS (SELECT 1 FROM workspace WHERE public_activity_enabled)
    AND NOT EXISTS (SELECT 1 FROM account WHERE public_activity_visible)
    AND NOT EXISTS (SELECT 1 FROM membership WHERE public_activity_seen)
    FROM public_usage_policy JOIN public_activity_policy USING (id) WHERE id = 1`;
