-- The same display name, different choices. An empty selection still means nobody.
DO $$
BEGIN
    INSERT INTO workspace (id, account_login, account_type, display_name, slug, status)
    VALUES (979921, 'scope-first', 'ORG', 'Scope', 'scope-first', 'SUSPENDED'),
           (979922, 'scope-second', 'ORG', 'Scope', 'scope-second', 'SUSPENDED');
    IF to_regclass('public.practice_settings') IS NOT NULL THEN
        INSERT INTO practice_settings (workspace_id, version) VALUES (979921, 0), (979922, 0);
    END IF;
    IF to_regclass('public.feedback_settings') IS NOT NULL THEN
        INSERT INTO feedback_settings (workspace_id, version) VALUES (979921, 0), (979922, 0);
    END IF;
    IF to_regclass('public.review_settings') IS NOT NULL THEN
        INSERT INTO review_settings (workspace_id, review_scope_people, version)
        VALUES (979921, 'ALL', 0), (979922, 'SELECTED', 42);
    ELSE
        UPDATE workspace SET review_scope_people = 'SELECTED', practice_config_version = 42,
            practice_cooldown_minutes = 0 WHERE id = 979922;
    END IF;
END
$$;
