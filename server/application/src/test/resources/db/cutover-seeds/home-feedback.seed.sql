-- One delivered comment, one unread private card, and one delivered private card with three response acts.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (990100, 'home-feedback', 'Home feedback', 'home-feedback', 'ORG', 'ACTIVE');
SET session_replication_role = replica;
INSERT INTO item (id, workspace_id, kind, source_id) VALUES (990111, 990100, 'test.item', 990111);
INSERT INTO review
SELECT written.* FROM jsonb_populate_record(NULL::review, jsonb_build_object(
    'id', '00000000-0000-0000-0000-000000990110', 'workspace_id', 990100, 'item_id', 990111,
    'item_kind', 'test.item', 'kind', 'ITEM', 'origin', 'EVENT', 'status', 'COMPLETE',
    'ordered_at', now(), 'created_at', now(), 'completed_at', now(), 'rollout_revision', 0,
    'checks', '{}'::jsonb, 'cancel_requested', false, 'version_kind', 'ITEM_REVISION', 'audience', 'PERSONAL')) written;
INSERT INTO feedback
SELECT written.* FROM (VALUES (1, 'ON_WORK', 'DELIVERED', 'Feedback on the work'),
             (2, 'PRACTICE_PAGE', 'READY', 'Unread private feedback'),
             (3, 'PRACTICE_PAGE', 'DELIVERED', 'Private feedback with an answer'))
    AS seeded (n, destination, state, words),
    jsonb_populate_record(NULL::feedback, jsonb_build_object(
        'id', '00000000-0000-0000-0000-00000099010' || n, 'workspace_id', 990100,
        'review_id', '00000000-0000-0000-0000-000000990110', 'person_account_id', 990103,
        'destination', destination, 'state', state, 'body', words, 'created_at', now(), 'checks', '{}'::jsonb,
        'composition', '{}'::jsonb, 'copied_identities_recorded', false,
        'delivered_at', CASE WHEN state = 'DELIVERED' THEN TIMESTAMPTZ '2026-10-19 13:00:00Z' END,
        'audience', 'OPEN', 'item_id', CASE WHEN destination = 'ON_WORK' THEN 990111 END,
        'item_kind', CASE WHEN destination = 'ON_WORK' THEN 'test.item' END,
        'reviewed_item_id', 990111)) written;

DO $$
DECLARE
    copy uuid := '00000000-0000-0000-0000-000000990140';
    piece uuid := '00000000-0000-0000-0000-000000990101';
    posted timestamptz := TIMESTAMPTZ '2026-10-19 13:00:00Z';
BEGIN
    IF to_regclass('public.comment_placement') IS NULL THEN
        INSERT INTO feedback_copy (id, workspace_id, feedback_id, kind, position, state, write_started_at,
                                   posted_at, external_ref, write_key)
        VALUES (copy, 990100, piece, 'SUMMARY', 0, 'POSTED', posted, posted, 'provider:990140', 'key:990140');
    ELSE
        INSERT INTO feedback_copy (id, workspace_id, feedback_id, kind, position)
        VALUES (copy, 990100, piece, 'SUMMARY', 0);
        INSERT INTO comment_placement (copy_id, workspace_id, owner_id, wanted, seen, state, write_started_at,
                                       posted_at, external_ref, write_key)
        VALUES (copy, 990100, piece, 'PRESENT', 'PRESENT', 'POSTED', posted, posted, 'provider:990140', 'key:990140');
    END IF;
END
$$;

INSERT INTO feedback_response (id, workspace_id, feedback_id, resolution, usefulness, comment, created_at)
SELECT ('00000000-0000-0000-0000-00000099012' || n)::uuid, 990100,
       '00000000-0000-0000-0000-000000990103', resolution, usefulness, note,
       TIMESTAMPTZ '2026-10-19 14:00:00Z' + n * INTERVAL '1 minute'
FROM (VALUES (1, 'ADDRESSED', NULL, 'I added the test'),
             (2, 'ADDRESSED', 'HELPFUL', 'I added the test'),
             (3, 'DISAGREE', 'HELPFUL', 'The existing test covers it')) AS acts (n, resolution, usefulness, note);

DO $$
BEGIN
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'feedback' AND column_name = 'seen_at') THEN
        UPDATE feedback SET seen_at = delivered_at WHERE workspace_id = 990100 AND delivered_at IS NOT NULL;
        UPDATE feedback_response SET
            answer_id = CASE WHEN resolution = 'ADDRESSED' THEN '00000000-0000-0000-0000-000000990121'::uuid ELSE id END,
            answered_at = CASE WHEN resolution = 'ADDRESSED' THEN TIMESTAMPTZ '2026-10-19 14:01:00Z' ELSE created_at END,
            rated_at = CASE WHEN usefulness IS NOT NULL THEN TIMESTAMPTZ '2026-10-19 14:02:00Z' END
        WHERE workspace_id = 990100;
    END IF;
    IF to_regclass('public.mentoring_plan') IS NOT NULL THEN
        INSERT INTO mentoring_plan (id, workspace_id, draft, revision, audience, published_version, created_at, updated_at)
        VALUES ('00000000-0000-0000-0000-000000990130', 990100, '{"name":"Keep the plan"}', 1,
                'WORKSPACE', 1, TIMESTAMPTZ '2026-10-19 00:00:00Z', TIMESTAMPTZ '2026-10-19 00:00:00Z');
        INSERT INTO mentoring_plan_version (plan_id, number, workspace_id, document, published_at)
        VALUES ('00000000-0000-0000-0000-000000990130', 1, 990100, '{"name":"Keep the plan"}',
                TIMESTAMPTZ '2026-10-19 00:00:00Z');
    END IF;
END
$$;
RESET session_replication_role;
