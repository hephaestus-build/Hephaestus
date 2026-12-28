-- The instance settings of the previous release: public activity is refused, and the review history has its start. The
-- conversion gives each value the table of its owner. A release from before the start of the review history has no
-- column for it, and its upgrade sets the start itself when the database has a review.
DO $$
BEGIN
    IF to_regclass('public.public_activity_policy') IS NOT NULL THEN
        -- A release that already has the tables writes the rows itself.
        INSERT INTO public_activity_policy (id, allowed, version) VALUES (1, FALSE, 7)
        ON CONFLICT (id) DO UPDATE SET allowed = EXCLUDED.allowed, version = EXCLUDED.version;
        INSERT INTO review_history (id, since) VALUES (1, '2026-12-21 08:15:30.123456+00')
        ON CONFLICT (id) DO UPDATE SET since = EXCLUDED.since;
        RETURN;
    END IF;
    INSERT INTO instance_settings (id, public_activity_allowed, version) VALUES (1, FALSE, 7)
    ON CONFLICT (id) DO UPDATE SET public_activity_allowed = EXCLUDED.public_activity_allowed, version = EXCLUDED.version;
    IF EXISTS (SELECT FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'instance_settings'
               AND column_name = 'review_history_since') THEN
        UPDATE instance_settings SET review_history_since = '2026-12-21 08:15:30.123456+00';
    END IF;
END
$$;

-- The backup has a confirmed address and a hold, unless the release predates both.
DO $$
BEGIN
    IF to_regclass('public.connection_public_address') IS NOT NULL THEN
        INSERT INTO connection_public_address (id, public_address, public_address_confirmed_at, provider_changes_held, version)
        VALUES (1, 'https://source.example.org', '2026-12-22 11:15:30.123456+00', TRUE, 7)
        ON CONFLICT (id) DO UPDATE SET public_address = EXCLUDED.public_address,
            public_address_confirmed_at = EXCLUDED.public_address_confirmed_at,
            provider_changes_held = TRUE, version = 7;
    ELSIF EXISTS (SELECT FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'instance_settings'
                  AND column_name = 'provider_changes_held') THEN
        INSERT INTO instance_settings (id, public_address, public_address_confirmed_at, provider_changes_held, version)
        VALUES (1, 'https://source.example.org', '2026-12-22 11:15:30.123456+00', TRUE, 7)
        ON CONFLICT (id) DO UPDATE SET public_address = EXCLUDED.public_address,
            public_address_confirmed_at = EXCLUDED.public_address_confirmed_at,
            provider_changes_held = TRUE, version = 7;
    END IF;
END
$$;

-- Silent mode is on, with a reason and a time, and no admin.
DO $$
BEGIN
    IF to_regclass('public.silent_mode') IS NOT NULL THEN
        INSERT INTO silent_mode (id, engaged, reason, changed_at)
        VALUES (1, TRUE, 'Seeded before the upgrade', '2026-12-23 12:15:30.123456+00')
        ON CONFLICT (id) DO UPDATE SET engaged = TRUE, reason = EXCLUDED.reason, changed_at = EXCLUDED.changed_at,
            changed_by_account_id = NULL;
    ELSE
        INSERT INTO instance_settings (id, silent_mode_engaged, silent_mode_reason, silent_mode_changed_at)
        VALUES (1, TRUE, 'Seeded before the upgrade', '2026-12-23 12:15:30.123456+00')
        ON CONFLICT (id) DO UPDATE SET silent_mode_engaged = TRUE, silent_mode_reason = EXCLUDED.silent_mode_reason,
            silent_mode_changed_at = EXCLUDED.silent_mode_changed_at, silent_mode_changed_by_account_id = NULL;
    END IF;
END
$$;

-- The operator said who runs the server, and the database was restored once.
DO $$
BEGIN
    IF to_regclass('public.operator_statement') IS NOT NULL THEN
        INSERT INTO operator_statement (id, name, statement_url, not_employer, support_resources)
        VALUES (1, 'Seeded University', 'https://example.org/operator', TRUE, 'Ask the counselling service')
        ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, statement_url = EXCLUDED.statement_url,
            not_employer = TRUE, support_resources = EXCLUDED.support_resources;
        INSERT INTO database_restore (id, restored_at, restore_point)
        VALUES (1, '2026-12-20 09:15:30.123+00', '2026-12-20 07:00:00.123456+00')
        ON CONFLICT (id) DO UPDATE SET restored_at = EXCLUDED.restored_at, restore_point = EXCLUDED.restore_point;
    ELSE
        INSERT INTO instance_settings (id, operator_name, operator_statement_url, operator_not_employer,
            support_resources, restored_at, restore_point)
        VALUES (1, 'Seeded University', 'https://example.org/operator', TRUE, 'Ask the counselling service',
            '2026-12-20 09:15:30.123+00', '2026-12-20 07:00:00.123456+00')
        ON CONFLICT (id) DO UPDATE SET operator_name = EXCLUDED.operator_name,
            operator_statement_url = EXCLUDED.operator_statement_url, operator_not_employer = TRUE,
            support_resources = EXCLUDED.support_resources, restored_at = EXCLUDED.restored_at,
            restore_point = EXCLUDED.restore_point;
    END IF;
END
$$;

-- Hephaestus in numbers is off, and one half-year is withdrawn.
DO $$
BEGIN
    IF to_regclass('public.public_usage_policy') IS NOT NULL THEN
        INSERT INTO public_usage_policy (id, public_usage_allowed, public_usage_withdrawn) VALUES (1, FALSE, '["2026-04"]')
        ON CONFLICT (id) DO UPDATE SET public_usage_allowed = FALSE, public_usage_withdrawn = EXCLUDED.public_usage_withdrawn;
    ELSE
        INSERT INTO instance_settings (id, public_usage_allowed, public_usage_withdrawn) VALUES (1, FALSE, '["2026-04"]')
        ON CONFLICT (id) DO UPDATE SET public_usage_allowed = FALSE, public_usage_withdrawn = EXCLUDED.public_usage_withdrawn;
    END IF;
END
$$;
