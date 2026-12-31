-- Invented rows on the schema of 1.0.0-rc.31. No row comes from a real installation.
-- Each block is one stored kind of the conversion table.
INSERT INTO account (id, display_name, status) VALUES
    (9811, 'Invented Ada', 'ACTIVE'), (9812, 'Invented Ben', 'ACTIVE'), (9813, 'Invented Cy', 'ACTIVE');
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status, kind, personal_account_id) VALUES
    (9801, 'rehearsal-team', 'Rehearsal team', 'rehearsal-team', 'ORG', 'ACTIVE', 'TEAM', NULL),
    (9802, 'me--abcdefghijklmnop', 'Ada', 'me--abcdefghijklmnop', 'USER', 'ACTIVE', 'PERSONAL', 9811);

-- Goals: one with words, one forgotten. rc.31 has no workspace choice.
INSERT INTO personal_goal (account_id, goal_id, words, revision) VALUES
    (9811, '00000000-0000-4000-8000-000000009811', 'Write smaller pull requests.', 3),
    (9812, '00000000-0000-4000-8000-000000009812', NULL, 2);
INSERT INTO mentor_check_in (id, account_id, request_id, goal_id, weekday, local_time, time_zone, state, revision, created_at, updated_at) VALUES
    ('00000000-0000-4000-8000-000000009821', 9811, '00000000-0000-4000-8000-000000009822',
     '00000000-0000-4000-8000-000000009811', 'MONDAY', '09:00', 'Europe/Berlin', 'ACTIVE', 1, now(), now());

-- Conversations: a main with a thread in a team workspace, a main in a personal workspace, a Slack DM of a second person.
INSERT INTO conversation (id, created_at, last_activity_at, account_id, workspace_id, last_read_at, cleared_through,
                          slack_team_id, slack_user_id, slack_channel_id) VALUES
    ('00000000-0000-4000-8000-0000000098a1', '2026-12-01T10:00:00Z', '2026-12-02T10:00:00Z', 9811, 9801,
     '2026-12-02T09:00:00Z', '2026-12-01T10:00:30Z', NULL, NULL, NULL),
    ('00000000-0000-4000-8000-0000000098a2', '2026-12-03T10:00:00Z', '2026-12-03T10:05:00Z', 9811, 9802, NULL, NULL, NULL, NULL, NULL),
    ('00000000-0000-4000-8000-0000000098a3', '2026-12-04T10:00:00Z', '2026-12-04T10:05:00Z', 9812, 9801, NULL, NULL,
     'T0INVENTED', 'U0INVENTED', 'D0INVENTED');
INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch, stop_reason, started_at, ended_at) VALUES
    ('00000000-0000-4000-8000-0000000098b1', 9801, 'TURN', 'INTERACTIVE', 'conversation:00000000-0000-4000-8000-0000000098a1', 'ENDED', 1, 1, 'COMPLETED', '2026-12-01T10:01:00Z', '2026-12-01T10:02:00Z'),
    ('00000000-0000-4000-8000-0000000098b2', 9801, 'TURN', 'INTERACTIVE', 'conversation:00000000-0000-4000-8000-0000000098a1', 'ENDED', 2, 2, 'FAILED', '2026-12-02T09:01:00Z', '2026-12-02T09:02:00Z'),
    ('00000000-0000-4000-8000-0000000098b3', 9802, 'DIGEST', 'BACKGROUND', 'conversation:00000000-0000-4000-8000-0000000098a2', 'ENDED', 1, 1, 'COMPLETED', '2026-12-03T10:01:00Z', '2026-12-03T10:02:00Z'),
    ('00000000-0000-4000-8000-0000000098b4', 9801, 'TURN', 'INTERACTIVE', 'conversation:00000000-0000-4000-8000-0000000098a3', 'ENDED', 1, 1, 'COMPLETED', '2026-12-04T10:01:00Z', '2026-12-04T10:02:00Z');
INSERT INTO conversation_turn (id, conversation_id, workspace_id, account_id, created_at, request_id, status, surface, run_id,
                               attempt, started_at, finished_at, error) VALUES
    ('00000000-0000-4000-8000-0000000098c1', '00000000-0000-4000-8000-0000000098a1', 9801, 9811, '2026-12-01T10:01:00Z', 'rehearsal-request-1', 'DONE', 'APP', '00000000-0000-4000-8000-0000000098b1', 1, '2026-12-01T10:01:00Z', '2026-12-01T10:02:00Z', NULL),
    ('00000000-0000-4000-8000-0000000098c2', '00000000-0000-4000-8000-0000000098a1', 9801, 9811, '2026-12-02T09:01:00Z', 'rehearsal-request-2', 'FAILED', 'APP', '00000000-0000-4000-8000-0000000098b2', 2, '2026-12-02T09:01:00Z', '2026-12-02T09:02:00Z', 'The model did not answer.'),
    ('00000000-0000-4000-8000-0000000098c3', '00000000-0000-4000-8000-0000000098a2', 9802, 9811, '2026-12-03T10:01:00Z', 'rehearsal-request-3', 'DONE', 'SYSTEM', '00000000-0000-4000-8000-0000000098b3', 1, '2026-12-03T10:01:00Z', '2026-12-03T10:02:00Z', NULL),
    ('00000000-0000-4000-8000-0000000098c4', '00000000-0000-4000-8000-0000000098a3', 9801, 9812, '2026-12-04T10:01:00Z', 'rehearsal-request-4', 'DONE', 'SLACK', '00000000-0000-4000-8000-0000000098b4', 1, '2026-12-04T10:01:00Z', '2026-12-04T10:02:00Z', NULL);
INSERT INTO conversation_entry (id, conversation_id, workspace_id, account_id, created_at, kind, surface, seq, text, search_text,
                                turn_id, vote, edited_at, redacted_at, revision, payload, slack_ts, request_id) VALUES
    -- Cleared by the person: redacted before cleared_through, no visible reply.
    ('00000000-0000-4000-8000-0000000098d0', '00000000-0000-4000-8000-0000000098a1', 9801, 9811, '2026-12-01T10:00:10Z', 'USER', 'APP', 1, '', '', NULL, NULL, NULL, '2026-12-01T10:00:20Z', 0, NULL, NULL, NULL),
    ('00000000-0000-4000-8000-0000000098d1', '00000000-0000-4000-8000-0000000098a1', 9801, 9811, '2026-12-01T10:01:00Z', 'USER', 'APP', 2, 'How do I split this change?', 'How do I split this change?', '00000000-0000-4000-8000-0000000098c1', NULL, '2026-12-01T10:01:30Z', NULL, 1, NULL, NULL, 'rehearsal-request-1'),
    ('00000000-0000-4000-8000-0000000098d2', '00000000-0000-4000-8000-0000000098a1', 9801, 9811, '2026-12-01T10:01:10Z', 'SYSTEM', 'APP', 3, '', '', '00000000-0000-4000-8000-0000000098c1', NULL, NULL, NULL, 0, '{"type":"model_change"}', NULL, NULL),
    ('00000000-0000-4000-8000-0000000098d3', '00000000-0000-4000-8000-0000000098a1', 9801, 9811, '2026-12-01T10:01:20Z', 'TOOL_RESULT', 'APP', 4, '', '', '00000000-0000-4000-8000-0000000098c1', NULL, NULL, NULL, 0, '{"tool":"read","output":"invented"}', NULL, NULL),
    ('00000000-0000-4000-8000-0000000098d4', '00000000-0000-4000-8000-0000000098a1', 9801, 9811, '2026-12-01T10:02:00Z', 'ANSWER', 'APP', 5, 'Split it by behavior.', 'Split it by behavior.', '00000000-0000-4000-8000-0000000098c1', 'HELPFUL', NULL, NULL, 0, NULL, NULL, NULL),
    ('00000000-0000-4000-8000-0000000098d5', '00000000-0000-4000-8000-0000000098a1', 9801, 9811, '2026-12-01T12:00:00Z', 'SUMMARY', 'APP', 6, 'Earlier: a question about splitting.', '', NULL, NULL, NULL, NULL, 0, '{"type":"compaction"}', NULL, NULL),
    -- Removed by the person after the clear mark: stays as a removed message.
    ('00000000-0000-4000-8000-0000000098d6', '00000000-0000-4000-8000-0000000098a1', 9801, 9811, '2026-12-02T09:01:00Z', 'USER', 'APP', 7, '', '', '00000000-0000-4000-8000-0000000098c2', NULL, NULL, '2026-12-02T09:30:00Z', 0, NULL, NULL, 'rehearsal-request-2'),
    -- The weekly digest of rc.31: main turns it into an answer and removes its payload.
    ('00000000-0000-4000-8000-0000000098d7', '00000000-0000-4000-8000-0000000098a2', 9802, 9811, '2026-12-03T10:01:00Z', 'DIGEST', 'SYSTEM', 1, 'Weekly digest for 30 November. Read inputs/context/weekly_digest.json for it.', 'Weekly digest for 30 November.', '00000000-0000-4000-8000-0000000098c3', NULL, NULL, NULL, 0, '{"weekly":"INVENTED-PAYLOAD-MUST-NOT-ARRIVE"}', NULL, NULL),
    ('00000000-0000-4000-8000-0000000098d8', '00000000-0000-4000-8000-0000000098a2', 9802, 9811, '2026-12-03T10:02:00Z', 'ANSWER', 'SYSTEM', 2, 'This week you opened two pull requests.', 'This week you opened two pull requests.', '00000000-0000-4000-8000-0000000098c3', NULL, NULL, NULL, 0, NULL, NULL, NULL),
    ('00000000-0000-4000-8000-0000000098d9', '00000000-0000-4000-8000-0000000098a3', 9801, 9812, '2026-12-04T10:01:00Z', 'USER', 'SLACK', 1, 'Is my retry right?', 'Is my retry right?', '00000000-0000-4000-8000-0000000098c4', NULL, NULL, NULL, 0, NULL, '1700000000.000100', NULL),
    ('00000000-0000-4000-8000-0000000098da', '00000000-0000-4000-8000-0000000098a3', 9801, 9812, '2026-12-04T10:02:00Z', 'ANSWER', 'SLACK', 2, 'Yes, with a limit.', 'Yes, with a limit.', '00000000-0000-4000-8000-0000000098c4', 'NOT_HELPFUL', NULL, NULL, 0, NULL, '1700000000.000200', NULL);
-- A thread on the answer, with one reply.
INSERT INTO conversation (id, created_at, last_activity_at, account_id, workspace_id, parent_conversation_id, parent_entry_id) VALUES
    ('00000000-0000-4000-8000-0000000098a4', '2026-12-01T11:00:00Z', '2026-12-01T11:00:00Z', 9811, 9801,
     '00000000-0000-4000-8000-0000000098a1', '00000000-0000-4000-8000-0000000098d4');
INSERT INTO conversation_entry (id, conversation_id, workspace_id, account_id, created_at, kind, surface, seq, text, search_text) VALUES
    ('00000000-0000-4000-8000-0000000098db', '00000000-0000-4000-8000-0000000098a4', 9801, 9811, '2026-12-01T11:00:00Z', 'USER', 'APP', 1, 'And the tests?', 'And the tests?');
