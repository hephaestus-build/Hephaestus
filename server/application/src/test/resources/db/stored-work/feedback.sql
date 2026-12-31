-- Invented feedback, for after results.sql: a comment that stands, an answer in a conversation, a comment that was
-- prepared, one that nobody could prove, and one about a result that a person marked as incorrect.
SET session_replication_role = replica;
-- No connection reads this item, so it is ended, as the change for connections left it.
INSERT INTO item (id, workspace_id, kind, source_id, removed_at) VALUES (9872, 9801, 'scm.pull_request', 72, now());
INSERT INTO review (id, workspace_id, item_id, item_kind, item_version, origin, audience, version_kind, status, ordered_at, completed_at) VALUES
    ('00000000-0000-4000-8000-0000000097e8', 9801, 9872, 'scm.pull_request', 'r1', 'EVENT', 'OPERATIONAL', 'ITEM_REVISION', 'COMPLETE', '2026-12-14T10:00:00Z', '2026-12-14T10:01:00Z'),
    ('00000000-0000-4000-8000-0000000097e9', 9801, 9872, 'scm.pull_request', 'r2', 'EVENT', 'OPERATIONAL', 'ITEM_REVISION', 'COMPLETE', '2026-12-15T10:00:00Z', '2026-12-15T10:01:00Z');
INSERT INTO review_practice (review_id, practice_id, workspace_id, status, about, practice_version_id, level) VALUES
    ('00000000-0000-4000-8000-0000000097e8', 9851, 9801, 'DONE', 'AUTHOR', 9861, 'ITEM'), ('00000000-0000-4000-8000-0000000097e9', 9851, 9801, 'DONE', 'AUTHOR', 9861, 'ITEM');
INSERT INTO result (id, workspace_id, review_id, practice_id, practice_version_id, item_id, item_version, person_account_id, outcome, summary,
    explanation, evidence, evidence_version, recorded_at, source_kinds, item_kind, ended_at, end_reason) VALUES
    ('00000000-0000-4000-8000-0000000097a6', 9801, '00000000-0000-4000-8000-0000000097e8', 9851, 9861, 9872, 'r1', 9812, 'NOT_MET', 'Two problems.', 'A look.',
     '{"citations": []}', 1, '2026-12-14T10:01:00Z', '{scm.pull-request.core}', 'scm.pull_request', '2026-12-15T10:01:00Z', 'REPLACED'),
    ('00000000-0000-4000-8000-0000000097a7', 9801, '00000000-0000-4000-8000-0000000097e9', 9851, 9861, 9872, 'r2', 9812, 'NOT_MET', 'One problem.', 'A look.',
     '{"citations": []}', 1, '2026-12-15T10:01:00Z', '{scm.pull-request.core}', 'scm.pull_request', NULL, NULL);
INSERT INTO result_mark (id, workspace_id, result_id, kind, reason, created_at) VALUES
    ('00000000-0000-4000-8000-0000000097c9', 9801, '00000000-0000-4000-8000-0000000097a7', 'INCORRECT', 'It is not so.', '2026-12-16T10:00:00Z');
-- Somebody took this mark back, so the result counts again.
INSERT INTO result_mark (id, workspace_id, result_id, kind, reason, created_at, removed_at, removal_reason) VALUES
    ('00000000-0000-4000-8000-0000000097ca', 9801, '00000000-0000-4000-8000-0000000097a6', 'INCORRECT', 'It is not so.', '2026-12-16T10:00:00Z',
     '2026-12-16T11:00:00Z', 'It is so.');
INSERT INTO problem (id, workspace_id, result_id, position, severity, summary, explanation, citations, identity)
SELECT ('00000000-0000-4000-8000-0000000097' || p.id)::uuid, 9801, ('00000000-0000-4000-8000-0000000097' || p.result)::uuid, p.position, p.severity,
    'Invented.', 'Invented.', jsonb_build_array(jsonb_build_object('sourceKind', 'scm.pull-request.diff', 'sourcePath', 'diff.patch',
        'path', 'src/a.ts', 'side', 'NEW', 'startLine', p.line, 'endLine', p.line + p.position, 'quote', p.identity)), p.identity
FROM (VALUES ('b7', 'a6', 0, 'MAJOR', 4, 'prepared'), ('b8', 'a6', 1, 'MINOR', 8, 'unproven'), ('b9', 'a7', 0, 'MINOR', 9, 'marked')) p(id, result, position, severity, line, identity);
INSERT INTO feedback (id, workspace_id, review_id, person_account_id, destination, state, audience, reviewed_item_id, item_id, item_kind, delivered_at)
SELECT ('00000000-0000-4000-8000-0000000097' || f.id)::uuid, 9801, ('00000000-0000-4000-8000-0000000097' || f.review)::uuid, 9812, f.destination, f.state,
    CASE f.destination WHEN 'ON_WORK' THEN 'OPEN' ELSE 'PRIVATE' END, f.item, CASE f.destination WHEN 'ON_WORK' THEN f.item END,
    CASE f.destination WHEN 'ON_WORK' THEN 'scm.pull_request' END, CASE f.state WHEN 'DELIVERED' THEN timestamptz '2026-12-17T10:00:00Z' END
FROM (VALUES ('d2', 'e2', 9871, 'ON_WORK', 'DELIVERED'), ('d3', 'e2', 9871, 'CONVERSATION', 'DELIVERED'), ('d4', 'e8', 9872, 'ON_WORK', 'READY'),
    ('d5', 'e8', 9872, 'ON_WORK', 'UNCONFIRMED'), ('d6', 'e9', 9872, 'ON_WORK', 'DELIVERED')) f(id, review, item, destination, state);
INSERT INTO text_source (workspace_id, feedback_id, result_id, problem_id, person_account_id, ordinal, practice_id, review_id, review_audience)
SELECT 9801, ('00000000-0000-4000-8000-0000000097' || s.feedback)::uuid, ('00000000-0000-4000-8000-0000000097' || s.result)::uuid,
    ('00000000-0000-4000-8000-0000000097' || s.problem)::uuid, 9812, 0, 9851, ('00000000-0000-4000-8000-0000000097' || s.review)::uuid, 'OPERATIONAL'
FROM (VALUES ('d2', 'a2', 'b3', 'e2'), ('d3', 'a2', 'b4', 'e2'), ('d4', 'a6', 'b7', 'e8'), ('d5', 'a6', 'b8', 'e8'), ('d6', 'a7', 'b9', 'e9')) s(feedback, result, problem, review);
INSERT INTO feedback_copy (id, workspace_id, feedback_id, kind, position, path, start_line, end_line, chat_state, chat_write_started_at, chat_posted_at)
SELECT ('00000000-0000-4000-8000-0000000097' || c.id)::uuid, 9801, ('00000000-0000-4000-8000-0000000097' || c.feedback)::uuid, c.kind, c.position,
    CASE c.kind WHEN 'LINE_NOTE' THEN 'src/a.ts' END, c.line, c.line, CASE c.kind WHEN 'CHAT_TURN' THEN 'POSTED' END,
    CASE c.kind WHEN 'CHAT_TURN' THEN timestamptz '2026-12-17T10:00:00Z' END, CASE c.kind WHEN 'CHAT_TURN' THEN timestamptz '2026-12-17T10:00:00Z' END
FROM (VALUES ('f2', 'd2', 'SUMMARY', 0, NULL::int), ('f3', 'd3', 'CHAT_TURN', 0, NULL), ('f4', 'd4', 'LINE_NOTE', 0, 4), ('f5', 'd5', 'LINE_NOTE', 0, 8),
    -- The summary and the comment at the line both stand. The comment at the line is the receipt.
    ('f6', 'd6', 'SUMMARY', 0, NULL), ('f7', 'd6', 'LINE_NOTE', 1, 9)) c(id, feedback, kind, position, line);
INSERT INTO comment_placement (workspace_id, copy_id, owner_id, wanted, seen, state, external_ref, write_started_at, posted_at)
SELECT 9801, c.id, c.feedback_id, 'PRESENT', p.seen, p.state, CASE p.state WHEN 'POSTED' THEN 'native-' || right(c.id::text, 2) END,
    CASE WHEN p.state <> 'PLANNED' THEN timestamptz '2026-12-17T10:00:00Z' END, CASE p.state WHEN 'POSTED' THEN timestamptz '2026-12-17T10:00:00Z' END
FROM (VALUES ('f2', 'PRESENT', 'POSTED'), ('f4', 'NOTHING', 'PLANNED'), ('f5', 'UNKNOWN', 'WRITE_STARTED'), ('f6', 'PRESENT', 'POSTED'), ('f7', 'PRESENT', 'POSTED')) p(copy, seen, state)
JOIN feedback_copy c ON c.id = ('00000000-0000-4000-8000-0000000097' || p.copy)::uuid;
-- Four comments or answers on one more item: to an account that nobody claimed, a blocked one and a deleted one, and one
-- about a person whose role nothing records (practice version 9862, and no row of review_practice).
INSERT INTO account (id, display_name, status) VALUES (9815, 'Invented Eli', 'UNCLAIMED'), (9816, 'Invented Fay', 'BLOCKED'), (9817, 'Invented Gus', 'DELETED');
-- The keys are off here, but a result about a person always has their membership.
INSERT INTO membership (workspace_id, account_id) VALUES (9801, 9815), (9801, 9816), (9801, 9817);
INSERT INTO item (id, workspace_id, kind, source_id, removed_at) VALUES (9873, 9801, 'scm.pull_request', 73, now());
CREATE TEMPORARY TABLE more AS SELECT c.*, '00000000-0000-4000-8000-0000000097' AS start FROM (VALUES ('a', 9815, 'ON_WORK', 9861), ('b', 9816, 'CONVERSATION', 9861),
    ('c', 9817, 'ON_WORK', 9861), ('d', 9812, 'ON_WORK', 9862)) c(id, person, destination, version);
INSERT INTO review (id, workspace_id, item_id, item_kind, item_version, origin, audience, version_kind, status, ordered_at, completed_at)
SELECT (start || 'e' || id)::uuid, 9801, 9873, 'scm.pull_request', 'r1', 'EVENT', 'OPERATIONAL', 'ITEM_REVISION', 'COMPLETE', '2026-12-18T10:00:00Z', '2026-12-18T10:01:00Z' FROM more;
INSERT INTO review_practice (review_id, practice_id, workspace_id, status, about, practice_version_id, level)
SELECT (start || 'e' || id)::uuid, 9851, 9801, 'DONE', 'AUTHOR', version, 'ITEM' FROM more WHERE version = 9861;
INSERT INTO result (id, workspace_id, review_id, practice_id, practice_version_id, item_id, item_version, person_account_id, outcome, summary,
    explanation, evidence, evidence_version, recorded_at, source_kinds, item_kind)
SELECT (start || 'a' || id)::uuid, 9801, (start || 'e' || id)::uuid, 9851, version, 9873, 'r1', person, 'NOT_MET', 'One problem.', 'A look.',
    '{"citations": []}', 1, '2026-12-18T10:01:00Z', '{scm.pull-request.core}', 'scm.pull_request' FROM more;
INSERT INTO problem (id, workspace_id, result_id, position, severity, summary, explanation, citations, identity)
SELECT (start || 'b' || id)::uuid, 9801, (start || 'a' || id)::uuid, 0, 'MINOR', 'Invented.', 'Invented.',
    '[{"sourceKind": "scm.pull-request.core", "sourcePath": "pull_request.json", "quote": "eight"}]', 'more-' || id FROM more;
INSERT INTO feedback (id, workspace_id, review_id, person_account_id, destination, state, audience, reviewed_item_id, item_id, item_kind, delivered_at)
SELECT (start || 'd' || id)::uuid, 9801, (start || 'e' || id)::uuid, person, destination, 'DELIVERED', CASE destination WHEN 'ON_WORK' THEN 'OPEN' ELSE 'PRIVATE' END,
    9873, CASE destination WHEN 'ON_WORK' THEN 9873 END, CASE destination WHEN 'ON_WORK' THEN 'scm.pull_request' END, '2026-12-18T10:02:00Z' FROM more;
INSERT INTO text_source (workspace_id, feedback_id, result_id, problem_id, person_account_id, ordinal, practice_id, review_id, review_audience)
SELECT 9801, (start || 'd' || id)::uuid, (start || 'a' || id)::uuid, (start || 'b' || id)::uuid, person, 0, 9851, (start || 'e' || id)::uuid, 'OPERATIONAL' FROM more;
INSERT INTO feedback_copy (id, workspace_id, feedback_id, kind, position, chat_state, chat_write_started_at, chat_posted_at)
SELECT (start || 'f' || id)::uuid, 9801, (start || 'd' || id)::uuid, CASE destination WHEN 'ON_WORK' THEN 'SUMMARY' ELSE 'CHAT_TURN' END, 0,
    CASE destination WHEN 'CONVERSATION' THEN 'POSTED' END, CASE destination WHEN 'CONVERSATION' THEN now() END, CASE destination WHEN 'CONVERSATION' THEN now() END FROM more;
INSERT INTO comment_placement (workspace_id, copy_id, owner_id, wanted, seen, state, external_ref, write_started_at, posted_at)
SELECT 9801, (start || 'f' || id)::uuid, (start || 'd' || id)::uuid, 'PRESENT', 'PRESENT', 'POSTED', 'native-f' || id, now(), now() FROM more WHERE destination = 'ON_WORK';
-- The triggers are off here. The last release kept the severity of a result at that of its worst problem.
UPDATE result r SET severity = (SELECT p.severity FROM problem p WHERE p.result_id = r.id
    ORDER BY array_position(ARRAY['CRITICAL', 'MAJOR', 'MINOR', 'TRIVIAL'], p.severity::text) LIMIT 1);
RESET session_replication_role;
