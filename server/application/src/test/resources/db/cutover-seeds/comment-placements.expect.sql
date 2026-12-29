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
    OR (SELECT count(*) FROM agent_action WHERE workspace_id=984100
        AND kind NOT IN ('WORK_THREAD','RESOLVE_FEEDBACK_THREAD')) <> 1
    OR NOT EXISTS (SELECT FROM agent_action a WHERE workspace_id=984100
          -- The kind of a removal until the column operation names it.
          AND COALESCE(to_jsonb(a)->>'operation',kind) IN ('RETRACT','RETRACT_FEEDBACK')
          AND payload->>'onlyMarked'='true' AND state='ADMITTED') THEN
  RAISE EXCEPTION 'A comment lost its request, provider receipt or retry scope';
 END IF;
END $$;

DO $$
BEGIN
 IF to_regclass('public.thread_message') IS NOT NULL AND NOT EXISTS (
     SELECT FROM information_schema.columns
     WHERE table_schema='public' AND table_name='thread_message' AND column_name='reopens') THEN
    IF EXISTS (
        WITH expected(generation,wanted,seen,actor,written,provider,reason) AS (
            VALUES (1,NULL,NULL,NULL,false,'GITHUB',NULL),
                   (2,true,true,'42',true,'GITHUB',NULL),
                   (3,true,true,NULL,true,'GITHUB',NULL),
                   (4,NULL,NULL,NULL,true,'GITHUB','WITHDRAWN'),
                   (5,true,NULL,'53',true,'GITHUB','HUMAN_CONTROLLED'),
                   (6,true,NULL,'64',true,'GITLAB','WITHDRAWN'),
                   (7,true,NULL,NULL,false,NULL,NULL),
                   (8,false,false,'75',false,'GITHUB',NULL)),
        actual AS (SELECT m.generation,m.wanted,m.seen,m.actor,m.resolve_written,m.provider,r.stop_reason
            FROM feedback_thread_resolution r JOIN thread_message m USING (workspace_id,id)
            WHERE r.workspace_id=984100 AND r.thread_ref='thread-'||m.generation)
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)
        UNION ALL (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)) THEN
      RAISE EXCEPTION 'A thread lost its decision, writer or observed state';
    END IF;
 END IF;
END $$;
