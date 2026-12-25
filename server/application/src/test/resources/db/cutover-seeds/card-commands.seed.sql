-- Commands that people confirmed on the cards of their feedback: 1 and 2 are open, 3 is done and 4 is refused. The
-- commands name a workspace and feedback that this seed does not write, so the seed writes them with the foreign keys
-- off. A release that has the change set refuses an open command, so there the seed stores 1 and 2 as ended.
SET session_replication_role = replica;
INSERT INTO card_command (operation_id, workspace_id, feedback_id, copy_feedback_id, command, state, reason,
                          confirmed_at, settled_at)
SELECT ('00000000-0000-0000-0000-00000097980' || n)::uuid, 979800,
       ('00000000-0000-0000-0000-00000097981' || n)::uuid, ('00000000-0000-0000-0000-00000097982' || n)::uuid,
       command, CASE WHEN converted AND state = 'PENDING' THEN 'ENDED' ELSE state END, reason, timestamptz '2026-10-01T00:00:00Z',
       CASE WHEN converted OR state <> 'PENDING' THEN timestamptz '2026-10-02T00:00:00Z' END
FROM (VALUES (1, 'WITHDRAW', 'PENDING', NULL),
             (2, 'POST_EXACT', 'PENDING', NULL),
             (3, 'WITHDRAW', 'DONE', NULL),
             (4, 'POST_EXACT', 'REFUSED', 'DEADLINE')) AS seeded (n, command, state, reason),
     (SELECT EXISTS (SELECT FROM databasechangelog WHERE id = '1798171986000-1')) AS release (converted);
RESET session_replication_role;
