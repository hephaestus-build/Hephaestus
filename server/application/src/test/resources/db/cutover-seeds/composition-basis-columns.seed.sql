-- A composition basis of the previous release that keeps its staged captures and its tool trace in its payload. The
-- conversion moves both, unchanged, into columns of their own, and the payload keeps only its files. The basis names a
-- job that this seed does not write, so the seed writes it with the foreign keys off.
SET session_replication_role = replica;
DO $$
BEGIN
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'review_composition_basis' AND column_name = 'tools') THEN
        -- A release that already has the columns writes them itself.
        INSERT INTO review_composition_basis (job_id, workspace_id, admission_attempt, admission_digest, basis_digest,
                                              basis_version, copy_id, expires_at, payload, copies, tools)
        VALUES ('00000000-0000-0000-0000-000000979511', 979500, 0, repeat('a', 64), repeat('b', 64), 2,
                '00000000-0000-0000-0000-000000979521', now() + interval '1 day',
                '{"files": {"INDEX.json": "e30="}}',
                '[{"copyId": "00000000-0000-0000-0000-000000979522", "attempt": 1}]',
                '[{"attempt": 1, "callId": "check", "tool": "check_package", "destination": "ON_WORK",
                   "arguments": {"summary": "Grüße – a checked draft"}, "outcome": "checked", "draftId": "d1"}]');
    ELSE
        INSERT INTO review_composition_basis (job_id, workspace_id, admission_attempt, admission_digest, basis_digest,
                                              basis_version, copy_id, expires_at, payload)
        VALUES ('00000000-0000-0000-0000-000000979511', 979500, 0, repeat('a', 64), repeat('b', 64), 2,
                '00000000-0000-0000-0000-000000979521', now() + interval '1 day',
                '{"files": {"INDEX.json": "e30="},
                  "copies": [{"copyId": "00000000-0000-0000-0000-000000979522", "attempt": 1}],
                  "tools": [{"attempt": 1, "callId": "check", "tool": "check_package", "destination": "ON_WORK",
                             "arguments": {"summary": "Grüße – a checked draft"}, "outcome": "checked",
                             "draftId": "d1"}]}');
    END IF;
END
$$;
RESET session_replication_role;
