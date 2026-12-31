DO $$
DECLARE
    wrong record;
BEGIN
    -- A release that has the change set got no rows.
    IF NOT EXISTS (SELECT FROM workspace WHERE id = 981700) THEN
        RETURN;
    END IF;
    FOR wrong IN SELECT * FROM (VALUES
        ('A problem must be one row over all revisions, under its newest identity',
            (SELECT array_agg(concat_ws('/', right(id::text, 2), key, about_account_id, about_role) ORDER BY id)
            FROM problem WHERE workspace_id = 981700)::text,
            ARRAY['31/third/981703/AUTHOR', '32/second/981703/AUTHOR',
              '34/row:00000000-0000-4000-8000-000000981734/981703/AUTHOR']::text),
        ('Each result must keep what it said about each problem',
            (SELECT array_agg(concat_ws('/', right(result_id::text, 2), right(problem_id::text, 2), seen, severity, statement, next_step)
                          ORDER BY result_id, problem_id)
            FROM sighting WHERE workspace_id = 981700)::text,
            ARRAY['19/34/t/MINOR', '21/31/t/MAJOR/No limit/Add a limit', '21/32/t/MINOR/No name',
              '22/31/t/CRITICAL/Still no limit', '22/32/f', '23/31/f', '23/32/t/MINOR/No name again']::text),
        ('Each quote must keep its words, its place and what it proves',
            (SELECT array_agg(concat_ws('/', right(result_id::text, 2), ordinal, COALESCE(right(problem_id::text, 2), '-'), use, source,
                                    COALESCE(path, source_path), side, from_pos, to_pos, quote, item_id) ORDER BY result_id, ordinal)
            FROM evidence WHERE workspace_id = 981700 AND digest = encode(sha256(convert_to(quote, 'UTF8')), 'hex'))::text,
            ARRAY['19/0/34/CLAIM/unknown.source/description.md/old words',
              '20/0/-/QUESTION/slack.thread/description.md/retries/981706',
              '21/0/-/CLAIM/slack.thread/description.md/3/4/Retry/981706',
              '21/1/31/CLAIM/slack.linked-thread/src/Main.java/NEW/7/7/retry()/981706',
              '21/2/32/CLAIM/slack.thread/description.md/x/981706',
              '22/0/-/EXAMPLE/slack.thread/description.md/Limit retries/981706',
              '22/1/31/CLAIM/slack.linked-thread/description.md/retry(now)/981706',
              '23/0/32/CLAIM/slack.thread/description.md/y/981706']::text),
        ('The digest of what was read must stay, also under its earlier name',
            (SELECT array_agg(source_digest::text) FROM evidence WHERE workspace_id = 981700 AND source_digest IS NOT NULL)::text,
            ARRAY['digest-of-the-read']::text),
        ('A result must keep its search and its open questions',
            (SELECT warrants FROM result WHERE id = '00000000-0000-4000-8000-000000981720')::text,
            '{"search": {"consulted": ["slack.thread"], "lookedFor": "limit", "boundary": "Title"},
          "openQuestions": [{"openQuestion": "Why?", "wouldSettleIt": "An answer"},
                            {"openQuestion": "Which limit?", "wouldSettleIt": "The setting", "quote": 0}]}'::jsonb::text),
        ('A result must keep the note of its example',
            (SELECT example_note FROM result WHERE id = '00000000-0000-4000-8000-000000981722')::text,
            'The title is clear'),
        ('Each result must keep its revision and its subject, and must not name a run that it never had',
            (SELECT array_agg(concat_ws('/', right(id::text, 2), revision, about_account_id, about_role, array_to_string(source_kinds, ','),
                                    target_id, workflow_key) ORDER BY id)
            FROM result WHERE workspace_id = 981700)::text,
            ARRAY['19/v0/981703/AUTHOR', '20/v0/981703/AUTHOR/slack.thread',
              '21/v1/981703/AUTHOR/slack.linked-thread,slack.thread',
              '22/v2/981703/AUTHOR/slack.linked-thread,slack.thread',
              '23/v3/981703/AUTHOR/slack.thread', '24/v1/981703/AUTHOR/']::text),
        ('Each result must keep when and why it ended, and a replaced one stays replaced',
            (SELECT array_agg(concat_ws('/', right(id::text, 2), end_reason, extract(hour FROM ended_at - recorded_at),
                                    extract(hour FROM replaced_at - recorded_at)) ORDER BY id)
            FROM result WHERE workspace_id = 981700)::text,
            ARRAY['19/REPLACED/0/0', '20/REPLACED/0/0', '21/REPLACED/0/0', '22/REPLACED/0/0', '23/WORK_CHANGED/1',
              '24/REPLACED/2/2']::text),
        ('Each review must keep when it recorded its first result, also without a result',
            (SELECT array_agg(concat_ws('/', right(id::text, 2), extract(hour FROM completed_at - sealed_at)) ORDER BY id)
            FROM review WHERE workspace_id = 981700)::text,
            ARRAY['09/2', '10/2', '11/2', '12/2', '13', '14/2', '15/2', '16/2']::text),
        ('Feedback must cite the one row of its problem',
            (SELECT concat_ws('/', right(result_id::text, 2), right(problem_id::text, 2)) FROM text_source
            WHERE id = '00000000-0000-4000-8000-000000981752')::text,
            '22/31'),
        ('A trial must name the revision and the subject of its answer as a result does',
            (SELECT report->'candidates' FROM review WHERE id = '00000000-0000-4000-8000-000000981713')::text,
            '[{"practiceId": 981704, "revision": "v2", "outcome": "MET", "about": {"accountId": 981703, "role": "AUTHOR"}}]'::jsonb::text),
        ('Each review item, also of a trial, must keep what its receipts say, an erased receipt must stay refused, and a missing one must stay missing',
            (SELECT jsonb_agg(detail->'custody' ORDER BY review_id) FROM review_item
            WHERE workspace_id = 981700 AND detail->'custody' IS NOT NULL)::text,
            '[{"complete": true, "refused": false, "repositoryIds": [7],
               "sourceJobIds": ["00000000-0000-4000-8000-000000981771", "00000000-0000-4000-8000-000000981779"]},
              {"complete": false, "refused": true, "repositoryIds": [],
               "sourceJobIds": ["00000000-0000-4000-8000-000000981772"]},
              {"complete": true, "refused": false, "repositoryIds": [],
               "sourceJobIds": ["00000000-0000-4000-8000-000000981775"]}]'::jsonb::text),
        ('Each review item must name each person whose words it copied once',
            (SELECT array_agg(concat_ws('/', right(review_id::text, 2), subject, only_named, made_change)
                          ORDER BY review_id, subject)
            FROM review_item_copied_identity WHERE workspace_id = 981700)::text,
            ARRAY['09/both/f/t', '09/named/f/f', '09/writer/f', '10/named/f', '13/quoted/f']::text),
        ('A comment that stands must be in the plan with its receipt, so that nobody is told twice',
            (SELECT array_agg(concat_ws('/', right(problem_id::text, 2), place, state, receipt, reason)
                          ORDER BY problem_id, place)
            FROM feedback_plan WHERE workspace_id = 981700)::text,
            ARRAY['32/PRIVATE/CLOSED/told on the work', '32/WORK/SAID/provider:32',
              '34/PRIVATE/CLOSED/told on the work', '34/WORK/SAID/provider:34']::text),
        ('The plan must not keep words of the problem',
            (SELECT array_agg(concat_ws('/', right(problem_id::text, 2), state, places::text, names::text) ORDER BY problem_id)
            FROM feedback_plan_problem WHERE workspace_id = 981700)::text,
            ARRAY['32/OPEN/{}/{}', '34/OPEN/{}/{}']::text),
        ('An open erasure must not name the store that went',
            (SELECT jsonb_build_array(selections_json::jsonb, counts_json::jsonb, completed_json::jsonb) FROM person_data_request
            WHERE id = '00000000-0000-4000-8000-000000981753')::text,
            '[{"problem": []}, {"problem": 1}, {}]'::jsonb::text)
    ) AS answers (rule, stored, expected) WHERE stored IS DISTINCT FROM expected
    LOOP
        RAISE EXCEPTION '%', wrong.rule USING DETAIL = format('stored %s, expected %s', wrong.stored, wrong.expected);
    END LOOP;
END $$;
