-- Review 11 found two problems. Review 12 of the next revision found the first one again in other words and no longer saw
-- the second. Feedback cites the later row. Trial 13 keeps its answer in its report.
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

DO $$
DECLARE
    base constant jsonb := '{"workspace_id": 981700}';
    work constant jsonb := base || '{"item_id": 981706, "item_kind": "scm.pull_request"}';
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
    INSERT INTO item (id, workspace_id, kind, source_id) VALUES (981706, 981700, 'scm.pull_request', 981706);
    INSERT INTO practice (id, workspace_id, slug, kind, current_version_id)
    VALUES (981704, 981700, 'limits-retries', 'scm.pull_request', 981705);
    INSERT INTO practice_version (id, workspace_id, practice_id, number, definition)
    SELECT 981705, 981700, 981704, 1, CASE WHEN versionless THEN d #- '{reads,contract}' ELSE d END FROM (VALUES ('{
        "name":"Limits retries", "criteria":"Limit each retry.", "about":"AUTHOR",
        "reviewOn":{"events":["scm.pull_request.opened"],"state":{}}, "appliesWhen":null,
        "reads":{"contract":"3.0.0","sources":[{"source":"scm.pull-request.core","need":"COMPLETE"}]},
        "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]}, "script":null, "scan":null, "lineNotes":false,
        "guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}
    }'::jsonb)) AS practice(d);

    FOR n IN 11..13 LOOP
        PERFORM pg_temp.put('review', work || jsonb_build_object('id', pg_temp.key(n),
            'item_version', CASE n WHEN 11 THEN 'v1' ELSE 'v2' END,
            'kind', CASE WHEN n = 13 AND trials THEN 'TRIAL' ELSE 'ITEM' END, 'origin', CASE n WHEN 13 THEN 'TRIAL' ELSE 'REQUEST' END,
            'audience', CASE n WHEN 13 THEN 'OPERATIONAL' ELSE 'PERSONAL' END, 'version_kind', 'ITEM_REVISION',
            'status', 'COMPLETE', 'ordered_at', now() + make_interval(secs => n), 'completed_at', now(),
            'report', CASE n WHEN 13 THEN '{"candidates": [{"practiceId": 981704, "itemVersion": "v2",
                "developerId": 981703, "outcome": "MET"}]}'::jsonb END));
        PERFORM pg_temp.put('review_practice', base || jsonb_build_object('review_id', pg_temp.key(n), 'practice_id', 981704,
            'practice_version_id', 981705, 'status', 'DONE', 'level', 'ITEM', 'about', 'AUTHOR'));
        PERFORM pg_temp.put('review_item', work || jsonb_build_object('review_id', pg_temp.key(n), 'practice_id', 981704,
            'item_version', CASE n WHEN 11 THEN 'v1' ELSE 'v2' END));
    END LOOP;

    PERFORM pg_temp.put('result', judged || jsonb_build_object('id', pg_temp.key(21), 'review_id', pg_temp.key(11),
        'item_version', 'v1', 'summary', 'Two problems', 'ended_at', now(), 'end_reason', 'REPLACED',
        'evidence', jsonb_build_object('citations', pg_temp.quote('scm.pull-request.core', 'Retry',
            '{"startLine": 3, "endLine": 4, "commit": "v1"}'))));
    PERFORM pg_temp.put('result', judged || jsonb_build_object('id', pg_temp.key(22), 'review_id', pg_temp.key(12),
        'item_version', 'v2', 'summary', 'One problem'));
    PERFORM pg_temp.put('problem', found || jsonb_build_object('id', pg_temp.key(31), 'result_id', pg_temp.key(21), 'position', 0,
        'severity', 'MAJOR', 'summary', 'No limit', 'next_step', 'Add a limit', 'identity', 'first',
        'citations', pg_temp.quote('scm.pull-request.diff', 'retry()',
            '{"path": "src/Main.java", "side": "NEW", "startLine": 7, "endLine": 7}')));
    PERFORM pg_temp.put('problem', found || jsonb_build_object('id', pg_temp.key(32), 'result_id', pg_temp.key(21), 'position', 1,
        'severity', 'MINOR', 'summary', 'No name', 'identity', 'second',
        'citations', pg_temp.quote('scm.pull-request.core', 'x', '{}')));
    PERFORM pg_temp.put('problem', found || jsonb_build_object('id', pg_temp.key(33), 'result_id', pg_temp.key(22), 'position', 0,
        'severity', 'CRITICAL', 'summary', 'Still no limit', 'identity', 'third',
        'citations', pg_temp.quote('scm.pull-request.diff', 'retry(now)', '{}')));
    INSERT INTO problem_lineage (id, workspace_id, result_id, prior_result_id, problem_id, prior_problem_id, comparison, recorded_at)
    VALUES (pg_temp.key(41), 981700, pg_temp.key(22), pg_temp.key(21), pg_temp.key(33), pg_temp.key(31), 'UPDATED', now()),
           (pg_temp.key(42), 981700, pg_temp.key(22), pg_temp.key(21), NULL, pg_temp.key(32), 'ABSENT', now());

    PERFORM pg_temp.put('feedback', work || jsonb_build_object('id', pg_temp.key(51), 'review_id', pg_temp.key(12),
        'person_account_id', 981703, 'destination', 'ON_WORK', 'state', 'DELIVERED', 'body', 'Add a limit.',
        'delivered_at', now()));
    PERFORM pg_temp.put(CASE WHEN to_regclass('public.text_source') IS NULL THEN 'feedback_basis' ELSE 'text_source' END,
        base || jsonb_build_object('id', pg_temp.key(52), 'feedback_id', pg_temp.key(51), 'result_id', pg_temp.key(22),
            'problem_id', pg_temp.key(33), 'person_account_id', 981703, 'ordinal', 0));
END $$;
