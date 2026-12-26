-- Team workspaces of the previous release: one with the time of its catalog copy (979701), one that never got a copy
-- (979702), and one that was purged after it got its copy (979703). The conversion gives each its row of practice
-- settings with the same time, or with no time. The workspaces are not active, so no job of the upgraded release works
-- on them.
DO $$
BEGIN
    IF to_regclass('public.practice_settings') IS NOT NULL THEN
        -- A release that already has the table writes the row itself.
        INSERT INTO workspace (id, account_login, account_type, display_name, slug, status)
        VALUES (979701, 'practice-settings-copied', 'ORG', 'Copied', 'practice-settings-copied', 'SUSPENDED'),
               (979702, 'practice-settings-none', 'ORG', 'No copy', 'practice-settings-none', 'SUSPENDED'),
               (979703, 'practice-settings-purged', 'ORG', 'Purged', 'practice-settings-purged', 'PURGED');
        INSERT INTO practice_settings (workspace_id, version, catalog_installed_at)
        VALUES (979701, 0, '2026-11-03 08:15:30.123456+00'),
               (979702, 0, NULL),
               (979703, 0, '2026-10-01 12:00:00+00');
    ELSE
        INSERT INTO workspace (id, account_login, account_type, display_name, slug, status,
                               practice_catalog_installed_at)
        VALUES (979701, 'practice-settings-copied', 'ORG', 'Copied', 'practice-settings-copied', 'SUSPENDED',
                '2026-11-03 08:15:30.123456+00'),
               (979702, 'practice-settings-none', 'ORG', 'No copy', 'practice-settings-none', 'SUSPENDED', NULL),
               (979703, 'practice-settings-purged', 'ORG', 'Purged', 'practice-settings-purged', 'PURGED',
                '2026-10-01 12:00:00+00');
    END IF;
END
$$;
