DO $$
BEGIN
    IF (SELECT count(*) FROM practice_version v WHERE workspace_id = 978860
        AND v.meaning_key = v.id
        AND public.practice_definition_complete(v.definition)
        AND v.review_digest = public.practice_review_digest(v.definition)
        AND NOT (v.definition->'reads' ? 'contract')
        AND v.definition #> '{scan,reads,contract}' IS NULL) <> 4 THEN
        RAISE EXCEPTION 'A version lost its definition or meaning key or kept a contract or an old digest.';
    END IF;
    IF NOT EXISTS (SELECT FROM practice_version v WHERE v.id = 978864
        AND public.practice_definition_complete(jsonb_set(v.definition, '{reads,extensions}', '[".ts"]'))
        AND NOT public.practice_definition_complete(jsonb_set(v.definition, '{reads,extensions}', '["ts"]'))) THEN
        RAISE EXCEPTION 'The converted practice cannot be saved with file extensions.';
    END IF;
    IF NOT EXISTS (SELECT FROM practice_version v WHERE v.id = 978862
        AND coalesce(v.definition->'scan', 'null') = 'null'
        AND v.definition #>> '{reads,sources,0,source}' = 'workspace.project-inventory')
       OR NOT EXISTS (SELECT FROM practice_version v WHERE v.id = 978865 AND v.tried AND v.definition->>'criteria' = 'Name the risk.') THEN
        RAISE EXCEPTION 'The earlier version or the proposal changed.';
    END IF;
    IF NOT EXISTS (
        SELECT FROM practice p JOIN practice_version v ON v.id = p.current_version_id AND v.workspace_id = p.workspace_id
        JOIN practice_version earlier ON earlier.id = 978863 AND earlier.practice_id = p.id
        JOIN catalog_entry e ON e.slug = p.catalog_slug AND e.entry_type = 'PRACTICE'
        JOIN catalog_entry local_entry ON local_entry.slug = 'local-document' AND local_entry.entry_type = 'PRACTICE'
        WHERE p.id = 978861 AND v.id = 978864 AND v.review_digest = earlier.review_digest
          AND v.definition #>> '{reads,sources,0,source}' = 'scm.pull-request.core'
          AND coalesce(v.definition #>> '{scan,reads,sources,0,source}', 'scm.repository.tree') = 'scm.repository.tree'
          AND p.catalog_base = e.base AND e.base->'definition' = v.definition
          AND e.definition->'definition' = v.definition AND local_entry.definition = e.definition
          AND local_entry.base IS NULL
    ) THEN
        RAISE EXCEPTION 'The practice, its catalog copy and the comparison bases no longer agree.';
    END IF;
END $$;
