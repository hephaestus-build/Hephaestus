-- The extension suite's workspace: a GitLab connection to the fixture origin and one monitored
-- project. Every id is fixed so the specs can name it:
--   item 920110: !4 "Add the login screen" by ext-author; item 920111: issue #4, sharing the number;
--   item 920112: !5 "Add the settings page", the second page of the same-tab navigation test;
--   item 920113: !6 "Tidy the README", by ext-developer. The `e2e-dev` account owns two provider
--     identities: a GitHub sign-in (920004) and, linked later, the GitLab ext-developer (920003). !6 is
--     authored by the second, so own work is resolved through any of an account's identities;
--   two reviews of !4 that never run: 7d5e0c3a-…-000000000001 is QUEUED without a run, and
--     7d5e0c3a-…-000000000002 FAILED while processing. This suite neither cancels nor retries them.
--     Neither has output, and the fixture origin does not resolve;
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
VALUES ('GITLAB', 'https://gitlab.example.test', now())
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

INSERT INTO practice_settings (workspace_id, version)
VALUES (20, 0), (21, 0)
ON CONFLICT DO NOTHING;
INSERT INTO review_settings (workspace_id, version)
VALUES (20, 0), (21, 0)
ON CONFLICT DO NOTHING;

INSERT INTO connection (workspace_id, server_id, kind, credentials_associated_data, state, server_url, origin, gitlab_group_id, root_native_id, root_type, root_path, config, created_at, updated_at, version)
SELECT workspaces.workspace_id, server.id, 'GITLAB', 'https://gitlab.example.test:', 'ACTIVE', 'https://gitlab.example.test', 'https://gitlab.example.test', 920000, 920000, 'ORG', 'ext',
  '{"mode":"GITLAB"}'::jsonb,
  now(), now(), 0
FROM (VALUES (20), (21)) AS workspaces(workspace_id)
JOIN integration_server server ON server.organization_id = current_organization() AND server.workspace_id IS NULL
  AND server.type = 'GITLAB' AND server.server_url = 'https://gitlab.example.test'
WHERE NOT EXISTS (SELECT 1 FROM connection existing WHERE existing.workspace_id = workspaces.workspace_id);

-- Only the workspace with the two reviews sends comments to the GitLab stand-in.
INSERT INTO mentoring_connection (connection_id, workspace_id, shared_enabled)
SELECT id, workspace_id, true FROM connection WHERE workspace_id = 20 AND kind = 'GITLAB'
ON CONFLICT DO NOTHING;

INSERT INTO gitlab.project (id, server_id, native_id, path_with_namespace, name, web_url, visibility, archived,
  issues_access, merge_requests_access, repository_access, feature_access_read_at, created_at, updated_at)
SELECT r.id, p.id, r.id, 'ext/' || r.name, r.name, 'https://gitlab.example.test/ext/' || r.name, 'PUBLIC', false,
  'ENABLED', 'ENABLED', 'ENABLED', statement_timestamp(), now(), now()
FROM (VALUES (920001, 'demo'), (922001, 'choice')) AS r(id, name)
JOIN integration_server p ON p.organization_id = current_organization() AND p.workspace_id IS NULL AND p.type = 'GITLAB' AND p.server_url = 'https://gitlab.example.test'
ON CONFLICT (id) DO UPDATE SET issues_access = EXCLUDED.issues_access,
  merge_requests_access = EXCLUDED.merge_requests_access, repository_access = EXCLUDED.repository_access,
  feature_access_read_at = EXCLUDED.feature_access_read_at;

INSERT INTO gitlab.connected_project (id, path_with_namespace, workspace_id, connection_id, server_id, native_id,
  generated_paths, repository_visibility_confirmed_at, public_observation_at, proof_connection_id, proof_access_generation)
SELECT m.id, r.path_with_namespace, m.workspace_id, c.id, r.server_id, r.native_id, '[]'::jsonb,
  statement_timestamp(), statement_timestamp(), c.id, c.repository_access_generation
FROM (VALUES (920001, 20, 920001), (922001, 20, 922001), (922002, 21, 922001)) AS m(id, workspace_id, project_id)
JOIN gitlab.project r ON r.id = m.project_id
JOIN connection c ON c.workspace_id = m.workspace_id AND c.kind = 'GITLAB' AND c.gitlab_group_id = 920000
ON CONFLICT (id) DO NOTHING;

-- Provider users. ext-developer and the GitHub e2e-dev are the `e2e-dev` account's two identities.
INSERT INTO provider_user (id, provider_user_key, server_id, login, name, type, avatar_url, html_url, created_at, updated_at)
SELECT u.id, u.id, p.id, u.login, u.name, 'USER', '', u.html_url, now(), now()
FROM (VALUES
  (920002, 'GITLAB', 'https://gitlab.example.test', 'ext-author', 'Ext Author', 'https://gitlab.example.test/ext-author'),
  (920003, 'GITLAB', 'https://gitlab.example.test', 'ext-developer', 'Ext Developer', 'https://gitlab.example.test/ext-developer'),
  (920004, 'GITHUB', 'https://github.com', 'e2e-dev', 'E2E Developer', 'https://github.com/e2e-dev')
) AS u(id, provider_type, server_url, login, name, html_url)
JOIN integration_server p ON p.organization_id = current_organization() AND p.workspace_id IS NULL AND p.type = u.provider_type AND p.server_url = u.server_url
ON CONFLICT (id) DO NOTHING;

-- Merge requests carry the commits their version is derived from; without them the work does not resolve.
INSERT INTO gitlab.merge_request (id, server_id, native_id, project_id, iid, title, web_url, state, draft,
  source_branch, target_branch, head_sha, base_sha, author_id, additions, deletions, changed_files, commits,
  user_notes_count, created_at, updated_at)
SELECT w.id, p.id, w.id, 920001, w.iid, w.title, 'https://gitlab.example.test/ext/demo/-/merge_requests/' || w.iid,
  'opened', false, 'e2e-' || w.iid, 'main', pg_temp.object_id('e2e1', w.iid), pg_temp.object_id('e2e0', w.iid),
  w.author_id, w.additions, w.deletions, w.changed_files, 1, 0, now(), now()
FROM (VALUES
  (920010, 4, 'Add the login screen', 12, 3, 2, 920002),
  (920012, 5, 'Add the settings page', 8, 1, 1, 920002),
  (920013, 6, 'Tidy the README', 2, 2, 1, 920003)
) AS w(id, iid, title, additions, deletions, changed_files, author_id)
JOIN integration_server p ON p.organization_id = current_organization() AND p.workspace_id IS NULL AND p.type = 'GITLAB' AND p.server_url = 'https://gitlab.example.test'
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
  (920002, 'ext-author', 'GITLAB', 'https://gitlab.example.test', '920002', 'ROSTER', timestamptz '2026-09-01 08:00:00+00'),
  (920004, 'e2e-dev', 'GITHUB', 'https://github.com', '920004', 'SIGN_IN', timestamptz '2026-09-01 08:00:00+00'),
  (920003, 'e2e-dev', 'GITLAB', 'https://gitlab.example.test', '920003', 'SIGN_IN', timestamptz '2026-09-02 08:00:00+00')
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
  JOIN connection c ON c.workspace_id = i.workspace_id AND c.kind = 'GITLAB' AND c.gitlab_group_id = 920000
), inserted AS (
  INSERT INTO item (id, workspace_id, kind, native_id, server_id, source_tool, acting_connection_id)
  SELECT id, workspace_id, kind, native_id::text, server_id, 'GITLAB', connection_id FROM selected
  ON CONFLICT DO NOTHING
)
INSERT INTO item_connection (item_id, workspace_id, connection_id, server_id, source_tool, parent_item_id)
SELECT id, workspace_id, connection_id, server_id, 'GITLAB', parent_item_id FROM selected
ON CONFLICT DO NOTHING;

-- Synthetic practices. They name no event, so no provider event starts a review of them.
INSERT INTO practice (id, workspace_id, slug, kind, current_version_id, feedback_mode, created_at)
SELECT d.id, 20, d.slug, 'change', d.id, 'OFF', timestamptz '2026-09-27 08:00:00+00'
FROM (VALUES (923101, 'e2e-explain-validation'), (923102, 'e2e-keep-changes-focused'),
  (923103, 'e2e-unposted-proposal')) AS d(id, slug)
ON CONFLICT (id) DO NOTHING;
INSERT INTO practice_version (id, workspace_id, practice_id, number, definition, created_at)
SELECT d.id, 20, d.id, 1, jsonb_build_object(
    'name', d.name,
    'reviewOn', '{"events":[],"state":{}}'::jsonb,
    'appliesWhen', NULL, 'about', 'AUTHOR',
    'reads', '{"sources":[{"source":"scm.pull-request.diff","need":"REQUIRED"}]}'::jsonb,
    'reviewedBy', '{"by":"HEPHAESTUS","humanReason":null,"limits":[]}'::jsonb,
    'criteria', 'Synthetic extension fixture only. No model reviews this practice.',
    'script', NULL, 'commentAtPlace', true,
    'guidance', '{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}'::jsonb),
  timestamptz '2026-09-27 08:00:00+00'
FROM (VALUES (923101, 'Explain validation'), (923102, 'Keep changes focused'),
  (923103, 'E2E_UNPOSTED_PROPOSAL_PRACTICE')) AS d(id, name)
ON CONFLICT (id) DO NOTHING;

-- !4's history: an event withheld for want of a model, and two reviews that never run.
INSERT INTO item_event (id, workspace_id, item_id, name, item_version, occurred_at, found_by)
VALUES
  ('6f1c2a90-2b7e-4c1d-9a8f-0e1d2c3b4a59', 20, 920110, 'gitlab.merge_request.opened',
   pg_temp.pull_request_version(4, 'Add the login screen'), now() - interval '30 minutes', 'WEBHOOK'),
  ('6f1c2a90-2b7e-4c1d-9a8f-0e1d2c3b4a61', 20, 920110, 'gitlab.merge_request.ready',
   pg_temp.pull_request_version(4, 'Add the login screen'), now() - interval '2 hours', 'WEBHOOK')
ON CONFLICT (id) DO NOTHING;
-- Without its decision the server would treat each event as missed and review it again.
INSERT INTO review_occasion (id, event_id, workspace_id, item_id, name, item_version, occurred_at, state, reason, decided_at)
SELECT e.id, e.id, e.workspace_id, e.item_id, e.name, e.item_version, e.occurred_at, d.state, d.reason, e.occurred_at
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

-- Recorded on-work comment scenarios, confined to this disposable fixture origin. These rows simulate
-- provider outcomes; no model ran, nothing was posted and no send exists. One completed review per
-- work, for the reader of that work: `e2e` on !4 and `e2e-dev` on !6. Feedback k has id
-- 8f1e2026-000N-4b00-8000-00000000000k, where N is the work's number:
--   1  posted summary copy (note N001) and a separate line-note copy, README.md:12 (note N002);
--   2  a second feedback whose summary copy is the same provider comment (note N001);
--   3  a partially failed package: only its README.md:18 line note (note N003) was posted. It rests on
--      no check, so no practice is named for it; the failed copy keeps its private path and body;
--   4  another account's feedback, with convincing provider refs;
--   5  practice-page feedback and 6 conversation feedback, both with convincing refs;
--   7  failed feedback with no posted copy;
--   8  replaced feedback (feedback 1 replaces it), with a convincing ref.
-- So the reader has exactly three provider comments. The three checks are about the reader: check 1 is
-- not met with one cited problem, checks 2 and 3 are met. Feedback 1 rests on check 1 and feedback 2 on
-- check 2. Comment URLs are fixture anchors, never addresses of real external comments.
DO $$
DECLARE
  target record;
  f record;
  reader bigint;
  other bigint;
  this_review uuid;
  this_feedback uuid;
  this_check uuid;
  version text;
  page_url text;
  note_base bigint;
  this_problem uuid;
  cited_line text := 'Synthetic line';
  fixture_time timestamptz := '2026-09-27 08:00:00+00';
BEGIN
  SELECT id INTO other FROM account WHERE id = 920002;
  FOR target IN SELECT * FROM (VALUES (4, 920110, 'Add the login screen', 'e2e@dev.invalid'),
      (6, 920113, 'Tidy the README', 'e2e-dev@dev.invalid')) AS targets(number, item_id, title, email) LOOP
    SELECT id INTO reader FROM account WHERE primary_email = target.email;
    this_review := format('8f1e2026-%s-4a00-8000-000000000001', lpad(target.number::text, 4, '0'))::uuid;
    version := pg_temp.pull_request_version(target.number, target.title);
    page_url := format('https://gitlab.example.test/ext/demo/-/merge_requests/%s', target.number);
    note_base := 920000 + target.number * 1000;

    INSERT INTO review (id, workspace_id, item_id, item_kind, item_version, base_version, origin, requested_by_id, status,
      ordered_at, created_at, admitted_at, completed_at, version_kind, audience)
    VALUES (this_review, 20, target.item_id, 'gitlab.merge_request', version, pg_temp.object_id('e2e0', target.number), 'REQUEST', reader,
      'COMPLETE', fixture_time, fixture_time, fixture_time, fixture_time + interval '1 minute', 'ITEM_REVISION', 'PERSONAL')
    ON CONFLICT (id) DO NOTHING;
    FOR f IN SELECT * FROM (VALUES (1, 'NOT_MET'), (2, 'MET'), (3, 'MET')) AS checks(ordinal, outcome) LOOP
      this_check := format('8f1e2026-%s-4d00-8000-%s', lpad(target.number::text, 4, '0'),
        lpad(f.ordinal::text, 12, '0'))::uuid;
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

    -- Feedback 8 first: feedback 1 replaces it.
    FOR f IN SELECT * FROM (VALUES
      (8, 'ON_WORK', 'REPLACED', false, 'E2E_REPLACED_SUMMARY_BODY'),
      (1, 'ON_WORK', 'DELIVERED', false, 'E2E_POSTED_SUMMARY_BODY'),
      (2, 'ON_WORK', 'DELIVERED', false, 'E2E_SHARED_SUMMARY_BODY'),
      (3, 'ON_WORK', 'DELIVERED', false, 'E2E_PARTIAL_PACKAGE_BODY'),
      (4, 'ON_WORK', 'DELIVERED', true, 'E2E_OTHER_ACCOUNT_BODY'),
      (5, 'PRACTICE_PAGE', 'DELIVERED', false, 'E2E_PRIVATE_PRACTICE_PAGE_BODY'),
      (6, 'CONVERSATION', 'DELIVERED', false, 'E2E_PRIVATE_CONVERSATION_BODY'),
      (7, 'ON_WORK', 'FAILED', false, 'E2E_UNPOSTED_FAILED_BODY')
    ) AS feedback(ordinal, destination, state, other_account, body) LOOP
      this_feedback := format('8f1e2026-%s-4b00-8000-%s', lpad(target.number::text, 4, '0'),
        lpad(f.ordinal::text, 12, '0'))::uuid;
      INSERT INTO feedback (id, workspace_id, review_id, item_id, item_kind, item_tool, person_account_id, destination, state, body,
        replaces_id, created_at, delivered_at)
      VALUES (this_feedback, 20, this_review,
        CASE WHEN f.destination = 'PRACTICE_PAGE' THEN NULL ELSE target.item_id END,
        CASE WHEN f.destination <> 'PRACTICE_PAGE' THEN 'gitlab.merge_request' END,
        CASE WHEN f.destination <> 'PRACTICE_PAGE' THEN 'GITLAB' END,
        CASE WHEN f.other_account THEN other ELSE reader END, f.destination, f.state,
        f.body || '_MR' || target.number,
        CASE WHEN f.ordinal = 1 THEN format('8f1e2026-%s-4b00-8000-000000000008',
          lpad(target.number::text, 4, '0'))::uuid END,
        fixture_time + f.ordinal * interval '1 minute',
        CASE WHEN f.state = 'FAILED' THEN NULL ELSE fixture_time + f.ordinal * interval '1 minute' END)
      ON CONFLICT (id) DO NOTHING;
      IF f.ordinal IN (1, 2) THEN
        INSERT INTO text_source (id, workspace_id, feedback_id, check_id, person_account_id, ordinal)
        VALUES (format('8f1e2026-%s-4f00-8000-%s', lpad(target.number::text, 4, '0'),
            lpad(f.ordinal::text, 12, '0'))::uuid, 20, this_feedback,
          format('8f1e2026-%s-4d00-8000-%s', lpad(target.number::text, 4, '0'),
            lpad(f.ordinal::text, 12, '0'))::uuid, reader, 0)
        ON CONFLICT DO NOTHING;
      END IF;
    END LOOP;

    -- Copy p of feedback k has id 8f1e2026-000N-4c0p-8000-00000000000k.
    WITH sample (id, workspace_id, feedback_id, kind, position, body, path, start_line, end_line, side,
      state, last_error, external_ref, external_url, created_at, posted_at) AS (
    SELECT format('8f1e2026-%s-4c0%s-8000-%s', lpad(target.number::text, 4, '0'), c.position,
        lpad(c.ordinal::text, 12, '0'))::uuid, 20,
      format('8f1e2026-%s-4b00-8000-%s', lpad(target.number::text, 4, '0'), lpad(c.ordinal::text, 12, '0'))::uuid,
      c.kind, c.position, c.body, c.path, c.line, c.line, CASE WHEN c.path IS NULL THEN NULL ELSE 'NEW' END, c.state,
      CASE WHEN c.state = 'FAILED' THEN 'Synthetic provider refusal.' END,
      CASE WHEN c.note IS NULL THEN NULL ELSE 'gid://gitlab/Note/' || (note_base + c.note) END,
      CASE WHEN c.note IS NULL THEN NULL ELSE page_url || '#note_' || (note_base + c.note) END,
      fixture_time + c.ordinal * interval '1 minute',
      CASE WHEN c.state = 'POSTED' THEN fixture_time + c.ordinal * interval '1 minute' END
    FROM (VALUES
      (1, 0, 'SUMMARY', NULL, NULL, NULL::integer, 'POSTED', 1),
      (1, 1, 'LINE_NOTE', 'E2E_POSTED_LINE_NOTE_BODY', 'README.md', 12, 'POSTED', 2),
      (2, 0, 'SUMMARY', NULL, NULL, NULL, 'POSTED', 1),
      (3, 0, 'LINE_NOTE', 'E2E_PARTIAL_LINE_NOTE_BODY', 'README.md', 18, 'POSTED', 3),
      (3, 1, 'LINE_NOTE', 'E2E_UNPOSTED_PRIVATE_COPY_BODY', 'E2E_UNPOSTED_PRIVATE_PATH.md', 99, 'FAILED', NULL),
      (4, 0, 'SUMMARY', NULL, NULL, NULL, 'POSTED', 4),
      (5, 0, 'SUMMARY', NULL, NULL, NULL, 'POSTED', 5),
      (6, 0, 'CHAT_TURN', 'E2E_PRIVATE_CONVERSATION_TURN_BODY', NULL, NULL, 'POSTED', 6),
      (7, 0, 'SUMMARY', NULL, NULL, NULL, 'FAILED', NULL),
      (8, 0, 'SUMMARY', NULL, NULL, NULL, 'POSTED', 8)
    ) AS c(ordinal, position, kind, body, path, line, state, note)
    ), stored AS (
      INSERT INTO feedback_copy (id, workspace_id, feedback_id, kind, position, body, path, start_line, end_line, side,
        chat_state, created_at, chat_posted_at)
      SELECT id, workspace_id, feedback_id, kind, position, body, path, start_line, end_line, side,
        CASE WHEN kind = 'CHAT_TURN' THEN state END, created_at, CASE WHEN kind = 'CHAT_TURN' THEN posted_at END
      FROM sample ON CONFLICT (id) DO NOTHING RETURNING id
    )
    INSERT INTO comment_placement (copy_id, workspace_id, owner_id, wanted, seen, state, last_error, external_ref,
      external_url, posted_at)
    SELECT id, workspace_id, feedback_id, 'PRESENT', CASE WHEN state = 'POSTED' THEN 'PRESENT' ELSE 'NOTHING' END,
      state, last_error, external_ref, external_url, posted_at
    FROM sample JOIN stored USING (id) WHERE kind <> 'CHAT_TURN';
  END LOOP;
END $$;

SELECT setval(pg_get_serial_sequence('workspace', 'id'), GREATEST(21, (SELECT max(id) FROM workspace)), true);
SELECT setval(pg_get_serial_sequence('account', 'id'), (SELECT max(id) FROM account), true);
SELECT setval(pg_get_serial_sequence('identity', 'id'), (SELECT max(id) FROM identity), true);
SELECT setval(pg_get_serial_sequence('item', 'id'), (SELECT max(id) FROM item), true);
SELECT setval(pg_get_serial_sequence('practice', 'id'), (SELECT max(id) FROM practice), true);
SELECT setval(pg_get_serial_sequence('practice_version', 'id'), (SELECT max(id) FROM practice_version), true);

COMMIT;
