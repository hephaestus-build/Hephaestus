-- The basis keeps its staged captures and its tool trace, unchanged, in their own columns, and its payload holds only
-- its files.
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM review_composition_basis
        WHERE job_id = '00000000-0000-0000-0000-000000979511'
          AND copies = '[{"copyId": "00000000-0000-0000-0000-000000979522", "attempt": 1}]'::jsonb
          AND tools = '[{"attempt": 1, "callId": "check", "tool": "check_package", "destination": "ON_WORK",
                         "arguments": {"summary": "Grüße – a checked draft"}, "outcome": "checked",
                         "draftId": "d1"}]'::jsonb
          AND payload = '{"files": {"INDEX.json": "e30="}}'::jsonb) THEN
        RAISE EXCEPTION 'The seeded composition basis did not move its copies and its trace into their columns unchanged';
    END IF;
END
$$;
