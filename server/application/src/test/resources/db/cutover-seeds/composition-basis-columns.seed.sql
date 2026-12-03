-- Composition bases of the previous release that keep their staged captures and their tool trace in their payload: one
-- with both, one with neither, one with only staged captures, one whose payload has another key beside a trace, and one
-- whose trace is a JSON null, which the previous release read as an empty trace. The
-- conversion moves each list, unchanged, into its own column, and the payload keeps its files and every other key. The
-- bases name jobs that this seed does not write, so the seed writes them with the foreign keys off.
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
                   "arguments": {"summary": "Grüße – a checked draft"}, "outcome": "checked", "draftId": "d1"}]'),
               ('00000000-0000-0000-0000-000000979512', 979500, 0, repeat('a', 64), repeat('b', 64), 2,
                '00000000-0000-0000-0000-000000979523', now() + interval '1 day',
                '{"files": {"INDEX.json": "e30="}}', '[]', '[]'),
               ('00000000-0000-0000-0000-000000979513', 979500, 0, repeat('a', 64), repeat('b', 64), 2,
                '00000000-0000-0000-0000-000000979524', now() + interval '1 day',
                '{"files": {"INDEX.json": "e30="}}',
                '[{"copyId": "00000000-0000-0000-0000-000000979525", "attempt": 0}]', '[]'),
               ('00000000-0000-0000-0000-000000979514', 979500, 0, repeat('a', 64), repeat('b', 64), 2,
                '00000000-0000-0000-0000-000000979526', now() + interval '1 day',
                '{"files": {"INDEX.json": "e30="}, "meta": {"kept": true}}', '[]',
                '[{"attempt": 2, "callId": "publish", "tool": "publish_package", "destination": "PRACTICE_PAGE",
                   "published": true, "draftId": "d2", "cut": true}]'),
               ('00000000-0000-0000-0000-000000979515', 979500, 0, repeat('a', 64), repeat('b', 64), 2,
                '00000000-0000-0000-0000-000000979527', now() + interval '1 day',
                '{"files": {"INDEX.json": "e30="}}', '[]', '[]');
    ELSE
        INSERT INTO review_composition_basis (job_id, workspace_id, admission_attempt, admission_digest, basis_digest,
                                              basis_version, copy_id, expires_at, payload)
        VALUES ('00000000-0000-0000-0000-000000979511', 979500, 0, repeat('a', 64), repeat('b', 64), 2,
                '00000000-0000-0000-0000-000000979521', now() + interval '1 day',
                '{"files": {"INDEX.json": "e30="},
                  "copies": [{"copyId": "00000000-0000-0000-0000-000000979522", "attempt": 1}],
                  "tools": [{"attempt": 1, "callId": "check", "tool": "check_package", "destination": "ON_WORK",
                             "arguments": {"summary": "Grüße – a checked draft"}, "outcome": "checked",
                             "draftId": "d1"}]}'),
               ('00000000-0000-0000-0000-000000979512', 979500, 0, repeat('a', 64), repeat('b', 64), 2,
                '00000000-0000-0000-0000-000000979523', now() + interval '1 day',
                '{"files": {"INDEX.json": "e30="}}'),
               ('00000000-0000-0000-0000-000000979513', 979500, 0, repeat('a', 64), repeat('b', 64), 2,
                '00000000-0000-0000-0000-000000979524', now() + interval '1 day',
                '{"files": {"INDEX.json": "e30="},
                  "copies": [{"copyId": "00000000-0000-0000-0000-000000979525", "attempt": 0}]}'),
               ('00000000-0000-0000-0000-000000979514', 979500, 0, repeat('a', 64), repeat('b', 64), 2,
                '00000000-0000-0000-0000-000000979526', now() + interval '1 day',
                '{"files": {"INDEX.json": "e30="}, "meta": {"kept": true},
                  "tools": [{"attempt": 2, "callId": "publish", "tool": "publish_package",
                             "destination": "PRACTICE_PAGE", "published": true, "draftId": "d2", "cut": true}]}'),
               ('00000000-0000-0000-0000-000000979515', 979500, 0, repeat('a', 64), repeat('b', 64), 2,
                '00000000-0000-0000-0000-000000979527', now() + interval '1 day',
                '{"files": {"INDEX.json": "e30="}, "tools": null}');
    END IF;
END
$$;
RESET session_replication_role;
