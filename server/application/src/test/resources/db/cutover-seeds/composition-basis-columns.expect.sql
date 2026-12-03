-- Each basis keeps its staged captures and its tool trace, unchanged, in their own columns, and its payload keeps its
-- files and every other key.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (job_id, payload, copies, tools) AS (
            VALUES ('00000000-0000-0000-0000-000000979511'::uuid, '{"files": {"INDEX.json": "e30="}}'::jsonb,
                    '[{"copyId": "00000000-0000-0000-0000-000000979522", "attempt": 1}]'::jsonb,
                    '[{"attempt": 1, "callId": "check", "tool": "check_package", "destination": "ON_WORK",
                       "arguments": {"summary": "Grüße – a checked draft"}, "outcome": "checked",
                       "draftId": "d1"}]'::jsonb),
                   ('00000000-0000-0000-0000-000000979512'::uuid, '{"files": {"INDEX.json": "e30="}}'::jsonb,
                    '[]'::jsonb, '[]'::jsonb),
                   ('00000000-0000-0000-0000-000000979513'::uuid, '{"files": {"INDEX.json": "e30="}}'::jsonb,
                    '[{"copyId": "00000000-0000-0000-0000-000000979525", "attempt": 0}]'::jsonb, '[]'::jsonb),
                   ('00000000-0000-0000-0000-000000979514'::uuid,
                    '{"files": {"INDEX.json": "e30="}, "meta": {"kept": true}}'::jsonb, '[]'::jsonb,
                    '[{"attempt": 2, "callId": "publish", "tool": "publish_package", "destination": "PRACTICE_PAGE",
                       "published": true, "draftId": "d2", "cut": true}]'::jsonb),
                   ('00000000-0000-0000-0000-000000979515'::uuid, '{"files": {"INDEX.json": "e30="}}'::jsonb,
                    '[]'::jsonb, '[]'::jsonb)),
        actual AS (
            SELECT job_id, payload, copies, tools FROM review_composition_basis
            WHERE job_id IN (SELECT job_id FROM expected))
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded composition bases did not move their copies and traces into their columns unchanged';
    END IF;
END
$$;
