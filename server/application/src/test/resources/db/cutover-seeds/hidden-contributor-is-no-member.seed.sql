-- Membership rows of the previous release: the choice to hide a contributor, with and without an audit record of that
-- choice, and memberships that are current, that ended later, or that have an audit record of their role. Two more
-- memberships ended at once: one an hour after the recorded choice, and one in a workspace without a recorded choice.
-- Two others ended in the second of the recorded choice: one after an hour, and one whose role a person decided.
-- The rows name workspaces and accounts that this seed does not write, so it writes them with the foreign keys off.
SET session_replication_role = replica;
INSERT INTO membership (workspace_id, account_id, role, hidden, joined_at, left_at)
VALUES (979600, 979601, 'MEMBER', true, '2026-12-01T10:00:00.000Z', '2026-12-01T10:00:00.004Z'),
       (979600, 979602, 'MEMBER', false, '2026-12-01T10:00:00.000Z', '2026-12-01T10:00:00.004Z'),
       (979600, 979603, 'MEMBER', true, '2026-12-01T10:00:00Z', NULL),
       (979600, 979604, 'MEMBER', true, '2026-12-01T10:00:00Z', '2026-12-02T10:00:00Z'),
       (979600, 979605, 'ADMIN', false, '2026-12-01T10:00:00.000Z', '2026-12-01T10:00:00.004Z'),
       (979600, 979606, 'MEMBER', false, '2026-12-01T10:00:00.000Z', '2026-12-01T10:00:00.004Z'),
       (979600, 979607, 'MEMBER', false, '2026-12-01T10:00:00.000Z', '2026-12-01T10:00:00.004Z'),
       (979600, 979608, 'MEMBER', false, '2026-12-01T11:00:00.000Z', '2026-12-01T11:00:00.004Z'),
       (979600, 979609, 'MEMBER', false, '2026-12-01T09:00:00.000Z', '2026-12-01T10:00:00.004Z'),
       (979600, 979611, 'ADMIN', false, '2026-12-01T10:00:00.000Z', '2026-12-01T10:00:00.004Z'),
       (979610, 979601, 'MEMBER', false, '2026-12-01T10:00:00.000Z', '2026-12-01T10:00:00.004Z');
INSERT INTO config_audit_event (occurred_at, workspace_id, actor_kind, entity_type, entity_id, action, changed_keys)
VALUES ('2026-12-01T10:00:00.006Z', 979600, 'USER', 'WORKSPACE_VISIBILITY', '979600', 'UPDATED', '{contributorHidden}');
INSERT INTO config_audit_event (workspace_id, actor_kind, entity_type, entity_id, action, changed_keys)
VALUES (979600, 'USER', 'WORKSPACE_ROLE', '979602', 'UPDATED', '{hidden}'),
       (979600, 'SYSTEM', 'WORKSPACE_ROLE', '979606', 'CREATED', '{hidden,role}'),
       (979600, 'USER', 'WORKSPACE_ROLE', '979607', 'UPDATED', '{role}');
DO $$
BEGIN
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'membership' AND column_name = 'role_source') THEN
        -- The baseline does not know who decided a role, so the row stays an admin's there.
        UPDATE membership SET role = 'MEMBER', role_source = 'PERSON' WHERE workspace_id = 979600 AND account_id = 979611;
    END IF;
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'membership' AND column_name = 'never_joined') THEN
        -- A release that already has the column writes it itself.
        UPDATE membership SET never_joined = true WHERE workspace_id = 979600 AND account_id IN (979601, 979602);
    END IF;
END
$$;
RESET session_replication_role;
