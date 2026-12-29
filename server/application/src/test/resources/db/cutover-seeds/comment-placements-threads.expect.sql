DO $$
BEGIN
 IF to_regclass('public.thread_message') IS NOT NULL THEN
    IF EXISTS (
        WITH expected(generation,wanted,seen,actor,written,provider,reopens,reason) AS (
            VALUES (1,NULL,NULL,NULL,false,'GITHUB',true,NULL),
                   (2,true,true,'42',true,'GITHUB',true,NULL),
                   (3,true,true,NULL,true,'GITHUB',true,NULL),
                   (4,false,NULL,NULL,true,'GITHUB',true,NULL),
                   (5,true,NULL,'53',true,'GITHUB',true,'HUMAN_CONTROLLED'),
                   (6,true,NULL,'64',true,'GITLAB',false,'WITHDRAWN'),
                   (7,true,NULL,NULL,false,NULL,NULL,NULL),
                   (8,false,false,'75',false,'GITHUB',true,NULL)),
        actual AS (SELECT m.generation,m.wanted,m.seen,m.actor,m.resolve_written,m.provider,m.reopens,r.stop_reason
            FROM feedback_thread_resolution r JOIN thread_message m USING (workspace_id,id)
            WHERE r.workspace_id=984100 AND r.thread_ref='thread-'||m.generation)
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)
        UNION ALL (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)) THEN
      RAISE EXCEPTION 'A thread lost its decision, writer or observed state';
    END IF;
 END IF;
END $$;
