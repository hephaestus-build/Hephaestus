-- Suspended workspaces of the previous release: GitHub alone suspended the first, an admin the second, both the third,
-- and the fourth has no recorded cause. The display name is the status that the upgrade must give. The starting schema
-- records no cause, so the upgrade leaves all four suspended there. A release that has the change set activated the
-- first itself.
DO $$
DECLARE
    provider_column text := (SELECT column_name FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'workspace'
          AND column_name IN ('paused_by_provider_at', 'suspended_by_provider_at'));
    admin_column text := (SELECT column_name FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'workspace'
          AND column_name IN ('paused_by_admin_at', 'suspended_by_admin_at'));
BEGIN
    INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
    SELECT id, 'github-suspension-' || id, 'SUSPENDED', 'github-suspension-' || id, 'ORG', 'SUSPENDED'
    FROM generate_series(983201, 983204) AS id;
    IF admin_column IS NOT NULL THEN
        EXECUTE format('UPDATE workspace SET %I = now() WHERE id IN (983202, 983203)', admin_column);
        UPDATE workspace SET display_name = 'ACTIVE' WHERE id = 983201;
        IF provider_column IS NOT NULL THEN
            EXECUTE format('UPDATE workspace SET %I = now() WHERE id IN (983201, 983203)', provider_column);
        ELSE
            UPDATE workspace SET status = 'ACTIVE' WHERE id = 983201;
        END IF;
    END IF;
END
$$;
