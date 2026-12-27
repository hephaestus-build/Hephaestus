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

DO $$
BEGIN
 IF to_regclass('public.thread_message') IS NOT NULL THEN
    IF EXISTS (
        WITH expected(generation,wanted,seen,actor,written) AS (
            VALUES (1,NULL,NULL,NULL,false),(2,true,true,'42',true),
                   (3,true,true,NULL,true),(4,false,NULL,NULL,true)),
        actual AS (SELECT m.generation,m.wanted,m.seen,m.actor,m.resolve_written
            FROM feedback_thread_resolution r JOIN thread_message m USING (workspace_id,id)
            WHERE r.workspace_id=984100 AND r.thread_ref='thread-'||m.generation AND m.reopens AND m.provider='GITHUB')
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)
        UNION ALL (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)) THEN
      RAISE EXCEPTION 'A thread lost its decision, writer or observed state';
    END IF;
 END IF;
END $$;
