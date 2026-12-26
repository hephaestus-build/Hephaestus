-- A release after retirement already writes the ordinary messages and has no pending runs.
DO $$
DECLARE
    legacy boolean := EXISTS (SELECT FROM pg_constraint WHERE conrelid = 'conversation_entry'::regclass
        AND conname = 'chk_conversation_entry_kind' AND pg_get_constraintdef(oid) LIKE '%DIGEST%');
    main_id uuid := 'eb510000-0000-4000-8000-000000000001';
    thread uuid := 'eb510000-0000-4000-8000-000000000002';
    sent timestamptz := '2026-10-12T09:00:00Z';
    row_data record;
    run uuid;
    turn uuid;
    line text;
BEGIN
    INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
    VALUES (7600001, 'weekly-message-history', 'Weekly history', 'weekly-history', 'ORG', 'ACTIVE');
    INSERT INTO account (id, display_name) VALUES (976002, 'Weekly history');
    INSERT INTO mentor_check_in (id, account_id, request_id, weekday, local_time, time_zone, state, revision, created_at, updated_at)
    VALUES ('eb510000-0000-4000-8000-000000000003', 976002, gen_random_uuid(), 'WEDNESDAY', '10:00', 'Europe/Berlin',
            'PAUSED', 2, sent, sent);
    PERFORM pg_advisory_xact_lock(hashtext('account-export-sources'), hashtext('976002') & 63);
    INSERT INTO account_export (id, account_id, status, payload, completed_at, expires_at)
    VALUES (976003, 976002, CASE WHEN legacy THEN 'READY' ELSE 'EXPIRED' END,
            CASE WHEN legacy THEN 'old instructions'::bytea END, now(), now() + interval '48 hours');
    INSERT INTO conversation (id, created_at, last_activity_at, account_id, workspace_id)
    VALUES (main_id, sent, sent, 976002, 7600001);

    FOR row_data IN SELECT * FROM (VALUES
        (1, NULL, 'Weekly digest for 5–11 October 2026. Read inputs/context/weekly_digest.json for it.', 'Weekly digest for 5–11 October 2026.'),
        (2, 'DONE', 'Write a short weekly recap for 12–18 October 2026 from inputs/context/weekly_digest.json. Summarize only its visible facts. Do not add assessments or deliver new feedback. Invite a reply if useful.', 'Weekly digest for 12–18 October 2026.'),
        (4, NULL, 'See inputs/context/weekly_digest.json.', 'Weekly digest.'),
        (5, NULL, 'Your week in review', 'Your week in review'),
        (6, NULL, '', ''),
        (7, 'FAILED', 'Failed', 'Failed'),
        (8, 'QUEUED', 'Waiting', 'Waiting'),
        (9, 'RUNNING', 'Leased', 'Leased')
    ) AS history(position, status, instruction, message)
    LOOP
        turn := NULL;
        IF row_data.status IS NOT NULL THEN
            run := gen_random_uuid();
            turn := gen_random_uuid();
            INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, stop_reason, ended_at,
                                   started_at, lease_epoch, leased_until)
            VALUES (run, 7600001, CASE WHEN legacy THEN 'DIGEST' ELSE 'TURN' END, 'BACKGROUND', 'conversation:' || main_id,
                CASE WHEN legacy AND row_data.status = 'QUEUED' THEN 'QUEUED'
                     WHEN legacy AND row_data.status = 'RUNNING' THEN 'LEASED' ELSE 'ENDED' END,
                CASE row_data.status WHEN 'DONE' THEN 'COMPLETED' WHEN 'FAILED' THEN 'FAILED'
                     ELSE CASE WHEN NOT legacy THEN 'CANCELLED' END END,
                CASE WHEN NOT legacy OR row_data.status IN ('DONE','FAILED') THEN sent END,
                CASE WHEN row_data.status <> 'QUEUED' THEN sent END, 1,
                CASE WHEN legacy AND row_data.status = 'RUNNING' THEN sent + interval '1 minute' END);
            INSERT INTO conversation_turn (id, conversation_id, workspace_id, account_id, run_id, created_at,
                                           request_id, surface, status, finished_at)
            VALUES (turn, main_id, 7600001, 976002, run, sent, 'weekly-history-' || row_data.position, 'SYSTEM',
                CASE WHEN NOT legacy AND row_data.status IN ('QUEUED','RUNNING') THEN 'STOPPED' ELSE row_data.status END,
                CASE WHEN NOT legacy OR row_data.status IN ('DONE','FAILED') THEN sent END);
        END IF;
        line := CASE WHEN legacy THEN row_data.instruction ELSE row_data.message END;
        INSERT INTO conversation_entry (id, conversation_id, workspace_id, account_id, created_at, kind, surface, seq,
                                        text, search_text, turn_id, payload, redacted_at, slack_ts)
        VALUES (gen_random_uuid(), main_id, 7600001, 976002, sent, CASE WHEN legacy THEN 'DIGEST' ELSE 'ANSWER' END,
                'SYSTEM', row_data.position, line, line,
                CASE WHEN NOT legacy AND row_data.status = 'DONE' THEN NULL ELSE turn END,
                CASE WHEN legacy AND row_data.position <> 6 THEN '{"weekStart":"2026-10-05"}'::jsonb END,
                CASE WHEN row_data.position = 6 THEN sent END,
                CASE WHEN row_data.position = 1 THEN '1791795600.000001' END);
        IF row_data.status = 'DONE' THEN
            INSERT INTO conversation_entry (id, conversation_id, workspace_id, account_id, created_at, kind, surface,
                                            seq, text, turn_id)
            VALUES (gen_random_uuid(), main_id, 7600001, 976002, sent, 'ANSWER', 'SYSTEM', 3, 'A separate recap.', turn);
        END IF;
    END LOOP;
    INSERT INTO conversation (id, created_at, last_activity_at, account_id, workspace_id, parent_conversation_id, parent_entry_id)
    SELECT thread, sent, sent, 976002, 7600001, main_id, id FROM conversation_entry WHERE conversation_id = main_id AND seq = 2;
    INSERT INTO conversation_entry (id, conversation_id, workspace_id, account_id, created_at, kind, surface, seq, text)
    VALUES (gen_random_uuid(), thread, 7600001, 976002, sent, 'USER', 'APP', 1, 'What can I try next?');
END $$;
