-- The conversations of an earlier release go with their tables. The export that could hold their words ends first.
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM account_export WHERE id = 976003 AND status = 'EXPIRED' AND payload IS NULL)
    THEN RAISE EXCEPTION 'The download with the old instructions is still available'; END IF;
END $$;
