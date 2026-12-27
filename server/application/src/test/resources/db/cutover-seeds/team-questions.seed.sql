-- A paused workspace with a waiting question, an in-flight one and an earlier answer.
DO $$
DECLARE
    team uuid := 'eb520000-0000-4000-8000-000000000001';
    review_key uuid := 'eb520000-0000-4000-8000-000000000002';
    thread uuid := 'eb520000-0000-4000-8000-000000000003';
    message uuid;
    source_key uuid;
    request_key uuid;
    previous boolean := NOT EXISTS (SELECT FROM information_schema.columns WHERE table_schema = 'public'
        AND table_name = 'team_message' AND column_name = 'question_closure');
    notice text := 'Hephaestus no longer answers questions in team reviews. Ask in your own conversation.';
BEGIN
    INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
    VALUES (976101, 'earlier-team-questions', 'Review history', 'review-history', 'ORG', 'SUSPENDED');
    INSERT INTO account (id, display_name, status) VALUES (976102, 'A member', 'ACTIVE');
    INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (976101, 976102, 'MEMBER', 'PERSON');
    INSERT INTO project_team (id, workspace_id, name, created_at) VALUES (team, 976101, 'Earlier team', now());
    INSERT INTO project_team_member (id, workspace_id, team_id, account_id, joined_at)
    VALUES (gen_random_uuid(), 976101, team, 976102, now());
    INSERT INTO item (id, workspace_id, kind, source_id) VALUES (976101, 976101, 'team.board', 976101);
    INSERT INTO review (id, workspace_id, item_id, kind, item_version, origin, status, stop_reason, ordered_at,
                        completed_at, version_kind, audience, audience_team_id)
    VALUES (review_key, 976101, 976101, 'ITEM', gen_random_uuid()::text, 'REQUEST', 'FAILED',
            'EXECUTION_FAILED', now(), now(), 'SUBMITTED_VERSION', 'TEAM', team);
    INSERT INTO team_thread (id, workspace_id, team_id, review_id, kind, last_seq, created_at)
    VALUES (thread, 976101, team, review_key, 'REVIEW', 4, now());

    FOR n IN 1..3 LOOP
        message := gen_random_uuid();
        source_key := gen_random_uuid();
        request_key := gen_random_uuid();
        IF previous THEN
            INSERT INTO team_message (id, workspace_id, team_id, thread_id, seq, kind, author_account_id, body, created_at)
            VALUES (message, 976101, team, thread, n, 'MEMBER', 976102, 'Question ' || n, now());
        ELSE
            INSERT INTO team_message (id, workspace_id, team_id, thread_id, seq, kind, author_account_id, body, created_at,
                                      question_closure)
            VALUES (message, 976101, team, thread, n, 'MEMBER', 976102, 'Question ' || n, now(),
                    CASE WHEN n <> 3 THEN notice END);
        END IF;
        INSERT INTO mentor_source (id, account_id, workspace_id, owner_kind, team_id, review_id, container_id,
                                   native_message_id, producer, revision, state, transport)
        VALUES (source_key, 976102, 976101, 'TEAM', team, review_key, thread::text, message::text, 'MENTOR', '1', 'LIVE', 'APP');
        INSERT INTO mentor_request (id, account_id, workspace_id, owner_kind, team_id, review_id, source_id, kind,
                                    version, audience_transport, audience_container_id, scope_account_generation,
                                    scope_reader_epoch, scope_consent_epoch, scope_authority, admitted_revision,
                                    admitted_source_ref, opened_at, deadline, state, settled_at, end_reason)
        VALUES (request_key, 976102, 976101, 'TEAM', team, review_key, source_key, 'MESSAGE', 1, 'APP', thread::text,
                0, 0, 0, 'PERSONAL', '1', message::text, now(), now() + interval '1 day',
                CASE WHEN n = 3 THEN 'ANSWERED' WHEN NOT previous THEN 'STOPPED' WHEN n = 1 THEN 'OPEN' ELSE 'RUNNING' END,
                CASE WHEN n = 3 OR NOT previous THEN now() END,
                CASE WHEN n <> 3 AND NOT previous THEN 'STOPPED' END);
        IF n = 3 THEN
            INSERT INTO team_message (id, workspace_id, team_id, thread_id, seq, kind, request_id, status, body,
                                      body_digest, created_at)
            VALUES (gen_random_uuid(), 976101, team, thread, 4, 'ANSWER', request_key, 'COMPOSED', 'An earlier answer',
                    encode(sha256('An earlier answer'::bytea), 'hex'), now());
        ELSE
            INSERT INTO mentor_attempt (id, account_id, workspace_id, owner_kind, team_id, request_id, request_version,
                    work_class, state, claims, lease_epoch, lease_token, leased_until, due_at, deadline, created_at, ended_at, end_reason)
            VALUES (gen_random_uuid(), 976102, 976101, 'TEAM', team, request_key, 1, 'INTERACTIVE',
                    CASE WHEN NOT previous THEN 'ENDED' WHEN n = 1 THEN 'QUEUED' ELSE 'LEASED' END,
                    n - 1, n - 1, CASE WHEN previous AND n = 2 THEN gen_random_uuid() END,
                    CASE WHEN previous AND n = 2 THEN now() + interval '1 minute' END, now(), now() + interval '1 day', now(),
                    CASE WHEN NOT previous THEN now() END, CASE WHEN NOT previous THEN 'FENCED' END);
        END IF;
    END LOOP;
END $$;
