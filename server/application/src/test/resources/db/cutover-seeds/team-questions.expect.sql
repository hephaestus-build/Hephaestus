DO $$
BEGIN
    IF (SELECT count(*) FROM team_message WHERE workspace_id = 976101 AND kind = 'MEMBER' AND seq IN (1, 2)
        AND body = 'Question ' || seq AND author_account_id = 976102
        AND question_closure = 'Hephaestus no longer answers questions in team reviews. Ask in your own conversation.') <> 2
    THEN RAISE EXCEPTION 'A pending question lost its text or is missing its notice'; END IF;
    IF (SELECT count(*) FROM mentor_request WHERE workspace_id = 976101 AND state = 'STOPPED'
        AND end_reason = 'STOPPED' AND settled_at IS NOT NULL) <> 2
        OR (SELECT count(*) FROM mentor_attempt WHERE workspace_id = 976101 AND state = 'ENDED'
        AND end_reason = 'FENCED' AND ended_at IS NOT NULL AND leased_until IS NULL AND lease_token IS NULL) <> 2
    THEN RAISE EXCEPTION 'A question can still be answered'; END IF;
    IF (SELECT count(*) FROM team_message WHERE workspace_id = 976101) <> 4
        OR NOT EXISTS (SELECT FROM team_message WHERE workspace_id = 976101 AND seq = 3 AND question_closure IS NULL)
        OR NOT EXISTS (SELECT FROM team_message m JOIN mentor_request r ON r.id = m.request_id AND r.workspace_id = m.workspace_id
                 WHERE m.workspace_id = 976101 AND m.seq = 4 AND m.body = 'An earlier answer' AND r.state = 'ANSWERED')
    THEN RAISE EXCEPTION 'A settled question changed or the upgrade posted an answer'; END IF;
END $$;
