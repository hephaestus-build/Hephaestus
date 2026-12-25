-- A conversation of the previous release and its thread. The conversation stored the output of a read with details, a
-- fetch_context result whose call names no such id, a redacted result, a result that Hephaestus shows, and a summary.
-- The thread stored a summary of a failed turn, whose tool results no release stores. A release that has the change set
-- stores the converted rows itself.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (974001, 'stored-tool-outputs', 'Stored tool outputs', 'stored-tool-outputs', 'ORG', 'ACTIVE');
INSERT INTO account (id, display_name) VALUES (974001, 'Stored tool outputs');
INSERT INTO conversation (id, created_at, last_activity_at, account_id, workspace_id)
VALUES ('00000000-0000-0000-0000-000000974001', now(), now(), 974001, 974001);
DO $$
DECLARE
    converted boolean := EXISTS (SELECT FROM databasechangelog WHERE id = '1798131600000-2');
    marker text := '[This summary could quote tool outputs that are no longer stored. Read the sources again for current data.]';
    summary text := CASE WHEN converted THEN marker ELSE 'The seeded output says that Alex is away.' END;
BEGIN
    INSERT INTO conversation_entry (id, conversation_id, created_at, kind, payload, redacted_at, seq, surface, text,
                                    workspace_id, account_id)
    SELECT ('00000000-0000-0000-0000-0000009740' || n)::uuid, '00000000-0000-0000-0000-000000974001', now(), kind,
           payload::jsonb, CASE WHEN n = 14 THEN timestamptz '2026-10-09T00:00:00Z' END, n, 'APP',
           CASE WHEN kind = 'SUMMARY' THEN summary ELSE '' END, 974001, 974001
    FROM (VALUES
        (11, 'ANSWER', '{"type": "message", "id": "call", "message": {"role": "assistant", "content": [
            {"type": "toolCall", "id": "read-1", "name": "read", "arguments": {"path": "team.json"}}]}}'),
        (12, 'TOOL_RESULT', CASE WHEN converted THEN
            '{"type": "message", "id": "read", "message": {"role": "toolResult", "toolCallId": "read-1",
              "toolName": "read", "isError": false, "timestamp": 1791442800000, "durationMs": 42, "content": [
              {"type": "text", "text": "[read team.json, read at Thu 2026-10-08 07:00 UTC. This result is from an earlier turn and may be out of date; read it again for current data.]"}]}}'
            ELSE
            '{"type": "message", "id": "read", "message": {"role": "toolResult", "toolCallId": "read-1",
              "toolName": "read", "isError": false, "timestamp": 1791442800000, "durationMs": 42,
              "details": {"truncation": "a seeded output"}, "content": [{"type": "text", "text": "a seeded output"}]}}'
            END),
        (13, 'TOOL_RESULT', CASE WHEN converted THEN
            '{"type": "message", "id": "fetch", "message": {"role": "toolResult", "toolCallId": "fetch-1",
              "toolName": "fetch_context", "isError": false, "content": [
              {"type": "text", "text": "[fetch_context, run at an earlier time. This result is from an earlier turn; read the context folder for current data.]"}]}}'
            ELSE
            '{"type": "message", "id": "fetch", "message": {"role": "toolResult", "toolCallId": "fetch-1",
              "toolName": "fetch_context", "isError": false, "content": [{"type": "text", "text": "a seeded output"}]}}'
            END),
        (14, 'TOOL_RESULT', '{"type": "message", "id": "redacted", "message": {"role": "toolResult",
            "toolCallId": "read-1", "toolName": "read", "content": []}}'),
        (15, 'TOOL_RESULT', '{"type": "message", "id": "shown", "message": {"role": "toolResult",
            "toolCallId": "show-1", "toolName": "show_feedback", "content": [{"type": "text", "text": "Shown."}]}}'),
        (16, 'SUMMARY', jsonb_build_object('type', 'compaction', 'id', 'summary', 'summary', summary,
            'firstKeptEntryId', 'shown', 'fromSeq', 11, 'toSeq', 14)::text)) AS seeded (n, kind, payload);
    INSERT INTO conversation (id, created_at, last_activity_at, parent_conversation_id, parent_entry_id, account_id,
                              workspace_id)
    VALUES ('00000000-0000-0000-0000-000000974002', now(), now(), '00000000-0000-0000-0000-000000974001',
            '00000000-0000-0000-0000-000000974015', 974001, 974001);
    INSERT INTO conversation_entry (id, conversation_id, created_at, kind, payload, seq, surface, text, workspace_id,
                                    account_id)
    VALUES ('00000000-0000-0000-0000-000000974021', '00000000-0000-0000-0000-000000974002', now(), 'SUMMARY',
            jsonb_build_object('type', 'compaction', 'id', 'thread', 'summary', summary, 'firstKeptEntryId', 'shown'),
            1, 'APP', summary, 974001, 974001);
END
$$;
