-- Invented results on the schema after the chain. One item, one practice, three reviews one after the other, and one
-- result of migrated history. The block skips the triggers and keys, which need the whole admission of a review.
SET session_replication_role = replica;
INSERT INTO membership (workspace_id, account_id) VALUES (9801, 9812) ON CONFLICT DO NOTHING;
-- No connection reads this item, so it is ended, as the change for connections left it.
INSERT INTO item (id, workspace_id, kind, source_id, removed_at) VALUES (9871, 9801, 'scm.pull_request', 71, now());
INSERT INTO practice (id, workspace_id, slug, kind, current_version_id) VALUES (9851, 9801, 'invented', 'scm.pull_request', 9861);
INSERT INTO practice_version (id, workspace_id, practice_id, number, definition, meaning_key) VALUES (9861, 9801, 9851, 1, '{"about":"AUTHOR","criteria":"Invented."}', 9861),
    (9862, 9801, 9851, 2, '{"criteria":"Nobody recorded a role."}', 9862);
INSERT INTO review (id, workspace_id, item_id, item_kind, origin, audience, version_kind, status, ordered_at, completed_at)
SELECT ('00000000-0000-4000-8000-0000000097e' || n)::uuid, 9801, 9871, 'scm.pull_request', 'EVENT', 'OPERATIONAL', 'ITEM_REVISION', 'COMPLETE',
    timestamptz '2026-12-10T10:00:00Z' + n * interval '1 day', timestamptz '2026-12-10T10:01:00Z' + n * interval '1 day' FROM generate_series(1, 5) n;
-- A trial keeps its answers in its report: one about nobody, and three whose role comes from the review, from the
-- practice version and from nowhere. What is beside them stays as it is.
INSERT INTO review (id, workspace_id, item_id, item_kind, kind, origin, audience, version_kind, status, ordered_at, completed_at, report)
VALUES ('00000000-0000-4000-8000-0000000097e7', 9801, 9871, 'scm.pull_request', 'TRIAL', 'TRIAL', 'OPERATIONAL', 'ITEM_REVISION', 'COMPLETE',
    '2026-12-21T10:00:00Z', '2026-12-21T10:01:00Z', '{"note": "Beside.", "candidates": [
        {"practiceId": 9851, "itemVersion": "r1", "developerId": 9812, "outcome": "MET"},
        {"practiceId": 9851, "itemVersion": "r2", "developerId": null, "outcome": "NOT_MET"},
        {"practiceId": 9852, "practiceVersionId": 9861, "itemVersion": "r3", "developerId": 9812, "outcome": "MET"},
        {"practiceId": 9852, "practiceVersionId": 9862, "itemVersion": "r4", "developerId": 9812, "outcome": "MET"}]}');
-- A review without a result yet: the first one that is stored after the conversion.
INSERT INTO review (id, workspace_id, item_id, item_kind, item_version, origin, audience, version_kind, status, ordered_at)
VALUES ('00000000-0000-4000-8000-0000000097e6', 9801, 9871, 'scm.pull_request', 'r9', 'EVENT', 'OPERATIONAL', 'ITEM_REVISION', 'RUNNING', '2026-12-20T10:00:00Z');
INSERT INTO review_item (workspace_id, review_id, practice_id, item_id, item_version, item_kind)
VALUES (9801, '00000000-0000-4000-8000-0000000097e6', 9851, 9871, 'r9', 'scm.pull_request');
INSERT INTO review_practice (review_id, practice_id, workspace_id, status, about, practice_version_id, level)
SELECT ('00000000-0000-4000-8000-0000000097e' || n)::uuid, 9851, 9801, 'DONE', 'AUTHOR', 9861, 'ITEM' FROM unnest(ARRAY[1, 2, 3, 6, 7]) n;
-- A merge of 9812 into 9811 moves two rows, and one of them is there already.
INSERT INTO review_person (workspace_id, review_id, account_id, role) VALUES
    (9801, '00000000-0000-4000-8000-0000000097e1', 9812, 'AUTHOR'), (9801, '00000000-0000-4000-8000-0000000097e2', 9812, 'AUTHOR'),
    (9801, '00000000-0000-4000-8000-0000000097e2', 9811, 'AUTHOR');

-- One quote, as the last release stored it. The second form has no verification, so its digest comes from the words.
CREATE FUNCTION pg_temp.quoted(words text, verified boolean) RETURNS jsonb LANGUAGE sql AS $$
    SELECT jsonb_build_object('sourceKind', 'scm.pull-request.core', 'sourcePath', 'pull_request.json', 'quote', words,
        'commit', 'abc', 'startLine', 1, 'endLine', 2, 'call', 'call-1') || CASE WHEN verified THEN jsonb_build_object('verification',
        jsonb_build_object('quoteSha256', encode(sha256(convert_to(words, 'UTF8')), 'hex'), 'itemSha256', repeat('a', 64))) ELSE '{}' END $$;
INSERT INTO result (id, workspace_id, review_id, practice_id, practice_version_id, item_id, item_version, person_account_id, outcome, summary,
    explanation, evidence, example, evidence_version, recorded_at, source_kinds, item_kind, ended_at, end_reason) VALUES
    ('00000000-0000-4000-8000-0000000097a1', 9801, '00000000-0000-4000-8000-0000000097e1', 9851, 9861, 9871, 'r1', 9812, 'NOT_MET', 'Two problems.', 'First look.',
     jsonb_build_object('citations', jsonb_build_array(pg_temp.quoted('one', true)), 'openQuestions',
        jsonb_build_array(jsonb_build_object('openQuestion', 'Why?', 'wouldSettleIt', 'A test.', 'citation', pg_temp.quoted('two', true)))),
     jsonb_build_object('note', 'Like this.', 'citation', pg_temp.quoted('three', false)), 1, '2026-12-11T10:01:00Z', '{scm.pull-request.core}', 'scm.pull_request', '2026-12-12T10:01:00Z', 'REPLACED'),
    ('00000000-0000-4000-8000-0000000097a2', 9801, '00000000-0000-4000-8000-0000000097e2', 9851, 9861, 9871, 'r2', 9812, 'NOT_MET', 'Both stand.', 'Second look.',
     '{"citations": []}', NULL, 1, '2026-12-12T10:01:00Z', '{scm.pull-request.core}', 'scm.pull_request', '2026-12-13T10:01:00Z', 'REPLACED'),
    ('00000000-0000-4000-8000-0000000097a3', 9801, '00000000-0000-4000-8000-0000000097e3', 9851, 9861, 9871, 'r3', 9812, 'MET', 'Repaired.', 'Third look.',
     '{"citations": []}', NULL, 1, '2026-12-13T10:01:00Z', '{scm.pull-request.core}', 'scm.pull_request', NULL, NULL),
    ('00000000-0000-4000-8000-0000000097a4', 9801, '00000000-0000-4000-8000-0000000097e4', 9851, NULL, 9871, NULL, NULL, 'NOT_MET', 'Erased text', NULL,
     NULL, NULL, 0, '2026-12-01T10:01:00Z', '{}', 'scm.pull_request', NULL, NULL),
    ('00000000-0000-4000-8000-0000000097a5', 9801, '00000000-0000-4000-8000-0000000097e5', 9851, 9862, 9871, 'r0', 9812, 'MET', NULL, NULL,
     '{"citations": []}', NULL, 1, '2026-12-05T10:01:00Z', '{scm.pull-request.core}', 'scm.pull_request', '2026-12-11T10:01:00Z', 'REPLACED');
-- b1 and b3 have one identity. b2 and b4 differ in it, and the last release found that b4 is b2 in other words.
INSERT INTO problem (id, workspace_id, result_id, position, severity, summary, explanation, citations, identity) VALUES
    ('00000000-0000-4000-8000-0000000097b1', 9801, '00000000-0000-4000-8000-0000000097a1', 0, 'MAJOR', 'No test.', 'It has none.', jsonb_build_array(pg_temp.quoted('four', true)), 'no-test'),
    ('00000000-0000-4000-8000-0000000097b2', 9801, '00000000-0000-4000-8000-0000000097a1', 1, 'MINOR', 'Long name.', 'It is long.', jsonb_build_array(pg_temp.quoted('five', true)), 'long-name'),
    ('00000000-0000-4000-8000-0000000097b3', 9801, '00000000-0000-4000-8000-0000000097a2', 0, 'MAJOR', 'Still no test.', 'None yet.', jsonb_build_array(pg_temp.quoted('six', true)), 'no-test'),
    ('00000000-0000-4000-8000-0000000097b4', 9801, '00000000-0000-4000-8000-0000000097a2', 1, 'MINOR', 'The name is long.', 'Still long.', jsonb_build_array(pg_temp.quoted('seven', false)), 'name-is-long'),
    ('00000000-0000-4000-8000-0000000097b5', 9801, '00000000-0000-4000-8000-0000000097a4', 0, 'MINOR', 'Erased text', '', '[]', NULL),
    ('00000000-0000-4000-8000-0000000097b6', 9801, '00000000-0000-4000-8000-0000000097a4', 1, 'MINOR', 'An old problem.', 'Its old words.', '[]', NULL);
INSERT INTO problem_lineage (id, workspace_id, result_id, prior_result_id, problem_id, prior_problem_id, comparison, recorded_at) VALUES
    ('00000000-0000-4000-8000-0000000097c1', 9801, '00000000-0000-4000-8000-0000000097a2', '00000000-0000-4000-8000-0000000097a1', '00000000-0000-4000-8000-0000000097b3', '00000000-0000-4000-8000-0000000097b1', 'UNCHANGED', '2026-12-12T10:01:00Z'),
    ('00000000-0000-4000-8000-0000000097c2', 9801, '00000000-0000-4000-8000-0000000097a2', '00000000-0000-4000-8000-0000000097a1', '00000000-0000-4000-8000-0000000097b4', '00000000-0000-4000-8000-0000000097b2', 'UPDATED', '2026-12-12T10:01:00Z'),
    ('00000000-0000-4000-8000-0000000097c3', 9801, '00000000-0000-4000-8000-0000000097a3', '00000000-0000-4000-8000-0000000097a2', NULL, '00000000-0000-4000-8000-0000000097b3', 'ABSENT', '2026-12-13T10:01:00Z'),
    ('00000000-0000-4000-8000-0000000097c4', 9801, '00000000-0000-4000-8000-0000000097a3', '00000000-0000-4000-8000-0000000097a2', NULL, '00000000-0000-4000-8000-0000000097b4', 'ABSENT', '2026-12-13T10:01:00Z');
INSERT INTO feedback (id, workspace_id, review_id, person_account_id, destination, state, audience, reviewed_item_id, item_id, item_kind, delivered_at) VALUES
    ('00000000-0000-4000-8000-0000000097d1', 9801, '00000000-0000-4000-8000-0000000097e2', 9812, 'ON_WORK', 'DELIVERED', 'OPEN', 9871, 9871, 'scm.pull_request', '2026-12-12T10:02:00Z');
INSERT INTO text_source (workspace_id, feedback_id, result_id, problem_id, person_account_id, ordinal, practice_id, review_id, review_audience) VALUES
    (9801, '00000000-0000-4000-8000-0000000097d1', '00000000-0000-4000-8000-0000000097a2', '00000000-0000-4000-8000-0000000097b3', 9812, 0, 9851, '00000000-0000-4000-8000-0000000097e2', 'OPERATIONAL');
-- The triggers are off here. The last release kept the severity of a result at that of its worst problem.
UPDATE result r SET severity = (SELECT p.severity FROM problem p WHERE p.result_id = r.id
    ORDER BY array_position(ARRAY['CRITICAL', 'MAJOR', 'MINOR', 'TRIVIAL'], p.severity::text) LIMIT 1);
RESET session_replication_role;
