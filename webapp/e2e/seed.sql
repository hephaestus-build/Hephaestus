BEGIN;

INSERT INTO workspace (id, account_login, account_type, created_at, display_name, slug, status,
  practices_enabled, practice_review_event_enabled, practice_review_request_enabled)
SELECT 1, 'hephaestustest', 'ORG', now(), 'E2E Practice Review', 'e2e', 'ACTIVE',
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

SELECT setval(pg_get_serial_sequence('llm_connection', 'id'), 10, true);
SELECT setval(pg_get_serial_sequence('llm_model', 'id'), 10, true);
SELECT setval(pg_get_serial_sequence('workspace_model_assignment', 'id'), 10, true);
SELECT setval(pg_get_serial_sequence('workspace', 'id'), 10, true);

COMMIT;
