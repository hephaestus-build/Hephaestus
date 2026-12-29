DO $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM text_source WHERE workspace_id=976801 AND id='00000000-0000-0000-0000-000000976843'
          AND feedback_id='00000000-0000-0000-0000-000000976841' AND person_account_id=976803 AND ordinal=2
          AND source_kind='RESULT' AND source_id='00000000-0000-0000-0000-000000976821'
          AND problem_id IS NULL AND source_revision IS NULL)
    OR EXISTS (
        VALUES ('ENTRY','00000000-0000-0000-0000-000000976852','3',NULL,NULL,NULL::uuid),
               ('OUTLINE_DOCUMENT','15',NULL,'ARCHIVE','plan.md','00000000-0000-0000-0000-000000976853'),
               ('OUTLINE_DOCUMENT','15',NULL,'FETCH','','00000000-0000-0000-0000-000000976853'),
               ('REPOSITORY','82','abc123','LOAD','','00000000-0000-0000-0000-000000976853')
        EXCEPT ALL
        SELECT source_kind,source_id,source_revision,via,file,turn_id FROM text_source
        WHERE workspace_id=976801 AND basis_id='00000000-0000-0000-0000-000000976860')
    THEN RAISE EXCEPTION 'The feedback and answer must keep their sources';
    END IF;
    IF EXISTS (
        SELECT FROM text_source WHERE workspace_id=976801
          AND (practice_id,review_id,review_audience) IS DISTINCT FROM
              (CASE WHEN feedback_id IS NOT NULL THEN 976804 END,
               CASE WHEN feedback_id IS NOT NULL THEN CAST('00000000-0000-0000-0000-000000976811' AS uuid) END,
               CASE WHEN feedback_id IS NOT NULL THEN 'PERSONAL' END))
    THEN RAISE EXCEPTION 'Only the source of the feedback must name the practice and the review of its result';
    END IF;
END $$;
