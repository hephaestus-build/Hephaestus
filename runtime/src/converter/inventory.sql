-- Bind the database session to the same workspace before this read.
-- Include the proposals that PracticeVersionRepository.proposals offers for trials.
-- The last migration moves unchanged copies of shipped practices to the converted version. Such a version counts as its
-- original, so a check after that migration still finds the same selections.
WITH selected AS (
    SELECT p.workspace_id, v.id, v.definition,
           COALESCE(pinned.runtime_package ->> 'convertedFrom', v.workflow_version_id::text) AS workflow,
           CASE WHEN v.id = p.current_version_id THEN p.state ELSE 'DRAFT' END AS state
    FROM public.practice p
    JOIN public.practice_version v ON v.practice_id = p.id AND v.workspace_id = p.workspace_id
    JOIN public.practice_version live ON live.id = p.current_version_id AND live.workspace_id = p.workspace_id AND live.practice_id = p.id
    LEFT JOIN public.workflow_version pinned ON pinned.id = v.workflow_version_id AND pinned.workspace_id = v.workspace_id
    WHERE p.workspace_id = $1::bigint
      AND (v.id = p.current_version_id
        OR (p.state <> 'DRAFT' AND v.tried AND v.dismissed_at IS NULL
            AND (v.definition <> live.definition OR (v.workflow_version_id, v.workflow_practice_key)
                IS DISTINCT FROM (live.workflow_version_id, live.workflow_practice_key))
            AND NOT EXISTS (SELECT 1 FROM public.practice_version_use u
                WHERE u.workspace_id = p.workspace_id AND u.practice_version_id = v.id)))
)
SELECT jsonb_build_object(
    'workspace', workspace.id::text,
    'versions', COALESCE((
        SELECT jsonb_agg(jsonb_build_object(
            'workspace', w.workspace_id::text, 'id', w.id::text, 'key', w.workflow_key,
            'version', w.version, 'digest', w.digest, 'files', w.files
        ) ORDER BY w.workflow_key, w.version)
        FROM public.workflow_version w WHERE w.workspace_id = workspace.id AND w.runtime_package IS NULL
    ), '[]'::jsonb),
    'pins', COALESCE((
        SELECT jsonb_agg(jsonb_build_object(
            'workspace', v.workspace_id::text, 'practiceVersion', v.id::text,
            'state', v.state, 'workflow', v.workflow,
            'script', COALESCE(jsonb_typeof(v.definition -> 'script') = 'string', false)
        ) ORDER BY v.id)
        FROM selected v WHERE v.workspace_id = workspace.id
    ), '[]'::jsonb)
) AS inventory FROM public.workspace workspace
WHERE workspace.id = $1::bigint AND workspace.id = public.current_owner_workspace()
  AND NOT EXISTS (
      SELECT 1 FROM public.practice p
      WHERE p.workspace_id = workspace.id AND NOT EXISTS (
          SELECT 1 FROM selected v WHERE v.workspace_id = workspace.id AND v.id = p.current_version_id
      )
  );
