CREATE FUNCTION pg_temp.same(rule text, stored anycompatible, expected anycompatible) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    IF stored IS DISTINCT FROM expected THEN
        RAISE EXCEPTION '%', rule USING DETAIL = format('stored %s, expected %s', stored, expected);
    END IF;
END $$;

DO $$
BEGIN
    -- A release that has the change set got no rows.
    IF NOT EXISTS (SELECT FROM workspace WHERE id = 981700) THEN
        RETURN;
    END IF;
    PERFORM pg_temp.same('A problem must be one row over all revisions, under its newest identity',
        (SELECT array_agg(concat_ws('/', right(id::text, 2), key, about_account_id, about_role) ORDER BY id)
            FROM problem WHERE workspace_id = 981700),
        ARRAY['31/third/981703/AUTHOR', '32/second/981703/AUTHOR',
              '34/row:00000000-0000-4000-8000-000000981734/981703/AUTHOR']);
    PERFORM pg_temp.same('Each result must keep what it said about each problem',
        (SELECT array_agg(concat_ws('/', right(result_id::text, 2), right(problem_id::text, 2), seen, severity, statement, next_step)
                          ORDER BY result_id, problem_id)
            FROM sighting WHERE workspace_id = 981700),
        ARRAY['19/34/t/MINOR', '21/31/t/MAJOR/No limit/Add a limit', '21/32/t/MINOR/No name',
              '22/31/t/CRITICAL/Still no limit', '22/32/f', '23/31/f', '23/32/t/MINOR/No name again']);
    PERFORM pg_temp.same('Each quote must keep its words, its place and what it proves',
        (SELECT array_agg(concat_ws('/', right(result_id::text, 2), ordinal, COALESCE(right(problem_id::text, 2), '-'), use, source,
                                    COALESCE(path, source_path), side, from_pos, to_pos, quote, item_id) ORDER BY result_id, ordinal)
            FROM evidence WHERE workspace_id = 981700 AND digest = encode(sha256(convert_to(quote, 'UTF8')), 'hex')),
        ARRAY['19/0/34/CLAIM/unknown.source/description.md/old words',
              '20/0/-/QUESTION/slack.thread/description.md/retries/981706',
              '21/0/-/CLAIM/slack.thread/description.md/3/4/Retry/981706',
              '21/1/31/CLAIM/slack.linked-thread/src/Main.java/NEW/7/7/retry()/981706',
              '21/2/32/CLAIM/slack.thread/description.md/x/981706',
              '22/0/-/EXAMPLE/slack.thread/description.md/Limit retries/981706',
              '22/1/31/CLAIM/slack.linked-thread/description.md/retry(now)/981706',
              '23/0/32/CLAIM/slack.thread/description.md/y/981706']);
    PERFORM pg_temp.same('The digest of what was read must stay, also under its earlier name',
        (SELECT array_agg(source_digest::text) FROM evidence WHERE workspace_id = 981700 AND source_digest IS NOT NULL),
        ARRAY['digest-of-the-read']);
    PERFORM pg_temp.same('A result must keep its search and its open questions',
        (SELECT warrants FROM result WHERE id = '00000000-0000-4000-8000-000000981720'),
        '{"search": {"consulted": ["slack.thread"], "lookedFor": "limit", "boundary": "Title"},
          "openQuestions": [{"openQuestion": "Why?", "wouldSettleIt": "An answer"},
                            {"openQuestion": "Which limit?", "wouldSettleIt": "The setting", "quote": 0}]}'::jsonb);
    PERFORM pg_temp.same('A result must keep the note of its example',
        (SELECT example_note FROM result WHERE id = '00000000-0000-4000-8000-000000981722'), 'The title is clear'::text);
    PERFORM pg_temp.same('Each result must keep its revision and its subject, and must not name a run that it never had',
        (SELECT array_agg(concat_ws('/', right(id::text, 2), revision, about_account_id, about_role, array_to_string(source_kinds, ','),
                                    target_id, workflow_key) ORDER BY id)
            FROM result WHERE workspace_id = 981700),
        ARRAY['19/v0/981703/AUTHOR', '20/v0/981703/AUTHOR/slack.thread',
              '21/v1/981703/AUTHOR/slack.linked-thread,slack.thread',
              '22/v2/981703/AUTHOR/slack.linked-thread,slack.thread',
              '23/v3/981703/AUTHOR/slack.thread', '24/v1/981703/AUTHOR/']);
    PERFORM pg_temp.same('Each result must keep when and why it ended, and a replaced one stays replaced',
        (SELECT array_agg(concat_ws('/', right(id::text, 2), end_reason, extract(hour FROM ended_at - recorded_at),
                                    extract(hour FROM replaced_at - recorded_at)) ORDER BY id)
            FROM result WHERE workspace_id = 981700),
        ARRAY['19/REPLACED/0/0', '20/REPLACED/0/0', '21/REPLACED/0/0', '22/REPLACED/0/0', '23/WORK_CHANGED/1',
              '24/REPLACED/2/2']);
    PERFORM pg_temp.same('Each review must keep when it recorded its first result, also without a result',
        (SELECT array_agg(concat_ws('/', right(id::text, 2), extract(hour FROM completed_at - sealed_at)) ORDER BY id)
            FROM review WHERE workspace_id = 981700),
        ARRAY['09/2', '10/2', '11/2', '12/2', '13', '14/2', '15/2', '16/2']);
    PERFORM pg_temp.same('Feedback must cite the one row of its problem',
        (SELECT concat_ws('/', right(result_id::text, 2), right(problem_id::text, 2)) FROM text_source
            WHERE id = '00000000-0000-4000-8000-000000981752'), '22/31'::text);
    PERFORM pg_temp.same('A trial must name the revision and the subject of its answer as a result does',
        (SELECT report->'candidates' FROM review WHERE id = '00000000-0000-4000-8000-000000981713'),
        '[{"practiceId": 981704, "revision": "v2", "outcome": "MET", "about": {"accountId": 981703, "role": "AUTHOR"}}]'::jsonb);
    PERFORM pg_temp.same('An open erasure must not name the store that went',
        (SELECT jsonb_build_array(selections_json::jsonb, counts_json::jsonb, completed_json::jsonb) FROM person_data_request
            WHERE id = '00000000-0000-4000-8000-000000981753'), '[{"problem": []}, {"problem": 1}, {}]'::jsonb);
END $$;
