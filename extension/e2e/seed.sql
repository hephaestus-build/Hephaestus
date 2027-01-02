-- The extension suite's workspace: a GitLab connection to the fixture origin and one monitored
-- project. Every id is fixed so the specs can name it:
--   item 920110: !4 "Add the login screen" by ext-author; item 920111: issue #4, sharing the number;
--   item 920112: !5 "Add the settings page", the second page of the same-tab navigation test;
--   item 920113: !6 "Tidy the README", by ext-developer. The `e2e-dev` account owns two provider
--     identities: a GitHub sign-in (920004) and, linked later, the GitLab ext-developer (920003). !6 is
--     authored by the second, so own work is resolved through any of an account's identities;
--   two reviews of !4 that never run: 7d5e0c3a-…-000000000001 is QUEUED without a run, and
--     7d5e0c3a-…-000000000002 FAILED while processing. This suite neither cancels nor retries them.
--     Neither has output;
--   workspace `ext-e2e-alternate` (21) monitors ext/choice with ext-e2e: issue #1 is item 922110 in
--     ext-e2e and item 922111 in ext-e2e-alternate.
-- Run after dev-login has created the `e2e` and `e2e-dev` accounts. Re-running resets both reviews.
BEGIN;
-- The instance-switch test discovers the API on a second host without sharing the first host's accounts.
INSERT INTO organization (host, name)
SELECT CASE host WHEN 'localhost' THEN '127.0.0.1' ELSE 'localhost' END, 'Extension E2E second host'
FROM organization WHERE first_organization
ON CONFLICT (host) DO NOTHING;

SELECT set_config('hephaestus.organization_id', (SELECT id::text FROM organization WHERE first_organization), true);
INSERT INTO integration_server (type, server_url)
VALUES ('GITHUB', 'https://github.com')
ON CONFLICT ON CONSTRAINT uq_integration_server DO NOTHING;

DO $$
BEGIN
  IF (SELECT count(*) FROM account WHERE primary_email IN ('e2e@dev.invalid', 'e2e-dev@dev.invalid')) <> 2 THEN
    RAISE EXCEPTION 'Create e2e and e2e-dev with dev-login before loading the extension seed';
  END IF;
END $$;

-- A fixture Git object id: the prefix e2e0 names a base commit and e2e1 a head commit.
CREATE FUNCTION pg_temp.object_id(prefix text, number integer) RETURNS text
LANGUAGE sql IMMUTABLE AS $$ SELECT prefix || lpad(number::text, 36, '0') $$;
-- The version the server derives for a pull request with no body and no closing work items
-- (ScmVersion.pullRequest): base, head and a length-prefixed digest of the title.
CREATE FUNCTION pg_temp.pull_request_version(number integer, title text) RETURNS text
LANGUAGE sql IMMUTABLE AS $$
  SELECT 'change:v1:' || pg_temp.object_id('e2e0', number) || ':' || pg_temp.object_id('e2e1', number) || ':'
    || encode(sha256('\x01'::bytea || int4send(octet_length(convert_to(title, 'UTF8'))) || convert_to(title, 'UTF8')
      || '\x00'::bytea), 'hex')
$$;

INSERT INTO integration_server (type, server_url, created_at)
VALUES ('GITLAB', 'http://127.0.0.1:8099', now())
ON CONFLICT ON CONSTRAINT uq_integration_server DO NOTHING;

INSERT INTO workspace (id, account_login, account_type, created_at, display_name, slug, status,
  practices_enabled, practice_review_event_enabled, practice_review_request_enabled)
SELECT w.* FROM (VALUES
  (20, 'ext', 'ORG', now(), 'Extension E2E', 'ext-e2e', 'ACTIVE', true, true, true),
  -- A separate repository is monitored by two workspaces, for frame-local workspace choice.
  -- The ordinary ext/demo work remains unambiguous for the other browser tests.
  (21, 'ext-choice', 'ORG', now(), 'Extension E2E alternate', 'ext-e2e-alternate', 'ACTIVE', true, false, false)
) AS w
-- The slug reservation trigger runs before ON CONFLICT could skip an existing workspace.
WHERE NOT EXISTS (SELECT 1 FROM workspace existing WHERE existing.id = w.column1);

INSERT INTO review_settings (workspace_id, version)
VALUES (20, 0), (21, 0)
ON CONFLICT DO NOTHING;

INSERT INTO connection (workspace_id, server_id, kind, credentials_associated_data, state, server_url, origin, gitlab_group_id, root_native_id, root_type, root_path, config, created_at, updated_at, version)
SELECT workspaces.workspace_id, server.id, 'GITLAB', 'http://127.0.0.1:8099:', 'ACTIVE', 'http://127.0.0.1:8099', 'http://127.0.0.1:8099', 920001, 920001, 'ORG', 'ext',
  '{"mode":"GITLAB"}'::jsonb,
  now(), now(), 0
FROM (VALUES (20), (21)) AS workspaces(workspace_id)
JOIN integration_server server ON server.organization_id = current_organization() AND server.workspace_id IS NULL
  AND server.type = 'GITLAB' AND server.server_url = 'http://127.0.0.1:8099'
WHERE NOT EXISTS (SELECT 1 FROM connection existing WHERE existing.workspace_id = workspaces.workspace_id);

-- Only the workspace with the two reviews sends comments to the GitLab stand-in.
INSERT INTO mentoring_connection (connection_id, workspace_id, shared_enabled)
SELECT id, workspace_id, true FROM connection WHERE workspace_id = 20 AND kind = 'GITLAB'
ON CONFLICT DO NOTHING;

INSERT INTO gitlab.project (id, server_id, native_id, path_with_namespace, name, web_url, visibility, archived,
  issues_access, merge_requests_access, repository_access, feature_access_read_at, created_at, updated_at)
SELECT r.id, p.id, r.id, 'ext/' || r.name, r.name, 'http://127.0.0.1:8099/ext/' || r.name, 'PUBLIC', false,
  'ENABLED', 'ENABLED', 'ENABLED', statement_timestamp(), now(), now()
FROM (VALUES (920001, 'demo'), (922001, 'choice')) AS r(id, name)
JOIN integration_server p ON p.organization_id = current_organization() AND p.workspace_id IS NULL AND p.type = 'GITLAB' AND p.server_url = 'http://127.0.0.1:8099'
ON CONFLICT (id) DO UPDATE SET issues_access = EXCLUDED.issues_access,
  merge_requests_access = EXCLUDED.merge_requests_access, repository_access = EXCLUDED.repository_access,
  feature_access_read_at = EXCLUDED.feature_access_read_at;

INSERT INTO gitlab.connected_project (id, path_with_namespace, workspace_id, connection_id, server_id, native_id,
  repository_visibility_confirmed_at, public_observation_at, proof_connection_id, proof_access_generation)
SELECT m.id, r.path_with_namespace, m.workspace_id, c.id, r.server_id, r.native_id,
  statement_timestamp(), statement_timestamp(), c.id, c.repository_access_generation
FROM (VALUES (920001, 20, 920001), (922001, 20, 922001), (922002, 21, 922001)) AS m(id, workspace_id, project_id)
JOIN gitlab.project r ON r.id = m.project_id
JOIN connection c ON c.workspace_id = m.workspace_id AND c.kind = 'GITLAB' AND c.gitlab_group_id = 920001
ON CONFLICT (id) DO NOTHING;

-- Provider users. ext-developer and the GitHub e2e-dev are the `e2e-dev` account's two identities.
INSERT INTO provider_user (id, provider_user_key, server_id, login, name, type, avatar_url, html_url, created_at, updated_at)
SELECT u.id, u.id, p.id, u.login, u.name, 'USER', '', u.html_url, now(), now()
FROM (VALUES
  (920002, 'GITLAB', 'http://127.0.0.1:8099', 'ext-author', 'Ext Author', 'http://127.0.0.1:8099/ext-author'),
  (920003, 'GITLAB', 'http://127.0.0.1:8099', 'ext-developer', 'Ext Developer', 'http://127.0.0.1:8099/ext-developer'),
  (920004, 'GITHUB', 'https://github.com', 'e2e-dev', 'E2E Developer', 'https://github.com/e2e-dev')
) AS u(id, provider_type, server_url, login, name, html_url)
JOIN integration_server p ON p.organization_id = current_organization() AND p.workspace_id IS NULL AND p.type = u.provider_type AND p.server_url = u.server_url
ON CONFLICT (id) DO NOTHING;

-- Merge requests carry the commits their version is derived from; without them the work does not resolve.
INSERT INTO gitlab.merge_request (id, server_id, native_id, project_id, iid, title, web_url, state, draft,
  source_branch, target_branch, head_sha, base_sha, author_id, additions, deletions, changed_files, commits,
  user_notes_count, created_at, updated_at)
SELECT w.id, p.id, w.id, 920001, w.iid, w.title, 'http://127.0.0.1:8099/ext/demo/-/merge_requests/' || w.iid,
  'opened', false, 'e2e-' || w.iid, 'main', pg_temp.object_id('e2e1', w.iid), pg_temp.object_id('e2e0', w.iid),
  w.author_id, w.additions, w.deletions, w.changed_files, 1, 0, now(), now()
FROM (VALUES
  (920010, 4, 'Add the login screen', 12, 3, 2, 920002),
  (920012, 5, 'Add the settings page', 8, 1, 1, 920002),
  (920013, 6, 'Tidy the README', 2, 2, 1, 920003)
) AS w(id, iid, title, additions, deletions, changed_files, author_id)
JOIN integration_server p ON p.organization_id = current_organization() AND p.workspace_id IS NULL AND p.type = 'GITLAB' AND p.server_url = 'http://127.0.0.1:8099'
ON CONFLICT (id) DO NOTHING;

INSERT INTO gitlab.issue (id, server_id, native_id, project_id, iid, title, web_url, state, author_id,
  user_notes_count, created_at, updated_at)
SELECT w.id, r.server_id, w.id, r.id, w.iid, w.title, r.web_url || '/-/issues/' || w.iid, 'opened', 920002, 0, now(), now()
FROM (VALUES
  (920011, 4, 'Login screen is missing', 920001),
  (922010, 1, 'Shared workspace context', 922001)
) AS w(id, iid, title, project_id)
JOIN gitlab.project r ON r.id = w.project_id
ON CONFLICT (id) DO NOTHING;

-- ext-author has never signed in: a roster account, so another developer's feedback has an owner.
INSERT INTO account (id, display_name, status, created_at, updated_at)
VALUES (920002, 'Ext Author', 'UNCLAIMED', now(), now())
ON CONFLICT (id) DO NOTHING;

INSERT INTO identity (id, account_id, server_id, provider_user_key, linked_via, linked_at)
SELECT i.id, a.id, p.id, i.provider_user_key, i.linked_via, i.linked_at
FROM (VALUES
  (920002, 'ext-author', 'GITLAB', 'http://127.0.0.1:8099', '920002', 'ROSTER', timestamptz '2026-09-01 08:00:00+00'),
  (920004, 'e2e-dev', 'GITHUB', 'https://github.com', '920004', 'SIGN_IN', timestamptz '2026-09-01 08:00:00+00'),
  (920003, 'e2e-dev', 'GITLAB', 'http://127.0.0.1:8099', '920003', 'SIGN_IN', timestamptz '2026-09-02 08:00:00+00')
) AS i(id, owner, provider_type, server_url, provider_user_key, linked_via, linked_at)
JOIN account a ON (i.owner = 'ext-author' AND a.id = 920002) OR a.primary_email = i.owner || '@dev.invalid'
JOIN integration_server p ON p.organization_id = current_organization() AND p.workspace_id IS NULL AND p.type = i.provider_type AND p.server_url = i.server_url
ON CONFLICT DO NOTHING;

-- `e2e` administers both workspaces; `e2e-dev` is a member who is not an admin.
INSERT INTO membership (workspace_id, account_id, role)
SELECT m.workspace_id, a.id, m.role
FROM (VALUES (20, 'e2e', 'ADMIN'), (21, 'e2e', 'ADMIN'), (20, 'e2e-dev', 'MEMBER'), (20, 'ext-author', 'MEMBER'))
  AS m(workspace_id, owner, role)
JOIN account a ON (m.owner = 'ext-author' AND a.id = 920002) OR a.primary_email = m.owner || '@dev.invalid'
ON CONFLICT DO NOTHING;

-- Items: each workspace has its own rows for the same provider work.
WITH selected AS (
  SELECT i.*, c.id AS connection_id, c.server_id
  FROM (VALUES
  (920100, 20, 'gitlab.project', NULL, 920001),
  (920110, 20, 'gitlab.merge_request', 920100, 920010),
  (920111, 20, 'gitlab.work_item', 920100, 920011),
  (920112, 20, 'gitlab.merge_request', 920100, 920012),
  (920113, 20, 'gitlab.merge_request', 920100, 920013),
  (922100, 20, 'gitlab.project', NULL, 922001),
  (922110, 20, 'gitlab.work_item', 922100, 922010),
  (922101, 21, 'gitlab.project', NULL, 922001),
  (922111, 21, 'gitlab.work_item', 922101, 922010)
) AS i(id, workspace_id, kind, parent_item_id, native_id)
  JOIN connection c ON c.workspace_id = i.workspace_id AND c.kind = 'GITLAB' AND c.gitlab_group_id = 920001
), inserted AS (
  INSERT INTO item (id, workspace_id, kind, native_id, server_id, source_tool)
  SELECT id, workspace_id, kind, native_id::text, server_id, 'GITLAB' FROM selected
  ON CONFLICT DO NOTHING
)
INSERT INTO item_connection (item_id, workspace_id, connection_id, server_id, source_tool, parent_item_id)
SELECT id, workspace_id, connection_id, server_id, 'GITLAB', parent_item_id FROM selected
ON CONFLICT DO NOTHING;

-- Synthetic practices. No Workflow names them, so no provider event starts a review against them.
INSERT INTO learning_entry (id, workspace_id, type, key, created_at)
SELECT d.id, 20, 'PRACTICE', d.key, timestamptz '2026-09-27 08:00:00+00'
FROM (VALUES (923101, 'e2e-explain-validation'), (923102, 'e2e-keep-changes-focused'),
  (923103, 'e2e-unposted-proposal')) AS d(id, key)
ON CONFLICT (id) DO NOTHING;
INSERT INTO learning_entry_version (id, workspace_id, learning_entry_id, type, number, name, summary, page, source,
  created_at, published_at)
SELECT d.id, 20, d.id, 'PRACTICE', 1, d.name, 'Synthetic extension fixture only.',
  'Synthetic extension fixture only. No model reviews work against this practice.', 'PAGE',
  timestamptz '2026-09-27 08:00:00+00', timestamptz '2026-09-27 08:00:00+00'
FROM (VALUES (923101, 'Explain validation'), (923102, 'Keep changes focused'),
  (923103, 'E2E_UNPOSTED_PROPOSAL_PRACTICE')) AS d(id, name)
ON CONFLICT (id) DO NOTHING;
UPDATE learning_entry SET state = 'ACTIVE', current_version_id = id
WHERE id IN (923101, 923102, 923103) AND state = 'DRAFT';

-- !4's history: an event withheld for want of a model, and two reviews that never run.
INSERT INTO item_event (id, workspace_id, item_id, name, item_version, recorded_at, found_by)
VALUES
  ('6f1c2a90-2b7e-4c1d-9a8f-0e1d2c3b4a59', 20, 920110, 'opened',
   pg_temp.pull_request_version(4, 'Add the login screen'), now() - interval '30 minutes', 'WEBHOOK'),
  ('6f1c2a90-2b7e-4c1d-9a8f-0e1d2c3b4a61', 20, 920110, 'ready_for_review',
   pg_temp.pull_request_version(4, 'Add the login screen'), now() - interval '2 hours', 'WEBHOOK')
ON CONFLICT (id) DO NOTHING;
-- Without its decision the server would treat each event as missed and review it again.
INSERT INTO review_occasion (id, event_id, workspace_id, item_id, name, item_version, recorded_at, state, reason, decided_at)
SELECT e.id, e.id, e.workspace_id, e.item_id, e.name, e.item_version, e.recorded_at, d.state, d.reason, e.recorded_at
FROM item_event e JOIN (VALUES
  ('6f1c2a90-2b7e-4c1d-9a8f-0e1d2c3b4a59'::uuid, 'WITHHELD', 'REVIEW_MODEL_UNBOUND'),
  ('6f1c2a90-2b7e-4c1d-9a8f-0e1d2c3b4a61'::uuid, 'STARTED', NULL)
) AS d(id, state, reason) ON d.id = e.id
ON CONFLICT (id) DO NOTHING;

INSERT INTO review (id, workspace_id, item_id, item_kind, item_version, base_version, origin, event_id, requested_by_id, status,
  stop_reason, ordered_at, created_at, admitted_at, completed_at, version_kind, audience)
SELECT r.id, 20, 920110, 'gitlab.merge_request', pg_temp.pull_request_version(4, 'Add the login screen'), pg_temp.object_id('e2e0', 4), r.origin,
  r.event_id, CASE WHEN r.origin = 'REQUEST' THEN a.id END, r.status, r.stop_reason, r.at, r.at,
  CASE WHEN r.status = 'FAILED' THEN r.at END, CASE WHEN r.status = 'FAILED' THEN r.at + interval '10 minutes' END,
  'ITEM_REVISION', 'PERSONAL'
FROM (VALUES
  ('7d5e0c3a-1b2c-4d3e-8f40-000000000001'::uuid, 'REQUEST', NULL::uuid, 'QUEUED', NULL, now() - interval '5 minutes'),
  ('7d5e0c3a-1b2c-4d3e-8f40-000000000002'::uuid, 'EVENT', '6f1c2a90-2b7e-4c1d-9a8f-0e1d2c3b4a61'::uuid, 'FAILED',
   'PROCESSING_FAILED', now() - interval '2 hours')
) AS r(id, origin, event_id, status, stop_reason, at)
JOIN account a ON a.primary_email = 'e2e@dev.invalid'
ON CONFLICT (id) DO UPDATE SET status = EXCLUDED.status, stop_reason = EXCLUDED.stop_reason,
  admitted_at = EXCLUDED.admitted_at, completed_at = EXCLUDED.completed_at;

INSERT INTO review_practice (review_id, practice_id, workspace_id, practice_version_id, status, reason)
VALUES ('7d5e0c3a-1b2c-4d3e-8f40-000000000001', 923101, 20, 923101, 'QUEUED', NULL),
  ('7d5e0c3a-1b2c-4d3e-8f40-000000000002', 923101, 20, 923101, 'FAILED', 'PROCESSING_FAILED')
ON CONFLICT (review_id, practice_id) DO UPDATE SET status = EXCLUDED.status, reason = EXCLUDED.reason;

INSERT INTO review_item (workspace_id, review_id, practice_id, item_id, item_kind, item_version, state, attempted_at)
SELECT 20, r.id, 923101, 920110, 'gitlab.merge_request', r.item_version, 'LISTED', r.completed_at
FROM review r WHERE r.id IN ('7d5e0c3a-1b2c-4d3e-8f40-000000000001', '7d5e0c3a-1b2c-4d3e-8f40-000000000002')
ON CONFLICT DO NOTHING;

-- One completed review per work, for the reader of that work: `e2e` on !4 and `e2e-dev` on !6. No model
-- ran. The three checks are about the reader: check 1 is not met with one cited problem, checks 2 and 3
-- are met. After this seed, scripts/promises/extension-comments.ts sends one comment for each reader.
-- The report reads the answers to questions.
INSERT INTO workflow_version(workspace_id, workflow_key, version, digest, files, created_at)
VALUES (20, 'extension-title', 1, repeat('a',64), '{"criteria.json":"{}"}', now())
ON CONFLICT DO NOTHING;
INSERT INTO workflow_head(workspace_id, workflow_key, active_version_id, setting_revision)
SELECT workspace_id, workflow_key, id, 1 FROM workflow_version WHERE workspace_id=20 AND workflow_key='extension-title'
ON CONFLICT DO NOTHING;
INSERT INTO reviews.criterion(id, workspace_id, workflow_key, answer_form, responsible_scope, responsible_role)
SELECT n, 20, 'extension-title', 'DECISION', 'ITEM', 'author' FROM generate_series(923101,923103) AS n
ON CONFLICT DO NOTHING;
INSERT INTO reviews.criterion_version(id, workspace_id, criterion_id, number, question, expectation, instructions)
SELECT n, 20, n, 1, question, expectation, 'Read the title.' FROM (VALUES
  (923101, 'Does the title explain why?', 'Give a reason.'),
  (923102, 'Does the title start with a verb?', 'Start with a verb.'),
  (923103, 'Does the title name the change?', 'Name the change.')
) AS words(n,question,expectation) ON CONFLICT DO NOTHING;
INSERT INTO reviews.answer_option(workspace_id, criterion_version_id, key, position, label, description, interpretation)
SELECT 20, n, key, ordinal, label, label, interpretation FROM generate_series(923101,923103) AS n CROSS JOIN
  (VALUES ('met', 0, 'Yes', 'MET'), ('not_met', 1, 'No', 'NOT_MET')) AS option(key, ordinal, label, interpretation)
ON CONFLICT DO NOTHING;
INSERT INTO reviews.workflow_version_criterion(workspace_id, workflow_version_id, workflow_key, key,
    criterion_version_id, criterion_id, position)
SELECT 20, id, workflow_key, 'title-' || n, n, n, n-923101 FROM workflow_version CROSS JOIN generate_series(923101,923103) AS n
WHERE workspace_id=20 AND workflow_key='extension-title' ON CONFLICT DO NOTHING;

DO $$
DECLARE
  target record;
  f record;
  reader bigint;
  this_review uuid;
  this_check uuid;
  version text;
  this_problem uuid;
  cited_line text := 'Synthetic line';
  fixture_time timestamptz := '2026-09-27 08:00:00+00';
BEGIN
  FOR target IN SELECT * FROM (VALUES (4, 920110, 'Add the login screen', 'e2e@dev.invalid'),
      (6, 920113, 'Tidy the README', 'e2e-dev@dev.invalid')) AS targets(number, item_id, title, email) LOOP
    SELECT id INTO reader FROM account WHERE primary_email = target.email;
    this_review := format('8f1e2026-%s-4a00-8000-000000000001', lpad(target.number::text, 4, '0'))::uuid;
    version := pg_temp.pull_request_version(target.number, target.title);

    INSERT INTO review (id, workspace_id, item_id, item_kind, item_version, base_version, origin, requested_by_id, status,
      ordered_at, created_at, admitted_at, completed_at, version_kind, audience)
    VALUES (this_review, 20, target.item_id, 'gitlab.merge_request', version, pg_temp.object_id('e2e0', target.number), 'REQUEST', reader,
      'COMPLETE', fixture_time, fixture_time, fixture_time, fixture_time + interval '1 minute', 'ITEM_REVISION', 'PERSONAL')
    ON CONFLICT (id) DO NOTHING;
    FOR f IN SELECT * FROM (VALUES (1, 'NOT_MET'), (2, 'MET'), (3, 'MET')) AS checks(ordinal, outcome) LOOP
      this_check := format('8f1e2026-%s-4d00-8000-%s', lpad(target.number::text, 4, '0'),
        lpad(f.ordinal::text, 12, '0'))::uuid;
      INSERT INTO reviews.review_coverage(workspace_id, review_id, item_id, item_version, workflow_version_id,
          criterion_version_id, criterion_id, complete)
      SELECT 20, this_review, target.item_id, (SELECT r.item_version FROM review r WHERE r.id=this_review), w.id, 923100+f.ordinal, 923100+f.ordinal, true
      FROM workflow_version w WHERE w.workspace_id=20 AND w.workflow_key='extension-title'
      ON CONFLICT DO NOTHING;
      INSERT INTO reviews.review_check(id, workspace_id, review_id, item_id, item_version, criterion_id,
          criterion_version_id, answer_form, status, option_key, occurred_at)
      VALUES (this_check, 20, this_review, target.item_id, version, 923100+f.ordinal, 923100+f.ordinal,
          'DECISION', 'ANSWERED', lower(f.outcome), fixture_time)
      ON CONFLICT DO NOTHING;
      INSERT INTO reviews.check_person(workspace_id, check_id, account_id) VALUES (20, this_check, reader)
      ON CONFLICT DO NOTHING;
      INSERT INTO reviews.evidence(id, workspace_id, check_id, ordinal, kind, item_id, version, part_type, quote, quoted)
      VALUES (this_check, 20, this_check, 0, 'LOCATION', target.item_id, version, 'title', target.title, true)
      ON CONFLICT DO NOTHING;

      INSERT INTO review_practice (review_id, practice_id, workspace_id, practice_version_id, status)
      VALUES (this_review, 923100 + f.ordinal, 20, 923100 + f.ordinal, 'DONE')
      ON CONFLICT DO NOTHING;
      -- The assignment exists before its check, then records it; custody is retained on it.
      INSERT INTO review_item (workspace_id, review_id, practice_id, item_id, item_kind, item_version, state,
        attempted_at, detail)
      VALUES (20, this_review, 923100 + f.ordinal, target.item_id, 'gitlab.merge_request', version, 'LISTED', fixture_time,
        '{"custody":{"complete":true,"copiedIdentities":[],"repositoryIds":[],"sourceJobIds":[]}}'::jsonb)
      ON CONFLICT DO NOTHING;
      INSERT INTO review_check (id, workspace_id, review_id, practice_id, practice_version_id, item_id, item_kind, revision,
        about_account_id, about_role, outcome, summary, explanation, source_kinds, recorded_at)
      VALUES (this_check, 20, this_review, 923100 + f.ordinal, 923100 + f.ordinal, target.item_id, 'gitlab.merge_request', version, reader, 'AUTHOR',
        f.outcome, 'Synthetic browser-test check; no model reviewed this work.',
        'Synthetic explanation for deterministic browser validation only.',
        -- Without the sources that it read, a check hides its words and its practice.
        CASE WHEN f.ordinal IN (1, 2) THEN ARRAY['scm.pull-request.diff'] ELSE '{}'::text[] END, fixture_time)
      ON CONFLICT (id) DO NOTHING;
      -- A not met check has at least one problem; the check runs when the transaction commits.
      IF f.outcome = 'NOT_MET' THEN
        this_problem := format('8f1e2026-%s-4e00-8000-000000000001', lpad(target.number::text, 4, '0'))::uuid;
        INSERT INTO problem (id, workspace_id, item_id, practice_id, about_account_id, about_role, key)
        VALUES (this_problem, 20, target.item_id, 923100 + f.ordinal, reader, 'AUTHOR', 'synthetic-problem')
        ON CONFLICT (id) DO NOTHING;
        INSERT INTO finding (id, check_id, problem_id, workspace_id, position, severity, statement, explanation, basis)
        VALUES (gen_random_uuid(), this_check, this_problem, 20, 0, 'MAJOR', 'Synthetic browser-test problem; no model reviewed this work.',
          'Synthetic explanation for deterministic browser validation only.',
          '{"type":"duty","criterionQuote":"Synthetic extension fixture only.","event":0,"explanation":"Synthetic basis."}'::jsonb)
        ON CONFLICT DO NOTHING;
        INSERT INTO reviews.finding (id, workspace_id, item_id, kind) VALUES (this_problem, 20, target.item_id, 'NEGATIVE')
        ON CONFLICT DO NOTHING;
        INSERT INTO reviews.finding_version (id, workspace_id, finding_id, kind, number, review_id, item_version, state,
          statement, severity, explanation, recorded_at)
        VALUES (this_problem, 20, this_problem, 'NEGATIVE', 1, this_review, version, 'ACTIVE',
          'Synthetic browser-test problem; no model reviewed this work.', 'MAJOR',
          'Synthetic explanation for deterministic browser validation only.', fixture_time)
        ON CONFLICT DO NOTHING;
        INSERT INTO reviews.finding_learning (workspace_id, finding_version_id, learning_entry_id, learning_entry_version_id)
        VALUES (20, this_problem, 923100 + f.ordinal, 923100 + f.ordinal)
        ON CONFLICT DO NOTHING;
        INSERT INTO reviews.evidence (id, workspace_id, finding_version_id, ordinal, kind, item_id, version, part_type, quote, quoted)
        VALUES (this_problem, 20, this_problem, 0, 'LOCATION', target.item_id, version, 'title', target.title, true)
        ON CONFLICT DO NOTHING;
      END IF;
      -- The first two checks quote one line. The first one quotes it again for its problem.
      INSERT INTO evidence (id, workspace_id, check_id, problem_id, ordinal, use, item_id, revision, source, source_path, path,
        side, from_pos, to_pos, quote, digest)
      SELECT gen_random_uuid(), 20, this_check, CASE q WHEN 1 THEN this_problem END, q, 'CLAIM', target.item_id, version,
        'scm.pull-request.diff', 'work/change/diff.patch', 'README.md', 'NEW', 12, 12, cited_line,
        encode(sha256(convert_to(cited_line, 'UTF8')), 'hex')
      FROM generate_series(0, 1) q WHERE f.ordinal = 1 OR (f.ordinal = 2 AND q = 0)
      ON CONFLICT (check_id, workspace_id, ordinal) DO NOTHING;
      UPDATE review_item SET state = 'JUDGED'
      WHERE review_item.review_id = this_review AND practice_id = 923100 + f.ordinal AND item_id = target.item_id
        AND state = 'LISTED';
    END LOOP;
  END LOOP;
END $$;

SELECT setval(pg_get_serial_sequence('workspace', 'id'), GREATEST(21, (SELECT max(id) FROM workspace)), true);
SELECT setval(pg_get_serial_sequence('account', 'id'), (SELECT max(id) FROM account), true);
SELECT setval(pg_get_serial_sequence('identity', 'id'), (SELECT max(id) FROM identity), true);
SELECT setval(pg_get_serial_sequence('item', 'id'), (SELECT max(id) FROM item), true);
SELECT setval(pg_get_serial_sequence('learning_entry', 'id'), (SELECT max(id) FROM learning_entry), true);
SELECT setval(pg_get_serial_sequence('learning_entry_version', 'id'), (SELECT max(id) FROM learning_entry_version), true);

COMMIT;
