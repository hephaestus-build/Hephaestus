-- Each job has the number of its last attempt, from 0, and a job that no server claimed has -1. A second run continues the
-- count of the first one.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (n, attempt) AS (
            VALUES (1, -1), (2, 0), (3, 3), (4, 0), (5, 2), (6, 1), (7, 0), (8, 1), (9, 2), (10, -1), (11, 5)),
        actual AS (
            SELECT right(id::text, 2)::int, attempt FROM review_job WHERE workspace_id = 976001)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'The seeded review jobs did not get the number of their last attempt';
    END IF;
END
$$;
