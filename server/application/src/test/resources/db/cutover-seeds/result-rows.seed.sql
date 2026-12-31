-- Review 11 found two problems. Review 12 of the next revision found the first one again in other words and no longer saw
-- the second. Feedback cites the later row. Trial 13 keeps its answer in its report. Review 14 no longer saw the first
-- problem and saw the second one again. The work changed after it. Result 19 is from before the evidence rules and lost its
-- words to an erasure. Result 20 could not decide. An erasure deleted the result that replaced result 24 of other work.
-- Review 16 has no result left: it still says when it recorded its first one. Problem 34 has a blank identity.
-- The receipts of jobs 71 and 72 say whose words reviews 9 and 10 copied. One of job 71 never ended, one of job 72 is erased.
-- A comment about problem 34 stands on the work. Only the receipt of job 71 says whose words result 19 copied.
-- The receipt of job 75 says whose words trial 13 copied, and the trial has no record of its own.
-- Job 73 of review 11 has no receipt. A comment about its problem 32 stands on the work.
-- A release that has the change set stores problems by item. It has nothing to convert, so it gets no rows.
CREATE FUNCTION pg_temp.put(target text, record jsonb) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    -- The columns that this release has, and nothing where it has no such table.
    columns text := (SELECT string_agg(quote_ident(column_name), ', ') FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = target AND record ? column_name);
BEGIN
    IF columns IS NOT NULL THEN
        EXECUTE format('INSERT INTO public.%1$I (%2$s) SELECT %2$s FROM jsonb_populate_record(NULL::public.%1$I, $1)',
            target, columns) USING record;
    END IF;
END $$;
CREATE FUNCTION pg_temp.key(n integer) RETURNS uuid LANGUAGE sql IMMUTABLE
    AS $$ SELECT ('00000000-0000-4000-8000-0000009817' || lpad(n::text, 2, '0'))::uuid $$;
CREATE FUNCTION pg_temp.quote(source text, words text, more jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE
    AS $$ SELECT jsonb_build_array(jsonb_build_object('sourceKind', source, 'sourcePath', 'description.md', 'quote', words) || more) $$;
CREATE FUNCTION pg_temp.person(who text, made boolean) RETURNS jsonb LANGUAGE sql IMMUTABLE
    AS $$ SELECT jsonb_strip_nulls(jsonb_build_object('providerType', 'GITHUB', 'providerOrigin', 'https://github.com',
        'subject', who, 'teamId', NULL, 'madeChange', made)) $$;

DO $$
DECLARE
    revision text;
    reviewed jsonb;
    standing jsonb;
    base constant jsonb := '{"workspace_id": 981700}';
    work constant jsonb := base || '{"item_id": 981706, "item_kind": "chat.thread"}';
    judged constant jsonb := work || jsonb_build_object('practice_id', 981704, 'practice_version_id', 981705,
        'person_account_id', 981703, 'outcome', 'NOT_MET', 'explanation', 'Why', 'recorded_at', now());
    found constant jsonb := base || '{"explanation": "It goes on", "basis": {}}';
    trials constant boolean := (SELECT pg_get_constraintdef(oid) LIKE '%TRIAL%' FROM pg_constraint
        WHERE conrelid = 'public.review'::regclass AND conname = 'ck_review_kind');
    versionless constant boolean := EXISTS (SELECT FROM databasechangelog WHERE id = '1798502432000-1');
BEGIN
    IF to_regclass('public.sighting') IS NOT NULL THEN
        RETURN;
    END IF;
    INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
    VALUES (981700, 'result-rows', 'Result rows', 'result-rows', 'ORG', 'SUSPENDED');
    INSERT INTO account (id, display_name, status) VALUES (981703, 'Developer', 'ACTIVE');
    INSERT INTO membership (workspace_id, account_id, role) VALUES (981700, 981703, 'MEMBER');
    INSERT INTO item (id, workspace_id, kind, source_id) VALUES (981706, 981700, 'chat.thread', 981706), (981707, 981700, 'chat.thread', 981707);
    INSERT INTO practice (id, workspace_id, slug, kind, current_version_id)
    VALUES (981704, 981700, 'limits-retries', 'chat.thread', 981705);
    INSERT INTO practice_version (id, workspace_id, practice_id, number, definition)
    SELECT 981705, 981700, 981704, 1, CASE WHEN versionless THEN d #- '{reads,contract}' ELSE d END FROM (VALUES ('{
        "name":"Limits retries", "criteria":"Limit each retry.", "about":"AUTHOR",
        "reviewOn":{"events":["chat.thread.completed"],"state":{}}, "appliesWhen":null,
        "reads":{"contract":"3.0.0","sources":[{"source":"slack.thread","need":"COMPLETE"}]},
        "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]}, "script":null, "scan":null, "lineNotes":false,
        "guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}
    }'::jsonb)) AS practice(d);

    FOR n IN 9..16 LOOP
        reviewed := work || jsonb_build_object('item_id', CASE n WHEN 15 THEN 981707 ELSE 981706 END);
        revision := CASE n WHEN 11 THEN 'v1' WHEN 15 THEN 'v1' WHEN 14 THEN 'v3' ELSE CASE WHEN n < 11 THEN 'v0' ELSE 'v2' END END;
        PERFORM pg_temp.put('review', reviewed || jsonb_build_object('id', pg_temp.key(n), 'item_version', revision,
            'kind', CASE WHEN n = 13 AND trials THEN 'TRIAL' ELSE 'ITEM' END, 'origin', CASE n WHEN 13 THEN 'TRIAL' ELSE 'REQUEST' END,
            'audience', CASE WHEN n IN (9, 11, 13) THEN 'OPERATIONAL' ELSE 'PERSONAL' END, 'version_kind', 'ITEM_REVISION',
            'status', 'COMPLETE', 'ordered_at', now() + make_interval(secs => n), 'completed_at', now(),
            'sealed_at', CASE WHEN n <> 13 THEN now() - interval '2 hours' END,
            'report', CASE n WHEN 13 THEN '{"candidates": [{"practiceId": 981704, "itemVersion": "v2",
                "developerId": 981703, "outcome": "MET"}]}'::jsonb END));
        PERFORM pg_temp.put('review_practice', base || jsonb_build_object('review_id', pg_temp.key(n), 'practice_id', 981704,
            'practice_version_id', 981705, 'status', 'DONE', 'level', 'ITEM', 'about', 'AUTHOR'));
        IF n < 12 OR n = 13 THEN
            PERFORM pg_temp.put('agent_run', base || jsonb_build_object('id', pg_temp.key(n + 72), 'kind', 'REVIEW',
                'band', 'BATCH', 'concurrency_key', 'result-rows:' || n, 'state', 'ENDED', 'lease_epoch', 1,
                'stop_reason', 'COMPLETED', 'started_at', now(), 'ended_at', now()));
            PERFORM pg_temp.put('review_job', base || jsonb_build_object('id', pg_temp.key(n + 62), 'review_id', pg_temp.key(n),
                'run_id', pg_temp.key(n + 72), 'submitted_at', now(), 'status', 'COMPLETED', 'processing_status', 'DONE',
                'completed_at', now(), 'trace_id', lpad(n::text, 32, '0'), 'input', '{}'::jsonb,
                'config_snapshot', '{}'::jsonb));
        END IF;
        PERFORM pg_temp.put('review_item', reviewed || jsonb_build_object('review_id', pg_temp.key(n), 'practice_id', 981704,
            'item_version', revision, 'job_id', CASE WHEN n < 12 OR n = 13 THEN pg_temp.key(n + 62) END));
    END LOOP;
    INSERT INTO person_evidence_copy (id, workspace_id, job_id, state, payload)
    VALUES (pg_temp.key(91), 981700, pg_temp.key(71), 'READY', jsonb_build_object('dependencies', 'COMPLETE',
            'identities', jsonb_build_array(pg_temp.person('named', false), pg_temp.person('both', false)),
            'writers', jsonb_build_array(pg_temp.person('writer', NULL), pg_temp.person('both', true)),
            'repositories', '[7, 7]'::jsonb, 'copiedJobs', jsonb_build_array(pg_temp.key(79)))),
        (pg_temp.key(92), 981700, pg_temp.key(71), 'CAPTURING', jsonb_build_object(
            'identities', jsonb_build_array(pg_temp.person('unfinished', NULL)))),
        (pg_temp.key(93), 981700, pg_temp.key(72), 'READY', jsonb_build_object('dependencies', 'COMPLETE',
            'identities', jsonb_build_array(pg_temp.person('named', NULL)))),
        (pg_temp.key(94), 981700, pg_temp.key(72), 'ERASED', '{}'),
        (pg_temp.key(95), 981700, pg_temp.key(75), 'READY', jsonb_build_object('dependencies', 'COMPLETE',
            'identities', jsonb_build_array(pg_temp.person('quoted', NULL))));

    -- No new result can have the version of the first releases, so the row goes in without the guard.
    PERFORM set_config('session_replication_role', 'replica', true);
    PERFORM pg_temp.put('result', judged || jsonb_build_object('id', pg_temp.key(19), 'review_id', pg_temp.key(9),
        'item_version', 'v0', 'summary', 'Erased text', 'explanation', NULL, 'evidence_version', 0, 'severity', 'MINOR',
        'ended_at', now(), 'end_reason', 'REPLACED'));
    PERFORM set_config('session_replication_role', 'origin', true);
    PERFORM pg_temp.put('problem', found || jsonb_build_object('id', pg_temp.key(34), 'result_id', pg_temp.key(19), 'position', 0,
        'severity', 'MINOR', 'summary', 'Erased text', 'explanation', '', 'basis', NULL, 'identity', ' ',
        'citations', '[{"sourcePath": "description.md", "quote": "old words", "sourceReference": {"kind": "OLD"}}]'::jsonb));
    PERFORM pg_temp.put('result', judged || jsonb_build_object('id', pg_temp.key(20), 'review_id', pg_temp.key(10),
        'item_version', 'v0', 'summary', 'Not clear', 'outcome', 'COULD_NOT_DETERMINE', 'ended_at', now(), 'end_reason', 'REPLACED',
        'evidence', jsonb_build_object('citations', '[]'::jsonb,
            'search', '{"consulted": ["slack.thread"], "lookedFor": "limit", "boundary": "Title", "hits": null}'::jsonb,
            'openQuestions', jsonb_build_array(
                '{"openQuestion": "Why?", "wouldSettleIt": "An answer", "citation": null}'::jsonb,
                jsonb_build_object('openQuestion', 'Which limit?', 'wouldSettleIt', 'The setting', 'citation',
                    pg_temp.quote('slack.thread', 'retries', '{"change": "4",
                        "verification": {"status": "VERIFIED", "artifactSha256": "digest-of-the-read"}}')->0)))));
    PERFORM pg_temp.put('result', judged || jsonb_build_object('id', pg_temp.key(21), 'review_id', pg_temp.key(11),
        'item_version', 'v1', 'summary', 'Two problems', 'ended_at', now(), 'end_reason', 'REPLACED',
        'evidence', jsonb_build_object('citations', pg_temp.quote('slack.thread', 'Retry',
            '{"startLine": 3, "endLine": 4, "commit": "v1"}'))));
    PERFORM pg_temp.put('result', judged || jsonb_build_object('id', pg_temp.key(22), 'review_id', pg_temp.key(12),
        'item_version', 'v2', 'summary', 'One problem', 'ended_at', now(), 'end_reason', 'REPLACED',
        'example', jsonb_build_object('note', 'The title is clear', 'citation',
            pg_temp.quote('slack.thread', 'Limit retries', '{}')->0)));
    PERFORM pg_temp.put('result', judged || jsonb_build_object('id', pg_temp.key(23), 'review_id', pg_temp.key(14),
        'item_version', 'v3', 'summary', 'One old problem', 'ended_at', now() + interval '1 hour', 'end_reason', 'WORK_CHANGED'));
    PERFORM pg_temp.put('result', judged || jsonb_build_object('id', pg_temp.key(24), 'review_id', pg_temp.key(15),
        'item_id', 981707, 'item_version', 'v1', 'summary', 'Each retry has a limit', 'outcome', 'MET',
        'coverage', '{}'::jsonb, 'facts', '{}'::jsonb, 'ended_at', now() + interval '2 hours', 'end_reason', 'REPLACED'));
    PERFORM pg_temp.put('problem', found || jsonb_build_object('id', pg_temp.key(31), 'result_id', pg_temp.key(21), 'position', 0,
        'severity', 'MAJOR', 'summary', 'No limit', 'next_step', 'Add a limit', 'identity', 'first',
        'citations', pg_temp.quote('slack.linked-thread', 'retry()',
            '{"path": "src/Main.java", "side": "NEW", "startLine": 7, "endLine": 7}')));
    PERFORM pg_temp.put('problem', found || jsonb_build_object('id', pg_temp.key(32), 'result_id', pg_temp.key(21), 'position', 1,
        'severity', 'MINOR', 'summary', 'No name', 'identity', 'second',
        'citations', pg_temp.quote('slack.thread', 'x', '{}')));
    PERFORM pg_temp.put('problem', found || jsonb_build_object('id', pg_temp.key(33), 'result_id', pg_temp.key(22), 'position', 0,
        'severity', 'CRITICAL', 'summary', 'Still no limit', 'identity', 'third',
        'citations', pg_temp.quote('slack.linked-thread', 'retry(now)', '{}')));
    PERFORM pg_temp.put('problem', found || jsonb_build_object('id', pg_temp.key(35), 'result_id', pg_temp.key(23), 'position', 0,
        'severity', 'MINOR', 'summary', 'No name again', 'identity', 'second',
        'citations', pg_temp.quote('slack.thread', 'y', '{}')));
    INSERT INTO problem_lineage (id, workspace_id, result_id, prior_result_id, problem_id, prior_problem_id, comparison, recorded_at)
    VALUES (pg_temp.key(41), 981700, pg_temp.key(22), pg_temp.key(21), pg_temp.key(33), pg_temp.key(31), 'UPDATED', now()),
           (pg_temp.key(42), 981700, pg_temp.key(22), pg_temp.key(21), NULL, pg_temp.key(32), 'ABSENT', now()),
           (pg_temp.key(43), 981700, pg_temp.key(23), pg_temp.key(22), NULL, pg_temp.key(33), 'ABSENT', now()),
           (pg_temp.key(44), 981700, pg_temp.key(23), pg_temp.key(22), pg_temp.key(35), NULL, 'NEW', now());

    PERFORM pg_temp.put('feedback', work || jsonb_build_object('id', pg_temp.key(51), 'review_id', pg_temp.key(12),
        'person_account_id', 981703, 'destination', 'ON_WORK', 'state', 'DELIVERED', 'body', 'Add a limit.',
        'delivered_at', now()));
    PERFORM pg_temp.put(CASE WHEN to_regclass('public.text_source') IS NULL THEN 'feedback_basis' ELSE 'text_source' END,
        base || jsonb_build_object('id', pg_temp.key(52), 'feedback_id', pg_temp.key(51), 'result_id', pg_temp.key(22),
            'problem_id', pg_temp.key(33), 'person_account_id', 981703, 'ordinal', 0));
    PERFORM pg_temp.put('feedback', work || jsonb_build_object('id', pg_temp.key(54), 'review_id', pg_temp.key(9),
        'person_account_id', 981703, 'destination', 'ON_WORK', 'state', 'DELIVERED', 'delivered_at', now()));
    PERFORM pg_temp.put(CASE WHEN to_regclass('public.text_source') IS NULL THEN 'feedback_basis' ELSE 'text_source' END,
        base || jsonb_build_object('id', pg_temp.key(55), 'feedback_id', pg_temp.key(54), 'result_id', pg_temp.key(19),
            'problem_id', pg_temp.key(34), 'person_account_id', 981703, 'ordinal', 0));
    -- A release without the second table keeps where the comment stands in the first one.
    standing := base || jsonb_build_object('state', 'POSTED', 'write_started_at', now(), 'posted_at', now(),
        'external_ref', 'provider:34', 'write_key', 'key:981754');
    PERFORM pg_temp.put('feedback_copy', standing || jsonb_build_object('id', pg_temp.key(56),
        'feedback_id', pg_temp.key(54), 'kind', 'SUMMARY', 'position', 0));
    PERFORM pg_temp.put('comment_placement', standing || jsonb_build_object('copy_id', pg_temp.key(56),
        'owner_id', pg_temp.key(54), 'wanted', 'PRESENT', 'seen', 'PRESENT'));
    PERFORM pg_temp.put('feedback', work || jsonb_build_object('id', pg_temp.key(57), 'review_id', pg_temp.key(11),
        'person_account_id', 981703, 'destination', 'ON_WORK', 'state', 'DELIVERED', 'delivered_at', now()));
    PERFORM pg_temp.put(CASE WHEN to_regclass('public.text_source') IS NULL THEN 'feedback_basis' ELSE 'text_source' END,
        base || jsonb_build_object('id', pg_temp.key(58), 'feedback_id', pg_temp.key(57), 'result_id', pg_temp.key(21),
            'problem_id', pg_temp.key(32), 'person_account_id', 981703, 'ordinal', 0));
    standing := standing || '{"external_ref": "provider:32", "write_key": "key:981757"}';
    PERFORM pg_temp.put('feedback_copy', standing || jsonb_build_object('id', pg_temp.key(59),
        'feedback_id', pg_temp.key(57), 'kind', 'SUMMARY', 'position', 0));
    PERFORM pg_temp.put('comment_placement', standing || jsonb_build_object('copy_id', pg_temp.key(59),
        'owner_id', pg_temp.key(57), 'wanted', 'PRESENT', 'seen', 'PRESENT'));
    -- An erasure that waits for its next pass names the store that goes.
    PERFORM pg_temp.put('person_data_request', jsonb_build_object('id', pg_temp.key(53), 'state', 'FAILED', 'version', 0,
        'created_at', now(), 'expires_at', now() + interval '30 days',
        'selections_json', '{"problem": [], "problem_lineage": []}', 'counts_json', '{"problem": 1, "problem_lineage": 1}',
        'completed_json', '{"problem_lineage": 1}'));
END $$;
