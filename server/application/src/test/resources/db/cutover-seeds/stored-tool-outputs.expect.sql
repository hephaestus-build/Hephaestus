-- Each result of a context tool holds its note and no output, and each summary holds the marker and its range. The
-- redacted result and the result that Hephaestus shows are as they were.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (n, redacted, text, words, message_keys, rest) AS (
            VALUES (12, false, '', '[read team.json, read at Thu 2026-10-08 07:00 UTC. This result is from an earlier turn and may be out of date; read it again for current data.]',
                    'content durationMs isError role timestamp toolCallId toolName', NULL),
                   (13, false, '', '[fetch_context, run at an earlier time. This result is from an earlier turn; read the context folder for current data.]',
                    'content isError role toolCallId toolName', NULL),
                   (14, true, '', NULL, 'content role toolCallId toolName', NULL),
                   (15, false, '', 'Shown.', 'content role toolCallId toolName', NULL),
                   (16, false, '[This summary could quote tool outputs that are no longer stored. Read the sources again for current data.]',
                    '[This summary could quote tool outputs that are no longer stored. Read the sources again for current data.]',
                    NULL, 'shown 11 14'),
                   (21, false, '[This summary could quote tool outputs that are no longer stored. Read the sources again for current data.]',
                    '[This summary could quote tool outputs that are no longer stored. Read the sources again for current data.]',
                    NULL, 'shown')),
        actual AS (
            SELECT right(id::text, 2)::int, redacted_at IS NOT NULL, text,
                   coalesce(payload ->> 'summary', payload #>> '{message,content,0,text}'),
                   (SELECT string_agg(key, ' ' ORDER BY key COLLATE "C")
                    FROM jsonb_object_keys(payload -> 'message') AS key),
                   nullif(concat_ws(' ', payload ->> 'firstKeptEntryId', payload ->> 'fromSeq', payload ->> 'toSeq'), '')
            FROM conversation_entry
            WHERE workspace_id = 974001 AND kind <> 'ANSWER')
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'A seeded entry does not hold exactly its note, its marker or its earlier words';
    END IF;
END
$$;
