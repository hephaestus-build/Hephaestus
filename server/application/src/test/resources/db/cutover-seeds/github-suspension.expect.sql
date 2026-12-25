-- Only the workspace that GitHub alone suspended is active again.
DO $$
BEGIN
    IF (SELECT count(*) FROM workspace WHERE id BETWEEN 983201 AND 983204 AND status = display_name) <> 4 THEN
        RAISE EXCEPTION 'A seeded workspace does not have the status that the cause of its suspension gives';
    END IF;
END
$$;
