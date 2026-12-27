DO $$
DECLARE
    main_id uuid := 'eb510000-0000-4000-8000-000000000001';
BEGIN
    IF NOT EXISTS (SELECT FROM account_export WHERE id = 976003 AND status = 'EXPIRED' AND payload IS NULL)
    THEN RAISE EXCEPTION 'The download with the old instructions is still available'; END IF;
    IF (SELECT array_agg(text ORDER BY seq) FROM conversation_entry
        WHERE conversation_id = main_id AND kind = 'ANSWER' AND created_at = '2026-10-12T09:00:00Z'
          AND payload IS NULL AND edited_at IS NULL AND (seq = 3 OR search_text = text)
          AND (redacted_at IS NOT NULL) = (seq = 6))
        IS DISTINCT FROM ARRAY['Weekly digest for 5–11 October 2026.', 'Weekly digest for 12–18 October 2026.',
            'A separate recap.', 'Weekly digest.', 'Your week in review', '', 'Failed', 'Waiting', 'Leased']
    THEN RAISE EXCEPTION 'The upgrade changed a recap, lost a date or kept an instruction'; END IF;
    IF NOT EXISTS (SELECT FROM conversation_entry WHERE conversation_id = main_id AND seq = 1
        AND slack_ts = '1791795600.000001' AND turn_id IS NULL)
    THEN RAISE EXCEPTION 'The original Slack reference is gone'; END IF;
    IF NOT EXISTS (SELECT FROM conversation_entry line JOIN conversation_entry recap USING (workspace_id, conversation_id)
            WHERE line.conversation_id = main_id AND line.seq = 2 AND line.turn_id IS NULL
              AND recap.seq = 3 AND recap.turn_id IS NOT NULL)
    THEN RAISE EXCEPTION 'The date line and the model answer cannot be distinguished'; END IF;
    IF NOT EXISTS (SELECT FROM conversation_entry p JOIN conversation c ON c.parent_entry_id = p.id
        JOIN conversation_entry q ON q.conversation_id = c.id
        WHERE p.conversation_id = main_id AND p.seq = 2 AND q.text = 'What can I try next?')
    THEN RAISE EXCEPTION 'The reply lost its parent'; END IF;
    IF (SELECT array_agg(t.status || ':' || r.stop_reason ORDER BY e.seq)
        FROM conversation_turn t JOIN agent_run r ON r.id = t.run_id JOIN conversation_entry e ON e.turn_id = t.id
        WHERE t.conversation_id = main_id AND r.kind = 'TURN' AND r.state = 'ENDED'
          AND r.leased_until IS NULL)
        IS DISTINCT FROM ARRAY['DONE:COMPLETED', 'FAILED:FAILED', 'STOPPED:CANCELLED', 'STOPPED:CANCELLED']
    THEN RAISE EXCEPTION 'An earlier turn was changed or a pending one can still run'; END IF;
END $$;
