BEGIN;

INSERT INTO workspace (id, account_login, account_type, created_at, display_name, public_activity_enabled, slug, status,
  practices_enabled, practice_review_event_enabled, practice_review_request_enabled)
SELECT 1, 'hephaestustest', 'ORG', now(), 'E2E Practice Review', false, 'e2e', 'ACTIVE',
  true, true, true
WHERE NOT EXISTS (SELECT 1 FROM workspace WHERE id = 1);

INSERT INTO practice_settings (workspace_id, version) VALUES (1, 0) ON CONFLICT DO NOTHING;
INSERT INTO review_settings (workspace_id, version) VALUES (1, 0) ON CONFLICT DO NOTHING;
INSERT INTO feedback_settings (workspace_id, version) VALUES (1, 0) ON CONFLICT DO NOTHING;

INSERT INTO llm_connection (id, slug, display_name, base_url, api_protocol, auth_mode, enabled, created_at)
VALUES (1, 'e2e-gateway', 'E2E LLM Gateway', 'https://llm-gateway.example/api', 'openai-completions', 'BEARER', true, now())
ON CONFLICT (id) DO NOTHING;

INSERT INTO llm_model (id, connection_id, slug, display_name, upstream_model_id, context_window, max_output_tokens, visibility, enabled, created_at)
VALUES (1, 1, 'claude-sonnet-4-5', 'Claude Sonnet 4.5', 'claude-sonnet-4-5', 200000, 64000, 'PUBLIC', true, now())
ON CONFLICT (id) DO NOTHING;

INSERT INTO llm_model (id, connection_id, slug, display_name, upstream_model_id, context_window, max_output_tokens, visibility, enabled, created_at)
VALUES (2, 1, 'gpt-oss-120b', 'GPT-OSS 120B', 'openai/gpt-oss-120b', 128000, 32000, 'PUBLIC', true, now())
ON CONFLICT (id) DO NOTHING;

INSERT INTO workspace_model_assignment (id, workspace_id, purpose, instance_model_id, enabled, timeout_seconds, created_at, updated_at)
VALUES (1, 1, 'PRACTICE_REVIEW', 1, true, 600, now(), now())
ON CONFLICT (id) DO UPDATE SET purpose = EXCLUDED.purpose;

INSERT INTO workspace_model_assignment (id, workspace_id, purpose, instance_model_id, enabled, timeout_seconds, created_at, updated_at)
VALUES (2, 1, 'CONVERSATION', 2, true, 300, now(), now())
ON CONFLICT (id) DO NOTHING;

-- Model 3 is the only declared conversation model in the packaged suite.
INSERT INTO llm_model (id, connection_id, slug, display_name, upstream_model_id, context_window, max_output_tokens, visibility, enabled, operated_by, created_at)
VALUES (3, 1, 'in-house-model', 'In-house model', 'in-house-model', 128000, 32000, 'PUBLIC', true, 'OWN_ORGANISATION', now())
ON CONFLICT (id) DO NOTHING;
INSERT INTO workspace_model_assignment (id, workspace_id, purpose, data_handling_tier, instance_model_id, enabled, timeout_seconds, created_at, updated_at)
VALUES (3, 1, 'CONVERSATION', 'IN_HOUSE', 3, true, 300, now(), now())
ON CONFLICT (id) DO NOTHING;

-- A model with no price never starts a turn, and Hephaestus reads as not set up without one.
INSERT INTO llm_model_price (model_id, pricing_mode, note, effective_from, created_at)
SELECT id, 'NO_CHARGE', 'E2E fixture model', now() - interval '1 day', now()
FROM llm_model m
WHERE m.id IN (1, 2, 3) AND NOT EXISTS (SELECT 1 FROM llm_model_price p WHERE p.model_id = m.id);

INSERT INTO "user" (id, native_id, provider_id, login, type, avatar_url, html_url, created_at, updated_at)
SELECT 900001, 900001, id, 'e2e', 'USER', '', 'https://github.com/e2e', now(), now()
FROM identity_provider
WHERE type = 'GITHUB' AND server_url = 'https://github.com'
ON CONFLICT (id) DO NOTHING;
-- Resolve the account created by dev-login without assuming its generated ID.
INSERT INTO identity (account_id, provider_id, provider_user_key, linked_at, linked_via)
SELECT a.id, p.id, '900001', now(), 'SIGN_IN'
FROM account a
JOIN identity_provider p ON p.type = 'GITHUB' AND p.server_url = 'https://github.com'
WHERE a.primary_email = 'e2e@dev.invalid'
ON CONFLICT DO NOTHING;
INSERT INTO membership (workspace_id, account_id, role)
SELECT 1, id, 'ADMIN' FROM account WHERE primary_email = 'e2e@dev.invalid'
ON CONFLICT DO NOTHING;
-- The packaged conversation tests use the in-house slot.
UPDATE account SET ai_choice = 'IN_HOUSE_ONLY', ai_choice_at = now()
WHERE primary_email = 'e2e@dev.invalid' AND ai_choice IS NULL;

-- The person whose questions wait in `conversation.spec.ts`. A waiting question shows a loading
-- placeholder for as long as it waits, and `accessibility.spec.ts` scans the e2e developer's conversation only when
-- nothing on the page loads.
-- Dev-login finds the account by its address.
INSERT INTO account (display_name, primary_email, status, ai_choice, ai_choice_at, created_at, updated_at)
SELECT 'E2E Asker', 'e2e-asker@dev.invalid', 'ACTIVE', 'IN_HOUSE_ONLY', now(), now(), now()
WHERE NOT EXISTS (SELECT 1 FROM account WHERE primary_email = 'e2e-asker@dev.invalid');
INSERT INTO membership (workspace_id, account_id, role)
SELECT 1, id, 'MEMBER' FROM account WHERE primary_email = 'e2e-asker@dev.invalid'
ON CONFLICT DO NOTHING;
-- Hephaestus answers only a person with a linked identity.
INSERT INTO "user" (id, native_id, provider_id, login, type, avatar_url, html_url, created_at, updated_at)
SELECT 900002, 900002, id, 'e2e-asker', 'USER', '', 'https://github.com/e2e-asker', now(), now()
FROM identity_provider
WHERE type = 'GITHUB' AND server_url = 'https://github.com'
ON CONFLICT (id) DO NOTHING;
INSERT INTO identity (account_id, provider_id, provider_user_key, linked_at, linked_via)
SELECT a.id, p.id, '900002', now(), 'SIGN_IN'
FROM account a
JOIN identity_provider p ON p.type = 'GITHUB' AND p.server_url = 'https://github.com'
WHERE a.primary_email = 'e2e-asker@dev.invalid'
ON CONFLICT DO NOTHING;

-- One answered exchange in the e2e developer's conversation: `conversation.spec.ts` votes on the answer. The
-- question is older than anything a test asks, so every test's own messages are the newest.
INSERT INTO conversation (id, workspace_id, account_id, created_at, last_activity_at)
SELECT 'e2e0c0a0-0000-4000-8000-000000000001', 1, id, now() - interval '1 day', now() - interval '1 day'
FROM account WHERE primary_email = 'e2e@dev.invalid'
ON CONFLICT DO NOTHING;
-- A turn runs on an agent run; a finished turn's run has ended.
INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch, start_within_seconds,
                       stop_reason, created_at, started_at, ended_at)
VALUES ('e2e0c0a0-0000-4000-8000-000000000006', 1, 'TURN', 'INTERACTIVE',
        'conversation:e2e0c0a0-0000-4000-8000-000000000001', 'ENDED', 0, 1, 180, 'COMPLETED', now() - interval '1 day',
        now() - interval '1 day', now() - interval '1 day')
ON CONFLICT DO NOTHING;
INSERT INTO conversation_turn (id, workspace_id, conversation_id, account_id, request_id, status, surface, run_id,
                               created_at, started_at, finished_at)
VALUES ('e2e0c0a0-0000-4000-8000-000000000004', 1, 'e2e0c0a0-0000-4000-8000-000000000001',
        (SELECT account_id FROM conversation WHERE id = 'e2e0c0a0-0000-4000-8000-000000000001'),
        'e2e0c0a0-0000-4000-8000-000000000005', 'DONE', 'APP', 'e2e0c0a0-0000-4000-8000-000000000006',
        now() - interval '1 day', now() - interval '1 day', now() - interval '1 day')
ON CONFLICT DO NOTHING;
INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text, turn_id,
                                created_at)
VALUES ('e2e0c0a0-0000-4000-8000-000000000002', 1, 'e2e0c0a0-0000-4000-8000-000000000001',
        (SELECT account_id FROM conversation WHERE id = 'e2e0c0a0-0000-4000-8000-000000000001'), 1, 'USER', 'APP',
        'How do I keep my pull requests small?', 'e2e0c0a0-0000-4000-8000-000000000004', now() - interval '1 day'),
       ('e2e0c0a0-0000-4000-8000-000000000003', 1, 'e2e0c0a0-0000-4000-8000-000000000001',
        (SELECT account_id FROM conversation WHERE id = 'e2e0c0a0-0000-4000-8000-000000000001'), 2, 'ANSWER', 'APP',
        'Split the work by behaviour: one pull request per change a reviewer can judge on its own.',
        'e2e0c0a0-0000-4000-8000-000000000004', now() - interval '1 day')
ON CONFLICT DO NOTHING;

-- One team project of the e2e developer with no review yet, and its join link: `accessibility.spec.ts` opens both.
UPDATE workspace SET team_mentor_enabled = true WHERE id = 1;
INSERT INTO project_team (id, workspace_id, name, created_at)
VALUES ('e2e0c0a0-0000-4000-8000-000000000010', 1, 'E2E team', now())
ON CONFLICT DO NOTHING;
INSERT INTO project_team_member (id, workspace_id, team_id, account_id, joined_at)
SELECT 'e2e0c0a0-0000-4000-8000-000000000011', 1, 'e2e0c0a0-0000-4000-8000-000000000010', id, now()
FROM account WHERE primary_email = 'e2e@dev.invalid'
ON CONFLICT DO NOTHING;
INSERT INTO project_team_join_link (team_id, workspace_id, token, created_at)
VALUES ('e2e0c0a0-0000-4000-8000-000000000010', 1, 'e2e-fixture-join-link-not-a-secret-00000000', now())
ON CONFLICT (team_id) DO UPDATE SET created_at = EXCLUDED.created_at, expires_at = now() + interval '30 days';

SELECT setval(pg_get_serial_sequence('llm_connection', 'id'), 10, true);
SELECT setval(pg_get_serial_sequence('llm_model', 'id'), 10, true);
SELECT setval(pg_get_serial_sequence('workspace_model_assignment', 'id'), 10, true);
SELECT setval(pg_get_serial_sequence('workspace', 'id'), 10, true);

-- Isolated public activity: two published repositories, one private repository and one hidden person.
-- The source has no credentials or enabled streams. Use the playwright profile for this fixture.
INSERT INTO public_activity_policy (id, allowed, version)
VALUES (1, true, 0)
ON CONFLICT (id) DO UPDATE SET allowed = true;

INSERT INTO workspace (id, account_login, account_type, created_at, display_name, public_activity_enabled, slug, status,
  practices_enabled, practice_review_event_enabled, practice_review_request_enabled)
SELECT 9, 'e2e-public', 'ORG', now(), 'E2E Public Workspace', true, 'e2e-public', 'ACTIVE',
  false, false, false
WHERE NOT EXISTS (SELECT 1 FROM workspace WHERE id = 9);

INSERT INTO practice_settings (workspace_id, version) VALUES (9, 0) ON CONFLICT DO NOTHING;
INSERT INTO review_settings (workspace_id, version) VALUES (9, 0) ON CONFLICT DO NOTHING;
INSERT INTO feedback_settings (workspace_id, version) VALUES (9, 0) ON CONFLICT DO NOTHING;

INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, server_url, origin, config, created_at, updated_at, version)
VALUES (9, 'GITHUB', 'e2e-public', 'ACTIVE', 'https://github.com', 'https://github.com',
  '{"mode":"GITHUB_PAT"}'::jsonb,
  now(), now(), 0)
ON CONFLICT DO NOTHING;

INSERT INTO "user" (id, native_id, provider_id, login, name, type, avatar_url, html_url, created_at, updated_at)
SELECT fixture.id, fixture.id, p.id, fixture.login, fixture.name, 'USER', '',
  'https://github.com/' || fixture.login, now(), now()
FROM identity_provider p
CROSS JOIN (VALUES
  (930001, 'e2e-public-river', 'E2E River'),
  (930002, 'e2e-public-hidden', 'E2E Hidden')
) AS fixture(id, login, name)
WHERE p.type = 'GITHUB' AND p.server_url = 'https://github.com'
ON CONFLICT (id) DO NOTHING;

-- Both chose to show on public pages: a member who has not answered is hidden, and E2E Hidden must
-- stay off the page because an admin hid them, not because of that default. A database seeded before
-- the upgrade that hid unanswered members gets the choice back on the next seed.
INSERT INTO account (id, display_name, status, created_at, updated_at, public_activity_visible)
VALUES (940001, 'E2E River', 'UNCLAIMED', now(), now(), true),
  (940002, 'E2E Hidden', 'UNCLAIMED', now(), now(), true)
ON CONFLICT (id) DO UPDATE SET public_activity_visible = EXCLUDED.public_activity_visible;

INSERT INTO identity (account_id, provider_id, provider_user_key, linked_via, linked_at)
SELECT fixture.account_id, p.id, fixture.provider_user_key, 'ROSTER', now()
FROM identity_provider p
CROSS JOIN (VALUES (940001, '930001'), (940002, '930002')) AS fixture(account_id, provider_user_key)
WHERE p.type = 'GITHUB' AND p.server_url = 'https://github.com'
ON CONFLICT DO NOTHING;

INSERT INTO membership (workspace_id, account_id, role, hidden, public_activity_seen)
VALUES (9, 940001, 'MEMBER', false, true), (9, 940002, 'MEMBER', true, true)
ON CONFLICT DO NOTHING;
UPDATE membership SET public_activity_seen = true WHERE workspace_id = 9 AND account_id IN (940001, 940002);

INSERT INTO repository (id, native_id, provider_id, created_at, updated_at, html_url, is_archived, is_disabled,
  is_private, name, name_with_owner, visibility)
SELECT fixture.id, fixture.id, p.id, now(), now(), 'https://github.com/e2e-public/' || fixture.name,
  false, false, fixture.is_private, fixture.name, 'e2e-public/' || fixture.name, fixture.visibility
FROM identity_provider p
CROSS JOIN (VALUES
  (930001, 'api', false, 'PUBLIC'),
  (930002, 'web', false, 'PUBLIC'),
  (930003, 'private', true, 'PRIVATE')
) AS fixture(id, name, is_private, visibility)
WHERE p.type = 'GITHUB' AND p.server_url = 'https://github.com'
ON CONFLICT (id) DO NOTHING;

-- Public reads require a current confirmation from a public observation of the same monitor, through the current access.
INSERT INTO repository_to_monitor (id, name_with_owner, workspace_id, native_id, generated_paths,
  repository_visibility_confirmed_at, public_observation_at, proof_connection_id, proof_access_generation)
SELECT r.id, r.name_with_owner, 9, r.native_id, '[]'::jsonb, statement_timestamp(), statement_timestamp(),
  source.connection_id, source.repository_access_generation
FROM repository r JOIN workspace_source_provider source ON source.workspace_id = 9
WHERE r.id IN (930001, 930002, 930003)
ON CONFLICT (id) DO UPDATE SET
  proof_connection_id = EXCLUDED.proof_connection_id,
  proof_access_generation = EXCLUDED.proof_access_generation,
  repository_visibility_confirmed_at = EXCLUDED.repository_visibility_confirmed_at,
  public_observation_at = EXCLUDED.public_observation_at;

INSERT INTO issue (issue_type, id, native_id, provider_id, created_at, updated_at, comments_count, html_url,
  is_locked, number, state, title, is_draft, is_merged, commits, additions, deletions, changed_files,
  author_id, repository_id, closed_at, merged_at, merged_by_id)
SELECT 'PULL_REQUEST', fixture.id, fixture.id, p.id, '2026-01-10T12:00:00Z', '2026-01-10T13:00:00Z', 0,
  fixture.url, false, fixture.number, fixture.state, fixture.title, false, fixture.merged, 1, 4, 0, 1,
  fixture.author, fixture.repository,
  CASE WHEN fixture.merged THEN '2026-01-10T13:00:00Z'::timestamptz END,
  CASE WHEN fixture.merged THEN '2026-01-10T13:00:00Z'::timestamptz END,
  CASE WHEN fixture.merged THEN fixture.author END
FROM identity_provider p
CROSS JOIN (VALUES
  (930011, 11, 'CLOSED', 'Document the public API', true, 930001, 930001,
    'https://github.com/e2e-public/api/pull/11'),
  (930012, 12, 'OPEN', 'Update the public web page', false, 930001, 930002,
    'https://github.com/e2e-public/web/pull/12'),
  (930013, 13, 'OPEN', 'Private repository work must stay private', false, 930001, 930003,
    'https://github.com/e2e-public/private/pull/13'),
  (930014, 14, 'OPEN', 'Hidden contributor work must stay private', false, 930002, 930001,
    'https://github.com/e2e-public/api/pull/14')
) AS fixture(id, number, state, title, merged, author, repository, url)
WHERE p.type = 'GITHUB' AND p.server_url = 'https://github.com'
ON CONFLICT (id) DO NOTHING;

INSERT INTO activity_event (id, event_key, event_type, occurred_at, actor_id, workspace_id, repository_id,
  target_type, target_id, ingested_at)
VALUES
  ('93000000-0000-4000-8000-000000000001', 'e2e-public:api:opened', 'PULL_REQUEST_OPENED',
    '2026-01-10T12:00:00Z', 930001, 9, 930001, 'pull_request', 930011, now()),
  ('93000000-0000-4000-8000-000000000002', 'e2e-public:api:merged', 'PULL_REQUEST_MERGED',
    '2026-01-10T13:00:00Z', 930001, 9, 930001, 'pull_request', 930011, now()),
  ('93000000-0000-4000-8000-000000000003', 'e2e-public:web:opened', 'PULL_REQUEST_OPENED',
    '2026-01-10T12:00:00Z', 930001, 9, 930002, 'pull_request', 930012, now()),
  ('93000000-0000-4000-8000-000000000004', 'e2e-public:private:opened', 'PULL_REQUEST_OPENED',
    '2026-01-10T12:00:00Z', 930001, 9, 930003, 'pull_request', 930013, now()),
  ('93000000-0000-4000-8000-000000000005', 'e2e-public:hidden:opened', 'PULL_REQUEST_OPENED',
    '2026-01-10T12:00:00Z', 930002, 9, 930001, 'pull_request', 930014, now())
ON CONFLICT (id) DO NOTHING;

SELECT setval(pg_get_serial_sequence('account', 'id'), (SELECT max(id) FROM account), true);

COMMIT;
