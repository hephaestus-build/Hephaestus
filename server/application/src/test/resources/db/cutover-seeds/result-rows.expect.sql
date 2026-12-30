DO $$
BEGIN
    -- A release that has the change set got no rows.
    IF NOT EXISTS (SELECT FROM workspace WHERE id = 981700) THEN
        RETURN;
    END IF;
    IF (SELECT array_agg(concat_ws('/', right(id::text, 2), key, about_account_id, about_role) ORDER BY id)
        FROM problem WHERE workspace_id = 981700)
        IS DISTINCT FROM ARRAY['31/third/981703/AUTHOR', '32/second/981703/AUTHOR',
                               '34/row:00000000-0000-4000-8000-000000981734/981703/AUTHOR'] THEN
        RAISE EXCEPTION 'A problem must be one row over all revisions, under its newest identity';
    END IF;
    IF (SELECT array_agg(concat_ws('/', right(result_id::text, 2), right(problem_id::text, 2), seen, severity, statement, next_step)
                         ORDER BY result_id, problem_id)
        FROM sighting WHERE workspace_id = 981700)
        IS DISTINCT FROM ARRAY['19/34/t/MINOR', '21/31/t/MAJOR/No limit/Add a limit', '21/32/t/MINOR/No name',
                               '22/31/t/CRITICAL/Still no limit', '22/32/f', '23/31/f', '23/32/t/MINOR/No name again'] THEN
        RAISE EXCEPTION 'Each result must keep what it said about each problem';
    END IF;
    IF (SELECT array_agg(concat_ws('/', right(result_id::text, 2), ordinal, COALESCE(right(problem_id::text, 2), '-'), use, source,
                                   COALESCE(path, source_path), side, from_pos, to_pos, quote, item_id) ORDER BY result_id, ordinal)
        FROM evidence WHERE workspace_id = 981700 AND digest = encode(sha256(convert_to(quote, 'UTF8')), 'hex'))
        IS DISTINCT FROM ARRAY['19/0/34/CLAIM/unknown.source/description.md/old words',
                               '20/0/-/QUESTION/scm.pull-request.core/description.md/retries/981706',
                               '21/0/-/CLAIM/scm.pull-request.core/description.md/3/4/Retry/981706',
                               '21/1/31/CLAIM/scm.pull-request.diff/src/Main.java/NEW/7/7/retry()/981706',
                               '21/2/32/CLAIM/scm.pull-request.core/description.md/x/981706',
                               '22/0/-/EXAMPLE/scm.pull-request.core/description.md/Limit retries/981706',
                               '22/1/31/CLAIM/scm.pull-request.diff/description.md/retry(now)/981706',
                               '23/0/32/CLAIM/scm.pull-request.core/description.md/y/981706'] THEN
        RAISE EXCEPTION 'Each quote must keep its words, its place and what it proves';
    END IF;
    IF (SELECT array_agg(source_digest) FROM evidence WHERE workspace_id = 981700 AND source_digest IS NOT NULL)
        IS DISTINCT FROM ARRAY['digest-of-the-read'::varchar] THEN
        RAISE EXCEPTION 'The digest of what was read must stay, also under its earlier name';
    END IF;
    IF (SELECT warrants FROM result WHERE id = '00000000-0000-4000-8000-000000981720') IS DISTINCT FROM
        '{"search": {"consulted": ["scm.pull-request.core"], "lookedFor": "limit", "boundary": "Title"},
          "openQuestions": [{"openQuestion": "Why?", "wouldSettleIt": "An answer"},
                            {"openQuestion": "Which limit?", "wouldSettleIt": "The setting", "quote": 0}]}'::jsonb
        OR (SELECT example_note FROM result WHERE id = '00000000-0000-4000-8000-000000981722') IS DISTINCT FROM 'The title is clear' THEN
        RAISE EXCEPTION 'A result must keep its search, its open questions and its example';
    END IF;
    IF (SELECT array_agg(concat_ws('/', right(id::text, 2), revision, about_account_id, about_role, array_to_string(source_kinds, ','),
                                   target_id, workflow_key) ORDER BY id)
        FROM result WHERE workspace_id = 981700)
        IS DISTINCT FROM ARRAY['19/v0/981703/AUTHOR', '20/v0/981703/AUTHOR/scm.pull-request.core',
                               '21/v1/981703/AUTHOR/scm.pull-request.core,scm.pull-request.diff',
                               '22/v2/981703/AUTHOR/scm.pull-request.core,scm.pull-request.diff',
                               '23/v3/981703/AUTHOR/scm.pull-request.core'] THEN
        RAISE EXCEPTION 'Each result must keep its revision and its subject, and must not name a run that it never had';
    END IF;
    IF NOT EXISTS (SELECT FROM text_source WHERE id = '00000000-0000-4000-8000-000000981752'
                   AND result_id = '00000000-0000-4000-8000-000000981722'
                   AND problem_id = '00000000-0000-4000-8000-000000981731') THEN
        RAISE EXCEPTION 'Feedback must cite the one row of its problem';
    END IF;
    IF (SELECT report->'candidates' FROM review WHERE id = '00000000-0000-4000-8000-000000981713')
        IS DISTINCT FROM '[{"practiceId": 981704, "revision": "v2", "outcome": "MET",
                            "about": {"accountId": 981703, "role": "AUTHOR"}}]'::jsonb THEN
        RAISE EXCEPTION 'A trial must name the revision and the subject of its answer as a result does';
    END IF;
    IF NOT EXISTS (SELECT FROM person_data_request WHERE id = '00000000-0000-4000-8000-000000981753'
                   AND selections_json::jsonb = '{"problem": []}' AND counts_json::jsonb = '{"problem": 1}'
                   AND completed_json::jsonb = '{}') THEN
        RAISE EXCEPTION 'An open erasure must not name the store that went';
    END IF;
END $$;
