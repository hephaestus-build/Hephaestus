DO $$
BEGIN
 IF EXISTS (
    WITH expected(ref,wanted,seen) AS (
        VALUES ('provider:1','PRESENT','PRESENT'), ('provider:2','GONE','GONE'),
               ('provider:3','GONE','GONE'), ('provider:4','GONE','PRESENT'),
               ('provider:5','PRESENT','UNKNOWN'), ('provider:6','PRESENT','PRESENT')),
    actual AS (SELECT external_ref,wanted,seen FROM comment_placement WHERE workspace_id=984100)
    (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)
    UNION ALL (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected))
    OR (SELECT count(*) FROM agent_action WHERE workspace_id=984100) <> 1
    OR NOT EXISTS (SELECT FROM agent_action a WHERE workspace_id=984100
          -- The kind of a removal until the column operation names it.
          AND COALESCE(to_jsonb(a)->>'operation',kind) IN ('RETRACT','RETRACT_FEEDBACK')
          AND payload->>'onlyMarked'='true' AND state='ADMITTED') THEN
  RAISE EXCEPTION 'A comment lost its request, provider receipt or retry scope';
 END IF;
END $$;
