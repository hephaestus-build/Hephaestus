-- Feedback of the previous release with approvals and rejections from Approve first. Feedback 1 and 2 were rejected last
-- but have another state, which only a change by hand can leave: 1 waits for the end of a mark, 2 is private and ready.
-- Feedback 3 was approved after its rejection. 4 has the state of its rejection. 5 was approved, sent, withdrawn and
-- restored, and its withdrawal stores a digest. 6 was sent before its rejection. The checks of 2 have the mark of its
-- approval, and the checks of 4 have the mark of a refused approval, which stored no decision. The feedback names a
-- person whom this seed does not write, so the seed writes it with the foreign keys off. A release that has the change
-- set stores the converted rows itself.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (979600, 'approvals-979600', 'Approvals', 'approvals-979600', 'ORG', 'ACTIVE');
SET session_replication_role = replica;
INSERT INTO item (id, workspace_id, kind, source_id) VALUES (979600, 979600, 'test.item', 979600);
INSERT INTO review
SELECT written.* FROM jsonb_populate_record(NULL::review, jsonb_build_object(
    'id', '00000000-0000-0000-0000-000000979699', 'workspace_id', 979600, 'item_id', 979600, 'item_kind', 'test.item',
    'kind', 'ITEM', 'origin', 'EVENT', 'status', 'COMPLETE', 'ordered_at', now(), 'created_at', now(), 'completed_at', now(),
    'rollout_revision', 0, 'checks', '{}'::jsonb, 'cancel_requested', false,
    'version_kind', 'ITEM_REVISION', 'audience', 'PERSONAL')) written;
DO $$
DECLARE
    converted boolean := EXISTS (SELECT FROM databasechangelog WHERE id = '1798075082000-1');
    has_kind boolean := EXISTS (SELECT FROM information_schema.columns
                                WHERE table_schema='public' AND table_name='feedback' AND column_name='item_kind');
    has_audience boolean := EXISTS (SELECT FROM information_schema.columns
                                WHERE table_schema='public' AND table_name='feedback' AND column_name='audience');
BEGIN
    EXECUTE format($seed$
    INSERT INTO feedback (id, workspace_id, review_id, item_id, person_account_id, destination, state, stop_reason,
                          delivered_at, checks%s)
    SELECT ('00000000-0000-0000-0000-00000097960' || n)::uuid, 979600, '00000000-0000-0000-0000-000000979699',
           979600, 979600, destination, CASE WHEN $1 AND n IN (1, 2) THEN 'REJECTED' ELSE state END,
           CASE WHEN $1 AND n IN (1, 2) THEN NULL ELSE stop_reason END, delivered_at::timestamptz,
           CASE WHEN n = 2 THEN '{"APPROVED": {"checks": [], "evaluatedAt": "2026-10-03T00:21:59Z"}}'::jsonb
                WHEN NOT $1 AND n = 4 THEN
                    '{"APPROVED": {"checks": [{"stage": "APPROVED", "allowed": false}],
                                   "evaluatedAt": "2026-10-03T00:25:59Z"}}'::jsonb
                WHEN $1 AND n = 3 THEN
                    '{"APPROVED": {"checks": [], "evaluatedAt": "2026-10-03T00:25:00.000000Z"}}'::jsonb
                WHEN $1 AND n = 5 THEN
                    '{"APPROVED": {"checks": [], "evaluatedAt": "2026-10-03T00:27:00.000000Z"}}'::jsonb
                ELSE '{}'::jsonb END%s
    FROM (VALUES (1, 'ON_WORK', 'WITHHELD', 'RESULT_MARKED_INCORRECT', NULL),
                 (2, 'PRACTICE_PAGE', 'READY', NULL, NULL),
                 (3, 'ON_WORK', 'WITHHELD', 'RESULT_MARKED_INCORRECT', NULL),
                 (4, 'ON_WORK', 'REJECTED', NULL, NULL),
                 (5, 'PRACTICE_PAGE', 'DELIVERED', NULL, '2026-10-02T00:00:00Z'),
                 (6, 'ON_WORK', 'WITHHELD', 'RESULT_MARKED_INCORRECT', NULL))
         AS seeded (n, destination, state, stop_reason, delivered_at)
    $seed$, CASE WHEN has_kind THEN ', item_kind' ELSE '' END
            || CASE WHEN has_audience THEN ', audience, reviewed_item_id' ELSE '' END,
            CASE WHEN has_kind THEN ', ''test.item''' ELSE '' END
            || CASE WHEN has_audience THEN ', ''OPEN'', 979600' ELSE '' END) USING converted;
    IF to_regclass('comment_placement') IS NULL THEN
    INSERT INTO feedback_copy (id, workspace_id, feedback_id, kind, position, state, stop_reason, write_key,
                               write_started_at, external_ref, posted_at)
    VALUES ('00000000-0000-0000-0000-000000979616', 979600, '00000000-0000-0000-0000-000000979606', 'SUMMARY', 0,
            'RETRACTED', 'RESULT_MARKED_INCORRECT', '00000000-0000-0000-0000-000000979616', '2026-10-02T00:00:00Z',
            'provider:979616', '2026-10-02T00:00:00Z');
    ELSE
    INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,stop_reason)
    VALUES ('00000000-0000-0000-0000-000000979616',979600,'00000000-0000-0000-0000-000000979606','SUMMARY',0,'RESULT_MARKED_INCORRECT');
    INSERT INTO comment_placement (copy_id, workspace_id, owner_id, wanted, seen, state, stop_reason, write_key,
                               write_started_at, external_ref, posted_at)
    VALUES ('00000000-0000-0000-0000-000000979616', 979600, '00000000-0000-0000-0000-000000979606', 'GONE', 'GONE',
            'RETRACTED', NULL, '00000000-0000-0000-0000-000000979616', '2026-10-02T00:00:00Z',
            'provider:979616', '2026-10-02T00:00:00Z');
    END IF;
    INSERT INTO feedback_decision (id, workspace_id, feedback_id, action, note, content_digest, decided_at)
    SELECT ('00000000-0000-0000-0000-0000009796' || id)::uuid, 979600,
           ('00000000-0000-0000-0000-00000097960' || feedback)::uuid, action, action || ' note', digest,
           '2026-10-03T00:00:00Z'::timestamptz + id * interval '1 minute'
    FROM (VALUES (21, 1, 'REJECT', repeat('a', 64)),
                 (22, 2, 'APPROVE', repeat('a', 64)),
                 (23, 2, 'REJECT', repeat('a', 64)),
                 (24, 3, 'REJECT', repeat('a', 64)),
                 (25, 3, 'APPROVE', repeat('a', 64)),
                 (26, 4, 'REJECT', repeat('a', 64)),
                 (27, 5, 'APPROVE', repeat('a', 64)),
                 (28, 5, 'WITHDRAW', repeat('b', 64)),
                 (29, 5, 'RESTORE', NULL),
                 (30, 6, 'REJECT', repeat('a', 64)))
         AS seeded (id, feedback, action, digest)
    WHERE NOT converted OR action IN ('WITHDRAW', 'RESTORE');
END
$$;
RESET session_replication_role;
