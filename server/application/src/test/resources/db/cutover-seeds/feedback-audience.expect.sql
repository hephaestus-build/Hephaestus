DO $$
BEGIN
    IF EXISTS (
        WITH expected (n, audience, team, item) AS (
            VALUES (1, 'OPEN', NULL::uuid, 985301), (2, 'TEAM', '00000000-0000-0000-0000-000000985390', 985302),
                   (3, 'PRIVATE', NULL, 985303), (4, 'PRIVATE', NULL, 985301),
                   (5, 'PRIVATE', NULL, 985301)),
        actual AS (SELECT right(id::text, 1)::integer, audience, audience_team_id, reviewed_item_id
                   FROM feedback WHERE workspace_id = 985300)
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)
        UNION ALL (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)) THEN
        RAISE EXCEPTION 'Feedback does not have the audience and the item of its review';
    END IF;
END $$;
