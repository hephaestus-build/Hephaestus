-- Versions 2 and 3 differ only in the contract. Version 4 is a waiting proposal.
DO $$
DECLARE
    migrated boolean := EXISTS (SELECT FROM databasechangelog WHERE id = '1798502432000-1');
    current_definition jsonb := '{
        "name":"Read the document","criteria":"Explain why.","about":"AUTHOR",
        "reviewOn":{"events":["scm.pull_request.opened"],"state":{}},"appliesWhen":null,
        "reads":{"contract":"3.1.0","sources":[{"source":"scm.pull-request.core","need":"REQUIRED"}]},
        "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]},"script":null,
        "scan":{"itemKind":"scm.file","include":["**/*.ts"],"exclude":[],"context":[],
          "reads":{"contract":"3.1.0","sources":[{"source":"scm.repository.tree","need":"COMPLETE"}]}},
        "lineNotes":false,"guidance":{"whyItMatters":null,"whatGoodLooksLike":null,
        "goingWell":"You explain why.","visual":null,"guide":null}}';
    -- The runtime release removed the part that describes a whole repository.
    scans boolean := NOT EXISTS (SELECT FROM databasechangelog WHERE id = '1798604671463-8');
    document jsonb;
BEGIN
    IF migrated THEN
        current_definition := current_definition #- '{reads,contract}' #- '{scan,reads,contract}';
    END IF;
    IF NOT scans THEN
        current_definition := current_definition - 'scan';
    END IF;
    document := jsonb_build_object('definition', current_definition, 'groupSlug', NULL, 'kind', 'scm.pull_request');
    INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
    VALUES (978860, 'practice-reads', 'Practice reads', 'practice-reads', 'ORG', 'ACTIVE');
    INSERT INTO practice(id, workspace_id, slug, kind, current_version_id, catalog_slug, catalog_base)
    VALUES (978861, 978860, 'read-document', 'scm.pull_request', 978864, 'read-document', document);
    INSERT INTO practice_version(id, workspace_id, practice_id, number, definition, tried)
    VALUES (978862, 978860, 978861, 1, jsonb_set(current_definition, '{reads,sources,0,source}',
        '"workspace.project-inventory"') || CASE WHEN scans THEN '{"scan":null}'::jsonb ELSE '{}'::jsonb END, false),
        (978863, 978860, 978861, 2, jsonb_set(jsonb_set(current_definition, '{reads,contract}', '"3.0.0"', false),
            '{scan,reads,contract}', '"3.0.0"', false), false),
        (978864, 978860, 978861, 3, current_definition, false),
        (978865, 978860, 978861, 4, current_definition || '{"criteria":"Name the risk."}', true);
    INSERT INTO catalog_entry(entry_type, slug, kind, definition, base)
    VALUES ('PRACTICE', 'read-document', 'scm.pull_request', document - 'kind', document),
        ('PRACTICE', 'local-document', 'scm.pull_request', document - 'kind', NULL);
END $$;
