-- Membership rows of the previous release: a current one, one that ended, and the choice to hide a contributor who never
-- was a member, with the audit record of that choice.
-- The rows name workspaces and accounts that this seed does not write, so it writes them with the foreign keys off.
SET session_replication_role = replica;
INSERT INTO membership (workspace_id, account_id, role, hidden, joined_at, left_at)
VALUES (979620, 979621, 'MEMBER', false, '2026-12-01T10:00:00Z', NULL),
       (979620, 979622, 'MEMBER', false, '2026-12-01T10:00:00Z', '2026-12-02T10:00:00Z'),
       (979620, 979623, 'MEMBER', true, '2026-12-01T10:00:00.000Z', '2026-12-01T10:00:00.004Z');
INSERT INTO config_audit_event (occurred_at, workspace_id, actor_kind, entity_type, entity_id, action, changed_keys)
VALUES ('2026-12-01T10:00:00.006Z', 979620, 'USER', 'WORKSPACE_VISIBILITY', '979620', 'UPDATED', '{contributorHidden}');
DO $$
BEGIN
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'membership' AND column_name = 'never_joined') THEN
        -- A release that already has the column writes it itself.
        UPDATE membership SET never_joined = true WHERE workspace_id = 979620 AND account_id = 979623;
    END IF;
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'membership' AND column_name = 'last_left_at') THEN
        -- The trigger of a release that already has the column writes it, and this seed runs without triggers.
        UPDATE membership SET last_left_at = left_at WHERE workspace_id = 979620 AND account_id = 979622;
    END IF;
END
$$;
RESET session_replication_role;
