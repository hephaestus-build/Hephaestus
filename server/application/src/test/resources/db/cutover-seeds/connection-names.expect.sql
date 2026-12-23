-- Each connection is disconnected, also in its history, and an earlier state in the history stays. The text of the
-- encryption is unchanged. The ID of the account stands in the column of its provider, and the login is the shown name.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (id, workspace_id, credentials_associated_data, state, display_name, github_installation_id,
                       gitlab_group_id, provider_team_id, config) AS (
            VALUES (971701::bigint, 971701::bigint, '9717011', 'DISCONNECTED', 'connection-names', 9717011::bigint,
                    NULL::bigint, NULL, '{"mode": "GITHUB_APP"}'::jsonb),
                   (971702, 971702, 'pat', 'DISCONNECTED', 'Connection names', NULL, NULL, NULL,
                    '{"mode": "GITHUB_PAT"}'),
                   (971703, 971703, 'https://gitlab.com:9717031', 'DISCONNECTED', NULL, NULL, 9717031, NULL,
                    '{"mode": "GITLAB"}'),
                   (971704, 971703, 'https://gitlab.com', 'DISCONNECTED', NULL, NULL, 9717031, NULL,
                    '{"mode": "GITLAB"}'),
                   (971705, 971705, 'T971705', 'DISCONNECTED', NULL, NULL, NULL, 'T971705', '{"mode": "SLACK"}'),
                   (971706, 971706, '7e57ab1e-0000-4000-8000-000000971706', 'DISCONNECTED', NULL, NULL, NULL,
                    '7e57ab1e-0000-4000-8000-000000971706', '{"mode": "OUTLINE"}')),
        actual AS (
            SELECT id, workspace_id, credentials_associated_data::text, state::text, display_name::text,
                   github_installation_id, gitlab_group_id, provider_team_id::text, config
            FROM connection WHERE id BETWEEN 971701 AND 971706)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded connections did not keep each fact under its new name';
    END IF;
    IF EXISTS (
        WITH expected (correlation_id, from_state, to_state, actor_ref) AS (
            VALUES ('1', NULL, 'ACTIVE', 'connection-provisioner'),
                   ('2', 'ACTIVE', 'SUSPENDED', NULL),
                   ('3', 'SUSPENDED', 'DISCONNECTED', NULL)),
        actual AS (
            SELECT correlation_id::text, from_state::text, to_state::text, actor_ref::text
            FROM connection_audit WHERE connection_id = 971701)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded history did not keep its entries with the new word for the end';
    END IF;
END
$$;
