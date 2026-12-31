-- One row in each table that no code of this release reads by name: the queue of old boards, the sandbox of a run, the public
-- key of an attempt, and the receipt and the input of the job in open-review.sql. The number 98979897 is in every row, so a
-- search finds a row that is left or copied.
SET session_replication_role = replica;
INSERT INTO mentor_board_owner (workspace_id, board_id) VALUES (9801, 98979897);
INSERT INTO mentor_request (id, kind, event_id, review_id, workspace_id, board_id, version, state, opened_at, deadline)
VALUES ('00000000-0000-4000-8000-0000000098b1', 'REVIEW', '00000000-0000-4000-8000-0000000098b2',
    '00000000-0000-4000-8000-0000000098b3', 9801, 98979897, 1, 'RUNNING', now(), now() + interval '1 hour');
INSERT INTO mentor_event (id, kind, disposition, request_id, workspace_id, board_id, review_id, job_id, admission_digest,
    occurred_at, received_at)
VALUES ('00000000-0000-4000-8000-0000000098b2', 'REVIEW_SEALED', 'OPENED', '00000000-0000-4000-8000-0000000098b1', 9801,
    98979897, '00000000-0000-4000-8000-0000000098b3', '00000000-0000-4000-8000-0000000098b4', repeat('a', 64), now(), now());
INSERT INTO mentor_attempt (id, request_id, request_version, workspace_id, board_id, work_class, state, claims, lease_epoch,
    lease_token, leased_until, due_at, deadline, created_at)
VALUES ('00000000-0000-4000-8000-0000000098b5', '00000000-0000-4000-8000-0000000098b1', 1, 9801, 98979897, 'BACKGROUND',
    'LEASED', 1, 1, '00000000-0000-4000-8000-0000000098b6', now(), now(), now() + interval '1 hour', now());
INSERT INTO mentor_attempt_basis (attempt_id, workspace_id, board_id, recorded_at)
VALUES ('00000000-0000-4000-8000-0000000098b5', 9801, 98979897, now());
INSERT INTO mentor_attempt_basis_edge (attempt_id, ordinal, workspace_id, board_id, kind, ref_id)
VALUES ('00000000-0000-4000-8000-0000000098b5', 0, 9801, 98979897, 'REVIEW', '00000000-0000-4000-8000-0000000098b3');
INSERT INTO agent_sandbox (id, workspace_id, subject_key, kind, claim_name, state, shutdown_at)
VALUES ('00000000-0000-4000-8000-0000000098b7', 9801, 'review:98979897', 'REVIEW', 'invented-98979897', 'READY',
    now() + interval '1 hour');
INSERT INTO attempt_public_key (kid, not_after, public_key) VALUES ('invented-98979897', now() + interval '1 hour', '\x01');
INSERT INTO person_evidence_copy (id, workspace_id, job_id, state, payload)
VALUES ('00000000-0000-4000-8000-0000000098b8', 9801, '00000000-0000-4000-8000-0000000097c2', 'READY', '{"repositories": [98979897]}');
INSERT INTO review_attempt_input (id, workspace_id, job_id, copy_id, path, sha256, permissions, content)
VALUES ('00000000-0000-4000-8000-0000000098b9', 9801, '00000000-0000-4000-8000-0000000097c2',
    '00000000-0000-4000-8000-0000000098b8', '98979897.json', repeat('a', 64), 'rw-------', '\x01');
RESET session_replication_role;
