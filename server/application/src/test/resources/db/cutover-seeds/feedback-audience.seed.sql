-- Feedback 1 is of an open review, 2 of a team's review and 3 of a member's private board. Feedback 4 and 5 are of the
-- open review. 4 rests on a result of the team's review and 5 on one of the board's review. The database refuses both
-- today, so the seed writes with the triggers off.
-- A release that has the change set stores the audience itself. A release without the audience TEAM has already deleted
-- the reviews of teams and private boards, so it gets neither.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (985300, 'feedback-audience', 'Audience', 'feedback-audience', 'ORG', 'ACTIVE');
CREATE TEMP TABLE release ON COMMIT PRESERVE ROWS AS
SELECT EXISTS (SELECT FROM information_schema.columns
    WHERE table_schema = 'public' AND table_name = 'review' AND column_name = 'audience_team_id') AS teams;
SET session_replication_role = replica;
INSERT INTO item (id, workspace_id, kind, source_id)
SELECT 985300 + n, 985300, CASE n WHEN 3 THEN 'design.board' ELSE 'test.item' END, 985300 + n
FROM release, generate_series(1, CASE WHEN teams THEN 3 ELSE 2 END) n;
INSERT INTO review
SELECT written.* FROM (VALUES (1, 'ITEM_REVISION', 'PERSONAL', NULL),
                              (2, 'SUBMITTED_VERSION', 'TEAM', '00000000-0000-0000-0000-000000985390'),
                              (3, 'SUBMITTED_VERSION', 'PERSONAL', NULL)) seeded (n, version_kind, audience, team)
    JOIN release ON teams OR seeded.version_kind <> 'SUBMITTED_VERSION',
    jsonb_populate_record(NULL::review, jsonb_build_object(
        'id', '00000000-0000-0000-0000-00000098531' || n, 'workspace_id', 985300, 'item_id', 985300 + n,
        'item_kind', CASE n WHEN 3 THEN 'design.board' ELSE 'test.item' END, 'kind', 'ITEM', 'origin', 'EVENT',
        'status', 'COMPLETE', 'ordered_at', now(), 'created_at', now(), 'completed_at', now(), 'rollout_revision', 0, 'checks', '{}'::jsonb,
        'cancel_requested', false, 'version_kind', version_kind, 'audience', audience, 'audience_team_id', team)) written;
INSERT INTO result
SELECT written.* FROM generate_series(2, 3) n JOIN release ON teams, jsonb_populate_record(NULL::result, jsonb_build_object(
    'id', '00000000-0000-0000-0000-00000098532' || n, 'workspace_id', 985300,
    'review_id', '00000000-0000-0000-0000-00000098531' || n, 'practice_id', 985300, 'item_id', 985300 + n,
    'item_kind', CASE n WHEN 3 THEN 'design.board' ELSE 'test.item' END, 'person_account_id', 985300,
    'about_account_id', 985300, 'about_role', 'AUTHOR', 'outcome', 'MET', 'evidence_version', 0, 'recorded_at', now())) written;
INSERT INTO feedback
SELECT written.* FROM (VALUES (1, 1, 'OPEN', NULL),
                              (2, 2, 'TEAM', '00000000-0000-0000-0000-000000985390'),
                              (3, 3, 'PRIVATE', NULL),
                              (4, 1, 'PRIVATE', NULL),
                              (5, 1, 'PRIVATE', NULL)) seeded (n, review, audience, team)
    JOIN release ON teams OR seeded.review = 1,
    jsonb_populate_record(NULL::feedback, jsonb_build_object(
        'id', '00000000-0000-0000-0000-00000098533' || n, 'workspace_id', 985300,
        'review_id', '00000000-0000-0000-0000-00000098531' || review, 'person_account_id', 985300,
        'destination', 'PRACTICE_PAGE', 'state', 'READY', 'body', 'Seeded', 'checks', '{}'::jsonb,
        'composition', '{}'::jsonb, 'created_at', now(), 'copied_identities_recorded', false,
        'audience', audience, 'audience_team_id', team, 'reviewed_item_id', 985300 + review)) written;
DO $$
DECLARE
    has_facts boolean := EXISTS (SELECT FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'text_source' AND column_name = 'review_audience');
BEGIN
    EXECUTE format('INSERT INTO %I (id, workspace_id, feedback_id, result_id, person_account_id, ordinal %s)
        SELECT gen_random_uuid(), 985300, CAST(''00000000-0000-0000-0000-00000098533'' || n + 2 AS uuid), s.id, 985300, 0 %s
        FROM generate_series(2, 3) n
        JOIN result s ON s.id = CAST(''00000000-0000-0000-0000-00000098532'' || n AS uuid)
        JOIN review r ON r.id = s.review_id',
        CASE WHEN to_regclass('public.text_source') IS NULL THEN 'feedback_basis' ELSE 'text_source' END,
        CASE WHEN has_facts THEN ', practice_id, review_id, review_audience' END,
        CASE WHEN has_facts THEN ', s.practice_id, s.review_id, r.audience' END);
END $$;
RESET session_replication_role;
