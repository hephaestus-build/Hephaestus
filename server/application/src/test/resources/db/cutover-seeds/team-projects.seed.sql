-- Team 1 of workspace 979800 has one uploaded board. Its review 1 and the trial 2 go with everything they wrote, and so
-- does review 3 of a repository that the team chose. Reviews 4 and 5 are of the boards that members 1 and 2 sent for
-- themselves, both with the key of one board, and review 6 is of a pull request. A row whose text starts with "goes"
-- must go, and so must the finished data export of member 1, who is in the team. The triggers are off, because the rules of a team want rows that say nothing here.
SET session_replication_role = replica;

CREATE FUNCTION pg_temp.key(n integer) RETURNS uuid LANGUAGE sql IMMUTABLE
    AS $$ SELECT ('00000000-0000-4000-8000-00009798' || lpad(n::text, 4, '0'))::uuid $$;
-- Writes the columns that this release has, and nothing where it has no such table.
CREATE FUNCTION pg_temp.put(target text, record jsonb) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    columns text := (SELECT string_agg(quote_ident(column_name), ', ') FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = target AND is_generated = 'NEVER' AND record ? column_name);
BEGIN
    IF columns IS NOT NULL THEN
        EXECUTE format('INSERT INTO public.%1$I (%2$s) OVERRIDING SYSTEM VALUE'
            ' SELECT %2$s FROM jsonb_populate_record(NULL::public.%1$I, $1)', target, columns) USING record;
    END IF;
END $$;

DO $$
DECLARE
    versionless constant boolean := EXISTS (SELECT FROM databasechangelog WHERE id = '1798502432000-1');
    teams constant boolean := to_regclass('public.project_team') IS NOT NULL;
    captures constant boolean := EXISTS (SELECT FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'captured_work' AND column_name = 'account_id');
    trials constant boolean := (SELECT pg_get_constraintdef(oid) LIKE '%TRIAL%' FROM pg_constraint
        WHERE conname = 'ck_review_kind');
    ws constant jsonb := '{"workspace_id": 979800}';
    at constant jsonb := jsonb_build_object('created_at', now(), 'updated_at', now(), 'ordered_at', now(),
        'completed_at', now(), 'recorded_at', now(), 'submitted_at', now(), 'expires_at', now() + interval '30 days',
        'occurred_at', now(), 'received_at', now(), 'opened_at', now(), 'due_at', now(), 'joined_at', now(),
        'captured_at', now(), 'mapped_at', now(), 'deadline', now() + interval '1 day', 'changed_at', now());
    person constant jsonb := '{"account_id": 979801}';
    board constant text := '{"name": "%s", "reviewOn": {"events": [], "state": {}}, "appliesWhen": null, "about": null,
        "reads": {"contract": "3.1.0", "sources": [{"source": "%s", "need": "REQUIRED"}%s]},
        "reviewedBy": {"by": "HEPHAESTUS", "humanReason": null, "limits": []}, "criteria": "Look at the notes.",
        "script": null, "scan": null, "lineNotes": false, "guidance": {"whyItMatters": null, "whatGoodLooksLike": null,
        "goingWell": null, "visual": null, "guide": null}}';
    seeded record;
    base jsonb := ws || at;
BEGIN
    PERFORM pg_temp.put('workspace', base || '{"id": 979800, "slug": "team-projects", "display_name": "Teams",
        "account_login": "team-projects", "account_type": "ORG", "status": "ACTIVE", "team_mentor_enabled": true,
        "board_reviews_enabled": true}');
    FOR n IN 1..2 LOOP
        PERFORM pg_temp.put('account', at || jsonb_build_object('id', 979800 + n, 'display_name', 'Member ' || n));
        PERFORM pg_temp.put('membership', base || jsonb_build_object('account_id', 979800 + n));
        PERFORM pg_temp.put('account_export', at || jsonb_build_object('id', 979800 + n, 'account_id', 979800 + n,
            'status', CASE WHEN teams OR n = 2 THEN 'READY' ELSE 'EXPIRED' END,
            'payload', CASE WHEN teams OR n = 2 THEN '{}' END));
    END LOOP;

    -- Practice 1 is for the board of a team, practice 2 for a pull request, and practice 3 for the board of one member.
    FOR seeded IN SELECT * FROM (VALUES
        (1, CASE WHEN teams THEN 'team.board' ELSE 'design.board' END,
            CASE WHEN teams THEN format(board, 'Board', 'team.work.elements',
                ', {"source": "team.work.supporting", "need": "OPTIONAL"}')
            ELSE replace(format(board, 'Board', 'design.work.elements', ''), '3.1.0', '3.3.0') END),
        (2, 'scm.pull_request', format(board, 'Change', 'scm.pull_request.diff', '')),
        (3, 'design.board', replace(format(board, 'Own board', 'design.work.elements', ''), '3.1.0',
            CASE WHEN teams THEN '3.2.0' ELSE '3.3.0' END))) practice (n, kind, definition)
    LOOP
        PERFORM pg_temp.put('practice', base || jsonb_build_object('id', 979800 + seeded.n, 'slug', 'team-projects-' || seeded.n,
            'kind', seeded.kind, 'current_version_id', 979800 + seeded.n, 'state', 'ACTIVE'));
        PERFORM pg_temp.put('practice_version', base || jsonb_build_object('id', 979800 + seeded.n, 'practice_id', 979800 + seeded.n,
            'number', 1, 'definition', CASE WHEN versionless THEN seeded.definition::jsonb #- '{reads,contract}'
                ELSE seeded.definition::jsonb END, 'meaning_key', 979800 + seeded.n));
    END LOOP;

    IF teams THEN
        PERFORM pg_temp.put('project_team', base || jsonb_build_object('id', pg_temp.key(1), 'name', 'goes: team'));
        PERFORM pg_temp.put('project_team_member', base || person || jsonb_build_object('id', pg_temp.key(2), 'team_id', pg_temp.key(1)));
        PERFORM pg_temp.put('project_team_join_link', base || jsonb_build_object('team_id', pg_temp.key(1), 'token', 'goes'));
        PERFORM pg_temp.put('project_team_placement', base || jsonb_build_object('id', pg_temp.key(3), 'team_id', pg_temp.key(1),
            'provider_registration_id', 'github', 'identifier', 'goes'));
        PERFORM pg_temp.put('project_team_repository', base || jsonb_build_object('id', pg_temp.key(4), 'team_id', pg_temp.key(1),
            'repository_item_id', 979803));
        PERFORM pg_temp.put('team_join_block', base || person || jsonb_build_object('id', pg_temp.key(5), 'team_id', pg_temp.key(1)));
        PERFORM pg_temp.put('team_item', base || jsonb_build_object('id', 979801, 'team_id', pg_temp.key(1), 'kind', 'team.board'));
        PERFORM pg_temp.put('team_item_version', base || jsonb_build_object('id', pg_temp.key(6), 'item_id', 979801,
            'sequence_number', 1, 'request_key', pg_temp.key(6), 'state', 'AVAILABLE', 'title', 'goes', 'submitted_by', 979801,
            'created_in_transaction', 1));
        PERFORM pg_temp.put('team_snapshot', base || jsonb_build_object('id', pg_temp.key(7), 'version_id', pg_temp.key(6),
            'snapshot_key', 'board', 'role', 'MAIN', 'entry_route', 'PLUGIN_CAPTURE', 'content', 'goes',
            'media_type', 'application/json', 'content_sha256', encode(sha256('goes'), 'hex'), 'source_how', 'MEMBER_SUPPLIED',
            'limitations', '[]'::jsonb));
        PERFORM pg_temp.put('team_thread', base || jsonb_build_object('id', pg_temp.key(8), 'team_id', pg_temp.key(1),
            'kind', 'REVIEW', 'review_id', pg_temp.key(11), 'last_seq', 1));
        PERFORM pg_temp.put('team_message', base || jsonb_build_object('id', pg_temp.key(9), 'team_id', pg_temp.key(1),
            'thread_id', pg_temp.key(8), 'seq', 1, 'kind', 'REVIEW_FEEDBACK', 'request_id', pg_temp.key(71), 'status', 'COMPOSED',
            'body', 'goes', 'body_digest', repeat('a', 64)));
        PERFORM pg_temp.put('team_result', base || jsonb_build_object('team_id', pg_temp.key(1), 'result_id', pg_temp.key(31)));
        PERFORM pg_temp.put('mentor_team_owner', base || jsonb_build_object('team_id', pg_temp.key(1)));
        PERFORM pg_temp.put('mentor_event', base || jsonb_build_object('id', pg_temp.key(81), 'kind', 'REVIEW_SEALED',
            'disposition', 'OPENED', 'request_id', pg_temp.key(71), 'review_id', pg_temp.key(11), 'job_id', pg_temp.key(41),
            'admission_digest', 'digest', 'owner_kind', 'TEAM', 'team_id', pg_temp.key(1)));
        PERFORM pg_temp.put('mentor_request', base || jsonb_build_object('id', pg_temp.key(71), 'owner_kind', 'TEAM',
            'team_id', pg_temp.key(1), 'review_id', pg_temp.key(11), 'event_id', pg_temp.key(81), 'kind', 'REVIEW', 'version', 1,
            'state', 'OPEN'));
        IF EXISTS (SELECT FROM information_schema.columns
            WHERE table_schema = 'public' AND table_name = 'agent_run' AND column_name = 'holder') THEN
            PERFORM pg_temp.put('agent_run', base || jsonb_build_object('id', pg_temp.key(91), 'kind', 'FEEDBACK',
                'band', 'BACKGROUND', 'concurrency_key', 'mentor', 'state', 'QUEUED', 'holder', 'SERVER'));
        END IF;
        PERFORM pg_temp.put('mentor_attempt', base || jsonb_build_object('id', pg_temp.key(61), 'owner_kind', 'TEAM',
            'team_id', pg_temp.key(1), 'request_id', pg_temp.key(71), 'request_version', 1, 'work_class', 'BACKGROUND',
            'state', 'QUEUED', 'claims', 0, 'lease_epoch', 0, 'run_id', pg_temp.key(91)));
    END IF;

    FOR seeded IN SELECT * FROM (VALUES
        (1, 1, 'team.board', 979801, 'SUBMITTED_VERSION', 'TEAM', 'ITEM', 'EVENT', 1),
        (2, 1, 'team.board', 979801, 'SUBMITTED_VERSION', 'TEAM', 'TRIAL', 'TRIAL', 1),
        (3, 3, 'scm.repository', 979803, 'ITEM_REVISION', 'TEAM', 'ITEM', 'EVENT', 2),
        (4, 4, 'design.board', 979804, 'SUBMITTED_VERSION', 'PERSONAL', 'ITEM', 'REQUEST', 1),
        (5, 5, 'design.board', 979805, 'SUBMITTED_VERSION', 'PERSONAL', 'ITEM', 'REQUEST', 1),
        (6, 6, 'scm.pull_request', 979806, 'ITEM_REVISION', 'PERSONAL', 'ITEM', 'EVENT', 2))
        review (n, item, item_kind, source, version_kind, audience, kind, origin, practice)
    LOOP
        CONTINUE WHEN seeded.audience = 'TEAM' AND NOT teams;
        IF seeded.n <> 2 THEN
            PERFORM pg_temp.put('item', base || jsonb_build_object('id', 979800 + seeded.item, 'kind', seeded.item_kind,
                'source_id', seeded.source));
            PERFORM pg_temp.put('item_event', base || jsonb_build_object('id', pg_temp.key(100 + seeded.n),
                'item_id', 979800 + seeded.item, 'name', 'scm.item.seeded', 'found_by', 'WEBHOOK',
                'decided_at', now(), 'item_version', 'seeded'));
        END IF;
        PERFORM pg_temp.put('review', base || jsonb_build_object('id', pg_temp.key(10 + seeded.n), 'item_id', 979800 + seeded.item,
            'item_kind', seeded.item_kind, 'kind', CASE WHEN seeded.kind = 'TRIAL' AND NOT trials THEN 'ITEM' ELSE seeded.kind END,
            'origin', seeded.origin, 'version_kind', seeded.version_kind,
            'item_version', CASE WHEN seeded.version_kind = 'SUBMITTED_VERSION' THEN pg_temp.key(20 + seeded.n)::text END,
            'audience', CASE WHEN teams OR seeded.version_kind <> 'SUBMITTED_VERSION' THEN seeded.audience ELSE 'BOARD' END,
            'audience_team_id', CASE WHEN seeded.audience = 'TEAM' THEN pg_temp.key(1) END, 'status', 'PARTIAL',
            'stop_reason', CASE WHEN teams THEN 'TEAM_AI_NOT_PERMITTED' ELSE 'BOARD_REVIEWS_OFF' END,
            'feedback_producer', CASE WHEN seeded.audience = 'TEAM' THEN 'TEAM' ELSE 'MENTOR' END));
        PERFORM pg_temp.put('review_practice', base || jsonb_build_object('review_id', pg_temp.key(10 + seeded.n),
            'practice_id', 979800 + seeded.practice, 'practice_version_id', 979800 + seeded.practice, 'level', 'ITEM'));
        PERFORM pg_temp.put('agent_run', base || jsonb_build_object('id', pg_temp.key(50 + seeded.n), 'kind', 'REVIEW',
            'band', 'BATCH', 'concurrency_key', 'review', 'state', 'ENDED', 'stop_reason', 'COMPLETED', 'ended_at', now()));
        PERFORM pg_temp.put('review_job', base || jsonb_build_object('id', pg_temp.key(40 + seeded.n),
            'review_id', pg_temp.key(10 + seeded.n), 'run_id', pg_temp.key(50 + seeded.n), 'status', 'COMPLETED',
            'processing_status', 'DONE', 'trace_id', 'trace', 'input', '{}'::jsonb, 'config_snapshot', '{}'::jsonb,
            'outcome', CASE WHEN teams THEN 'TEAM_AI_NOT_PERMITTED' ELSE 'BOARD_REVIEWS_OFF' END,
            -- The oldest release keeps the outcome in the output.
            'output', CASE WHEN NOT EXISTS (SELECT FROM information_schema.columns WHERE table_schema = 'public'
                AND table_name = 'review_job' AND column_name = 'outcome')
                THEN jsonb_build_object('outcome', 'TEAM_AI_NOT_PERMITTED') END,
            'feedback_producer', CASE WHEN seeded.audience = 'TEAM' THEN 'TEAM' ELSE 'MENTOR' END,
            'feedback_producer_reason', CASE WHEN NOT teams AND seeded.audience <> 'TEAM' THEN 'NO_FEEDBACK_ROUTE'
                ELSE (ARRAY['TEAM_BOUND', 'NOT_REQUESTED', 'NO_CURRENT_TEAM', 'TEAM_MENTORING_OFF', 'NOT_TEAM_AUDIENCE',
                    'TEAM_AI_NOT_PERMITTED'])[seeded.n] END));
        PERFORM pg_temp.put('llm_usage_event', base || at || jsonb_build_object('id', pg_temp.key(800 + seeded.n),
            'job_type', 'PULL_REQUEST_REVIEW', 'source_type', 'REVIEW_JOB', 'source_id', pg_temp.key(40 + seeded.n),
            'source_attempt', 0, 'input_tokens', 100, 'output_tokens', 10, 'cache_read_tokens', 0, 'cache_write_tokens', 0,
            'reasoning_tokens', 0, 'total_calls', 1, 'search_units', 0, 'unreported_calls', 0, 'cost_usd', 0.25,
            'pricing_state', 'PRICED', 'initial_pricing_state', 'PRICED', 'funding_source', 'WORKSPACE',
            'measurement_verification', 'VERIFIED', 'call_state', 'ENDED', 'model_kind', 'CHAT', 'started_at', now(),
            'ended_at', now(), 'review_id', pg_temp.key(10 + seeded.n), 'run_id', pg_temp.key(50 + seeded.n), 'lease_epoch', 1));
        PERFORM pg_temp.put('person_evidence_copy', base || jsonb_build_object('id', pg_temp.key(200 + seeded.n),
            'job_id', pg_temp.key(40 + seeded.n), 'state', 'READY', 'payload',
            jsonb_build_object('sandboxId', pg_temp.key(300 + seeded.n), 'words', 'goes')));
        PERFORM pg_temp.put('result', base || jsonb_build_object('id', pg_temp.key(30 + seeded.n),
            'review_id', pg_temp.key(10 + seeded.n), 'practice_id', 979800 + seeded.practice, 'item_id', 979800 + seeded.item,
            'item_kind', seeded.item_kind, 'person_account_id', CASE WHEN seeded.n = 6 THEN 979801 END,
            'about_account_id', CASE WHEN seeded.n = 6 THEN 979801 END, 'about_role', CASE WHEN seeded.n = 6 THEN 'AUTHOR' END,
            'outcome', 'NOT_MET',
            'severity', 'MINOR', 'summary', 'Seeded', 'evidence_version', 0,
            'ended_at', CASE WHEN seeded.n = 2 THEN now() + interval '1 second' END,
            'end_reason', CASE WHEN seeded.n = 2 THEN 'SETUP_REMOVED' END));
        PERFORM pg_temp.put('problem', base || jsonb_build_object('id', pg_temp.key(400 + seeded.n),
            'result_id', pg_temp.key(30 + seeded.n), 'position', 0, 'severity', 'MINOR', 'summary', 'Seeded',
            'explanation', 'Seeded', 'citations', '[]'::jsonb,
            'item_id', 979800 + seeded.item, 'practice_id', 979800 + seeded.practice, 'key', 'seeded',
            'about_account_id', CASE WHEN seeded.n = 6 THEN 979801 END, 'about_role', CASE WHEN seeded.n = 6 THEN 'AUTHOR' END));
        PERFORM pg_temp.put('sighting', base || jsonb_build_object('result_id', pg_temp.key(30 + seeded.n),
            'problem_id', pg_temp.key(400 + seeded.n), 'seen', true, 'position', 0, 'severity', 'MINOR',
            'statement', 'Seeded', 'explanation', 'Seeded'));
        PERFORM pg_temp.put('review_item', base || jsonb_build_object('review_id', pg_temp.key(10 + seeded.n),
            'practice_id', 979800 + seeded.practice, 'item_id', 979800 + seeded.item, 'item_kind', seeded.item_kind,
            'item_version', 'seeded', 'state', 'JUDGED', 'result_id', pg_temp.key(30 + seeded.n),
            'job_id', pg_temp.key(40 + seeded.n)));
    END LOOP;
    PERFORM pg_temp.put('feedback', base || jsonb_build_object('id', pg_temp.key(501), 'review_id', pg_temp.key(16),
        'person_account_id', 979801, 'destination', 'PRACTICE_PAGE', 'state', 'READY', 'body', 'stays', 'audience', 'OPEN',
        'reviewed_item_id', 979806));
    IF teams THEN
        PERFORM pg_temp.put('feedback', base || jsonb_build_object('id', pg_temp.key(502), 'review_id', pg_temp.key(13),
            'person_account_id', 979801, 'destination', 'ON_WORK', 'state', 'READY', 'body', 'goes', 'audience', 'TEAM', 'audience_team_id', pg_temp.key(1),
            'reviewed_item_id', 979803, 'item_id', 979803, 'item_kind', 'scm.repository'));
    END IF;
    FOR n IN 1..CASE WHEN teams THEN 2 ELSE 1 END LOOP
        PERFORM pg_temp.put('feedback_copy', base || jsonb_build_object('id', pg_temp.key(510 + n),
            'feedback_id', pg_temp.key(500 + n), 'kind', 'SUMMARY', 'position', 0));
        PERFORM pg_temp.put('feedback_thread_resolution', base || jsonb_build_object('id', pg_temp.key(520 + n),
            'copy_id', pg_temp.key(510 + n), 'item_id', 979800 + 3 * (3 - n), 'thread_ref', CASE n WHEN 1 THEN 'stays' ELSE 'goes' END)
            || '{"generation": 1, "state": "DONE", "resolved": true, "resolve_written": false}');
        PERFORM pg_temp.put('thread_message', base || jsonb_build_object('id', pg_temp.key(520 + n), 'provider', 'GITHUB',
            'actor', CASE n WHEN 1 THEN 'stays' ELSE 'goes' END)
            || '{"generation": 1, "wanted": true, "seen": true, "reopens": false, "resolve_written": true}');
    END LOOP;
    IF teams THEN
        PERFORM pg_temp.put('review_feedback', base || jsonb_build_object('id', pg_temp.key(601), 'review_id', pg_temp.key(11),
            'audience', 'TEAM', 'state', 'FEEDBACK'));
    END IF;
    PERFORM pg_temp.put('review_feedback', base || person || jsonb_build_object('id', pg_temp.key(602),
        'review_id', pg_temp.key(16), 'audience', 'PERSON', 'state', 'FEEDBACK'));

    FOR n IN 1..2 LOOP
        IF captures THEN
            PERFORM pg_temp.put('captured_work', base || jsonb_build_object('id', 979803 + n, 'account_id', 979800 + n,
                'kind', 'design.board', 'source_key', pg_temp.key(700)));
        ELSE
            PERFORM pg_temp.put('captured_work', base || jsonb_build_object('id', 979803 + n, 'kind', 'design.board',
                'source_key', pg_temp.key(699 + n)));
        END IF;
        PERFORM pg_temp.put('captured_version', base || jsonb_build_object('id', pg_temp.key(23 + n), 'account_id', 979800 + n,
            'work_id', 979803 + n, 'sequence_number', 1, 'request_key', pg_temp.key(23 + n), 'content', 'stays',
            'content_sha256', repeat('b', 64), 'normalizer_id', 'figma', 'normalizer_version', 1, 'extent', 'WHOLE_PAGE'));
    END LOOP;
    IF teams AND to_regclass('public.text_source') IS NOT NULL THEN
        PERFORM pg_temp.put('conversation', base || person || jsonb_build_object('id', pg_temp.key(750),
            'last_activity_at', now()));
        PERFORM pg_temp.put('agent_run', base || jsonb_build_object('id', pg_temp.key(751), 'kind', 'TURN',
            'band', 'INTERACTIVE', 'concurrency_key', 'conversation:' || pg_temp.key(750), 'state', 'ENDED',
            'stop_reason', 'COMPLETED', 'ended_at', now()));
        PERFORM pg_temp.put('conversation_turn', base || person || jsonb_build_object('id', pg_temp.key(752),
            'conversation_id', pg_temp.key(750), 'request_id', 'source-history', 'status', 'DONE', 'surface', 'APP',
            'run_id', pg_temp.key(751), 'basis_id', pg_temp.key(754), 'started_at', now()));
        PERFORM pg_temp.put('conversation_entry', base || person || jsonb_build_object('id', pg_temp.key(753),
            'conversation_id', pg_temp.key(750), 'turn_id', pg_temp.key(752), 'basis_id', pg_temp.key(754), 'seq', 1,
            'kind', 'ANSWER', 'surface', 'APP', 'text', 'Check the title.', 'payload',
            '{"type":"message","id":"source-history","message":{"role":"assistant","content":[{"type":"text","text":"Check the title."}]}}'::jsonb));
        PERFORM pg_temp.put('text_source', ws || jsonb_build_object('basis_id', pg_temp.key(754),
            'turn_id', pg_temp.key(752), 'source_kind', 'RESULT', 'read_id', pg_temp.key(31), 'via', 'LOAD', 'file', ''));
    END IF;
    IF teams AND to_regclass('public.calibration_capture') IS NOT NULL THEN
        UPDATE public.practice_version SET definition = jsonb_set(definition, '{script}', to_jsonb(
            'import { definePracticeScript } from "@hephaestus/practice-scripts"; '
            || 'import { team } from "@hephaestus/practice-scripts/team"; '
            || 'export default definePracticeScript({ meta: {}, async run(ctx) { '
            || 'return ctx.review({ facts: { elements: (await team(ctx).elements()).length } }); } });')) WHERE id = 979801;
        PERFORM pg_temp.put('practice_version', base || jsonb_build_object(
            'id', 979811, 'practice_id', 979801, 'number', 2, 'meaning_key', 979811,
            'definition', format(board, 'Board draft', 'team.work.elements', '')::jsonb));
        UPDATE public.practice_version SET definition = jsonb_set(definition, '{script}', to_jsonb(
            'export default {};'::text)) WHERE id = 979802;
        UPDATE public.practice p SET catalog_slug = CASE p.id WHEN 979801 THEN 'old-board-check'
            ELSE 'states-how-to-verify-the-change' END,
            catalog_base = jsonb_build_object('kind', p.kind, 'definition', v.definition)
            FROM public.practice_version v WHERE p.id IN (979801, 979802) AND v.id = p.current_version_id;
        INSERT INTO public.catalog_entry (entry_type, slug, kind, definition, base)
            SELECT 'PRACTICE', catalog_slug, kind, catalog_base - 'kind', CASE WHEN id = 979802 THEN catalog_base END
            FROM public.practice WHERE id IN (979801, 979802);
        PERFORM pg_temp.put('item', base || '{"id":979807,"kind":"scm.issue","source_id":7}');
        FOR seeded IN SELECT * FROM (VALUES
            (701, 979801, 'team.board', pg_temp.key(6)::text, 'Upload note'),
            (702, 979806, 'scm.pull_request', 'commit', 'Pull request note'),
            (703, 979807, 'scm.issue', 'revision', 'Issue note'),
            (704, 979804, 'design.board', pg_temp.key(24)::text, 'Private board note')
        ) c (n, item, kind, item_version, note)
        LOOP
            PERFORM pg_temp.put('calibration_capture', base || person || jsonb_build_object(
                'id', pg_temp.key(seeded.n), 'item_id', seeded.item, 'item_version', seeded.item_version,
                'digest', repeat('a',64), 'note', seeded.note, 'note_edited_at', now(), 'dependencies',
                jsonb_build_object('kind', seeded.kind, 'roles', '[]'::jsonb, 'writers', '[]'::jsonb,
                    'repositories','[]'::jsonb,'identities','[]'::jsonb)));
            PERFORM pg_temp.put('calibration_file', ws || person || jsonb_build_object(
                'id', pg_temp.key(seeded.n + 10), 'capture_id', pg_temp.key(seeded.n),
                'path', 'context/source.txt', 'sha256', repeat('b',64), 'permissions', '0644',
                'content', 'Source copy'));
        END LOOP;
        UPDATE public.review SET requested_by_id = 979801, saved_case_id = pg_temp.key(701)
            WHERE id = pg_temp.key(12);
        UPDATE public.review SET stop_reason = 'EVIDENCE_NOT_READ' WHERE id = pg_temp.key(14);
        FOR n IN 1..6 LOOP
            PERFORM pg_temp.put('review_step', base || jsonb_build_object(
                'id', pg_temp.key(900 + n), 'job_id', pg_temp.key(40 + n), 'run_id', pg_temp.key(50 + n),
                'evidence_copy_id', pg_temp.key(200 + n), 'path', 'read-source', 'kind', 'READ',
                'job_attempt', 0, 'lease_epoch', 1, 'workflow_digest', repeat('a',64), 'input_digest', repeat('b',64),
                'lost_calls', 0, 'status', 'SUCCEEDED', 'started_at', now(), 'ended_at', now(),
                'content', jsonb_build_object('output', CASE WHEN n <= 3 THEN 'goes' ELSE 'stays' END),
                'content_bytes', 20));
        END LOOP;
    END IF;
END $$;
RESET session_replication_role;
