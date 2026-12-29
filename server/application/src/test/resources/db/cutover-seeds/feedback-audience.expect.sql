-- The upgrade ends with no feedback of a team or of a member's private board. The other feedback keeps its readers and
-- its item, also where the result that it rests on is gone.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (n, audience, item) AS (
            VALUES (1, 'OPEN', 985301), (4, 'PRIVATE', 985301), (5, 'PRIVATE', 985301)),
        actual AS (SELECT right(id::text, 1)::integer, audience, reviewed_item_id
                   FROM feedback WHERE workspace_id = 985300)
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)
        UNION ALL (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)) THEN
        RAISE EXCEPTION 'Feedback does not have the audience and the item of its review';
    END IF;
END $$;
