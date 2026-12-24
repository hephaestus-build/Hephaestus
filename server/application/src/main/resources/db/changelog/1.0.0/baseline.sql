-- The schema that the released change sets up to 1.0.0-rc.31 built on an empty database, as pg_dump writes it.
-- Functions come before the tables they read. The change set's transaction ends this setting.
SET LOCAL check_function_bodies = false;

CREATE SCHEMA lifecycle_private;

ALTER SCHEMA lifecycle_private OWNER TO hephaestus_owner;

CREATE SCHEMA partman;

CREATE EXTENSION IF NOT EXISTS btree_gist WITH SCHEMA public;

CREATE EXTENSION IF NOT EXISTS citext WITH SCHEMA public;

CREATE EXTENSION IF NOT EXISTS pg_partman WITH SCHEMA partman;

CREATE FUNCTION public.account_export_erasure_admitted() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', owner.account_id, NULL, NULL)
    FROM public.erasure_export_owners(CAST(NEW.selections_json AS jsonb)) AS owner(account_id);
    RETURN NULL;
END
$$;

CREATE FUNCTION public.account_export_expire_at_commit() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', NULL, NULL, NULL);
    RETURN NULL;
END
$$;

CREATE FUNCTION public.account_export_feedback_changed() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', OLD.person_account_id, NULL, NULL);
    RETURN NULL;
END
$$;

CREATE FUNCTION public.account_export_feedback_copy_changed() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', f.person_account_id, NULL, NULL)
    FROM public.feedback f
    WHERE f.workspace_id = NEW.workspace_id AND f.id = NEW.feedback_id
      AND f.person_account_id IS NOT NULL AND f.delivered_at IS NOT NULL;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.account_export_feedback_deleted() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', owner.person_account_id, NULL, NULL)
    FROM (SELECT DISTINCT deleted.person_account_id FROM deleted_feedback deleted
          WHERE deleted.person_account_id IS NOT NULL AND deleted.delivered_at IS NOT NULL ORDER BY 1) owner;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.account_export_feedback_parts_deleted() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', owner.person_account_id, NULL, NULL)
    FROM (SELECT DISTINCT f.person_account_id FROM deleted_parts deleted
          JOIN public.feedback f ON f.id = deleted.feedback_id AND f.workspace_id = deleted.workspace_id
          WHERE f.person_account_id IS NOT NULL AND f.delivered_at IS NOT NULL ORDER BY 1) owner;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.account_export_feedback_state_visible(state character varying) RETURNS boolean
    LANGUAGE sql IMMUTABLE STRICT
    AS $$ SELECT state IN ('READY', 'DELIVERED', 'UNCONFIRMED', 'FAILED') $$;

CREATE FUNCTION public.account_export_feedback_withdrawn() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', owner.person_account_id, NULL, NULL)
    FROM (WITH RECURSIVE hidden AS (
              SELECT f.workspace_id, f.id, f.person_account_id, f.delivered_at FROM withdrawals d
              JOIN public.feedback f ON f.workspace_id = d.workspace_id AND f.id = d.feedback_id
              WHERE d.action = 'WITHDRAW'
              UNION
              SELECT later.workspace_id, later.id, later.person_account_id, later.delivered_at FROM hidden h
              JOIN public.feedback later ON later.workspace_id = h.workspace_id AND later.replaces_id = h.id
              WHERE later.destination = 'ON_WORK' AND later.composition->>'editOf' = later.replaces_id::text)
          SELECT DISTINCT hidden.person_account_id FROM hidden
          WHERE hidden.person_account_id IS NOT NULL AND hidden.delivered_at IS NOT NULL ORDER BY 1) owner;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.account_export_message_changed() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', NEW.account_id, NULL, NULL);
    RETURN NULL;
END
$$;

CREATE FUNCTION public.account_export_messages_deleted() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', owner.account_id, NULL, NULL)
    FROM (SELECT DISTINCT deleted.account_id FROM deleted_entries deleted
          WHERE deleted.redacted_at IS NULL AND deleted.kind IN ('USER', 'ANSWER', 'DIGEST')
          ORDER BY 1) owner;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.account_export_published_fenced() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM pg_catalog.pg_locks l
        WHERE l.locktype = 'advisory' AND l.pid = pg_catalog.pg_backend_pid() AND l.mode = 'ExclusiveLock' AND l.granted
          AND l.objsubid = 2
          AND l.classid = CAST(pg_catalog.hashtext('account-export-sources') AS oid)
          AND l.objid = CAST(pg_catalog.hashtext(CAST(NEW.account_id AS text)) & 63 AS oid)) THEN
        RAISE EXCEPTION 'account_export: a ready export is published only under its owner''s export fence'
            USING ERRCODE = 'object_not_in_prerequisite_state';
    END IF;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.account_export_slack_grant_changed() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', OLD.account_id, NULL, NULL);
    RETURN NULL;
END $$;

CREATE FUNCTION public.account_export_slack_grants_deleted() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', owner.account_id, NULL, NULL)
    FROM (SELECT DISTINCT deleted.account_id FROM deleted_grants deleted ORDER BY 1) owner;
    RETURN NULL;
END $$;

CREATE FUNCTION public.account_export_team_message_erased() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', OLD.author_account_id, NULL, NULL);
    RETURN NULL;
END $$;

CREATE FUNCTION public.account_export_team_messages_deleted() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', owner.author_account_id, NULL, NULL)
    FROM (SELECT DISTINCT deleted.author_account_id FROM deleted_messages deleted
          WHERE deleted.author_account_id IS NOT NULL ORDER BY 1) owner;
    RETURN NULL;
END $$;

CREATE FUNCTION public.admit_feedback_basis_audience() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1
    FROM public.feedback f
    JOIN public.review fr ON fr.id = f.review_id AND fr.workspace_id = f.workspace_id
    JOIN public.result s ON s.id = NEW.result_id AND s.workspace_id = NEW.workspace_id
    JOIN public.review sr ON sr.id = s.review_id AND sr.workspace_id = s.workspace_id
    WHERE f.id = NEW.feedback_id AND f.workspace_id = NEW.workspace_id
        AND sr.audience_team_id IS NOT DISTINCT FROM fr.audience_team_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'feedback rests only on observations of its own team, or of no team'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_growth_point() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.state IS DISTINCT FROM 'ACTIVE' THEN
        RAISE EXCEPTION 'a growth point starts active' USING ERRCODE = '23514';
    END IF;
    IF NEW.made_by = 'IMPORT' THEN
        PERFORM 1 FROM public.workspace w WHERE w.id = NEW.workspace_id AND w.kind = 'PERSONAL';
        IF NOT FOUND THEN
            RAISE EXCEPTION 'an imported growth point lives in a personal space' USING ERRCODE = '23514';
        END IF;
    END IF;
    PERFORM 1 FROM public.account a WHERE a.id = NEW.account_id AND a.status = 'ACTIVE' FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a growth point needs an active account' USING ERRCODE = '23514';
    END IF;
    PERFORM 1 FROM public.membership m
        WHERE m.workspace_id = NEW.workspace_id AND m.account_id = NEW.account_id AND m.left_at IS NULL
        FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a growth point needs a current member of its workspace' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_member_team_message() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.account a WHERE a.id = NEW.author_account_id AND a.status = 'ACTIVE' FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a member message needs an active account as its author' USING ERRCODE = '23514';
    END IF;
    PERFORM 1 FROM public.project_team t WHERE t.id = NEW.team_id AND t.workspace_id = NEW.workspace_id
        FOR KEY SHARE;
    PERFORM 1 FROM public.project_team_member m
        WHERE m.team_id = NEW.team_id AND m.workspace_id = NEW.workspace_id AND m.account_id = NEW.author_account_id
        FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a member message needs a member of the team' USING ERRCODE = '23514';
    END IF;
    PERFORM 1 FROM public.project_team t
        WHERE t.id = NEW.team_id AND t.workspace_id = NEW.workspace_id AND t.removed_at IS NULL FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a member message needs a standing project team' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_review_audience_team() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.project_team t
        WHERE t.id = NEW.audience_team_id AND t.workspace_id = NEW.workspace_id AND t.removed_at IS NULL;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team review names a standing team project of its workspace' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_review_setup_team() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.review_setup s
        WHERE s.id = NEW.setup_id AND s.workspace_id = NEW.workspace_id AND s.audience = 'TEAM';
    IF NOT FOUND THEN
        RAISE EXCEPTION 'only a team review setup names teams' USING ERRCODE = '23514';
    END IF;
    PERFORM 1 FROM public.project_team t
        WHERE t.id = NEW.team_id AND t.workspace_id = NEW.workspace_id AND t.removed_at IS NULL;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a review setup names standing team projects of its workspace' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_advice() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.project_team t WHERE t.id = NEW.team_id AND t.workspace_id = NEW.workspace_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'team guidance names a project team of its workspace' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_advice_decision_source() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.team_decision d
        WHERE d.id = NEW.decision_id AND d.team_id = NEW.team_id AND d.workspace_id = NEW.workspace_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team guidance source names a decision of its team' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_advice_source() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.team_item_version v
        JOIN public.team_item t ON t.id = v.item_id AND t.workspace_id = v.workspace_id
        WHERE v.id = NEW.version_id AND v.workspace_id = NEW.workspace_id AND t.team_id = NEW.team_id
            AND v.state = 'AVAILABLE' AND v.expires_at > now()
        FOR SHARE OF v;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team guidance source needs an available version of its team''s item' USING ERRCODE = '23514';
    END IF;
    PERFORM 1 FROM public.result r
        WHERE r.id = NEW.result_id AND r.workspace_id = NEW.workspace_id AND r.item_version = NEW.version_id::text;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team guidance source names the version its result observed' USING ERRCODE = '23514';
    END IF;
    IF NEW.problem_id IS NOT NULL THEN
        PERFORM 1 FROM public.problem p
            WHERE p.id = NEW.problem_id AND p.result_id = NEW.result_id AND p.workspace_id = NEW.workspace_id;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'a team guidance source names a problem of its result' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_context() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.team_item_version v
        WHERE v.id = NEW.version_id AND v.workspace_id = NEW.workspace_id AND v.state = 'AVAILABLE'
        AND v.created_in_transaction = pg_current_xact_id()::text::bigint
        FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a note arrives only with its new team item version' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_decision() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    version_item bigint;
    earlier public.team_decision%ROWTYPE;
    earlier_item bigint;
BEGIN
    IF NEW.decided_by IS NULL THEN
        RAISE EXCEPTION 'a team decision names who recorded it' USING ERRCODE = '23514';
    END IF;
    SELECT t.id INTO version_item FROM public.team_item_version v
        JOIN public.team_item t ON t.id = v.item_id AND t.workspace_id = v.workspace_id
        WHERE v.id = NEW.version_id AND v.workspace_id = NEW.workspace_id AND t.team_id = NEW.team_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team decision names a version of its team''s item' USING ERRCODE = '23514';
    END IF;
    PERFORM 1 FROM public.practice p WHERE p.id = NEW.practice_id AND p.workspace_id = NEW.workspace_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team decision names a practice of its workspace' USING ERRCODE = '23514';
    END IF;
    IF NEW.supersedes_id IS NULL THEN
        IF NEW.root_id IS DISTINCT FROM NEW.id THEN
            RAISE EXCEPTION 'a first team decision is the root of its chain' USING ERRCODE = '23514';
        END IF;
    ELSE
        SELECT d.* INTO earlier FROM public.team_decision d
            WHERE d.id = NEW.supersedes_id AND d.team_id = NEW.team_id AND d.workspace_id = NEW.workspace_id;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'a team decision supersedes an earlier record of its team' USING ERRCODE = '23514';
        END IF;
        SELECT v.item_id INTO earlier_item FROM public.team_item_version v
            WHERE v.id = earlier.version_id AND v.workspace_id = NEW.workspace_id;
        IF earlier.practice_id IS DISTINCT FROM NEW.practice_id
                OR earlier.problem_identity IS DISTINCT FROM NEW.problem_identity
                OR earlier_item IS DISTINCT FROM version_item
                OR earlier.root_id IS DISTINCT FROM NEW.root_id THEN
            RAISE EXCEPTION 'a team decision supersedes a record of the same problem and keeps its chain'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    PERFORM 1 FROM public.account a WHERE a.id = NEW.decided_by AND a.status = 'ACTIVE' FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team decision needs an active account' USING ERRCODE = '23514';
    END IF;
    PERFORM 1 FROM public.project_team t WHERE t.id = NEW.team_id AND t.workspace_id = NEW.workspace_id
        FOR KEY SHARE;
    PERFORM 1 FROM public.project_team_member m
        WHERE m.team_id = NEW.team_id AND m.workspace_id = NEW.workspace_id AND m.account_id = NEW.decided_by
        FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team decision needs a member of the team' USING ERRCODE = '23514';
    END IF;
    PERFORM 1 FROM public.project_team t
        WHERE t.id = NEW.team_id AND t.workspace_id = NEW.workspace_id AND t.removed_at IS NULL FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team decision needs a standing project team' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_element() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.team_snapshot s
        JOIN public.team_item_version v ON v.id = s.version_id AND v.workspace_id = s.workspace_id
        WHERE s.id = NEW.snapshot_id AND s.workspace_id = NEW.workspace_id AND v.state = 'AVAILABLE'
        AND v.created_in_transaction = pg_current_xact_id()::text::bigint
        FOR SHARE OF v;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'an element arrives only with its new team item version' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_feedback() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.review r
        WHERE r.id = NEW.review_id AND r.workspace_id = NEW.workspace_id AND r.audience = 'TEAM'
        AND (r.feedback_producer = 'TEAM'
            OR (r.feedback_producer = 'OBSERVATIONS' AND NEW.state = 'WITHHELD'));
    IF NOT FOUND THEN
        RAISE EXCEPTION 'team feedback records only a team review that its producer took' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_item() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.project_team t
        WHERE t.id = NEW.team_id AND t.workspace_id = NEW.workspace_id AND t.removed_at IS NULL
        FOR SHARE;
    IF NOT FOUND OR NEW.removed_at IS NOT NULL THEN
        RAISE EXCEPTION 'a team item needs a standing project team' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_item_version() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    item_team uuid;
BEGIN
    IF NEW.state != 'AVAILABLE' THEN
        RAISE EXCEPTION 'a new team item version is available' USING ERRCODE = '23514';
    END IF;
    PERFORM 1 FROM public.account a WHERE a.id = NEW.submitted_by AND a.status = 'ACTIVE' FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team item version needs an active account' USING ERRCODE = '23514';
    END IF;
    SELECT i.team_id INTO item_team FROM public.team_item i
        WHERE i.id = NEW.item_id AND i.workspace_id = NEW.workspace_id;
    PERFORM 1 FROM public.project_team t WHERE t.id = item_team AND t.workspace_id = NEW.workspace_id
        FOR KEY SHARE;
    PERFORM 1 FROM public.project_team_member m
        WHERE m.team_id = item_team AND m.workspace_id = NEW.workspace_id AND m.account_id = NEW.submitted_by
        FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team item version needs a member of the item''s team' USING ERRCODE = '23514';
    END IF;
    PERFORM 1 FROM public.project_team t
        WHERE t.id = item_team AND t.workspace_id = NEW.workspace_id AND t.removed_at IS NULL FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team item version needs a standing project team' USING ERRCODE = '23514';
    END IF;
    PERFORM 1 FROM public.team_item i
        WHERE i.id = NEW.item_id AND i.workspace_id = NEW.workspace_id AND i.removed_at IS NULL FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team item version needs a standing item' USING ERRCODE = '23514';
    END IF;
    NEW.created_in_transaction := pg_current_xact_id()::text::bigint;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_message_choice() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1
    FROM public.problem p
    JOIN public.result r ON r.id = p.result_id AND r.workspace_id = p.workspace_id
    JOIN public.team_result l ON l.result_id = r.id AND l.workspace_id = r.workspace_id
    WHERE p.id = NEW.choice_problem_id AND p.workspace_id = NEW.workspace_id AND l.team_id = NEW.team_id
        AND r.practice_id = NEW.choice_practice_id AND p.identity = NEW.choice_problem_identity;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a choice names a problem of its team''s result, with its practice and identity'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_message_source() RETURNS trigger
    LANGUAGE plpgsql
    AS $_$
DECLARE
    target uuid;
BEGIN
    PERFORM 1 FROM public.team_message m
        WHERE m.id = NEW.message_id AND m.team_id = NEW.team_id AND m.workspace_id = NEW.workspace_id
            AND m.status = 'COMPOSED' AND m.redacted_at IS NULL
        FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a source belongs to a composed mentor message of its team that has its content'
            USING ERRCODE = '23514';
    END IF;
    IF NEW.ref_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' THEN
        RAISE EXCEPTION 'a source names its target by the canonical id' USING ERRCODE = '23514';
    END IF;
    target := NEW.ref_id::uuid;
    -- The share lock comes before the rule, so a redaction beside the insert waits or wins: the rule is read in its
    -- own statement, after the wait.
    CASE NEW.kind
    WHEN 'MESSAGE' THEN
        PERFORM 1 FROM public.team_message m WHERE m.id = target AND m.workspace_id = NEW.workspace_id FOR SHARE;
    WHEN 'VERSION' THEN
        PERFORM 1 FROM public.team_item_version v WHERE v.id = target AND v.workspace_id = NEW.workspace_id FOR SHARE;
    WHEN 'RESULT' THEN
        PERFORM 1 FROM public.result r WHERE r.id = target AND r.workspace_id = NEW.workspace_id FOR SHARE;
    WHEN 'PROBLEM' THEN
        PERFORM 1 FROM public.problem p WHERE p.id = target AND p.workspace_id = NEW.workspace_id FOR SHARE;
    WHEN 'REVIEW' THEN
        PERFORM 1 FROM public.review r WHERE r.id = target AND r.workspace_id = NEW.workspace_id FOR SHARE;
    WHEN 'DECISION' THEN
        PERFORM 1 FROM public.team_decision d WHERE d.id = target AND d.workspace_id = NEW.workspace_id FOR SHARE;
    WHEN 'ADVICE' THEN
        PERFORM 1 FROM public.team_advice_revision r
            WHERE r.id = target AND r.workspace_id = NEW.workspace_id FOR SHARE;
    ELSE
        RAISE EXCEPTION 'this kind of team message source has no admission rule' USING ERRCODE = '23514';
    END CASE;
    IF NOT public.team_message_source_stands(NEW.workspace_id, NEW.team_id, NEW.kind, target) THEN
        RAISE EXCEPTION 'a source names a standing target of the team of its message' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $_$;

CREATE FUNCTION public.admit_team_result() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1
    FROM public.result r
    JOIN public.item i ON i.id = r.item_id AND i.workspace_id = r.workspace_id
    JOIN public.team_item t ON t.id = i.source_id AND t.workspace_id = r.workspace_id
    JOIN public.review rv ON rv.id = r.review_id AND rv.workspace_id = r.workspace_id
    JOIN public.team_item_version v
        ON v.id::text = r.item_version AND v.item_id = t.id AND v.workspace_id = r.workspace_id
    WHERE r.id = NEW.result_id AND r.workspace_id = NEW.workspace_id
        AND r.person_account_id IS NULL
        AND i.kind LIKE 'team.%' AND t.kind = i.kind AND t.team_id = NEW.team_id
        AND rv.audience = 'TEAM' AND rv.audience_team_id = NEW.team_id AND rv.version_kind = 'SUBMITTED_VERSION';
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team result link needs a team review of a version of that team''s item'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_snapshot() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.team_item_version v
        WHERE v.id = NEW.version_id AND v.workspace_id = NEW.workspace_id AND v.state = 'AVAILABLE'
        AND v.created_in_transaction = pg_current_xact_id()::text::bigint
        FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a snapshot arrives only with its new team item version' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.admit_team_thread() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.review r
        WHERE r.id = NEW.review_id AND r.workspace_id = NEW.workspace_id
            AND r.audience = 'TEAM' AND r.audience_team_id = NEW.team_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a team thread discusses a review for its own team' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.capture_repository_observations(p_workspace bigint, p_provider bigint, p_monitor bigint) RETURNS TABLE(connection_id bigint, credentials_generation bigint, lifecycle_generation bigint, monitor_id bigint, native_id bigint, proof_generation bigint, observed_at timestamp with time zone)
    LANGUAGE sql STABLE
    AS $$
    SELECT c.id, c.credentials_generation, c.lifecycle_generation,
           m.id, m.native_id, m.proof_generation, statement_timestamp()
    FROM public.identity_provider AS p
    LEFT JOIN public.connection AS c ON c.kind = p.type AND c.config ->> 'serverUrl' = p.server_url
        AND c.workspace_id = p_workspace AND c.state = 'ACTIVE'
    LEFT JOIN public.repository_to_monitor AS m ON m.workspace_id = c.workspace_id
        AND (p_monitor IS NULL OR m.id = p_monitor)
    WHERE p.id = p_provider
    ORDER BY m.id
$$;

CREATE FUNCTION public.card_command_export(command_keys jsonb) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
        SELECT jsonb_build_object('operation_id', c.operation_id, 'workspace_id', c.workspace_id)
            || CASE WHEN f.person_account_id = public.current_owner_account() THEN jsonb_build_object(
                'feedback_id', c.feedback_id, 'copy_feedback_id', c.copy_feedback_id,
                'command', c.command, 'state', c.state, 'reason', c.reason,
                'confirmed_at', c.confirmed_at, 'settled_at', c.settled_at)
               ELSE '{}'::jsonb END
        FROM jsonb_to_recordset(command_keys) AS k(operation_id uuid, workspace_id bigint)
        JOIN public.card_command c USING (operation_id, workspace_id)
        JOIN public.feedback f ON f.workspace_id=c.workspace_id AND f.id=c.feedback_id
        ORDER BY c.operation_id
    $$;

CREATE FUNCTION public.card_command_keys(feedback_ids uuid[]) RETURNS TABLE(operation_id uuid, workspace_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
        SELECT c.operation_id, c.workspace_id FROM public.card_command c
        WHERE c.feedback_id = ANY(feedback_ids) OR c.copy_feedback_id = ANY(feedback_ids)
    $$;

CREATE FUNCTION public.check_result_children(p_id uuid) RETURNS void
    LANGUAGE plpgsql
    AS $$
DECLARE r public.result%ROWTYPE; n bigint; worst integer; expected varchar(16);
BEGIN
  SELECT * INTO r FROM public.result WHERE id=p_id FOR NO KEY UPDATE;
  IF NOT FOUND THEN RETURN; END IF;
  SELECT count(*),max(CASE severity WHEN 'CRITICAL' THEN 3 WHEN 'MAJOR' THEN 2
                       WHEN 'MINOR' THEN 1 WHEN 'TRIVIAL' THEN 0 END)
    INTO n,worst FROM public.problem WHERE result_id=p_id;
  IF (r.outcome='NOT_MET') <> (n>0) THEN
    RAISE EXCEPTION 'result % has invalid problem count',p_id USING ERRCODE='23514';
  END IF;
  IF r.evidence_version=1 AND EXISTS(SELECT 1 FROM public.problem
       WHERE result_id=p_id AND (basis IS NULL OR jsonb_array_length(citations)=0)) THEN
    RAISE EXCEPTION 'result % has incomplete problem proof',p_id USING ERRCODE='23514';
  END IF;
  expected := CASE worst WHEN 3 THEN 'CRITICAL' WHEN 2 THEN 'MAJOR'
                       WHEN 1 THEN 'MINOR' WHEN 0 THEN 'TRIVIAL' END;
  IF r.severity IS DISTINCT FROM expected THEN
    UPDATE public.result SET severity=expected WHERE id=p_id;
  END IF;
END $$;

CREATE FUNCTION public.check_result_lineage() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.lineage_setup_id IS DISTINCT FROM (SELECT v.lineage_setup_id FROM public.review v
            WHERE v.id = NEW.review_id AND v.workspace_id = NEW.workspace_id) THEN
        RAISE EXCEPTION 'a result takes the lineage of its review' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.check_review_item_scope(p_review uuid, p_practice bigint, p_item bigint) RETURNS void
    LANGUAGE plpgsql
    AS $$
DECLARE a public.review_item%ROWTYPE; v public.review%ROWTYPE; r public.result%ROWTYPE; pinned bigint; lvl varchar(8);
BEGIN
 SELECT * INTO a FROM public.review_item WHERE review_id=p_review AND practice_id=p_practice AND item_id=p_item;
 IF NOT FOUND THEN RETURN; END IF;
 SELECT * INTO v FROM public.review WHERE id=a.review_id AND workspace_id=a.workspace_id;
 IF NOT FOUND THEN RAISE EXCEPTION 'assignment review is outside workspace' USING ERRCODE='23503'; END IF;
 SELECT level INTO lvl FROM public.review_practice WHERE review_id=a.review_id AND practice_id=a.practice_id
   AND workspace_id=a.workspace_id;
 IF (lvl IS DISTINCT FROM 'MEMBER' AND a.item_id<>v.item_id) OR (lvl='MEMBER' AND (v.kind<>'SCAN' OR NOT EXISTS(
   SELECT 1 FROM public.item i JOIN public.review_practice p
     ON p.review_id=a.review_id AND p.practice_id=a.practice_id AND p.workspace_id=a.workspace_id
     JOIN public.practice_version pv ON pv.id=p.practice_version_id AND pv.practice_id=p.practice_id AND pv.workspace_id=p.workspace_id
     WHERE i.id=a.item_id AND i.workspace_id=a.workspace_id
       AND i.kind=(pv.definition->'scan'->>'itemKind') AND i.parent_id=v.item_id))) THEN
  RAISE EXCEPTION 'assignment is outside review scope' USING ERRCODE='23514'; END IF;
 IF a.job_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM public.review_job j WHERE j.id=a.job_id
   AND j.workspace_id=a.workspace_id AND j.review_id=a.review_id) THEN
  RAISE EXCEPTION 'assignment job belongs to another review' USING ERRCODE='23514'; END IF;
 IF a.result_id IS NOT NULL THEN
  SELECT * INTO r FROM public.result WHERE id=a.result_id AND workspace_id=a.workspace_id;
  SELECT practice_version_id INTO pinned FROM public.review_practice WHERE review_id=a.review_id
    AND practice_id=a.practice_id AND workspace_id=a.workspace_id;
  IF (r.item_version IS DISTINCT FROM a.item_version AND NOT (
       a.state='REUSED' AND v.kind='ITEM' AND EXISTS(
         SELECT 1 FROM public.review prior WHERE prior.id=r.review_id
           AND prior.workspace_id=a.workspace_id AND prior.kind='ITEM')))
    OR r.practice_version_id IS DISTINCT FROM pinned
    OR (a.state='JUDGED' AND r.review_id<>a.review_id) THEN
   RAISE EXCEPTION 'assignment result differs from frozen work/practice' USING ERRCODE='23514'; END IF;
 END IF;
END $$;

CREATE FUNCTION public.clear_composer_answers() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    UPDATE public.composer_transcript_part SET answer = NULL
     WHERE run_id = OLD.id AND workspace_id = OLD.workspace_id AND lease_epoch = OLD.lease_epoch
       AND answer IS NOT NULL;
    RETURN NULL;
END $$;

CREATE FUNCTION public.commit_identity_change_skips_erased_user() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF NEW.old_user_id IS NOT NULL AND public.scm_user_erased(NEW.old_user_id) THEN
        NEW.old_user_id := NULL;
    END IF;
    IF NEW.new_user_id IS NOT NULL AND public.scm_user_erased(NEW.new_user_id) THEN
        NEW.new_user_id := NULL;
    END IF;
    RETURN NEW;
END
$$;

CREATE FUNCTION public.config_audit_event_block_mutation() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
            BEGIN
                IF TG_OP = 'DELETE' THEN
                    -- The erasure of a person ends their personal space, and its trail with it: the space had one
                    -- member, so the trail is that person's alone. The erasure suspends the space first.
                    -- Schema-qualified: the trigger runs as the caller, so a session's temporary table must not
                    -- stand in for the workspace and unlock a team's trail.
                    IF EXISTS (SELECT 1 FROM public.workspace w WHERE w.id = OLD.workspace_id
                                 AND w.kind = 'PERSONAL' AND w.status = 'SUSPENDED') THEN
                        RETURN OLD;
                    END IF;
                    -- Retention is the other sanctioned delete (ConfigAuditRetentionJob, 365 days).
                    -- Keeping the window here rather than blocking DELETE outright is what lets this
                    -- table stay unpartitioned while still honouring storage limitation (GDPR Art.
                    -- 5(1)(e)). Inside the window the row is untouchable.
                    IF OLD.occurred_at >= now() - interval '365 days' THEN
                        RAISE EXCEPTION 'config_audit_event is append-only: DELETE is only permitted past the 365-day retention window';
                    END IF;
                    RETURN OLD;
                END IF;
                -- Permit ONLY erasure, per column: each redactable column may stay or go to NULL. Per-column
            -- (not all-at-once) so an FK's ON DELETE SET NULL, which touches one column, does not trip
            -- this. Comparing to_jsonb(NEW) minus the redactable keys covers future columns with no edit here.

                IF (NEW.actor_account_id IS NULL OR NEW.actor_account_id = OLD.actor_account_id)
                   AND (NEW.acting_account_id IS NULL OR NEW.acting_account_id = OLD.acting_account_id)
                   AND (NEW.old_value IS NULL OR NEW.old_value = OLD.old_value)
                   AND (NEW.new_value IS NULL OR NEW.new_value = OLD.new_value)
                   AND (NEW.mcp_client_grant_id IS NULL OR NEW.mcp_client_grant_id = OLD.mcp_client_grant_id)
                   AND (NEW.entity_id IS NOT DISTINCT FROM OLD.entity_id
                        OR (OLD.entity_type = 'WORKSPACE_ROLE' AND NEW.entity_id = 'ERASED'))
                   AND (to_jsonb(NEW) - 'entity_id' - 'actor_account_id' - 'acting_account_id' - 'old_value' - 'new_value' - 'mcp_client_grant_id')
                        IS NOT DISTINCT FROM (to_jsonb(OLD) - 'entity_id' - 'actor_account_id' - 'acting_account_id' - 'old_value' - 'new_value' - 'mcp_client_grant_id')
                THEN
                    RETURN NEW;
                END IF;
                RAISE EXCEPTION 'config_audit_event is append-only: only erasure (setting actor refs / snapshots to NULL, or erasing a membership subject) is permitted';
            END;
            $$;

CREATE FUNCTION public.conversation_receipt_words(p_workspace_id bigint, p_feedback_id uuid, p_entry_id uuid, p_turn_id uuid) RETURNS text
    LANGUAGE sql STABLE
    AS $_$
-- The one rule for the words of a conversation receipt: the text of each show_feedback call of the answer that
-- names the feedback by a well-formed id in any letter case and whose tool result is no error, in call order.
-- Only the completed answer of the claiming turn, to the developer of the feedback, counts.
SELECT NULLIF((
  SELECT string_agg(block.value->'arguments'->>'text',E'\n\n' ORDER BY block.position)
  FROM jsonb_array_elements(CASE WHEN jsonb_typeof(e.payload->'message'->'content')='array'
    THEN e.payload->'message'->'content' ELSE '[]'::jsonb END) WITH ORDINALITY AS block(value,position)
  WHERE block.value->>'type'='toolCall' AND block.value->>'name'='show_feedback'
    AND jsonb_typeof(block.value->'arguments'->'text')='string'
    AND block.value->'arguments'->>'feedbackId' ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
    AND lower(block.value->'arguments'->>'feedbackId')=CAST(p_feedback_id AS text)
    AND EXISTS(SELECT 1 FROM public.conversation_entry r
      WHERE r.workspace_id=e.workspace_id AND r.turn_id=e.turn_id AND r.kind='TOOL_RESULT' AND r.redacted_at IS NULL
        AND r.payload->'message'->>'toolCallId'=block.value->>'id'
        AND r.payload->'message'->>'toolName'='show_feedback'
        AND COALESCE(r.payload->'message'->>'isError','false')<>'true')),'')
FROM public.conversation_entry e
JOIN public.conversation c ON(c.id,c.workspace_id)=(e.conversation_id,e.workspace_id)
JOIN public.conversation_turn t ON(t.id,t.workspace_id)=(e.turn_id,e.workspace_id)
JOIN public.feedback f ON(f.id,f.workspace_id)=(p_feedback_id,p_workspace_id) AND f.person_account_id=c.account_id
WHERE e.id=p_entry_id AND e.workspace_id=p_workspace_id AND e.turn_id=p_turn_id
  AND e.kind='ANSWER' AND e.redacted_at IS NULL AND t.status='DONE'
$_$;

CREATE FUNCTION public.current_owner_account() RETURNS bigint
    LANGUAGE sql STABLE
    AS $$ SELECT NULLIF(pg_catalog.current_setting('hephaestus.owner_account', true), '')::bigint $$;

CREATE FUNCTION public.current_owner_team() RETURNS uuid
    LANGUAGE sql STABLE
    AS $$ SELECT NULLIF(pg_catalog.current_setting('hephaestus.owner_team', true), '')::uuid $$;

CREATE FUNCTION public.current_owner_work_place() RETURNS bigint
    LANGUAGE sql STABLE
    AS $$ SELECT NULLIF(pg_catalog.current_setting('hephaestus.owner_work_place', true), '')::bigint $$;

CREATE FUNCTION public.current_owner_workspace() RETURNS bigint
    LANGUAGE sql STABLE
    AS $$ SELECT NULLIF(pg_catalog.current_setting('hephaestus.owner_workspace', true), '')::bigint $$;

CREATE FUNCTION public.delete_departed_team_member_notes() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- The versions in id order before the first note, as every path that ends versions and deletes their notes.
    PERFORM 1 FROM public.team_item_version v
        JOIN public.team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id
        WHERE i.team_id = OLD.team_id AND i.workspace_id = OLD.workspace_id
        AND v.submitted_by = OLD.account_id AND v.state = 'AVAILABLE'
        ORDER BY v.id FOR SHARE OF v;
    DELETE FROM public.team_context c USING public.team_item_version v, public.team_item i
        WHERE c.version_id = v.id AND c.workspace_id = v.workspace_id
        AND i.id = v.item_id AND i.workspace_id = v.workspace_id
        AND i.team_id = OLD.team_id AND i.workspace_id = OLD.workspace_id
        AND v.submitted_by = OLD.account_id;
    RETURN NULL;
END $$;

CREATE FUNCTION public.delete_ended_team_version_content() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    DELETE FROM public.team_snapshot s WHERE s.version_id = NEW.id AND s.workspace_id = NEW.workspace_id;
    DELETE FROM public.team_context c WHERE c.version_id = NEW.id AND c.workspace_id = NEW.workspace_id;
    RETURN NULL;
END $$;

CREATE FUNCTION public.delete_work_end_of_removed_project_team() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    DELETE FROM public.team_project_work_end e WHERE e.workspace_id = NEW.workspace_id AND e.team_id = NEW.id;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.detach_product_feedback_draft_usage() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 UPDATE public.llm_usage_event SET source_id = gen_random_uuid(),
   call_state = CASE WHEN call_state='OPEN' THEN 'SETTLED' ELSE call_state END,
   measurement_verification = CASE WHEN call_state='OPEN' THEN 'UNVERIFIABLE' ELSE measurement_verification END,
   pricing_state = CASE WHEN call_state='OPEN' THEN 'UNPRICED' ELSE pricing_state END,
   cost_usd = CASE WHEN call_state='OPEN' THEN NULL ELSE cost_usd END,
   unreported_calls = CASE WHEN call_state='OPEN' THEN 1 ELSE unreported_calls END
  WHERE source_type='PRODUCT_FEEDBACK_DRAFT' AND workspace_id IS NULL AND source_id=OLD.id;
 DELETE FROM public.agent_run WHERE kind='DRAFT_REPORT' AND split_part(concurrency_key, ':', 2)=OLD.id::text;
 RETURN OLD;
END $$;

CREATE FUNCTION public.empty_detached_team_message() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM public.account a WHERE a.id = OLD.author_account_id) THEN
        NEW.body := NULL;
        NEW.redacted_at := clock_timestamp();
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.end_listings_of_deleted_repository() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM public.end_repository_listings(OLD.provider_id, OLD.native_id);
    RETURN NULL;
END
$$;

CREATE FUNCTION public.end_project_team_memberships() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- Each deleted membership locks the versions of its own team. All of them first, in id order, as an erasure
    -- takes them, so the deletes of several teams cannot deadlock with it.
    PERFORM 1 FROM public.project_team_member m
        WHERE m.account_id = NEW.account_id AND m.workspace_id = NEW.workspace_id
        ORDER BY m.id FOR UPDATE;
    PERFORM 1 FROM public.team_item_version v
        JOIN public.team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id
        JOIN public.project_team_member m ON m.team_id = i.team_id AND m.workspace_id = i.workspace_id
            AND m.account_id = v.submitted_by
        WHERE m.account_id = NEW.account_id AND m.workspace_id = NEW.workspace_id AND v.state = 'AVAILABLE'
        ORDER BY v.id FOR SHARE OF v;
    DELETE FROM public.project_team_member m
        WHERE m.account_id = NEW.account_id AND m.workspace_id = NEW.workspace_id;
    RETURN NULL;
END $$;

CREATE FUNCTION public.end_repository_listings(p_provider bigint, p_native bigint) RETURNS integer
    LANGUAGE plpgsql
    AS $$
DECLARE
    ended integer;
BEGIN
    PERFORM 1 FROM public.repository_to_monitor AS m
    WHERE m.id IN (SELECT public.monitors_of_repository(p_provider, p_native))
    ORDER BY m.id FOR UPDATE OF m;
    UPDATE public.repository_to_monitor AS m
    SET proof_generation = m.proof_generation + 1,
        visibility_class = CASE WHEN m.visibility_class = 'RESTRICTED' THEN 'UNPROVEN' ELSE m.visibility_class END,
        proof_state = CASE WHEN m.visibility_class = 'RESTRICTED' THEN 'PENDING' ELSE m.proof_state END,
        proof_reason = CASE WHEN m.visibility_class = 'RESTRICTED' THEN 'AWAITING_READERS' ELSE m.proof_reason END
    WHERE m.id IN (SELECT public.monitors_of_repository(p_provider, p_native));
    GET DIAGNOSTICS ended = ROW_COUNT;
    RETURN ended;
END
$$;

CREATE FUNCTION public.end_setup_lineage() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    UPDATE public.result SET ended_at = GREATEST(now(), recorded_at), end_reason = 'SETUP_REMOVED'
     WHERE workspace_id = OLD.workspace_id AND lineage_setup_id = OLD.id AND ended_at IS NULL;
    RETURN NULL;
END $$;

CREATE FUNCTION public.enforce_agent_run_subject_outcome() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
 subject_run uuid;
BEGIN
 IF TG_TABLE_NAME='agent_run' THEN
  subject_run := NEW.id;
 ELSE
  subject_run := NEW.run_id;
 END IF;
 IF NOT EXISTS (SELECT 1 FROM public.agent_run r WHERE r.id=subject_run AND r.workspace_id=NEW.workspace_id
                AND r.state='ENDED' AND r.stop_reason='COMPLETED') THEN
  RETURN NULL;
 END IF;
 IF EXISTS (SELECT 1 FROM public.review_job j WHERE j.run_id=subject_run AND j.workspace_id=NEW.workspace_id
            AND j.status <> 'COMPLETED') THEN
  RAISE EXCEPTION 'a review that did not complete cannot have a completed run' USING ERRCODE='23514';
 END IF;
 IF EXISTS (SELECT 1 FROM public.conversation_turn t WHERE t.run_id=subject_run AND t.workspace_id=NEW.workspace_id
            AND t.status <> 'DONE') THEN
  RAISE EXCEPTION 'a turn that did not complete cannot have a completed run' USING ERRCODE='23514';
 END IF;
 RETURN NULL;
END $$;

CREATE FUNCTION public.enforce_consent_decision_append_only() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF TG_OP='DELETE' OR (to_jsonb(NEW)-'account_id') IS DISTINCT FROM (to_jsonb(OLD)-'account_id') OR (NEW.account_id IS NOT NULL AND NEW.account_id IS DISTINCT FROM OLD.account_id) THEN RAISE EXCEPTION 'consent history is append-only' USING ERRCODE='55000'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.enforce_consent_notice_immutable() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
            BEGIN
                RAISE EXCEPTION 'consent_notice is immutable';
            END;
            $$;

CREATE FUNCTION public.enforce_conversation_turn_run() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
 paired record;
BEGIN
 FOR paired IN
  SELECT t.status, t.surface, t.id, r.state, r.kind, t.workspace_id, t.conversation_id, r.concurrency_key
   FROM public.conversation_turn t JOIN public.agent_run r ON (r.id,r.workspace_id)=(t.run_id,t.workspace_id)
   WHERE (TG_TABLE_NAME='conversation_turn' AND t.id=NEW.id)
      OR (TG_TABLE_NAME='agent_run' AND t.run_id=NEW.id)
 LOOP
  IF NOT ((paired.kind='TURN' AND paired.surface IN ('APP','SLACK'))
       OR (paired.kind='DIGEST' AND paired.surface='SYSTEM'))
     THEN
   RAISE EXCEPTION 'a conversation turn needs its conversation run kind' USING ERRCODE='23514';
  END IF;
  IF paired.status IN ('QUEUED','RUNNING') AND paired.concurrency_key <> 'conversation:' || paired.conversation_id THEN
   RAISE EXCEPTION 'a queued or running turn must use its conversation subject' USING ERRCODE='23514';
  END IF;
  IF paired.kind='DIGEST' AND NOT EXISTS(SELECT 1 FROM public.conversation_entry e
      WHERE (e.turn_id,e.workspace_id)=(paired.id,paired.workspace_id) AND e.kind='DIGEST' AND e.surface='SYSTEM') THEN
   RAISE EXCEPTION 'a digest run needs its real system digest stimulus' USING ERRCODE='23514';
  END IF;
  IF NOT ((paired.status='QUEUED' AND paired.state='QUEUED')
       OR (paired.status='RUNNING' AND paired.state='LEASED')
       OR (paired.status='STOPPED' AND paired.state IN ('LEASED','ENDED'))
       OR (paired.status IN ('DONE','FAILED') AND paired.state='ENDED')) THEN
   RAISE EXCEPTION 'a turn that is % needs a run that agrees, not one that is %', paired.status, paired.state USING ERRCODE='23514';
  END IF;
 END LOOP;
 RETURN NULL;
END $$;

CREATE FUNCTION public.enforce_gitlab_review_author() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.author_id IS NULL AND (TG_OP = 'INSERT' OR NEW.native_id IS DISTINCT FROM -NEW.id)
       AND EXISTS (SELECT 1 FROM public.identity_provider p WHERE p.id = NEW.provider_id AND p.type = 'GITLAB') THEN
        RAISE EXCEPTION 'A GitLab review requires a resolved author' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION public.enforce_handed_off_run() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF TG_TABLE_NAME='agent_run' THEN
  IF EXISTS (SELECT 1 FROM public.agent_run r WHERE r.id=NEW.id AND r.workspace_id=NEW.workspace_id
             AND r.state='ENDED' AND r.stop_reason='HANDED_OFF')
     AND NOT EXISTS (SELECT 1 FROM public.review_job j WHERE j.handed_off_run_id=NEW.id AND j.workspace_id=NEW.workspace_id) THEN
   RAISE EXCEPTION 'a handed-off run belongs to the review job that it handed on' USING ERRCODE='23514';
  END IF;
 ELSIF TG_OP='DELETE' THEN
  IF EXISTS (SELECT 1 FROM public.agent_run r WHERE r.id=OLD.handed_off_run_id AND r.workspace_id=OLD.workspace_id) THEN
   RAISE EXCEPTION 'a handed-off run is deleted with its review job' USING ERRCODE='23514';
  END IF;
 ELSIF EXISTS (SELECT 1 FROM public.review_job j WHERE j.id=NEW.id AND j.workspace_id=NEW.workspace_id
               AND j.handed_off_run_id IS NOT NULL
               AND NOT EXISTS (SELECT 1 FROM public.agent_run r WHERE r.id=j.handed_off_run_id
                               AND r.workspace_id=j.workspace_id AND r.state='ENDED'
                               AND r.stop_reason='HANDED_OFF')) THEN
  RAISE EXCEPTION 'a review job keeps only a run that handed it off' USING ERRCODE='23514';
 END IF;
 RETURN NULL;
END $$;

CREATE FUNCTION public.enforce_practice_current_definition() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM public.practice p JOIN public.practice_version v ON(v.id,v.practice_id,v.workspace_id)=(p.current_version_id,p.id,p.workspace_id) WHERE p.id=NEW.id AND coalesce(practice_definition_complete(v.definition),false)) THEN RAISE EXCEPTION 'current practice definition is incomplete' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;

CREATE FUNCTION public.enforce_result_children() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE p uuid;
BEGIN
  IF TG_TABLE_NAME='result' THEN
    PERFORM check_result_children(NEW.id);
  ELSE
    FOR p IN SELECT id FROM public.result WHERE id IN
      (CASE WHEN TG_OP<>'INSERT' THEN OLD.result_id END,
       CASE WHEN TG_OP<>'DELETE' THEN NEW.result_id END) ORDER BY id
    LOOP PERFORM check_result_children(p); END LOOP;
  END IF;
  RETURN NULL;
END $$;

CREATE FUNCTION public.enforce_review_item_scope() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN PERFORM check_review_item_scope(NEW.review_id,NEW.practice_id,NEW.item_id); RETURN NULL; END $$;

CREATE FUNCTION public.enforce_review_job_run() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
 job_status varchar;
 run_state varchar;
BEGIN
 FOR job_status, run_state IN
  SELECT j.status, r.state FROM public.review_job j JOIN public.agent_run r ON r.id = j.run_id
   WHERE (TG_TABLE_NAME = 'review_job' AND j.id = NEW.id) OR (TG_TABLE_NAME = 'agent_run' AND j.run_id = NEW.id)
 LOOP
  IF NOT ((job_status = 'QUEUED' AND run_state = 'QUEUED')
       OR (job_status = 'RUNNING' AND run_state = 'LEASED')
       OR (job_status NOT IN ('QUEUED', 'RUNNING') AND run_state = 'ENDED')) THEN
   RAISE EXCEPTION 'a review job that is % needs a run that agrees, not one that is %', job_status, run_state
    USING ERRCODE = '23514';
  END IF;
 END LOOP;
 RETURN NULL;
END $$;

CREATE FUNCTION public.erase_repository_readers(identities jsonb) RETURNS bigint
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    WITH erased AS (
        DELETE FROM public.resource_reader r USING public.repository_reader_keys(identities) k
        WHERE r.workspace_id = k.workspace_id AND r.repository_to_monitor_id = k.repository_to_monitor_id
          AND r.provider_id = k.provider_id AND r.reader_native_id = k.reader_native_id RETURNING 1
    ) SELECT count(*) FROM erased
$$;

CREATE FUNCTION public.erasure_export_owners(selections jsonb) RETURNS SETOF bigint
    LANGUAGE sql STABLE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT owner.account_id FROM (
        SELECT f.person_account_id AS account_id FROM public.feedback f
        WHERE f.id IN (SELECT CAST(frozen.row -> 'columns' ->> 'id' AS uuid)
                       FROM jsonb_array_elements(COALESCE(selections -> 'feedback' -> 'rows', '[]'::jsonb)) frozen(row))
        UNION
        SELECT c.account_id FROM public.conversation_entry e
        JOIN public.conversation c ON c.id = e.conversation_id AND c.workspace_id = e.workspace_id
        WHERE e.id IN (SELECT CAST(frozen.row -> 'columns' ->> 'id' AS uuid)
                       FROM jsonb_array_elements(COALESCE(
                           selections -> 'conversation_entry_feedback_copy' -> 'rows', '[]'::jsonb)) frozen(row))
        UNION
        SELECT c.account_id FROM public.feedback_copy fc
        JOIN public.conversation_turn t ON t.id = fc.conversation_turn_id AND t.workspace_id = fc.workspace_id
        JOIN public.conversation c ON c.id = t.conversation_id AND c.workspace_id = t.workspace_id
        WHERE fc.id IN (SELECT CAST(frozen.row -> 'columns' ->> 'id' AS uuid)
                        FROM jsonb_array_elements(COALESCE(selections -> 'feedback_copy' -> 'rows', '[]'::jsonb)) frozen(row))
        UNION
        SELECT c.account_id FROM public.feedback_copy fc
        JOIN public.conversation_entry e ON e.id = fc.conversation_entry_id AND e.workspace_id = fc.workspace_id
        JOIN public.conversation c ON c.id = e.conversation_id AND c.workspace_id = e.workspace_id
        WHERE fc.id IN (SELECT CAST(frozen.row -> 'columns' ->> 'id' AS uuid)
                        FROM jsonb_array_elements(COALESCE(selections -> 'feedback_copy' -> 'rows', '[]'::jsonb)) frozen(row))
        UNION
        SELECT c.account_id FROM public.conversation c
        WHERE c.workspace_id IN (
            SELECT CAST(frozen.row -> 'columns' ->> 'workspace_id' AS bigint)
            FROM jsonb_array_elements(COALESCE(
                selections -> 'conversation_entry_tool_result_copy' -> 'rows', '[]'::jsonb)) frozen(row))
    ) owner
    WHERE owner.account_id IS NOT NULL
    ORDER BY 1
$$;

CREATE FUNCTION public.feedback_content_digest(p_id uuid) RETURNS character varying
    LANGUAGE sql STABLE STRICT
    AS $$
 SELECT encode(sha256(convert_to(jsonb_build_object('workspaceId',f.workspace_id,'reviewId',f.review_id,'developerId',f.person_account_id,'destination',f.destination,'itemId',f.item_id,'itemVersion',r.item_version,'body',f.body,
 'basis',COALESCE((SELECT jsonb_agg(jsonb_build_object('resultId',b.result_id,'problemId',b.problem_id) ORDER BY b.result_id::text,b.problem_id::text NULLS FIRST) FROM public.feedback_basis b WHERE b.feedback_id=f.id),'[]'::jsonb),
 'copies',COALESCE((SELECT jsonb_agg(jsonb_build_object('id',v.id,'kind',CASE WHEN v.kind IN('LINE_NOTE','FILE_NOTE') THEN 'NOTE' ELSE v.kind END,'position',v.position,'body',CASE WHEN v.kind='CHAT_TURN' THEN NULL ELSE v.body END,'path',v.path,'startLine',v.start_line,'endLine',v.end_line,'side',v.side) ORDER BY v.position) FROM public.feedback_copy v WHERE v.feedback_id=f.id),'[]'::jsonb))::text,'UTF8')),'hex')::varchar(64)
 FROM public.feedback f JOIN public.review r ON r.id=f.review_id AND r.workspace_id=f.workspace_id WHERE f.id=p_id
$$;

CREATE FUNCTION public.feedback_package_digest(p_digests text[]) RETURNS character varying
    LANGUAGE plpgsql IMMUTABLE STRICT
    AS $_$
BEGIN
 IF array_ndims(p_digests)>1 OR EXISTS(SELECT 1 FROM unnest(p_digests) d WHERE d IS NULL OR d !~ '^[0-9a-f]{64}$') THEN
  RAISE EXCEPTION 'package pieces must be an ordered list of SHA-256 digests' USING ERRCODE='23514';
 END IF;
 RETURN encode(sha256(convert_to(to_jsonb(p_digests)::text,'UTF8')),'hex')::varchar(64);
END $_$;

CREATE FUNCTION public.forget_conversation_turn_run() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 DELETE FROM public.agent_run WHERE id = OLD.run_id AND workspace_id = OLD.workspace_id;
 RETURN NULL;
END $$;

CREATE FUNCTION public.forget_readers_of_repositories(p_repository_ids bigint[], p_user_ids bigint[]) RETURNS void
    LANGUAGE plpgsql
    AS $$
DECLARE
    target record;
BEGIN
    IF cardinality(p_repository_ids) = 0 OR cardinality(p_user_ids) = 0 THEN
        RETURN;
    END IF;
    FOR target IN
        SELECT r.provider_id AS provider, array_agg(r.native_id ORDER BY r.native_id) AS repositories
        FROM public.repository AS r
        WHERE r.id = ANY (p_repository_ids)
        GROUP BY r.provider_id
        ORDER BY r.provider_id
    LOOP
        PERFORM public.forget_repository_reader(target.provider, target.repositories, u.native_id)
        FROM public."user" AS u
        WHERE u.id = ANY (p_user_ids) AND u.provider_id = target.provider;
    END LOOP;
END
$$;

CREATE FUNCTION public.forget_removed_collaborator() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM public.forget_readers_of_repositories(ARRAY[OLD.repository_id], ARRAY[OLD.user_id]);
    RETURN OLD;
END
$$;

CREATE FUNCTION public.forget_removed_organization_member() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM public.forget_readers_of_repositories(
        ARRAY(SELECT r.id FROM public.repository AS r WHERE r.organization_id = OLD.organization_id),
        ARRAY[OLD.user_id]);
    RETURN OLD;
END
$$;

CREATE FUNCTION public.forget_removed_team_access() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM public.forget_readers_of_repositories(
        ARRAY[OLD.repository_id],
        ARRAY(SELECT t.user_id FROM public.team_membership AS t WHERE t.team_id = OLD.team_id));
    RETURN OLD;
END
$$;

CREATE FUNCTION public.forget_removed_team_member() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM public.forget_readers_of_repositories(
        ARRAY(SELECT p.repository_id FROM public.team_repository_permission AS p WHERE p.team_id = OLD.team_id),
        ARRAY[OLD.user_id]);
    RETURN OLD;
END
$$;

CREATE FUNCTION public.forget_repository_reader(p_provider bigint, p_repositories bigint[], p_reader bigint) RETURNS integer
    LANGUAGE plpgsql
    AS $$
DECLARE
    previous_workspace text := pg_catalog.current_setting('hephaestus.owner_workspace', true);
    target_native bigint;
    target record;
    counted integer;
    moved integer := 0;
BEGIN
    FOR target_native IN SELECT DISTINCT r FROM unnest(p_repositories) AS r ORDER BY r LOOP
        PERFORM 1 FROM public.repository_to_monitor AS m
        WHERE m.id IN (SELECT public.monitors_of_repository(p_provider, target_native))
        ORDER BY m.id FOR UPDATE OF m;
        UPDATE public.repository_to_monitor AS m
        SET proof_generation = m.proof_generation + 1
        WHERE m.id IN (SELECT public.monitors_of_repository(p_provider, target_native));
        GET DIAGNOSTICS counted = ROW_COUNT;
        moved := moved + counted;
        FOR target IN SELECT m.workspace_id, m.id FROM public.repository_to_monitor m
            WHERE m.id IN (SELECT public.monitors_of_repository(p_provider, target_native)) ORDER BY m.id LOOP
            PERFORM pg_catalog.set_config('hephaestus.owner_workspace', target.workspace_id::text, true);
            DELETE FROM public.resource_reader AS rr
            WHERE rr.workspace_id = target.workspace_id AND rr.repository_to_monitor_id = target.id
                AND rr.provider_id = p_provider AND rr.reader_native_id = p_reader;
        END LOOP;
    END LOOP;
    PERFORM pg_catalog.set_config('hephaestus.owner_workspace', COALESCE(previous_workspace, ''), true);
    RETURN moved;
END
$$;

CREATE FUNCTION public.git_commit_actors_skip_erased_user() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF NEW.author_id IS NOT NULL AND public.scm_user_erased(NEW.author_id) THEN
        NEW.author_id := NULL;
    END IF;
    IF NEW.committer_id IS NOT NULL AND public.scm_user_erased(NEW.committer_id) THEN
        NEW.committer_id := NULL;
    END IF;
    RETURN NEW;
END
$$;

CREATE FUNCTION public.guard_account() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF OLD.status = 'DELETED' AND NEW.status IS DISTINCT FROM OLD.status THEN
  RAISE EXCEPTION 'a deleted account keeps its status' USING ERRCODE = '55000';
 END IF;
 IF OLD.status = 'DELETING' AND NEW.status NOT IN ('DELETING', 'DELETED') THEN
  RAISE EXCEPTION 'an account that is being deleted only moves on to deleted' USING ERRCODE = '55000';
 END IF;
 RETURN NULL;
END $$;

CREATE FUNCTION public.guard_agent_action() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF NEW.uncertainty_resolution IS DISTINCT FROM OLD.uncertainty_resolution THEN
  IF OLD.state = 'UNCERTAIN' AND OLD.write_started_at IS NOT NULL
     AND OLD.kind IN ('DELIVER_FEEDBACK','EDIT_FEEDBACK') AND starts_with(OLD.lane_key,'work-target:')
     AND OLD.uncertainty_resolution IS NULL AND NEW.uncertainty_resolution IS NOT NULL
     AND (to_jsonb(OLD) - 'uncertainty_resolution') = (to_jsonb(NEW) - 'uncertainty_resolution') THEN
   RETURN NEW;
  END IF;
  RAISE EXCEPTION 'only an unresolved work copy accepts a resolution' USING ERRCODE='55000';
 END IF;
 IF ROW(NEW.id,NEW.workspace_id,NEW.kind,NEW.lane_key,NEW.idempotency_key,NEW.delivery_key,NEW.subject_account_id,NEW.native_recipient,NEW.max_attempts,NEW.created_at)
    IS DISTINCT FROM ROW(OLD.id,OLD.workspace_id,OLD.kind,OLD.lane_key,OLD.idempotency_key,OLD.delivery_key,OLD.subject_account_id,OLD.native_recipient,OLD.max_attempts,OLD.created_at) THEN
  RAISE EXCEPTION 'an action identity is immutable' USING ERRCODE='55000';
 END IF;
 IF OLD.state IN ('DONE','UNCERTAIN','FAILED','CANCELLED') THEN
  RAISE EXCEPTION 'an ended action is immutable' USING ERRCODE='55000';
 END IF;
 IF NEW.state <> OLD.state AND NOT (
    (OLD.state = 'PROPOSED' AND NEW.state IN ('ADMITTED','CANCELLED')) OR
    (OLD.state = 'ADMITTED' AND NEW.state IN ('EXECUTING','CANCELLED')) OR
    (OLD.state = 'EXECUTING' AND NEW.state IN ('ADMITTED','DONE','UNCERTAIN','FAILED','CANCELLED')) OR
    (OLD.state IN ('PROPOSED','ADMITTED') AND NEW.state = 'DONE') OR
    (OLD.state IN ('PROPOSED','ADMITTED') AND NEW.state = 'UNCERTAIN' AND NEW.stop_reason = 'RESTORE_UNPROVEN'
      AND COALESCE(OLD.restore_outcome = 'PENDING', false))) THEN
  RAISE EXCEPTION 'action transition % -> % is not allowed', OLD.state, NEW.state USING ERRCODE='23514';
 END IF;
 IF NEW.state = 'DONE' AND OLD.state = 'EXECUTING' AND OLD.leased_until > clock_timestamp()
    AND COALESCE(OLD.restore_outcome = 'PENDING' AND NEW.restore_outcome = 'FOUND', false) THEN
  RAISE EXCEPTION 'a restore check cannot end an action under a live lease' USING ERRCODE='55000';
 END IF;
 IF OLD.state IN ('PROPOSED','ADMITTED') AND NEW.state = 'DONE'
    AND NOT COALESCE(OLD.restore_outcome = 'PENDING' AND NEW.restore_outcome = 'FOUND', false) THEN
  RAISE EXCEPTION 'only a restore check ends an action that has not started' USING ERRCODE='23514';
 END IF;
 IF NEW.lease_epoch <> OLD.lease_epoch THEN
  IF NEW.state <> 'EXECUTING' OR NEW.lease_epoch <> OLD.lease_epoch + 1 OR NEW.attempts <> OLD.attempts + 1 THEN
   RAISE EXCEPTION 'a claim takes the next epoch and the next attempt' USING ERRCODE='23514';
  END IF;
  IF COALESCE(OLD.restore_outcome = 'PENDING', false) THEN
   RAISE EXCEPTION 'a claim never takes an action that waits for its restore check' USING ERRCODE='55000';
  END IF;
  IF OLD.state = 'EXECUTING' AND OLD.leased_until > clock_timestamp() THEN
   RAISE EXCEPTION 'a live lease cannot be taken' USING ERRCODE='55000';
  END IF;
  IF OLD.state = 'EXECUTING' AND OLD.write_started_at IS NOT NULL AND OLD.kind IN ('EMAIL') THEN
   RAISE EXCEPTION 'an at-most-once action whose write started is never taken again' USING ERRCODE='55000';
  END IF;
 ELSIF NEW.state = 'EXECUTING' AND OLD.state <> 'EXECUTING' THEN
  RAISE EXCEPTION 'a claim takes the next epoch' USING ERRCODE='23514';
 END IF;
 IF NEW.payload IS DISTINCT FROM OLD.payload AND NEW.payload IS NOT NULL AND NOT COALESCE((
    OLD.kind = 'EMAIL' AND OLD.payload ->> 'kind' = 'ROLE_CHANGED' AND (
      NEW.payload = jsonb_set(OLD.payload, '{event,change}',
        redact_role_change(OLD.payload #> '{event,change}', (OLD.payload #>> '{event,change,actorAccountId}')::bigint)) OR
      NEW.payload = jsonb_set(OLD.payload, '{event,change}',
        redact_role_change(OLD.payload #> '{event,change}', (OLD.payload #>> '{event,change,accountId}')::bigint)))), false) THEN
  RAISE EXCEPTION 'an action payload changes only to erase role-notice identities' USING ERRCODE='55000';
 END IF;
 IF NEW.write_started_at IS DISTINCT FROM OLD.write_started_at AND NOT (
    (OLD.write_started_at IS NULL AND OLD.state = 'EXECUTING' AND NEW.state = 'EXECUTING' AND NEW.lease_epoch = OLD.lease_epoch) OR
    (NEW.write_started_at IS NULL AND OLD.state = 'EXECUTING' AND NEW.state = 'ADMITTED')) THEN
  RAISE EXCEPTION 'a write fence is set under the lease and cleared only by a proven retry' USING ERRCODE='55000';
 END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_agent_run() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF ROW(NEW.id, NEW.workspace_id, NEW.kind, NEW.band, NEW.created_at, NEW.start_within_seconds)
    IS DISTINCT FROM ROW(OLD.id, OLD.workspace_id, OLD.kind, OLD.band, OLD.created_at, OLD.start_within_seconds) THEN
  RAISE EXCEPTION 'a run''s identity is immutable' USING ERRCODE = '55000';
 END IF;
 IF NEW.concurrency_key IS DISTINCT FROM OLD.concurrency_key AND NOT (OLD.state = 'QUEUED' AND NEW.state = 'QUEUED') THEN
  RAISE EXCEPTION 'only a queued run moves to another subject' USING ERRCODE = '55000';
 END IF;
 IF OLD.state = 'ENDED' THEN
  RAISE EXCEPTION 'an ended run is final' USING ERRCODE = '55000';
 END IF;
 IF NEW.attempt < OLD.attempt THEN
  RAISE EXCEPTION 'a run''s spent attempts never decrease' USING ERRCODE = '23514';
 END IF;
 IF OLD.state = 'QUEUED' AND NEW.state = 'LEASED' THEN
  IF NEW.lease_epoch <> OLD.lease_epoch + 1 THEN
   RAISE EXCEPTION 'a claim takes the next epoch' USING ERRCODE = '23514';
  END IF;
 ELSIF NEW.lease_epoch <> OLD.lease_epoch THEN
  RAISE EXCEPTION 'only a claim changes the epoch' USING ERRCODE = '23514';
 END IF;
 IF OLD.state = 'LEASED' AND NEW.state = 'LEASED' AND NEW.attempt <> OLD.attempt THEN
  RAISE EXCEPTION 'a renewal spends no attempt' USING ERRCODE = '23514';
 END IF;
 IF NEW.deadline IS DISTINCT FROM OLD.deadline
    AND NOT (NEW.deadline IS NULL AND NEW.state = 'QUEUED')
    AND NOT (NEW.deadline IS NOT NULL AND (OLD.deadline IS NULL OR NEW.deadline < OLD.deadline)) THEN
  RAISE EXCEPTION 'a run''s deadline only moves earlier, until a requeue clears it' USING ERRCODE = '23514';
 END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_agent_sandbox() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF TG_OP = 'INSERT' THEN
  IF NEW.address IS NOT NULL THEN
   RAISE EXCEPTION 'a sandbox binds its address when it becomes ready' USING ERRCODE = '55000';
  END IF;
  RETURN NEW;
 END IF;
 IF ROW(NEW.id, NEW.workspace_id, NEW.subject_key, NEW.kind, NEW.claim_name, NEW.created_at, NEW.shutdown_at)
    IS DISTINCT FROM ROW(OLD.id, OLD.workspace_id, OLD.subject_key, OLD.kind, OLD.claim_name, OLD.created_at, OLD.shutdown_at) THEN
  RAISE EXCEPTION 'a sandbox''s identity is immutable' USING ERRCODE = '55000';
 END IF;
 IF OLD.state = 'DELETING' AND NEW.state <> 'DELETING' THEN
  RAISE EXCEPTION 'a sandbox that is being deleted is never live again' USING ERRCODE = '55000';
 END IF;
 IF OLD.state = 'READY' AND NEW.state = 'REQUESTED' THEN
  RAISE EXCEPTION 'a ready sandbox is never requested again' USING ERRCODE = '23514';
 END IF;
 IF NEW.address IS DISTINCT FROM OLD.address
    AND NOT (OLD.address IS NULL AND NEW.address IS NOT NULL AND OLD.state = 'REQUESTED' AND NEW.state = 'READY') THEN
  RAISE EXCEPTION 'a sandbox binds its address when it becomes ready' USING ERRCODE = '55000';
 END IF;
 IF NEW.last_used_at < OLD.last_used_at THEN
  RAISE EXCEPTION 'a sandbox''s last use never goes back' USING ERRCODE = '23514';
 END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_authorization_stamp() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.authorization_stamp IS DISTINCT FROM OLD.authorization_stamp THEN
        RAISE EXCEPTION 'work keeps the authorization stamp it was requested under' USING ERRCODE = '55000';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_feedback_copy_fence() RETURNS trigger
    LANGUAGE plpgsql
    AS $_$
DECLARE shown_text text;
BEGIN
 IF NEW.write_marker IS DISTINCT FROM OLD.write_marker AND NOT (
     OLD.kind <> 'CHAT_TURN' AND OLD.state = 'PLANNED' AND NEW.state = 'PLANNED'
     AND OLD.external_ref IS NULL AND NEW.external_ref IS NULL AND OLD.posted_at IS NULL AND NEW.posted_at IS NULL
     AND (OLD.write_started_at IS NULL OR OLD.readback IS NOT DISTINCT FROM 'ABSENT')
     AND COALESCE(NEW.write_marker ~ '^<!-- hephaestus:v1 lane=[0-9a-f]{40} gen=[1-9][0-9]* key=work:v1:[0-9a-f]{40} part=(summary|(line|file)-[0-9]+) -->$', false)) THEN
  RAISE EXCEPTION 'a marker can change only before a copy writes' USING ERRCODE='55000';
 END IF;
 IF OLD.thread_ref IS NOT NULL AND NEW.thread_ref IS DISTINCT FROM OLD.thread_ref THEN
  RAISE EXCEPTION 'physical copy thread binding is immutable' USING ERRCODE='55000';
 END IF;
 IF OLD.write_started_at IS NOT NULL THEN
  IF NEW.write_started_at IS DISTINCT FROM OLD.write_started_at OR
     ROW(NEW.id,NEW.workspace_id,NEW.feedback_id,NEW.position,NEW.write_key,NEW.path,NEW.start_line,NEW.end_line,NEW.side)
     IS DISTINCT FROM ROW(OLD.id,OLD.workspace_id,OLD.feedback_id,OLD.position,OLD.write_key,OLD.path,OLD.start_line,OLD.end_line,OLD.side) THEN
   RAISE EXCEPTION 'physical write fence is immutable' USING ERRCODE='55000';
  END IF;
  IF NEW.conversation_turn_id IS DISTINCT FROM OLD.conversation_turn_id AND NOT
     (NEW.conversation_turn_id IS NULL AND NOT EXISTS(SELECT 1 FROM public.conversation_turn WHERE id=OLD.conversation_turn_id AND workspace_id=OLD.workspace_id)) THEN
   RAISE EXCEPTION 'conversation turn binding is immutable' USING ERRCODE='55000';
  END IF;
  IF OLD.conversation_entry_id IS NOT NULL AND NEW.conversation_entry_id IS DISTINCT FROM OLD.conversation_entry_id AND NOT
     (NEW.conversation_entry_id IS NULL AND NOT EXISTS(SELECT 1 FROM public.conversation_entry WHERE id=OLD.conversation_entry_id AND workspace_id=OLD.workspace_id)) THEN
   RAISE EXCEPTION 'conversation answer binding is immutable' USING ERRCODE='55000';
  END IF;
  IF OLD.conversation_entry_id IS NULL AND NEW.conversation_entry_id IS NOT NULL AND OLD.posted_at IS NOT NULL THEN
   RAISE EXCEPTION 'conversation answer binding is immutable' USING ERRCODE='55000';
  END IF;
  IF OLD.conversation_entry_id IS NULL AND NEW.conversation_entry_id IS NOT NULL AND NOT EXISTS(
     SELECT 1 FROM public.conversation_entry e JOIN public.conversation c ON(c.id,c.workspace_id)=(e.conversation_id,e.workspace_id)
     JOIN public.feedback f ON(f.id,f.workspace_id)=(NEW.feedback_id,NEW.workspace_id) AND f.person_account_id=c.account_id
     WHERE e.id=NEW.conversation_entry_id AND e.workspace_id=NEW.workspace_id AND e.kind='ANSWER' AND e.turn_id=NEW.conversation_turn_id) THEN
   RAISE EXCEPTION 'conversation answer must be the claiming turn answer to its developer' USING ERRCODE='23514';
  END IF;
  IF NEW.body IS DISTINCT FROM OLD.body AND NOT(OLD.kind='CHAT_TURN' AND OLD.body IS NULL AND OLD.posted_at IS NULL AND NEW.posted_at IS NOT NULL) THEN
   RAISE EXCEPTION 'physical copy words are immutable' USING ERRCODE='55000';
  END IF;
  -- A conversation receipt keeps no words: its answer is their one home, so a redaction of the answer erases them.
  -- It posts only for the completed answer of its write, and only while that answer shows words for the feedback.
  IF OLD.kind='CHAT_TURN' AND OLD.posted_at IS NULL AND NEW.posted_at IS NOT NULL THEN
   IF NOT(NEW.posted_at>=OLD.write_started_at AND OLD.state IN('WRITE_STARTED','FAILED') AND NEW.state='POSTED' AND
          NEW.conversation_entry_id IS NOT NULL AND NEW.conversation_turn_id IS NOT NULL) THEN
    RAISE EXCEPTION 'conversation receipt posts only for the completed answer of its write' USING ERRCODE='55000';
   END IF;
   shown_text := public.conversation_receipt_words(NEW.workspace_id,NEW.feedback_id,NEW.conversation_entry_id,NEW.conversation_turn_id);
   IF shown_text IS NULL OR shown_text ~ '^[[:space:]]*$' THEN
    RAISE EXCEPTION 'conversation receipt requires the words the completed answer showed' USING ERRCODE='23514';
   END IF;
   -- A server of the previous release still posts the shown words with the receipt, while it rolls out or after a
   -- rollback. Only the person export reads them; a later release clears and refuses them (#5519).
   IF NEW.body IS NOT NULL AND NEW.body IS DISTINCT FROM shown_text THEN
    RAISE EXCEPTION 'conversation receipt must contain the words the completed answer showed' USING ERRCODE='23514';
   END IF;
  END IF;
 ELSIF NEW.write_started_at IS NOT NULL AND NEW.kind='CHAT_TURN' THEN
  IF NEW.body IS NOT NULL OR NEW.state<>'WRITE_STARTED' OR NOT EXISTS(
     SELECT 1 FROM public.conversation_turn t JOIN public.conversation c ON(c.id,c.workspace_id)=(t.conversation_id,t.workspace_id)
     JOIN public.feedback f ON(f.id,f.workspace_id)=(NEW.feedback_id,NEW.workspace_id) AND f.person_account_id=c.account_id
     WHERE t.id=NEW.conversation_turn_id AND t.workspace_id=NEW.workspace_id AND t.status='RUNNING' AND f.destination='CONVERSATION') THEN
   RAISE EXCEPTION 'conversation fence requires a running conversation turn of its developer' USING ERRCODE='23514';
  END IF;
 END IF;
 IF OLD.kind<>NEW.kind AND NOT(OLD.kind='LINE_NOTE' AND NEW.kind='FILE_NOTE') THEN RAISE EXCEPTION 'copy form cannot change except acknowledged fallback' USING ERRCODE='55000'; END IF;
 IF OLD.external_ref IS NOT NULL AND NEW.external_ref IS DISTINCT FROM OLD.external_ref OR OLD.external_url IS NOT NULL AND NEW.external_url IS DISTINCT FROM OLD.external_url OR OLD.posted_at IS NOT NULL AND NEW.posted_at IS DISTINCT FROM OLD.posted_at THEN RAISE EXCEPTION 'physical write receipt is immutable' USING ERRCODE='55000'; END IF;
 RETURN NEW;
END $_$;

CREATE FUNCTION public.guard_feedback_history() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF TG_TABLE_NAME='feedback_decision' THEN
  IF to_jsonb(NEW)-'actor_account_id' IS NOT DISTINCT FROM to_jsonb(OLD)-'actor_account_id' AND (NEW.actor_account_id IS NULL OR NEW.actor_account_id IS NOT DISTINCT FROM OLD.actor_account_id) THEN RETURN NEW; END IF;
  IF NEW.actor_account_id IS NULL
     AND to_jsonb(NEW)-'actor_account_id'-'reason'-'note' IS NOT DISTINCT FROM to_jsonb(OLD)-'actor_account_id'-'reason'-'note'
     AND (NEW.reason IS NOT DISTINCT FROM OLD.reason OR (OLD.reason IS NOT NULL AND NEW.reason='Erased administrator text'))
     AND (NEW.note IS NULL OR NEW.note IS NOT DISTINCT FROM OLD.note) THEN RETURN NEW; END IF;
 END IF;
 RAISE EXCEPTION 'feedback history is append-only' USING ERRCODE='55000';
END $$;

CREATE FUNCTION public.guard_growth_point() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF OLD.state = 'DELETED' AND NEW IS DISTINCT FROM OLD THEN
        RAISE EXCEPTION 'a deleted growth point is final' USING ERRCODE = '23514';
    END IF;
    IF ROW(NEW.id, NEW.portable_id, NEW.workspace_id, NEW.account_id, NEW.made_by, NEW.identity_key,
            NEW.canonical_item_key, NEW.origin_instance_id, NEW.origin_portable_id)
        IS DISTINCT FROM ROW(OLD.id, OLD.portable_id, OLD.workspace_id, OLD.account_id, OLD.made_by,
            OLD.identity_key, OLD.canonical_item_key, OLD.origin_instance_id, OLD.origin_portable_id) THEN
        RAISE EXCEPTION 'a growth point keeps what identifies it' USING ERRCODE = '23514';
    END IF;
    IF (NEW.comparability_class IS DISTINCT FROM OLD.comparability_class AND NEW.comparability_class IS NOT NULL)
            OR (NEW.work_ref IS DISTINCT FROM OLD.work_ref AND NEW.work_ref IS NOT NULL) THEN
        RAISE EXCEPTION 'a growth point drops its class or item, and never takes another' USING ERRCODE = '23514';
    END IF;
    IF NEW.state IS DISTINCT FROM OLD.state AND NOT (
            (OLD.state = 'ACTIVE' AND NEW.state IN ('WITHDRAWN', 'DELETED'))
            OR (OLD.state = 'WITHDRAWN' AND NEW.state IN ('ACTIVE', 'DELETED'))) THEN
        RAISE EXCEPTION 'a growth point moves from % to % only as its lifecycle allows', OLD.state, NEW.state
            USING ERRCODE = '23514';
    END IF;
    IF NEW.revision < OLD.revision
            OR (ROW(NEW.state, NEW.outcome, NEW.occurred_week) IS DISTINCT FROM ROW(OLD.state, OLD.outcome, OLD.occurred_week)
                AND NEW.revision <= OLD.revision) THEN
        RAISE EXCEPTION 'a growth point raises its revision with every change that a bundle carries'
            USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_item_event_facts() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF ROW(NEW.id,NEW.workspace_id,NEW.item_id,NEW.name,NEW.occurred_at,NEW.found_by,NEW.pending_fence)
    IS DISTINCT FROM ROW(OLD.id,OLD.workspace_id,OLD.item_id,OLD.name,OLD.occurred_at,OLD.found_by,OLD.pending_fence)
    OR (OLD.item_version IS NOT NULL AND NEW.item_version IS DISTINCT FROM OLD.item_version)
    OR (OLD.item_version IS NULL AND NEW.item_version IS NOT NULL AND OLD.state NOT IN ('RECORDED','WAITING')) THEN
  RAISE EXCEPTION 'event facts are immutable' USING ERRCODE='55000'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_item_identity() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF TG_OP='UPDATE' AND (to_jsonb(NEW)-'removed_at') IS DISTINCT FROM (to_jsonb(OLD)-'removed_at') THEN
  RAISE EXCEPTION 'item identity is immutable' USING ERRCODE='55000'; END IF;
 IF TG_OP='INSERT' AND NEW.parent_id IS NOT NULL AND NOT EXISTS
   (SELECT 1 FROM public.item p WHERE p.id=NEW.parent_id AND p.workspace_id=NEW.workspace_id) THEN
  RAISE EXCEPTION 'item parent must already exist in its workspace' USING ERRCODE='23503'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_person_data_request() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF OLD.state = 'COMPLETE' AND NEW.state IS DISTINCT FROM OLD.state THEN
  RAISE EXCEPTION 'a completed person data request keeps its state' USING ERRCODE = '55000';
 END IF;
 RETURN NULL;
END $$;

CREATE FUNCTION public.guard_personal_membership() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM public.workspace w
                WHERE w.id = NEW.workspace_id AND w.kind = 'PERSONAL'
                  AND (w.personal_account_id <> NEW.account_id OR NEW.role <> 'MEMBER')) THEN
        RAISE EXCEPTION 'a personal space has one member: its owner, without an admin role'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.guard_practice_identity() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF ROW(NEW.id,NEW.workspace_id,NEW.slug,NEW.kind) IS DISTINCT FROM ROW(OLD.id,OLD.workspace_id,OLD.slug,OLD.kind) THEN RAISE EXCEPTION 'practice identity is immutable' USING ERRCODE='55000'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_practice_version() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF (to_jsonb(NEW)-'created_by_account_id'-'name'-'review_digest'-'identity_key'-'comparability_class')
      IS DISTINCT FROM (to_jsonb(OLD)-'created_by_account_id'-'name'-'review_digest'-'identity_key'-'comparability_class')
    OR (NEW.created_by_account_id IS NOT NULL AND NEW.created_by_account_id IS DISTINCT FROM OLD.created_by_account_id)
    OR (OLD.identity_key IS NOT NULL
        AND (NEW.identity_key, NEW.comparability_class) IS DISTINCT FROM (OLD.identity_key, OLD.comparability_class)) THEN
  RAISE EXCEPTION 'practice versions are immutable' USING ERRCODE='55000'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_report_draft_call() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF NOT EXISTS (SELECT 1 FROM public.agent_run
                WHERE id=NEW.run_id AND workspace_id IS NULL AND kind='DRAFT_REPORT'
                  AND state='LEASED' AND lease_epoch=NEW.lease_epoch
                  AND concurrency_key='draft:' || NEW.source_id || ':' || NEW.source_attempt) THEN
  RAISE EXCEPTION 'A report call needs its own leased draft run' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_result_facts() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF (to_jsonb(NEW)-'ended_at'-'end_reason'-'severity'-'person_account_id'-'source_kinds') IS DISTINCT FROM
    (to_jsonb(OLD)-'ended_at'-'end_reason'-'severity'-'person_account_id'-'source_kinds')
    AND (OLD.evidence_version<>0
     OR (to_jsonb(NEW)-'summary'-'explanation'-'evidence'-'example'-'coverage') IS DISTINCT FROM
        (to_jsonb(OLD)-'summary'-'explanation'-'evidence'-'example'-'coverage')
     OR NEW.summary IS DISTINCT FROM (CASE WHEN OLD.summary IS NULL THEN NULL ELSE 'Erased text' END)
     OR NEW.explanation IS NOT NULL OR NEW.example IS NOT NULL OR NEW.coverage IS NOT NULL
     OR NEW.evidence IS DISTINCT FROM
        (CASE WHEN OLD.source_kinds IS NULL THEN CAST('{"citations":[{}]}' AS jsonb) END)) THEN
  RAISE EXCEPTION 'result facts are immutable' USING ERRCODE='55000'; END IF;
 IF NEW.source_kinds IS DISTINCT FROM OLD.source_kinds AND (OLD.source_kinds IS NOT NULL
    OR NOT pg_has_role(current_user, (SELECT relowner FROM pg_catalog.pg_class WHERE oid=TG_RELID), 'MEMBER')) THEN
  RAISE EXCEPTION 'result source kinds are recorded once, at insert or by the upgrade' USING ERRCODE='55000'; END IF;
 IF NEW.person_account_id IS DISTINCT FROM OLD.person_account_id AND NOT EXISTS(
   SELECT 1 FROM public.account old_account,public.account target WHERE old_account.id=OLD.person_account_id
    AND old_account.status='UNCLAIMED' AND target.id=NEW.person_account_id AND target.status IN ('ACTIVE','BLOCKED')) THEN
  RAISE EXCEPTION 'result developer can move only from an unclaimed account to its claimed owner' USING ERRCODE='55000'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_result_insert() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE v public.review%ROWTYPE; lvl varchar(8);
BEGIN
 IF NEW.evidence_version<>1 THEN RAISE EXCEPTION 'new results require evidence version 1' USING ERRCODE='23514'; END IF;
 SELECT * INTO v FROM public.review WHERE id=NEW.review_id AND workspace_id=NEW.workspace_id;
 IF NOT FOUND THEN RAISE EXCEPTION 'result review is outside workspace' USING ERRCODE='23503'; END IF;
 IF v.origin='TRIAL' THEN RAISE EXCEPTION 'a trial review has no results' USING ERRCODE='23514'; END IF;
 IF NOT EXISTS(SELECT 1 FROM public.review_practice p WHERE p.review_id=NEW.review_id
      AND p.practice_id=NEW.practice_id AND p.workspace_id=NEW.workspace_id
      AND p.practice_version_id=NEW.practice_version_id) THEN
  RAISE EXCEPTION 'result does not match pinned practice version' USING ERRCODE='23514'; END IF;
 IF NOT EXISTS(SELECT 1 FROM public.review_item a WHERE a.review_id=NEW.review_id AND a.practice_id=NEW.practice_id
  AND a.item_id=NEW.item_id AND a.workspace_id=NEW.workspace_id AND a.item_version=NEW.item_version) THEN
  RAISE EXCEPTION 'result has no frozen review assignment' USING ERRCODE='23514'; END IF;
 SELECT level INTO lvl FROM public.review_practice WHERE review_id=NEW.review_id AND practice_id=NEW.practice_id
   AND workspace_id=NEW.workspace_id;
 IF lvl IS DISTINCT FROM 'MEMBER' AND (NEW.item_id<>v.item_id OR NEW.item_version IS DISTINCT FROM v.item_version) THEN
  RAISE EXCEPTION 'item result differs from review scope/version' USING ERRCODE='23514'; END IF;
 IF lvl='MEMBER' AND (v.kind<>'SCAN' OR NOT EXISTS(SELECT 1 FROM public.item i WHERE i.id=NEW.item_id
   AND i.workspace_id=NEW.workspace_id AND i.parent_id=v.item_id AND EXISTS(SELECT 1 FROM public.review_practice rp JOIN public.practice_version pv ON pv.id=rp.practice_version_id AND pv.practice_id=rp.practice_id AND pv.workspace_id=rp.workspace_id WHERE rp.review_id=NEW.review_id AND rp.practice_id=NEW.practice_id AND rp.workspace_id=NEW.workspace_id AND i.kind=pv.definition->'scan'->>'itemKind'))) THEN
  RAISE EXCEPTION 'scan result is outside pinned item scope' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_review() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF OLD.status IN ('COMPLETE', 'PARTIAL', 'FAILED', 'CANCELLED')
    AND NEW.status IS DISTINCT FROM OLD.status THEN
  RAISE EXCEPTION 'a terminal review keeps its status' USING ERRCODE = '55000';
 END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_review_item_team() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.result_id IS NOT NULL AND EXISTS (
            SELECT 1 FROM public.result r
            JOIN public.review source ON source.id = r.review_id AND source.workspace_id = r.workspace_id
            JOIN public.review reader ON reader.id = NEW.review_id AND reader.workspace_id = NEW.workspace_id
            WHERE r.id = NEW.result_id AND r.workspace_id = NEW.workspace_id
            AND source.audience_team_id IS DISTINCT FROM reader.audience_team_id) THEN
        RAISE EXCEPTION 'a review item names only a result of a review with its team' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_review_item_write() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF TG_OP='INSERT' AND NEW.item_version IS NULL THEN
  RAISE EXCEPTION 'new assignment requires a frozen version' USING ERRCODE='23514'; END IF;
 IF TG_OP='UPDATE' AND ROW(NEW.workspace_id,NEW.review_id,NEW.practice_id,NEW.item_id,NEW.item_version)
   IS DISTINCT FROM ROW(OLD.workspace_id,OLD.review_id,OLD.practice_id,OLD.item_id,OLD.item_version) THEN
  RAISE EXCEPTION 'assignment identity/version is immutable' USING ERRCODE='55000'; END IF;
 IF NEW.state='REUSED' AND (TG_OP='INSERT' OR NEW.state IS DISTINCT FROM OLD.state) AND EXISTS(
   SELECT 1 FROM public.result r WHERE r.id=NEW.result_id AND r.evidence_version=0) THEN
  RAISE EXCEPTION 'new assignments cannot reuse released evidence' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_review_job_handed_off_run() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 RAISE EXCEPTION 'a review job keeps the run that it handed off' USING ERRCODE='23514';
END $$;

CREATE FUNCTION public.guard_review_setup() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF ROW(NEW.id, NEW.workspace_id, NEW.item_kind, NEW.audience, NEW.created_at)
        IS DISTINCT FROM ROW(OLD.id, OLD.workspace_id, OLD.item_kind, OLD.audience, OLD.created_at)
        OR (OLD.removed_at IS NOT NULL AND NEW.removed_at IS DISTINCT FROM OLD.removed_at) THEN
        RAISE EXCEPTION 'a review setup keeps its kind and audience, and a removed one stays removed'
            USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_team_advice() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF ROW(NEW.id, NEW.workspace_id, NEW.team_id, NEW.practice_id, NEW.created_at)
        IS DISTINCT FROM ROW(OLD.id, OLD.workspace_id, OLD.team_id, OLD.practice_id, OLD.created_at) THEN
        RAISE EXCEPTION 'team guidance keeps its team, practice and creation' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_team_advice_reference() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'a team guidance source never changes' USING ERRCODE = '23514';
END $$;

CREATE FUNCTION public.guard_team_advice_revision() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF ROW(NEW.id, NEW.workspace_id, NEW.team_id, NEW.advice_id, NEW.number, NEW.review_id, NEW.cited_count,
            NEW.source_count, NEW.written_at)
        IS DISTINCT FROM ROW(OLD.id, OLD.workspace_id, OLD.team_id, OLD.advice_id, OLD.number, OLD.review_id,
            OLD.cited_count, OLD.source_count, OLD.written_at)
        OR (NEW.text IS NOT NULL AND NEW.text IS DISTINCT FROM OLD.text)
        OR (OLD.stale_at IS NOT NULL AND NEW.stale_at IS DISTINCT FROM OLD.stale_at) THEN
        RAISE EXCEPTION 'a team guidance revision only loses its text' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_team_decision() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF ROW(NEW.id, NEW.workspace_id, NEW.team_id, NEW.root_id, NEW.supersedes_id, NEW.version_id, NEW.practice_id,
            NEW.problem_identity, NEW.state, NEW.note, NEW.decided_at)
        IS DISTINCT FROM ROW(OLD.id, OLD.workspace_id, OLD.team_id, OLD.root_id, OLD.supersedes_id, OLD.version_id,
            OLD.practice_id, OLD.problem_identity, OLD.state, OLD.note, OLD.decided_at)
        OR NEW.decided_by IS NOT NULL THEN
        RAISE EXCEPTION 'a team decision is append-only: only an erasure drops its author' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_team_item() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF ROW(NEW.id, NEW.workspace_id, NEW.team_id, NEW.kind, NEW.created_at)
        IS DISTINCT FROM ROW(OLD.id, OLD.workspace_id, OLD.team_id, OLD.kind, OLD.created_at)
        OR (OLD.removed_at IS NOT NULL AND NEW.removed_at IS DISTINCT FROM OLD.removed_at) THEN
        RAISE EXCEPTION 'a team item keeps its identity, and a removed item stays removed' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_team_item_version() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF ROW(NEW.id, NEW.workspace_id, NEW.item_id, NEW.sequence_number, NEW.submitted_at, NEW.request_key,
            NEW.created_in_transaction)
        IS DISTINCT FROM ROW(OLD.id, OLD.workspace_id, OLD.item_id, OLD.sequence_number, OLD.submitted_at,
            OLD.request_key, OLD.created_in_transaction)
        OR (NEW.submitted_by IS NOT NULL AND NEW.submitted_by IS DISTINCT FROM OLD.submitted_by)
        OR (NEW.title IS NOT NULL AND NEW.title IS DISTINCT FROM OLD.title)
        OR NEW.expires_at > OLD.expires_at
        OR (NEW.state IS DISTINCT FROM OLD.state AND OLD.state != 'AVAILABLE' AND NEW.state != 'ERASED')
        OR (NEW.state = 'AVAILABLE' AND OLD.state != 'AVAILABLE') THEN
        RAISE EXCEPTION 'a team item version is immutable and ends once' USING ERRCODE = '23514';
    END IF;
    -- An erasure finds the note through the submitter. A note never arrives later than its version.
    IF OLD.submitted_by IS NOT NULL AND NEW.submitted_by IS NULL AND EXISTS (SELECT 1 FROM public.team_context c
            WHERE c.version_id = NEW.id AND c.workspace_id = NEW.workspace_id) THEN
        RAISE EXCEPTION 'a team item version loses its submitter only after its note' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_team_message() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    redactable text[];
BEGIN
    IF OLD.redacted_at IS NOT NULL OR NEW.redacted_at IS NULL THEN
        RAISE EXCEPTION 'a team message changes only once, when it is redacted' USING ERRCODE = '23514';
    END IF;
    IF OLD.kind = 'MEMBER' THEN
        redactable := ARRAY['author_account_id', 'body', 'redacted_at'];
    ELSIF current_setting('hephaestus.team_redaction', true) = 'on' THEN
        redactable := ARRAY['body', 'body_digest', 'choice', 'revisits', 'redacted_at'];
    ELSE
        RAISE EXCEPTION 'only the redaction function redacts a mentor message' USING ERRCODE = '23514';
    END IF;
    IF to_jsonb(NEW) - redactable IS DISTINCT FROM to_jsonb(OLD) - redactable THEN
        RAISE EXCEPTION 'a redaction changes only the content of a team message' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_team_message_source() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    anchor text[] := ARRAY['anchor_snapshot_id', 'anchor_element_id'];
BEGIN
    IF NEW.anchor_snapshot_id IS NOT NULL OR NEW.anchor_element_id IS NOT NULL
        OR to_jsonb(NEW) - anchor IS DISTINCT FROM to_jsonb(OLD) - anchor THEN
        RAISE EXCEPTION 'a team message source changes only when its anchor goes' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_team_result() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'a team result link never changes' USING ERRCODE = '23514';
END $$;

CREATE FUNCTION public.guard_team_snapshot() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF ROW(NEW.id, NEW.workspace_id, NEW.version_id, NEW.snapshot_key, NEW.role, NEW.entry_route, NEW.content,
            NEW.media_type, NEW.content_sha256, NEW.normalized, NEW.normalized_sha256, NEW.normalizer_id,
            NEW.normalizer_version, NEW.normalized_by, NEW.preview, NEW.source_how, NEW.source_revision,
            NEW.limitations)
        IS DISTINCT FROM ROW(OLD.id, OLD.workspace_id, OLD.version_id, OLD.snapshot_key, OLD.role, OLD.entry_route,
            OLD.content, OLD.media_type, OLD.content_sha256, OLD.normalized, OLD.normalized_sha256,
            OLD.normalizer_id, OLD.normalizer_version, OLD.normalized_by, OLD.preview, OLD.source_how,
            OLD.source_revision, OLD.limitations)
        OR (NEW.live_link IS NOT NULL AND NEW.live_link IS DISTINCT FROM OLD.live_link) THEN
        RAISE EXCEPTION 'a snapshot never changes; only its live link can be removed' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_team_thread() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF to_jsonb(NEW) - 'last_seq' IS DISTINCT FROM to_jsonb(OLD) - 'last_seq' OR NEW.last_seq <= OLD.last_seq THEN
        RAISE EXCEPTION 'a team thread only moves its last position forward' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.guard_usage_call_transition() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF NEW.initial_pricing_state IS DISTINCT FROM OLD.initial_pricing_state THEN
   RAISE EXCEPTION 'A model call keeps its initial pricing state' USING ERRCODE = '23514';
 END IF;
 IF NEW.call_state = OLD.call_state
    OR (OLD.call_state = 'OPEN' AND NEW.call_state IN ('SETTLED', 'ENDED'))
    OR (OLD.call_state = 'SETTLED' AND NEW.call_state = 'ENDED') THEN
   RETURN NEW;
 END IF;
 RAISE EXCEPTION 'Illegal usage call transition: % -> %', OLD.call_state, NEW.call_state USING ERRCODE = '23514';
END $$;

CREATE FUNCTION public.guard_usage_release() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'A released usage period is never changed or deleted: %', OLD.period_start USING ERRCODE = 'restrict_violation';
END
$$;

CREATE FUNCTION public.guard_workspace() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF OLD.status = 'PURGED' AND NEW.status IS DISTINCT FROM OLD.status THEN
  RAISE EXCEPTION 'a purged workspace keeps its status' USING ERRCODE = '55000';
 END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_workspace_kind() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF ROW(NEW.kind, NEW.personal_account_id) IS DISTINCT FROM ROW(OLD.kind, OLD.personal_account_id) THEN
        RAISE EXCEPTION 'a workspace keeps its kind and its personal owner' USING ERRCODE = '55000';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.identity_unlink_narrows_authority() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF OLD.disabled_at IS NULL AND (TG_OP = 'DELETE' OR NEW.disabled_at IS NOT NULL
            OR ROW(NEW.account_id, NEW.provider_id, NEW.provider_user_key, NEW.team_key)
                IS DISTINCT FROM ROW(OLD.account_id, OLD.provider_id, OLD.provider_user_key, OLD.team_key)) THEN
        UPDATE public.account SET authority_generation = authority_generation + 1
            WHERE id = OLD.account_id AND status NOT IN ('DELETING', 'DELETED');
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.invalidate_activity_listing() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_TABLE_NAME = 'team_repository_permission' THEN
        UPDATE public.repository SET readers_listed_at = NULL, readers_generation = readers_generation + 1
        WHERE id = OLD.repository_id;
    ELSIF TG_TABLE_NAME = 'team_membership' THEN
        UPDATE public.repository AS r SET readers_listed_at = NULL, readers_generation = readers_generation + 1
        WHERE r.id IN (SELECT p.repository_id FROM public.team_repository_permission AS p WHERE p.team_id = OLD.team_id);
    ELSE
        UPDATE public.repository SET readers_listed_at = NULL, readers_generation = readers_generation + 1
        WHERE organization_id = OLD.organization_id;
    END IF;
    RETURN OLD;
END
$$;

CREATE FUNCTION public.invalidate_repository_confirmations() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    scope bigint;
    source_kind text;
    blocking_reason text;
BEGIN
    IF TG_TABLE_NAME = 'repository_to_monitor' THEN
        UPDATE public.repository_to_monitor
        SET repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
            proof_generation = GREATEST(proof_generation, OLD.proof_generation + 1),
            visibility_class = 'UNPROVEN', proof_state = 'PENDING', proof_reason = 'AWAITING_READERS'
        WHERE id = NEW.id AND workspace_id = NEW.workspace_id;
        RETURN NULL;
    END IF;
    scope := CASE WHEN TG_OP = 'INSERT' THEN NEW.workspace_id ELSE OLD.workspace_id END;
    source_kind := CASE WHEN TG_OP = 'INSERT' THEN NEW.kind ELSE OLD.kind END;
    IF source_kind NOT IN ('GITHUB', 'GITLAB') THEN RETURN NULL; END IF;

    SELECT public.repository_sync_problem(c.kind, c.attention_problem) INTO blocking_reason
    FROM public.connection c
    WHERE c.workspace_id = scope AND c.kind IN ('GITHUB', 'GITLAB') AND c.state = 'ACTIVE';

    -- Keep monitors after any copy fence and the ProviderSyncLocks sequence (person keys, workspace rows,
    -- account rows). The connection writer takes monitors in forget_repository_reader order: native id, then id.
    -- Proof changes leave keys intact. Scope inserts can hold KEY SHARE on the same monitors in any order.
    PERFORM 1 FROM public.repository_to_monitor WHERE workspace_id = scope ORDER BY native_id, id FOR NO KEY UPDATE;
    -- Repair fences reads begun during the outage. Only a fresh availability answer ends a repository failure.
    UPDATE public.repository_to_monitor
    SET repository_visibility_confirmed_at = NULL, public_observation_at = NULL, proof_generation = proof_generation + 1,
        visibility_class = 'UNPROVEN',
        proof_state = CASE WHEN blocking_reason IS NOT NULL OR unavailable_since IS NOT NULL THEN 'FAILED'
                           WHEN visibility_class IN ('WORKSPACE', 'RESTRICTED')
                             OR proof_reason IN ('CREDENTIAL_REVOKED', 'PROVIDER_SUSPENDED') THEN 'PENDING'
                           ELSE proof_state END,
        proof_reason = CASE WHEN blocking_reason IS NOT NULL THEN blocking_reason
                            WHEN unavailable_since IS NOT NULL THEN 'RESOURCE_UNAVAILABLE'
                            WHEN visibility_class IN ('WORKSPACE', 'RESTRICTED')
                              OR proof_reason IN ('CREDENTIAL_REVOKED', 'PROVIDER_SUSPENDED') THEN 'AWAITING_READERS'
                            ELSE proof_reason END
    WHERE workspace_id = scope;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.issue_merger_skips_erased_user() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF NEW.merged_by_id IS NOT NULL AND public.scm_user_erased(NEW.merged_by_id) THEN
        NEW.merged_by_id := NULL;
    END IF;
    RETURN NEW;
END
$$;

CREATE FUNCTION public.issued_jwt_browser_session() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    BEGIN
        IF NEW.session_id IS NULL AND NEW.browser_session_id IS NULL THEN
            NEW.browser_session_id := COALESCE(
                (SELECT predecessor.browser_session_id
                   FROM public.issued_jwt predecessor
                  WHERE predecessor.jti = NEW.predecessor_jti
                    AND predecessor.account_id = NEW.account_id
                    AND predecessor.session_id IS NULL),
                NEW.jti);
        END IF;
        RETURN NEW;
    END
    $$;

CREATE FUNCTION public.item_event_actor_skips_erased_user() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF NEW.actor_user_id IS NOT NULL AND public.scm_user_erased(NEW.actor_user_id) THEN
        NEW.actor_user_id := NULL;
    END IF;
    RETURN NEW;
END
$$;

CREATE FUNCTION public.keep_project_team_workspace() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.id IS DISTINCT FROM OLD.id OR NEW.workspace_id IS DISTINCT FROM OLD.workspace_id THEN
        RAISE EXCEPTION 'a team project keeps its id and its workspace' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.keep_repository_sync_problem() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    blocking_reason text;
BEGIN
    IF TG_OP = 'INSERT' THEN
        SELECT public.repository_sync_problem(c.kind, c.attention_problem) INTO blocking_reason
        FROM public.connection c
        WHERE c.workspace_id = NEW.workspace_id AND c.kind IN ('GITHUB', 'GITLAB') AND c.state = 'ACTIVE'
        FOR SHARE OF c;
    ELSE
        SELECT public.repository_sync_problem(c.kind, c.attention_problem) INTO blocking_reason
        FROM public.connection c
        WHERE c.workspace_id = NEW.workspace_id AND c.kind IN ('GITHUB', 'GITLAB') AND c.state = 'ACTIVE';
    END IF;
    IF blocking_reason IS NOT NULL THEN
        NEW.repository_visibility_confirmed_at := NULL;
        NEW.public_observation_at := NULL;
        NEW.visibility_class := 'UNPROVEN';
        NEW.proof_state := 'FAILED';
        NEW.proof_reason := blocking_reason;
    END IF;
    RETURN NEW;
END
$$;

CREATE FUNCTION public.keep_team_element_of_available_version() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- Where the snapshot is being deleted or its version has ended, nothing is found.
    PERFORM 1 FROM public.team_snapshot s
        JOIN public.team_item_version v ON v.id = s.version_id AND v.workspace_id = s.workspace_id
        WHERE s.id = OLD.snapshot_id AND s.workspace_id = OLD.workspace_id AND v.state = 'AVAILABLE';
    IF FOUND THEN
        RAISE EXCEPTION 'an element is deleted only with its version''s content' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.keep_team_feedback_of_review() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- Where the review is being deleted, nothing is found.
    PERFORM 1 FROM public.review r WHERE r.id = OLD.review_id AND r.workspace_id = OLD.workspace_id;
    IF FOUND THEN
        RAISE EXCEPTION 'the team feedback of a review goes only with it' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.keep_team_snapshot_of_available_version() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- A version that is being deleted or has ended is no longer found as available.
    PERFORM 1 FROM public.team_item_version v
        WHERE v.id = OLD.version_id AND v.workspace_id = OLD.workspace_id AND v.state = 'AVAILABLE';
    IF FOUND THEN
        RAISE EXCEPTION 'a snapshot is deleted only with its version''s content' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.llm_model_ends_own_call_pool() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND NEW.call_pool_id IS NOT DISTINCT FROM OLD.call_pool_id THEN
        RETURN NULL;
    END IF;
    -- The pool row first, as admission locks it before it writes a permit.
    PERFORM 1 FROM public.llm_call_pool WHERE id = OLD.call_pool_id AND dedicated FOR UPDATE;
    IF FOUND THEN
        DELETE FROM public.llm_call_permit WHERE pool_id = OLD.call_pool_id;
        DELETE FROM public.llm_call_pool WHERE id = OLD.call_pool_id;
    END IF;
    RETURN NULL;
END;
$$;

CREATE FUNCTION public.llm_model_gets_own_call_pool() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.call_pool_id IS NULL THEN
        INSERT INTO public.llm_call_pool (slug, display_name, dedicated, created_at, updated_at)
        VALUES (TG_ARGV[0] || NEW.id, 'Own capacity of ' || TG_ARGV[0] || NEW.id, TRUE, now(), now())
        RETURNING id INTO NEW.call_pool_id;
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION public.lock_team_redaction() RETURNS void
    LANGUAGE plpgsql
    AS $$
DECLARE
    started timestamptz := clock_timestamp();
    waited interval;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended('team-redaction', 0));
    waited := clock_timestamp() - started;
    IF waited > interval '1 second' THEN
        RAISE LOG 'team redaction lock waited % ms', round(extract(epoch FROM waited) * 1000);
    END IF;
END $$;

COMMENT ON FUNCTION public.lock_team_redaction() IS 'The team redaction lock, held until the transaction ends. Rule: a transaction takes every version and result lock it needs before its first redaction, and every team redactor takes this lock before its first team message or team guidance revision lock, and only when a message or a revision with text rests on what is going; the person-data stores and the workspace purge take it whenever they may reach one. When the transaction''s own statement locks a team message or revision (an update, a delete or a cascade), it takes the lock before that statement, not in a trigger it fires. Takers: every caller of redact_team_mentor_messages (the version-end, version-delete, result-delete, problem-delete, review-delete, message-delete, message-tombstone, guidance-stale and guidance-delete triggers); the team guidance redactions on a version end, a version delete and a source delete; the person-data stores of team guidance and of team messages, before their update; a practice delete, before the delete that cascades into its team guidance; and the workspace purge. A writer of a message that rests on another message takes the lock in shared mode instead, through lock_team_redaction_shared(). No transaction that holds the lock, in either mode, then waits for the person-data copy fence. A user-facing request that can reach a taker, such as removing a team or deleting a workspace, sets a short lock_timeout; the wait then ends in SQLSTATE 55P03, the whole transaction rolls back, and the caller retries. The workspace purge is one transaction and takes the lock right before its first team message or revision lock; during a workspace purge, other redacting requests may get 55P03 and retry. A wait above one second is logged where the lock is taken; a wait that ends in 55P03 logs the lock timeout error instead.';

CREATE FUNCTION public.lock_team_redaction_shared() RETURNS void
    LANGUAGE plpgsql
    AS $$
DECLARE
    started timestamptz := clock_timestamp();
    waited interval;
BEGIN
    PERFORM pg_advisory_xact_lock_shared(hashtextextended('team-redaction', 0));
    waited := clock_timestamp() - started;
    IF waited > interval '1 second' THEN
        RAISE LOG 'team redaction lock waited % ms in shared mode', round(extract(epoch FROM waited) * 1000);
    END IF;
END $$;

COMMENT ON FUNCTION public.lock_team_redaction_shared() IS 'The team redaction lock in shared mode, held until the transaction ends. A writer of a team message that rests on another message, and the writer of a team guidance revision, take it after their team, version, result and thread locks and right before their first message or guidance row, so a redaction and such a writer never hold rows that the other wants. Writers do not block each other. A holder takes no redaction in the same transaction, because two holders that both ask for the exclusive mode deadlock, and it never then waits for the person-data copy fence. A wait that ends in SQLSTATE 55P03 rolls the whole transaction back, and the caller retries.';

CREATE FUNCTION public.maintain_auth_event_partitions() RETURNS void
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$ SELECT partman.run_maintenance(p_parent_table := 'public.auth_event') $$;

CREATE FUNCTION public.membership_narrows_authority() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE'
       OR ROW(NEW.workspace_id, NEW.account_id) IS DISTINCT FROM ROW(OLD.workspace_id, OLD.account_id)
       OR (OLD.left_at IS NULL AND NEW.left_at IS NOT NULL)
       OR array_position(ARRAY['OWNER', 'ADMIN', 'MEMBER'], NEW.role::text)
          > array_position(ARRAY['OWNER', 'ADMIN', 'MEMBER'], OLD.role::text) THEN
        UPDATE public.workspace SET authority_generation = authority_generation + 1 WHERE id = OLD.workspace_id;
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.membership_narrows_person() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE'
       OR ROW(NEW.workspace_id, NEW.account_id) IS DISTINCT FROM ROW(OLD.workspace_id, OLD.account_id)
       OR (OLD.left_at IS NULL AND NEW.left_at IS NOT NULL)
       OR array_position(ARRAY['OWNER', 'ADMIN', 'MEMBER'], NEW.role::text)
          > array_position(ARRAY['OWNER', 'ADMIN', 'MEMBER'], OLD.role::text) THEN
        UPDATE public.account SET authority_generation = authority_generation + 1
            WHERE id = OLD.account_id AND status NOT IN ('DELETING', 'DELETED');
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.mentor_call_source(attempt uuid, epoch bigint) RETURNS TABLE(owner_kind character varying, account_id bigint, team_id uuid, workspace_id bigint, review_id uuid)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
        SELECT a.owner_kind, a.account_id, a.team_id, r.workspace_id, r.review_id
        FROM public.mentor_attempt a
        JOIN public.mentor_request r ON r.id = a.request_id
            AND r.account_id IS NOT DISTINCT FROM a.account_id AND r.owner_kind = a.owner_kind
        WHERE a.id = $1 AND a.lease_epoch = $2 AND a.state = 'LEASED' AND a.leased_until > statement_timestamp()
            AND a.owner_kind <> 'WORK_PLACE'
    $_$;

ALTER FUNCTION public.mentor_call_source(attempt uuid, epoch bigint) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_call_source(attempt uuid, epoch bigint, now timestamp with time zone) RETURNS TABLE(owner_kind character varying, account_id bigint, team_id uuid, workspace_id bigint, review_id uuid, work_place_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
        SELECT a.owner_kind, a.account_id, a.team_id, r.workspace_id, r.review_id, a.work_place_id
        FROM public.mentor_attempt a
        JOIN public.mentor_request r ON r.id = a.request_id
            AND r.account_id IS NOT DISTINCT FROM a.account_id AND r.owner_kind = a.owner_kind
        WHERE a.id = $1 AND a.lease_epoch = $2 AND a.state = 'LEASED'
            AND a.leased_until > CASE WHEN a.owner_kind = 'WORK_PLACE' THEN $3 ELSE statement_timestamp() END
    $_$;

ALTER FUNCTION public.mentor_call_source(attempt uuid, epoch bigint, now timestamp with time zone) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_effect_action_owner(action uuid) RETURNS TABLE(effect_id uuid, account_id bigint, owner_kind text, team_id uuid, workspace_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
        SELECT e.id, e.account_id, e.owner_kind, e.team_id, e.workspace_id
          FROM public.mentor_effect e WHERE e.action_id = $1
    $_$;

ALTER FUNCTION public.mentor_effect_action_owner(action uuid) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_effect_owner(effect uuid) RETURNS TABLE(effect_id uuid, account_id bigint, owner_kind text, team_id uuid, workspace_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
        SELECT e.id, e.account_id, e.owner_kind, e.team_id, e.workspace_id FROM public.mentor_effect e WHERE e.id = $1
    $_$;

ALTER FUNCTION public.mentor_effect_owner(effect uuid) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_erase_member(account bigint, store text) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
    DECLARE erased integer := 0;
    BEGIN
        -- Only for the account that the person-data job binds: no other caller reaches a member's team rows.
        IF $1 IS DISTINCT FROM public.current_owner_account() THEN
            RAISE EXCEPTION 'The person-data job binds another account' USING ERRCODE = '42501';
        END IF;
        PERFORM 1 FROM public.mentor_source WHERE account_id = $1 ORDER BY id FOR UPDATE;
        PERFORM 1 FROM public.mentor_request WHERE account_id = $1 ORDER BY id FOR UPDATE;
        PERFORM 1 FROM public.mentor_event WHERE account_id = $1 ORDER BY id FOR UPDATE;
        PERFORM 1 FROM public.mentor_effect WHERE account_id = $1 ORDER BY id FOR UPDATE;
        PERFORM 1 FROM public.mentor_message WHERE account_id = $1 ORDER BY id FOR UPDATE;
        IF $2 = 'mentor_source' THEN
            DELETE FROM public.mentor_source WHERE owner_kind = 'TEAM' AND account_id = $1;
            GET DIAGNOSTICS erased = ROW_COUNT;
        ELSIF $2 = 'mentor_request' THEN
            DELETE FROM public.mentor_request WHERE owner_kind = 'TEAM' AND account_id = $1;
            GET DIAGNOSTICS erased = ROW_COUNT;
        ELSIF $2 = 'mentor_event' THEN
            DELETE FROM public.mentor_event WHERE owner_kind = 'TEAM' AND account_id = $1;
            GET DIAGNOSTICS erased = ROW_COUNT;
        ELSIF $2 = 'mentor_attempt' THEN
            DELETE FROM public.mentor_attempt WHERE owner_kind = 'TEAM' AND account_id = $1;
            GET DIAGNOSTICS erased = ROW_COUNT;
        ELSIF $2 = 'mentor_attempt_basis' THEN
            DELETE FROM public.mentor_attempt_basis WHERE owner_kind = 'TEAM' AND account_id = $1;
            GET DIAGNOSTICS erased = ROW_COUNT;
        ELSIF $2 = 'mentor_attempt_basis_edge' THEN
            DELETE FROM public.mentor_attempt_basis_edge WHERE owner_kind = 'TEAM' AND account_id = $1;
            GET DIAGNOSTICS erased = ROW_COUNT;
        ELSIF $2 = 'mentor_effect' THEN
            DELETE FROM public.mentor_effect WHERE owner_kind = 'TEAM' AND account_id = $1;
            GET DIAGNOSTICS erased = ROW_COUNT;
        ELSIF $2 <> 'mentor_owner' THEN
            RAISE EXCEPTION 'Unknown mentor store %', $2;
        END IF;
        RETURN erased;
    END
    $_$;

ALTER FUNCTION public.mentor_erase_member(account bigint, store text) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_erase_places(workspace bigint, slack_only boolean) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
    DECLARE erased integer;
    BEGIN
        PERFORM 1 FROM public.mentor_place WHERE workspace_id = $1 AND (NOT $2 OR kind <> 'APP') ORDER BY id
            FOR UPDATE;
        DELETE FROM public.mentor_place WHERE workspace_id = $1 AND (NOT $2 OR kind <> 'APP');
        GET DIAGNOSTICS erased = ROW_COUNT;
        RETURN erased;
    END
    $_$;

ALTER FUNCTION public.mentor_erase_places(workspace bigint, slack_only boolean) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_erase_slack(workspace bigint) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
    DECLARE erased integer;
    BEGIN
        PERFORM public.mentor_lock_workspace_rows($1);
        DELETE FROM public.mentor_event e USING public.mentor_source s
            WHERE e.source_id = s.id AND s.workspace_id = $1 AND s.transport = 'SLACK';
        DELETE FROM public.mentor_request r USING public.mentor_source s
            WHERE r.source_id = s.id AND s.workspace_id = $1 AND s.transport = 'SLACK';
        DELETE FROM public.mentor_effect WHERE workspace_id = $1 AND transport = 'SLACK';
        DELETE FROM public.mentor_source WHERE workspace_id = $1 AND transport = 'SLACK';
        GET DIAGNOSTICS erased = ROW_COUNT;
        RETURN erased;
    END
    $_$;

ALTER FUNCTION public.mentor_erase_slack(workspace bigint) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_erase_workspace(workspace bigint) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
    DECLARE erased integer;
    BEGIN
        PERFORM public.mentor_lock_workspace_rows($1);
        DELETE FROM public.mentor_event e WHERE e.workspace_id = $1
            OR e.source_id IN (SELECT s.id FROM public.mentor_source s WHERE s.workspace_id = $1);
        DELETE FROM public.mentor_request r WHERE r.workspace_id = $1
            OR r.source_id IN (SELECT s.id FROM public.mentor_source s WHERE s.workspace_id = $1);
        DELETE FROM public.mentor_effect WHERE workspace_id = $1;
        DELETE FROM public.mentor_source WHERE workspace_id = $1;
        GET DIAGNOSTICS erased = ROW_COUNT;
        RETURN erased;
    END
    $_$;

ALTER FUNCTION public.mentor_erase_workspace(workspace bigint) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_lock_workspace_rows(workspace bigint) RETURNS void
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
    BEGIN
        PERFORM 1 FROM public.mentor_source WHERE workspace_id = $1 ORDER BY id FOR UPDATE;
        PERFORM 1 FROM public.mentor_request r WHERE r.workspace_id = $1
            OR r.source_id IN (SELECT s.id FROM public.mentor_source s WHERE s.workspace_id = $1)
            ORDER BY r.id FOR UPDATE;
        PERFORM 1 FROM public.mentor_event e WHERE e.workspace_id = $1
            OR e.source_id IN (SELECT s.id FROM public.mentor_source s WHERE s.workspace_id = $1)
            ORDER BY e.id FOR UPDATE;
        PERFORM 1 FROM public.mentor_effect f WHERE f.workspace_id = $1
            OR f.request_id IN (SELECT r.id FROM public.mentor_request r WHERE r.workspace_id = $1
                OR r.source_id IN (SELECT s.id FROM public.mentor_source s WHERE s.workspace_id = $1))
            ORDER BY f.id FOR UPDATE;
        PERFORM 1 FROM public.mentor_message m
            WHERE m.place_id IN (SELECT p.id FROM public.mentor_place p WHERE p.workspace_id = $1)
            OR m.request_id IN (SELECT r.id FROM public.mentor_request r WHERE r.workspace_id = $1
                OR r.source_id IN (SELECT s.id FROM public.mentor_source s WHERE s.workspace_id = $1))
            ORDER BY m.id FOR UPDATE;
        PERFORM 1 FROM public.mentor_place WHERE workspace_id = $1 ORDER BY id FOR UPDATE;
    END
    $_$;

ALTER FUNCTION public.mentor_lock_workspace_rows(workspace bigint) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_member_rows(account bigint, store text) RETURNS SETOF jsonb
    LANGUAGE plpgsql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
    BEGIN
        -- Only for the account that the person-data job binds: no other caller reaches a member's team rows.
        IF $1 IS DISTINCT FROM public.current_owner_account() THEN
            RAISE EXCEPTION 'The person-data job binds another account' USING ERRCODE = '42501';
        END IF;
        IF $2 = 'mentor_source' THEN
            RETURN QUERY SELECT pg_catalog.to_jsonb(t) FROM public.mentor_source t
                WHERE t.owner_kind = 'TEAM' AND t.account_id = $1 ORDER BY t.id;
        ELSIF $2 = 'mentor_request' THEN
            RETURN QUERY SELECT pg_catalog.to_jsonb(t) FROM public.mentor_request t
                WHERE t.owner_kind = 'TEAM' AND t.account_id = $1 ORDER BY t.id;
        ELSIF $2 = 'mentor_event' THEN
            RETURN QUERY SELECT pg_catalog.to_jsonb(t) FROM public.mentor_event t
                WHERE t.owner_kind = 'TEAM' AND t.account_id = $1 ORDER BY t.id;
        ELSIF $2 = 'mentor_attempt' THEN
            RETURN QUERY SELECT pg_catalog.to_jsonb(t) FROM public.mentor_attempt t
                WHERE t.owner_kind = 'TEAM' AND t.account_id = $1 ORDER BY t.id;
        ELSIF $2 = 'mentor_attempt_basis' THEN
            RETURN QUERY SELECT pg_catalog.to_jsonb(t) FROM public.mentor_attempt_basis t
                WHERE t.owner_kind = 'TEAM' AND t.account_id = $1 ORDER BY t.attempt_id;
        ELSIF $2 = 'mentor_attempt_basis_edge' THEN
            RETURN QUERY SELECT pg_catalog.to_jsonb(t) FROM public.mentor_attempt_basis_edge t
                WHERE t.owner_kind = 'TEAM' AND t.account_id = $1 ORDER BY t.attempt_id, t.ordinal;
        ELSIF $2 = 'mentor_effect' THEN
            RETURN QUERY SELECT pg_catalog.to_jsonb(t) FROM public.mentor_effect t
                WHERE t.owner_kind = 'TEAM' AND t.account_id = $1 ORDER BY t.id;
        ELSIF $2 <> 'mentor_owner' THEN
            RAISE EXCEPTION 'Unknown mentor store %', $2;
        END IF;
    END
    $_$;

ALTER FUNCTION public.mentor_member_rows(account bigint, store text) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_retract_states(originals uuid[]) RETURNS TABLE(original_id uuid, original_outcome text, provider_ref text, route_team_id text, route_channel_id text, route_source_ts text, route_outbound_parent text, retract_outcome text, retract_refusal text, retract_deadline timestamp with time zone)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
        SELECT o.id, o.outcome, o.outcome_provider_ref, o.route_team_id, o.route_channel_id, o.route_source_ts,
               o.route_outbound_parent, r.outcome, r.outcome_reason, r.deadline
          FROM public.mentor_effect o
          LEFT JOIN public.mentor_effect r
            ON r.retracts_effect_id = o.id AND r.retract_reason = 'ERASURE' AND r.owner_kind = o.owner_kind
         WHERE o.id = ANY ($1) AND o.transport = 'SLACK'
    $_$;

ALTER FUNCTION public.mentor_retract_states(originals uuid[]) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_review_due(lim integer, max_claims integer) RETURNS SETOF bigint
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
        SELECT r.account_id FROM public.mentor_request r
        JOIN public.mentor_attempt a ON a.account_id = r.account_id AND a.request_id = r.id
            AND a.owner_kind = 'PERSONAL'
        WHERE r.owner_kind = 'PERSONAL' AND r.kind = 'REVIEW' AND r.state IN ('OPEN', 'RUNNING')
            AND r.version = a.request_version AND r.deadline > statement_timestamp()
            AND a.work_class = 'BACKGROUND' AND a.deadline > statement_timestamp()
            AND ((a.state = 'QUEUED' AND a.due_at <= statement_timestamp())
                OR (a.state = 'LEASED' AND a.leased_until <= statement_timestamp() AND a.claims < $2))
            AND NOT EXISTS (
                SELECT 1 FROM public.mentor_attempt b
                WHERE b.account_id = r.account_id AND b.owner_kind = 'PERSONAL' AND b.work_class = 'BACKGROUND'
                    AND b.state = 'LEASED' AND b.leased_until > statement_timestamp())
        GROUP BY r.account_id
        ORDER BY min(r.deadline), r.account_id
        LIMIT $1
    $_$;

ALTER FUNCTION public.mentor_review_due(lim integer, max_claims integer) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_review_oldest_waiting() RETURNS TABLE(stage text, seconds double precision)
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
        SELECT 'event'::text,
               COALESCE(EXTRACT(EPOCH FROM clock_timestamp() - min(e.occurred_at)), 0)::double precision
            FROM public.mentor_event e
            WHERE e.owner_kind = 'PERSONAL' AND e.kind = 'REVIEW_SEALED' AND e.disposition = 'PENDING'
        UNION ALL
        SELECT 'attempt'::text,
               COALESCE(EXTRACT(EPOCH FROM clock_timestamp() - min(a.due_at)), 0)::double precision
            FROM public.mentor_attempt a
            JOIN public.mentor_request r ON r.id = a.request_id
            WHERE a.owner_kind = 'PERSONAL' AND r.owner_kind = 'PERSONAL' AND r.kind = 'REVIEW'
                AND r.state IN ('OPEN', 'RUNNING') AND a.state = 'QUEUED' AND a.due_at <= clock_timestamp()
    $$;

ALTER FUNCTION public.mentor_review_oldest_waiting() OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_review_owners(after bigint, lim integer) RETURNS SETOF bigint
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
        SELECT account_id FROM public.mentor_event
            WHERE owner_kind = 'PERSONAL' AND kind = 'REVIEW_SEALED' AND disposition = 'PENDING' AND account_id > $1
        UNION
        SELECT account_id FROM public.mentor_request
            WHERE owner_kind = 'PERSONAL' AND kind = 'REVIEW' AND state IN ('OPEN', 'RUNNING') AND account_id > $1
        ORDER BY 1
        LIMIT $2
    $_$;

ALTER FUNCTION public.mentor_review_owners(after bigint, lim integer) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_review_teams(after_workspace bigint, after_team uuid, lim integer) RETURNS TABLE(workspace bigint, team uuid)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
        SELECT o.workspace_id, o.team_id FROM (
            SELECT workspace_id, team_id FROM public.mentor_event
                WHERE owner_kind = 'TEAM' AND kind = 'REVIEW_SEALED' AND disposition = 'PENDING'
            UNION
            SELECT workspace_id, team_id FROM public.mentor_request
                WHERE owner_kind = 'TEAM' AND state IN ('OPEN', 'RUNNING')
        ) o
        WHERE (o.workspace_id, o.team_id) > ($1, $2)
        ORDER BY 1, 2
        LIMIT $3
    $_$;

ALTER FUNCTION public.mentor_review_teams(after_workspace bigint, after_team uuid, lim integer) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_review_work_places(after_workspace bigint, after_place bigint, lim integer) RETURNS TABLE(workspace bigint, work_place bigint)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
        SELECT o.workspace_id, o.work_place_id FROM (
            SELECT workspace_id, work_place_id FROM public.mentor_event
                WHERE owner_kind = 'WORK_PLACE' AND kind = 'REVIEW_SEALED' AND disposition = 'PENDING'
            UNION
            SELECT workspace_id, work_place_id FROM public.mentor_request
                WHERE owner_kind = 'WORK_PLACE' AND state IN ('OPEN', 'RUNNING')
        ) o
        WHERE (o.workspace_id, o.work_place_id) > ($1, $2)
        ORDER BY 1, 2
        LIMIT $3
    $_$;

ALTER FUNCTION public.mentor_review_work_places(after_workspace bigint, after_place bigint, lim integer) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_review_work_places_due(lim integer, max_claims integer, now timestamp with time zone) RETURNS TABLE(workspace bigint, work_place bigint)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
        SELECT r.workspace_id, r.work_place_id FROM public.mentor_request r
        JOIN public.mentor_attempt a ON a.work_place_id = r.work_place_id AND a.request_id = r.id
            AND a.owner_kind = 'WORK_PLACE'
        WHERE r.owner_kind = 'WORK_PLACE' AND r.kind = 'REVIEW' AND r.state IN ('OPEN', 'RUNNING')
            AND r.version = a.request_version AND r.deadline > $3
            AND a.deadline > $3
            AND ((a.state = 'QUEUED' AND a.due_at <= $3)
                OR (a.state = 'LEASED' AND a.leased_until <= $3 AND a.claims < $2))
            AND NOT EXISTS (
                SELECT 1 FROM public.mentor_attempt b
                WHERE b.workspace_id = r.workspace_id AND b.work_place_id = r.work_place_id
                    AND b.owner_kind = 'WORK_PLACE' AND b.state = 'LEASED'
                    AND b.leased_until > $3)
        GROUP BY r.workspace_id, r.work_place_id
        ORDER BY min(r.deadline), r.workspace_id, r.work_place_id
        LIMIT $1
    $_$;

ALTER FUNCTION public.mentor_review_work_places_due(lim integer, max_claims integer, now timestamp with time zone) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentor_source_owner(binding bigint, container text, message text) RETURNS bigint
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$ SELECT account_id FROM public.mentor_source
          WHERE binding_id = $1 AND container_id = $2 AND native_message_id = $3 $_$;

ALTER FUNCTION public.mentor_source_owner(binding bigint, container text, message text) OWNER TO hephaestus_owner;

CREATE FUNCTION public.mentoring_due_work(work_kind text, max_age_seconds bigint, scope_workspace_id bigint, after_due timestamp with time zone, after_id uuid, skip_workspace_ids bigint[], skip_account_ids bigint[], max_rows integer) RETURNS TABLE(kind text, id uuid, workspace_id bigint, account_id bigint, due_at timestamp with time zone)
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    due_before timestamp with time zone;
BEGIN
    -- A page starts after the row (after_due, after_id) of the previous page, or at the oldest row when both are null.
    -- The owners (skip_workspace_ids[i], skip_account_ids[i]) are passed over: two arrays of equal length without NULL.
    IF max_age_seconds IS NULL OR max_age_seconds <= 0 OR max_rows IS NULL OR max_rows < 0
       OR (after_due IS NULL) <> (after_id IS NULL)
       OR skip_workspace_ids IS NULL OR skip_account_ids IS NULL
       OR cardinality(skip_workspace_ids) <> cardinality(skip_account_ids)
       OR array_position(skip_workspace_ids, NULL) IS NOT NULL OR array_position(skip_account_ids, NULL) IS NOT NULL THEN
        RAISE EXCEPTION 'mentoring_due_work: needs a positive age, a limit, a whole cursor or none, and whole owners'
            USING ERRCODE = 'invalid_parameter_value';
    END IF;
    -- A copy kind reads the copies of one workspace, at that workspace's age; the entry kinds read every workspace.
    IF (work_kind IN ('COPY_RETENTION', 'COPY_RETENTION_DEADLINE')) <> (scope_workspace_id IS NOT NULL) THEN
        RAISE EXCEPTION 'mentoring_due_work: a copy kind needs its workspace, and only a copy kind takes one'
            USING ERRCODE = 'invalid_parameter_value';
    END IF;
    -- A conversation entry is due when it is older than max_age_seconds at the start of the current retention week, which
    -- starts at 03:45 UTC every Sunday, and is not erased yet, and only accounts outside erasure have due entries. due_at
    -- is the time it was written. The cutoff moves once a week, so a week's due entries are erased together and a long
    -- conversation is summarized again about once a week. now() is the start of the caller's transaction. Seconds, not
    -- days: a day is not always 24 hours in the session time zone.
    due_before := date_bin(interval '7 days', now(), timestamp with time zone '2000-01-02 03:45:00+00')
        - make_interval(secs => max_age_seconds);
    IF work_kind = 'ENTRY_RETENTION' THEN
        -- A pass skips the accounts that another transaction holds locked, such as an erasure.
        IF after_due IS NULL THEN
            RETURN QUERY
                SELECT work_kind, e.id, e.workspace_id, e.account_id, e.created_at
                FROM public.conversation_entry e
                JOIN public.account a ON a.id = e.account_id
                WHERE a.status IN ('UNCLAIMED', 'ACTIVE', 'BLOCKED')
                  AND e.redacted_at IS NULL AND e.created_at < due_before
                  AND NOT EXISTS (
                      SELECT FROM unnest(skip_workspace_ids, skip_account_ids) AS skip (workspace_id, account_id)
                      WHERE skip.workspace_id = e.workspace_id AND skip.account_id = e.account_id)
                ORDER BY e.created_at, e.id
                LIMIT max_rows
                FOR SHARE OF a SKIP LOCKED;
        ELSE
            -- A row range, so the partial index on unerased entries serves each later page directly.
            RETURN QUERY
                SELECT work_kind, e.id, e.workspace_id, e.account_id, e.created_at
                FROM public.conversation_entry e
                JOIN public.account a ON a.id = e.account_id
                WHERE a.status IN ('UNCLAIMED', 'ACTIVE', 'BLOCKED')
                  AND e.redacted_at IS NULL AND e.created_at < due_before
                  AND (e.created_at, e.id) > (after_due, after_id)
                  AND NOT EXISTS (
                      SELECT FROM unnest(skip_workspace_ids, skip_account_ids) AS skip (workspace_id, account_id)
                      WHERE skip.workspace_id = e.workspace_id AND skip.account_id = e.account_id)
                ORDER BY e.created_at, e.id
                LIMIT max_rows
                FOR SHARE OF a SKIP LOCKED;
        END IF;
    ELSIF work_kind = 'ENTRY_RETENTION_DEADLINE' THEN
        -- The same rows, read without locking an account: the deadline margin must also see an account that a short
        -- write holds, which ENTRY_RETENTION would skip.
        RETURN QUERY
            SELECT work_kind, e.id, e.workspace_id, e.account_id, e.created_at
            FROM public.conversation_entry e
            JOIN public.account a ON a.id = e.account_id
            WHERE a.status IN ('UNCLAIMED', 'ACTIVE', 'BLOCKED')
              AND e.redacted_at IS NULL AND e.created_at < due_before
              AND (after_due IS NULL OR (e.created_at, e.id) > (after_due, after_id))
              AND NOT EXISTS (
                  SELECT FROM unnest(skip_workspace_ids, skip_account_ids) AS skip (workspace_id, account_id)
                  WHERE skip.workspace_id = e.workspace_id AND skip.account_id = e.account_id)
            ORDER BY e.created_at, e.id
            LIMIT max_rows;
    ELSIF work_kind = 'COPY_RETENTION' THEN
        -- The tool results of one workspace that can copy anyone's data (ConversationEntryRepository.COPIES_PERSON_DATA,
        -- word for word), at the shortest retention of a source in that workspace. The partial index on such results serves each page. A pass
        -- skips the accounts that another transaction holds locked, such as an erasure.
        IF after_due IS NULL THEN
            RETURN QUERY
                SELECT work_kind, e.id, e.workspace_id, e.account_id, e.created_at
                FROM public.conversation_entry e
                JOIN public.account a ON a.id = e.account_id
                WHERE e.workspace_id = scope_workspace_id AND a.status IN ('UNCLAIMED', 'ACTIVE', 'BLOCKED')
                  AND e.redacted_at IS NULL
                  AND e.kind = 'TOOL_RESULT' AND e.payload -> 'message' ->> 'toolName' IN ('read', 'bash', 'load_context', 'fetch_context')
                  AND e.created_at < due_before
                  AND NOT EXISTS (
                      SELECT FROM unnest(skip_workspace_ids, skip_account_ids) AS skip (workspace_id, account_id)
                      WHERE skip.workspace_id = e.workspace_id AND skip.account_id = e.account_id)
                ORDER BY e.created_at, e.id
                LIMIT max_rows
                FOR SHARE OF a SKIP LOCKED;
        ELSE
            RETURN QUERY
                SELECT work_kind, e.id, e.workspace_id, e.account_id, e.created_at
                FROM public.conversation_entry e
                JOIN public.account a ON a.id = e.account_id
                WHERE e.workspace_id = scope_workspace_id AND a.status IN ('UNCLAIMED', 'ACTIVE', 'BLOCKED')
                  AND e.redacted_at IS NULL
                  AND e.kind = 'TOOL_RESULT' AND e.payload -> 'message' ->> 'toolName' IN ('read', 'bash', 'load_context', 'fetch_context')
                  AND e.created_at < due_before
                  AND (e.created_at, e.id) > (after_due, after_id)
                  AND NOT EXISTS (
                      SELECT FROM unnest(skip_workspace_ids, skip_account_ids) AS skip (workspace_id, account_id)
                      WHERE skip.workspace_id = e.workspace_id AND skip.account_id = e.account_id)
                ORDER BY e.created_at, e.id
                LIMIT max_rows
                FOR SHARE OF a SKIP LOCKED;
        END IF;
    ELSIF work_kind = 'COPY_RETENTION_DEADLINE' THEN
        -- The same copies, read without locking an account, for the deadline margin.
        RETURN QUERY
            SELECT work_kind, e.id, e.workspace_id, e.account_id, e.created_at
            FROM public.conversation_entry e
            JOIN public.account a ON a.id = e.account_id
            WHERE e.workspace_id = scope_workspace_id AND a.status IN ('UNCLAIMED', 'ACTIVE', 'BLOCKED')
              AND e.redacted_at IS NULL
              AND e.kind = 'TOOL_RESULT' AND e.payload -> 'message' ->> 'toolName' IN ('read', 'bash', 'load_context', 'fetch_context')
              AND e.created_at < due_before
              AND (after_due IS NULL OR (e.created_at, e.id) > (after_due, after_id))
              AND NOT EXISTS (
                  SELECT FROM unnest(skip_workspace_ids, skip_account_ids) AS skip (workspace_id, account_id)
                  WHERE skip.workspace_id = e.workspace_id AND skip.account_id = e.account_id)
            ORDER BY e.created_at, e.id
            LIMIT max_rows;
    ELSE
        RAISE EXCEPTION 'mentoring_due_work: unknown kind %', work_kind USING ERRCODE = 'invalid_parameter_value';
    END IF;
END
$$;

CREATE FUNCTION public.monitors_of_repository(p_provider bigint, p_native bigint) RETURNS SETOF bigint
    LANGUAGE sql STABLE
    AS $$
    SELECT source.id
    FROM (
        SELECT m.id, m.native_id, p.id AS provider_id
        FROM public.repository_to_monitor AS m
        JOIN public.connection AS c ON c.workspace_id = m.workspace_id
            AND c.kind IN ('GITHUB', 'GITLAB') AND c.state IN ('ACTIVE', 'SUSPENDED')
        JOIN public.identity_provider AS p ON p.type = c.kind AND p.server_url = c.config ->> 'serverUrl'
        UNION ALL
        SELECT m.id, m.native_id, p_provider
        FROM public.repository_to_monitor AS m
        WHERE NOT EXISTS (SELECT 1 FROM public.connection AS c
                          WHERE c.workspace_id = m.workspace_id
                            AND c.kind IN ('GITHUB', 'GITLAB') AND c.state IN ('ACTIVE', 'SUSPENDED'))
    ) AS source
    WHERE source.native_id = p_native AND source.provider_id = p_provider
$$;

CREATE FUNCTION public.narrow_monitors_of_repository() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM public.narrow_repository_monitors(OLD.provider_id, OLD.native_id);
    ELSE
        PERFORM public.narrow_repository_monitors(NEW.provider_id, NEW.native_id);
    END IF;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.narrow_repository_monitors(p_native_id bigint) RETURNS integer
    LANGUAGE sql
    AS $_$
    SELECT COALESCE((
        SELECT public.narrow_repository_monitors(p.id, $1)
        FROM public.identity_provider AS p
        WHERE p.type = 'GITHUB' AND p.server_url = 'https://github.com'
    ), 0)
$_$;

CREATE FUNCTION public.narrow_repository_monitors(p_provider_id bigint, p_native_id bigint) RETURNS integer
    LANGUAGE plpgsql
    AS $_$
DECLARE
    narrowed integer;
BEGIN
    WITH monitor_source AS (
        SELECT m.id, m.native_id, p.id AS provider_id
        FROM public.repository_to_monitor AS m
        JOIN public.connection AS c ON c.workspace_id = m.workspace_id
        JOIN public.identity_provider AS p ON p.type = c.kind AND p.server_url = c.config ->> 'serverUrl'
        WHERE c.state IN ('ACTIVE', 'SUSPENDED') AND c.kind IN ('GITHUB', 'GITLAB')
    )
    UPDATE public.repository_to_monitor AS m
    SET repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
        proof_generation = m.proof_generation + 1,
        visibility_class = CASE WHEN m.visibility_class = 'WORKSPACE' THEN 'UNPROVEN' ELSE m.visibility_class END,
        proof_state = CASE WHEN m.visibility_class = 'WORKSPACE' THEN 'PENDING' ELSE m.proof_state END,
        proof_reason = CASE WHEN m.visibility_class = 'WORKSPACE' THEN 'AWAITING_READERS' ELSE m.proof_reason END
    FROM monitor_source AS source
    WHERE m.id = source.id
      AND source.provider_id = p_provider_id AND source.native_id = $2;
    GET DIAGNOSTICS narrowed = ROW_COUNT;
    RETURN narrowed;
END
$_$;

CREATE FUNCTION public.person_identity_erased(provider bigint, user_key text, team text) RETURNS boolean
    LANGUAGE sql STABLE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT EXISTS (
        SELECT 1 FROM public.identity_restriction r
        JOIN public.identity_provider p ON p.id = r.provider_id
        WHERE r.kind = 'ERASED' AND r.provider_id = provider AND r.provider_user_key = user_key
          AND (r.team_key = COALESCE(team, '') OR (p.type = 'OUTLINE' AND r.team_key = '')))
$$;

CREATE FUNCTION public.person_row_sweep(rule text, subject_id bigint, other_id bigint, cutoff timestamp with time zone) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    changed integer := 0;
    counted integer;
    clash record;
    absorbed record;
    admitted boolean;
    bound timestamp with time zone;
BEGIN
    IF rule IN ('WORKSPACE_PURGE', 'ACCOUNT_ABSORB') THEN
        -- Hash the supplied and expected MACs before comparing their bytes.
        SELECT EXISTS (
            SELECT FROM lifecycle_private.sweep_key k
            WHERE sha256(convert_to(encode(sha256(k.outer_pad || sha256(k.inner_pad || convert_to(
                concat_ws(':', 'person_row_sweep', rule, subject_id, COALESCE(other_id::text, '-'),
                          pg_current_xact_id(), pg_backend_pid(), extract(epoch FROM transaction_timestamp())),
                'UTF8'))), 'hex'), 'UTF8'))
                = sha256(convert_to(current_setting('hephaestus.sweep_admission', true), 'UTF8'))
        ) INTO admitted;
    END IF;
    IF rule = 'WORKSPACE_PURGE' THEN
        -- subject_id is the purged workspace. A soft purge keeps the workspace row, so no cascade fires.
        IF subject_id IS NULL THEN
            RAISE EXCEPTION 'person_row_sweep: WORKSPACE_PURGE needs the workspace' USING ERRCODE = 'invalid_parameter_value';
        END IF;
        IF NOT admitted THEN
            RAISE EXCEPTION 'person_row_sweep: lifecycle admission required'
                USING ERRCODE = 'object_not_in_prerequisite_state';
        END IF;
        -- A personal space is purged only by its owner's erasure, which suspends it first.
        PERFORM FROM public.workspace w
        WHERE w.id = subject_id
          AND ((w.kind = 'TEAM' AND w.status IN ('ACTIVE', 'SUSPENDED')) OR (w.kind = 'PERSONAL' AND w.status = 'SUSPENDED'))
        FOR UPDATE;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'person_row_sweep: workspace is unavailable for purge'
                USING ERRCODE = 'object_not_in_prerequisite_state';
        END IF;
        DELETE FROM public.conversation_entry WHERE workspace_id = subject_id;
        GET DIAGNOSTICS counted = ROW_COUNT;
        changed := changed + counted;
        DELETE FROM public.conversation_turn WHERE workspace_id = subject_id;
        GET DIAGNOSTICS counted = ROW_COUNT;
        changed := changed + counted;
        DELETE FROM public.conversation WHERE workspace_id = subject_id;
        GET DIAGNOSTICS counted = ROW_COUNT;
        changed := changed + counted;
    ELSIF rule = 'EXPIRED_EXPORTS' THEN
        -- cutoff is now: a ready export past its expiry loses its payload. A cutoff in the future counts as now.
        IF cutoff IS NULL THEN
            RAISE EXCEPTION 'person_row_sweep: EXPIRED_EXPORTS needs the cutoff' USING ERRCODE = 'invalid_parameter_value';
        END IF;
        -- One call expires at most 100 exports, by expiry and key. Account erasure locks the account before its
        -- exports, so a busy account is skipped, and so is an export that another transaction holds: the job commits
        -- each call and calls again, and its next run retries what it skipped (ExportRetentionSweeper). The bound is a
        -- variable, so the ready-expiry index can range on it.
        bound := LEAST(cutoff, statement_timestamp());
        WITH due AS MATERIALIZED (
            SELECT x.id FROM public.account_export x JOIN public.account a ON a.id = x.account_id
            WHERE x.status = 'READY' AND x.expires_at < bound AND a.status IN ('UNCLAIMED', 'ACTIVE', 'BLOCKED')
            ORDER BY x.expires_at, x.id
            LIMIT 100
            FOR UPDATE OF x SKIP LOCKED
            FOR SHARE OF a SKIP LOCKED
        )
        UPDATE public.account_export x SET status = 'EXPIRED', payload = NULL
        FROM due
        WHERE x.id = due.id;
        GET DIAGNOSTICS changed = ROW_COUNT;
    ELSIF rule = 'ACCOUNT_ABSORB' THEN
        -- subject_id is the absorbed account and other_id the account that claimed it. Where both have a main
        -- conversation in a workspace, the absorbed main's entries follow the claiming main's entries, its turns and
        -- threads move, and it is deleted. Every other conversation of the absorbed account changes owner.
        IF subject_id IS NULL OR other_id IS NULL OR subject_id = other_id THEN
            RAISE EXCEPTION 'person_row_sweep: ACCOUNT_ABSORB needs two different accounts'
                USING ERRCODE = 'invalid_parameter_value';
        END IF;
        IF NOT admitted THEN
            RAISE EXCEPTION 'person_row_sweep: lifecycle admission required'
                USING ERRCODE = 'object_not_in_prerequisite_state';
        END IF;
        -- Only an unclaimed account is absorbed, by an account that its verified owner signs in to. Both rows are locked
        -- in id order, as the account service locks them, so a concurrent claim cannot change either status.
        PERFORM FROM public.account a WHERE a.id IN (subject_id, other_id) ORDER BY a.id FOR UPDATE;
        IF NOT EXISTS (SELECT FROM public.account a WHERE a.id = subject_id AND a.status = 'UNCLAIMED')
           OR NOT EXISTS (SELECT FROM public.account a WHERE a.id = other_id AND a.status IN ('ACTIVE', 'BLOCKED')) THEN
            RAISE EXCEPTION 'person_row_sweep: only an unclaimed account is absorbed, by an active or blocked account'
                USING ERRCODE = 'object_not_in_prerequisite_state';
        END IF;
        FOR clash IN
            SELECT a.workspace_id, a.id AS absorbed_id, k.id AS kept_id FROM public.conversation a
            JOIN public.conversation k ON k.workspace_id = a.workspace_id
                AND k.account_id = other_id AND k.parent_conversation_id IS NULL
            WHERE a.account_id = subject_id AND a.parent_conversation_id IS NULL
            ORDER BY a.id
            FOR UPDATE OF a, k
        LOOP
            -- The caller prepares each clash first: it returns a running turn of the absorbed main to the queue, moves
            -- the absorbed main's queued runs to the claiming main, and erases the absorbed main's summaries, which
            -- summarize a conversation that no longer exists alone.
            IF EXISTS (SELECT FROM public.conversation_turn t
                       WHERE t.conversation_id = clash.absorbed_id AND t.status = 'RUNNING')
               OR EXISTS (SELECT FROM public.agent_run r
                          WHERE r.workspace_id = clash.workspace_id AND r.state = 'QUEUED'
                            AND r.concurrency_key = 'conversation:' || clash.absorbed_id)
               OR EXISTS (SELECT FROM public.conversation_entry e
                          WHERE e.conversation_id = clash.absorbed_id AND e.kind = 'SUMMARY' AND e.redacted_at IS NULL) THEN
                RAISE EXCEPTION 'person_row_sweep: the absorbed conversation % is not prepared', clash.absorbed_id
                    USING ERRCODE = 'object_not_in_prerequisite_state';
            END IF;
            UPDATE public.conversation_entry e SET conversation_id = clash.kept_id, account_id = other_id,
                seq = top.seq + moved.position
            FROM (SELECT x.id, row_number() OVER (ORDER BY x.seq) AS position
                  FROM public.conversation_entry x WHERE x.conversation_id = clash.absorbed_id) moved,
                 (SELECT COALESCE(max(y.seq), 0) AS seq FROM public.conversation_entry y
                  WHERE y.conversation_id = clash.kept_id) top
            WHERE e.id = moved.id;
            GET DIAGNOSTICS counted = ROW_COUNT;
            changed := changed + counted;
            UPDATE public.conversation_turn SET conversation_id = clash.kept_id, account_id = other_id
            WHERE conversation_id = clash.absorbed_id;
            GET DIAGNOSTICS counted = ROW_COUNT;
            changed := changed + counted;
            UPDATE public.conversation SET parent_conversation_id = clash.kept_id
            WHERE parent_conversation_id = clash.absorbed_id;
            GET DIAGNOSTICS counted = ROW_COUNT;
            changed := changed + counted;
            SELECT c.slack_team_id, c.slack_user_id, c.slack_channel_id, c.last_activity_at, c.last_read_at
            INTO absorbed FROM public.conversation c WHERE c.id = clash.absorbed_id;
            DELETE FROM public.conversation WHERE id = clash.absorbed_id;
            -- The Slack identity moves with the merge when the claiming main has none, so the DM keeps its conversation.
            UPDATE public.conversation SET
                slack_user_id = CASE WHEN slack_team_id IS NULL THEN absorbed.slack_user_id ELSE slack_user_id END,
                slack_channel_id = CASE WHEN slack_team_id IS NULL THEN absorbed.slack_channel_id ELSE slack_channel_id END,
                slack_team_id = COALESCE(slack_team_id, absorbed.slack_team_id),
                last_activity_at = GREATEST(last_activity_at, absorbed.last_activity_at),
                last_read_at = GREATEST(last_read_at, absorbed.last_read_at)
            WHERE id = clash.kept_id;
        END LOOP;
        UPDATE public.conversation SET account_id = other_id WHERE account_id = subject_id;
        GET DIAGNOSTICS counted = ROW_COUNT;
        changed := changed + counted;
    ELSIF rule = 'EXPORT_SOURCES_CHANGED' THEN
        IF pg_catalog.pg_trigger_depth() = 0 THEN
            RAISE EXCEPTION 'person_row_sweep: EXPORT_SOURCES_CHANGED runs only from the triggers of its sources'
                USING ERRCODE = 'insufficient_privilege';
        END IF;
        IF subject_id IS NOT NULL THEN
            -- Keep publication behind an open source change, but leave export row locks until all source writes finish.
            PERFORM pg_catalog.pg_advisory_xact_lock_shared(
                pg_catalog.hashtext('account-export-sources'), pg_catalog.hashtext(CAST(subject_id AS text)) & 63);
            INSERT INTO lifecycle_private.export_expiry_queue (transaction_id, account_id)
            VALUES (pg_current_xact_id(), subject_id) ON CONFLICT DO NOTHING;
        ELSE
            -- The first deferred trigger drains this transaction's owners.
            -- See "Account export locks" in docs/contributor/transactions.mdx.
            WITH owners AS (
                DELETE FROM lifecycle_private.export_expiry_queue
                WHERE transaction_id = pg_current_xact_id()
                RETURNING account_id
            ), due AS MATERIALIZED (
                SELECT x.id FROM public.account_export x
                WHERE x.status = 'READY' AND x.account_id IN (SELECT account_id FROM owners)
                ORDER BY x.id
                FOR UPDATE OF x
            )
            UPDATE public.account_export x SET status = 'EXPIRED', payload = NULL
            FROM due WHERE x.id = due.id;
            GET DIAGNOSTICS changed = ROW_COUNT;
        END IF;
    ELSE
        RAISE EXCEPTION 'person_row_sweep: unknown rule %', rule USING ERRCODE = 'invalid_parameter_value';
    END IF;
    RETURN changed;
END
$$;

CREATE FUNCTION public.personal_goal_export_changed() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED',
        CASE WHEN TG_OP = 'DELETE' THEN OLD.account_id ELSE NEW.account_id END, NULL, NULL);
    RETURN NULL;
END
$$;

CREATE FUNCTION public.practice_definition_complete(d jsonb) RETURNS boolean
    LANGUAGE plpgsql IMMUTABLE STRICT
    AS $_$
DECLARE
  e jsonb;
  read_policy jsonb;
  k text;
  seen text[];
  clause_count integer;
  policy text;
BEGIN
  IF jsonb_typeof(d)<>'object' OR NOT d ?& ARRAY[
    'name','reviewOn','appliesWhen','about','reads','reviewedBy','criteria',
    'script','scan','lineNotes','guidance'] THEN RETURN false; END IF;
  IF d - ARRAY['name','reviewOn','appliesWhen','about','reads','reviewedBy','criteria',
    'script','scan','lineNotes','guidance','questions'] <> '{}'::jsonb THEN RETURN false; END IF;
  IF jsonb_typeof(d->'name')<>'string' OR nullif(btrim(d->>'name'),'') IS NULL
    OR length(d->>'name')>128 OR jsonb_typeof(d->'criteria')<>'string'
    OR nullif(btrim(d->>'criteria'),'') IS NULL THEN RETURN false; END IF;
  IF d->'about'<>'null'::jsonb AND
    (jsonb_typeof(d->'about')<>'string' OR d->>'about' NOT IN ('AUTHOR','REVIEWER','ASSIGNEE','MERGER'))
    THEN RETURN false; END IF;
  IF jsonb_typeof(d->'reviewOn')<>'object'
    OR NOT (d->'reviewOn') ?& ARRAY['events','state']
    OR (d->'reviewOn')-ARRAY['events','state']<>'{}'::jsonb
    OR jsonb_typeof(d->'reviewOn'->'events')<>'array'
    OR jsonb_typeof(d->'reviewOn'->'state')<>'object' THEN RETURN false; END IF;
  FOR e IN SELECT value FROM jsonb_array_elements(d->'reviewOn'->'events') LOOP
    IF jsonb_typeof(e)<>'string' OR nullif(btrim(e#>>'{}'),'') IS NULL THEN RETURN false; END IF;
  END LOOP;
  FOR k,e IN SELECT key,value FROM jsonb_each(d->'reviewOn'->'state') LOOP
    IF nullif(btrim(k),'') IS NULL OR jsonb_typeof(e)<>'array' THEN RETURN false; END IF;
    IF EXISTS (SELECT 1 FROM jsonb_array_elements(e) x WHERE jsonb_typeof(x.value)<>'string')
      THEN RETURN false; END IF;
  END LOOP;
  IF d->'appliesWhen'<>'null'::jsonb THEN
    IF jsonb_typeof(d->'appliesWhen')<>'object'
      OR NOT (d->'appliesWhen') ?& ARRAY['anyOf','otherwise']
      OR (d->'appliesWhen')-ARRAY['anyOf','otherwise']<>'{}'::jsonb
      OR jsonb_typeof(d->'appliesWhen'->'anyOf')<>'array'
      OR jsonb_array_length(d->'appliesWhen'->'anyOf')=0
      OR jsonb_typeof(d->'appliesWhen'->'otherwise')<>'string' THEN RETURN false; END IF;
    FOR e IN SELECT value FROM jsonb_array_elements(d->'appliesWhen'->'anyOf') LOOP
      IF jsonb_typeof(e)<>'object' OR e-ARRAY['changedPath','diffContains','hasItems','merged']<>'{}'::jsonb
        THEN RETURN false; END IF;
      SELECT count(*) INTO clause_count FROM jsonb_object_keys(e);
      IF clause_count<>1 THEN RETURN false; END IF;
      IF e ? 'merged' THEN
        IF e->'merged'<>'true'::jsonb THEN RETURN false; END IF;
      ELSIF e ? 'hasItems' THEN
        IF jsonb_typeof(e->'hasItems')<>'string' THEN RETURN false; END IF;
      ELSE
        FOR k IN SELECT jsonb_object_keys(e) LOOP
          IF jsonb_typeof(e->k)<>'array' OR jsonb_array_length(e->k)=0
            OR EXISTS (SELECT 1 FROM jsonb_array_elements(e->k) x
              WHERE jsonb_typeof(x.value)<>'string' OR nullif(btrim(x.value#>>'{}'),'') IS NULL)
            THEN RETURN false; END IF;
        END LOOP;
      END IF;
    END LOOP;
  END IF;
  FOR read_policy IN
    SELECT d->'reads' UNION ALL SELECT d->'scan'->'reads' WHERE d->'scan'<>'null'::jsonb
  LOOP
  IF jsonb_typeof(read_policy)<>'object' OR NOT (read_policy) ?& ARRAY['contract','sources']
    OR (read_policy)-ARRAY['contract','sources']<>'{}'::jsonb
    OR jsonb_typeof(read_policy->'contract')<>'string'
    OR jsonb_typeof(read_policy->'sources')<>'array' THEN RETURN false; END IF;
  seen:=ARRAY[]::text[];
  FOR e IN SELECT value FROM jsonb_array_elements(read_policy->'sources') LOOP
    IF jsonb_typeof(e)<>'object' OR NOT e ?& ARRAY['source','need']
      OR e-ARRAY['source','need']<>'{}'::jsonb OR jsonb_typeof(e->'source')<>'string'
      OR jsonb_typeof(e->'need')<>'string' OR e->>'need' NOT IN ('REQUIRED','COMPLETE','OPTIONAL')
      OR nullif(btrim(e->>'source'),'') IS NULL OR e->>'source'=ANY(seen)
      THEN RETURN false; END IF;
    seen:=array_append(seen,e->>'source');
  END LOOP;
  END LOOP;
  IF jsonb_typeof(d->'reviewedBy')<>'object'
    OR NOT (d->'reviewedBy') ?& ARRAY['by','humanReason','limits']
    OR (d->'reviewedBy')-ARRAY['by','humanReason','limits']<>'{}'::jsonb
    OR jsonb_typeof(d->'reviewedBy'->'by')<>'string'
    OR jsonb_typeof(d->'reviewedBy'->'limits')<>'array' THEN RETURN false; END IF;
  policy:=d->'reviewedBy'->>'by';
  IF policy NOT IN ('HEPHAESTUS','PEOPLE','NOBODY') THEN RETURN false; END IF;
  IF (policy='PEOPLE') <> (d->'reviewedBy'->'humanReason'<>'null'::jsonb) THEN RETURN false; END IF;
  seen:=ARRAY[]::text[];
  FOR e IN SELECT value FROM jsonb_array_elements(d->'reviewedBy'->'limits') LOOP
    IF jsonb_typeof(e)<>'object' OR NOT e ?& ARRAY['code','description']
      OR e-ARRAY['code','description']<>'{}'::jsonb
      OR jsonb_typeof(e->'code')<>'string' OR jsonb_typeof(e->'description')<>'string'
      OR nullif(btrim(e->>'code'),'') IS NULL OR e->>'code'=ANY(seen) THEN RETURN false; END IF;
    seen:=array_append(seen,e->>'code');
  END LOOP;
  IF policy='PEOPLE' THEN
    e:=d->'reviewedBy'->'humanReason';
    IF jsonb_typeof(e)<>'object' OR NOT e ?& ARRAY['code','description']
      OR e-ARRAY['code','description']<>'{}'::jsonb
      OR jsonb_typeof(e->'code')<>'string' OR jsonb_typeof(e->'description')<>'string' THEN RETURN false; END IF;
  END IF;
  IF policy='HEPHAESTUS' AND NOT EXISTS (
    SELECT 1 FROM jsonb_array_elements(d->'reads'->'sources') x
      WHERE x.value->>'need' IN ('REQUIRED','COMPLETE')) THEN RETURN false; END IF;
  IF d->'script'<>'null'::jsonb AND (jsonb_typeof(d->'script')<>'string'
    OR length(d->>'script')>100000 OR nullif(btrim(d->>'script'),'') IS NULL) THEN RETURN false; END IF;
  IF jsonb_typeof(d->'lineNotes')<>'boolean' THEN RETURN false; END IF;
  IF d ? 'questions' THEN
    IF jsonb_typeof(d->'questions')<>'array' OR jsonb_array_length(d->'questions') NOT BETWEEN 1 AND 3
      OR d->'scan'<>'null'::jsonb OR d->'script'<>'null'::jsonb THEN RETURN false; END IF;
    seen:=ARRAY[]::text[];
    FOR e IN SELECT value FROM jsonb_array_elements(d->'questions') LOOP
      IF jsonb_typeof(e)<>'object' OR NOT e ?& ARRAY['key','text']
        OR e-ARRAY['key','text']<>'{}'::jsonb
        OR jsonb_typeof(e->'key')<>'string' OR jsonb_typeof(e->'text')<>'string'
        OR e->>'key' !~ '^[a-z0-9][a-z0-9-]{0,63}$' OR e->>'key'=ANY(seen)
        OR nullif(btrim(e->>'text'),'') IS NULL OR length(e->>'text')>500
        OR strpos(e->>'text',chr(10))>0 OR strpos(e->>'text',chr(13))>0 THEN RETURN false; END IF;
      seen:=array_append(seen,e->>'key');
    END LOOP;
  END IF;
  IF d->'scan'<>'null'::jsonb THEN
    IF jsonb_typeof(d->'scan')<>'object'
      OR NOT (d->'scan') ?& ARRAY['itemKind','include','exclude','context','reads']
      OR (d->'scan')-ARRAY['itemKind','include','exclude','context','reads']<>'{}'::jsonb
      OR jsonb_typeof(d->'scan'->'itemKind')<>'string' OR d->'scan'->>'itemKind' !~ '^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$' THEN RETURN false; END IF;
    FOREACH k IN ARRAY ARRAY['include','exclude','context'] LOOP
      IF jsonb_typeof(d->'scan'->k)<>'array' OR jsonb_array_length(d->'scan'->k)>64
        THEN RETURN false; END IF;
      FOR e IN SELECT value FROM jsonb_array_elements(d->'scan'->k) LOOP
        IF jsonb_typeof(e)<>'string' OR nullif(btrim(e#>>'{}'),'') IS NULL
          OR length(e#>>'{}')>4096 THEN RETURN false; END IF;
      END LOOP;
    END LOOP;
    IF jsonb_array_length(d->'scan'->'include')=0 THEN RETURN false; END IF;
  END IF;
  IF jsonb_typeof(d->'guidance')<>'object'
    OR NOT (d->'guidance') ?& ARRAY['whyItMatters','whatGoodLooksLike','goingWell','visual','guide']
    OR (d->'guidance')-ARRAY['whyItMatters','whatGoodLooksLike','goingWell','visual','guide']<>'{}'::jsonb
    THEN RETURN false; END IF;
  FOREACH k IN ARRAY ARRAY['whyItMatters','whatGoodLooksLike','goingWell'] LOOP
    IF d->'guidance'->k<>'null'::jsonb AND jsonb_typeof(d->'guidance'->k)<>'string' THEN RETURN false; END IF;
  END LOOP;
  e:=d->'guidance'->'visual';
  IF e<>'null'::jsonb AND (jsonb_typeof(e)<>'object' OR NOT e ?& ARRAY['svg','alt']
    OR e-ARRAY['svg','alt']<>'{}'::jsonb OR jsonb_typeof(e->'svg')<>'string'
    OR jsonb_typeof(e->'alt')<>'string') THEN RETURN false; END IF;
  e:=d->'guidance'->'guide';
  IF e<>'null'::jsonb THEN
    IF jsonb_typeof(e)<>'object' OR NOT e ?& ARRAY['markdown','figures']
      OR e-ARRAY['markdown','figures']<>'{}'::jsonb OR jsonb_typeof(e->'markdown')<>'string'
      OR jsonb_typeof(e->'figures')<>'object' THEN RETURN false; END IF;
    IF EXISTS (SELECT 1 FROM jsonb_each(e->'figures') x WHERE jsonb_typeof(x.value)<>'string')
      THEN RETURN false; END IF;
  END IF;
  RETURN true;
EXCEPTION WHEN invalid_parameter_value OR invalid_text_representation OR numeric_value_out_of_range
  THEN RETURN false;
END
$_$;

CREATE FUNCTION public.practice_review_digest(d jsonb) RETURNS character varying
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
    AS $$
 SELECT ('v7:' || encode(sha256(convert_to(jsonb_build_object(
  'name',d->'name','whyItMatters',d#>'{guidance,whyItMatters}',
  'knownFields',jsonb_build_object('name',d ? 'name','whyItMatters',coalesce((d->'guidance') ? 'whyItMatters',false),
    'appliesWhen',d ? 'appliesWhen','about',d ? 'about',
    'reads',d ? 'reads','reviewedBy',d ? 'reviewedBy','criteria',d ? 'criteria','script',d ? 'script','scan',d ? 'scan'),
  'appliesWhen',d->'appliesWhen','about',d->'about','reads',d->'reads',
  'reviewedBy',d->'reviewedBy','criteria',d->'criteria','script',d->'script','scan',d->'scan'
 )::text,'UTF8')),'hex'))::varchar(96)
$$;

CREATE FUNCTION public.privacy_journal_backup_horizon_write_fence() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog'
    AS $$
            BEGIN
                PERFORM pg_advisory_xact_lock(hashtext('hephaestus'), hashtext('privacy-journal-backup-horizon'));
                RETURN NULL;
            END
            $$;

CREATE FUNCTION public.record_repository_proof_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    previous_workspace text := pg_catalog.current_setting('hephaestus.owner_workspace', true);
BEGIN
    PERFORM pg_catalog.set_config('hephaestus.owner_workspace', NEW.workspace_id::text, true);
    UPDATE public.repository_to_monitor SET proof_changed_at = clock_timestamp()
    WHERE id = NEW.id AND workspace_id = NEW.workspace_id;
    IF NOT (NEW.visibility_class = 'RESTRICTED' AND NEW.proof_state = 'PROVEN') THEN
        DELETE FROM public.resource_reader
        WHERE repository_to_monitor_id = NEW.id AND workspace_id = NEW.workspace_id;
    END IF;
    PERFORM pg_catalog.set_config('hephaestus.owner_workspace', COALESCE(previous_workspace, ''), true);
    RETURN NULL;
END
$$;

CREATE FUNCTION public.record_repository_proof_generation_time() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    UPDATE public.repository_to_monitor
    SET proof_generation_at = GREATEST(proof_generation_at, clock_timestamp())
    WHERE id = NEW.id AND workspace_id = NEW.workspace_id;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.redact_citers_of_team_message() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM public.redact_team_mentor_messages(OLD.workspace_id, ARRAY[OLD.id]);
    RETURN NULL;
END $$;

CREATE FUNCTION public.redact_role_change(notice jsonb, erased_account bigint) RETURNS jsonb
    LANGUAGE sql IMMUTABLE
    AS $$
 WITH subject AS (
   SELECT CASE WHEN notice ->> 'accountId' = erased_account::text
     THEN notice - 'accountId' ELSE notice END AS redacted)
 SELECT CASE WHEN notice ->> 'actorAccountId' = erased_account::text
   THEN (subject.redacted - 'actorAccountId') || '{"actorAnonymized":true}'::jsonb
   ELSE subject.redacted END FROM subject
$$;

CREATE FUNCTION public.redact_team_advice_of_deleted_source() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM public.team_advice_revision r
            WHERE r.id = OLD.revision_id AND r.workspace_id = OLD.workspace_id AND r.text IS NOT NULL) THEN
        PERFORM public.lock_team_redaction();
        UPDATE public.team_advice_revision r SET text = NULL, stale_at = COALESCE(r.stale_at, clock_timestamp())
            WHERE r.id = OLD.revision_id AND r.workspace_id = OLD.workspace_id AND r.text IS NOT NULL;
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.redact_team_advice_of_ended_version() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    ended public.team_item_version%ROWTYPE;
BEGIN
    IF TG_OP = 'DELETE' THEN ended := OLD; ELSE ended := NEW; END IF;
    IF EXISTS (SELECT 1 FROM public.team_advice_source s
            JOIN public.team_advice_revision r ON r.id = s.revision_id AND r.workspace_id = s.workspace_id
            WHERE s.version_id = ended.id AND s.workspace_id = ended.workspace_id AND r.text IS NOT NULL) THEN
        PERFORM public.lock_team_redaction();
        UPDATE public.team_advice_revision r SET text = NULL, stale_at = COALESCE(r.stale_at, clock_timestamp())
            WHERE r.workspace_id = ended.workspace_id AND r.text IS NOT NULL
                AND r.id IN (SELECT s.revision_id FROM public.team_advice_source s
                    WHERE s.version_id = ended.id AND s.workspace_id = ended.workspace_id);
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.redact_team_mentor_messages(in_workspace bigint, hits uuid[]) RETURNS void
    LANGUAGE plpgsql
    AS $$
DECLARE
    reached uuid[] := hits;
    collected uuid[];
BEGIN
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION 'team messages are redacted only in a read committed transaction' USING ERRCODE = '25001';
    END IF;
    IF cardinality(reached) = 0 THEN
        RETURN;
    END IF;
    -- The lock comes before the first message lock, and only when the redaction has words to take. It follows the
    -- whole chain as the loop below does: a message that is redacted already still leads to the ones that rest on it.
    IF EXISTS (
            WITH RECURSIVE citers(id) AS (
                SELECT unnest(hits)
                UNION
                SELECT s.message_id FROM citers c
                    JOIN public.team_message_source s
                        ON s.workspace_id = in_workspace AND s.kind = 'MESSAGE' AND s.ref_id = c.id::text
            )
            SELECT 1 FROM citers c JOIN public.team_message m ON m.id = c.id
                WHERE m.kind <> 'MEMBER' AND m.redacted_at IS NULL) THEN
        PERFORM public.lock_team_redaction();
    END IF;
    LOOP
        PERFORM 1 FROM public.team_message m WHERE m.id = ANY (reached) ORDER BY m.id FOR NO KEY UPDATE;
        WITH RECURSIVE citers(id) AS (
            SELECT unnest(reached)
            UNION
            SELECT s.message_id FROM citers c
                JOIN public.team_message_source s
                    ON s.workspace_id = in_workspace AND s.kind = 'MESSAGE' AND s.ref_id = c.id::text
        )
        SELECT array_agg(c.id) INTO collected FROM citers c;
        EXIT WHEN cardinality(collected) = cardinality(reached);
        reached := collected;
    END LOOP;
    PERFORM set_config('hephaestus.team_redaction', 'on', true);
    UPDATE public.team_message m
        SET body = NULL, body_digest = NULL, choice = NULL, revisits = NULL,
            redacted_at = clock_timestamp()
        WHERE m.id = ANY (reached) AND m.kind <> 'MEMBER' AND m.redacted_at IS NULL;
    PERFORM set_config('hephaestus.team_redaction', '', true);
    UPDATE public.team_message_source s SET anchor_snapshot_id = NULL, anchor_element_id = NULL
        WHERE s.message_id = ANY (reached) AND s.anchor_snapshot_id IS NOT NULL;
END $$;

CREATE FUNCTION public.redact_team_messages_resting_on_problem() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    hits uuid[];
BEGIN
    hits := ARRAY(SELECT DISTINCT s.message_id FROM public.team_message_source s
        WHERE s.workspace_id = OLD.workspace_id AND s.kind = 'PROBLEM' AND s.ref_id = OLD.id::text);
    -- Only a problem of a result without a person can be a source. A deleted result's own trigger covers its problems.
    IF cardinality(hits) > 0 OR EXISTS (SELECT 1 FROM public.result r
            WHERE r.id = OLD.result_id AND r.workspace_id = OLD.workspace_id AND r.person_account_id IS NULL) THEN
        PERFORM public.redact_team_mentor_messages(OLD.workspace_id, hits);
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.redact_team_messages_resting_on_source() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- The trigger names the source kind of its table.
    PERFORM public.redact_team_mentor_messages(OLD.workspace_id, ARRAY(
        SELECT DISTINCT s.message_id FROM public.team_message_source s
        WHERE s.workspace_id = OLD.workspace_id AND s.kind = TG_ARGV[0] AND s.ref_id = OLD.id::text));
    RETURN NULL;
END $$;

CREATE FUNCTION public.refuse_ended_project_team_member() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.membership m
        WHERE m.account_id = NEW.account_id AND m.workspace_id = NEW.workspace_id AND m.left_at IS NULL
        FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a project team member needs a current workspace membership' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.refuse_lease_during_migration() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NOT pg_try_advisory_xact_lock_shared(hashtext('hephaestus'), hashtext('database-migration')) THEN
        RAISE EXCEPTION 'A database migration runs, so % takes no new lease', TG_TABLE_NAME
            USING ERRCODE = '55P03', HINT = 'Claim the work again after the migration ends.';
    END IF;
    RETURN NEW;
END
$$;

CREATE FUNCTION public.refuse_review_audience_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.audience IS DISTINCT FROM OLD.audience
        OR NEW.audience_team_id IS DISTINCT FROM OLD.audience_team_id
        OR NEW.version_kind IS DISTINCT FROM OLD.version_kind
        OR (NEW.setup_id IS NOT NULL AND NEW.setup_id IS DISTINCT FROM OLD.setup_id)
        OR NEW.lineage_setup_id IS DISTINCT FROM OLD.lineage_setup_id
        OR (OLD.sealed_at IS NOT NULL AND NEW.sealed_at IS DISTINCT FROM OLD.sealed_at) THEN
        RAISE EXCEPTION 'a review keeps the audience, the kind of version, the setup it was created with, its lineage and its first seal' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.refuse_team_content_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'submitted team content never changes' USING ERRCODE = '23514';
END $$;

CREATE FUNCTION public.refuse_team_decision_delete() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.project_team t WHERE t.id = OLD.team_id AND t.workspace_id = OLD.workspace_id;
    IF FOUND THEN
        RAISE EXCEPTION 'a team decision goes only with its team' USING ERRCODE = '23514';
    END IF;
    RETURN OLD;
END $$;

CREATE FUNCTION public.refuse_team_feedback_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'the team feedback of a review never changes' USING ERRCODE = '23514';
END $$;

CREATE FUNCTION public.refuse_team_message_source_delete() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.team_message m WHERE m.id = OLD.message_id;
    IF FOUND THEN
        RAISE EXCEPTION 'a team message source goes only with its message' USING ERRCODE = '23514';
    END IF;
    RETURN OLD;
END $$;

CREATE FUNCTION public.remove_items_of_removed_project_team() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- The team row is locked already. The items, then every version of them, each in id order, before the first
    -- item goes: removing one item ends its versions, and the redaction that follows must find every version locked.
    PERFORM 1 FROM public.team_item i
        WHERE i.team_id = NEW.id AND i.workspace_id = NEW.workspace_id AND i.removed_at IS NULL
        ORDER BY i.id FOR UPDATE;
    PERFORM 1 FROM public.team_item_version v
        JOIN public.team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id
        WHERE i.team_id = NEW.id AND i.workspace_id = NEW.workspace_id AND v.state = 'AVAILABLE'
        ORDER BY v.id FOR UPDATE OF v;
    UPDATE public.team_item i SET removed_at = NEW.removed_at
        WHERE i.team_id = NEW.id AND i.workspace_id = NEW.workspace_id AND i.removed_at IS NULL;
    RETURN NULL;
END $$;

CREATE FUNCTION public.remove_record_of_removed_team_item() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    UPDATE public.item i SET removed_at = NEW.removed_at
        WHERE i.workspace_id = NEW.workspace_id AND i.kind = NEW.kind AND i.source_id = NEW.id AND i.removed_at IS NULL;
    RETURN NULL;
END $$;

CREATE FUNCTION public.repository_reader_keys(identities jsonb) RETURNS TABLE(workspace_id bigint, repository_to_monitor_id bigint, provider_id bigint, reader_native_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT r.workspace_id, r.repository_to_monitor_id, r.provider_id, r.reader_native_id
    FROM public.resource_reader r
    WHERE EXISTS (SELECT 1 FROM jsonb_to_recordset(identities) i("providerId" bigint, subject text)
                  WHERE i."providerId" = r.provider_id AND i.subject = r.reader_native_id::text)
$$;

CREATE FUNCTION public.repository_sync_problem(kind text, blocking_reason text) RETURNS text
    LANGUAGE sql IMMUTABLE STRICT
    AS $$
    SELECT CASE WHEN kind IN ('GITHUB', 'GITLAB') AND blocking_reason = 'CREDENTIAL_REVOKED' THEN blocking_reason
                WHEN kind = 'GITHUB' AND blocking_reason = 'PROVIDER_SUSPENDED' THEN blocking_reason END
$$;

CREATE FUNCTION public.require_team_message_choice_source() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM public.team_message m
        WHERE m.id = NEW.id AND m.redacted_at IS NULL AND NOT EXISTS (
            SELECT 1 FROM public.team_message_source s
            WHERE s.message_id = m.id AND s.kind = 'PROBLEM' AND s.ref_id = m.choice_problem_id::text);
    IF FOUND THEN
        RAISE EXCEPTION 'a choice needs its problem as a source of the message' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.require_team_message_source_version() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    read_kind text;
    read_version text;
BEGIN
    PERFORM 1 FROM public.team_message m WHERE m.id = NEW.message_id AND m.redacted_at IS NULL;
    IF NOT FOUND THEN
        RETURN NULL;
    END IF;
    IF NEW.kind = 'REVIEW' THEN
        SELECT r.version_kind, r.item_version INTO read_kind, read_version
        FROM public.review r
        WHERE r.id = NEW.ref_id::uuid AND r.workspace_id = NEW.workspace_id;
    ELSE
        SELECT r.version_kind, o.item_version INTO read_kind, read_version
        FROM public.result o
        JOIN public.review r ON r.id = o.review_id AND r.workspace_id = o.workspace_id
        WHERE o.workspace_id = NEW.workspace_id AND o.id = CASE NEW.kind
            WHEN 'RESULT' THEN NEW.ref_id::uuid
            ELSE (SELECT p.result_id FROM public.problem p
                WHERE p.id = NEW.ref_id::uuid AND p.workspace_id = NEW.workspace_id) END;
    END IF;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'the target of a source went before the source was committed' USING ERRCODE = '23514';
    END IF;
    -- The lock makes a withdrawal beside this commit wait, or this commit wait and then find the version ended.
    PERFORM 1 FROM public.team_message_source s
        JOIN public.team_item_version v ON v.id = s.ref_id::uuid AND v.workspace_id = s.workspace_id
        WHERE s.message_id = NEW.message_id AND s.kind = 'VERSION' AND s.ref_id = read_version
            AND read_kind = 'SUBMITTED_VERSION' AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()
        FOR SHARE OF v;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a review, result or problem source needs the submitted version that it read beside it, still available'
            USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.reserve_workspace_slug() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'INSERT' OR NEW.slug IS DISTINCT FROM OLD.slug THEN
        INSERT INTO public.workspace_slug_reservation(slug) VALUES (NEW.slug);
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION public.review_model_digest(models jsonb) RETURNS character varying
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
    AS $$
 SELECT encode(sha256(convert_to(COALESCE(jsonb_agg(value ORDER BY value->>'slot'),'[]'::jsonb)::text,'UTF8')),'hex')::varchar(64)
 FROM jsonb_array_elements(models)
$$;

CREATE FUNCTION public.review_thread_resolver_skips_erased_user() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF NEW.resolved_by_id IS NOT NULL AND public.scm_user_erased(NEW.resolved_by_id) THEN
        NEW.resolved_by_id := NULL;
    END IF;
    RETURN NEW;
END
$$;

CREATE FUNCTION public.revoke_report_draft_sandbox() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 UPDATE public.agent_sandbox SET state='DELETING'
  WHERE workspace_id IS NULL AND kind='DRAFT_REPORT' AND subject_key=OLD.concurrency_key
    AND state IN ('REQUESTED','READY');
 RETURN OLD;
END $$;

CREATE FUNCTION public.roster_skips_erased_user() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM public."user" u WHERE u.id = NEW.user_id
               AND public.person_identity_erased(u.provider_id, u.native_id::text, '')) THEN
        RETURN NULL;
    END IF;
    RETURN NEW;
END
$$;

CREATE TABLE public.connection (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    kind character varying(48) NOT NULL,
    instance_key character varying(128),
    display_name character varying(256),
    state character varying(32) DEFAULT 'PENDING'::character varying NOT NULL,
    state_reason character varying(512),
    config jsonb DEFAULT '{}'::jsonb NOT NULL,
    credentials_encrypted bytea,
    credentials_alg character varying(64),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    credentials_key_version integer,
    credentials_rotation_failed_at timestamp(6) with time zone,
    attention_problem character varying(32),
    attention_revision bigint DEFAULT 0 NOT NULL,
    credentials_generation bigint DEFAULT 0 NOT NULL,
    provider_teardown_requested_at timestamp with time zone,
    lifecycle_generation bigint DEFAULT 0 NOT NULL,
    provider_repair_capture_generation bigint,
    outline_origin character varying(512),
    CONSTRAINT ck_connection_attention_problem CHECK (((attention_problem)::text = ANY ((ARRAY['CREDENTIAL_EXPIRING'::character varying, 'CREDENTIAL_REVOKED'::character varying, 'PROVIDER_SUSPENDED'::character varying, 'WEBHOOK_UNAVAILABLE'::character varying])::text[]))),
    CONSTRAINT ck_connection_config_shape CHECK (((config IS NULL) OR (jsonb_typeof(config) = 'object'::text))),
    CONSTRAINT ck_connection_credentials_key_version CHECK (((credentials_key_version IS NULL) OR (credentials_key_version > 0))),
    CONSTRAINT ck_connection_encrypted_requires_key_version CHECK (((credentials_encrypted IS NULL) OR (credentials_key_version IS NOT NULL))),
    CONSTRAINT ck_connection_gitlab_native_ids CHECK ((((kind)::text <> 'GITLAB'::text) OR (((jsonb_typeof((config -> 'gitlabGroupId'::text)) = 'number'::text) AND ((config ->> 'gitlabGroupId'::text) ~ '^[1-9][0-9]*$'::text) AND (NOT jsonb_exists(COALESCE((config -> 'projectExclusions'::text), '{}'::jsonb), 'unresolvedPaths'::text)) AND (NOT jsonb_path_exists(COALESCE((config #> '{projectExclusions,nativeIds}'::text[]), '[]'::jsonb), '$[*]?(@.type() != "number" || @ <= 0)'::jsonpath))) IS TRUE))),
    CONSTRAINT ck_connection_kind CHECK (((kind)::text = ANY ((ARRAY['FIGMA'::character varying, 'GITHUB'::character varying, 'GITLAB'::character varying, 'OUTLINE'::character varying, 'SLACK'::character varying])::text[]))),
    CONSTRAINT ck_connection_state CHECK (((state)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('ACTIVE'::character varying)::text, ('SUSPENDED'::character varying)::text, ('UNINSTALLED'::character varying)::text]))),
    CONSTRAINT ck_outline_connection_origin CHECK ((((kind)::text <> 'OUTLINE'::text) OR (outline_origin IS NOT NULL) OR (((state)::text <> 'ACTIVE'::text) AND ((config ->> 'serverUrl'::text) IS NULL))))
);

CREATE FUNCTION public.scm_credential_is_active(p_connection_id bigint, p_generation bigint) RETURNS boolean
    LANGUAGE sql STABLE
    RETURN (EXISTS (SELECT 1 FROM public.connection c WHERE ((c.id = scm_credential_is_active.p_connection_id) AND (c.credentials_generation = scm_credential_is_active.p_generation) AND ((c.state)::text = 'ACTIVE'::text))));

CREATE FUNCTION public.scm_user_erased(target_id bigint) RETURNS boolean
    LANGUAGE sql STABLE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT EXISTS (SELECT 1 FROM public."user" u WHERE u.id = target_id
                   AND public.person_identity_erased(u.provider_id, u.native_id::text, ''))
$$;

CREATE FUNCTION public.settle_agent_run_calls() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 UPDATE public.llm_usage_event
    SET call_state='SETTLED', measurement_verification='UNVERIFIABLE',
        pricing_state='UNPRICED', cost_usd=NULL, unreported_calls=1
  WHERE run_id=OLD.id AND workspace_id IS NOT DISTINCT FROM OLD.workspace_id AND call_state='OPEN';
 RETURN OLD;
END $$;

CREATE FUNCTION public.slack_binding_guard_follows_connection() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND ROW(NEW.state, NEW.lifecycle_generation, NEW.credentials_generation, NEW.config ->> 'teamId')
            IS NOT DISTINCT FROM ROW(OLD.state, OLD.lifecycle_generation, OLD.credentials_generation, OLD.config ->> 'teamId') THEN
        RETURN NULL;
    END IF;
    INSERT INTO public.slack_binding_guard (connection_id, workspace_id, team_id, active)
        VALUES (NEW.id, NEW.workspace_id, NEW.config ->> 'teamId', NEW.state = 'ACTIVE')
        ON CONFLICT (connection_id) DO UPDATE SET team_id = EXCLUDED.team_id, active = EXCLUDED.active,
            generation = public.slack_binding_guard.generation + 1;
    RETURN NULL;
END $$;

CREATE FUNCTION public.status_narrows_authority() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF OLD.status = 'ACTIVE' AND NEW.status IS DISTINCT FROM 'ACTIVE' THEN
        NEW.authority_generation := OLD.authority_generation + 1;
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.store_repository_observation(p_workspace bigint, p_connection bigint, p_credential_generation bigint, p_lifecycle_generation bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_observation text, p_visibility text, p_patch jsonb) RETURNS bigint
    LANGUAGE plpgsql
    AS $$
DECLARE
    current_row public.repository;
    candidate public.repository;
    monitor_current boolean := false;
    monitor_native bigint;
    metadata_current boolean := true;
    mirror_current boolean;
    written bigint;
    constraint_name text;
    kind text;
BEGIN
    IF p_workspace = 0 THEN
        -- Verified provider events have no workspace credential. They cannot confirm access.
        IF p_observation NOT IN ('PRIVATE', 'METADATA') THEN RETURN -1; END IF;
    ELSE
        SELECT c.kind INTO kind
        FROM public.connection AS c
        JOIN public.identity_provider AS p ON p.id = p_provider
            AND p.type = c.kind AND p.server_url = c.config ->> 'serverUrl'
        WHERE c.id = p_connection AND c.workspace_id = p_workspace AND c.state = 'ACTIVE'
            AND c.credentials_generation = p_credential_generation AND c.lifecycle_generation = p_lifecycle_generation
            AND (p_observation IN ('PRIVATE', 'NOT_FOUND') OR c.attention_problem IS DISTINCT FROM 'CREDENTIAL_REVOKED')
        FOR SHARE OF c;
        IF NOT FOUND THEN RETURN -1; END IF;
    END IF;
    IF p_observed_at IS NULL OR p_observed_at > statement_timestamp() THEN RETURN -1; END IF;

    -- Serialize observations even before a mirror exists. The row lock also orders legacy writes.
    PERFORM pg_advisory_xact_lock(hashtextextended('repository:' || p_provider || ':' || p_native, 0));
    -- All observations lock the mirror before its monitors, including restrictions that change no fields.
    SELECT r.* INTO current_row FROM public.repository AS r
    WHERE r.provider_id = p_provider AND r.native_id = p_native
    FOR NO KEY UPDATE;

    IF p_monitor IS NOT NULL THEN
        SELECT m.proof_generation = p_generation AND m.proof_generation_at <= p_observed_at, m.native_id
        INTO monitor_current, monitor_native
        FROM public.repository_to_monitor AS m
        WHERE m.workspace_id = p_workspace AND m.id = p_monitor
        FOR UPDATE OF m;
        IF NOT FOUND OR monitor_native IS DISTINCT FROM p_native THEN RETURN -1; END IF;
        metadata_current := monitor_current;
    ELSIF p_workspace <> 0 THEN
        -- A queued payload carries receipt time. A read of an unmonitored repository carries request time.
        -- Compare that time with the latest generation of the monitor now bound to this source.
        WITH monitor_source AS (
            SELECT m.id, m.native_id, p.id AS provider_id
            FROM public.repository_to_monitor AS m
            JOIN public.connection AS c ON c.workspace_id = m.workspace_id AND c.id = p_connection
            JOIN public.identity_provider AS p ON p.type = c.kind AND p.server_url = c.config ->> 'serverUrl'
            WHERE m.workspace_id = p_workspace
        )
        SELECT m.proof_generation_at < p_observed_at INTO metadata_current
        FROM public.repository_to_monitor AS m
        JOIN monitor_source AS source ON source.id = m.id
        WHERE source.provider_id = p_provider AND source.native_id = p_native
        FOR UPDATE OF m;
        IF NOT FOUND THEN metadata_current := true; END IF;
    END IF;

    IF p_observation = 'NOT_FOUND' THEN
        IF p_monitor IS NULL THEN RETURN -1; END IF;
        WITH source AS (
            SELECT m.id, m.native_id, p.id AS provider_id
            FROM public.repository_to_monitor AS m
            JOIN public.connection AS c ON c.workspace_id = m.workspace_id AND c.id = p_connection
            JOIN public.identity_provider AS p ON p.type = c.kind AND p.server_url = c.config ->> 'serverUrl'
        )
        UPDATE public.repository_to_monitor AS m
        SET unavailable_since = COALESCE(unavailable_since, statement_timestamp()),
            unavailable_retry_at = CASE WHEN unavailable_since IS NULL THEN statement_timestamp()
                ELSE statement_timestamp() + interval '1 day' END,
            repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
            proof_generation = proof_generation + 1,
            visibility_class = 'UNPROVEN', proof_state = 'FAILED', proof_reason = 'RESOURCE_UNAVAILABLE'
        FROM source
        WHERE m.id = source.id AND m.workspace_id = p_workspace
            AND source.provider_id = p_provider AND source.native_id = p_native;
        RETURN COALESCE(current_row.id, 0);
    END IF;

    mirror_current := metadata_current
        AND (current_row.metadata_observed_at IS NULL OR current_row.metadata_observed_at < p_observed_at);
    IF p_observation = 'PUBLIC' AND NOT monitor_current THEN RETURN -1; END IF;
    IF p_patch IS NOT NULL AND mirror_current THEN
        candidate := jsonb_populate_record(current_row, p_patch);
        BEGIN
            IF current_row.id IS NULL AND candidate.name_with_owner IS NOT NULL AND p_workspace <> 0 THEN
                INSERT INTO public.repository (
                    provider_id, native_id, name_with_owner, name, html_url, description, organization_id,
                    default_branch, is_archived, is_disabled, visibility, is_private, created_at, updated_at,
                    pushed_at, last_sync_at, metadata_observed_at
                ) VALUES (
                    p_provider, p_native, candidate.name_with_owner, candidate.name, candidate.html_url,
                    candidate.description, candidate.organization_id, COALESCE(candidate.default_branch, 'main'),
                    COALESCE(candidate.is_archived, false), COALESCE(candidate.is_disabled, false),
                    COALESCE(p_visibility, 'UNKNOWN'), p_visibility = 'PRIVATE' AND p_visibility IS NOT NULL,
                    COALESCE(candidate.created_at, statement_timestamp()),
                    COALESCE(candidate.updated_at, statement_timestamp()),
                    COALESCE(candidate.pushed_at, candidate.created_at, statement_timestamp()),
                    candidate.last_sync_at, p_observed_at
                ) ON CONFLICT DO NOTHING RETURNING id INTO written;
            ELSIF current_row.id IS NOT NULL THEN
                UPDATE public.repository
                SET name_with_owner = candidate.name_with_owner, name = candidate.name,
                    html_url = candidate.html_url, description = candidate.description,
                    organization_id = candidate.organization_id, default_branch = candidate.default_branch,
                    is_archived = candidate.is_archived, is_disabled = candidate.is_disabled,
                    visibility = COALESCE(p_visibility, current_row.visibility),
                    is_private = CASE WHEN p_visibility IS NULL THEN current_row.is_private
                        ELSE p_visibility = 'PRIVATE' END,
                    created_at = candidate.created_at, updated_at = candidate.updated_at,
                    pushed_at = candidate.pushed_at, last_sync_at = candidate.last_sync_at,
                    metadata_observed_at = p_observed_at
                WHERE id = current_row.id RETURNING id INTO written;
            END IF;
        EXCEPTION WHEN unique_violation THEN
            GET STACKED DIAGNOSTICS constraint_name = CONSTRAINT_NAME;
            IF constraint_name <> 'uq_repository_provider_name_with_owner' THEN RAISE; END IF;
        END;
    END IF;

    IF p_observation = 'PRIVATE' THEN
        IF written IS NULL THEN
            -- The path can lose its ordering check or collide. Narrow the known source even then.
            UPDATE public.repository AS r
            SET visibility = p_visibility, is_private = p_visibility = 'PRIVATE'
            WHERE r.provider_id = p_provider AND r.native_id = p_native AND r.visibility = 'PUBLIC';
        END IF;
        -- Even an identical observation or a missing mirror invalidates every matching read.
        -- The mirror trigger also protects writes from the previous server during upgrade.
        PERFORM public.narrow_repository_monitors(p_provider, p_native);
        IF monitor_current THEN
            -- A listing of readers does not depend on this answer, so its class and reason stay. A monitor that the
            -- provider stopped showing waits for its readers again.
            UPDATE public.repository_to_monitor
            SET unavailable_since = NULL, unavailable_retry_at = NULL,
                visibility_class = CASE WHEN proof_reason = 'RESOURCE_UNAVAILABLE' THEN 'UNPROVEN' ELSE visibility_class END,
                proof_state = CASE WHEN proof_reason = 'RESOURCE_UNAVAILABLE' THEN 'PENDING' ELSE proof_state END,
                proof_reason = CASE WHEN proof_reason = 'RESOURCE_UNAVAILABLE' THEN 'AWAITING_READERS' ELSE proof_reason END
            WHERE id = p_monitor AND workspace_id = p_workspace;
        END IF;
        RETURN COALESCE(written, CASE WHEN p_patch IS NULL THEN COALESCE(current_row.id, 0) ELSE -1 END);
    END IF;

    IF p_observation = 'PUBLIC' AND written IS NOT NULL THEN
        UPDATE public.repository_to_monitor
        SET unavailable_since = NULL, unavailable_retry_at = NULL,
            repository_visibility_confirmed_at = p_observed_at, public_observation_at = p_observed_at,
            proof_generation = proof_generation + 1,
            readers_synced_at = CASE WHEN kind = 'GITHUB' THEN p_observed_at ELSE readers_synced_at END,
            visibility_class = CASE WHEN kind = 'GITHUB' THEN 'WORKSPACE' ELSE 'UNPROVEN' END,
            proof_state = CASE WHEN kind = 'GITHUB' THEN 'PROVEN' ELSE 'PENDING' END,
            proof_reason = CASE WHEN kind = 'GITHUB' THEN 'PUBLIC_ON_PROVIDER' ELSE 'AWAITING_READERS' END
        WHERE id = p_monitor AND workspace_id = p_workspace;
    END IF;
    RETURN COALESCE(written, -1);
END
$$;

CREATE FUNCTION public.store_repository_readers(p_workspace bigint, p_connection bigint, p_credential_generation bigint, p_lifecycle_generation bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_outcome text, p_readers bigint[]) RETURNS boolean
    LANGUAGE plpgsql
    AS $$
DECLARE
    previous_workspace text := pg_catalog.current_setting('hephaestus.owner_workspace', true);
    monitor_current boolean;
    monitor_native bigint;
BEGIN
    IF p_outcome NOT IN ('LISTED', 'RATE_LIMITED', 'LISTING_INCOMPLETE', 'READERS_NOT_LISTABLE') THEN
        RAISE EXCEPTION 'Unknown reader listing outcome: %', p_outcome;
    END IF;
    IF p_outcome = 'LISTED' THEN
        -- The share lock orders the listing before a credential change, which ends every listing of the workspace.
        PERFORM 1
        FROM public.connection AS c
        JOIN public.identity_provider AS p ON p.id = p_provider
            AND p.type = c.kind AND p.server_url = c.config ->> 'serverUrl'
        WHERE c.id = p_connection AND c.workspace_id = p_workspace AND c.state = 'ACTIVE'
            AND c.credentials_generation = p_credential_generation AND c.lifecycle_generation = p_lifecycle_generation
            AND public.repository_sync_problem(c.kind, c.attention_problem) IS NULL
        FOR SHARE OF c;
        IF NOT FOUND OR p_observed_at IS NULL OR p_observed_at > statement_timestamp() THEN RETURN false; END IF;
    END IF;

    SELECT m.unavailable_since IS NULL AND m.proof_generation = p_generation AND m.proof_generation_at <= p_observed_at,
           m.native_id
    INTO monitor_current, monitor_native
    FROM public.repository_to_monitor AS m
    WHERE m.workspace_id = p_workspace AND m.id = p_monitor
    FOR UPDATE OF m;
    IF NOT FOUND OR monitor_native IS DISTINCT FROM p_native THEN RETURN false; END IF;

    IF p_outcome = 'LISTED' THEN
        IF monitor_current IS NOT TRUE THEN RETURN false; END IF;
        PERFORM pg_catalog.set_config('hephaestus.owner_workspace', p_workspace::text, true);
        UPDATE public.repository_to_monitor
        SET proof_generation = proof_generation + 1, readers_synced_at = p_observed_at,
            visibility_class = 'RESTRICTED', proof_state = 'PROVEN', proof_reason = 'READERS_LISTED'
        WHERE id = p_monitor AND workspace_id = p_workspace;
        -- Rows that the listing names again keep their key, so an erasure that selected them still finds them.
        DELETE FROM public.resource_reader AS rr
        WHERE rr.workspace_id = p_workspace AND rr.repository_to_monitor_id = p_monitor
            AND (rr.provider_id <> p_provider
                OR (rr.provider_id = p_provider AND NOT (rr.reader_native_id = ANY (COALESCE(p_readers, '{}')))));
        INSERT INTO public.resource_reader (workspace_id, repository_to_monitor_id, provider_id, reader_native_id)
        SELECT p_workspace, p_monitor, p_provider, reader FROM unnest(COALESCE(p_readers, '{}')) AS reader
        ON CONFLICT ON CONSTRAINT uk_resource_reader_monitor_reader DO NOTHING;
        PERFORM pg_catalog.set_config('hephaestus.owner_workspace', COALESCE(previous_workspace, ''), true);
        RETURN true;
    END IF;

    -- A stopped listing fences overlapping reads even when the repository is unavailable. In that case
    -- keep the failure until a fresh availability answer, or a late listing could restart the wait.
    UPDATE public.repository_to_monitor
    SET proof_generation = proof_generation + 1,
        visibility_class = CASE WHEN unavailable_since IS NULL AND p_outcome <> 'READERS_NOT_LISTABLE'
            AND visibility_class = 'RESTRICTED' THEN 'RESTRICTED' ELSE 'UNPROVEN' END,
        proof_state = CASE WHEN unavailable_since IS NOT NULL OR p_outcome = 'READERS_NOT_LISTABLE' THEN 'FAILED'
                           ELSE 'PENDING' END,
        proof_reason = CASE WHEN unavailable_since IS NOT NULL THEN 'RESOURCE_UNAVAILABLE' ELSE p_outcome END
    WHERE id = p_monitor AND workspace_id = p_workspace;
    RETURN true;
END
$$;

CREATE FUNCTION public.team_message_source_stands(source_workspace bigint, source_team uuid, source_kind text, source_id uuid) RETURNS boolean
    LANGUAGE plpgsql
    AS $$
BEGIN
    RETURN CASE source_kind
    WHEN 'MESSAGE' THEN EXISTS (SELECT 1 FROM public.team_message m
        WHERE m.id = source_id AND m.team_id = source_team AND m.workspace_id = source_workspace
            AND m.redacted_at IS NULL)
    WHEN 'VERSION' THEN EXISTS (SELECT 1 FROM public.team_item_version v
        JOIN public.team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id
        WHERE v.id = source_id AND v.workspace_id = source_workspace AND i.team_id = source_team
            AND i.removed_at IS NULL AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp())
    WHEN 'RESULT' THEN EXISTS (SELECT 1 FROM public.result r
        JOIN public.team_result l ON l.result_id = r.id AND l.workspace_id = r.workspace_id
        WHERE r.id = source_id AND r.workspace_id = source_workspace AND l.team_id = source_team)
    WHEN 'PROBLEM' THEN EXISTS (SELECT 1 FROM public.problem p
        JOIN public.team_result l ON l.result_id = p.result_id AND l.workspace_id = p.workspace_id
        WHERE p.id = source_id AND p.workspace_id = source_workspace AND l.team_id = source_team)
    WHEN 'REVIEW' THEN EXISTS (SELECT 1 FROM public.review r
        WHERE r.id = source_id AND r.workspace_id = source_workspace
            AND r.audience = 'TEAM' AND r.audience_team_id = source_team)
    WHEN 'DECISION' THEN EXISTS (SELECT 1 FROM public.team_decision d
        WHERE d.id = source_id AND d.team_id = source_team AND d.workspace_id = source_workspace)
    -- A revision of the team's guidance with its text. Retired or replaced guidance keeps its text, so a message
    -- that read it stays as written; freshness is the writer's own basis check.
    WHEN 'ADVICE' THEN EXISTS (SELECT 1 FROM public.team_advice_revision r
        JOIN public.team_advice a ON a.id = r.advice_id AND a.team_id = r.team_id AND a.workspace_id = r.workspace_id
        WHERE r.id = source_id AND r.workspace_id = source_workspace AND r.team_id = source_team
            AND r.text IS NOT NULL)
    END;
END $$;

CREATE FUNCTION public.touch_problem_parent() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE p uuid;
BEGIN
  FOR p IN SELECT id FROM public.result WHERE id IN
    (CASE WHEN TG_OP<>'INSERT' THEN OLD.result_id END,
     CASE WHEN TG_OP<>'DELETE' THEN NEW.result_id END) ORDER BY id
  LOOP
    UPDATE public.result SET severity=severity WHERE id=p;
  END LOOP;
  RETURN CASE WHEN TG_OP='DELETE' THEN OLD ELSE NEW END;
END $$;

CREATE FUNCTION public.user_keeps_erasure_tombstone() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF public.person_identity_erased(NEW.provider_id, NEW.native_id::text, '') THEN
            NEW.login := 'erased:' || NEW.id;
            NEW.name := NULL;
            NEW.email := NULL;
            NEW.avatar_url := '';
            NEW.html_url := '';
        END IF;
        RETURN NEW;
    END IF;
    IF NOT (public.person_identity_erased(NEW.provider_id, NEW.native_id::text, '')
            OR public.person_identity_erased(OLD.provider_id, OLD.native_id::text, '')) THEN
        RETURN NEW;
    END IF;
    IF NEW.login IS DISTINCT FROM OLD.login AND NEW.login IS NOT NULL
            AND NEW.login IS DISTINCT FROM 'erased:' || NEW.id
            AND (NEW.login IS DISTINCT FROM 'RENAMED_' || NEW.id OR OLD.login = 'erased:' || OLD.id) THEN
        NEW.login := OLD.login;
    END IF;
    IF NEW.name IS DISTINCT FROM OLD.name AND NEW.name IS NOT NULL THEN
        NEW.name := OLD.name;
    END IF;
    IF NEW.email IS DISTINCT FROM OLD.email AND NEW.email IS NOT NULL THEN
        NEW.email := OLD.email;
    END IF;
    IF NEW.avatar_url IS DISTINCT FROM OLD.avatar_url AND NEW.avatar_url IS NOT NULL AND NEW.avatar_url <> '' THEN
        NEW.avatar_url := OLD.avatar_url;
    END IF;
    IF NEW.html_url IS DISTINCT FROM OLD.html_url AND NEW.html_url IS NOT NULL AND NEW.html_url <> '' THEN
        NEW.html_url := OLD.html_url;
    END IF;
    RETURN NEW;
END
$$;

CREATE FUNCTION public.wake_report_draft_dispatch() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 PERFORM pg_notify('agent_run', 'DRAFT_REPORT');
 RETURN OLD;
END $$;

CREATE FUNCTION public.withdraw_removed_team_item() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- Every version lock comes before the first redaction, in id order, as every writer of versions takes them.
    PERFORM 1 FROM public.team_item_version v
        WHERE v.item_id = NEW.id AND v.workspace_id = NEW.workspace_id AND v.state = 'AVAILABLE'
        ORDER BY v.id FOR UPDATE;
    UPDATE public.team_item_version v SET state = 'WITHDRAWN', title = NULL
        WHERE v.item_id = NEW.id AND v.workspace_id = NEW.workspace_id AND v.state = 'AVAILABLE';
    RETURN NULL;
END $$;

CREATE FUNCTION public.workspace_slug_assignable(label text) RETURNS boolean
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
    AS $_$
    SELECT length(label) BETWEEN 3 AND 51
        AND label COLLATE "C" ~ '^[a-z0-9]([a-z0-9-]*[a-z0-9])?$'
        AND position('--' IN label) = 0
        AND label !~ '^pr[0-9]+$'
        AND label NOT IN (
            'www', 'api', 'docs', 'admin', 'auth', 'login', 'mail', 'status',
            'staging', 'preview', 'info', 'marketing', 'sales', 'support', 'abuse', 'noc',
            'security', 'postmaster', 'hostmaster', 'usenet', 'news', 'webmaster', 'uucp', 'ftp',
            'w', 'settings', 'integrations', 'consent', 'legal', 'privacy', 'terms', 'unsubscribe',
            'landing', 'oauth', 'oauth2', 'webhooks', 'actuator', 'livez', 'readyz', 'error',
            'swagger-ui', 'v3', 'identity-providers', 'workspaces', 'workers', 'mentor', 'conversation', 'feedback', 'practices',
            'activity', 'about', 'imprint', 'audit', 'catalog', 'login-providers', 'models', 'person-data',
            'surveys', 'usage', 'users', 'onboarding', 'practice-profile', 'practices-across-the-workspace', 'workspace-activity', 'new',
            'github', 'gitlab', 'members', 'teams', 'outline', 'scm', 'slack', 'releases',
            'review', 'reviews', 'user', 'observations', 'runs', 'work', 'practice-groups', 'assets',
            'static', 'cdn', 'traefik', 'grafana', 'prometheus', 'nats', 'postgres', 'registry',
            'agents', 'config-audit', 'connections', 'contributors', 'internal', 'llm', 'practice-catalog', 'product-feedback',
            'sync', 'team', 'user-view', 'notifications', 'providers'
        );
$_$;

CREATE FUNCTION public.workspace_status_narrows_bindings() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF OLD.status = 'ACTIVE' AND NEW.status IS DISTINCT FROM 'ACTIVE' THEN
        UPDATE public.slack_binding_guard SET generation = generation + 1 WHERE workspace_id = NEW.id;
    END IF;
    RETURN NULL;
END $$;

CREATE TABLE lifecycle_private.export_expiry_queue (
    transaction_id xid8 NOT NULL,
    account_id bigint NOT NULL
);

ALTER TABLE lifecycle_private.export_expiry_queue OWNER TO hephaestus_owner;

CREATE TABLE lifecycle_private.sweep_key (
    singleton boolean NOT NULL,
    inner_pad bytea NOT NULL,
    outer_pad bytea NOT NULL,
    CONSTRAINT sweep_key_inner_pad_check CHECK ((octet_length(inner_pad) = 64)),
    CONSTRAINT sweep_key_outer_pad_check CHECK ((octet_length(outer_pad) = 64)),
    CONSTRAINT sweep_key_singleton_check CHECK (singleton)
);

ALTER TABLE lifecycle_private.sweep_key OWNER TO hephaestus_owner;

CREATE TABLE public.account (
    id bigint NOT NULL,
    display_name character varying(255) NOT NULL,
    primary_email public.citext,
    primary_email_verified_at timestamp with time zone,
    app_role character varying(16) DEFAULT 'USER'::character varying NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    deleted_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    public_activity_visible boolean DEFAULT false NOT NULL,
    ai_choice character varying(24),
    ai_choice_at timestamp with time zone,
    feedback_delivery_enabled boolean DEFAULT true NOT NULL,
    passkey_protection_enabled boolean DEFAULT false NOT NULL,
    passkey_recovery_required boolean DEFAULT false NOT NULL,
    passkey_user_handle character varying(64),
    time_zone character varying(64),
    ai_personal_scope_at timestamp with time zone,
    authority_generation bigint DEFAULT 0 NOT NULL,
    first_agreement_answered_at timestamp with time zone,
    restore_notice_dismissed_at timestamp(6) with time zone,
    CONSTRAINT ck_account_ai_choice CHECK (((ai_choice IS NULL) OR ((ai_choice)::text = ANY (ARRAY[('NO_AI'::character varying)::text, ('IN_HOUSE_ONLY'::character varying)::text, ('CLOUD'::character varying)::text])))),
    CONSTRAINT ck_account_ai_choice_time CHECK (((ai_choice IS NULL) = (ai_choice_at IS NULL))),
    CONSTRAINT ck_account_app_role CHECK (((app_role)::text = ANY (ARRAY[('USER'::character varying)::text, ('APP_ADMIN'::character varying)::text]))),
    CONSTRAINT ck_account_authority_generation CHECK ((authority_generation >= 0)),
    CONSTRAINT ck_account_status CHECK (((status)::text = ANY ((ARRAY['UNCLAIMED'::character varying, 'ACTIVE'::character varying, 'BLOCKED'::character varying, 'DELETING'::character varying, 'DELETED'::character varying])::text[]))),
    CONSTRAINT ck_account_unclaimed CHECK ((((status)::text <> 'UNCLAIMED'::text) OR ((primary_email IS NULL) AND (primary_email_verified_at IS NULL) AND ((app_role)::text = 'USER'::text))))
);

CREATE TABLE public.account_export (
    id bigint NOT NULL,
    account_id bigint NOT NULL,
    status character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    completed_at timestamp with time zone,
    expires_at timestamp with time zone,
    failure_reason character varying(128),
    payload bytea,
    CONSTRAINT ck_account_export_status CHECK (((status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('PROCESSING'::character varying)::text, ('READY'::character varying)::text, ('FAILED'::character varying)::text, ('EXPIRED'::character varying)::text])))
);

ALTER TABLE public.account_export ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.account_export_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.account_feature (
    account_id bigint NOT NULL,
    flag character varying(64) NOT NULL,
    enabled_at timestamp with time zone DEFAULT now() NOT NULL
);

ALTER TABLE public.account ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.account_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.account_public_activity_hidden_by_default (
    account_id bigint NOT NULL
);

CREATE TABLE public.activity_automation (
    user_id bigint NOT NULL,
    workspace_id bigint NOT NULL
);

CREATE TABLE public.activity_event (
    id uuid NOT NULL,
    event_key character varying(255) NOT NULL,
    event_type character varying(64) NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    actor_id bigint,
    workspace_id bigint NOT NULL,
    repository_id bigint,
    target_type character varying(32),
    target_id bigint,
    ingested_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_activity_event_event_type CHECK (((event_type)::text = ANY ((ARRAY['COMMENT_CREATED'::character varying, 'COMMENT_DELETED'::character varying, 'COMMENT_UPDATED'::character varying, 'COMMIT_CREATED'::character varying, 'ISSUE_CLOSED'::character varying, 'ISSUE_CREATED'::character varying, 'ISSUE_DELETED'::character varying, 'ISSUE_LABELED'::character varying, 'ISSUE_REOPENED'::character varying, 'ISSUE_TYPED'::character varying, 'ISSUE_UNLABELED'::character varying, 'ISSUE_UNTYPED'::character varying, 'PULL_REQUEST_CLOSED'::character varying, 'PULL_REQUEST_DRAFTED'::character varying, 'PULL_REQUEST_LABELED'::character varying, 'PULL_REQUEST_MERGED'::character varying, 'PULL_REQUEST_OPENED'::character varying, 'PULL_REQUEST_READY'::character varying, 'PULL_REQUEST_REOPENED'::character varying, 'PULL_REQUEST_SYNCHRONIZED'::character varying, 'PULL_REQUEST_UNLABELED'::character varying, 'REVIEW_APPROVED'::character varying, 'REVIEW_CHANGES_REQUESTED'::character varying, 'REVIEW_COMMENTED'::character varying, 'REVIEW_COMMENT_CREATED'::character varying, 'REVIEW_COMMENT_DELETED'::character varying, 'REVIEW_COMMENT_EDITED'::character varying, 'REVIEW_DISMISSED'::character varying, 'REVIEW_EDITED'::character varying, 'REVIEW_THREAD_RESOLVED'::character varying, 'REVIEW_THREAD_UNRESOLVED'::character varying, 'REVIEW_UNKNOWN'::character varying])::text[])))
);

CREATE TABLE public.agent_action (
    id uuid NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    ended_at timestamp(6) with time zone,
    expires_at timestamp(6) with time zone,
    idempotency_key character varying(255) NOT NULL,
    kind character varying(32) NOT NULL,
    lane_key character varying(255) NOT NULL,
    lease_epoch bigint DEFAULT 0 NOT NULL,
    leased_until timestamp(6) with time zone,
    max_attempts integer NOT NULL,
    next_attempt_at timestamp(6) with time zone NOT NULL,
    payload jsonb,
    readback_ref character varying(998),
    state character varying(16) NOT NULL,
    stop_reason character varying(32),
    subject_account_id bigint,
    updated_at timestamp(6) with time zone NOT NULL,
    workspace_id bigint,
    write_started_at timestamp(6) with time zone,
    native_recipient jsonb,
    restore_barrier_at timestamp with time zone,
    restore_outcome character varying(16),
    check_after timestamp with time zone,
    check_leased_until timestamp with time zone,
    check_token uuid,
    checks integer DEFAULT 0 NOT NULL,
    restore_reason text,
    delivery_key text NOT NULL,
    uncertainty_resolution character varying(16),
    CONSTRAINT ck_agent_action_attempts CHECK (((attempts >= 0) AND (max_attempts >= 1) AND (attempts <= max_attempts))),
    CONSTRAINT ck_agent_action_check_lease CHECK ((((check_token IS NULL) = (check_leased_until IS NULL)) AND ((check_leased_until IS NULL) OR (NOT ((restore_outcome)::text IS DISTINCT FROM 'PENDING'::text))) AND ((check_after IS NULL) OR (NOT ((restore_outcome)::text IS DISTINCT FROM 'PENDING'::text))) AND (checks >= 0))),
    CONSTRAINT ck_agent_action_done CHECK ((((state)::text <> 'DONE'::text) OR ((stop_reason)::text = 'COMPLETED'::text))),
    CONSTRAINT ck_agent_action_end CHECK (((((state)::text = ANY ((ARRAY['DONE'::character varying, 'UNCERTAIN'::character varying, 'FAILED'::character varying, 'CANCELLED'::character varying])::text[])) = (ended_at IS NOT NULL)) AND ((ended_at IS NULL) = (stop_reason IS NULL)))),
    CONSTRAINT ck_agent_action_kind CHECK (((kind)::text = ANY ((ARRAY['EMAIL'::character varying, 'FILE_ISSUE'::character varying, 'DELIVER_FEEDBACK'::character varying, 'EDIT_FEEDBACK'::character varying, 'RETRACT_FEEDBACK'::character varying, 'RESOLVE_FEEDBACK_THREAD'::character varying, 'SLACK_POST'::character varying, 'SLACK_NOTICE'::character varying, 'SLACK_JOIN'::character varying, 'SLACK_CONSENT'::character varying, 'MENTOR_EFFECT'::character varying, 'PUBLISH_REPORT'::character varying, 'CLEANUP_ISSUE'::character varying, 'TRANSFER_ISSUE'::character varying, 'SLACK_REPLY_DELETE'::character varying])::text[]))),
    CONSTRAINT ck_agent_action_lease CHECK ((((state)::text = 'EXECUTING'::text) = (leased_until IS NOT NULL))),
    CONSTRAINT ck_agent_action_native_recipient_shape CHECK (((native_recipient IS NULL) OR (jsonb_typeof(native_recipient) = 'object'::text))),
    CONSTRAINT ck_agent_action_payload CHECK (((ended_at IS NULL) = (payload IS NOT NULL))),
    CONSTRAINT ck_agent_action_payload_shape CHECK (((payload IS NULL) OR (jsonb_typeof(payload) = 'object'::text))),
    CONSTRAINT ck_agent_action_restore CHECK (((restore_outcome IS NULL) = (restore_barrier_at IS NULL))),
    CONSTRAINT ck_agent_action_restore_outcome CHECK (((restore_outcome IS NULL) OR ((restore_outcome)::text = ANY ((ARRAY['PENDING'::character varying, 'FOUND'::character varying, 'LOCATED'::character varying, 'ABSENT'::character varying, 'REPEATS'::character varying, 'SUPPRESSED'::character varying, 'UNPROVEN'::character varying, 'NOT_DECODED'::character varying])::text[])))),
    CONSTRAINT ck_agent_action_restore_pending CHECK ((((restore_outcome)::text IS DISTINCT FROM 'PENDING'::text) OR (ended_at IS NULL))),
    CONSTRAINT ck_agent_action_restore_unproven CHECK ((((stop_reason)::text IS DISTINCT FROM 'RESTORE_UNPROVEN'::text) OR (((state)::text = 'UNCERTAIN'::text) AND COALESCE(((restore_outcome)::text = ANY ((ARRAY['SUPPRESSED'::character varying, 'UNPROVEN'::character varying])::text[])), false)))),
    CONSTRAINT ck_agent_action_state CHECK (((state)::text = ANY ((ARRAY['PROPOSED'::character varying, 'ADMITTED'::character varying, 'EXECUTING'::character varying, 'DONE'::character varying, 'UNCERTAIN'::character varying, 'FAILED'::character varying, 'CANCELLED'::character varying])::text[]))),
    CONSTRAINT ck_agent_action_stop_reason CHECK (((stop_reason IS NULL) OR ((stop_reason)::text = ANY ((ARRAY['COMPLETED'::character varying, 'REJECTED'::character varying, 'RECIPIENT_UNAVAILABLE'::character varying, 'NOT_CONFIGURED'::character varying, 'WITHDRAWN'::character varying, 'SUPERSEDED'::character varying, 'SILENCED'::character varying, 'ATTEMPTS_EXHAUSTED'::character varying, 'EXPIRED'::character varying, 'ABSENT'::character varying, 'WRITE_UNCONFIRMED'::character varying, 'LEASE_LOST_AFTER_WRITE'::character varying, 'RESTORE_UNPROVEN'::character varying, 'RESTORE_HELD'::character varying])::text[])))),
    CONSTRAINT ck_agent_action_uncertainty_resolution CHECK (((uncertainty_resolution IS NULL) OR ((uncertainty_resolution)::text = ANY ((ARRAY['FOUND'::character varying, 'ABSENT'::character varying, 'REFUSED'::character varying, 'RECONCILED'::character varying])::text[])))),
    CONSTRAINT ck_agent_action_workspace CHECK (((workspace_id IS NOT NULL) OR ((kind)::text = ANY ((ARRAY['EMAIL'::character varying, 'FILE_ISSUE'::character varying, 'PUBLISH_REPORT'::character varying, 'CLEANUP_ISSUE'::character varying, 'TRANSFER_ISSUE'::character varying])::text[])))),
    CONSTRAINT ck_agent_action_write CHECK (((write_started_at IS NULL) OR ((state)::text <> ALL ((ARRAY['PROPOSED'::character varying, 'ADMITTED'::character varying])::text[]))))
);

CREATE TABLE public.agent_run (
    id uuid NOT NULL,
    workspace_id bigint,
    kind character varying(24) NOT NULL,
    band character varying(16) NOT NULL,
    concurrency_key character varying(96) NOT NULL,
    state character varying(8) DEFAULT 'QUEUED'::character varying NOT NULL,
    attempt integer DEFAULT 0 NOT NULL,
    lease_epoch integer DEFAULT 0 NOT NULL,
    leased_until timestamp(6) with time zone,
    available_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    deadline timestamp(6) with time zone,
    stop_reason character varying(24),
    created_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    started_at timestamp(6) with time zone,
    ended_at timestamp(6) with time zone,
    hold_reason character varying(16),
    start_within_seconds integer,
    deferred_until timestamp(6) with time zone,
    authorization_stamp jsonb DEFAULT jsonb_build_object('workspace', 0) NOT NULL,
    CONSTRAINT ck_agent_run_authorization_stamp CHECK ((((jsonb_typeof(authorization_stamp) = 'object'::text) AND (jsonb_typeof((authorization_stamp -> 'workspace'::text)) = 'number'::text) AND ((authorization_stamp ->> 'workspace'::text) ~ '^[0-9]{1,19}$'::text) AND (((authorization_stamp ->> 'workspace'::text))::numeric <= ('9223372036854775807'::bigint)::numeric)) IS TRUE)),
    CONSTRAINT ck_agent_run_band CHECK (((band)::text = ANY ((ARRAY['INTERACTIVE'::character varying, 'BATCH'::character varying, 'BACKGROUND'::character varying])::text[]))),
    CONSTRAINT ck_agent_run_counts CHECK (((attempt >= 0) AND (lease_epoch >= 0))),
    CONSTRAINT ck_agent_run_ended CHECK (((((state)::text = 'ENDED'::text) = (ended_at IS NOT NULL)) AND (((state)::text = 'ENDED'::text) = (stop_reason IS NOT NULL)))),
    CONSTRAINT ck_agent_run_hold_queued CHECK (((hold_reason IS NULL) OR ((state)::text = 'QUEUED'::text))),
    CONSTRAINT ck_agent_run_hold_reason CHECK (((hold_reason IS NULL) OR ((hold_reason)::text = ANY ((ARRAY['BUDGET'::character varying, 'SANDBOX_ROOM'::character varying, 'MODEL_POOL'::character varying])::text[])))),
    CONSTRAINT ck_agent_run_kind CHECK (((kind)::text = ANY ((ARRAY['REVIEW'::character varying, 'REVIEW_COMPOSE'::character varying, 'TURN'::character varying, 'DIGEST'::character varying, 'DRAFT_REPORT'::character varying])::text[]))),
    CONSTRAINT ck_agent_run_leased CHECK (((((state)::text = 'LEASED'::text) = (leased_until IS NOT NULL)) AND (((state)::text <> 'LEASED'::text) OR ((lease_epoch >= 1) AND (started_at IS NOT NULL))))),
    CONSTRAINT ck_agent_run_scope CHECK (((((kind)::text = 'DRAFT_REPORT'::text) AND (workspace_id IS NULL) AND (deadline IS NOT NULL) AND ((concurrency_key)::text ~ '^draft:[0-9a-f-]{36}:[1-9][0-9]*$'::text)) OR (((kind)::text <> 'DRAFT_REPORT'::text) AND (workspace_id IS NOT NULL) AND (workspace_id > 0)))),
    CONSTRAINT ck_agent_run_start_within CHECK (((start_within_seconds IS NULL) OR (start_within_seconds > 0))),
    CONSTRAINT ck_agent_run_state CHECK (((state)::text = ANY ((ARRAY['QUEUED'::character varying, 'LEASED'::character varying, 'ENDED'::character varying])::text[]))),
    CONSTRAINT ck_agent_run_stop_reason CHECK (((stop_reason IS NULL) OR ((stop_reason)::text = ANY ((ARRAY['COMPLETED'::character varying, 'HANDED_OFF'::character varying, 'FAILED'::character varying, 'CANCELLED'::character varying, 'ATTEMPTS_EXHAUSTED'::character varying, 'NOT_STARTED'::character varying, 'DEADLINE'::character varying, 'AUTHORITY_CHANGED'::character varying])::text[])))),
    CONSTRAINT ck_agent_run_subject CHECK ((length((concurrency_key)::text) > 0))
);

CREATE TABLE public.agent_sandbox (
    id uuid NOT NULL,
    workspace_id bigint,
    subject_key character varying(96) NOT NULL,
    kind character varying(16) NOT NULL,
    claim_name character varying(63) NOT NULL,
    state character varying(12) DEFAULT 'REQUESTED'::character varying NOT NULL,
    created_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    last_used_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    shutdown_at timestamp(6) with time zone NOT NULL,
    carries_source boolean DEFAULT false NOT NULL,
    address character varying(45),
    CONSTRAINT ck_agent_sandbox_claim_name CHECK (((claim_name)::text ~ '^[a-z0-9]([-a-z0-9]*[a-z0-9])?$'::text)),
    CONSTRAINT ck_agent_sandbox_kind CHECK (((kind)::text = ANY ((ARRAY['REVIEW'::character varying, 'CONVERSATION'::character varying, 'DRAFT_REPORT'::character varying])::text[]))),
    CONSTRAINT ck_agent_sandbox_scope CHECK (((((kind)::text = 'DRAFT_REPORT'::text) AND (workspace_id IS NULL) AND ((subject_key)::text ~ '^draft:[0-9a-f-]{36}:[1-9][0-9]*$'::text)) OR (((kind)::text <> 'DRAFT_REPORT'::text) AND (workspace_id IS NOT NULL) AND (workspace_id > 0)))),
    CONSTRAINT ck_agent_sandbox_state CHECK (((state)::text = ANY ((ARRAY['REQUESTED'::character varying, 'READY'::character varying, 'DELETING'::character varying])::text[]))),
    CONSTRAINT ck_agent_sandbox_subject CHECK ((length((subject_key)::text) > 0)),
    CONSTRAINT ck_agent_sandbox_times CHECK (((last_used_at >= created_at) AND (shutdown_at > created_at)))
);

CREATE TABLE public.attempt_public_key (
    kid character varying(36) NOT NULL,
    not_after timestamp(6) with time zone NOT NULL,
    public_key bytea NOT NULL
);

CREATE TABLE public.auth_event (
    id bigint NOT NULL,
    occurred_at timestamp with time zone DEFAULT now() NOT NULL,
    account_id bigint,
    acting_account_id bigint,
    event_type character varying(48) NOT NULL,
    result character varying(16) NOT NULL,
    failure_reason character varying(64),
    provider_id bigint,
    workspace_id bigint,
    identity_id bigint,
    ip_inet inet,
    user_agent character varying(512),
    details text,
    elevated_via_instance_admin boolean DEFAULT false NOT NULL,
    viewed_actor_id bigint,
    viewed_account_id bigint,
    CONSTRAINT ck_auth_event_event_type CHECK (((event_type)::text = ANY ((ARRAY['USER_VIEW'::character varying, 'LOGIN'::character varying, 'PASSKEY_CHANGED'::character varying, 'PASSKEY_VERIFIED'::character varying, 'LOGIN_FAILED'::character varying, 'LOGOUT'::character varying, 'TOKEN_REFRESH'::character varying, 'JWT_REVOKED'::character varying, 'IDENTITY_LINKED'::character varying, 'IDENTITY_UNLINKED'::character varying, 'IMPERSONATION_BEGIN'::character varying, 'IMPERSONATION_END'::character varying, 'ACCOUNT_DELETED'::character varying, 'EXPORT_REQUESTED'::character varying, 'PERSON_DATA_PREVIEWED'::character varying, 'PERSON_DATA_EXPORTED'::character varying, 'PERSON_DATA_ERASURE_REQUESTED'::character varying, 'APP_ROLE_CHANGED'::character varying, 'ACCOUNT_STATUS_CHANGED'::character varying, 'RESEARCH_CONSENT_REVOKED'::character varying, 'WORKSPACE_ELEVATION'::character varying, 'INSTALLATION_EVENT_REPLAYED'::character varying, 'GITHUB_INSTALLATION_ADOPTED'::character varying, 'GITHUB_INSTALLATION_DECLINED'::character varying, 'WORKSPACE_OWNER_CHANGE'::character varying, 'WORKSPACE_DELETION'::character varying, 'PROVIDER_RESOURCE_RELEASE'::character varying, 'PRACTICE_REPOSITORY_CHANGE'::character varying, 'LLM_CONNECTION_CREATED'::character varying, 'LLM_CONNECTION_UPDATED'::character varying, 'LLM_CONNECTION_DELETED'::character varying, 'LLM_MODEL_CREATED'::character varying, 'LLM_MODEL_UPDATED'::character varying, 'LLM_MODEL_DELETED'::character varying, 'LLM_MODEL_PRICE_CHANGED'::character varying, 'LLM_MODEL_SHARING_CHANGED'::character varying, 'LLM_SETTINGS_CHANGED'::character varying, 'LOGIN_PROVIDER_CREATED'::character varying, 'LOGIN_PROVIDER_UPDATED'::character varying, 'LOGIN_PROVIDER_DELETED'::character varying, 'SILENT_MODE_CHANGED'::character varying, 'PUBLIC_ACTIVITY_CHANGED'::character varying, 'PUBLIC_USAGE_CHANGED'::character varying, 'PUBLIC_USAGE_WITHDRAWN'::character varying, 'PRODUCT_FEEDBACK_DESTINATIONS_CHANGED'::character varying, 'PRODUCT_FEEDBACK_CLEANUP_CONFIRMED'::character varying, 'PRODUCT_FEEDBACK_FILED_BY_ADMIN'::character varying, 'RESEARCH_DATASET_RELEASED'::character varying, 'RESEARCH_REMOVAL_RECORDED'::character varying, 'MCP_CLIENT_APPROVED'::character varying, 'MCP_CLIENT_REFUSED'::character varying, 'MCP_CLIENT_REVOKED'::character varying, 'OPERATOR_STATEMENT_CHANGED'::character varying, 'PERSON_DATA_NAMESPACE_REMEDIED'::character varying])::text[]))),
    CONSTRAINT ck_auth_event_result CHECK (((result)::text = ANY (ARRAY[('SUCCESS'::character varying)::text, ('FAILURE'::character varying)::text])))
)
PARTITION BY RANGE (occurred_at);

CREATE SEQUENCE public.auth_event_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.auth_event_id_seq OWNED BY public.auth_event.id;

CREATE TABLE public.auth_rate_limit_bucket (
    id character varying(255) NOT NULL,
    state bytea,
    expires_at bigint
);

CREATE TABLE public.basis_advice_edge (
    basis_id uuid NOT NULL,
    revision_id uuid NOT NULL,
    workspace_id bigint NOT NULL
);

CREATE TABLE public.basis_edge (
    basis_id uuid NOT NULL,
    source_id uuid NOT NULL,
    source_kind character varying(16) NOT NULL,
    source_revision integer NOT NULL,
    workspace_id bigint NOT NULL,
    CONSTRAINT ck_basis_edge_source_kind CHECK (((source_kind)::text = 'ENTRY'::text))
);

CREATE TABLE public.basis_source_edge (
    basis_id uuid NOT NULL,
    file character varying(128) NOT NULL,
    source_id bigint NOT NULL,
    source_kind character varying(32) NOT NULL,
    via character varying(16) NOT NULL,
    turn_id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    source_revision character varying(64),
    CONSTRAINT ck_basis_source_edge_source_kind CHECK (((source_kind)::text = ANY ((ARRAY['OUTLINE_DOCUMENT'::character varying, 'REPOSITORY'::character varying, 'TEAM_EVIDENCE'::character varying])::text[]))),
    CONSTRAINT ck_basis_source_edge_via CHECK (((via)::text = ANY ((ARRAY['ARCHIVE'::character varying, 'FETCH'::character varying, 'LOAD'::character varying, 'SITUATION'::character varying])::text[])))
);

CREATE TABLE public.card_command (
    operation_id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    feedback_id uuid NOT NULL,
    copy_feedback_id uuid NOT NULL,
    command character varying(16) NOT NULL,
    state character varying(8) NOT NULL,
    reason character varying(16),
    confirmed_at timestamp(6) with time zone NOT NULL,
    settled_at timestamp(6) with time zone,
    CONSTRAINT ck_card_command_command CHECK (((command)::text = ANY ((ARRAY['WITHDRAW'::character varying, 'POST_EXACT'::character varying, 'REQUEST_NEW_COPY'::character varying, 'EXCLUDE_PROBLEM'::character varying, 'INCLUDE_PROBLEM'::character varying])::text[]))),
    CONSTRAINT ck_card_command_reason CHECK (((reason IS NULL) OR ((reason)::text = ANY ((ARRAY['ATTEMPT_LIMIT'::character varying, 'DEADLINE'::character varying, 'WORK_MOVED_ON'::character varying, 'RESTORED'::character varying])::text[])))),
    CONSTRAINT ck_card_command_settled CHECK (((((state)::text = 'PENDING'::text) = (settled_at IS NULL)) AND (((state)::text = 'REFUSED'::text) = (reason IS NOT NULL)))),
    CONSTRAINT ck_card_command_state CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'DONE'::character varying, 'REFUSED'::character varying])::text[])))
);

CREATE TABLE public.catalog_entry (
    entry_type character varying(16) NOT NULL,
    slug character varying(64) NOT NULL,
    kind character varying(64),
    definition jsonb,
    base jsonb,
    "position" integer,
    excluded_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_catalog_entry_base CHECK (((base IS NULL) OR (jsonb_typeof(base) = 'object'::text))),
    CONSTRAINT ck_catalog_entry_definition CHECK (((definition IS NULL) OR (jsonb_typeof(definition) = 'object'::text))),
    CONSTRAINT ck_catalog_entry_kind CHECK ((((((entry_type)::text = 'GROUP'::text) OR (definition IS NULL)) = (kind IS NULL)) AND ((kind IS NULL) OR ((kind)::text ~ '^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$'::text)))),
    CONSTRAINT ck_catalog_entry_position CHECK ((("position" IS NULL) OR ("position" >= 0))),
    CONSTRAINT ck_catalog_entry_type CHECK (((entry_type)::text = ANY (ARRAY[('PRACTICE'::character varying)::text, ('GROUP'::character varying)::text])))
);

CREATE TABLE public.client_session (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    auth_time timestamp(6) with time zone NOT NULL,
    client_id character varying(2048) NOT NULL,
    client_kind character varying(32) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    revoked_at timestamp(6) with time zone,
    revoked_reason character varying(32),
    session_expires_at timestamp(6) with time zone NOT NULL,
    device_label character varying(64),
    previous_refresh_hash character varying(64),
    rotated_at timestamp(6) with time zone,
    CONSTRAINT ck_client_session_client_kind CHECK (((client_kind)::text = ANY ((ARRAY['BROWSER_EXTENSION'::character varying, 'FIGMA_PLUGIN'::character varying, 'MCP_CLIENT'::character varying])::text[]))),
    CONSTRAINT ck_client_session_revoked_reason CHECK (((revoked_reason)::text = ANY ((ARRAY['ACCOUNT_DELETED'::character varying, 'ACCOUNT_INACTIVE'::character varying, 'ADMIN_REVOKE'::character varying, 'CODE_REUSE'::character varying, 'IMPERSONATION_EXIT'::character varying, 'LOGOUT'::character varying, 'PASSKEY_STEP_UP'::character varying, 'REFRESH_REUSE'::character varying, 'ROTATE'::character varying, 'SELF_REVOKE'::character varying, 'SIGN_OUT_EVERYWHERE'::character varying, 'SUPERSEDED'::character varying])::text[])))
);

CREATE TABLE public.client_sign_in_handoff (
    code_hash character varying(64) NOT NULL,
    account_id bigint NOT NULL,
    auth_time timestamp(6) with time zone NOT NULL,
    client_id character varying(2048) NOT NULL,
    client_kind character varying(32) NOT NULL,
    code_challenge character varying(64) NOT NULL,
    consumed_at timestamp(6) with time zone,
    created_at timestamp(6) with time zone NOT NULL,
    expires_at timestamp(6) with time zone NOT NULL,
    redirect_uri character varying(2048) NOT NULL,
    session_expires_at timestamp(6) with time zone NOT NULL,
    mcp_client_grant_id uuid,
    CONSTRAINT ck_client_sign_in_handoff_client_kind CHECK (((client_kind)::text = ANY ((ARRAY['BROWSER_EXTENSION'::character varying, 'FIGMA_PLUGIN'::character varying, 'MCP_CLIENT'::character varying])::text[])))
);

CREATE TABLE public.commit_contributor (
    id bigint NOT NULL,
    commit_id bigint NOT NULL,
    user_id bigint,
    role character varying(32) NOT NULL,
    name character varying(255),
    email character varying(255) NOT NULL,
    ordinal integer NOT NULL,
    CONSTRAINT ck_commit_contributor_role CHECK (((role)::text = ANY ((ARRAY['AUTHOR'::character varying, 'COMMITTER'::character varying, 'CO_AUTHOR'::character varying])::text[])))
);

ALTER TABLE public.commit_contributor ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.commit_contributor_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.commit_file_change (
    id bigint NOT NULL,
    filename character varying(1024) NOT NULL,
    change_type character varying(32) NOT NULL,
    additions integer NOT NULL,
    deletions integer NOT NULL,
    changes integer NOT NULL,
    previous_filename character varying(1024),
    commit_id bigint NOT NULL,
    CONSTRAINT ck_commit_file_change_change_type CHECK (((change_type)::text = ANY ((ARRAY['ADDED'::character varying, 'CHANGED'::character varying, 'COPIED'::character varying, 'MODIFIED'::character varying, 'REMOVED'::character varying, 'RENAMED'::character varying, 'UNKNOWN'::character varying])::text[])))
);

ALTER TABLE public.commit_file_change ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.commit_file_change_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.commit_identity_change (
    id bigint NOT NULL,
    changed_at timestamp(6) with time zone NOT NULL,
    new_user_id bigint,
    old_user_id bigint,
    outcome character varying(16) NOT NULL,
    row_id bigint NOT NULL,
    target character varying(64) NOT NULL
);

ALTER TABLE public.commit_identity_change ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.commit_identity_change_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.commit_identity_resolution (
    id bigint NOT NULL,
    attempts integer NOT NULL,
    finished_at timestamp(6) with time zone,
    source character varying(16) NOT NULL,
    state character varying(16) NOT NULL,
    commit_id bigint NOT NULL,
    contributor_id bigint,
    repository_id bigint NOT NULL,
    deferred_until timestamp(6) with time zone,
    deferred_connection_id bigint,
    deferred_credentials_generation bigint,
    CONSTRAINT ck_commit_identity_resolution_source CHECK (((source)::text = ANY ((ARRAY['AUTHOR'::character varying, 'COMMITTER'::character varying, 'CONTRIBUTOR'::character varying])::text[]))),
    CONSTRAINT ck_commit_identity_resolution_state CHECK (((state)::text = ANY ((ARRAY['NO_ACCOUNT'::character varying, 'PENDING'::character varying, 'RESOLVED'::character varying, 'UNANSWERED'::character varying])::text[])))
);

ALTER TABLE public.commit_identity_resolution ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.commit_identity_resolution_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.commit_pull_request (
    commit_id bigint NOT NULL,
    pull_request_id bigint NOT NULL
);

CREATE TABLE public.composer_transcript_part (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    run_id uuid NOT NULL,
    lease_epoch integer NOT NULL,
    kind character varying(8) NOT NULL,
    digest character varying(64) NOT NULL,
    destination character varying(16),
    call_id character varying(256),
    tool character varying(64),
    created_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    used_at timestamp(6) with time zone,
    answer bytea,
    CONSTRAINT ck_composer_transcript_part_answer CHECK (((answer IS NULL) OR ((kind)::text = 'SERVED'::text))),
    CONSTRAINT ck_composer_transcript_part_call CHECK ((((kind)::text = 'CALL'::text) = ((call_id IS NOT NULL) AND (tool IS NOT NULL)))),
    CONSTRAINT ck_composer_transcript_part_destination CHECK ((((kind)::text = 'SESSION'::text) = (destination IS NOT NULL))),
    CONSTRAINT ck_composer_transcript_part_kind CHECK (((kind)::text = ANY ((ARRAY['SESSION'::character varying, 'TEXT'::character varying, 'ANSWER'::character varying, 'REPLY'::character varying, 'SERVED'::character varying, 'CALL'::character varying])::text[]))),
    CONSTRAINT ck_composer_transcript_part_used CHECK ((((kind)::text = 'CALL'::text) OR (used_at IS NULL)))
);

CREATE TABLE public.config_audit_event (
    id bigint NOT NULL,
    occurred_at timestamp with time zone DEFAULT now() NOT NULL,
    workspace_id bigint,
    actor_kind character varying(16) NOT NULL,
    actor_account_id bigint,
    acting_account_id bigint,
    entity_type character varying(48) NOT NULL,
    entity_id character varying(64) NOT NULL,
    action character varying(16) NOT NULL,
    changed_keys text[] NOT NULL,
    old_value text,
    new_value text,
    elevated_via_instance_admin boolean DEFAULT false NOT NULL,
    mcp_client_grant_id uuid,
    CONSTRAINT ck_config_audit_event_action CHECK (((action)::text = ANY (ARRAY[('CREATED'::character varying)::text, ('UPDATED'::character varying)::text, ('DELETED'::character varying)::text]))),
    CONSTRAINT ck_config_audit_event_actor_kind CHECK (((actor_kind)::text = ANY (ARRAY[('USER'::character varying)::text, ('SYSTEM'::character varying)::text, ('IMPERSONATED'::character varying)::text]))),
    CONSTRAINT ck_config_audit_event_entity_type CHECK (((entity_type)::text = ANY ((ARRAY['PROVIDER_RESOURCE_RELEASE'::character varying, 'PRACTICE_REVIEW_SETTINGS'::character varying, 'MODEL_ASSIGNMENT'::character varying, 'AGENT_BINDING'::character varying, 'AGENT_CONFIG'::character varying, 'AI_CONFIG_BINDING'::character varying, 'WORKSPACE_ROLE'::character varying, 'ACTIVITY_AUTOMATION'::character varying, 'WORKSPACE_FEATURES'::character varying, 'WORKSPACE_STATUS'::character varying, 'WORKSPACE_TOKEN'::character varying, 'WORKSPACE_VISIBILITY'::character varying, 'PRACTICE_ACTIVE'::character varying, 'PRACTICE_USAGE'::character varying, 'PRACTICE_DEFINITION'::character varying, 'PRACTICE_GROUP'::character varying, 'PRACTICE_REPOSITORY'::character varying, 'CATALOG_PRACTICE'::character varying, 'CATALOG_GROUP'::character varying, 'WORKSPACE_INSTANCE_LLM_BUDGET'::character varying, 'WORKSPACE_OWN_PROVIDER_LLM_BUDGET'::character varying, 'WORKSPACE_LLM_BUDGET'::character varying, 'WORKSPACE_BYO_LLM_BUDGET'::character varying, 'REVIEW_BATCH'::character varying, 'REVIEW_SCHEDULE'::character varying, 'FEEDBACK_DELIVERY_RECHECK'::character varying, 'WORKSPACE_LLM_CONNECTION'::character varying, 'WORKSPACE_LLM_MODEL'::character varying, 'TEAM_PROJECT'::character varying, 'WORKSPACE_SUPPORT_RESOURCES'::character varying, 'TEAM_WORK_RETENTION'::character varying, 'TEAM_PROJECT_WORK_END'::character varying])::text[]))),
    CONSTRAINT ck_config_audit_event_scope CHECK ((((entity_type)::text = 'PROVIDER_RESOURCE_RELEASE'::text) OR (((entity_type)::text = ANY ((ARRAY['CATALOG_PRACTICE'::character varying, 'CATALOG_GROUP'::character varying])::text[])) AND (workspace_id IS NULL)) OR (((entity_type)::text <> 'CATALOG_PRACTICE'::text) AND (workspace_id IS NOT NULL))))
);

CREATE SEQUENCE public.config_audit_event_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.config_audit_event_id_seq OWNED BY public.config_audit_event.id;

CREATE TABLE public.connection_activity (
    connection_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    last_event_at timestamp with time zone,
    last_event_type character varying(128)
);

CREATE TABLE public.connection_audit (
    id bigint NOT NULL,
    connection_id bigint NOT NULL,
    event_type character varying(48) NOT NULL,
    from_state character varying(32),
    to_state character varying(32),
    actor_kind character varying(32) NOT NULL,
    actor_ref character varying(256),
    correlation_id character varying(64),
    detail text,
    occurred_at timestamp with time zone DEFAULT now() NOT NULL,
    actor_account_id bigint,
    workspace_id bigint NOT NULL,
    CONSTRAINT ck_connection_audit_from_state CHECK (((from_state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'PENDING'::character varying, 'SUSPENDED'::character varying, 'UNINSTALLED'::character varying])::text[]))),
    CONSTRAINT ck_connection_audit_to_state CHECK (((to_state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'PENDING'::character varying, 'SUSPENDED'::character varying, 'UNINSTALLED'::character varying])::text[])))
);

ALTER TABLE public.connection_audit ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.connection_audit_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

ALTER TABLE public.connection ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.connection_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.connection_provider_repair (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    repair_id uuid NOT NULL,
    credentials_generation bigint NOT NULL,
    lifecycle_generation bigint NOT NULL,
    connection_version bigint NOT NULL
);

CREATE TABLE public.consent_decision (
    id bigint NOT NULL,
    account_id bigint,
    purpose character varying(40) NOT NULL,
    granted boolean NOT NULL,
    mechanism character varying(32) NOT NULL,
    notice_version character varying(32) NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    research_organization character varying(255),
    CONSTRAINT ck_consent_decision_mechanism CHECK (((mechanism)::text = ANY (ARRAY[('FIRST_LOGIN_INTERSTITIAL'::character varying)::text, ('ACCOUNT_SETTINGS'::character varying)::text]))),
    CONSTRAINT ck_consent_decision_purpose CHECK (((purpose)::text = ANY (ARRAY[('TERMS_ACCEPTANCE'::character varying)::text, ('PRIVACY_NOTICE_ACKNOWLEDGEMENT'::character varying)::text, ('RESEARCH_PARTICIPATION'::character varying)::text])))
);

ALTER TABLE public.consent_decision ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.consent_decision_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.conversation (
    id uuid NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    last_activity_at timestamp(6) with time zone NOT NULL,
    parent_conversation_id uuid,
    parent_entry_id uuid,
    slack_channel_id character varying(32),
    slack_team_id character varying(32),
    slack_user_id character varying(32),
    account_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    last_read_at timestamp(6) with time zone,
    scope_epoch bigint DEFAULT 0 NOT NULL,
    cleared_through timestamp(6) with time zone,
    CONSTRAINT chk_conversation_slack CHECK ((((slack_team_id IS NULL) AND (slack_user_id IS NULL) AND (slack_channel_id IS NULL)) OR ((slack_team_id IS NOT NULL) AND (slack_user_id IS NOT NULL) AND (slack_channel_id IS NOT NULL) AND (parent_conversation_id IS NULL)))),
    CONSTRAINT chk_conversation_thread CHECK (((parent_conversation_id IS NULL) = (parent_entry_id IS NULL)))
);

CREATE TABLE public.conversation_entry (
    id uuid NOT NULL,
    conversation_id uuid NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    edited_at timestamp(6) with time zone,
    kind character varying(16) NOT NULL,
    payload jsonb,
    redacted_at timestamp(6) with time zone,
    request_id character varying(200),
    search_text text DEFAULT ''::text NOT NULL,
    seq bigint NOT NULL,
    slack_ts character varying(32),
    surface character varying(8) NOT NULL,
    text text NOT NULL,
    turn_id uuid,
    vote character varying(16),
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,
    basis_id uuid,
    revision integer DEFAULT 0 NOT NULL,
    slack_post_channel_id character varying(32),
    slack_post_team_id character varying(32),
    CONSTRAINT chk_conversation_entry_kind CHECK (((kind)::text = ANY ((ARRAY['USER'::character varying, 'ANSWER'::character varying, 'TOOL_RESULT'::character varying, 'SYSTEM'::character varying, 'SUMMARY'::character varying, 'DIGEST'::character varying])::text[]))),
    CONSTRAINT chk_conversation_entry_payload_shape CHECK (((payload IS NULL) OR (jsonb_typeof(payload) = 'object'::text))),
    CONSTRAINT chk_conversation_entry_surface CHECK (((surface)::text = ANY (ARRAY[('APP'::character varying)::text, ('SLACK'::character varying)::text, ('SYSTEM'::character varying)::text]))),
    CONSTRAINT chk_conversation_entry_vote CHECK (((vote IS NULL) OR ((vote)::text = ANY (ARRAY[('HELPFUL'::character varying)::text, ('NOT_HELPFUL'::character varying)::text]))))
);

CREATE TABLE public.conversation_turn (
    id uuid NOT NULL,
    admission jsonb,
    attempt integer DEFAULT 0 NOT NULL,
    conversation_id uuid NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    error text,
    finished_at timestamp(6) with time zone,
    request_id character varying(200) NOT NULL,
    started_at timestamp(6) with time zone,
    status character varying(16) NOT NULL,
    surface character varying(8) NOT NULL,
    workspace_id bigint NOT NULL,
    page_context character varying(500),
    failed_call character varying(64),
    failed_call_status integer,
    failure_cause character varying(200),
    queued_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    tools_loads integer DEFAULT 0 NOT NULL,
    run_id uuid NOT NULL,
    account_id bigint NOT NULL,
    outline_context jsonb,
    basis_id uuid,
    anchors jsonb DEFAULT jsonb_build_array() NOT NULL,
    CONSTRAINT chk_conversation_turn_status CHECK (((status)::text = ANY (ARRAY[('QUEUED'::character varying)::text, ('RUNNING'::character varying)::text, ('DONE'::character varying)::text, ('FAILED'::character varying)::text, ('STOPPED'::character varying)::text]))),
    CONSTRAINT chk_conversation_turn_surface CHECK (((surface)::text = ANY ((ARRAY['APP'::character varying, 'SLACK'::character varying, 'SYSTEM'::character varying])::text[]))),
    CONSTRAINT ck_conversation_turn_admission_shape CHECK (((admission IS NULL) OR (jsonb_typeof(admission) = 'object'::text))),
    CONSTRAINT ck_conversation_turn_anchors_shape CHECK ((jsonb_typeof(anchors) = 'array'::text)),
    CONSTRAINT ck_conversation_turn_outline_context_array CHECK ((jsonb_typeof(outline_context) = 'array'::text))
)
WITH (fillfactor='50');

CREATE TABLE public.event_publication (
    id uuid NOT NULL,
    listener_id text NOT NULL,
    event_type text NOT NULL,
    serialized_event text NOT NULL,
    publication_date timestamp with time zone NOT NULL,
    completion_date timestamp with time zone,
    status text,
    completion_attempts integer,
    last_resubmission_date timestamp with time zone
);

CREATE TABLE public.feedback (
    id uuid CONSTRAINT feedback_id_not_null1 NOT NULL,
    workspace_id bigint CONSTRAINT feedback_workspace_id_not_null1 NOT NULL,
    review_id uuid NOT NULL,
    item_id bigint,
    person_account_id bigint CONSTRAINT feedback_developer_id_not_null NOT NULL,
    destination character varying(24) NOT NULL,
    state character varying(24) NOT NULL,
    stop_reason character varying(48),
    body text,
    checks jsonb DEFAULT '{}'::jsonb NOT NULL,
    replaces_id uuid,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP CONSTRAINT feedback_created_at_not_null1 NOT NULL,
    delivered_at timestamp with time zone,
    composition jsonb DEFAULT '{}'::jsonb NOT NULL,
    provenance text,
    copied_identities_recorded boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_feedback_checks CHECK ((jsonb_typeof(checks) = 'object'::text)),
    CONSTRAINT ck_feedback_composition CHECK (((jsonb_typeof(composition) = 'object'::text) AND ((COALESCE(((composition ->> 'edits'::text))::integer, 0) >= 0) AND (COALESCE(((composition ->> 'edits'::text))::integer, 0) <= 3)))),
    CONSTRAINT ck_feedback_delivered CHECK ((((state)::text <> 'DELIVERED'::text) OR (delivered_at IS NOT NULL))),
    CONSTRAINT ck_feedback_destination CHECK (((destination)::text = ANY (ARRAY[('ON_WORK'::character varying)::text, ('PRACTICE_PAGE'::character varying)::text, ('CONVERSATION'::character varying)::text]))),
    CONSTRAINT ck_feedback_item CHECK ((((destination)::text <> 'ON_WORK'::text) OR (item_id IS NOT NULL))),
    CONSTRAINT ck_feedback_replaces_self CHECK (((replaces_id IS NULL) OR (replaces_id <> id))),
    CONSTRAINT ck_feedback_state CHECK (((state)::text = ANY (ARRAY[('AWAITING_APPROVAL'::character varying)::text, ('READY'::character varying)::text, ('DELIVERED'::character varying)::text, ('UNCONFIRMED'::character varying)::text, ('WITHHELD'::character varying)::text, ('REJECTED'::character varying)::text, ('REPLACED'::character varying)::text, ('FAILED'::character varying)::text]))),
    CONSTRAINT ck_feedback_stop_reason CHECK (((stop_reason IS NULL) OR ((stop_reason)::text = ANY ((ARRAY['VOLUME_CAPPED'::character varying, 'COMPOSER_WITHHELD'::character varying, 'NOTHING_NEW'::character varying, 'REPEATS_DELIVERED_NOTE'::character varying, 'REACTED_DISAGREE'::character varying, 'REACTED_NOT_APPLICABLE'::character varying, 'CONVERSATION_EXPIRED'::character varying, 'DELIVERY_UNCONFIRMED'::character varying, 'ITEM_GONE'::character varying, 'ITEM_NOT_VISIBLE'::character varying, 'CONSENT_WITHHELD'::character varying, 'ITEM_CLOSED'::character varying, 'ITEM_MERGED'::character varying, 'ITEM_STATE_INELIGIBLE'::character varying, 'ISSUE_SNAPSHOT_CHANGED'::character varying, 'PUBLIC_SUBJECT_INELIGIBLE'::character varying, 'NO_AI'::character varying, 'DELIVERY_OFF'::character varying, 'PERSON_SUPPRESSED'::character varying, 'RECIPIENT_UNAVAILABLE'::character varying, 'EMPTY_AFTER_SANITIZE'::character varying, 'INSTANCE_SILENCED'::character varying, 'FEEDBACK_OFF'::character varying, 'FEEDBACK_ON_REQUEST'::character varying, 'WORKSPACE_DISABLED'::character varying, 'WORKSPACE_DELIVERY_PAUSED'::character varying, 'STALE_ROLLOUT_REVISION'::character varying, 'OUTSIDE_CURRENT_SCOPE'::character varying, 'APPROVAL_STALE'::character varying, 'PRACTICE_REQUIRES_APPROVAL'::character varying, 'APPROVAL_RETIRED'::character varying, 'WORK_COPY_OFF'::character varying, 'BACKFILL_QUIET'::character varying, 'RESULT_MARKED_INCORRECT'::character varying, 'REVIEWED_VERSION_CHANGED'::character varying, 'SOURCE_BRANCH_MISSING'::character varying, 'REVIEW_CANCELLED'::character varying, 'EVIDENCE_NOT_PERMITTED'::character varying, 'NO_EVIDENCE'::character varying, 'UNCORROBORATED'::character varying, 'PUBLIC_HISTORY_CHANGED'::character varying, 'PUBLIC_DELIVERY_UNRESOLVED'::character varying, 'STEP_LIMIT'::character varying, 'NOT_COMPOSED'::character varying, 'NOT_SENT_AGAIN'::character varying, 'DEADLINE_PASSED'::character varying, 'RESTORE_HELD'::character varying, 'LINEAGE_CLOSED'::character varying])::text[])))),
    CONSTRAINT ck_feedback_withheld CHECK ((((state)::text <> 'WITHHELD'::text) OR (stop_reason IS NOT NULL)))
);

CREATE TABLE public.feedback_basis (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    feedback_id uuid NOT NULL,
    result_id uuid NOT NULL,
    problem_id uuid,
    person_account_id bigint CONSTRAINT feedback_basis_developer_id_not_null NOT NULL,
    ordinal integer NOT NULL,
    CONSTRAINT ck_feedback_basis_ordinal CHECK ((ordinal >= 0))
);

CREATE TABLE public.feedback_copied_identity (
    id bigint NOT NULL,
    feedback_id uuid NOT NULL,
    provider_origin character varying(1024) NOT NULL,
    provider_type character varying(16) NOT NULL,
    subject character varying(255) NOT NULL,
    team_id character varying(255),
    workspace_id bigint NOT NULL,
    CONSTRAINT ck_feedback_copied_identity_provider CHECK (((provider_type)::text = ANY ((ARRAY['GITHUB'::character varying, 'GITLAB'::character varying, 'SLACK'::character varying, 'OUTLINE'::character varying])::text[])))
);

ALTER TABLE public.feedback_copied_identity ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.feedback_copied_identity_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.feedback_copy (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    feedback_id uuid NOT NULL,
    kind character varying(16) NOT NULL,
    "position" integer NOT NULL,
    body text,
    path text,
    start_line integer,
    end_line integer,
    side character varying(3),
    stop_reason character varying(48),
    readback character varying(16),
    last_error character varying(512),
    state character varying(16) DEFAULT 'PLANNED'::character varying NOT NULL,
    write_started_at timestamp with time zone,
    write_key text,
    write_marker text,
    external_ref text,
    external_url text,
    conversation_entry_id uuid,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    posted_at timestamp with time zone,
    conversation_turn_id uuid,
    thread_ref text,
    provenance text,
    write_sent_at timestamp(6) with time zone,
    CONSTRAINT ck_feedback_copy_anchor CHECK (((((kind)::text = ANY (ARRAY[('SUMMARY'::character varying)::text, ('CHAT_TURN'::character varying)::text])) AND (path IS NULL) AND (start_line IS NULL) AND (end_line IS NULL)) OR (((kind)::text = 'FILE_NOTE'::text) AND (path IS NOT NULL) AND (((start_line IS NULL) AND (end_line IS NULL)) OR ((start_line IS NOT NULL) AND (end_line IS NOT NULL) AND (start_line > 0) AND (end_line >= start_line)))) OR (((kind)::text = 'LINE_NOTE'::text) AND (path IS NOT NULL) AND (start_line IS NOT NULL) AND (end_line IS NOT NULL) AND (start_line > 0) AND (end_line >= start_line)))),
    CONSTRAINT ck_feedback_copy_fence CHECK ((((state)::text <> 'WRITE_STARTED'::text) OR (write_started_at IS NOT NULL))),
    CONSTRAINT ck_feedback_copy_kind CHECK (((kind)::text = ANY (ARRAY[('SUMMARY'::character varying)::text, ('LINE_NOTE'::character varying)::text, ('FILE_NOTE'::character varying)::text, ('CHAT_TURN'::character varying)::text]))),
    CONSTRAINT ck_feedback_copy_position CHECK (("position" >= 0)),
    CONSTRAINT ck_feedback_copy_posted CHECK ((((state)::text <> ALL (ARRAY[('POSTED'::character varying)::text, ('RETRACTED'::character varying)::text])) OR (posted_at IS NOT NULL))),
    CONSTRAINT ck_feedback_copy_readback CHECK (((readback IS NULL) OR ((readback)::text = ANY (ARRAY[('ABSENT'::character varying)::text, ('TRANSIENT'::character varying)::text, ('UNKNOWN'::character varying)::text])))),
    CONSTRAINT ck_feedback_copy_side CHECK (((side IS NULL) OR ((side)::text = ANY (ARRAY[('OLD'::character varying)::text, ('NEW'::character varying)::text])))),
    CONSTRAINT ck_feedback_copy_side_scope CHECK ((((kind)::text = ANY (ARRAY[('LINE_NOTE'::character varying)::text, ('FILE_NOTE'::character varying)::text])) OR (side IS NULL))),
    CONSTRAINT ck_feedback_copy_state CHECK (((state)::text = ANY (ARRAY[('PLANNED'::character varying)::text, ('WRITE_STARTED'::character varying)::text, ('POSTED'::character varying)::text, ('FAILED'::character varying)::text, ('WITHHELD'::character varying)::text, ('RETRACTED'::character varying)::text]))),
    CONSTRAINT ck_feedback_copy_stop_reason CHECK (((stop_reason IS NULL) OR ((stop_reason)::text = ANY ((ARRAY['VOLUME_CAPPED'::character varying, 'COMPOSER_WITHHELD'::character varying, 'NOTHING_NEW'::character varying, 'REPEATS_DELIVERED_NOTE'::character varying, 'REACTED_DISAGREE'::character varying, 'REACTED_NOT_APPLICABLE'::character varying, 'CONVERSATION_EXPIRED'::character varying, 'DELIVERY_UNCONFIRMED'::character varying, 'ITEM_GONE'::character varying, 'ITEM_NOT_VISIBLE'::character varying, 'CONSENT_WITHHELD'::character varying, 'ITEM_CLOSED'::character varying, 'ITEM_MERGED'::character varying, 'ITEM_STATE_INELIGIBLE'::character varying, 'ISSUE_SNAPSHOT_CHANGED'::character varying, 'PUBLIC_SUBJECT_INELIGIBLE'::character varying, 'NO_AI'::character varying, 'DELIVERY_OFF'::character varying, 'PERSON_SUPPRESSED'::character varying, 'RECIPIENT_UNAVAILABLE'::character varying, 'EMPTY_AFTER_SANITIZE'::character varying, 'INSTANCE_SILENCED'::character varying, 'FEEDBACK_OFF'::character varying, 'FEEDBACK_ON_REQUEST'::character varying, 'WORKSPACE_DISABLED'::character varying, 'WORKSPACE_DELIVERY_PAUSED'::character varying, 'STALE_ROLLOUT_REVISION'::character varying, 'OUTSIDE_CURRENT_SCOPE'::character varying, 'APPROVAL_STALE'::character varying, 'PRACTICE_REQUIRES_APPROVAL'::character varying, 'APPROVAL_RETIRED'::character varying, 'WORK_COPY_OFF'::character varying, 'BACKFILL_QUIET'::character varying, 'RESULT_MARKED_INCORRECT'::character varying, 'REVIEWED_VERSION_CHANGED'::character varying, 'SOURCE_BRANCH_MISSING'::character varying, 'REVIEW_CANCELLED'::character varying, 'EVIDENCE_NOT_PERMITTED'::character varying, 'NO_EVIDENCE'::character varying, 'UNCORROBORATED'::character varying, 'PUBLIC_HISTORY_CHANGED'::character varying, 'PUBLIC_DELIVERY_UNRESOLVED'::character varying, 'STEP_LIMIT'::character varying, 'NOT_COMPOSED'::character varying, 'NOT_SENT_AGAIN'::character varying, 'DEADLINE_PASSED'::character varying, 'RESTORE_HELD'::character varying, 'LINEAGE_CLOSED'::character varying])::text[])))),
    CONSTRAINT ck_feedback_copy_summary_body CHECK ((((kind)::text <> 'SUMMARY'::text) OR (body IS NULL)))
);

CREATE TABLE public.feedback_decision (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    feedback_id uuid NOT NULL,
    action character varying(8) NOT NULL,
    actor_account_id bigint,
    reason character varying(500),
    note text,
    content_digest character varying(64),
    decided_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_feedback_decision_action CHECK (((action)::text = ANY (ARRAY[('APPROVE'::character varying)::text, ('REJECT'::character varying)::text, ('WITHDRAW'::character varying)::text, ('RESTORE'::character varying)::text]))),
    CONSTRAINT ck_feedback_decision_approval_digest CHECK ((((action)::text <> ALL (ARRAY[('APPROVE'::character varying)::text, ('REJECT'::character varying)::text])) OR (content_digest IS NOT NULL))),
    CONSTRAINT ck_feedback_decision_approve_reason CHECK ((((action)::text <> 'APPROVE'::text) OR (reason IS NULL))),
    CONSTRAINT ck_feedback_decision_digest CHECK (((content_digest IS NULL) OR ((content_digest)::text ~ '^[0-9a-f]{64}$'::text)))
);

CREATE TABLE public.feedback_response (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    feedback_id uuid NOT NULL,
    resolution character varying(16),
    usefulness character varying(16),
    comment text,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_feedback_response_resolution CHECK (((resolution IS NULL) OR ((resolution)::text = ANY (ARRAY[('ADDRESSED'::character varying)::text, ('DISAGREE'::character varying)::text, ('NOT_APPLICABLE'::character varying)::text])))),
    CONSTRAINT ck_feedback_response_usefulness CHECK (((usefulness IS NULL) OR ((usefulness)::text = ANY (ARRAY[('HELPFUL'::character varying)::text, ('UNHELPFUL'::character varying)::text]))))
);

CREATE TABLE public.feedback_thread_resolution (
    id uuid NOT NULL,
    actor text,
    changed_at timestamp(6) with time zone NOT NULL,
    copy_id uuid NOT NULL,
    generation integer NOT NULL,
    item_id bigint NOT NULL,
    provider character varying(16),
    reopens boolean,
    resolve_written boolean NOT NULL,
    resolved boolean NOT NULL,
    state character varying(16) NOT NULL,
    stop_reason character varying(32),
    thread_ref text NOT NULL,
    workspace_id bigint NOT NULL,
    CONSTRAINT ck_feedback_thread_resolution_generation CHECK ((generation > 0)),
    CONSTRAINT ck_feedback_thread_resolution_provider CHECK (((provider)::text = ANY ((ARRAY['FIGMA'::character varying, 'GITHUB'::character varying, 'GITLAB'::character varying, 'OUTLINE'::character varying, 'SLACK'::character varying])::text[]))),
    CONSTRAINT ck_feedback_thread_resolution_state CHECK (((state)::text = ANY ((ARRAY['DONE'::character varying, 'PENDING'::character varying, 'STOPPED'::character varying])::text[]))),
    CONSTRAINT ck_feedback_thread_resolution_stop_reason CHECK (((stop_reason)::text = ANY ((ARRAY['FAILED'::character varying, 'GONE'::character varying, 'HUMAN_CONTROLLED'::character varying, 'NOT_PERMITTED'::character varying, 'PERSON_SUPPRESSED'::character varying, 'REPLIED'::character varying, 'UNAVAILABLE'::character varying, 'UNSUPPORTED'::character varying, 'WITHDRAWN'::character varying])::text[]))),
    CONSTRAINT ck_feedback_thread_resolution_stopped CHECK ((((state)::text = 'STOPPED'::text) = (stop_reason IS NOT NULL))),
    CONSTRAINT ck_feedback_thread_resolution_written CHECK ((((provider IS NULL) = (reopens IS NULL)) AND ((actor IS NULL) OR (provider IS NOT NULL)) AND ((NOT resolve_written) OR (provider IS NOT NULL))))
);

CREATE TABLE public.fx_rate (
    id bigint NOT NULL,
    rate_date date NOT NULL,
    usd_per_eur numeric(12,6) NOT NULL,
    fetched_at timestamp with time zone NOT NULL
);

ALTER TABLE public.fx_rate ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.fx_rate_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.git_commit (
    id bigint NOT NULL,
    sha character varying(40) NOT NULL,
    message character varying(1024) NOT NULL,
    message_body text,
    html_url character varying(512),
    authored_at timestamp with time zone NOT NULL,
    committed_at timestamp with time zone NOT NULL,
    additions integer NOT NULL,
    deletions integer NOT NULL,
    changed_files integer NOT NULL,
    author_email character varying(255),
    committer_email character varying(255),
    signature_valid boolean,
    authored_by_committer boolean,
    committed_via_web boolean,
    parent_count integer,
    last_sync_at timestamp with time zone,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    repository_id bigint NOT NULL,
    author_id bigint,
    committer_id bigint,
    signature_state character varying(32),
    signature_was_signed_by_github boolean,
    signature_signer_login character varying(255),
    parent_shas text,
    status_check_rollup_state character varying(32),
    on_behalf_of_login character varying(255),
    git_details_captured_at timestamp(6) with time zone
);

ALTER TABLE public.git_commit ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.git_commit_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.identity_provider (
    id bigint CONSTRAINT git_provider_id_not_null NOT NULL,
    type character varying(10) CONSTRAINT git_provider_type_not_null NOT NULL,
    server_url character varying(512) CONSTRAINT git_provider_server_url_not_null NOT NULL,
    created_at timestamp with time zone DEFAULT now() CONSTRAINT git_provider_created_at_not_null NOT NULL,
    outline_origin character varying(512),
    CONSTRAINT ck_identity_provider_type CHECK (((type)::text = ANY ((ARRAY['FIGMA'::character varying, 'GITHUB'::character varying, 'GITLAB'::character varying, 'OIDC'::character varying, 'OUTLINE'::character varying, 'SLACK'::character varying])::text[]))),
    CONSTRAINT ck_outline_identity_origin CHECK ((((type)::text <> 'OUTLINE'::text) OR (outline_origin IS NOT NULL)))
);

ALTER TABLE public.identity_provider ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.git_provider_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.github_installation_request (
    installation_id bigint NOT NULL,
    account_id bigint,
    account_kind character varying(16) NOT NULL,
    account_login character varying(255),
    decided_at timestamp(6) with time zone,
    decided_by_account_id bigint,
    received_at timestamp(6) with time zone NOT NULL,
    status character varying(16) NOT NULL,
    workspace_id bigint,
    CONSTRAINT ck_github_installation_request_account_kind CHECK (((account_kind)::text = ANY ((ARRAY['USER'::character varying, 'ORGANIZATION'::character varying])::text[]))),
    CONSTRAINT ck_github_installation_request_status CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'DECLINED'::character varying, 'ADOPTED'::character varying])::text[])))
);

CREATE TABLE public.github_webhook_redelivery_position (
    id bigint NOT NULL,
    read_from timestamp(6) with time zone NOT NULL
);

CREATE TABLE public.growth_point (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    canonical_item_key character varying(64),
    comparability_class character varying(96),
    identity_key character varying(160) NOT NULL,
    made_by character varying(16) NOT NULL,
    occurred_week date,
    origin_instance_id uuid,
    origin_portable_id uuid,
    outcome character varying(16),
    portable_id uuid NOT NULL,
    revision bigint NOT NULL,
    state character varying(16) NOT NULL,
    work_ref bigint,
    workspace_id bigint NOT NULL,
    CONSTRAINT ck_growth_point_canonical_item_key CHECK (((((made_by)::text = 'REVIEW'::text) = (canonical_item_key IS NOT NULL)) AND ((canonical_item_key IS NULL) OR ((canonical_item_key)::text ~ '^[0-9a-f]{64}$'::text)))),
    CONSTRAINT ck_growth_point_class CHECK (
CASE
    WHEN (((state)::text = 'DELETED'::text) OR ((made_by)::text = 'IMPORT'::text)) THEN (comparability_class IS NULL)
    WHEN ((made_by)::text = 'REVIEW'::text) THEN (comparability_class IS NOT NULL)
    ELSE true
END),
    CONSTRAINT ck_growth_point_content CHECK (((((state)::text = 'DELETED'::text) = (outcome IS NULL)) AND ((outcome IS NULL) = (occurred_week IS NULL)))),
    CONSTRAINT ck_growth_point_identity_key CHECK ((((identity_key)::text ~ '^[a-z0-9]+(-[a-z0-9]+)*/[a-z0-9]+(-[a-z0-9]+)*$'::text) AND ((identity_key)::text !~~ 'local/%'::text))),
    CONSTRAINT ck_growth_point_made_by CHECK (((made_by)::text = ANY ((ARRAY['REVIEW'::character varying, 'SELF_REPORT'::character varying, 'IMPORT'::character varying])::text[]))),
    CONSTRAINT ck_growth_point_origin CHECK ((((origin_instance_id IS NULL) = (origin_portable_id IS NULL)) AND (((made_by)::text = 'IMPORT'::text) = (origin_instance_id IS NOT NULL)))),
    CONSTRAINT ck_growth_point_outcome CHECK (((outcome)::text = ANY ((ARRAY['MET'::character varying, 'NOT_MET'::character varying])::text[]))),
    CONSTRAINT ck_growth_point_revision CHECK (((revision >= 1) AND (revision <= '9007199254740991'::bigint))),
    CONSTRAINT ck_growth_point_state CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'WITHDRAWN'::character varying, 'DELETED'::character varying])::text[]))),
    CONSTRAINT ck_growth_point_week CHECK (((occurred_week IS NULL) OR (EXTRACT(isodow FROM occurred_week) = (1)::numeric))),
    CONSTRAINT ck_growth_point_work_ref CHECK (((work_ref IS NULL) OR (((made_by)::text = 'REVIEW'::text) AND ((state)::text <> 'DELETED'::text))))
);

CREATE TABLE public.host_pairing (
    id uuid NOT NULL,
    code_hash character varying(64) NOT NULL,
    code_challenge character varying(128) NOT NULL,
    status character varying(16) NOT NULL,
    approved_account_id bigint,
    created_at timestamp(6) with time zone NOT NULL,
    expires_at timestamp(6) with time zone NOT NULL,
    code_choices character varying(26) NOT NULL,
    client_kind character varying(32) NOT NULL,
    device_label character varying(64) NOT NULL,
    CONSTRAINT ck_host_pairing_approval CHECK ((((status)::text = 'APPROVED'::text) = (approved_account_id IS NOT NULL))),
    CONSTRAINT ck_host_pairing_client_kind CHECK (((client_kind)::text = ANY ((ARRAY['BROWSER_EXTENSION'::character varying, 'FIGMA_PLUGIN'::character varying, 'MCP_CLIENT'::character varying])::text[]))),
    CONSTRAINT ck_host_pairing_code_choices CHECK (((code_choices)::text ~ '^[BCDFGHJKLMNPQRSTVWXZ]{8},[BCDFGHJKLMNPQRSTVWXZ]{8},[BCDFGHJKLMNPQRSTVWXZ]{8}$'::text)),
    CONSTRAINT ck_host_pairing_status CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying])::text[])))
);

CREATE TABLE public.identity (
    id bigint NOT NULL,
    account_id bigint NOT NULL,
    provider_id bigint NOT NULL,
    provider_user_key character varying(255) NOT NULL,
    team_key character varying(255) DEFAULT ''::character varying NOT NULL,
    linked_via character varying(16) NOT NULL,
    linked_at timestamp with time zone DEFAULT now() NOT NULL,
    last_login_at timestamp with time zone,
    disabled_at timestamp with time zone,
    identifier character varying(64),
    CONSTRAINT ck_identity_key CHECK ((btrim((provider_user_key)::text) <> ''::text)),
    CONSTRAINT ck_identity_linked_via CHECK (((linked_via)::text = ANY (ARRAY[('ROSTER'::character varying)::text, ('SIGN_IN'::character varying)::text, ('MANUAL'::character varying)::text])))
);

ALTER TABLE public.identity ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.identity_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.identity_restriction (
    id uuid NOT NULL,
    provider_id bigint NOT NULL,
    provider_user_key character varying(255) NOT NULL,
    team_key character varying(255) DEFAULT ''::character varying NOT NULL,
    kind character varying(16) NOT NULL,
    active_request_id uuid,
    CONSTRAINT ck_identity_restriction_kind CHECK (((kind)::text = ANY (ARRAY[('ERASED'::character varying)::text, ('HIDE_PUBLIC'::character varying)::text]))),
    CONSTRAINT ck_identity_restriction_request CHECK ((((kind)::text = 'ERASED'::text) OR (active_request_id IS NULL)))
);

CREATE TABLE public.instance_llm_settings (
    id smallint NOT NULL,
    allowed_egress_hosts text,
    allow_workspace_connections boolean DEFAULT true NOT NULL,
    updated_at timestamp with time zone,
    updated_by_account_id bigint,
    personal_monthly_budget_usd numeric(10,2),
    personal_account_monthly_budget_usd numeric(10,2),
    CONSTRAINT ck_instance_llm_settings_personal_budgets CHECK ((((personal_monthly_budget_usd IS NULL) OR (personal_monthly_budget_usd >= (0)::numeric)) AND ((personal_account_monthly_budget_usd IS NULL) OR (personal_account_monthly_budget_usd >= (0)::numeric)))),
    CONSTRAINT ck_instance_llm_settings_singleton CHECK ((id = 1))
);

CREATE TABLE public.instance_settings (
    id bigint NOT NULL,
    silent_mode_engaged boolean DEFAULT true NOT NULL,
    silent_mode_reason character varying(500),
    silent_mode_changed_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    silent_mode_changed_by_account_id bigint,
    public_activity_allowed boolean,
    public_usage_allowed boolean,
    public_usage_withdrawn jsonb DEFAULT jsonb_build_array() NOT NULL,
    operator_name character varying(200),
    operator_statement_url character varying(2000),
    operator_not_employer boolean DEFAULT false NOT NULL,
    support_resources character varying(4000),
    restore_point timestamp(6) with time zone,
    restored_at timestamp(6) with time zone,
    CONSTRAINT ck_instance_settings_operator_not_blank CHECK ((((operator_name)::text ~ '\S'::text) AND ((operator_statement_url)::text ~ '\S'::text) AND ((support_resources)::text ~ '\S'::text))),
    CONSTRAINT ck_instance_settings_operator_not_employer CHECK (((NOT operator_not_employer) OR (operator_name IS NOT NULL))),
    CONSTRAINT ck_instance_settings_public_usage_withdrawn CHECK (((jsonb_typeof(public_usage_withdrawn) = 'array'::text) AND (NOT jsonb_path_exists(public_usage_withdrawn, '$[*]?(@.type() != "string")'::jsonpath)))),
    CONSTRAINT ck_instance_settings_singleton CHECK ((id = 1))
);

CREATE TABLE public.issue (
    issue_type character varying(31) NOT NULL,
    id bigint NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    closed_at timestamp with time zone,
    comments_count integer,
    html_url character varying(255),
    is_locked boolean NOT NULL,
    number integer NOT NULL,
    state character varying(255),
    title character varying(1024),
    additions integer,
    changed_files integer,
    commits integer,
    deletions integer,
    is_draft boolean,
    is_merged boolean,
    merged_at timestamp with time zone,
    author_id bigint,
    milestone_id bigint,
    repository_id bigint,
    merged_by_id bigint,
    last_sync_at timestamp with time zone,
    state_reason character varying(32),
    body text,
    parent_issue_id bigint,
    sub_issues_total integer,
    sub_issues_completed integer,
    sub_issues_percent_completed integer,
    issue_type_id bigint,
    merge_state_status character varying(255),
    mergeable boolean,
    review_decision character varying(255),
    head_ref_name character varying(255),
    head_ref_oid character varying(40),
    base_ref_name character varying(255),
    base_ref_oid character varying(40),
    native_id bigint NOT NULL,
    provider_id bigint NOT NULL,
    merge_commit_sha character varying(40),
    deleted_at timestamp with time zone,
    head_check_sha character varying(40),
    head_check_state character varying(16),
    reviewers_observed_at timestamp with time zone,
    head_check_observed_at timestamp(6) with time zone,
    discussions_observed_at timestamp(6) with time zone,
    head_check_runs jsonb,
    discussion_read_whole boolean,
    discussion_unstored_notes character varying(16),
    CONSTRAINT ck_issue_discussion_unstored_notes CHECK (((discussion_unstored_notes)::text = ANY ((ARRAY['NONE'::character varying, 'INTERNAL'::character varying, 'REFUSED'::character varying])::text[]))),
    CONSTRAINT ck_issue_head_check_runs_shape CHECK (((head_check_runs IS NULL) OR (jsonb_typeof(head_check_runs) = 'object'::text))),
    CONSTRAINT ck_issue_head_check_state CHECK (((head_check_state)::text = ANY ((ARRAY['CANCELLED'::character varying, 'FAILURE'::character varying, 'NONE'::character varying, 'NO_PIPELINE'::character varying, 'PENDING'::character varying, 'SKIPPED'::character varying, 'SUCCESS'::character varying])::text[]))),
    CONSTRAINT ck_issue_state CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'CLOSED'::character varying, 'MERGED'::character varying])::text[]))),
    CONSTRAINT ck_issue_state_reason CHECK (((state_reason)::text = ANY ((ARRAY['COMPLETED'::character varying, 'DUPLICATE'::character varying, 'NOT_PLANNED'::character varying, 'REOPENED'::character varying, 'UNKNOWN'::character varying])::text[]))),
    CONSTRAINT issue_merge_state_status_check CHECK (((merge_state_status)::text = ANY (ARRAY['BEHIND'::text, 'BLOCKED'::text, 'CLEAN'::text, 'DIRTY'::text, 'HAS_HOOKS'::text, 'UNKNOWN'::text, 'UNSTABLE'::text]))),
    CONSTRAINT issue_review_decision_check CHECK (((review_decision)::text = ANY (ARRAY['APPROVED'::text, 'CHANGES_REQUESTED'::text, 'REVIEW_REQUIRED'::text])))
);

CREATE TABLE public.issue_assignee (
    issue_id bigint NOT NULL,
    user_id bigint NOT NULL
);

CREATE TABLE public.issue_blocking (
    blocked_issue_id bigint NOT NULL,
    blocking_issue_id bigint NOT NULL
);

CREATE TABLE public.issue_comment (
    id bigint NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    author_association character varying(255),
    html_url character varying(255),
    author_id bigint,
    issue_id bigint,
    body text,
    native_id bigint NOT NULL,
    provider_id bigint NOT NULL,
    CONSTRAINT ck_issue_comment_author_association CHECK (((author_association)::text = ANY ((ARRAY['COLLABORATOR'::character varying, 'CONTRIBUTOR'::character varying, 'FIRST_TIMER'::character varying, 'FIRST_TIME_CONTRIBUTOR'::character varying, 'MANNEQUIN'::character varying, 'MEMBER'::character varying, 'NONE'::character varying, 'OWNER'::character varying])::text[])))
);

ALTER TABLE public.issue_comment ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.issue_comment_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

ALTER TABLE public.issue ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.issue_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.issue_label (
    issue_id bigint NOT NULL,
    label_id bigint NOT NULL
);

CREATE TABLE public.issue_type (
    id bigint NOT NULL,
    name character varying(128) NOT NULL,
    description text,
    color character varying(20) NOT NULL,
    is_enabled boolean NOT NULL,
    organization_id bigint NOT NULL,
    last_sync_at timestamp with time zone,
    native_id character varying(128) NOT NULL,
    CONSTRAINT ck_issue_type_color CHECK (((color)::text = ANY ((ARRAY['BLUE'::character varying, 'GRAY'::character varying, 'GREEN'::character varying, 'ORANGE'::character varying, 'PINK'::character varying, 'PURPLE'::character varying, 'RED'::character varying, 'YELLOW'::character varying])::text[])))
);

ALTER TABLE public.issue_type ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.issue_type_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.issued_jwt (
    jti uuid NOT NULL,
    account_id bigint NOT NULL,
    issued_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    revoked_reason character varying(32),
    user_agent character varying(512),
    ip_inet inet,
    refresh_token_hash character varying(64),
    session_id uuid,
    predecessor_jti uuid,
    used_at timestamp with time zone,
    browser_session_id uuid,
    CONSTRAINT ck_issued_jwt_revoked_reason CHECK (((revoked_reason)::text = ANY ((ARRAY['ACCOUNT_DELETED'::character varying, 'ACCOUNT_INACTIVE'::character varying, 'ADMIN_REVOKE'::character varying, 'CODE_REUSE'::character varying, 'IMPERSONATION_EXIT'::character varying, 'LOGOUT'::character varying, 'PASSKEY_STEP_UP'::character varying, 'REFRESH_REUSE'::character varying, 'ROTATE'::character varying, 'SELF_REVOKE'::character varying, 'SIGN_OUT_EVERYWHERE'::character varying, 'SUPERSEDED'::character varying])::text[])))
);

CREATE TABLE public.item (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    kind character varying(64) NOT NULL,
    parent_id bigint,
    source_id bigint,
    path text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    removed_at timestamp with time zone,
    CONSTRAINT ck_item_kind CHECK (((kind)::text ~ '^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$'::text)),
    CONSTRAINT ck_item_parent CHECK ((parent_id IS DISTINCT FROM id)),
    CONSTRAINT ck_item_path CHECK (((path IS NULL) OR ((btrim(path) <> ''::text) AND (parent_id IS NOT NULL)))),
    CONSTRAINT ck_item_positive_source CHECK (((source_id IS NULL) OR (source_id > 0))),
    CONSTRAINT ck_item_source CHECK (((path IS NULL) <> (source_id IS NULL)))
);

CREATE TABLE public.item_event (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    item_id bigint NOT NULL,
    name character varying(128) NOT NULL,
    item_version text,
    occurred_at timestamp with time zone NOT NULL,
    found_by character varying(16) NOT NULL,
    actor_user_id bigint,
    requested_by_id bigint,
    state character varying(16) DEFAULT 'RECORDED'::character varying NOT NULL,
    reason character varying(48),
    decided_at timestamp with time zone NOT NULL,
    last_attempted_at timestamp with time zone,
    retry_at timestamp with time zone,
    pending_fence character varying(1024),
    evidence jsonb,
    evidence_expires_at timestamp(6) with time zone,
    source_key character varying(512),
    CONSTRAINT ck_item_event_evidence_shape CHECK (((evidence IS NULL) OR (jsonb_typeof(evidence) = 'object'::text))),
    CONSTRAINT ck_item_event_found_by CHECK (((found_by)::text = ANY (ARRAY[('WEBHOOK'::character varying)::text, ('SYNC'::character varying)::text, ('REQUEST'::character varying)::text, ('BACKFILL'::character varying)::text, ('SCHEDULE'::character varying)::text]))),
    CONSTRAINT ck_item_event_name CHECK (((name)::text ~ '^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$'::text)),
    CONSTRAINT ck_item_event_reason CHECK (((reason IS NULL) OR ((reason)::text = ANY ((ARRAY['GATE_WITHHELD'::character varying, 'COOLDOWN_ACTIVE'::character varying, 'REQUEST_COOLDOWN_ACTIVE'::character varying, 'REQUESTER_QUOTA_EXHAUSTED'::character varying, 'CONCURRENT_DUPLICATE'::character varying, 'COALESCED'::character varying, 'OUT_OF_REVIEW_SCOPE'::character varying, 'BOT_AUTHOR'::character varying, 'BOT_REVIEWER'::character varying, 'STALE_ROLLOUT_REVISION'::character varying, 'WORKSPACE_INACTIVE'::character varying, 'PRACTICES_DISABLED'::character varying, 'NO_ACTIVE_PRACTICE'::character varying, 'REVIEW_MODEL_UNBOUND'::character varying, 'MEMBER_AI_DECLINED'::character varying, 'PERSON_DATA_ERASED'::character varying, 'FEEDBACK_MODE_OFF'::character varying, 'SUBJECT_UNLINKED'::character varying, 'MERGE_ACTOR_UNAVAILABLE'::character varying, 'MODEL_UNAVAILABLE'::character varying, 'BUDGET_EXHAUSTED'::character varying, 'ITEM_NOT_VISIBLE'::character varying, 'VERSION_SUPERSEDED'::character varying, 'PENDING_DEADLINE_EXCEEDED'::character varying, 'ITEM_GONE'::character varying, 'LEGACY_REVIEW_UNBOUND'::character varying, 'OCCASION_EVIDENCE_UNAVAILABLE'::character varying, 'EVIDENCE_TOO_LARGE'::character varying, 'CONSENT_WITHHELD'::character varying, 'QUIET_WINDOW'::character varying, 'REVIEW_IN_PROGRESS'::character varying, 'ALREADY_CURRENT'::character varying])::text[])))),
    CONSTRAINT ck_item_event_state CHECK (((state)::text = ANY (ARRAY[('RECORDED'::character varying)::text, ('WAITING'::character varying)::text, ('STARTED'::character varying)::text, ('WITHHELD'::character varying)::text, ('EXPIRED'::character varying)::text]))),
    CONSTRAINT ck_item_event_version CHECK ((btrim(item_version) <> ''::text)),
    CONSTRAINT ck_item_event_version_or_fence CHECK (((item_version IS NOT NULL) OR (pending_fence IS NOT NULL) OR (((state)::text = 'WITHHELD'::text) AND (NOT ((reason)::text IS DISTINCT FROM 'OCCASION_EVIDENCE_UNAVAILABLE'::text)))))
);

ALTER TABLE public.item ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.item_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.jwt_signing_key (
    kid character varying(64) NOT NULL,
    algorithm character varying(16) DEFAULT 'ES256'::character varying NOT NULL,
    public_key_pem text NOT NULL,
    private_key_pem bytea NOT NULL,
    active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);

CREATE TABLE public.label (
    id bigint NOT NULL,
    color character varying(255),
    description character varying(255),
    name character varying(255),
    repository_id bigint,
    last_sync_at timestamp with time zone,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    native_id bigint NOT NULL,
    provider_id bigint NOT NULL
);

ALTER TABLE public.label ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.label_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.llm_call_permit (
    id uuid NOT NULL,
    acquired_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    band character varying(16) CONSTRAINT llm_call_permit_call_class_not_null NOT NULL,
    pool_id bigint NOT NULL,
    renewed_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    worker_id character varying(255) NOT NULL,
    workspace_id bigint,
    source_id uuid NOT NULL,
    attempt integer NOT NULL,
    state character varying(16) DEFAULT 'WAITING'::character varying NOT NULL,
    granted_at timestamp(6) with time zone,
    closed_at timestamp(6) with time zone,
    requests integer DEFAULT 0 NOT NULL,
    tokens bigint DEFAULT 0 NOT NULL,
    input_tokens bigint DEFAULT 0 NOT NULL,
    output_tokens bigint DEFAULT 0 NOT NULL,
    lapsed boolean DEFAULT false NOT NULL,
    session_rank integer,
    CONSTRAINT ck_llm_call_permit_band CHECK ((((band)::text = ANY ((ARRAY['INTERACTIVE'::character varying, 'BATCH'::character varying, 'BACKGROUND'::character varying])::text[])) AND ((workspace_id IS NOT NULL) OR ((band)::text = ANY ((ARRAY['BACKGROUND'::character varying, 'INTERACTIVE'::character varying])::text[]))))),
    CONSTRAINT ck_llm_call_permit_closed CHECK ((((state)::text = 'CLOSED'::text) = (closed_at IS NOT NULL))),
    CONSTRAINT ck_llm_call_permit_granted CHECK ((((state)::text = 'WAITING'::text) = (granted_at IS NULL))),
    CONSTRAINT ck_llm_call_permit_state CHECK (((state)::text = ANY ((ARRAY['WAITING'::character varying, 'ACTIVE'::character varying, 'CLOSED'::character varying])::text[])))
);

CREATE TABLE public.llm_call_pool (
    id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    display_name character varying(128) NOT NULL,
    max_concurrent_calls integer,
    no_call_before timestamp(6) with time zone,
    slug character varying(64) NOT NULL,
    updated_at timestamp(6) with time zone,
    requests_per_minute integer,
    tokens_per_minute bigint,
    tokens_per_call bigint,
    learned_limit integer DEFAULT 4 NOT NULL,
    limit_credit integer DEFAULT 0 NOT NULL,
    throttled_at timestamp(6) with time zone,
    dedicated boolean DEFAULT false NOT NULL,
    baseline_first_token_ms integer,
    window_first_token_ms integer,
    window_samples integer DEFAULT 0 NOT NULL,
    input_tokens_per_minute bigint,
    output_tokens_per_minute bigint
);

ALTER TABLE public.llm_call_pool ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.llm_call_pool_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.llm_connection (
    id bigint NOT NULL,
    slug character varying(64) NOT NULL,
    display_name character varying(128) NOT NULL,
    base_url character varying(2048) NOT NULL,
    api_protocol character varying(40) NOT NULL,
    auth_mode character varying(16) DEFAULT 'BEARER'::character varying NOT NULL,
    api_key text,
    enabled boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone,
    connection_platform character varying(32),
    CONSTRAINT ck_llm_connection_api_protocol CHECK (((api_protocol)::text = ANY ((ARRAY['openai-completions'::character varying, 'openai-responses'::character varying, 'anthropic-messages'::character varying])::text[]))),
    CONSTRAINT ck_llm_connection_auth_mode CHECK (((auth_mode)::text = ANY (ARRAY[('BEARER'::character varying)::text, ('API_KEY'::character varying)::text]))),
    CONSTRAINT ck_llm_connection_connection_platform CHECK (((connection_platform)::text = ANY ((ARRAY['ALIBABA_CLOUD'::character varying, 'AWS_BEDROCK'::character varying, 'AZURE'::character varying, 'CLOUDFLARE_AI_GATEWAY'::character varying, 'DEEPINFRA'::character varying, 'FIREWORKS'::character varying, 'GOOGLE_AI_STUDIO'::character varying, 'GOOGLE_VERTEX'::character varying, 'GROQ'::character varying, 'LOGOS'::character varying, 'NEBIUS'::character varying, 'OLLAMA'::character varying, 'OPENAI'::character varying, 'OPENROUTER'::character varying, 'TOGETHER_AI'::character varying, 'VERCEL_AI_GATEWAY'::character varying, 'VLLM'::character varying])::text[])))
);

ALTER TABLE public.llm_connection ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.llm_connection_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.llm_model (
    id bigint NOT NULL,
    connection_id bigint NOT NULL,
    slug character varying(64) NOT NULL,
    display_name character varying(128) NOT NULL,
    upstream_model_id character varying(256) NOT NULL,
    context_window integer,
    max_output_tokens integer,
    visibility character varying(16) DEFAULT 'GRANTED'::character varying NOT NULL,
    enabled boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone,
    reasoning_effort character varying(16),
    data_handling_note character varying(200),
    operated_by character varying(24),
    brand character varying(16),
    call_pool_id bigint NOT NULL,
    forced_tool_choice boolean,
    discovered_context_window integer,
    discovered_max_output_tokens integer,
    CONSTRAINT ck_llm_model_brand CHECK (((brand)::text = ANY ((ARRAY['ANTHROPIC'::character varying, 'COHERE'::character varying, 'DEEPSEEK'::character varying, 'GEMINI'::character varying, 'GEMMA'::character varying, 'META'::character varying, 'MISTRAL'::character varying, 'MOONSHOT'::character varying, 'OPENAI'::character varying, 'QWEN'::character varying, 'XAI'::character varying, 'Z_AI'::character varying])::text[]))),
    CONSTRAINT ck_llm_model_operated_by CHECK (((operated_by)::text = ANY (ARRAY[('OWN_ORGANISATION'::character varying)::text, ('PROVIDER'::character varying)::text]))),
    CONSTRAINT ck_llm_model_reasoning_effort CHECK (((reasoning_effort)::text = ANY ((ARRAY['HIGH'::character varying, 'LOW'::character varying, 'MAX'::character varying, 'MEDIUM'::character varying, 'MINIMAL'::character varying, 'NONE'::character varying, 'XHIGH'::character varying])::text[]))),
    CONSTRAINT ck_llm_model_visibility CHECK (((visibility)::text = ANY (ARRAY[('PUBLIC'::character varying)::text, ('GRANTED'::character varying)::text])))
);

ALTER TABLE public.llm_model ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.llm_model_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.llm_model_price (
    id bigint NOT NULL,
    model_id bigint NOT NULL,
    pricing_mode character varying(16) NOT NULL,
    per_1m_input_usd numeric(18,8),
    per_1m_output_usd numeric(18,8),
    per_1m_cache_read_usd numeric(18,8),
    per_1m_cache_write_usd numeric(18,8),
    currency character varying(3) DEFAULT 'USD'::character varying NOT NULL,
    note character varying(500),
    effective_from timestamp with time zone NOT NULL,
    effective_to timestamp with time zone,
    created_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_llm_model_price_mode CHECK (((pricing_mode)::text = ANY (ARRAY[('PRICED'::character varying)::text, ('NO_CHARGE'::character varying)::text, ('UNPRICED'::character varying)::text]))),
    CONSTRAINT ck_llm_model_price_shape CHECK (((((pricing_mode)::text = 'PRICED'::text) AND (per_1m_input_usd IS NOT NULL) AND (per_1m_input_usd >= (0)::numeric) AND (per_1m_output_usd IS NOT NULL) AND (per_1m_output_usd >= (0)::numeric) AND ((per_1m_cache_read_usd IS NULL) OR (per_1m_cache_read_usd >= (0)::numeric)) AND ((per_1m_cache_write_usd IS NULL) OR (per_1m_cache_write_usd >= (0)::numeric)) AND (GREATEST(per_1m_input_usd, per_1m_output_usd, COALESCE(per_1m_cache_read_usd, (0)::numeric), COALESCE(per_1m_cache_write_usd, (0)::numeric)) > (0)::numeric)) OR (((pricing_mode)::text = 'NO_CHARGE'::text) AND (note IS NOT NULL) AND (btrim((note)::text) <> ''::text) AND (per_1m_input_usd IS NULL) AND (per_1m_output_usd IS NULL) AND (per_1m_cache_read_usd IS NULL) AND (per_1m_cache_write_usd IS NULL)) OR (((pricing_mode)::text = 'UNPRICED'::text) AND (per_1m_input_usd IS NULL) AND (per_1m_output_usd IS NULL) AND (per_1m_cache_read_usd IS NULL) AND (per_1m_cache_write_usd IS NULL)))),
    CONSTRAINT ck_llm_model_price_window CHECK (((effective_to IS NULL) OR (effective_to > effective_from)))
);

ALTER TABLE public.llm_model_price ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.llm_model_price_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.llm_model_workspace_grant (
    model_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    granted_at timestamp with time zone NOT NULL
);

CREATE TABLE public.llm_usage_event (
    id uuid NOT NULL,
    workspace_id bigint,
    job_type character varying(40) NOT NULL,
    source_type character varying(32) NOT NULL,
    source_id uuid,
    source_attempt integer DEFAULT 0 NOT NULL,
    model character varying(128),
    input_tokens bigint DEFAULT 0 NOT NULL,
    output_tokens bigint DEFAULT 0 NOT NULL,
    cache_read_tokens bigint DEFAULT 0 NOT NULL,
    cache_write_tokens bigint DEFAULT 0 NOT NULL,
    reasoning_tokens bigint DEFAULT 0 NOT NULL,
    total_calls integer DEFAULT 1 NOT NULL,
    cost_usd numeric(18,6),
    pricing_state character varying(16) DEFAULT 'UNPRICED'::character varying NOT NULL,
    funding_source character varying(16) DEFAULT 'INSTANCE'::character varying NOT NULL,
    applied_price_id bigint,
    applied_workspace_model_id bigint,
    applied_per_1m_input_usd numeric(18,8),
    applied_per_1m_output_usd numeric(18,8),
    applied_per_1m_cache_read_usd numeric(18,8),
    applied_per_1m_cache_write_usd numeric(18,8),
    occurred_at timestamp with time zone NOT NULL,
    usage_provenance character varying(16),
    measurement_verification character varying(16) DEFAULT 'UNKNOWN'::character varying NOT NULL,
    review_id uuid,
    search_units bigint DEFAULT 0 NOT NULL,
    unreported_calls integer DEFAULT 0 NOT NULL,
    run_id uuid,
    lease_epoch integer,
    initial_pricing_state character varying(16) DEFAULT 'UNPRICED'::character varying NOT NULL,
    call_state character varying(8) DEFAULT 'ENDED'::character varying NOT NULL,
    model_kind character varying(16) NOT NULL,
    practice_id bigint,
    started_at timestamp(6) with time zone NOT NULL,
    cost_bound_usd numeric(18,6),
    call_failure jsonb,
    failed_at timestamp(6) with time zone,
    action_id uuid,
    settle_after timestamp(6) with time zone,
    applied_instance_model_id bigint,
    payer_account_id bigint,
    CONSTRAINT ck_llm_usage_event_call_failure CHECK ((((call_failure IS NULL) AND (failed_at IS NULL)) OR ((call_failure IS NOT NULL) AND (failed_at IS NOT NULL) AND (
CASE
    WHEN (jsonb_typeof(call_failure) = 'object'::text) THEN (jsonb_exists_all(call_failure, ARRAY['kind'::text, 'status'::text]) AND (((call_failure - 'kind'::text) - 'status'::text) = '{}'::jsonb) AND (jsonb_typeof((call_failure -> 'kind'::text)) = 'string'::text) AND (length((call_failure ->> 'kind'::text)) > 0) AND (((call_failure -> 'status'::text) = 'null'::jsonb) OR ((jsonb_typeof((call_failure -> 'status'::text)) = 'number'::text) AND ((call_failure ->> 'status'::text) ~ '^[1-5][0-9]{2}$'::text))))
    ELSE false
END IS TRUE)))),
    CONSTRAINT ck_llm_usage_event_call_state CHECK (((call_state)::text = ANY ((ARRAY['OPEN'::character varying, 'SETTLED'::character varying, 'ENDED'::character varying])::text[]))),
    CONSTRAINT ck_llm_usage_event_counts CHECK (((search_units >= 0) AND (unreported_calls >= 0))),
    CONSTRAINT ck_llm_usage_event_funding_source CHECK (((funding_source)::text = ANY (ARRAY[('INSTANCE'::character varying)::text, ('WORKSPACE'::character varying)::text]))),
    CONSTRAINT ck_llm_usage_event_initial_price CHECK (((initial_pricing_state)::text = ANY ((ARRAY['PRICED'::character varying, 'NO_CHARGE'::character varying, 'UNPRICED'::character varying])::text[]))),
    CONSTRAINT ck_llm_usage_event_measurement_verification CHECK (((measurement_verification)::text = ANY (ARRAY[('UNKNOWN'::character varying)::text, ('VERIFIED'::character varying)::text, ('UNVERIFIABLE'::character varying)::text]))),
    CONSTRAINT ck_llm_usage_event_model_kind CHECK (((model_kind)::text = ANY ((ARRAY['CHAT'::character varying, 'DECISION'::character varying, 'EMBEDDING'::character varying, 'RERANKING'::character varying])::text[]))),
    CONSTRAINT ck_llm_usage_event_open_call CHECK ((((call_state)::text <> 'OPEN'::text) OR (((source_type)::text = 'PROBE'::text) AND (settle_after IS NOT NULL)) OR (((source_type)::text = 'PERSONAL_CONVERSATION'::text) AND (settle_after IS NOT NULL) AND (lease_epoch IS NOT NULL) AND (payer_account_id IS NOT NULL) AND (cost_bound_usd IS NOT NULL)) OR (((source_type)::text = 'MENTOR_ATTEMPT'::text) AND (settle_after IS NOT NULL) AND (cost_bound_usd IS NOT NULL)) OR ((run_id IS NOT NULL) AND (lease_epoch IS NOT NULL)))),
    CONSTRAINT ck_llm_usage_event_payer CHECK (((payer_account_id IS NULL) OR ((source_type)::text = 'PERSONAL_CONVERSATION'::text))),
    CONSTRAINT ck_llm_usage_event_pricing_state CHECK (((pricing_state)::text = ANY (ARRAY[('PRICED'::character varying)::text, ('NO_CHARGE'::character varying)::text, ('UNPRICED'::character varying)::text]))),
    CONSTRAINT ck_llm_usage_event_scope CHECK (((((source_type)::text = 'PRODUCT_FEEDBACK_DRAFT'::text) AND (workspace_id IS NULL) AND ((run_id IS NULL) OR ((lease_epoch IS NOT NULL) AND (action_id IS NULL))) AND ((funding_source)::text = 'INSTANCE'::text) AND ((model_kind)::text = 'CHAT'::text) AND (practice_id IS NULL) AND (review_id IS NULL)) OR (((source_type)::text = 'PROBE'::text) AND (run_id IS NULL) AND (lease_epoch IS NULL) AND (action_id IS NULL) AND (source_attempt = 0) AND ((model_kind)::text = 'CHAT'::text) AND (practice_id IS NULL) AND (review_id IS NULL) AND (((workspace_id IS NULL) AND ((funding_source)::text = 'INSTANCE'::text)) OR ((workspace_id IS NOT NULL) AND ((funding_source)::text = 'WORKSPACE'::text)))) OR (((source_type)::text = 'PERSONAL_CONVERSATION'::text) AND (workspace_id IS NULL) AND (run_id IS NULL) AND (action_id IS NULL) AND ((funding_source)::text = 'INSTANCE'::text) AND ((model_kind)::text = 'CHAT'::text) AND (practice_id IS NULL) AND (review_id IS NULL)) OR (((source_type)::text = 'MENTOR_ATTEMPT'::text) AND (workspace_id IS NOT NULL) AND (run_id IS NULL) AND (action_id IS NULL) AND ((model_kind)::text = 'CHAT'::text) AND (practice_id IS NULL)) OR (((source_type)::text <> ALL ((ARRAY['PRODUCT_FEEDBACK_DRAFT'::character varying, 'PROBE'::character varying, 'PERSONAL_CONVERSATION'::character varying, 'MENTOR_ATTEMPT'::character varying])::text[])) AND (workspace_id IS NOT NULL)))),
    CONSTRAINT ck_llm_usage_event_source CHECK (((source_id IS NOT NULL) OR (((source_type)::text = 'PERSONAL_CONVERSATION'::text) AND (payer_account_id IS NULL)))),
    CONSTRAINT ck_llm_usage_event_source_attempt CHECK ((source_attempt >= 0)),
    CONSTRAINT ck_llm_usage_event_source_type CHECK (((source_type)::text = ANY ((ARRAY['REVIEW_JOB'::character varying, 'CONVERSATION_TURN'::character varying, 'PRACTICE_SCRIPT_DECISION'::character varying, 'PRACTICE_SCRIPT_EMBEDDING'::character varying, 'PRACTICE_SCRIPT_RERANKING'::character varying, 'PRODUCT_FEEDBACK_DRAFT'::character varying, 'PROBE'::character varying, 'PERSONAL_CONVERSATION'::character varying, 'MENTOR_ATTEMPT'::character varying])::text[]))),
    CONSTRAINT ck_llm_usage_event_unpriced_has_no_cost CHECK ((((pricing_state)::text = 'UNPRICED'::text) = (cost_usd IS NULL))),
    CONSTRAINT ck_llm_usage_event_usage_provenance CHECK (((usage_provenance IS NULL) OR ((usage_provenance)::text = ANY (ARRAY[('RUNNER'::character varying)::text, ('PROXY'::character varying)::text, ('MERGED'::character varying)::text, ('NONE'::character varying)::text]))))
);

CREATE TABLE public.login_provider (
    id bigint NOT NULL,
    registration_id character varying(64) NOT NULL,
    type character varying(10) NOT NULL,
    display_name character varying(255) NOT NULL,
    base_url character varying(512) NOT NULL,
    client_id character varying(512) NOT NULL,
    client_secret text NOT NULL,
    scopes character varying(512) NOT NULL,
    enabled boolean NOT NULL,
    seeded_from_env boolean NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    identifier_claim character varying(64),
    CONSTRAINT ck_login_provider_type CHECK (((type)::text = ANY ((ARRAY['FIGMA'::character varying, 'GITHUB'::character varying, 'GITLAB'::character varying, 'OIDC'::character varying, 'OUTLINE'::character varying, 'SLACK'::character varying])::text[])))
);

ALTER TABLE public.login_provider ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.login_provider_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.mcp_client_grant (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    approved_at timestamp(6) with time zone,
    client_id character varying(2048) NOT NULL,
    client_name character varying(80) NOT NULL,
    client_session_id uuid,
    code_challenge character varying(64) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    ended_at timestamp(6) with time zone,
    expires_at timestamp(6) with time zone NOT NULL,
    redirect_uri character varying(2048) NOT NULL,
    resource character varying(2048) NOT NULL,
    scopes character varying(128) NOT NULL,
    state character varying(512),
    status character varying(16) NOT NULL,
    workspace_id bigint NOT NULL,
    passkey_credential_id character varying(2048),
    passkey_verified_at timestamp(6) with time zone,
    last_used_at timestamp(6) with time zone,
    CONSTRAINT ck_mcp_client_grant_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'APPROVED'::character varying, 'EXPIRED'::character varying, 'PENDING'::character varying, 'REFUSED'::character varying, 'REVOKED'::character varying])::text[])))
);

CREATE TABLE public.membership (
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,
    role character varying(16) DEFAULT 'MEMBER'::character varying NOT NULL,
    hidden boolean DEFAULT false NOT NULL,
    review_selected boolean DEFAULT false NOT NULL,
    onboarding_seen_revision bigint,
    public_activity_seen boolean DEFAULT false NOT NULL,
    joined_at timestamp with time zone DEFAULT now() NOT NULL,
    left_at timestamp with time zone,
    role_source character varying(16) DEFAULT 'PROVIDER'::character varying NOT NULL,
    CONSTRAINT ck_membership_dates CHECK (((left_at IS NULL) OR (left_at >= joined_at))),
    CONSTRAINT ck_membership_owner_role_source CHECK ((((role)::text <> 'OWNER'::text) OR ((role_source)::text = 'PERSON'::text))),
    CONSTRAINT ck_membership_role CHECK (((role)::text = ANY (ARRAY[('OWNER'::character varying)::text, ('ADMIN'::character varying)::text, ('MEMBER'::character varying)::text]))),
    CONSTRAINT ck_membership_role_source CHECK (((role_source)::text = ANY ((ARRAY['PROVIDER'::character varying, 'PERSON'::character varying])::text[]))),
    CONSTRAINT ck_membership_seen_revision CHECK (((onboarding_seen_revision IS NULL) OR (onboarding_seen_revision >= 0)))
);

CREATE TABLE public.mentor_attempt (
    id uuid NOT NULL,
    account_id bigint,
    request_id uuid NOT NULL,
    request_version integer NOT NULL,
    work_class character varying(16) NOT NULL,
    state character varying(16) NOT NULL,
    end_reason character varying(32),
    claims integer NOT NULL,
    lease_epoch bigint NOT NULL,
    lease_token uuid,
    leased_until timestamp(6) with time zone,
    due_at timestamp(6) with time zone NOT NULL,
    deadline timestamp(6) with time zone NOT NULL,
    basis_id uuid,
    created_at timestamp(6) with time zone NOT NULL,
    ended_at timestamp(6) with time zone,
    route_payer character varying(16),
    route_workspace_id bigint,
    route_model_id bigint,
    route_connection_id bigint,
    observed_epoch bigint,
    observed_at timestamp(6) with time zone,
    observed_reader_epoch bigint,
    observed_readers text[],
    owner_kind character varying(16) DEFAULT 'PERSONAL'::character varying NOT NULL,
    team_id uuid,
    workspace_id bigint,
    route_tier character varying(16),
    route_price_id bigint,
    route_context_window_tokens integer,
    route_max_output_tokens integer,
    work_place_id bigint,
    route_model_catalog character varying(16),
    CONSTRAINT ck_mentor_attempt_end_reason CHECK (((end_reason)::text = ANY ((ARRAY['ANSWERED'::character varying, 'CONTINUED'::character varying, 'FENCED'::character varying, 'VERSION_STALE'::character varying, 'REQUEST_EXPIRED'::character varying, 'TIMED_OUT'::character varying, 'ATTEMPTS_EXHAUSTED'::character varying, 'AUTHORIZATION_CHANGED'::character varying, 'BASIS_CHANGED'::character varying, 'CONSENT_CHANGED'::character varying, 'TEMPORARY'::character varying, 'NOT_ADMITTED'::character varying, 'LIMIT_REACHED'::character varying, 'PROVIDER_REFUSED'::character varying, 'ALREADY_ANSWERED'::character varying, 'REVIEW_NOT_COMPLETED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_attempt_observation CHECK ((num_nulls(observed_epoch, observed_at, observed_reader_epoch, observed_readers) = ANY (ARRAY[0, 4]))),
    CONSTRAINT ck_mentor_attempt_owner CHECK (((account_id IS NOT NULL) OR ((owner_kind)::text = ANY ((ARRAY['TEAM'::character varying, 'WORK_PLACE'::character varying])::text[])))),
    CONSTRAINT ck_mentor_attempt_owner_kind CHECK (((owner_kind)::text = ANY ((ARRAY['PERSONAL'::character varying, 'TEAM'::character varying, 'WORK_PLACE'::character varying])::text[]))),
    CONSTRAINT ck_mentor_attempt_route_context_window CHECK ((route_context_window_tokens > 0)),
    CONSTRAINT ck_mentor_attempt_route_max_output CHECK ((route_max_output_tokens > 0)),
    CONSTRAINT ck_mentor_attempt_route_model_catalog CHECK (((route_model_catalog)::text = ANY ((ARRAY['INSTANCE'::character varying, 'WORKSPACE'::character varying])::text[]))),
    CONSTRAINT ck_mentor_attempt_route_model_catalog_set CHECK (((route_payer IS NULL) = (route_model_catalog IS NULL))),
    CONSTRAINT ck_mentor_attempt_route_payer CHECK (((route_payer)::text = ANY ((ARRAY['WORKSPACE'::character varying, 'PERSONAL_PURSE'::character varying])::text[]))),
    CONSTRAINT ck_mentor_attempt_route_personal CHECK ((((route_payer)::text IS DISTINCT FROM 'PERSONAL_PURSE'::text) OR ((route_tier IS NOT NULL) AND ((route_tier)::text <> 'UNDECLARED'::text) AND (route_price_id IS NOT NULL) AND (route_context_window_tokens IS NOT NULL) AND (route_max_output_tokens IS NOT NULL)))),
    CONSTRAINT ck_mentor_attempt_route_purse_catalog CHECK ((((route_payer)::text IS DISTINCT FROM 'PERSONAL_PURSE'::text) OR ((route_model_catalog)::text = 'INSTANCE'::text))),
    CONSTRAINT ck_mentor_attempt_route_tier CHECK (((route_tier)::text = ANY ((ARRAY['IN_HOUSE'::character varying, 'CLOUD'::character varying, 'UNDECLARED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_attempt_route_workspace CHECK (
CASE
    WHEN ((route_payer)::text = 'WORKSPACE'::text) THEN (route_workspace_id IS NOT NULL)
    ELSE (route_workspace_id IS NULL)
END),
    CONSTRAINT ck_mentor_attempt_state CHECK (((state)::text = ANY ((ARRAY['QUEUED'::character varying, 'LEASED'::character varying, 'ENDED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_attempt_team CHECK ((((owner_kind)::text = 'TEAM'::text) = (team_id IS NOT NULL))),
    CONSTRAINT ck_mentor_attempt_team_workspace CHECK ((((owner_kind)::text <> 'TEAM'::text) OR (workspace_id IS NOT NULL))),
    CONSTRAINT ck_mentor_attempt_work_class CHECK (((work_class)::text = ANY ((ARRAY['INTERACTIVE'::character varying, 'CALLBACK'::character varying, 'BACKGROUND'::character varying])::text[]))),
    CONSTRAINT ck_mentor_attempt_work_place CHECK ((((owner_kind)::text = 'WORK_PLACE'::text) = (work_place_id IS NOT NULL))),
    CONSTRAINT ck_mentor_attempt_work_place_shape CHECK ((((owner_kind)::text <> 'WORK_PLACE'::text) OR ((account_id IS NULL) AND (workspace_id IS NOT NULL))))
);

CREATE TABLE public.mentor_attempt_basis (
    attempt_id uuid NOT NULL,
    account_id bigint,
    owner_kind character varying(16) NOT NULL,
    team_id uuid,
    workspace_id bigint,
    boundary_at timestamp(6) with time zone,
    oldest_edge_at timestamp(6) with time zone,
    recorded_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_mentor_attempt_basis_not_work_place CHECK (((owner_kind)::text <> 'WORK_PLACE'::text)),
    CONSTRAINT ck_mentor_attempt_basis_owner CHECK (((account_id IS NOT NULL) OR ((owner_kind)::text = 'TEAM'::text))),
    CONSTRAINT ck_mentor_attempt_basis_owner_kind CHECK (((owner_kind)::text = ANY ((ARRAY['PERSONAL'::character varying, 'TEAM'::character varying, 'WORK_PLACE'::character varying])::text[]))),
    CONSTRAINT ck_mentor_attempt_basis_team CHECK ((((owner_kind)::text = 'TEAM'::text) = (team_id IS NOT NULL))),
    CONSTRAINT ck_mentor_attempt_basis_team_workspace CHECK ((((owner_kind)::text <> 'TEAM'::text) OR (workspace_id IS NOT NULL)))
);

CREATE TABLE public.mentor_attempt_basis_edge (
    attempt_id uuid NOT NULL,
    ordinal integer NOT NULL,
    account_id bigint,
    owner_kind character varying(16) NOT NULL,
    team_id uuid,
    workspace_id bigint,
    kind character varying(16) NOT NULL,
    ref_id character varying(64) NOT NULL,
    ref_revision character varying(64),
    ref_at timestamp(6) with time zone,
    bounded boolean NOT NULL,
    CONSTRAINT ck_mentor_attempt_basis_edge_kind CHECK (((kind)::text = ANY ((ARRAY['RESULT'::character varying, 'PROBLEM'::character varying, 'REVIEW'::character varying, 'DECISION'::character varying, 'MESSAGE'::character varying, 'SUMMARY'::character varying, 'ADVICE'::character varying, 'HANDOFF'::character varying, 'VERSION'::character varying, 'GOAL'::character varying])::text[]))),
    CONSTRAINT ck_mentor_attempt_basis_edge_not_work_place CHECK (((owner_kind)::text <> 'WORK_PLACE'::text)),
    CONSTRAINT ck_mentor_attempt_basis_edge_owner CHECK (((account_id IS NOT NULL) OR ((owner_kind)::text = 'TEAM'::text))),
    CONSTRAINT ck_mentor_attempt_basis_edge_owner_kind CHECK (((owner_kind)::text = ANY ((ARRAY['PERSONAL'::character varying, 'TEAM'::character varying, 'WORK_PLACE'::character varying])::text[]))),
    CONSTRAINT ck_mentor_attempt_basis_edge_team CHECK ((((owner_kind)::text = 'TEAM'::text) = (team_id IS NOT NULL))),
    CONSTRAINT ck_mentor_attempt_basis_edge_team_workspace CHECK ((((owner_kind)::text <> 'TEAM'::text) OR (workspace_id IS NOT NULL)))
);

CREATE TABLE public.mentor_check_in (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    request_id uuid NOT NULL,
    goal_id uuid,
    weekday character varying(9) NOT NULL,
    local_time time(6) without time zone NOT NULL,
    time_zone character varying(64) NOT NULL,
    state character varying(16) NOT NULL,
    revision bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_mentor_check_in_revision CHECK ((revision > 0)),
    CONSTRAINT ck_mentor_check_in_state CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'PAUSED'::character varying, 'STOPPED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_check_in_weekday CHECK (((weekday)::text = ANY ((ARRAY['MONDAY'::character varying, 'TUESDAY'::character varying, 'WEDNESDAY'::character varying, 'THURSDAY'::character varying, 'FRIDAY'::character varying, 'SATURDAY'::character varying, 'SUNDAY'::character varying])::text[])))
);

CREATE TABLE public.mentor_contact_settings (
    account_id bigint NOT NULL,
    initiative character varying(16),
    preferred_route character varying(16),
    paused boolean,
    revision bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_mentor_contact_settings_initiative CHECK (((initiative)::text = ANY ((ARRAY['ONLY_WHEN_AGREED'::character varying, 'SOMETIMES'::character varying, 'OFTEN'::character varying])::text[]))),
    CONSTRAINT ck_mentor_contact_settings_preferred_route CHECK (((preferred_route)::text = ANY ((ARRAY['APP'::character varying, 'SLACK_DM'::character varying])::text[]))),
    CONSTRAINT ck_mentor_contact_settings_revision CHECK ((revision > 0))
);

CREATE TABLE public.mentor_effect (
    id uuid NOT NULL,
    account_id bigint,
    owner_kind character varying(16) NOT NULL,
    team_id uuid,
    workspace_id bigint NOT NULL,
    request_id uuid,
    request_version integer,
    effect_key character varying(128) NOT NULL,
    kind character varying(32) NOT NULL,
    audience_transport character varying(16) NOT NULL,
    audience_connection_id bigint,
    audience_container_id character varying(255) NOT NULL,
    audience_thread_root character varying(255),
    transport character varying(16) NOT NULL,
    route_team_id character varying(255) NOT NULL,
    route_channel_id character varying(255) NOT NULL,
    route_outbound_parent character varying(255),
    route_source_ts character varying(64) NOT NULL,
    route_connection_id bigint NOT NULL,
    route_linked_account_id bigint NOT NULL,
    route_native_asker_id character varying(255) NOT NULL,
    route_fingerprint character varying(64) NOT NULL,
    scope_account_generation bigint NOT NULL,
    scope_reader_epoch bigint NOT NULL,
    scope_consent_epoch bigint NOT NULL,
    scope_authority character varying(16) NOT NULL,
    scope_workspace_id bigint,
    scope_workspace_generation bigint,
    scope_binding_id bigint,
    scope_binding_generation bigint,
    scope_native_actor_id character varying(255),
    basis_id uuid,
    deadline timestamp(6) with time zone NOT NULL,
    action_id uuid,
    delivery_generation bigint,
    outcome character varying(16),
    outcome_provider_ref character varying(255),
    outcome_reason character varying(64),
    settled_at timestamp(6) with time zone,
    created_at timestamp(6) with time zone NOT NULL,
    retracts_effect_id uuid,
    retract_reason character varying(16),
    CONSTRAINT ck_mentor_effect_audience_transport CHECK (((audience_transport)::text = ANY ((ARRAY['SLACK'::character varying, 'APP'::character varying])::text[]))),
    CONSTRAINT ck_mentor_effect_kind CHECK (((kind)::text = ANY ((ARRAY['RECEIPT'::character varying, 'RETENTION_NOTICE'::character varying, 'UNPROMPTED_NOTICE'::character varying, 'ANSWER'::character varying, 'CONTINUATION'::character varying, 'TERMINAL_FAILURE'::character varying, 'RETRACT'::character varying])::text[]))),
    CONSTRAINT ck_mentor_effect_not_work_place CHECK (((owner_kind)::text <> 'WORK_PLACE'::text)),
    CONSTRAINT ck_mentor_effect_outcome CHECK (((outcome)::text = ANY ((ARRAY['DELIVERED'::character varying, 'REFUSED'::character varying, 'UNCONFIRMED'::character varying, 'EXPIRED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_effect_owner_kind CHECK (((owner_kind)::text = ANY ((ARRAY['PERSONAL'::character varying, 'TEAM'::character varying, 'WORK_PLACE'::character varying])::text[]))),
    CONSTRAINT ck_mentor_effect_request CHECK (((((kind)::text = 'RETRACT'::text) OR ((request_id IS NULL) = ((kind)::text = ANY ((ARRAY['RETENTION_NOTICE'::character varying, 'UNPROMPTED_NOTICE'::character varying])::text[])))) AND ((request_version IS NULL) = (request_id IS NULL)) AND ((delivery_generation IS NULL) = (request_id IS NULL)))),
    CONSTRAINT ck_mentor_effect_retract CHECK ((((retracts_effect_id IS NOT NULL) = ((kind)::text = 'RETRACT'::text)) AND ((retract_reason IS NOT NULL) = ((kind)::text = 'RETRACT'::text)))),
    CONSTRAINT ck_mentor_effect_retract_reason CHECK (((retract_reason)::text = ANY ((ARRAY['QUESTION_DELETED'::character varying, 'ERASURE'::character varying])::text[]))),
    CONSTRAINT ck_mentor_effect_route_owner CHECK (((account_id IS NOT NULL) AND (route_linked_account_id = account_id))),
    CONSTRAINT ck_mentor_effect_scope_authority CHECK (((scope_authority)::text = ANY ((ARRAY['PERSONAL'::character varying, 'WORKSPACE'::character varying, 'SLACK'::character varying])::text[]))),
    CONSTRAINT ck_mentor_effect_settlement CHECK ((((settled_at IS NULL) = (outcome IS NULL)) AND ((outcome_provider_ref IS NOT NULL) = (NOT ((outcome)::text IS DISTINCT FROM 'DELIVERED'::text))) AND ((outcome_reason IS NOT NULL) = (NOT ((outcome)::text IS DISTINCT FROM 'REFUSED'::text))))),
    CONSTRAINT ck_mentor_effect_team CHECK ((((owner_kind)::text = 'TEAM'::text) = (team_id IS NOT NULL))),
    CONSTRAINT ck_mentor_effect_transport CHECK (((transport)::text = ANY ((ARRAY['SLACK'::character varying, 'APP'::character varying])::text[])))
);

CREATE TABLE public.mentor_event (
    id uuid NOT NULL,
    account_id bigint,
    binding_id bigint,
    native_event_id character varying(255),
    kind character varying(32) NOT NULL,
    source_id uuid,
    request_id uuid,
    disposition character varying(16) NOT NULL,
    reason character varying(32),
    source_ref character varying(64),
    occurred_at timestamp(6) with time zone NOT NULL,
    received_at timestamp(6) with time zone NOT NULL,
    workspace_id bigint,
    review_id uuid,
    job_id uuid,
    admission_digest character varying(64),
    owner_kind character varying(16) DEFAULT 'PERSONAL'::character varying NOT NULL,
    team_id uuid,
    work_place_id bigint,
    CONSTRAINT ck_mentor_event_disposition CHECK (((disposition)::text = ANY ((ARRAY['PENDING'::character varying, 'OPENED'::character varying, 'REVISED'::character varying, 'FENCED'::character varying, 'RECORDED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_event_kind CHECK (((kind)::text = ANY ((ARRAY['MESSAGE'::character varying, 'MESSAGE_EDITED'::character varying, 'MESSAGE_DELETED'::character varying, 'CONTROL_STOP'::character varying, 'REVIEW_SEALED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_event_kind_shape CHECK (((((kind)::text = 'REVIEW_SEALED'::text) AND (workspace_id IS NOT NULL) AND (review_id IS NOT NULL) AND (job_id IS NOT NULL) AND (admission_digest IS NOT NULL) AND (binding_id IS NULL) AND (native_event_id IS NULL) AND (source_id IS NULL) AND (source_ref IS NULL) AND (((disposition)::text = 'OPENED'::text) = (request_id IS NOT NULL))) OR (((kind)::text <> 'REVIEW_SEALED'::text) AND (binding_id IS NOT NULL) AND (native_event_id IS NOT NULL) AND (source_id IS NOT NULL) AND (source_ref IS NOT NULL) AND (workspace_id IS NULL) AND (review_id IS NULL) AND (job_id IS NULL) AND (admission_digest IS NULL)))),
    CONSTRAINT ck_mentor_event_owner CHECK (((account_id IS NULL) = (((owner_kind)::text = ANY ((ARRAY['TEAM'::character varying, 'WORK_PLACE'::character varying])::text[])) AND ((kind)::text = 'REVIEW_SEALED'::text)))),
    CONSTRAINT ck_mentor_event_owner_kind CHECK (((owner_kind)::text = ANY ((ARRAY['PERSONAL'::character varying, 'TEAM'::character varying, 'WORK_PLACE'::character varying])::text[]))),
    CONSTRAINT ck_mentor_event_reason CHECK (((reason)::text = ANY ((ARRAY['UNAUTHORIZED'::character varying, 'AUTHOR_MISMATCH'::character varying, 'ALREADY_OPENED'::character varying, 'NO_REQUEST'::character varying, 'STALE_REVISION'::character varying, 'SOURCE_DELETED'::character varying, 'REQUEST_SETTLED'::character varying, 'NOT_OWNER'::character varying, 'DIVERTED'::character varying, 'EVENT_MISMATCH'::character varying, 'AUTHOR_NOT_CONSENTING'::character varying, 'AUTHOR_NOT_MEMBER'::character varying, 'OWNER_REFUSED'::character varying, 'MEMBER_UNAVAILABLE'::character varying, 'TEAM_GONE'::character varying, 'TEAM_NOT_ADMITTED'::character varying, 'FEATURE_OFF'::character varying, 'EXPIRED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_event_team CHECK ((((owner_kind)::text = 'TEAM'::text) = (team_id IS NOT NULL))),
    CONSTRAINT ck_mentor_event_team_workspace CHECK ((((owner_kind)::text <> 'TEAM'::text) OR (workspace_id IS NOT NULL))),
    CONSTRAINT ck_mentor_event_work_place CHECK ((((owner_kind)::text = 'WORK_PLACE'::text) = (work_place_id IS NOT NULL))),
    CONSTRAINT ck_mentor_event_work_place_shape CHECK ((((owner_kind)::text <> 'WORK_PLACE'::text) OR (((kind)::text = 'REVIEW_SEALED'::text) AND (workspace_id IS NOT NULL))))
);

CREATE TABLE public.mentor_message (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    place_id uuid NOT NULL,
    owner_kind character varying(16) DEFAULT 'PERSONAL'::character varying NOT NULL,
    kind character varying(16) NOT NULL,
    native_id character varying(64) NOT NULL,
    request_id uuid NOT NULL,
    parent_message_id uuid,
    text text NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_mentor_message_kind CHECK (((kind)::text = ANY ((ARRAY['QUESTION'::character varying, 'ANSWER'::character varying])::text[]))),
    CONSTRAINT ck_mentor_message_owner_kind CHECK (((owner_kind)::text = 'PERSONAL'::text)),
    CONSTRAINT ck_mentor_message_parent CHECK (((parent_message_id IS NULL) OR ((kind)::text = 'QUESTION'::text)))
);

CREATE TABLE public.mentor_owner (
    account_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL
);

CREATE TABLE public.mentor_place (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    kind character varying(16) NOT NULL,
    workspace_id bigint,
    binding_id bigint,
    container_id character varying(255),
    thread_root character varying(64),
    created_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_mentor_place_coordinates CHECK (
CASE kind
    WHEN 'APP'::text THEN ((binding_id IS NULL) AND (container_id IS NULL) AND (thread_root IS NULL))
    WHEN 'SLACK_DM'::text THEN ((workspace_id IS NOT NULL) AND (binding_id IS NOT NULL) AND (container_id IS NOT NULL) AND (thread_root IS NULL))
    ELSE ((workspace_id IS NOT NULL) AND (binding_id IS NOT NULL) AND (container_id IS NOT NULL) AND (thread_root IS NOT NULL))
END),
    CONSTRAINT ck_mentor_place_kind CHECK (((kind)::text = ANY ((ARRAY['APP'::character varying, 'SLACK_DM'::character varying, 'SLACK_DM_THREAD'::character varying])::text[])))
);

CREATE TABLE public.mentor_request (
    id uuid NOT NULL,
    account_id bigint,
    source_id uuid,
    version integer NOT NULL,
    state character varying(16) NOT NULL,
    audience_transport character varying(16),
    audience_connection_id bigint,
    audience_container_id character varying(255),
    audience_thread_root character varying(255),
    scope_account_generation bigint,
    scope_reader_epoch bigint,
    scope_consent_epoch bigint,
    scope_authority character varying(16),
    scope_workspace_id bigint,
    scope_workspace_generation bigint,
    scope_binding_id bigint,
    scope_binding_generation bigint,
    scope_native_actor_id character varying(255),
    opened_at timestamp(6) with time zone NOT NULL,
    deadline timestamp(6) with time zone NOT NULL,
    admitted_revision character varying(64),
    admitted_source_ref character varying(64),
    delivery_generation bigint DEFAULT 0 NOT NULL,
    delivery_fence character varying(16),
    end_reason character varying(32),
    settled_at timestamp(6) with time zone,
    owner_kind character varying(16) DEFAULT 'PERSONAL'::character varying NOT NULL,
    team_id uuid,
    workspace_id bigint,
    kind character varying(16) DEFAULT 'MESSAGE'::character varying NOT NULL,
    event_id uuid,
    review_id uuid,
    work_outcome character varying(32),
    advice_outcome character varying(32),
    contact_outcome character varying(32),
    post_outcome character varying(32),
    work_place_id bigint,
    work_refusal character varying(32),
    CONSTRAINT ck_mentor_request_advice_outcome CHECK (((advice_outcome)::text = ANY ((ARRAY['WRITTEN'::character varying, 'SUBMITTED'::character varying, 'NOTHING_TO_SAY'::character varying, 'NO_LINKED_AUTHOR'::character varying, 'REVIEW_PARTIAL'::character varying, 'SUPERSEDED'::character varying, 'NOT_ENABLED'::character varying, 'OWNER_UNAVAILABLE'::character varying, 'OWNER_DISMISSED'::character varying, 'GATE_REFUSED'::character varying, 'TEXT_INVALID'::character varying, 'VERSION_MOVED'::character varying, 'CHECK_REFUSED'::character varying, 'HANDOFF_EXPIRED'::character varying, 'NO_CHECK_IN'::character varying, 'ANSWER_INVALID'::character varying, 'DIGEST_CONFLICT'::character varying, 'NOT_RUN'::character varying, 'TOO_LARGE'::character varying, 'OUTPUT_LIMIT'::character varying])::text[]))),
    CONSTRAINT ck_mentor_request_audience_transport CHECK (((audience_transport)::text = ANY ((ARRAY['SLACK'::character varying, 'APP'::character varying])::text[]))),
    CONSTRAINT ck_mentor_request_contact_outcome CHECK (((contact_outcome)::text = ANY ((ARRAY['WRITTEN'::character varying, 'SUBMITTED'::character varying, 'NOTHING_TO_SAY'::character varying, 'NO_LINKED_AUTHOR'::character varying, 'REVIEW_PARTIAL'::character varying, 'SUPERSEDED'::character varying, 'NOT_ENABLED'::character varying, 'OWNER_UNAVAILABLE'::character varying, 'OWNER_DISMISSED'::character varying, 'GATE_REFUSED'::character varying, 'TEXT_INVALID'::character varying, 'VERSION_MOVED'::character varying, 'CHECK_REFUSED'::character varying, 'HANDOFF_EXPIRED'::character varying, 'NO_CHECK_IN'::character varying, 'ANSWER_INVALID'::character varying, 'DIGEST_CONFLICT'::character varying, 'NOT_RUN'::character varying, 'TOO_LARGE'::character varying, 'OUTPUT_LIMIT'::character varying])::text[]))),
    CONSTRAINT ck_mentor_request_delivery_fence CHECK (((delivery_fence)::text = ANY ((ARRAY['STOPPED'::character varying, 'SOURCE_DELETED'::character varying, 'SOURCE_EDITED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_request_end_reason CHECK (((end_reason)::text = ANY ((ARRAY['STOPPED'::character varying, 'SOURCE_DELETED'::character varying, 'DEADLINE_PASSED'::character varying, 'TIMED_OUT'::character varying, 'ATTEMPTS_EXHAUSTED'::character varying, 'AUTHORIZATION_CHANGED'::character varying, 'BASIS_CHANGED'::character varying, 'CONSENT_CHANGED'::character varying, 'TEMPORARY'::character varying, 'NOT_ADMITTED'::character varying, 'OWNER_UNAVAILABLE'::character varying, 'TEAM_UNAVAILABLE'::character varying, 'DIGEST_CONFLICT'::character varying, 'REVIEWED'::character varying, 'LIMIT_REACHED'::character varying, 'PROVIDER_REFUSED'::character varying, 'ALREADY_ANSWERED'::character varying, 'REVIEW_NOT_COMPLETED'::character varying, 'TEAM_AI_NOT_PERMITTED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_request_kind CHECK (((kind)::text = ANY ((ARRAY['MESSAGE'::character varying, 'REVIEW'::character varying])::text[]))),
    CONSTRAINT ck_mentor_request_kind_shape CHECK (((((kind)::text = 'MESSAGE'::text) AND (account_id IS NOT NULL) AND (source_id IS NOT NULL) AND (audience_transport IS NOT NULL) AND (audience_container_id IS NOT NULL) AND (scope_account_generation IS NOT NULL) AND (scope_reader_epoch IS NOT NULL) AND (scope_consent_epoch IS NOT NULL) AND (scope_authority IS NOT NULL) AND (admitted_revision IS NOT NULL) AND (admitted_source_ref IS NOT NULL) AND (event_id IS NULL) AND ((review_id IS NOT NULL) = ((owner_kind)::text = 'TEAM'::text)) AND (work_outcome IS NULL) AND (advice_outcome IS NULL) AND (contact_outcome IS NULL) AND (post_outcome IS NULL)) OR (((kind)::text = 'REVIEW'::text) AND (event_id IS NOT NULL) AND (review_id IS NOT NULL) AND (workspace_id IS NOT NULL) AND (source_id IS NULL) AND (audience_transport IS NULL) AND (audience_connection_id IS NULL) AND (audience_container_id IS NULL) AND (audience_thread_root IS NULL) AND (scope_account_generation IS NULL) AND (scope_reader_epoch IS NULL) AND (scope_consent_epoch IS NULL) AND (scope_authority IS NULL) AND (scope_workspace_id IS NULL) AND (scope_workspace_generation IS NULL) AND (scope_binding_id IS NULL) AND (scope_binding_generation IS NULL) AND (scope_native_actor_id IS NULL) AND (admitted_revision IS NULL) AND (admitted_source_ref IS NULL) AND (delivery_fence IS NULL)))),
    CONSTRAINT ck_mentor_request_owner CHECK (((account_id IS NULL) = (((owner_kind)::text = ANY ((ARRAY['TEAM'::character varying, 'WORK_PLACE'::character varying])::text[])) AND ((kind)::text = 'REVIEW'::text)))),
    CONSTRAINT ck_mentor_request_owner_kind CHECK (((owner_kind)::text = ANY ((ARRAY['PERSONAL'::character varying, 'TEAM'::character varying, 'WORK_PLACE'::character varying])::text[]))),
    CONSTRAINT ck_mentor_request_post_outcome CHECK (((post_outcome)::text = ANY ((ARRAY['WRITTEN'::character varying, 'SUBMITTED'::character varying, 'NOTHING_TO_SAY'::character varying, 'NO_LINKED_AUTHOR'::character varying, 'REVIEW_PARTIAL'::character varying, 'SUPERSEDED'::character varying, 'NOT_ENABLED'::character varying, 'OWNER_UNAVAILABLE'::character varying, 'OWNER_DISMISSED'::character varying, 'GATE_REFUSED'::character varying, 'TEXT_INVALID'::character varying, 'VERSION_MOVED'::character varying, 'CHECK_REFUSED'::character varying, 'HANDOFF_EXPIRED'::character varying, 'NO_CHECK_IN'::character varying, 'ANSWER_INVALID'::character varying, 'DIGEST_CONFLICT'::character varying, 'NOT_RUN'::character varying, 'TOO_LARGE'::character varying, 'OUTPUT_LIMIT'::character varying])::text[]))),
    CONSTRAINT ck_mentor_request_state CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'RUNNING'::character varying, 'ANSWERED'::character varying, 'CONTINUED'::character varying, 'FAILED'::character varying, 'STOPPED'::character varying, 'SUPERSEDED'::character varying, 'EXPIRED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_request_team CHECK ((((owner_kind)::text = 'TEAM'::text) = (team_id IS NOT NULL))),
    CONSTRAINT ck_mentor_request_team_workspace CHECK ((((owner_kind)::text <> 'TEAM'::text) OR (workspace_id IS NOT NULL))),
    CONSTRAINT ck_mentor_request_work_outcome CHECK (((work_outcome)::text = ANY ((ARRAY['WRITTEN'::character varying, 'SUBMITTED'::character varying, 'NOTHING_TO_SAY'::character varying, 'NO_LINKED_AUTHOR'::character varying, 'REVIEW_PARTIAL'::character varying, 'SUPERSEDED'::character varying, 'NOT_ENABLED'::character varying, 'OWNER_UNAVAILABLE'::character varying, 'OWNER_DISMISSED'::character varying, 'GATE_REFUSED'::character varying, 'TEXT_INVALID'::character varying, 'VERSION_MOVED'::character varying, 'CHECK_REFUSED'::character varying, 'HANDOFF_EXPIRED'::character varying, 'NO_CHECK_IN'::character varying, 'ANSWER_INVALID'::character varying, 'DIGEST_CONFLICT'::character varying, 'NOT_RUN'::character varying, 'TOO_LARGE'::character varying, 'OUTPUT_LIMIT'::character varying])::text[]))),
    CONSTRAINT ck_mentor_request_work_place CHECK ((((owner_kind)::text = 'WORK_PLACE'::text) = (work_place_id IS NOT NULL))),
    CONSTRAINT ck_mentor_request_work_place_outcomes CHECK ((((owner_kind)::text <> 'WORK_PLACE'::text) OR ((advice_outcome IS NULL) AND (contact_outcome IS NULL) AND (post_outcome IS NULL)))),
    CONSTRAINT ck_mentor_request_work_place_shape CHECK ((((owner_kind)::text <> 'WORK_PLACE'::text) OR (((kind)::text = 'REVIEW'::text) AND (workspace_id IS NOT NULL)))),
    CONSTRAINT ck_mentor_request_work_refusal CHECK (((work_refusal)::text = ANY ((ARRAY['TOOL_NOT_BOUND'::character varying, 'PLACE_GONE'::character varying, 'NOT_JSON'::character varying, 'DRAFT_INVALID'::character varying, 'TEXT_REFUSED'::character varying, 'ADMISSION_CONFLICT'::character varying, 'COPY_UNAVAILABLE'::character varying, 'PUBLIC_HISTORY_CHANGED'::character varying, 'PUBLIC_DELIVERY_UNRESOLVED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_request_work_refusal_outcome CHECK (((work_refusal IS NULL) OR (NOT ((work_outcome)::text IS DISTINCT FROM 'CHECK_REFUSED'::text))))
);

CREATE TABLE public.mentor_source (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    binding_id bigint,
    workspace_id bigint NOT NULL,
    container_id character varying(255) NOT NULL,
    native_message_id character varying(255) NOT NULL,
    producer character varying(16) NOT NULL,
    revision character varying(64) NOT NULL,
    state character varying(16) NOT NULL,
    transport character varying(16) DEFAULT 'SLACK'::character varying NOT NULL,
    owner_kind character varying(16) DEFAULT 'PERSONAL'::character varying NOT NULL,
    team_id uuid,
    review_id uuid,
    CONSTRAINT ck_mentor_source_not_work_place CHECK (((owner_kind)::text <> 'WORK_PLACE'::text)),
    CONSTRAINT ck_mentor_source_owner_kind CHECK (((owner_kind)::text = ANY ((ARRAY['PERSONAL'::character varying, 'TEAM'::character varying, 'WORK_PLACE'::character varying])::text[]))),
    CONSTRAINT ck_mentor_source_producer CHECK (((producer)::text = ANY ((ARRAY['LEGACY'::character varying, 'MENTOR'::character varying])::text[]))),
    CONSTRAINT ck_mentor_source_review CHECK (((review_id IS NOT NULL) = ((owner_kind)::text = 'TEAM'::text))),
    CONSTRAINT ck_mentor_source_shape CHECK ((((transport)::text = 'SLACK'::text) = (binding_id IS NOT NULL))),
    CONSTRAINT ck_mentor_source_state CHECK (((state)::text = ANY ((ARRAY['LIVE'::character varying, 'DELETED'::character varying])::text[]))),
    CONSTRAINT ck_mentor_source_team CHECK ((((owner_kind)::text = 'TEAM'::text) = (team_id IS NOT NULL))),
    CONSTRAINT ck_mentor_source_team_transport CHECK ((((owner_kind)::text <> 'TEAM'::text) OR ((transport)::text = 'APP'::text))),
    CONSTRAINT ck_mentor_source_transport CHECK (((transport)::text = ANY ((ARRAY['SLACK'::character varying, 'APP'::character varying])::text[])))
);

CREATE TABLE public.mentor_team_owner (
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL
);

CREATE TABLE public.milestone (
    id bigint NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    closed_at timestamp with time zone,
    due_on timestamp with time zone,
    html_url character varying(255),
    number integer NOT NULL,
    state character varying(255),
    title character varying(255),
    creator_id bigint,
    repository_id bigint,
    description text,
    closed_issues_count integer NOT NULL,
    open_issues_count integer NOT NULL,
    last_sync_at timestamp with time zone,
    native_id bigint NOT NULL,
    provider_id bigint NOT NULL,
    CONSTRAINT ck_milestone_state CHECK (((state)::text = ANY ((ARRAY['CLOSED'::character varying, 'OPEN'::character varying])::text[])))
);

ALTER TABLE public.milestone ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.milestone_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.notification_subscription (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    enabled boolean NOT NULL,
    enabled_since timestamp(6) with time zone,
    kind character varying(32) NOT NULL,
    unsubscribe_token uuid NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_notification_subscription_kind CHECK (((kind)::text = ANY ((ARRAY['PRODUCT_FEEDBACK'::character varying, 'PRODUCT_FEEDBACK_UPDATES'::character varying, 'WORKSPACE_ALERTS'::character varying])::text[])))
);

CREATE TABLE public.oauth_state_nonce (
    nonce character varying(32) NOT NULL,
    workspace_id bigint NOT NULL,
    kind character varying(48) NOT NULL,
    issued_at timestamp with time zone NOT NULL,
    consumed_at timestamp with time zone,
    actor_account_id bigint,
    connection_id bigint NOT NULL,
    lifecycle_generation bigint NOT NULL
);

CREATE TABLE public.organization (
    id bigint NOT NULL,
    created_at timestamp(6) with time zone,
    updated_at timestamp(6) with time zone,
    avatar_url character varying(255),
    native_id bigint NOT NULL,
    html_url character varying(255),
    login character varying(255) NOT NULL,
    name character varying(255),
    last_sync_at timestamp with time zone,
    provider_id bigint NOT NULL
);

ALTER TABLE public.organization ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.organization_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.organization_membership (
    organization_id bigint NOT NULL,
    user_id bigint NOT NULL,
    role character varying(32) NOT NULL,
    CONSTRAINT ck_organization_membership_role CHECK (((role)::text = ANY ((ARRAY['ADMIN'::character varying, 'MEMBER'::character varying])::text[])))
);

CREATE TABLE public.outline_collection (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    collection_id character varying(64) NOT NULL,
    name character varying(1024),
    url_id character varying(512),
    color character varying(32),
    icon character varying(64),
    state character varying(16) NOT NULL,
    sync_status character varying(16) NOT NULL,
    documents_synced_at timestamp with time zone,
    last_sync_error character varying(2048),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    documents_upstream integer,
    exports_skipped_for_budget integer,
    description character varying(2048),
    version bigint DEFAULT 0 NOT NULL,
    readers_synced_at timestamp(6) with time zone,
    visibility_class character varying(16) DEFAULT 'UNPROVEN'::character varying NOT NULL,
    proof_reason character varying(32) DEFAULT 'AWAITING_READERS'::character varying NOT NULL,
    proof_state character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    proof_generation bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_outline_collection_proof_reason CHECK (((proof_reason)::text = ANY ((ARRAY['AWAITING_READERS'::character varying, 'PUBLIC_ON_PROVIDER'::character varying, 'READERS_LISTED'::character varying, 'RATE_LIMITED'::character varying, 'LISTING_INCOMPLETE'::character varying, 'RESOURCE_UNAVAILABLE'::character varying, 'READERS_NOT_LISTABLE'::character varying, 'CREDENTIAL_REVOKED'::character varying, 'PROVIDER_SUSPENDED'::character varying])::text[]))),
    CONSTRAINT ck_outline_collection_proof_state CHECK (((proof_state)::text = ANY ((ARRAY['PROVEN'::character varying, 'PENDING'::character varying, 'FAILED'::character varying])::text[]))),
    CONSTRAINT ck_outline_collection_readers_proof CHECK ((visibility_class, proof_state, proof_reason) IN (('UNPROVEN', 'PENDING', 'AWAITING_READERS'), ('WORKSPACE', 'PROVEN', 'PUBLIC_ON_PROVIDER'), ('RESTRICTED', 'PROVEN', 'READERS_LISTED'), ('UNPROVEN', 'PENDING', 'RATE_LIMITED'), ('RESTRICTED', 'PENDING', 'RATE_LIMITED'), ('UNPROVEN', 'PENDING', 'LISTING_INCOMPLETE'), ('RESTRICTED', 'PENDING', 'LISTING_INCOMPLETE'), ('UNPROVEN', 'FAILED', 'RESOURCE_UNAVAILABLE'), ('UNPROVEN', 'FAILED', 'READERS_NOT_LISTABLE'))),
    CONSTRAINT ck_outline_collection_state CHECK (((state)::text = ANY (ARRAY[('ENABLED'::character varying)::text, ('PAUSED'::character varying)::text]))),
    CONSTRAINT ck_outline_collection_sync_status CHECK (((sync_status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('COMPLETE'::character varying)::text]))),
    CONSTRAINT ck_outline_collection_visibility_class CHECK (((visibility_class)::text = ANY ((ARRAY['WORKSPACE'::character varying, 'RESTRICTED'::character varying, 'UNPROVEN'::character varying])::text[])))
);

ALTER TABLE public.outline_collection ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.outline_collection_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.outline_document (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    document_id character varying(64) NOT NULL,
    collection_id character varying(64) NOT NULL,
    collection_slug character varying(512),
    parent_document_id character varying(64),
    title character varying(1024),
    slug character varying(512),
    body_markdown text,
    content_hash character varying(64),
    outline_updated_at timestamp with time zone,
    deleted_at timestamp with time zone,
    last_materialized_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    created_by_subject character varying(64),
    created_by_name character varying(255),
    updated_by_subject character varying(64),
    updated_by_name character varying(255),
    outline_created_at timestamp with time zone,
    collaborator_subjects jsonb,
    body_evicted_at timestamp with time zone,
    archived_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_outline_document_collaborator_subjects_shape CHECK (((collaborator_subjects IS NULL) OR (jsonb_typeof(collaborator_subjects) = 'array'::text))),
    CONSTRAINT ck_outline_document_tombstone CHECK (((deleted_at IS NULL) OR ((body_markdown IS NULL) AND (content_hash IS NULL) AND (created_by_subject IS NULL) AND (updated_by_subject IS NULL) AND (collaborator_subjects IS NULL))))
);

ALTER TABLE public.outline_document ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.outline_document_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.passkey_challenge (
    id uuid NOT NULL,
    expires_at timestamp(6) with time zone NOT NULL,
    options_json text NOT NULL,
    purpose character varying(16) NOT NULL,
    token_id uuid NOT NULL,
    account_id bigint NOT NULL
);

CREATE TABLE public.passkey_credential (
    id character varying(2048) NOT NULL,
    record_json text NOT NULL,
    account_id bigint NOT NULL
);

CREATE TABLE public.passkey_recovery_code (
    hash character varying(64) NOT NULL,
    account_id bigint NOT NULL
);

CREATE TABLE public.person_data_external_removal (
    id uuid NOT NULL,
    action_id uuid,
    created_at timestamp(6) with time zone NOT NULL,
    enqueued_at timestamp(6) with time zone NOT NULL,
    last_code character varying(48),
    locator character varying(512) NOT NULL,
    outcome character varying(32),
    removal_id uuid NOT NULL,
    request_id uuid NOT NULL,
    resolved_at timestamp(6) with time zone,
    store character varying(64) NOT NULL,
    workspace_id bigint NOT NULL,
    CONSTRAINT ck_person_data_external_removal_last_code CHECK (((last_code)::text = ANY ((ARRAY['WAIT_BOUND'::character varying, 'ROW_GONE'::character varying])::text[]))),
    CONSTRAINT ck_person_data_external_removal_outcome CHECK (((outcome)::text = ANY ((ARRAY['DELETED'::character varying, 'ALREADY_GONE'::character varying, 'NOT_CONFIRMED_GONE'::character varying, 'NOT_DELETABLE'::character varying, 'DELETE_RETRY_EXHAUSTED'::character varying, 'NOT_CONFIGURED'::character varying])::text[])))
);

CREATE TABLE public.person_data_reply_deletion (
    id uuid NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    first_attempt_at timestamp(6) with time zone,
    last_code character varying(48),
    locator character varying(512) NOT NULL,
    outcome character varying(32),
    request_id uuid NOT NULL,
    resolved_at timestamp(6) with time zone,
    workspace_id bigint NOT NULL,
    CONSTRAINT ck_person_data_reply_deletion_outcome CHECK (((outcome)::text = ANY ((ARRAY['DELETED'::character varying, 'ALREADY_GONE'::character varying, 'NOT_CONFIRMED_GONE'::character varying, 'NOT_DELETABLE'::character varying, 'DELETE_RETRY_EXHAUSTED'::character varying, 'NOT_CONFIGURED'::character varying])::text[])))
);

CREATE TABLE public.person_data_request (
    id uuid NOT NULL,
    administrator_account_id bigint,
    completed_at timestamp(6) with time zone,
    completed_json text NOT NULL,
    counts_json text NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    expires_at timestamp(6) with time zone NOT NULL,
    failure_code character varying(48),
    scope_json text,
    selections_json text,
    state character varying(24) NOT NULL,
    version bigint NOT NULL,
    next_check_at timestamp(6) with time zone,
    waiting_for character varying(32),
    waiting_since timestamp(6) with time zone,
    delivered_at timestamp(6) with time zone,
    CONSTRAINT ck_person_data_request_state CHECK (((state)::text = ANY ((ARRAY['PREVIEW'::character varying, 'ERASING'::character varying, 'FAILED'::character varying, 'COMPLETE'::character varying, 'EXPIRED'::character varying])::text[]))),
    CONSTRAINT ck_person_data_request_waiting_for CHECK (((waiting_for)::text = ANY ((ARRAY['SLACK_REPLY_DELETION'::character varying, 'MENTOR_RETRACT'::character varying])::text[])))
);

CREATE TABLE public.person_evidence_copy (
    id uuid NOT NULL,
    job_id uuid NOT NULL,
    state character varying(24) NOT NULL,
    payload jsonb NOT NULL,
    workspace_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_person_evidence_copy_payload_shape CHECK (((payload IS NULL) OR (jsonb_typeof(payload) = 'object'::text))),
    CONSTRAINT ck_person_evidence_copy_state CHECK (((state)::text = ANY ((ARRAY['CAPTURING'::character varying, 'READY'::character varying, 'ERASED'::character varying])::text[])))
);

CREATE TABLE public.personal_goal (
    account_id bigint NOT NULL,
    goal_id uuid,
    words character varying(500),
    revision bigint NOT NULL,
    CONSTRAINT ck_personal_goal_content CHECK (((words IS NULL) OR (goal_id IS NOT NULL))),
    CONSTRAINT ck_personal_goal_revision CHECK ((revision > 0))
);

CREATE TABLE public.personal_model_assignment (
    tier character varying(16) NOT NULL,
    changed_at timestamp with time zone NOT NULL,
    llm_model_id bigint NOT NULL,
    CONSTRAINT ck_personal_model_assignment_tier CHECK (((tier)::text = ANY ((ARRAY['CLOUD'::character varying, 'IN_HOUSE'::character varying, 'UNDECLARED'::character varying])::text[]))),
    CONSTRAINT ck_personal_model_assignment_tier_declared CHECK (((tier)::text <> 'UNDECLARED'::text))
);

CREATE TABLE public.practice (
    id bigint CONSTRAINT practice_id_not_null1 NOT NULL,
    workspace_id bigint CONSTRAINT practice_workspace_id_not_null1 NOT NULL,
    slug character varying(64) CONSTRAINT practice_slug_not_null1 NOT NULL,
    kind character varying(64) NOT NULL,
    group_id bigint,
    "position" integer DEFAULT 0 NOT NULL,
    current_version_id bigint NOT NULL,
    feedback_mode character varying(16),
    catalog_slug character varying(64),
    catalog_base jsonb,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP CONSTRAINT practice_created_at_not_null1 NOT NULL,
    updated_at timestamp with time zone,
    state character varying(8) DEFAULT 'ACTIVE'::character varying NOT NULL,
    edited_in character varying(16) DEFAULT 'HEPHAESTUS'::character varying NOT NULL,
    work_copy_enabled boolean DEFAULT true NOT NULL,
    CONSTRAINT ck_practice_catalog CHECK (((catalog_slug IS NULL) = (catalog_base IS NULL))),
    CONSTRAINT ck_practice_catalog_base CHECK (((catalog_base IS NULL) OR (jsonb_typeof(catalog_base) = 'object'::text))),
    CONSTRAINT ck_practice_edited_in CHECK (((edited_in)::text = ANY ((ARRAY['HEPHAESTUS'::character varying, 'REPOSITORY'::character varying])::text[]))),
    CONSTRAINT ck_practice_feedback_mode CHECK (((feedback_mode IS NULL) OR ((feedback_mode)::text = ANY ((ARRAY['OFF'::character varying, 'ON_REQUEST'::character varying, 'APPROVE_FIRST'::character varying, 'AUTOMATIC'::character varying])::text[])))),
    CONSTRAINT ck_practice_kind CHECK (((kind)::text ~ '^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$'::text)),
    CONSTRAINT ck_practice_position CHECK (("position" >= 0)),
    CONSTRAINT ck_practice_state CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DRAFT'::character varying])::text[])))
);

CREATE TABLE public.practice_advice (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    person_account_id bigint NOT NULL,
    practice_id bigint NOT NULL,
    state character varying(16) NOT NULL,
    retire_reason character varying(24),
    retired_at timestamp(6) with time zone,
    dismissed_at timestamp(6) with time zone,
    dismissed_items bigint[],
    version bigint NOT NULL,
    latest_revision integer,
    created_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_practice_advice_dismissal CHECK (((dismissed_at IS NULL) = (dismissed_items IS NULL))),
    CONSTRAINT ck_practice_advice_retire_reason CHECK (((retire_reason)::text = ANY ((ARRAY['RESOLVED'::character varying, 'NO_LONGER_APPLIES'::character varying])::text[]))),
    CONSTRAINT ck_practice_advice_retired CHECK (((((state)::text = 'RETIRED'::text) = (retire_reason IS NOT NULL)) AND (((state)::text = 'RETIRED'::text) = (retired_at IS NOT NULL)))),
    CONSTRAINT ck_practice_advice_state CHECK (((state)::text = ANY ((ARRAY['CURRENT'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT ck_practice_advice_version CHECK (((version >= 0) AND ((latest_revision IS NULL) OR (latest_revision >= 1))))
);

CREATE TABLE public.practice_advice_receipt (
    advice_id uuid NOT NULL,
    review_id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    person_account_id bigint NOT NULL,
    kind character varying(16) NOT NULL,
    content_digest bytea NOT NULL,
    version bigint NOT NULL,
    written_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_practice_advice_receipt_digest CHECK (((octet_length(content_digest) = 32) AND (version >= 1))),
    CONSTRAINT ck_practice_advice_receipt_kind CHECK (((kind)::text = ANY ((ARRAY['REVISE'::character varying, 'RETIRE'::character varying])::text[])))
);

CREATE TABLE public.practice_advice_revision (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    person_account_id bigint NOT NULL,
    advice_id uuid NOT NULL,
    number integer NOT NULL,
    text text,
    review_id uuid NOT NULL,
    cited_count integer NOT NULL,
    source_count integer NOT NULL,
    written_at timestamp(6) with time zone NOT NULL,
    stale_at timestamp(6) with time zone,
    CONSTRAINT ck_practice_advice_revision_counts CHECK (((number >= 1) AND (cited_count >= 1) AND (source_count >= cited_count))),
    CONSTRAINT ck_practice_advice_revision_text CHECK (((text IS NOT NULL) OR (stale_at IS NOT NULL)))
);

CREATE TABLE public.practice_advice_source (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    person_account_id bigint NOT NULL,
    revision_id uuid NOT NULL,
    result_id uuid NOT NULL,
    problem_id uuid,
    cited boolean NOT NULL,
    ordinal integer NOT NULL,
    CONSTRAINT ck_practice_advice_source_ordinal CHECK ((ordinal >= 0))
);

CREATE TABLE public.practice_group (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    slug character varying(64) NOT NULL,
    name character varying(128) NOT NULL,
    description text,
    icon character varying(64),
    color character varying(32),
    "position" integer DEFAULT 0 NOT NULL,
    shown_to_people boolean DEFAULT true CONSTRAINT practice_group_shown_to_developers_not_null NOT NULL,
    feedback_mode character varying(16),
    catalog_slug character varying(64),
    catalog_base jsonb,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone,
    work_copy_enabled boolean DEFAULT true NOT NULL,
    CONSTRAINT ck_practice_group_catalog CHECK (((catalog_slug IS NULL) = (catalog_base IS NULL))),
    CONSTRAINT ck_practice_group_catalog_base CHECK (((catalog_base IS NULL) OR (jsonb_typeof(catalog_base) = 'object'::text))),
    CONSTRAINT ck_practice_group_feedback_mode CHECK (((feedback_mode IS NULL) OR ((feedback_mode)::text = ANY ((ARRAY['OFF'::character varying, 'ON_REQUEST'::character varying, 'APPROVE_FIRST'::character varying, 'AUTOMATIC'::character varying])::text[])))),
    CONSTRAINT ck_practice_group_position CHECK (("position" >= 0))
);

ALTER TABLE public.practice_group ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.practice_group_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

ALTER TABLE public.practice ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.practice_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.practice_version (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    practice_id bigint NOT NULL,
    number integer NOT NULL,
    definition jsonb NOT NULL,
    name character varying(128) GENERATED ALWAYS AS (((definition ->> 'name'::text))::character varying(128)) STORED,
    review_digest character varying(96) GENERATED ALWAYS AS (public.practice_review_digest(definition)) STORED NOT NULL,
    created_by_account_id bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    tried boolean DEFAULT false NOT NULL,
    source_commit character varying(64),
    identity_key character varying(160),
    comparability_class character varying(96),
    CONSTRAINT ck_practice_version_definition CHECK (((jsonb_typeof(definition) = 'object'::text) AND jsonb_exists(definition, 'criteria'::text))),
    CONSTRAINT ck_practice_version_digest CHECK (((review_digest)::text ~ '^v7:[0-9a-f]{64}$'::text)),
    CONSTRAINT ck_practice_version_identity CHECK ((((identity_key IS NULL) = (comparability_class IS NULL)) AND ((identity_key IS NULL) OR ((identity_key)::text ~ '^local/[0-9]+/[0-9]+$'::text) OR (((identity_key)::text !~ '^local/'::text) AND ((identity_key)::text ~ '^[a-z0-9]+(-[a-z0-9]+)*/[a-z0-9]+(-[a-z0-9]+)*$'::text))) AND ((comparability_class IS NULL) OR ((comparability_class)::text ~ '^v[0-9]+:[0-9a-f]{64}$'::text)))),
    CONSTRAINT ck_practice_version_number CHECK ((number >= 1))
);

ALTER TABLE public.practice_version ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.practice_version_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.privacy_journal (
    id bigint NOT NULL,
    recorded_at timestamp(6) with time zone DEFAULT clock_timestamp() NOT NULL,
    entry_id uuid NOT NULL,
    kind character varying(32) NOT NULL,
    refs jsonb NOT NULL,
    shipped_at timestamp(6) with time zone,
    retention_observed_at timestamp(6) with time zone,
    requires_shipping boolean DEFAULT false NOT NULL,
    erasure_request_id uuid,
    shipping_attempted_at timestamp(6) with time zone,
    CONSTRAINT ck_privacy_journal_kind CHECK (((kind)::text = ANY ((ARRAY['ACCOUNT_ERASED'::character varying, 'PERSON_ERASED'::character varying, 'WORKSPACE_PURGED'::character varying, 'CONNECTION_ERASED'::character varying, 'COLLECTION_ERASED'::character varying, 'ENTRY_DELETED'::character varying, 'SLACK_CHANNEL_ERASED'::character varying, 'SLACK_MESSAGE_CHANGED'::character varying, 'SLACK_PARTICIPANT_WITHDRAWN'::character varying, 'REPOSITORY_REMOVED'::character varying, 'SCOPE_ERASED'::character varying, 'RECORD_DELETED'::character varying, 'GROWTH_DELETED'::character varying, 'SEGMENT_ITEM_FORGOTTEN'::character varying, 'TRANSFER_REVOKED'::character varying, 'RECORD_KEPT_OUT'::character varying, 'SPACE_EXCLUDED'::character varying, 'TRANSFER_RECALLED'::character varying, 'SUPPORT_SHARE_REVOKED'::character varying, 'DRIVER_BINDING_REVOKED'::character varying, 'WORKSPACE_POLICY_NARROWED'::character varying, 'MEMBERSHIP_ENDED'::character varying, 'ACCOUNT_SUSPENDED'::character varying, 'SESSION_REVOKED'::character varying, 'CONSENT_WITHDRAWN'::character varying, 'RESEARCH_DATASET_RELEASED'::character varying, 'RESEARCH_REMOVAL_OWED'::character varying, 'RESEARCH_REMOVAL_RECORDED'::character varying, 'RESEARCH_MAPPING_ERASED'::character varying, 'EXPERIMENT_WITHDRAWN'::character varying, 'EXPERIMENT_KEY_DESTROYED'::character varying, 'TEAM_VERSION_WITHDRAWN'::character varying, 'TEAM_REMOVED'::character varying, 'TEAM_MEMBER_REMOVED'::character varying, 'SLACK_REPLIES_SETTLED'::character varying, 'TEAM_WORK_END_CHANGED'::character varying, 'CONVERSATION_DELETED'::character varying])::text[]))),
    CONSTRAINT ck_privacy_journal_refs CHECK ((jsonb_typeof(refs) = 'object'::text))
);

CREATE TABLE public.privacy_journal_backup_horizon (
    id smallint NOT NULL,
    observed_at timestamp(6) with time zone NOT NULL,
    oldest_backup_at timestamp(6) with time zone,
    CONSTRAINT ck_privacy_journal_backup_horizon_singleton CHECK ((id = 1)),
    CONSTRAINT ck_privacy_journal_backup_horizon_time CHECK ((oldest_backup_at <= observed_at))
);

ALTER TABLE public.privacy_journal ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.privacy_journal_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.privacy_journal_prune_floor (
    id smallint NOT NULL,
    pruned_before timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_privacy_journal_prune_floor_singleton CHECK ((id = 1))
);

CREATE TABLE public.problem (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    result_id uuid NOT NULL,
    "position" integer NOT NULL,
    key character varying(64),
    severity character varying(16) NOT NULL,
    summary character varying(255) NOT NULL,
    explanation text NOT NULL,
    citations jsonb NOT NULL,
    basis jsonb,
    next_step text,
    identity text,
    CONSTRAINT ck_problem_basis CHECK (((basis IS NULL) OR (jsonb_typeof(basis) = 'object'::text))),
    CONSTRAINT ck_problem_citations CHECK ((jsonb_typeof(citations) = 'array'::text)),
    CONSTRAINT ck_problem_key CHECK (((key IS NULL) OR ((key)::text ~ '^[a-z0-9][a-z0-9-]{0,63}$'::text))),
    CONSTRAINT ck_problem_position CHECK (("position" >= 0)),
    CONSTRAINT ck_problem_severity CHECK (((severity)::text = ANY (ARRAY[('CRITICAL'::character varying)::text, ('MAJOR'::character varying)::text, ('MINOR'::character varying)::text, ('TRIVIAL'::character varying)::text])))
);

CREATE TABLE public.problem_lineage (
    id uuid NOT NULL,
    prior_problem_id uuid,
    prior_result_id uuid NOT NULL,
    problem_id uuid,
    recorded_at timestamp(6) with time zone NOT NULL,
    result_id uuid NOT NULL,
    comparison character varying(16) NOT NULL,
    workspace_id bigint NOT NULL,
    CONSTRAINT ck_problem_lineage_comparison CHECK (((comparison)::text = ANY ((ARRAY['ABSENT'::character varying, 'NEW'::character varying, 'UNCHANGED'::character varying, 'UPDATED'::character varying])::text[]))),
    CONSTRAINT ck_problem_lineage_results CHECK ((result_id <> prior_result_id)),
    CONSTRAINT ck_problem_lineage_sides CHECK (((((comparison)::text = 'NEW'::text) AND (problem_id IS NOT NULL) AND (prior_problem_id IS NULL)) OR (((comparison)::text = 'ABSENT'::text) AND (problem_id IS NULL) AND (prior_problem_id IS NOT NULL)) OR (((comparison)::text = ANY ((ARRAY['UNCHANGED'::character varying, 'UPDATED'::character varying])::text[])) AND (problem_id IS NOT NULL) AND (prior_problem_id IS NOT NULL))))
);

CREATE TABLE public.product_feedback (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    workspace_id bigint,
    kind character varying(16) NOT NULL,
    message character varying(5000) NOT NULL,
    page_path character varying(500),
    created_at timestamp with time zone NOT NULL,
    submission_minute timestamp with time zone NOT NULL,
    app_version character varying(64),
    resolved_at timestamp(6) with time zone,
    resolved_by_account_id bigint,
    CONSTRAINT ck_product_feedback_kind CHECK (((kind)::text = ANY ((ARRAY['BUG'::character varying, 'FEEDBACK'::character varying, 'IDEA'::character varying])::text[])))
);

CREATE TABLE public.product_feedback_cleanup (
    id uuid NOT NULL,
    repository character varying(200) NOT NULL,
    repository_id bigint NOT NULL,
    installation_id bigint NOT NULL,
    marker uuid NOT NULL,
    issue_number bigint,
    issue_node_id character varying(100),
    public_issue boolean NOT NULL,
    since timestamp with time zone NOT NULL,
    created_at timestamp with time zone NOT NULL,
    manual_since timestamp(6) with time zone,
    manual_step character varying(16),
    notified_at timestamp(6) with time zone,
    CONSTRAINT ck_product_feedback_cleanup_manual CHECK (((manual_step IS NULL) = (manual_since IS NULL))),
    CONSTRAINT ck_product_feedback_cleanup_manual_step CHECK (((manual_step)::text = ANY ((ARRAY['EDIT_HISTORY'::character varying, 'UNFINISHED'::character varying])::text[])))
);

CREATE TABLE public.product_feedback_consent (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    allow_public boolean NOT NULL,
    mention boolean NOT NULL,
    notice_version integer NOT NULL,
    created_at timestamp with time zone NOT NULL
);

CREATE TABLE public.product_feedback_destination (
    id smallint NOT NULL,
    public_repository character varying(200),
    private_repository character varying(200),
    llm_model_id bigint,
    daily_draft_limit integer NOT NULL,
    paused boolean NOT NULL,
    notice_version integer NOT NULL,
    snapshot text,
    snapshot_at timestamp with time zone,
    updated_at timestamp with time zone NOT NULL,
    updated_by_account_id bigint
);

CREATE TABLE public.product_feedback_filing (
    feedback_id uuid NOT NULL,
    state character varying(16) NOT NULL,
    route character varying(16),
    reason character varying(32),
    allow_public boolean NOT NULL,
    mention_login character varying(39),
    consent_id uuid,
    risk_latch boolean NOT NULL,
    attempt integer NOT NULL,
    next_attempt_at timestamp with time zone NOT NULL,
    filed_after timestamp with time zone,
    prompt_input text,
    answer text,
    publish_requested_by character varying(39),
    publish_requested_at timestamp with time zone,
    promotion_repository character varying(200),
    promotion_repository_id bigint,
    promotion_installation_id bigint,
    promotion_repository_node_id character varying(100),
    page_route character varying(500),
    draft text,
    removed character varying(200),
    drafted_at timestamp with time zone,
    input_tokens bigint NOT NULL,
    output_tokens bigint NOT NULL,
    repository character varying(200),
    repository_id bigint,
    repository_node_id character varying(100),
    installation_id bigint,
    payload_hash character varying(64),
    first_attempt_at timestamp with time zone,
    issue_number bigint,
    issue_node_id character varying(100),
    issue_url character varying(300),
    issue_open boolean,
    issue_state_reason character varying(32),
    last_comment_id bigint,
    followed_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    file_disclosed boolean NOT NULL,
    predecessor_repository character varying(200),
    predecessor_repository_id bigint,
    predecessor_installation_id bigint,
    predecessor_issue_number bigint,
    predecessor_issue_node_id character varying(100),
    draft_admitted_at timestamp(6) with time zone,
    issue_title text,
    issue_text text,
    drafting_started_at timestamp(6) with time zone,
    CONSTRAINT ck_product_feedback_filing_reason CHECK (((reason)::text = ANY ((ARRAY['ABOUT_PERSON'::character varying, 'ABUSE'::character varying, 'DESTINATION_CHANGED'::character varying, 'DESTINATION_UNAVAILABLE'::character varying, 'GITHUB_REFUSED'::character varying, 'LOW_CONFIDENCE'::character varying, 'NONE'::character varying, 'NO_DRAFT'::character varying, 'OPTED_OUT'::character varying, 'REDACTION'::character varying, 'SECURITY'::character varying])::text[]))),
    CONSTRAINT ck_product_feedback_filing_route CHECK (((route)::text = ANY ((ARRAY['ADMINS'::character varying, 'PRIVATE'::character varying, 'PUBLIC'::character varying])::text[]))),
    CONSTRAINT ck_product_feedback_filing_state CHECK (((state)::text = ANY ((ARRAY['DRAFT_QUEUED'::character varying, 'DRAFTING'::character varying, 'DRAFT_WAITING'::character varying, 'ANSWERED'::character varying, 'HELD'::character varying, 'QUEUED'::character varying, 'FILING'::character varying, 'FILED'::character varying, 'SAVED'::character varying, 'STOPPED'::character varying])::text[])))
);

CREATE TABLE public.project_team (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    name character varying(100) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    removed_at timestamp(6) with time zone,
    request_key uuid
);

CREATE TABLE public.project_team_join_link (
    team_id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    token character varying(43) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    expires_at timestamp(6) with time zone DEFAULT (clock_timestamp() + '30 days'::interval) NOT NULL
);

CREATE TABLE public.project_team_member (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    account_id bigint NOT NULL,
    joined_at timestamp(6) with time zone NOT NULL
);

CREATE TABLE public.project_team_placement (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    provider_registration_id character varying(64) NOT NULL,
    identifier character varying(64) NOT NULL,
    created_at timestamp(6) with time zone DEFAULT clock_timestamp() NOT NULL,
    applied_at timestamp(6) with time zone,
    applied_account_id bigint,
    CONSTRAINT ck_project_team_placement_applied CHECK (((applied_at IS NULL) = (applied_account_id IS NULL))),
    CONSTRAINT ck_project_team_placement_identifier CHECK (((identifier)::text ~ '^[^A-Z[:space:][:cntrl:]]{1,64}$'::text))
);

CREATE TABLE public.project_team_repository (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    repository_item_id bigint NOT NULL,
    mapped_at timestamp(6) with time zone NOT NULL
);

CREATE TABLE public.provenance_signing_key (
    kid character varying(64) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    public_key bytea NOT NULL,
    private_key bytea NOT NULL
);

CREATE TABLE public.provider_credential_pause (
    connection_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    credentials_generation bigint NOT NULL,
    paused_until timestamp(6) with time zone NOT NULL
);

CREATE TABLE public.provider_event (
    id bigint NOT NULL,
    workspace_id bigint,
    provider character varying(16) NOT NULL,
    subject character varying(512) NOT NULL,
    scope_key character varying(600) NOT NULL,
    delivery_key character varying(255) NOT NULL,
    headers jsonb DEFAULT '{}'::jsonb NOT NULL,
    payload bytea NOT NULL,
    received_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    state character varying(8) NOT NULL,
    attempt integer NOT NULL,
    failures integer NOT NULL,
    lease_epoch integer NOT NULL,
    available_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    leased_until timestamp(6) with time zone,
    ended_at timestamp(6) with time zone,
    error_class character varying(255),
    replayed_at timestamp(6) with time zone,
    replayed_by bigint,
    CONSTRAINT ck_provider_event_counts CHECK (((attempt >= 0) AND (failures >= 0) AND (lease_epoch >= 0))),
    CONSTRAINT ck_provider_event_dead CHECK ((((state)::text = 'DEAD'::text) = (error_class IS NOT NULL))),
    CONSTRAINT ck_provider_event_ended CHECK ((((state)::text = ANY ((ARRAY['DONE'::character varying, 'DEAD'::character varying])::text[])) = (ended_at IS NOT NULL))),
    CONSTRAINT ck_provider_event_headers_shape CHECK (((headers IS NULL) OR (jsonb_typeof(headers) = 'object'::text))),
    CONSTRAINT ck_provider_event_leased CHECK ((((state)::text = 'LEASED'::text) = (leased_until IS NOT NULL))),
    CONSTRAINT ck_provider_event_provider CHECK (((provider)::text = ANY ((ARRAY['figma'::character varying, 'github'::character varying, 'gitlab'::character varying, 'outline'::character varying, 'slack'::character varying])::text[]))),
    CONSTRAINT ck_provider_event_state CHECK (((state)::text = ANY ((ARRAY['QUEUED'::character varying, 'LEASED'::character varying, 'DONE'::character varying, 'DEAD'::character varying])::text[])))
);

ALTER TABLE public.provider_event ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.provider_event_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.provider_event_step (
    event_id bigint NOT NULL,
    step_name character varying(200) NOT NULL,
    processed_at timestamp(6) with time zone DEFAULT now() NOT NULL
);

CREATE TABLE public.provider_resource_repair (
    id uuid NOT NULL,
    identity_hash character varying(64) NOT NULL,
    kind character varying(48) NOT NULL,
    origin character varying(2048) NOT NULL,
    resource_type character varying(32) NOT NULL,
    parent_id character varying(256) NOT NULL,
    resource_id character varying(256) NOT NULL,
    ownership_hash character varying(96),
    state character varying(32) NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    next_attempt_at timestamp with time zone NOT NULL,
    version bigint NOT NULL,
    attempt_epoch bigint NOT NULL,
    removal_attempts bigint NOT NULL,
    observed_team_id character varying(256),
    observed_bot_user_id character varying(256),
    observed_token_fingerprint character varying(64),
    CONSTRAINT ck_provider_resource_repair_kind CHECK (((kind)::text = ANY ((ARRAY['FIGMA'::character varying, 'GITHUB'::character varying, 'GITLAB'::character varying, 'OUTLINE'::character varying, 'SLACK'::character varying])::text[]))),
    CONSTRAINT ck_provider_resource_repair_resource_type CHECK (((resource_type)::text = ANY ((ARRAY['BOT_TOKEN'::character varying, 'BOT_USER'::character varying, 'GROUP_HOOK'::character varying, 'INSTALLATION'::character varying, 'OAUTH_EXCHANGE'::character varying, 'PROJECT_HOOK'::character varying, 'REGISTRATION'::character varying, 'SUBSCRIPTION'::character varying])::text[]))),
    CONSTRAINT ck_provider_resource_repair_state CHECK (((state)::text = ANY ((ARRAY['REGISTERING'::character varying, 'PENDING'::character varying, 'CHECKING'::character varying, 'DISPATCHING'::character varying, 'AWAITING_CONFIRMATION'::character varying, 'NEEDS_AUTHORIZATION'::character varying, 'CONFIRMATION_REQUIRED'::character varying])::text[])))
);

CREATE TABLE public.pull_request_closing_issue (
    pull_request_id bigint NOT NULL,
    issue_id bigint NOT NULL
);

CREATE TABLE public.pull_request_requested_reviewers (
    pull_request_id bigint NOT NULL,
    user_id bigint NOT NULL,
    review_state character varying(32),
    CONSTRAINT ck_pull_request_requested_reviewers_review_state CHECK (((review_state)::text = ANY ((ARRAY['APPROVED'::character varying, 'REQUESTED_CHANGES'::character varying, 'REVIEWED'::character varying, 'REVIEW_STARTED'::character varying, 'UNAPPROVED'::character varying, 'UNREVIEWED'::character varying])::text[])))
);

CREATE TABLE public.pull_request_requested_team (
    pull_request_id bigint NOT NULL,
    team_id bigint NOT NULL
);

CREATE TABLE public.pull_request_review (
    id bigint NOT NULL,
    commit_id character varying(255),
    html_url character varying(255),
    is_dismissed boolean NOT NULL,
    state character varying(255),
    submitted_at timestamp with time zone,
    author_id bigint,
    pull_request_id bigint,
    body text,
    created_at timestamp(6) with time zone,
    updated_at timestamp(6) with time zone,
    author_can_push_to_repository boolean,
    native_id bigint NOT NULL,
    provider_id bigint NOT NULL,
    CONSTRAINT ck_pull_request_review_state CHECK (((state)::text = ANY ((ARRAY['APPROVED'::character varying, 'CHANGES_REQUESTED'::character varying, 'COMMENTED'::character varying, 'DISMISSED'::character varying, 'PENDING'::character varying, 'UNKNOWN'::character varying])::text[])))
);

CREATE TABLE public.pull_request_review_comment (
    id bigint NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    author_association character varying(255),
    commit_id character varying(255),
    html_url character varying(255),
    line integer NOT NULL,
    original_commit_id character varying(255),
    original_line integer NOT NULL,
    original_start_line integer,
    path character varying(255),
    start_line integer,
    author_id bigint,
    pull_request_id bigint,
    review_id bigint,
    thread_id bigint NOT NULL,
    in_reply_to_id bigint,
    body text,
    diff_hunk text,
    outdated boolean,
    native_id bigint NOT NULL,
    provider_id bigint NOT NULL,
    side character varying(16),
    start_side character varying(16),
    CONSTRAINT ck_pull_request_review_comment_author_association CHECK (((author_association)::text = ANY ((ARRAY['COLLABORATOR'::character varying, 'CONTRIBUTOR'::character varying, 'FIRST_TIMER'::character varying, 'FIRST_TIME_CONTRIBUTOR'::character varying, 'MANNEQUIN'::character varying, 'MEMBER'::character varying, 'NONE'::character varying, 'OWNER'::character varying])::text[]))),
    CONSTRAINT ck_pull_request_review_comment_side CHECK (((side)::text = ANY ((ARRAY['LEFT'::character varying, 'RIGHT'::character varying, 'UNKNOWN'::character varying])::text[]))),
    CONSTRAINT ck_pull_request_review_comment_start_side CHECK (((start_side)::text = ANY ((ARRAY['LEFT'::character varying, 'RIGHT'::character varying, 'UNKNOWN'::character varying])::text[])))
);

ALTER TABLE public.pull_request_review_comment ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.pull_request_review_comment_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

ALTER TABLE public.pull_request_review ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.pull_request_review_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.pull_request_review_thread (
    id bigint NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    state character varying(20),
    pull_request_id bigint NOT NULL,
    root_comment_id bigint,
    node_id character varying(128),
    path text,
    line integer,
    start_line integer,
    side character varying(16),
    start_side character varying(16),
    outdated boolean,
    collapsed boolean,
    resolved_by_id bigint,
    native_id bigint NOT NULL,
    provider_id bigint NOT NULL,
    commit_sha character varying(64),
    original_commit_sha character varying(64),
    resolved_at timestamp(6) with time zone,
    resolution_changed_at timestamp(6) with time zone,
    CONSTRAINT ck_pull_request_review_thread_side CHECK (((side)::text = ANY ((ARRAY['LEFT'::character varying, 'RIGHT'::character varying, 'UNKNOWN'::character varying])::text[]))),
    CONSTRAINT ck_pull_request_review_thread_start_side CHECK (((start_side)::text = ANY ((ARRAY['LEFT'::character varying, 'RIGHT'::character varying, 'UNKNOWN'::character varying])::text[]))),
    CONSTRAINT ck_pull_request_review_thread_state CHECK (((state)::text = ANY ((ARRAY['RESOLVED'::character varying, 'UNRESOLVED'::character varying])::text[])))
);

ALTER TABLE public.pull_request_review_thread ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.pull_request_review_thread_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.release_activation (
    id bigint NOT NULL,
    activated_at timestamp(6) with time zone NOT NULL,
    channel character varying(16) NOT NULL,
    commit_sha character varying(40),
    deployment_uid character varying(36),
    environment character varying(64) NOT NULL,
    image character varying(512),
    revision bigint,
    version character varying(128) NOT NULL,
    CONSTRAINT ck_release_activation_channel CHECK (((channel)::text = ANY ((ARRAY['RELEASE'::character varying, 'COMMIT'::character varying, 'DEVELOPMENT'::character varying])::text[]))),
    CONSTRAINT ck_release_activation_rollout CHECK (((deployment_uid IS NULL) = (revision IS NULL)))
);

ALTER TABLE public.release_activation ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.release_activation_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.release_start (
    id bigint NOT NULL,
    channel character varying(16) NOT NULL,
    commit_sha character varying(40),
    environment character varying(64) NOT NULL,
    image character varying(512),
    started_at timestamp(6) with time zone NOT NULL,
    version character varying(128) NOT NULL,
    CONSTRAINT ck_release_start_channel CHECK (((channel)::text = ANY ((ARRAY['RELEASE'::character varying, 'COMMIT'::character varying, 'DEVELOPMENT'::character varying])::text[])))
);

ALTER TABLE public.release_start ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.release_start_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.reply_coverage (
    workspace_id bigint NOT NULL,
    source_key text NOT NULL,
    account_id bigint NOT NULL,
    request_id uuid NOT NULL,
    delivery_key text NOT NULL
);

CREATE TABLE public.repository (
    id bigint NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    default_branch character varying(255),
    description text,
    html_url character varying(512),
    is_archived boolean NOT NULL,
    is_disabled boolean NOT NULL,
    is_private boolean NOT NULL,
    name character varying(255),
    name_with_owner character varying(150),
    pushed_at timestamp with time zone,
    visibility character varying(255),
    organization_id bigint,
    last_sync_at timestamp with time zone,
    native_id bigint NOT NULL,
    provider_id bigint NOT NULL,
    metadata_observed_at timestamp with time zone,
    readers_listed_at timestamp(6) with time zone,
    readers_generation bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_repository_visibility CHECK (((visibility)::text = ANY ((ARRAY['INTERNAL'::character varying, 'PRIVATE'::character varying, 'PUBLIC'::character varying, 'UNKNOWN'::character varying])::text[])))
);

CREATE TABLE public.repository_collaborator (
    repository_id bigint NOT NULL,
    user_id bigint NOT NULL,
    permission character varying(32) NOT NULL,
    CONSTRAINT ck_repository_collaborator_permission CHECK (((permission)::text = ANY ((ARRAY['ADMIN'::character varying, 'MAINTAIN'::character varying, 'READ'::character varying, 'TRIAGE'::character varying, 'UNKNOWN'::character varying, 'WRITE'::character varying])::text[])))
);

ALTER TABLE public.repository ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.repository_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.repository_to_monitor (
    id bigint NOT NULL,
    labels_synced_at timestamp with time zone,
    milestones_synced_at timestamp with time zone,
    name_with_owner character varying(255),
    repository_synced_at timestamp with time zone,
    workspace_id bigint NOT NULL,
    backfill_last_run_at timestamp(6) with time zone,
    collaborators_synced_at timestamp(6) with time zone,
    issue_sync_cursor character varying(255),
    pull_request_sync_cursor character varying(255),
    issue_backfill_high_water_mark integer,
    issue_backfill_checkpoint integer,
    pull_request_backfill_high_water_mark integer,
    pull_request_backfill_checkpoint integer,
    issues_synced_at timestamp with time zone,
    pull_requests_synced_at timestamp with time zone,
    native_id bigint NOT NULL,
    historical_backfill_sync_error character varying(2048),
    recent_sync_error character varying(2048),
    generated_paths jsonb NOT NULL,
    unavailable_retry_at timestamp(6) with time zone,
    unavailable_since timestamp(6) with time zone,
    backfill_repair_provider_count integer,
    repository_visibility_confirmed_at timestamp(6) with time zone,
    issue_recent_cursor character varying(255),
    issue_recent_window_start timestamp(6) with time zone,
    pull_request_recent_cursor character varying(255),
    pull_request_recent_window_start timestamp(6) with time zone,
    readers_synced_at timestamp(6) with time zone,
    visibility_class character varying(16) DEFAULT 'UNPROVEN'::character varying NOT NULL,
    proof_reason character varying(32) DEFAULT 'AWAITING_READERS'::character varying NOT NULL,
    proof_state character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    proof_generation bigint DEFAULT 0 NOT NULL,
    public_observation_at timestamp with time zone,
    proof_generation_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    proof_changed_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_repository_to_monitor_generated_paths_shape CHECK (((generated_paths IS NULL) OR (jsonb_typeof(generated_paths) = 'array'::text))),
    CONSTRAINT ck_repository_to_monitor_native_id CHECK ((native_id > 0)),
    CONSTRAINT ck_repository_to_monitor_proof_reason CHECK (((proof_reason)::text = ANY ((ARRAY['AWAITING_READERS'::character varying, 'PUBLIC_ON_PROVIDER'::character varying, 'READERS_LISTED'::character varying, 'RATE_LIMITED'::character varying, 'LISTING_INCOMPLETE'::character varying, 'RESOURCE_UNAVAILABLE'::character varying, 'READERS_NOT_LISTABLE'::character varying, 'CREDENTIAL_REVOKED'::character varying, 'PROVIDER_SUSPENDED'::character varying])::text[]))),
    CONSTRAINT ck_repository_to_monitor_proof_state CHECK (((proof_state)::text = ANY ((ARRAY['PROVEN'::character varying, 'PENDING'::character varying, 'FAILED'::character varying])::text[]))),
    CONSTRAINT ck_repository_to_monitor_readers_proof CHECK ((visibility_class, proof_state, proof_reason) IN (('UNPROVEN', 'PENDING', 'AWAITING_READERS'), ('WORKSPACE', 'PROVEN', 'PUBLIC_ON_PROVIDER'), ('RESTRICTED', 'PROVEN', 'READERS_LISTED'), ('UNPROVEN', 'PENDING', 'RATE_LIMITED'), ('RESTRICTED', 'PENDING', 'RATE_LIMITED'), ('UNPROVEN', 'PENDING', 'LISTING_INCOMPLETE'), ('RESTRICTED', 'PENDING', 'LISTING_INCOMPLETE'), ('UNPROVEN', 'FAILED', 'RESOURCE_UNAVAILABLE'), ('UNPROVEN', 'FAILED', 'READERS_NOT_LISTABLE'), ('UNPROVEN', 'FAILED', 'CREDENTIAL_REVOKED'), ('UNPROVEN', 'FAILED', 'PROVIDER_SUSPENDED'))),
    CONSTRAINT ck_repository_to_monitor_visibility_class CHECK (((visibility_class)::text = ANY ((ARRAY['WORKSPACE'::character varying, 'RESTRICTED'::character varying, 'UNPROVEN'::character varying])::text[])))
);

ALTER TABLE public.repository_to_monitor ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.repository_to_monitor_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.research_disclosure (
    id uuid NOT NULL,
    closed_at timestamp(6) with time zone,
    closure character varying(16),
    content_sha256 character varying(64) NOT NULL,
    created_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    created_by_account_id bigint,
    cutoff_at timestamp(6) with time zone NOT NULL,
    feedback_count integer NOT NULL,
    feedback_excluded_count integer NOT NULL,
    notice_version character varying(32) NOT NULL,
    participant_count integer NOT NULL,
    problem_count integer NOT NULL,
    purpose character varying(40) NOT NULL,
    research_organization character varying(255) NOT NULL,
    result_count integer NOT NULL,
    schema_name character varying(64) NOT NULL,
    schema_version integer NOT NULL,
    use_until timestamp(6) with time zone NOT NULL,
    window_from timestamp(6) with time zone NOT NULL,
    window_to timestamp(6) with time zone NOT NULL,
    workspace_id bigint NOT NULL,
    CONSTRAINT ck_research_disclosure_closure CHECK ((((closed_at IS NULL) = (closure IS NULL)) AND ((closure IS NULL) OR ((closure)::text = ANY (ARRAY[('DESTROYED'::character varying)::text, ('ANONYMIZED'::character varying)::text]))))),
    CONSTRAINT ck_research_disclosure_counts CHECK (((participant_count >= 0) AND (result_count >= 0) AND (problem_count >= 0) AND (feedback_count >= 0) AND (feedback_excluded_count >= 0))),
    CONSTRAINT ck_research_disclosure_hash CHECK (((content_sha256)::text ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT ck_research_disclosure_purpose CHECK (((purpose)::text = 'RESEARCH_PARTICIPATION'::text)),
    CONSTRAINT ck_research_disclosure_schema CHECK ((((schema_name)::text = 'hephaestus.research-dataset'::text) AND (schema_version > 0))),
    CONSTRAINT ck_research_disclosure_use CHECK ((use_until > created_at)),
    CONSTRAINT ck_research_disclosure_window CHECK (((window_from < window_to) AND (window_to <= (cutoff_at + '1 day'::interval))))
);

CREATE TABLE public.research_disclosure_subject (
    id uuid NOT NULL,
    account_id bigint,
    disclosure_id uuid NOT NULL,
    grant_decision_id bigint,
    participant_key character varying(32) NOT NULL,
    removal_reason character varying(24),
    removal_required_at timestamp(6) with time zone,
    removed_at timestamp(6) with time zone,
    workspace_id bigint NOT NULL,
    CONSTRAINT ck_research_disclosure_subject_grant CHECK (((grant_decision_id IS NOT NULL) OR (removed_at IS NOT NULL))),
    CONSTRAINT ck_research_disclosure_subject_key CHECK (((participant_key)::text ~ '^p_[a-z2-7]{26}$'::text)),
    CONSTRAINT ck_research_disclosure_subject_link CHECK (((account_id IS NOT NULL) OR (removal_reason IS NOT NULL))),
    CONSTRAINT ck_research_disclosure_subject_pruned CHECK (((removed_at IS NULL) OR ((account_id IS NULL) AND (grant_decision_id IS NULL)))),
    CONSTRAINT ck_research_disclosure_subject_reason CHECK ((((removal_required_at IS NULL) = (removal_reason IS NULL)) AND ((removal_reason IS NULL) OR ((removal_reason)::text = ANY (ARRAY[('CONSENT_WITHDRAWN'::character varying)::text, ('CONSENT_SUPERSEDED'::character varying)::text, ('QUESTION_CHANGED'::character varying)::text, ('ACCOUNT_ERASED'::character varying)::text]))))),
    CONSTRAINT ck_research_disclosure_subject_removed CHECK (((removed_at IS NULL) OR (removal_required_at IS NOT NULL)))
);

CREATE TABLE public.resource_reader (
    id bigint NOT NULL,
    provider_id bigint NOT NULL,
    reader_native_id bigint NOT NULL,
    repository_to_monitor_id bigint NOT NULL,
    workspace_id bigint NOT NULL
);

ALTER TABLE public.resource_reader ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.resource_reader_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.restore_barrier (
    id smallint NOT NULL,
    held_since timestamp with time zone,
    lifted_at timestamp with time zone,
    lift_counts jsonb,
    CONSTRAINT ck_restore_barrier_counts CHECK ((((lift_counts IS NULL) OR (jsonb_typeof(lift_counts) = 'object'::text)) AND ((lifted_at IS NULL) OR (lift_counts IS NOT NULL)))),
    CONSTRAINT ck_restore_barrier_lift CHECK (((lifted_at IS NULL) OR (held_since IS NOT NULL))),
    CONSTRAINT ck_restore_barrier_one CHECK ((id = 1))
);

CREATE TABLE public.restore_target_read (
    workspace_id bigint NOT NULL,
    provider_target text NOT NULL,
    barrier_held_since timestamp with time zone NOT NULL,
    read_at timestamp with time zone NOT NULL
);

CREATE TABLE public.result (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    practice_id bigint NOT NULL,
    practice_version_id bigint,
    item_id bigint NOT NULL,
    item_version text,
    person_account_id bigint,
    outcome character varying(24) NOT NULL,
    severity character varying(16),
    summary character varying(255),
    explanation text,
    evidence jsonb,
    example jsonb,
    coverage jsonb,
    evidence_version smallint DEFAULT 1 NOT NULL,
    recorded_at timestamp with time zone NOT NULL,
    ended_at timestamp with time zone,
    end_reason character varying(24),
    source_kinds text[],
    lineage_setup_id uuid,
    CONSTRAINT ck_result_bound_version CHECK (((evidence_version = 0) OR ((practice_version_id IS NOT NULL) AND (item_version IS NOT NULL)))),
    CONSTRAINT ck_result_coverage CHECK (((evidence_version = 0) OR ((outcome)::text <> 'MET'::text) OR (coverage IS NOT NULL))),
    CONSTRAINT ck_result_coverage_type CHECK (((coverage IS NULL) OR (jsonb_typeof(coverage) = 'object'::text))),
    CONSTRAINT ck_result_dates CHECK (((ended_at IS NULL) OR (ended_at >= recorded_at))),
    CONSTRAINT ck_result_end CHECK (((ended_at IS NULL) = (end_reason IS NULL))),
    CONSTRAINT ck_result_end_reason CHECK (((end_reason IS NULL) OR ((end_reason)::text = ANY ((ARRAY['REPLACED'::character varying, 'OUTRANKED'::character varying, 'WORK_CHANGED'::character varying, 'REPAIRED'::character varying, 'REMOVED'::character varying, 'SETUP_REMOVED'::character varying])::text[])))),
    CONSTRAINT ck_result_evidence_type CHECK (((evidence IS NULL) OR (jsonb_typeof(evidence) = 'object'::text))),
    CONSTRAINT ck_result_evidence_version CHECK ((evidence_version = ANY (ARRAY[0, 1]))),
    CONSTRAINT ck_result_example CHECK (((example IS NULL) OR (((outcome)::text = ANY (ARRAY[('MET'::character varying)::text, ('NOT_MET'::character varying)::text])) AND (jsonb_typeof(example) = 'object'::text)))),
    CONSTRAINT ck_result_inapplicability CHECK (((evidence_version = 0) OR (COALESCE((jsonb_typeof((evidence -> 'inapplicability'::text)) = 'object'::text), false) = ((outcome)::text = 'DOES_NOT_APPLY'::text)))),
    CONSTRAINT ck_result_open_questions CHECK (((evidence_version = 0) OR
CASE
    WHEN ((outcome)::text = 'COULD_NOT_DETERMINE'::text) THEN
    CASE
        WHEN (jsonb_typeof((evidence -> 'openQuestions'::text)) = 'array'::text) THEN (jsonb_array_length((evidence -> 'openQuestions'::text)) > 0)
        ELSE false
    END
    WHEN ((outcome)::text = 'NOT_MET'::text) THEN true
    ELSE
    CASE
        WHEN (jsonb_typeof((evidence -> 'openQuestions'::text)) = 'array'::text) THEN (jsonb_array_length((evidence -> 'openQuestions'::text)) = 0)
        ELSE true
    END
END)),
    CONSTRAINT ck_result_outcome CHECK (((outcome)::text = ANY (ARRAY[('MET'::character varying)::text, ('NOT_MET'::character varying)::text, ('DOES_NOT_APPLY'::character varying)::text, ('COULD_NOT_DETERMINE'::character varying)::text]))),
    CONSTRAINT ck_result_question_type CHECK (((evidence_version = 0) OR (NOT jsonb_exists(evidence, 'openQuestions'::text)) OR (jsonb_typeof((evidence -> 'openQuestions'::text)) = 'array'::text))),
    CONSTRAINT ck_result_severity CHECK (((severity IS NULL) OR ((severity)::text = ANY (ARRAY[('CRITICAL'::character varying)::text, ('MAJOR'::character varying)::text, ('MINOR'::character varying)::text, ('TRIVIAL'::character varying)::text])))),
    CONSTRAINT ck_result_summary CHECK ((((outcome)::text = 'MET'::text) OR ((summary IS NOT NULL) AND (btrim((summary)::text) <> ''::text))))
);

CREATE TABLE public.result_mark (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    result_id uuid NOT NULL,
    kind character varying(16) DEFAULT 'INCORRECT'::character varying NOT NULL,
    reason character varying(500) NOT NULL,
    created_by_id bigint,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    removed_by_id bigint,
    removed_at timestamp with time zone,
    removal_reason character varying(500),
    CONSTRAINT ck_result_mark_dates CHECK (((removed_at IS NULL) OR (removed_at >= created_at))),
    CONSTRAINT ck_result_mark_kind CHECK (((kind)::text = ANY (ARRAY[('INCORRECT'::character varying)::text, ('ACCEPTED'::character varying)::text]))),
    CONSTRAINT ck_result_mark_reason CHECK ((btrim((reason)::text) <> ''::text)),
    CONSTRAINT ck_result_mark_removed CHECK ((((removed_at IS NULL) = (removal_reason IS NULL)) AND ((removal_reason IS NULL) OR (btrim((removal_reason)::text) <> ''::text))))
);

CREATE TABLE public.review (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    item_id bigint NOT NULL,
    kind character varying(8) DEFAULT 'ITEM'::character varying NOT NULL,
    item_version text,
    base_version text,
    origin character varying(16) NOT NULL,
    event_id uuid,
    batch_id uuid,
    requested_by_id bigint,
    status character varying(16) DEFAULT 'QUEUED'::character varying NOT NULL,
    stop_reason character varying(48),
    budget_usd numeric(18,6),
    rollout_revision bigint DEFAULT 0 NOT NULL,
    ordered_at timestamp with time zone NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    admitted_at timestamp with time zone,
    completed_at timestamp with time zone,
    public_review_at timestamp with time zone,
    report jsonb,
    inventory_receipt jsonb,
    request_key uuid,
    request_digest character varying(64),
    checks jsonb DEFAULT '{}'::jsonb NOT NULL,
    cancel_requested boolean DEFAULT false NOT NULL,
    setup_id uuid,
    version_kind character varying(24),
    audience character varying(16),
    audience_team_id uuid,
    feedback_producer character varying(16) DEFAULT 'LEGACY'::character varying,
    sealed_at timestamp(6) with time zone,
    lineage_setup_id uuid,
    CONSTRAINT ck_review_audience CHECK (((audience)::text = ANY ((ARRAY['OPERATIONAL'::character varying, 'TEAM'::character varying, 'PERSONAL'::character varying])::text[]))),
    CONSTRAINT ck_review_audience_required CHECK (((audience IS NOT NULL) AND (version_kind IS NOT NULL))),
    CONSTRAINT ck_review_audience_team CHECK (((audience_team_id IS NULL) = ((audience)::text IS DISTINCT FROM 'TEAM'::text))),
    CONSTRAINT ck_review_budget CHECK ((((budget_usd IS NULL) OR ((budget_usd >= 0.0001) AND (budget_usd <= (100000)::numeric) AND (round(budget_usd, 4) = budget_usd))) AND (((kind)::text <> 'SCAN'::text) OR (budget_usd IS NOT NULL)))),
    CONSTRAINT ck_review_checks CHECK ((jsonb_typeof(checks) = 'object'::text)),
    CONSTRAINT ck_review_completed CHECK ((((status)::text = ANY (ARRAY[('COMPLETE'::character varying)::text, ('PARTIAL'::character varying)::text, ('FAILED'::character varying)::text, ('CANCELLED'::character varying)::text])) = (completed_at IS NOT NULL))),
    CONSTRAINT ck_review_feedback_producer CHECK (((feedback_producer IS NULL) OR ((feedback_producer)::text = ANY ((ARRAY['LEGACY'::character varying, 'MENTOR'::character varying, 'WORK_PLACE'::character varying, 'TEAM'::character varying, 'OBSERVATIONS'::character varying])::text[])))),
    CONSTRAINT ck_review_inventory CHECK (((inventory_receipt IS NULL) OR (((kind)::text = 'SCAN'::text) AND (jsonb_typeof(inventory_receipt) = 'object'::text)))),
    CONSTRAINT ck_review_kind CHECK (((kind)::text = ANY (ARRAY[('ITEM'::character varying)::text, ('SCAN'::character varying)::text]))),
    CONSTRAINT ck_review_origin CHECK (((origin)::text = ANY ((ARRAY['EVENT'::character varying, 'REQUEST'::character varying, 'BACKFILL'::character varying, 'SCHEDULE'::character varying, 'TRIAL'::character varying])::text[]))),
    CONSTRAINT ck_review_origin_links CHECK ((((event_id IS NULL) OR ((origin)::text = 'EVENT'::text)) AND ((batch_id IS NULL) OR ((origin)::text = ANY ((ARRAY['BACKFILL'::character varying, 'SCHEDULE'::character varying])::text[]))) AND ((requested_by_id IS NULL) OR ((origin)::text = ANY ((ARRAY['REQUEST'::character varying, 'TRIAL'::character varying])::text[]))))),
    CONSTRAINT ck_review_reason CHECK ((((status)::text = ANY (ARRAY[('PARTIAL'::character varying)::text, ('FAILED'::character varying)::text, ('CANCELLED'::character varying)::text])) = (stop_reason IS NOT NULL))),
    CONSTRAINT ck_review_report CHECK (((report IS NULL) OR ((((kind)::text = 'SCAN'::text) OR ((origin)::text = 'TRIAL'::text)) AND (jsonb_typeof(report) = 'object'::text)))),
    CONSTRAINT ck_review_request_digest CHECK (((request_digest IS NULL) OR ((request_digest)::text ~ '^[0-9a-f]{64}$'::text))),
    CONSTRAINT ck_review_request_pair CHECK (((request_key IS NULL) = (request_digest IS NULL))),
    CONSTRAINT ck_review_status CHECK (((status)::text = ANY (ARRAY[('QUEUED'::character varying)::text, ('RUNNING'::character varying)::text, ('COMPLETE'::character varying)::text, ('PARTIAL'::character varying)::text, ('FAILED'::character varying)::text, ('CANCELLED'::character varying)::text]))),
    CONSTRAINT ck_review_stop_reason CHECK (((stop_reason IS NULL) OR ((stop_reason)::text = ANY ((ARRAY['TIMED_OUT'::character varying, 'EXECUTION_FAILED'::character varying, 'PREPARATION_FAILED'::character varying, 'PROCESSING_FAILED'::character varying, 'PERSON_DATA_ERASED'::character varying, 'STALE_ROLLOUT_REVISION'::character varying, 'CANCELLED_BY_ADMIN'::character varying, 'REPLACED'::character varying, 'LEGACY_FAILURE'::character varying, 'EXECUTION_INCOMPLETE'::character varying, 'RESULT_WITHHELD'::character varying, 'READINESS_REFUSED'::character varying, 'SUSPECT_LISTING'::character varying, 'BUDGET'::character varying, 'USAGE_UNVERIFIABLE'::character varying, 'DEADLINE'::character varying, 'CANCELLED'::character varying, 'ENUMERATION_FAILED'::character varying, 'ENUMERATION_LIMIT'::character varying, 'NO_SCAN_PRACTICES'::character varying, 'MODEL_CHANGED'::character varying, 'MODEL_UNAVAILABLE'::character varying, 'ERROR'::character varying, 'LEGACY_SCOPE_UNKNOWN'::character varying, 'CONTRACT_CHANGED'::character varying, 'NO_SANDBOX_ROOM'::character varying, 'COMPOSITION_UNCONFIRMED'::character varying, 'PROVIDER_UNAVAILABLE'::character varying, 'EVIDENCE_TOO_LARGE'::character varying, 'SOURCES_MOVED'::character varying, 'NOT_RUN'::character varying, 'AUTHORITY_CHANGED'::character varying, 'TEAM_AI_NOT_PERMITTED'::character varying, 'PERSON_ATTRIBUTION_UNKNOWN'::character varying])::text[])))),
    CONSTRAINT ck_review_trial_kind CHECK ((((origin)::text <> 'TRIAL'::text) OR ((kind)::text = 'ITEM'::text))),
    CONSTRAINT ck_review_version_kind CHECK (((version_kind)::text = ANY ((ARRAY['REPOSITORY_COMMIT'::character varying, 'SUBMITTED_VERSION'::character varying, 'ITEM_REVISION'::character varying])::text[]))),
    CONSTRAINT ck_review_version_kind_scan CHECK (((version_kind IS NULL) OR (((kind)::text = 'SCAN'::text) = ((version_kind)::text = 'REPOSITORY_COMMIT'::text))))
);

CREATE TABLE public.review_attempt_input (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    job_id uuid NOT NULL,
    attempt integer NOT NULL,
    run_id uuid NOT NULL,
    path character varying(1024) NOT NULL,
    sha256 character varying(64) NOT NULL,
    permissions character varying(9) NOT NULL,
    content bytea NOT NULL,
    created_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_review_attempt_input_shape CHECK (((attempt >= 0) AND (length((path)::text) > 0) AND ((sha256)::text ~ '^[0-9a-f]{64}$'::text)))
);

CREATE TABLE public.review_batch (
    id uuid NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    workspace_id bigint NOT NULL,
    kind character varying(64) NOT NULL,
    origin character varying(16) DEFAULT 'BACKFILL'::character varying NOT NULL,
    schedule_id uuid,
    from_at timestamp with time zone,
    to_at timestamp with time zone,
    status character varying(24) DEFAULT 'AWAITING_CONFIRMATION'::character varying NOT NULL,
    pause_reason character varying(32),
    budget_usd numeric(18,6),
    estimated_items integer DEFAULT 0 NOT NULL,
    estimated_cost_usd numeric(12,4),
    cursor_item_id bigint,
    submitted_count integer DEFAULT 0 NOT NULL,
    skipped_count integer DEFAULT 0 NOT NULL,
    failed_count integer DEFAULT 0 NOT NULL,
    requested_by_account_id bigint,
    confirmed_by_account_id bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    started_at timestamp with time zone,
    finished_at timestamp with time zone,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_review_batch_budget CHECK (((((kind)::text = 'scm.repository'::text) AND (budget_usd IS NOT NULL) AND ((budget_usd >= 0.0001) AND (budget_usd <= (100000)::numeric)) AND (round(budget_usd, 4) = budget_usd)) OR (((kind)::text <> 'scm.repository'::text) AND (budget_usd IS NULL)))),
    CONSTRAINT ck_review_batch_cost CHECK (((estimated_cost_usd IS NULL) OR (estimated_cost_usd >= (0)::numeric))),
    CONSTRAINT ck_review_batch_counts CHECK (((estimated_items >= 0) AND (submitted_count >= 0) AND (skipped_count >= 0) AND (failed_count >= 0))),
    CONSTRAINT ck_review_batch_kind CHECK (((kind)::text ~ '^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$'::text)),
    CONSTRAINT ck_review_batch_origin CHECK (((origin)::text = ANY (ARRAY[('BACKFILL'::character varying)::text, ('SCHEDULE'::character varying)::text]))),
    CONSTRAINT ck_review_batch_origin_link CHECK (((schedule_id IS NULL) OR ((origin)::text = 'SCHEDULE'::text))),
    CONSTRAINT ck_review_batch_pause CHECK ((((status)::text = 'PAUSED'::text) = (pause_reason IS NOT NULL))),
    CONSTRAINT ck_review_batch_pause_reason CHECK (((pause_reason IS NULL) OR ((pause_reason)::text = ANY (ARRAY[('BUDGET_EXHAUSTED'::character varying)::text, ('REVIEW_MODEL_UNBOUND'::character varying)::text, ('WORKSPACE_UNAVAILABLE'::character varying)::text, ('PAUSED_BY_ADMIN'::character varying)::text])))),
    CONSTRAINT ck_review_batch_status CHECK (((status)::text = ANY ((ARRAY['AWAITING_CONFIRMATION'::character varying, 'RUNNING'::character varying, 'PAUSED'::character varying, 'COMPLETED'::character varying, 'CANCELLED'::character varying, 'BUDGET_EXHAUSTED'::character varying])::text[]))),
    CONSTRAINT ck_review_batch_version CHECK ((version >= 0)),
    CONSTRAINT ck_review_batch_window CHECK (((((kind)::text = 'scm.repository'::text) AND (from_at IS NULL) AND (to_at IS NULL)) OR (((kind)::text <> 'scm.repository'::text) AND (from_at IS NOT NULL) AND (to_at IS NOT NULL) AND (from_at < to_at))))
);

CREATE TABLE public.review_batch_target (
    batch_id uuid NOT NULL,
    item_id bigint NOT NULL,
    workspace_id bigint NOT NULL
);

CREATE TABLE public.review_composition_basis (
    job_id uuid CONSTRAINT review_composition_basis_job_id_not_null1 NOT NULL,
    workspace_id bigint CONSTRAINT review_composition_basis_workspace_id_not_null1 NOT NULL,
    admission_attempt integer CONSTRAINT review_composition_basis_admission_attempt_not_null1 NOT NULL,
    admission_digest character varying(64),
    basis_digest character varying(64) CONSTRAINT review_composition_basis_basis_digest_not_null1 NOT NULL,
    basis_version integer CONSTRAINT review_composition_basis_basis_version_not_null1 NOT NULL,
    copy_id uuid CONSTRAINT review_composition_basis_copy_id_not_null1 NOT NULL,
    expires_at timestamp with time zone CONSTRAINT review_composition_basis_expires_at_not_null1 NOT NULL,
    payload jsonb CONSTRAINT review_composition_basis_payload_not_null1 NOT NULL,
    copies jsonb NOT NULL,
    tools jsonb NOT NULL,
    CONSTRAINT ck_review_composition_basis_copies CHECK ((jsonb_typeof(copies) = 'array'::text)),
    CONSTRAINT ck_review_composition_basis_shape CHECK (((admission_attempt >= 0) AND (basis_version > 0) AND (jsonb_typeof(payload) = 'object'::text))),
    CONSTRAINT ck_review_composition_basis_tools CHECK ((jsonb_typeof(tools) = 'array'::text))
);

CREATE TABLE public.review_item (
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    practice_id bigint NOT NULL,
    item_id bigint NOT NULL,
    item_version text,
    state character varying(16) DEFAULT 'LISTED'::character varying NOT NULL,
    result_id uuid,
    job_id uuid,
    attempted_at timestamp with time zone,
    reason character varying(128),
    detail jsonb,
    staged_attempt integer,
    staged_payload jsonb,
    CONSTRAINT ck_review_item_detail CHECK (((detail IS NULL) OR ((jsonb_typeof(detail) = 'object'::text) AND (octet_length((detail)::text) <= 8192)))),
    CONSTRAINT ck_review_item_reason CHECK (((((state)::text = 'WITHHELD'::text) = (reason IS NOT NULL)) AND ((reason IS NULL) OR (btrim((reason)::text) <> ''::text)))),
    CONSTRAINT ck_review_item_result CHECK ((((state)::text = ANY (ARRAY[('JUDGED'::character varying)::text, ('REUSED'::character varying)::text])) = (result_id IS NOT NULL))),
    CONSTRAINT ck_review_item_staged_payload_shape CHECK (((staged_payload IS NULL) OR (jsonb_typeof(staged_payload) = 'object'::text))),
    CONSTRAINT ck_review_item_state CHECK (((state)::text = ANY ((ARRAY['LISTED'::character varying, 'STAGED'::character varying, 'JUDGED'::character varying, 'REUSED'::character varying, 'WITHHELD'::character varying, 'TRIED'::character varying])::text[]))),
    CONSTRAINT ck_review_item_version CHECK (((item_version IS NULL) OR ((btrim(item_version) <> ''::text) AND (length(item_version) <= 1024))))
);

CREATE TABLE public.review_item_copied_identity (
    id bigint NOT NULL,
    item_id bigint NOT NULL,
    practice_id bigint NOT NULL,
    provider_origin character varying(1024) NOT NULL,
    provider_type character varying(16) NOT NULL,
    review_id uuid NOT NULL,
    subject character varying(255) NOT NULL,
    team_id character varying(255),
    workspace_id bigint NOT NULL,
    CONSTRAINT ck_review_item_copied_identity_provider CHECK (((provider_type)::text = ANY ((ARRAY['GITHUB'::character varying, 'GITLAB'::character varying, 'SLACK'::character varying, 'OUTLINE'::character varying])::text[])))
);

ALTER TABLE public.review_item_copied_identity ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.review_item_copied_identity_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.review_job (
    id uuid NOT NULL,
    review_id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    submitted_at timestamp with time zone NOT NULL,
    status character varying(20) DEFAULT 'QUEUED'::character varying NOT NULL,
    processing_status character varying(16) DEFAULT 'NONE'::character varying NOT NULL,
    trace_id character varying(32) NOT NULL,
    input jsonb NOT NULL,
    config_snapshot jsonb NOT NULL,
    capture jsonb,
    output jsonb,
    exit_code integer,
    error_message text,
    cancellation_reason character varying(32),
    conversation_prepared_at timestamp with time zone,
    practice_page_prepared_at timestamp with time zone,
    public_review_digest character varying(64),
    admission_attempt integer,
    admission_digest character varying(64),
    started_at timestamp with time zone,
    execution_started_at timestamp with time zone,
    completed_at timestamp with time zone,
    run_id uuid NOT NULL,
    scan_call_lease uuid,
    scan_call_until timestamp(6) with time zone,
    handed_off_run_id uuid,
    admitted_at timestamp(6) with time zone,
    call_pool_id bigint,
    feedback_producer character varying(16),
    feedback_producer_reason character varying(32),
    CONSTRAINT ck_review_job_admission CHECK (((admission_attempt IS NULL) = (admission_digest IS NULL))),
    CONSTRAINT ck_review_job_cancellation CHECK (((cancellation_reason IS NULL) OR ((cancellation_reason)::text = ANY ((ARRAY['DRAIN_GRACEFUL'::character varying, 'DRAIN_IMMEDIATE'::character varying, 'BUDGET_EXHAUSTED'::character varying, 'MODEL_UNAVAILABLE'::character varying, 'MEMBER_AI_DECLINED'::character varying, 'PERSON_DATA_ERASED'::character varying, 'CANCELLED_BY_ADMIN'::character varying, 'CANCELLED_BY_REQUESTER'::character varying, 'CONTRACT_CHANGED'::character varying, 'NO_SANDBOX_ROOM'::character varying, 'REPLACED'::character varying, 'TEAM_AI_NOT_PERMITTED'::character varying, 'STALE_ROLLOUT_REVISION'::character varying, 'REVIEW_ENDED'::character varying, 'SOURCES_MOVED'::character varying, 'PERSON_ATTRIBUTION_UNKNOWN'::character varying])::text[])))),
    CONSTRAINT ck_review_job_cancelled CHECK (((cancellation_reason IS NULL) OR ((status)::text = 'CANCELLED'::text))),
    CONSTRAINT ck_review_job_capture_shape CHECK (((capture IS NULL) OR (jsonb_typeof(capture) = 'object'::text))),
    CONSTRAINT ck_review_job_completed CHECK ((((status)::text = ANY ((ARRAY['QUEUED'::character varying, 'RUNNING'::character varying])::text[])) = (completed_at IS NULL))),
    CONSTRAINT ck_review_job_config CHECK ((jsonb_typeof(config_snapshot) = 'object'::text)),
    CONSTRAINT ck_review_job_feedback_producer CHECK (((feedback_producer)::text = ANY ((ARRAY['LEGACY'::character varying, 'MENTOR'::character varying, 'WORK_PLACE'::character varying, 'TEAM'::character varying, 'OBSERVATIONS'::character varying])::text[]))),
    CONSTRAINT ck_review_job_feedback_producer_reason CHECK (((feedback_producer_reason IS NULL) OR ((feedback_producer_reason)::text = ANY ((ARRAY['INHERITED'::character varying, 'GATE_CLOSED'::character varying, 'NOT_SELECTED'::character varying, 'UNSUPPORTED_ROUTE'::character varying, 'NO_LINKED_AUTHOR'::character varying, 'SEVERAL_AUTHORS'::character varying, 'AUTHOR_INACTIVE'::character varying, 'AUTHOR_NOT_MEMBER'::character varying, 'AUTHOR_NOT_CONSENTING'::character varying, 'OWNER_REFUSED'::character varying, 'EVENT_MISMATCH'::character varying, 'OWNER_BOUND'::character varying, 'TEAM_MENTORING_OFF'::character varying, 'NOT_TEAM_AUDIENCE'::character varying, 'NOT_REQUESTED'::character varying, 'TEAM_AI_NOT_PERMITTED'::character varying, 'NO_CURRENT_TEAM'::character varying, 'TEAM_BOUND'::character varying])::text[])))),
    CONSTRAINT ck_review_job_input CHECK ((jsonb_typeof(input) = 'object'::text)),
    CONSTRAINT ck_review_job_output_shape CHECK (((output IS NULL) OR (jsonb_typeof(output) = 'object'::text))),
    CONSTRAINT ck_review_job_processing CHECK (((processing_status)::text = ANY (ARRAY[('NONE'::character varying)::text, ('PENDING'::character varying)::text, ('DONE'::character varying)::text, ('FAILED'::character varying)::text]))),
    CONSTRAINT ck_review_job_status CHECK (((status)::text = ANY (ARRAY[('QUEUED'::character varying)::text, ('RUNNING'::character varying)::text, ('COMPLETED'::character varying)::text, ('FAILED'::character varying)::text, ('TIMED_OUT'::character varying)::text, ('CANCELLED'::character varying)::text])))
);

CREATE TABLE public.review_job_script_run (
    job_id uuid NOT NULL,
    attempt integer NOT NULL,
    practice_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    practice_version_id bigint NOT NULL,
    status character varying(16) NOT NULL,
    script_kind character varying(16) NOT NULL,
    stop_reason character varying(32),
    calls jsonb,
    finished_at timestamp with time zone NOT NULL,
    error character varying(500),
    duration_ms integer,
    CONSTRAINT ck_review_job_script_run_calls CHECK (((calls IS NULL) OR (jsonb_typeof(calls) = 'object'::text))),
    CONSTRAINT ck_review_job_script_run_counts CHECK (((attempt >= 0) AND ((duration_ms IS NULL) OR (duration_ms >= 0)))),
    CONSTRAINT ck_review_job_script_run_kind CHECK (((script_kind)::text = ANY (ARRAY[('BUILTIN'::character varying)::text, ('CUSTOM'::character varying)::text]))),
    CONSTRAINT ck_review_job_script_run_reason CHECK (((stop_reason IS NULL) OR ((stop_reason)::text = ANY ((ARRAY['UNAVAILABLE'::character varying, 'BUDGET'::character varying, 'DEADLINE'::character varying, 'TOO_LARGE'::character varying, 'OFF_FORMAT'::character varying, 'REFUSED'::character varying, 'ERROR'::character varying, 'CANCELLED'::character varying, 'INVALID_SCRIPT'::character varying, 'INVALID_CANDIDATE'::character varying, 'UNREAD_EVIDENCE'::character varying, 'UNCHECKED_ANSWER'::character varying])::text[])))),
    CONSTRAINT ck_review_job_script_run_status CHECK (((status)::text = ANY (ARRAY[('OK'::character varying)::text, ('WITHHELD'::character varying)::text, ('FAILED'::character varying)::text, ('NOT_REACHED'::character varying)::text, ('NOT_FINISHED'::character varying)::text])))
);

CREATE TABLE public.review_practice (
    review_id uuid NOT NULL,
    practice_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    practice_version_id bigint,
    status character varying(16) DEFAULT 'QUEUED'::character varying NOT NULL,
    reason character varying(48),
    items_listed integer,
    listing_complete boolean,
    capture_decision jsonb,
    method jsonb,
    sealed_feedback_mode character varying(16),
    level character varying(8) NOT NULL,
    CONSTRAINT ck_review_practice_counts CHECK (((items_listed IS NULL) OR (items_listed >= 0))),
    CONSTRAINT ck_review_practice_decision CHECK (((capture_decision IS NULL) OR (jsonb_typeof(capture_decision) = 'object'::text))),
    CONSTRAINT ck_review_practice_level CHECK (((level)::text = ANY ((ARRAY['ITEM'::character varying, 'MEMBER'::character varying])::text[]))),
    CONSTRAINT ck_review_practice_method CHECK (((method IS NULL) OR ((jsonb_typeof(method) = 'object'::text) AND (jsonb_typeof((method -> 'models'::text)) = 'array'::text) AND
CASE
    WHEN (jsonb_typeof((method -> 'models'::text)) = 'array'::text) THEN COALESCE(((method ->> 'modelDigest'::text) = (public.review_model_digest((method -> 'models'::text)))::text), false)
    ELSE false
END AND ((((method - 'epoch'::text) - 'modelDigest'::text) - 'models'::text) = '{}'::jsonb) AND
CASE
    WHEN (jsonb_typeof((method -> 'epoch'::text)) = 'number'::text) THEN ((((method ->> 'epoch'::text))::numeric >= (1)::numeric) AND (((method ->> 'epoch'::text))::numeric = trunc(((method ->> 'epoch'::text))::numeric)))
    ELSE false
END))),
    CONSTRAINT ck_review_practice_reason CHECK ((((status)::text <> ALL (ARRAY[('WITHHELD'::character varying)::text, ('FAILED'::character varying)::text])) OR (reason IS NOT NULL))),
    CONSTRAINT ck_review_practice_sealed_feedback_mode CHECK (((sealed_feedback_mode IS NULL) OR ((sealed_feedback_mode)::text = ANY ((ARRAY['OFF'::character varying, 'ON_REQUEST'::character varying, 'APPROVE_FIRST'::character varying, 'AUTOMATIC'::character varying])::text[])))),
    CONSTRAINT ck_review_practice_status CHECK (((status)::text = ANY (ARRAY[('QUEUED'::character varying)::text, ('READY'::character varying)::text, ('RUNNING'::character varying)::text, ('DONE'::character varying)::text, ('WITHHELD'::character varying)::text, ('FAILED'::character varying)::text])))
);

CREATE TABLE public.review_schedule (
    id uuid NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    workspace_id bigint NOT NULL,
    kind character varying(64) NOT NULL,
    cadence character varying(16) DEFAULT 'DAILY'::character varying NOT NULL,
    lookback_days integer,
    budget_usd numeric(18,6),
    enabled boolean DEFAULT true NOT NULL,
    next_run_at timestamp with time zone NOT NULL,
    last_run_at timestamp with time zone,
    created_by_account_id bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_review_schedule_budget CHECK (((((kind)::text = 'scm.repository'::text) AND (budget_usd IS NOT NULL) AND ((budget_usd >= 0.0001) AND (budget_usd <= (100000)::numeric)) AND (round(budget_usd, 4) = budget_usd)) OR (((kind)::text <> 'scm.repository'::text) AND (budget_usd IS NULL)))),
    CONSTRAINT ck_review_schedule_cadence CHECK (((cadence)::text = ANY (ARRAY[('DAILY'::character varying)::text, ('WEEKLY'::character varying)::text]))),
    CONSTRAINT ck_review_schedule_kind CHECK (((kind)::text ~ '^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$'::text)),
    CONSTRAINT ck_review_schedule_lookback CHECK (((((kind)::text = 'scm.repository'::text) AND (lookback_days IS NULL)) OR (((kind)::text <> 'scm.repository'::text) AND (lookback_days IS NOT NULL) AND ((lookback_days >= 1) AND (lookback_days <=
CASE cadence
    WHEN 'DAILY'::text THEN 2
    WHEN 'WEEKLY'::text THEN 7
    ELSE NULL::integer
END))))),
    CONSTRAINT ck_review_schedule_version CHECK ((version >= 0))
);

CREATE TABLE public.review_scope_repository (
    workspace_id bigint NOT NULL,
    repository_monitor_id bigint NOT NULL,
    base_branches jsonb DEFAULT '[]'::jsonb NOT NULL,
    CONSTRAINT ck_review_scope_repository_branches CHECK (((jsonb_typeof(base_branches) = 'array'::text) AND (NOT jsonb_path_exists(base_branches, '$[*]?((@.type() != "string" || @ like_regex "^[[:space:]]*$") || @ like_regex "^.{255}." flag "s")'::jsonpath))))
);

CREATE TABLE public.review_setup (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    name character varying(100) NOT NULL,
    description character varying(1000),
    item_kind character varying(64) NOT NULL,
    audience character varying(16) NOT NULL,
    scope jsonb,
    evidence_slots jsonb NOT NULL,
    cadence character varying(16),
    budget_usd numeric(18,6),
    enabled boolean NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    removed_at timestamp(6) with time zone,
    request_key uuid,
    CONSTRAINT ck_review_setup_audience CHECK (((audience)::text = ANY ((ARRAY['OPERATIONAL'::character varying, 'TEAM'::character varying, 'PERSONAL'::character varying])::text[]))),
    CONSTRAINT ck_review_setup_budget CHECK ((budget_usd > (0)::numeric)),
    CONSTRAINT ck_review_setup_cadence CHECK (((cadence)::text = ANY ((ARRAY['DAILY'::character varying, 'WEEKLY'::character varying])::text[]))),
    CONSTRAINT ck_review_setup_evidence_slots CHECK ((jsonb_typeof(evidence_slots) = 'array'::text)),
    CONSTRAINT ck_review_setup_item_kind CHECK (((item_kind)::text ~ '^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$'::text)),
    CONSTRAINT ck_review_setup_scope CHECK ((jsonb_typeof(scope) = 'object'::text))
);

CREATE TABLE public.review_setup_practice (
    setup_id uuid NOT NULL,
    practice_id bigint NOT NULL,
    workspace_id bigint NOT NULL
);

CREATE TABLE public.review_setup_team (
    setup_id uuid NOT NULL,
    team_id uuid NOT NULL,
    workspace_id bigint NOT NULL
);

CREATE TABLE public.shedlock (
    name character varying(64) NOT NULL,
    lock_until timestamp without time zone NOT NULL,
    locked_at timestamp without time zone NOT NULL,
    locked_by character varying(255) NOT NULL
);

CREATE TABLE public.slack_binding_guard (
    connection_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    team_id character varying(64),
    active boolean NOT NULL,
    generation bigint DEFAULT 1 NOT NULL,
    CONSTRAINT ck_slack_binding_guard_generation CHECK ((generation > 0))
);

CREATE TABLE public.slack_channel_consent_event (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    slack_channel_id character varying(32) NOT NULL,
    from_state character varying(16),
    to_state character varying(16) NOT NULL,
    actor_account_id bigint,
    reason text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT chk_slack_channel_consent_event_from_state CHECK (((from_state IS NULL) OR ((from_state)::text = ANY ((ARRAY['PENDING'::character varying, 'ACTIVATING'::character varying, 'ACTIVE'::character varying, 'FAILED'::character varying, 'PAUSED'::character varying, 'REVOKED'::character varying])::text[])))),
    CONSTRAINT chk_slack_channel_consent_event_to_state CHECK (((to_state)::text = ANY ((ARRAY['PENDING'::character varying, 'ACTIVATING'::character varying, 'ACTIVE'::character varying, 'FAILED'::character varying, 'PAUSED'::character varying, 'REVOKED'::character varying])::text[])))
);

ALTER TABLE public.slack_channel_consent_event ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.slack_channel_consent_event_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.slack_message (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    slack_team_id character varying(32) NOT NULL,
    slack_channel_id character varying(32) NOT NULL,
    slack_ts character varying(32) NOT NULL,
    slack_thread_ts character varying(32),
    author_slack_user_id character varying(32),
    text text,
    edited_at timestamp with time zone,
    deleted_at timestamp with time zone,
    ingested_at timestamp with time zone DEFAULT now() NOT NULL,
    author_account_id bigint
);

ALTER TABLE public.slack_message ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.slack_message_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.slack_monitored_channel (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    slack_team_id character varying(32) NOT NULL,
    slack_channel_id character varying(32) NOT NULL,
    channel_name character varying(256),
    consent_state character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    consent_announced_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    last_history_synced_ts character varying(32),
    history_synced_at timestamp with time zone,
    last_sync_error character varying(2048),
    history_check_cursor_ts character varying(32),
    history_checked_at timestamp(6) with time zone,
    consent_announcement_id uuid,
    ingest_after timestamp with time zone,
    readers_synced_at timestamp(6) with time zone,
    visibility_class character varying(16) DEFAULT 'UNPROVEN'::character varying NOT NULL,
    proof_reason character varying(32) DEFAULT 'AWAITING_READERS'::character varying NOT NULL,
    proof_state character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    proof_generation bigint DEFAULT 0 NOT NULL,
    history_gap_ts character varying(32),
    CONSTRAINT chk_slack_monitored_channel_consent CHECK (((consent_state)::text = ANY ((ARRAY['PENDING'::character varying, 'ACTIVATING'::character varying, 'ACTIVE'::character varying, 'FAILED'::character varying, 'PAUSED'::character varying, 'REVOKED'::character varying])::text[]))),
    CONSTRAINT ck_slack_monitored_channel_proof_reason CHECK (((proof_reason)::text = ANY ((ARRAY['AWAITING_READERS'::character varying, 'PUBLIC_ON_PROVIDER'::character varying, 'READERS_LISTED'::character varying, 'RATE_LIMITED'::character varying, 'LISTING_INCOMPLETE'::character varying, 'RESOURCE_UNAVAILABLE'::character varying, 'READERS_NOT_LISTABLE'::character varying, 'CREDENTIAL_REVOKED'::character varying, 'PROVIDER_SUSPENDED'::character varying])::text[]))),
    CONSTRAINT ck_slack_monitored_channel_proof_state CHECK (((proof_state)::text = ANY ((ARRAY['PROVEN'::character varying, 'PENDING'::character varying, 'FAILED'::character varying])::text[]))),
    CONSTRAINT ck_slack_monitored_channel_readers_proof CHECK ((visibility_class, proof_state, proof_reason) IN (('UNPROVEN', 'PENDING', 'AWAITING_READERS'), ('WORKSPACE', 'PROVEN', 'PUBLIC_ON_PROVIDER'), ('RESTRICTED', 'PROVEN', 'READERS_LISTED'), ('UNPROVEN', 'PENDING', 'RATE_LIMITED'), ('RESTRICTED', 'PENDING', 'RATE_LIMITED'), ('UNPROVEN', 'PENDING', 'LISTING_INCOMPLETE'), ('RESTRICTED', 'PENDING', 'LISTING_INCOMPLETE'), ('UNPROVEN', 'FAILED', 'RESOURCE_UNAVAILABLE'), ('UNPROVEN', 'FAILED', 'READERS_NOT_LISTABLE'))),
    CONSTRAINT ck_slack_monitored_channel_visibility_class CHECK (((visibility_class)::text = ANY ((ARRAY['WORKSPACE'::character varying, 'RESTRICTED'::character varying, 'UNPROVEN'::character varying])::text[])))
);

ALTER TABLE public.slack_monitored_channel ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.slack_monitored_channel_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.slack_participant_consent (
    workspace_id bigint NOT NULL,
    slack_user_id character varying(32) NOT NULL,
    ingestion_opted_out boolean DEFAULT false NOT NULL,
    decided_at timestamp with time zone DEFAULT now() NOT NULL
);

CREATE TABLE public.slack_personal_context_grant (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    team_id character varying(64) NOT NULL,
    slack_user_id character varying(64) NOT NULL,
    generation bigint NOT NULL,
    terms_version integer NOT NULL,
    granted_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    CONSTRAINT ck_slack_personal_context_grant_generation CHECK ((generation > 0)),
    CONSTRAINT ck_slack_personal_context_grant_terms CHECK ((terms_version > 0))
);

ALTER TABLE public.slack_personal_context_grant ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.slack_personal_context_grant_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.slack_request_claim (
    signature character varying(80) NOT NULL,
    claimed_at timestamp with time zone NOT NULL
);

CREATE TABLE public.slack_thread (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    slack_channel_id character varying(32) NOT NULL,
    slack_thread_ts character varying(32) NOT NULL,
    first_ts character varying(32),
    last_ts character varying(32),
    message_count integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    participant_account_ids bigint[] DEFAULT '{}'::bigint[] CONSTRAINT slack_thread_participant_member_ids_not_null NOT NULL,
    last_reviewed_ts character varying(32)
);

ALTER TABLE public.slack_thread ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.slack_thread_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.support_share (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    recipient_account_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    turn_id uuid NOT NULL,
    text_digest character varying(64),
    created_at timestamp with time zone NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    read_count integer DEFAULT 0 NOT NULL,
    last_read_at timestamp with time zone,
    CONSTRAINT ck_support_share_digest CHECK (((text_digest IS NULL) OR ((text_digest)::text ~ '^[0-9a-f]{64}$'::text))),
    CONSTRAINT ck_support_share_reads CHECK ((read_count >= 0)),
    CONSTRAINT ck_support_share_window CHECK ((expires_at > created_at))
);

CREATE TABLE public.sync_job (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    kind character varying(48) NOT NULL,
    type character varying(32) NOT NULL,
    trigger_source character varying(32) NOT NULL,
    status character varying(32) DEFAULT 'PENDING'::character varying NOT NULL,
    cancel_requested boolean DEFAULT false NOT NULL,
    started_at timestamp with time zone,
    finished_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    heartbeat_at timestamp with time zone,
    items_processed integer,
    items_total integer,
    progress jsonb,
    error_summary text,
    triggered_by_account_id bigint,
    CONSTRAINT ck_sync_job_kind CHECK (((kind)::text = ANY ((ARRAY['FIGMA'::character varying, 'GITHUB'::character varying, 'GITLAB'::character varying, 'OUTLINE'::character varying, 'SLACK'::character varying])::text[]))),
    CONSTRAINT ck_sync_job_progress_shape CHECK (((progress IS NULL) OR (jsonb_typeof(progress) = 'object'::text))),
    CONSTRAINT ck_sync_job_status CHECK (((status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('RUNNING'::character varying)::text, ('SUCCEEDED'::character varying)::text, ('SUCCEEDED_WITH_WARNINGS'::character varying)::text, ('FAILED'::character varying)::text, ('CANCELLED'::character varying)::text]))),
    CONSTRAINT ck_sync_job_trigger_source CHECK (((trigger_source)::text = ANY (ARRAY[('SCHEDULED'::character varying)::text, ('MANUAL'::character varying)::text, ('LIFECYCLE'::character varying)::text, ('SYSTEM'::character varying)::text]))),
    CONSTRAINT ck_sync_job_type CHECK (((type)::text = ANY (ARRAY[('INITIAL'::character varying)::text, ('RECONCILIATION'::character varying)::text, ('BACKFILL'::character varying)::text])))
);

ALTER TABLE public.sync_job ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.sync_job_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.system_secret (
    name character varying(64) NOT NULL,
    sealed_value bytea NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);

CREATE TABLE public.team (
    id bigint NOT NULL,
    name character varying(255),
    created_at timestamp(6) with time zone,
    description text,
    html_url character varying(512),
    last_sync_at timestamp with time zone,
    organization character varying(255),
    parent_id bigint,
    privacy character varying(32),
    updated_at timestamp(6) with time zone,
    native_id bigint NOT NULL,
    provider_id bigint NOT NULL,
    slug character varying(512),
    CONSTRAINT ck_team_privacy CHECK (((privacy)::text = ANY ((ARRAY['SECRET'::character varying, 'VISIBLE'::character varying])::text[])))
);

CREATE TABLE public.team_advice (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    practice_id bigint NOT NULL,
    state character varying(16) NOT NULL,
    retire_reason character varying(24),
    retired_at timestamp(6) with time zone,
    version bigint NOT NULL,
    latest_revision integer,
    created_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_team_advice_retire_reason CHECK (((retire_reason)::text = ANY ((ARRAY['RESOLVED'::character varying, 'PRACTICE_CHANGED'::character varying, 'NO_LONGER_APPLIES'::character varying])::text[]))),
    CONSTRAINT ck_team_advice_retired CHECK (((((state)::text = 'RETIRED'::text) = (retire_reason IS NOT NULL)) AND (((state)::text = 'RETIRED'::text) = (retired_at IS NOT NULL)))),
    CONSTRAINT ck_team_advice_state CHECK (((state)::text = ANY ((ARRAY['CURRENT'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT ck_team_advice_version CHECK (((version >= 0) AND ((latest_revision IS NULL) OR (latest_revision >= 1))))
);

CREATE TABLE public.team_advice_decision_source (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    revision_id uuid NOT NULL,
    decision_id uuid NOT NULL
);

CREATE TABLE public.team_advice_revision (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    advice_id uuid NOT NULL,
    number integer NOT NULL,
    text text,
    review_id uuid NOT NULL,
    cited_count integer NOT NULL,
    source_count integer NOT NULL,
    written_at timestamp(6) with time zone NOT NULL,
    stale_at timestamp(6) with time zone,
    CONSTRAINT ck_team_advice_revision_counts CHECK (((number >= 1) AND (cited_count >= 1) AND (source_count >= cited_count))),
    CONSTRAINT ck_team_advice_revision_text CHECK (((text IS NOT NULL) OR (stale_at IS NOT NULL)))
);

CREATE TABLE public.team_advice_source (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    revision_id uuid NOT NULL,
    result_id uuid NOT NULL,
    problem_id uuid,
    version_id uuid NOT NULL,
    cited boolean NOT NULL,
    ordinal integer NOT NULL,
    CONSTRAINT ck_team_advice_source_ordinal CHECK ((ordinal >= 0))
);

CREATE TABLE public.team_context (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    version_id uuid NOT NULL,
    text text NOT NULL,
    shared_with_review boolean NOT NULL,
    CONSTRAINT ck_team_context_text CHECK (((text ~ '[^[:space:]]'::text) AND (char_length(text) <= 10000)))
);

CREATE TABLE public.team_decision (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    root_id uuid NOT NULL,
    supersedes_id uuid,
    version_id uuid NOT NULL,
    practice_id bigint NOT NULL,
    problem_identity character varying(512) NOT NULL,
    state character varying(16) NOT NULL,
    note character varying(2000),
    decided_by bigint,
    decided_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_team_decision_note CHECK (((note IS NULL) OR (length((note)::text) > 0))),
    CONSTRAINT ck_team_decision_problem_identity CHECK ((length((problem_identity)::text) > 0)),
    CONSTRAINT ck_team_decision_state CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'ACTED_ON'::character varying, 'DISMISSED'::character varying])::text[]))),
    CONSTRAINT ck_team_decision_supersedes CHECK (((supersedes_id IS NULL) OR (supersedes_id <> id)))
);

CREATE TABLE public.team_element (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    snapshot_id uuid NOT NULL,
    element_id character varying(128) NOT NULL,
    kind character varying(64) NOT NULL,
    label text NOT NULL,
    parent_element_id character varying(128),
    text text NOT NULL,
    first_line integer NOT NULL,
    last_line integer NOT NULL,
    CONSTRAINT ck_team_element_id CHECK (((element_id)::text <> ''::text)),
    CONSTRAINT ck_team_element_kind CHECK (((kind)::text ~ '[^[:space:]]'::text)),
    CONSTRAINT ck_team_element_lines CHECK (((first_line >= 1) AND ((last_line - first_line) = (char_length(text) - char_length(replace(text, chr(10), ''::text)))))),
    CONSTRAINT ck_team_element_parent CHECK (((parent_element_id)::text <> (element_id)::text)),
    CONSTRAINT ck_team_element_text CHECK (((octet_length(text) <= 2097152) AND (POSITION((chr(13)) IN (text)) = 0)))
);

CREATE TABLE public.team_feedback (
    review_id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    state character varying(16) NOT NULL,
    stop_reason character varying(32),
    recorded_at timestamp(6) with time zone DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT ck_team_feedback_reason CHECK ((((state)::text = 'DELIVERED'::text) = (stop_reason IS NULL))),
    CONSTRAINT ck_team_feedback_state CHECK (((state)::text = ANY ((ARRAY['DELIVERED'::character varying, 'WITHHELD'::character varying])::text[]))),
    CONSTRAINT ck_team_feedback_stop_reason CHECK (((stop_reason)::text ~ '^[A-Z][A-Z_]{0,31}$'::text))
);

ALTER TABLE public.team ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.team_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.team_item (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    kind character varying(64) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    removed_at timestamp(6) with time zone,
    CONSTRAINT ck_team_item_kind CHECK (((kind)::text ~ '^team\.[a-z][a-z0-9_]*$'::text))
);

ALTER TABLE public.team_item ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.team_item_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.team_item_version (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    item_id bigint NOT NULL,
    sequence_number integer NOT NULL,
    submitted_by bigint,
    submitted_at timestamp(6) with time zone NOT NULL,
    request_key uuid NOT NULL,
    state character varying(16) NOT NULL,
    expires_at timestamp(6) with time zone NOT NULL,
    created_in_transaction bigint NOT NULL,
    title character varying(200),
    CONSTRAINT ck_team_item_version_state CHECK (((state)::text = ANY ((ARRAY['AVAILABLE'::character varying, 'WITHDRAWN'::character varying, 'EXPIRED'::character varying, 'ERASED'::character varying])::text[]))),
    CONSTRAINT ck_team_item_version_submitter CHECK ((((state)::text <> 'ERASED'::text) OR (submitted_by IS NULL))),
    CONSTRAINT ck_team_item_version_title CHECK ((((state)::text = 'AVAILABLE'::text) OR (title IS NULL)))
);

CREATE TABLE public.team_join_block (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,
    team_id uuid,
    blocked_at timestamp(6) with time zone DEFAULT clock_timestamp() NOT NULL
);

CREATE TABLE public.team_membership (
    role character varying(32),
    user_id bigint NOT NULL,
    team_id bigint NOT NULL,
    CONSTRAINT ck_team_membership_role CHECK (((role)::text = ANY ((ARRAY['MAINTAINER'::character varying, 'MEMBER'::character varying])::text[])))
);

CREATE TABLE public.team_message (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    thread_id uuid NOT NULL,
    seq bigint NOT NULL,
    kind character varying(16) NOT NULL,
    author_account_id bigint,
    request_id uuid,
    status character varying(16),
    body text,
    body_digest character varying(64),
    choice_problem_id uuid,
    choice_practice_id bigint,
    choice_problem_identity text,
    choice jsonb,
    revisits jsonb,
    created_at timestamp(6) with time zone NOT NULL,
    redacted_at timestamp(6) with time zone,
    CONSTRAINT ck_team_message_choice_identity CHECK ((((choice_practice_id IS NOT NULL) = (choice_problem_id IS NOT NULL)) AND ((choice_problem_identity IS NOT NULL) = (choice_problem_id IS NOT NULL)))),
    CONSTRAINT ck_team_message_choice_kind CHECK ((((kind)::text = 'REVIEW_FEEDBACK'::text) OR (num_nonnulls(choice, choice_problem_id, revisits) = 0))),
    CONSTRAINT ck_team_message_choice_options CHECK (((choice IS NULL) OR
CASE
    WHEN (jsonb_typeof((choice -> 'options'::text)) = 'array'::text) THEN ((jsonb_array_length((choice -> 'options'::text)) >= 2) AND (jsonb_array_length((choice -> 'options'::text)) <= 3))
    ELSE false
END)),
    CONSTRAINT ck_team_message_choice_pair CHECK (((redacted_at IS NOT NULL) OR ((choice IS NOT NULL) = (choice_problem_id IS NOT NULL)))),
    CONSTRAINT ck_team_message_choice_shape CHECK (((choice IS NULL) OR (jsonb_typeof(choice) = 'object'::text))),
    CONSTRAINT ck_team_message_composed CHECK ((((status)::text IS DISTINCT FROM 'COMPOSED'::text) OR (((body IS NOT NULL) = (redacted_at IS NULL)) AND ((body_digest IS NOT NULL) = (redacted_at IS NULL))))),
    CONSTRAINT ck_team_message_digest CHECK (((body_digest)::text ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT ck_team_message_kind CHECK (((kind)::text = ANY ((ARRAY['MEMBER'::character varying, 'REVIEW_FEEDBACK'::character varying, 'ANSWER'::character varying])::text[]))),
    CONSTRAINT ck_team_message_member CHECK ((((kind)::text <> 'MEMBER'::text) OR ((num_nonnulls(request_id, status, body_digest, choice_problem_id, choice_practice_id, choice_problem_identity, choice, revisits) = 0) AND ((author_account_id IS NOT NULL) = (redacted_at IS NULL)) AND ((body IS NOT NULL) = (redacted_at IS NULL))))),
    CONSTRAINT ck_team_message_member_body CHECK ((((kind)::text <> 'MEMBER'::text) OR ((char_length(body) >= 1) AND (char_length(body) <= 4000)))),
    CONSTRAINT ck_team_message_mentor CHECK ((((kind)::text = 'MEMBER'::text) OR ((author_account_id IS NULL) AND (request_id IS NOT NULL) AND (status IS NOT NULL)))),
    CONSTRAINT ck_team_message_not_composed CHECK ((((status)::text IS DISTINCT FROM 'NOT_COMPOSED'::text) OR (((kind)::text = 'REVIEW_FEEDBACK'::text) AND (num_nonnulls(body, body_digest, choice, choice_problem_id, revisits) = 0)))),
    CONSTRAINT ck_team_message_redacted CHECK (((redacted_at IS NULL) OR (num_nonnulls(body, body_digest, choice, revisits) = 0))),
    CONSTRAINT ck_team_message_revisits_shape CHECK (((revisits IS NULL) OR (jsonb_typeof(revisits) = 'array'::text))),
    CONSTRAINT ck_team_message_seq CHECK ((seq >= 1)),
    CONSTRAINT ck_team_message_status CHECK (((status)::text = ANY ((ARRAY['COMPOSED'::character varying, 'NOT_COMPOSED'::character varying])::text[])))
);

CREATE TABLE public.team_message_source (
    message_id uuid NOT NULL,
    ordinal integer NOT NULL,
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    kind character varying(16) NOT NULL,
    ref_id character varying(64) NOT NULL,
    ref_revision character varying(64) NOT NULL,
    ref_at timestamp(6) with time zone NOT NULL,
    cited boolean NOT NULL,
    anchor_snapshot_id uuid,
    anchor_element_id character varying(255),
    CONSTRAINT ck_team_message_source_anchor CHECK ((((anchor_snapshot_id IS NULL) = (anchor_element_id IS NULL)) AND ((anchor_snapshot_id IS NULL) OR (((kind)::text = 'RESULT'::text) AND cited)))),
    CONSTRAINT ck_team_message_source_kind CHECK (((kind)::text = ANY ((ARRAY['RESULT'::character varying, 'PROBLEM'::character varying, 'REVIEW'::character varying, 'DECISION'::character varying, 'MESSAGE'::character varying, 'SUMMARY'::character varying, 'ADVICE'::character varying, 'VERSION'::character varying])::text[]))),
    CONSTRAINT ck_team_message_source_ordinal CHECK ((ordinal >= 0))
);

CREATE TABLE public.team_project_work_end (
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    ends_on date NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL
);

CREATE TABLE public.team_repository_permission (
    permission character varying(32) NOT NULL,
    repository_id bigint NOT NULL,
    team_id bigint NOT NULL,
    CONSTRAINT ck_team_repository_permission_permission CHECK (((permission)::text = ANY ((ARRAY['ADMIN'::character varying, 'MAINTAIN'::character varying, 'READ'::character varying, 'TRIAGE'::character varying, 'WRITE'::character varying])::text[])))
);

CREATE TABLE public.team_result (
    result_id uuid NOT NULL,
    team_id uuid NOT NULL,
    workspace_id bigint NOT NULL
);

CREATE TABLE public.team_snapshot (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    version_id uuid NOT NULL,
    snapshot_key character varying(64) NOT NULL,
    role character varying(16) NOT NULL,
    entry_route character varying(16) NOT NULL,
    content bytea NOT NULL,
    media_type character varying(100) NOT NULL,
    content_sha256 character varying(64) NOT NULL,
    normalized bytea,
    normalized_sha256 character varying(64),
    normalizer_id character varying(64),
    normalizer_version integer,
    normalized_by character varying(8),
    preview bytea,
    source_how character varying(16) NOT NULL,
    source_revision jsonb,
    live_link text,
    limitations jsonb NOT NULL,
    CONSTRAINT ck_team_snapshot_content CHECK (((content_sha256)::text = encode(sha256(content), 'hex'::text))),
    CONSTRAINT ck_team_snapshot_entry_route CHECK (((entry_route)::text = ANY ((ARRAY['PLUGIN_CAPTURE'::character varying, 'EDITOR_CAPTURE'::character varying, 'LINK_IMPORT'::character varying, 'FILE_UPLOAD'::character varying, 'PINNED_COMMIT'::character varying])::text[]))),
    CONSTRAINT ck_team_snapshot_key CHECK (((snapshot_key)::text ~ '^[a-z0-9][a-z0-9_-]*$'::text)),
    CONSTRAINT ck_team_snapshot_limitations CHECK ((jsonb_typeof(limitations) = 'array'::text)),
    CONSTRAINT ck_team_snapshot_live_link CHECK (((live_link IS NULL) OR ((live_link ~~ 'https://%'::text) AND (char_length(live_link) <= 2048)))),
    CONSTRAINT ck_team_snapshot_normalized CHECK ((((normalized IS NOT NULL) = (NOT ((normalized_by)::text IS DISTINCT FROM 'SERVER'::text))) AND ((normalized IS NULL) = (normalized_sha256 IS NULL)) AND ((normalized IS NULL) OR ((normalized_sha256)::text = encode(sha256(normalized), 'hex'::text))))),
    CONSTRAINT ck_team_snapshot_normalized_by CHECK (((normalized_by)::text = ANY ((ARRAY['SERVER'::character varying, 'CLIENT'::character varying])::text[]))),
    CONSTRAINT ck_team_snapshot_normalizer CHECK ((((normalized_by IS NULL) = (normalizer_id IS NULL)) AND ((normalizer_id IS NULL) = (normalizer_version IS NULL)))),
    CONSTRAINT ck_team_snapshot_role CHECK (((role)::text = ANY ((ARRAY['MAIN'::character varying, 'SUPPORTING'::character varying])::text[]))),
    CONSTRAINT ck_team_snapshot_size CHECK (((octet_length(content) <= 10485760) AND (COALESCE(octet_length(normalized), 0) <= 2097152) AND (COALESCE(octet_length(preview), 0) <= 4194304))),
    CONSTRAINT ck_team_snapshot_source_how CHECK (((source_how)::text = ANY ((ARRAY['MEMBER_SUPPLIED'::character varying, 'READ_AS_MEMBER'::character varying])::text[]))),
    CONSTRAINT ck_team_snapshot_source_revision CHECK (((source_revision IS NULL) OR (((source_how)::text = 'READ_AS_MEMBER'::text) AND (jsonb_typeof(source_revision) = 'object'::text))))
);

CREATE TABLE public.team_thread (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    team_id uuid NOT NULL,
    kind character varying(16) NOT NULL,
    review_id uuid NOT NULL,
    last_seq bigint DEFAULT 0 NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_team_thread_kind CHECK (((kind)::text = 'REVIEW'::text)),
    CONSTRAINT ck_team_thread_last_seq CHECK ((last_seq >= 0))
);

CREATE TABLE public.team_work_retention (
    workspace_id bigint NOT NULL,
    default_project_ends_on date CONSTRAINT team_work_retention_course_ends_on_not_null NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL
);

CREATE TABLE public.usage_release (
    period_start date NOT NULL,
    figures jsonb NOT NULL,
    period_end date NOT NULL,
    computed_at timestamp(6) with time zone NOT NULL,
    schema_version smallint NOT NULL,
    CONSTRAINT ck_usage_release_figures CHECK (((schema_version >= 1) AND (jsonb_typeof(figures) = 'object'::text))),
    CONSTRAINT ck_usage_release_period CHECK (((EXTRACT(day FROM period_start) = (1)::numeric) AND (EXTRACT(month FROM period_start) = ANY (ARRAY[(4)::numeric, (10)::numeric])) AND (period_end = ((period_start + '6 mons'::interval))::date)))
);

CREATE TABLE public."user" (
    id bigint NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    avatar_url character varying(255),
    email character varying(255),
    html_url character varying(255),
    login character varying(255),
    name character varying(255),
    type character varying(255),
    native_id bigint NOT NULL,
    provider_id bigint NOT NULL,
    CONSTRAINT ck_user_type CHECK (((type)::text = ANY ((ARRAY['BOT'::character varying, 'ORGANIZATION'::character varying, 'USER'::character varying])::text[])))
);

ALTER TABLE public."user" ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.user_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.work_copy_generation (
    workspace_id bigint NOT NULL,
    copy_lane text NOT NULL,
    account_id bigint NOT NULL,
    last_generation integer NOT NULL,
    CONSTRAINT ck_work_copy_generation_positive CHECK ((last_generation > 0))
);

CREATE TABLE public.work_place_handoff (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    job_id uuid NOT NULL,
    item_id bigint NOT NULL,
    item_version character varying(1024),
    producer character varying(16) NOT NULL,
    payload jsonb NOT NULL,
    payload_digest character varying(64) NOT NULL,
    expires_at timestamp(6) with time zone NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_work_place_handoff_payload_object CHECK ((jsonb_typeof(payload) = 'object'::text)),
    CONSTRAINT ck_work_place_handoff_producer CHECK (((producer)::text = ANY ((ARRAY['LEGACY'::character varying, 'COMPOSER'::character varying])::text[])))
);

CREATE TABLE public.workspace (
    id bigint NOT NULL,
    users_synced_at timestamp with time zone,
    account_login character varying(120) NOT NULL,
    repository_selection character varying(255),
    organization_id bigint,
    account_type character varying(10) NOT NULL,
    created_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    display_name character varying(120) NOT NULL,
    slug character varying(64) NOT NULL,
    status character varying(20) NOT NULL,
    updated_at timestamp(6) with time zone,
    members_synced_at timestamp(6) with time zone,
    teams_synced_at timestamp(6) with time zone,
    sub_issues_synced_at timestamp with time zone,
    issue_types_synced_at timestamp with time zone,
    issue_dependencies_synced_at timestamp with time zone,
    practices_enabled boolean DEFAULT false NOT NULL,
    practice_review_event_enabled boolean DEFAULT true CONSTRAINT workspace_practice_review_auto_trigger_enabled_not_null NOT NULL,
    practice_review_request_enabled boolean DEFAULT true CONSTRAINT workspace_practice_review_manual_trigger_enabled_not_null NOT NULL,
    practice_deliver_to_merged boolean,
    practice_cooldown_minutes integer,
    monthly_llm_budget_usd numeric(10,2),
    monthly_byo_llm_budget_usd numeric(10,2),
    practice_default_feedback_mode character varying(16),
    review_scope_repositories character varying(24) DEFAULT 'ALL'::character varying CONSTRAINT workspace_practice_repository_coverage_mode_not_null NOT NULL,
    review_scope_people character varying(24) DEFAULT 'ALL'::character varying CONSTRAINT workspace_practice_person_coverage_mode_not_null NOT NULL,
    practice_delivery_status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    practice_rollout_revision bigint DEFAULT 0 NOT NULL,
    practice_config_version bigint DEFAULT 0 NOT NULL,
    public_activity_enabled boolean DEFAULT false NOT NULL,
    public_activity_search_engines boolean DEFAULT false NOT NULL,
    practice_catalog_installed_at timestamp with time zone,
    admin_passkey_required boolean DEFAULT false NOT NULL,
    public_activity_contributors_without_account boolean DEFAULT false NOT NULL,
    kind character varying(16) DEFAULT 'TEAM'::character varying NOT NULL,
    personal_account_id bigint,
    authority_generation bigint DEFAULT 0 NOT NULL,
    team_mentor_enabled boolean DEFAULT false NOT NULL,
    support_resources character varying(4000),
    namespace_erased_at timestamp(6) with time zone,
    namespace_erasure_pending_at timestamp(6) with time zone,
    work_copy_enabled boolean DEFAULT false NOT NULL,
    CONSTRAINT chk_workspace_practice_delivery_status CHECK (((practice_delivery_status)::text = ANY (ARRAY[('ACTIVE'::character varying)::text, ('PAUSED'::character varying)::text]))),
    CONSTRAINT chk_workspace_slug_assignable CHECK (
CASE kind
    WHEN 'PERSONAL'::text THEN (((slug)::text COLLATE "C") ~ '^me--[a-z2-7]{16}$'::text)
    ELSE public.workspace_slug_assignable((slug)::text)
END),
    CONSTRAINT ck_workspace_account_type CHECK (((account_type)::text = ANY ((ARRAY['ORG'::character varying, 'USER'::character varying])::text[]))),
    CONSTRAINT ck_workspace_authority_generation CHECK ((authority_generation >= 0)),
    CONSTRAINT ck_workspace_feedback_mode CHECK (((practice_default_feedback_mode IS NULL) OR ((practice_default_feedback_mode)::text = ANY ((ARRAY['OFF'::character varying, 'ON_REQUEST'::character varying, 'APPROVE_FIRST'::character varying, 'AUTOMATIC'::character varying])::text[])))),
    CONSTRAINT ck_workspace_kind CHECK (((kind)::text = ANY ((ARRAY['TEAM'::character varying, 'PERSONAL'::character varying])::text[]))),
    CONSTRAINT ck_workspace_personal_owner CHECK ((((kind)::text = 'PERSONAL'::text) = (personal_account_id IS NOT NULL))),
    CONSTRAINT ck_workspace_personal_private CHECK ((((kind)::text = 'TEAM'::text) OR (NOT public_activity_enabled))),
    CONSTRAINT ck_workspace_repository_selection CHECK (((repository_selection)::text = ANY ((ARRAY['ALL'::character varying, 'SELECTED'::character varying])::text[]))),
    CONSTRAINT ck_workspace_scope_people CHECK (((review_scope_people)::text = ANY (ARRAY[('ALL'::character varying)::text, ('SELECTED'::character varying)::text]))),
    CONSTRAINT ck_workspace_scope_repositories CHECK (((review_scope_repositories)::text = ANY (ARRAY[('ALL'::character varying)::text, ('SELECTED'::character varying)::text]))),
    CONSTRAINT ck_workspace_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying, 'PURGED'::character varying])::text[]))),
    CONSTRAINT ck_workspace_support_resources_not_blank CHECK (((support_resources)::text ~ '\S'::text))
);

ALTER TABLE public.workspace ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.workspace_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.workspace_llm_connection (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    slug character varying(64) NOT NULL,
    display_name character varying(128) NOT NULL,
    base_url character varying(2048) NOT NULL,
    api_protocol character varying(40) NOT NULL,
    auth_mode character varying(16) DEFAULT 'BEARER'::character varying NOT NULL,
    api_key text,
    enabled boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone,
    connection_platform character varying(32),
    CONSTRAINT ck_workspace_llm_connection_connection_platform CHECK (((connection_platform)::text = ANY ((ARRAY['ALIBABA_CLOUD'::character varying, 'AWS_BEDROCK'::character varying, 'AZURE'::character varying, 'CLOUDFLARE_AI_GATEWAY'::character varying, 'DEEPINFRA'::character varying, 'FIREWORKS'::character varying, 'GOOGLE_AI_STUDIO'::character varying, 'GOOGLE_VERTEX'::character varying, 'GROQ'::character varying, 'LOGOS'::character varying, 'NEBIUS'::character varying, 'OLLAMA'::character varying, 'OPENAI'::character varying, 'OPENROUTER'::character varying, 'TOGETHER_AI'::character varying, 'VERCEL_AI_GATEWAY'::character varying, 'VLLM'::character varying])::text[]))),
    CONSTRAINT ck_ws_llm_connection_api_protocol CHECK (((api_protocol)::text = ANY (ARRAY[('openai-completions'::character varying)::text, ('openai-responses'::character varying)::text, ('anthropic-messages'::character varying)::text]))),
    CONSTRAINT ck_ws_llm_connection_auth_mode CHECK (((auth_mode)::text = ANY (ARRAY[('BEARER'::character varying)::text, ('API_KEY'::character varying)::text])))
);

ALTER TABLE public.workspace_llm_connection ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.workspace_llm_connection_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.workspace_llm_model (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    slug character varying(64) NOT NULL,
    display_name character varying(128) NOT NULL,
    upstream_model_id character varying(256) NOT NULL,
    context_window integer,
    max_output_tokens integer,
    pricing_mode character varying(16) DEFAULT 'UNPRICED'::character varying NOT NULL,
    per_1m_input_usd numeric(18,8),
    per_1m_output_usd numeric(18,8),
    per_1m_cache_read_usd numeric(18,8),
    per_1m_cache_write_usd numeric(18,8),
    currency character varying(3) DEFAULT 'USD'::character varying NOT NULL,
    price_note character varying(500),
    enabled boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone,
    reasoning_effort character varying(16),
    data_handling_note character varying(200),
    operated_by character varying(24),
    brand character varying(16),
    call_pool_id bigint NOT NULL,
    forced_tool_choice boolean,
    discovered_context_window integer,
    discovered_max_output_tokens integer,
    CONSTRAINT ck_workspace_llm_model_brand CHECK (((brand)::text = ANY ((ARRAY['ANTHROPIC'::character varying, 'COHERE'::character varying, 'DEEPSEEK'::character varying, 'GEMINI'::character varying, 'GEMMA'::character varying, 'META'::character varying, 'MISTRAL'::character varying, 'MOONSHOT'::character varying, 'OPENAI'::character varying, 'QWEN'::character varying, 'XAI'::character varying, 'Z_AI'::character varying])::text[]))),
    CONSTRAINT ck_workspace_llm_model_operated_by CHECK (((operated_by)::text = ANY (ARRAY[('OWN_ORGANISATION'::character varying)::text, ('PROVIDER'::character varying)::text]))),
    CONSTRAINT ck_workspace_llm_model_reasoning_effort CHECK (((reasoning_effort)::text = ANY ((ARRAY['HIGH'::character varying, 'LOW'::character varying, 'MAX'::character varying, 'MEDIUM'::character varying, 'MINIMAL'::character varying, 'NONE'::character varying, 'XHIGH'::character varying])::text[]))),
    CONSTRAINT ck_ws_llm_model_price_shape CHECK (((((pricing_mode)::text = 'PRICED'::text) AND (per_1m_input_usd IS NOT NULL) AND (per_1m_input_usd >= (0)::numeric) AND (per_1m_output_usd IS NOT NULL) AND (per_1m_output_usd >= (0)::numeric) AND ((per_1m_cache_read_usd IS NULL) OR (per_1m_cache_read_usd >= (0)::numeric)) AND ((per_1m_cache_write_usd IS NULL) OR (per_1m_cache_write_usd >= (0)::numeric)) AND (GREATEST(per_1m_input_usd, per_1m_output_usd, COALESCE(per_1m_cache_read_usd, (0)::numeric), COALESCE(per_1m_cache_write_usd, (0)::numeric)) > (0)::numeric)) OR (((pricing_mode)::text = 'NO_CHARGE'::text) AND (price_note IS NOT NULL) AND (btrim((price_note)::text) <> ''::text) AND (per_1m_input_usd IS NULL) AND (per_1m_output_usd IS NULL) AND (per_1m_cache_read_usd IS NULL) AND (per_1m_cache_write_usd IS NULL)) OR (((pricing_mode)::text = 'UNPRICED'::text) AND (per_1m_input_usd IS NULL) AND (per_1m_output_usd IS NULL) AND (per_1m_cache_read_usd IS NULL) AND (per_1m_cache_write_usd IS NULL)))),
    CONSTRAINT ck_ws_llm_model_pricing_mode CHECK (((pricing_mode)::text = ANY (ARRAY[('PRICED'::character varying)::text, ('NO_CHARGE'::character varying)::text, ('UNPRICED'::character varying)::text])))
);

ALTER TABLE public.workspace_llm_model ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.workspace_llm_model_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.workspace_model_assignment (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    purpose character varying(32) NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    timeout_seconds integer DEFAULT 10800 NOT NULL,
    instance_model_id bigint,
    workspace_model_id bigint,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone,
    data_handling_tier character varying(24) DEFAULT 'UNDECLARED'::character varying NOT NULL,
    CONSTRAINT ck_model_assignment_data_handling_tier CHECK (((data_handling_tier)::text = ANY (ARRAY[('IN_HOUSE'::character varying)::text, ('CLOUD'::character varying)::text, ('UNDECLARED'::character varying)::text]))),
    CONSTRAINT ck_workspace_model_assignment_purpose CHECK (((purpose)::text = ANY ((ARRAY['CONVERSATION'::character varying, 'PRACTICE_REVIEW'::character varying])::text[]))),
    CONSTRAINT ck_workspace_model_assignment_single_model CHECK ((num_nonnulls(instance_model_id, workspace_model_id) = 1))
);

ALTER TABLE public.workspace_model_assignment ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.workspace_model_assignment_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.workspace_namespace_erasure_connection (
    connection_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL
);

CREATE TABLE public.workspace_onboarding_settings (
    workspace_id bigint NOT NULL,
    enabled boolean DEFAULT false NOT NULL,
    required_connection_ids jsonb NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_onboarding_required_links_array CHECK ((jsonb_typeof(required_connection_ids) = 'array'::text))
);

CREATE TABLE public.workspace_practice_repository (
    workspace_id bigint NOT NULL,
    directory character varying(255) DEFAULT '.hephaestus/practices'::character varying NOT NULL,
    repository_item_id bigint NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    sync_commit character varying(64),
    sync_report jsonb,
    synced_at timestamp(6) with time zone,
    CONSTRAINT ck_workspace_practice_repository_sync CHECK ((((sync_commit IS NULL) = (synced_at IS NULL)) AND ((synced_at IS NULL) = (sync_report IS NULL)))),
    CONSTRAINT ck_workspace_practice_repository_sync_report_shape CHECK (((sync_report IS NULL) OR (jsonb_typeof(sync_report) = 'object'::text)))
);

CREATE TABLE public.workspace_slug_history (
    id bigint NOT NULL,
    changed_at timestamp(6) with time zone NOT NULL,
    new_slug character varying(64) NOT NULL,
    old_slug character varying(64) NOT NULL,
    workspace_id bigint NOT NULL
);

ALTER TABLE public.workspace_slug_history ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.workspace_slug_history_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.workspace_slug_reservation (
    slug character varying(64) NOT NULL
);

CREATE TABLE public.workspace_team_label_filter (
    workspace_id bigint NOT NULL,
    team_id bigint NOT NULL,
    label_id bigint NOT NULL
);

CREATE TABLE public.workspace_team_repository_settings (
    workspace_id bigint NOT NULL,
    team_id bigint NOT NULL,
    repository_id bigint NOT NULL,
    hidden_from_contributions boolean CONSTRAINT workspace_team_repository_se_hidden_from_contributions_not_null NOT NULL
);

CREATE TABLE public.workspace_team_settings (
    workspace_id bigint NOT NULL,
    team_id bigint NOT NULL,
    hidden boolean NOT NULL
);

ALTER TABLE ONLY public.auth_event ALTER COLUMN id SET DEFAULT nextval('public.auth_event_id_seq'::regclass);

ALTER TABLE ONLY public.config_audit_event ALTER COLUMN id SET DEFAULT nextval('public.config_audit_event_id_seq'::regclass);

ALTER TABLE ONLY lifecycle_private.export_expiry_queue
    ADD CONSTRAINT export_expiry_queue_pkey PRIMARY KEY (transaction_id, account_id);

ALTER TABLE ONLY lifecycle_private.sweep_key
    ADD CONSTRAINT sweep_key_pkey PRIMARY KEY (singleton);

ALTER TABLE ONLY public.account_export
    ADD CONSTRAINT account_export_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.account
    ADD CONSTRAINT account_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.account_public_activity_hidden_by_default
    ADD CONSTRAINT "account_public_activity_hidden_by_defaultPK" PRIMARY KEY (account_id);

ALTER TABLE ONLY public.activity_automation
    ADD CONSTRAINT "activity_automationPK" PRIMARY KEY (user_id, workspace_id);

ALTER TABLE ONLY public.activity_event
    ADD CONSTRAINT activity_event_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.agent_action
    ADD CONSTRAINT "agent_actionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.agent_run
    ADD CONSTRAINT agent_run_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.agent_sandbox
    ADD CONSTRAINT agent_sandbox_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.attempt_public_key
    ADD CONSTRAINT "attempt_public_keyPK" PRIMARY KEY (kid);

ALTER TABLE ONLY public.auth_event
    ADD CONSTRAINT pk_auth_event PRIMARY KEY (id, occurred_at);

ALTER TABLE ONLY public.auth_rate_limit_bucket
    ADD CONSTRAINT auth_rate_limit_bucket_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.basis_advice_edge
    ADD CONSTRAINT "basis_advice_edgePK" PRIMARY KEY (basis_id, revision_id);

ALTER TABLE ONLY public.basis_edge
    ADD CONSTRAINT "basis_edgePK" PRIMARY KEY (basis_id, source_id, source_kind);

ALTER TABLE ONLY public.basis_source_edge
    ADD CONSTRAINT "basis_source_edgePK" PRIMARY KEY (basis_id, file, source_id, source_kind, via);

ALTER TABLE ONLY public.card_command
    ADD CONSTRAINT "card_commandPK" PRIMARY KEY (operation_id);

ALTER TABLE ONLY public.catalog_entry
    ADD CONSTRAINT catalog_entry_pkey PRIMARY KEY (entry_type, slug);

ALTER TABLE ONLY public.client_session
    ADD CONSTRAINT "client_sessionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.client_sign_in_handoff
    ADD CONSTRAINT "client_sign_in_handoffPK" PRIMARY KEY (code_hash);

ALTER TABLE ONLY public.commit_identity_change
    ADD CONSTRAINT "commit_identity_changePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.commit_identity_resolution
    ADD CONSTRAINT "commit_identity_resolutionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.composer_transcript_part
    ADD CONSTRAINT composer_transcript_part_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.config_audit_event
    ADD CONSTRAINT config_audit_event_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.connection_provider_repair
    ADD CONSTRAINT connection_provider_repair_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.conversation
    ADD CONSTRAINT "conversationPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.conversation_entry
    ADD CONSTRAINT "conversation_entryPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.conversation_turn
    ADD CONSTRAINT "conversation_turnPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.event_publication
    ADD CONSTRAINT event_publication_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.llm_model_price
    ADD CONSTRAINT ex_llm_model_price_no_overlap EXCLUDE USING gist (model_id WITH =, tstzrange(effective_from, effective_to) WITH &&);

ALTER TABLE ONLY public.feedback_basis
    ADD CONSTRAINT feedback_basis_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.feedback_copied_identity
    ADD CONSTRAINT "feedback_copied_identityPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.feedback_copy
    ADD CONSTRAINT feedback_copy_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.feedback_decision
    ADD CONSTRAINT feedback_decision_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.feedback
    ADD CONSTRAINT feedback_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.feedback_response
    ADD CONSTRAINT feedback_response_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.feedback_thread_resolution
    ADD CONSTRAINT "feedback_thread_resolutionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.github_installation_request
    ADD CONSTRAINT "github_installation_requestPK" PRIMARY KEY (installation_id);

ALTER TABLE ONLY public.github_webhook_redelivery_position
    ADD CONSTRAINT "github_webhook_redelivery_positionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.growth_point
    ADD CONSTRAINT "growth_pointPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.host_pairing
    ADD CONSTRAINT host_pairingpk PRIMARY KEY (id);

ALTER TABLE ONLY public.identity
    ADD CONSTRAINT identity_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.identity_restriction
    ADD CONSTRAINT identity_restriction_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.instance_settings
    ADD CONSTRAINT instance_settings_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.issue_assignee
    ADD CONSTRAINT issue_assignee_pkey PRIMARY KEY (issue_id, user_id);

ALTER TABLE ONLY public.issue_comment
    ADD CONSTRAINT issue_comment_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.issue_label
    ADD CONSTRAINT issue_label_pkey PRIMARY KEY (issue_id, label_id);

ALTER TABLE ONLY public.issue
    ADD CONSTRAINT issue_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.issue_type
    ADD CONSTRAINT issue_type_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.issued_jwt
    ADD CONSTRAINT issued_jwt_pkey PRIMARY KEY (jti);

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT item_event_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.item
    ADD CONSTRAINT item_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.jwt_signing_key
    ADD CONSTRAINT jwt_signing_key_pkey PRIMARY KEY (kid);

ALTER TABLE ONLY public.label
    ADD CONSTRAINT label_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.llm_call_permit
    ADD CONSTRAINT "llm_call_permitPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.llm_call_pool
    ADD CONSTRAINT "llm_call_poolPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.login_provider
    ADD CONSTRAINT login_provider_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.mcp_client_grant
    ADD CONSTRAINT "mcp_client_grantPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.membership
    ADD CONSTRAINT membership_pkey PRIMARY KEY (account_id, workspace_id);

ALTER TABLE ONLY public.mentor_attempt_basis_edge
    ADD CONSTRAINT mentor_attempt_basis_edgepk PRIMARY KEY (attempt_id, ordinal);

ALTER TABLE ONLY public.mentor_attempt_basis
    ADD CONSTRAINT mentor_attempt_basispk PRIMARY KEY (attempt_id);

ALTER TABLE ONLY public.mentor_attempt
    ADD CONSTRAINT mentor_attemptpk PRIMARY KEY (id);

ALTER TABLE ONLY public.mentor_check_in
    ADD CONSTRAINT mentor_check_inpk PRIMARY KEY (id);

ALTER TABLE ONLY public.mentor_contact_settings
    ADD CONSTRAINT mentor_contact_settingspk PRIMARY KEY (account_id);

ALTER TABLE ONLY public.mentor_effect
    ADD CONSTRAINT mentor_effectpk PRIMARY KEY (id);

ALTER TABLE ONLY public.mentor_event
    ADD CONSTRAINT mentor_eventpk PRIMARY KEY (id);

ALTER TABLE ONLY public.mentor_message
    ADD CONSTRAINT mentor_messagepk PRIMARY KEY (id);

ALTER TABLE ONLY public.mentor_owner
    ADD CONSTRAINT mentor_ownerpk PRIMARY KEY (account_id);

ALTER TABLE ONLY public.mentor_place
    ADD CONSTRAINT mentor_placepk PRIMARY KEY (id);

ALTER TABLE ONLY public.mentor_request
    ADD CONSTRAINT mentor_requestpk PRIMARY KEY (id);

ALTER TABLE ONLY public.mentor_source
    ADD CONSTRAINT mentor_sourcepk PRIMARY KEY (id);

ALTER TABLE ONLY public.mentor_team_owner
    ADD CONSTRAINT mentor_team_ownerpk PRIMARY KEY (team_id, workspace_id);

ALTER TABLE ONLY public.milestone
    ADD CONSTRAINT milestone_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.notification_subscription
    ADD CONSTRAINT "notification_subscriptionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.organization
    ADD CONSTRAINT "organizationPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.organization_membership
    ADD CONSTRAINT "organization_membershipPK" PRIMARY KEY (organization_id, user_id);

ALTER TABLE ONLY public.outline_collection
    ADD CONSTRAINT outline_collection_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.outline_document
    ADD CONSTRAINT outline_document_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.passkey_challenge
    ADD CONSTRAINT "passkey_challengePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.passkey_credential
    ADD CONSTRAINT "passkey_credentialPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.passkey_recovery_code
    ADD CONSTRAINT "passkey_recovery_codePK" PRIMARY KEY (hash);

ALTER TABLE ONLY public.person_data_external_removal
    ADD CONSTRAINT "person_data_external_removalPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.person_data_reply_deletion
    ADD CONSTRAINT "person_data_reply_deletionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.person_data_request
    ADD CONSTRAINT "person_data_requestPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.person_evidence_copy
    ADD CONSTRAINT "person_evidence_copyPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.personal_goal
    ADD CONSTRAINT personal_goal_goal_id_key UNIQUE (goal_id);

ALTER TABLE ONLY public.personal_goal
    ADD CONSTRAINT personal_goal_pkey PRIMARY KEY (account_id);

ALTER TABLE ONLY public.personal_model_assignment
    ADD CONSTRAINT "personal_model_assignmentPK" PRIMARY KEY (tier);

ALTER TABLE ONLY public.account_feature
    ADD CONSTRAINT pk_account_feature PRIMARY KEY (account_id, flag);

ALTER TABLE ONLY public.commit_contributor
    ADD CONSTRAINT pk_commit_contributor PRIMARY KEY (id);

ALTER TABLE ONLY public.commit_file_change
    ADD CONSTRAINT pk_commit_file_change PRIMARY KEY (id);

ALTER TABLE ONLY public.commit_pull_request
    ADD CONSTRAINT pk_commit_pull_request PRIMARY KEY (commit_id, pull_request_id);

ALTER TABLE ONLY public.connection
    ADD CONSTRAINT pk_connection PRIMARY KEY (id);

ALTER TABLE ONLY public.connection_activity
    ADD CONSTRAINT pk_connection_activity PRIMARY KEY (connection_id);

ALTER TABLE ONLY public.connection_audit
    ADD CONSTRAINT pk_connection_audit PRIMARY KEY (id);

ALTER TABLE ONLY public.consent_decision
    ADD CONSTRAINT pk_consent_decision PRIMARY KEY (id);

ALTER TABLE ONLY public.fx_rate
    ADD CONSTRAINT pk_fx_rate PRIMARY KEY (id);

ALTER TABLE ONLY public.git_commit
    ADD CONSTRAINT pk_git_commit PRIMARY KEY (id);

ALTER TABLE ONLY public.identity_provider
    ADD CONSTRAINT pk_identity_provider PRIMARY KEY (id);

ALTER TABLE ONLY public.instance_llm_settings
    ADD CONSTRAINT pk_instance_llm_settings PRIMARY KEY (id);

ALTER TABLE ONLY public.issue_blocking
    ADD CONSTRAINT pk_issue_blocking PRIMARY KEY (blocked_issue_id, blocking_issue_id);

ALTER TABLE ONLY public.llm_connection
    ADD CONSTRAINT pk_llm_connection PRIMARY KEY (id);

ALTER TABLE ONLY public.llm_model
    ADD CONSTRAINT pk_llm_model PRIMARY KEY (id);

ALTER TABLE ONLY public.llm_model_price
    ADD CONSTRAINT pk_llm_model_price PRIMARY KEY (id);

ALTER TABLE ONLY public.llm_model_workspace_grant
    ADD CONSTRAINT pk_llm_model_workspace_grant PRIMARY KEY (model_id, workspace_id);

ALTER TABLE ONLY public.llm_usage_event
    ADD CONSTRAINT pk_llm_usage_event PRIMARY KEY (id);

ALTER TABLE ONLY public.oauth_state_nonce
    ADD CONSTRAINT pk_oauth_state_nonce PRIMARY KEY (nonce);

ALTER TABLE ONLY public.repository_collaborator
    ADD CONSTRAINT pk_repository_collaborator PRIMARY KEY (repository_id, user_id);

ALTER TABLE ONLY public.restore_target_read
    ADD CONSTRAINT pk_restore_target_read PRIMARY KEY (workspace_id, provider_target, barrier_held_since);

ALTER TABLE ONLY public.shedlock
    ADD CONSTRAINT pk_shedlock PRIMARY KEY (name);

ALTER TABLE ONLY public.slack_participant_consent
    ADD CONSTRAINT pk_slack_participant_consent PRIMARY KEY (slack_user_id, workspace_id);

ALTER TABLE ONLY public.sync_job
    ADD CONSTRAINT pk_sync_job PRIMARY KEY (id);

ALTER TABLE ONLY public.workspace_llm_connection
    ADD CONSTRAINT pk_workspace_llm_connection PRIMARY KEY (id);

ALTER TABLE ONLY public.workspace_llm_model
    ADD CONSTRAINT pk_workspace_llm_model PRIMARY KEY (id);

ALTER TABLE ONLY public.workspace_model_assignment
    ADD CONSTRAINT pk_workspace_model_assignment PRIMARY KEY (id);

ALTER TABLE ONLY public.practice_advice
    ADD CONSTRAINT "practice_advicePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.practice_advice_receipt
    ADD CONSTRAINT "practice_advice_receiptPK" PRIMARY KEY (advice_id, review_id, workspace_id);

ALTER TABLE ONLY public.practice_advice_revision
    ADD CONSTRAINT "practice_advice_revisionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.practice_advice_source
    ADD CONSTRAINT "practice_advice_sourcePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.practice_group
    ADD CONSTRAINT practice_group_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.practice
    ADD CONSTRAINT practice_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.practice_version
    ADD CONSTRAINT practice_version_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.privacy_journal
    ADD CONSTRAINT "privacy_journalPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.privacy_journal_backup_horizon
    ADD CONSTRAINT "privacy_journal_backup_horizonPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.privacy_journal_prune_floor
    ADD CONSTRAINT "privacy_journal_prune_floorPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.problem_lineage
    ADD CONSTRAINT "problem_lineagePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.problem
    ADD CONSTRAINT problem_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.product_feedback_cleanup
    ADD CONSTRAINT "product_feedback_cleanupPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.product_feedback_consent
    ADD CONSTRAINT "product_feedback_consentPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.product_feedback_destination
    ADD CONSTRAINT "product_feedback_destinationPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.product_feedback_filing
    ADD CONSTRAINT "product_feedback_filingPK" PRIMARY KEY (feedback_id);

ALTER TABLE ONLY public.product_feedback
    ADD CONSTRAINT product_feedback_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.project_team
    ADD CONSTRAINT "project_teamPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.project_team_join_link
    ADD CONSTRAINT "project_team_join_linkPK" PRIMARY KEY (team_id);

ALTER TABLE ONLY public.project_team_member
    ADD CONSTRAINT "project_team_memberPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.project_team_placement
    ADD CONSTRAINT "project_team_placementPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.project_team_repository
    ADD CONSTRAINT "project_team_repositoryPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.provenance_signing_key
    ADD CONSTRAINT "provenance_signing_keyPK" PRIMARY KEY (kid);

ALTER TABLE ONLY public.provider_credential_pause
    ADD CONSTRAINT "provider_credential_pausePK" PRIMARY KEY (connection_id);

ALTER TABLE ONLY public.provider_event
    ADD CONSTRAINT provider_event_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.provider_event_step
    ADD CONSTRAINT provider_event_step_pkey PRIMARY KEY (event_id, step_name);

ALTER TABLE ONLY public.provider_resource_repair
    ADD CONSTRAINT provider_resource_repair_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.pull_request_closing_issue
    ADD CONSTRAINT "pull_request_closing_issuePK" PRIMARY KEY (pull_request_id, issue_id);

ALTER TABLE ONLY public.pull_request_requested_reviewers
    ADD CONSTRAINT pull_request_requested_reviewers_pkey PRIMARY KEY (pull_request_id, user_id);

ALTER TABLE ONLY public.pull_request_requested_team
    ADD CONSTRAINT "pull_request_requested_teamPK" PRIMARY KEY (pull_request_id, team_id);

ALTER TABLE ONLY public.pull_request_review_comment
    ADD CONSTRAINT pull_request_review_comment_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.pull_request_review
    ADD CONSTRAINT pull_request_review_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.pull_request_review_thread
    ADD CONSTRAINT pull_request_review_thread_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.release_activation
    ADD CONSTRAINT "release_activationPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.release_start
    ADD CONSTRAINT "release_startPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.reply_coverage
    ADD CONSTRAINT reply_coverage_pkey PRIMARY KEY (workspace_id, source_key);

ALTER TABLE ONLY public.repository
    ADD CONSTRAINT repository_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.repository_to_monitor
    ADD CONSTRAINT "repository_to_monitorPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.research_disclosure
    ADD CONSTRAINT "research_disclosurePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.research_disclosure_subject
    ADD CONSTRAINT "research_disclosure_subjectPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.resource_reader
    ADD CONSTRAINT "resource_readerPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.restore_barrier
    ADD CONSTRAINT restore_barrier_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.result_mark
    ADD CONSTRAINT result_mark_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.result
    ADD CONSTRAINT result_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.review_attempt_input
    ADD CONSTRAINT review_attempt_input_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.review_batch
    ADD CONSTRAINT review_batch_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.review_batch_target
    ADD CONSTRAINT review_batch_target_pkey PRIMARY KEY (batch_id, item_id);

ALTER TABLE ONLY public.review_composition_basis
    ADD CONSTRAINT review_composition_basis_pkey PRIMARY KEY (job_id);

ALTER TABLE ONLY public.review_item_copied_identity
    ADD CONSTRAINT "review_item_copied_identityPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.review_item
    ADD CONSTRAINT review_item_pkey PRIMARY KEY (review_id, practice_id, item_id);

ALTER TABLE ONLY public.review_job
    ADD CONSTRAINT review_job_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.review_job_script_run
    ADD CONSTRAINT review_job_script_run_pkey PRIMARY KEY (attempt, job_id, practice_id);

ALTER TABLE ONLY public.review
    ADD CONSTRAINT review_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.review_practice
    ADD CONSTRAINT review_practice_pkey PRIMARY KEY (review_id, practice_id);

ALTER TABLE ONLY public.review_schedule
    ADD CONSTRAINT review_schedule_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.review_scope_repository
    ADD CONSTRAINT review_scope_repository_pkey PRIMARY KEY (repository_monitor_id, workspace_id);

ALTER TABLE ONLY public.review_setup
    ADD CONSTRAINT "review_setupPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.review_setup_practice
    ADD CONSTRAINT "review_setup_practicePK" PRIMARY KEY (setup_id, practice_id);

ALTER TABLE ONLY public.review_setup_team
    ADD CONSTRAINT "review_setup_teamPK" PRIMARY KEY (setup_id, team_id);

ALTER TABLE ONLY public.slack_binding_guard
    ADD CONSTRAINT slack_binding_guardpk PRIMARY KEY (connection_id);

ALTER TABLE ONLY public.slack_channel_consent_event
    ADD CONSTRAINT slack_channel_consent_event_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.slack_message
    ADD CONSTRAINT slack_message_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.slack_monitored_channel
    ADD CONSTRAINT slack_monitored_channel_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.slack_personal_context_grant
    ADD CONSTRAINT slack_personal_context_grant_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.slack_request_claim
    ADD CONSTRAINT slack_request_claim_pkey PRIMARY KEY (signature);

ALTER TABLE ONLY public.slack_thread
    ADD CONSTRAINT slack_thread_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.support_share
    ADD CONSTRAINT support_share_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.system_secret
    ADD CONSTRAINT system_secret_pkey PRIMARY KEY (name);

ALTER TABLE ONLY public.team
    ADD CONSTRAINT "teamPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_advice
    ADD CONSTRAINT "team_advicePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_advice_decision_source
    ADD CONSTRAINT "team_advice_decision_sourcePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_advice_revision
    ADD CONSTRAINT "team_advice_revisionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_advice_source
    ADD CONSTRAINT "team_advice_sourcePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_context
    ADD CONSTRAINT "team_contextPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_decision
    ADD CONSTRAINT "team_decisionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_element
    ADD CONSTRAINT "team_elementPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_feedback
    ADD CONSTRAINT "team_feedbackPK" PRIMARY KEY (review_id);

ALTER TABLE ONLY public.team_item
    ADD CONSTRAINT "team_itemPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_item_version
    ADD CONSTRAINT "team_item_versionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_join_block
    ADD CONSTRAINT "team_join_blockPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_membership
    ADD CONSTRAINT "team_membershipPK" PRIMARY KEY (team_id, user_id);

ALTER TABLE ONLY public.team_message
    ADD CONSTRAINT "team_messagePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_message_source
    ADD CONSTRAINT "team_message_sourcePK" PRIMARY KEY (message_id, ordinal);

ALTER TABLE ONLY public.team_project_work_end
    ADD CONSTRAINT "team_project_work_endPK" PRIMARY KEY (team_id, workspace_id);

ALTER TABLE ONLY public.team_repository_permission
    ADD CONSTRAINT "team_repository_permissionPK" PRIMARY KEY (repository_id, team_id);

ALTER TABLE ONLY public.team_result
    ADD CONSTRAINT "team_resultPK" PRIMARY KEY (result_id);

ALTER TABLE ONLY public.team_snapshot
    ADD CONSTRAINT "team_snapshotPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_thread
    ADD CONSTRAINT "team_threadPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.team_work_retention
    ADD CONSTRAINT "team_work_retentionPK" PRIMARY KEY (workspace_id);

ALTER TABLE ONLY public.account
    ADD CONSTRAINT uc_accountpasskey_user_handle_col UNIQUE (passkey_user_handle);

ALTER TABLE ONLY public.privacy_journal
    ADD CONSTRAINT uc_privacy_journalentry_id_col UNIQUE (entry_id);

ALTER TABLE ONLY public.workspace
    ADD CONSTRAINT uc_workspaceorganization_id_col UNIQUE (organization_id);

ALTER TABLE ONLY public.workspace
    ADD CONSTRAINT uc_workspacepersonal_account_id_col UNIQUE (personal_account_id);

ALTER TABLE ONLY public.workspace
    ADD CONSTRAINT uc_workspaceslug_col UNIQUE (slug);

ALTER TABLE ONLY public.activity_event
    ADD CONSTRAINT uk_activity_event_workspace_key UNIQUE (workspace_id, event_key);

ALTER TABLE ONLY public.agent_action
    ADD CONSTRAINT uk_agent_action_delivery_key UNIQUE NULLS NOT DISTINCT (workspace_id, delivery_key);

ALTER TABLE ONLY public.agent_action
    ADD CONSTRAINT uk_agent_action_idempotency_key UNIQUE (idempotency_key);

ALTER TABLE ONLY public.agent_run
    ADD CONSTRAINT uk_agent_run_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.agent_sandbox
    ADD CONSTRAINT uk_agent_sandbox_claim UNIQUE (claim_name);

ALTER TABLE ONLY public.agent_sandbox
    ADD CONSTRAINT uk_agent_sandbox_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.conversation_entry
    ADD CONSTRAINT uk_conversation_entry_conversation_seq UNIQUE (conversation_id, seq);

ALTER TABLE ONLY public.conversation_entry
    ADD CONSTRAINT uk_conversation_entry_conversation_slack_ts UNIQUE (conversation_id, slack_ts);

ALTER TABLE ONLY public.conversation_entry
    ADD CONSTRAINT uk_conversation_entry_tenant UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.conversation
    ADD CONSTRAINT uk_conversation_owner UNIQUE (id, workspace_id, account_id);

ALTER TABLE ONLY public.conversation
    ADD CONSTRAINT uk_conversation_parent_entry UNIQUE (parent_entry_id);

ALTER TABLE ONLY public.conversation
    ADD CONSTRAINT uk_conversation_tenant UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.conversation_turn
    ADD CONSTRAINT uk_conversation_turn_request UNIQUE (request_id);

ALTER TABLE ONLY public.conversation_turn
    ADD CONSTRAINT uk_conversation_turn_run UNIQUE (run_id, workspace_id);

ALTER TABLE ONLY public.conversation_turn
    ADD CONSTRAINT uk_conversation_turn_tenant UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.feedback_basis
    ADD CONSTRAINT uk_feedback_basis_ref UNIQUE NULLS NOT DISTINCT (feedback_id, result_id, problem_id);

ALTER TABLE ONLY public.feedback_basis
    ADD CONSTRAINT uk_feedback_basis_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.feedback_copy
    ADD CONSTRAINT uk_feedback_copy_external UNIQUE (feedback_id, external_ref);

ALTER TABLE ONLY public.feedback_copy
    ADD CONSTRAINT uk_feedback_copy_position UNIQUE (feedback_id, "position");

ALTER TABLE ONLY public.feedback_copy
    ADD CONSTRAINT uk_feedback_copy_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.feedback_decision
    ADD CONSTRAINT uk_feedback_decision_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.feedback
    ADD CONSTRAINT uk_feedback_developer UNIQUE (id, person_account_id, workspace_id);

ALTER TABLE ONLY public.feedback_response
    ADD CONSTRAINT uk_feedback_response_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.feedback_thread_resolution
    ADD CONSTRAINT uk_feedback_thread_resolution_thread UNIQUE (workspace_id, item_id, thread_ref);

ALTER TABLE ONLY public.feedback
    ADD CONSTRAINT uk_feedback_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.growth_point
    ADD CONSTRAINT uk_growth_point_origin UNIQUE (account_id, origin_instance_id, origin_portable_id);

ALTER TABLE ONLY public.growth_point
    ADD CONSTRAINT uk_growth_point_portable UNIQUE (portable_id);

ALTER TABLE ONLY public.growth_point
    ADD CONSTRAINT uk_growth_point_work UNIQUE (account_id, canonical_item_key, identity_key);

ALTER TABLE ONLY public.host_pairing
    ADD CONSTRAINT uk_host_pairing_code UNIQUE (code_hash);

ALTER TABLE ONLY public.identity_restriction
    ADD CONSTRAINT uk_identity_restriction_key UNIQUE (provider_id, provider_user_key, team_key, kind);

ALTER TABLE ONLY public.issue
    ADD CONSTRAINT uk_issue_repository_type_number UNIQUE (repository_id, issue_type, number);

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT uk_item_event_source UNIQUE (workspace_id, item_id, name, source_key);

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT uk_item_event_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.item
    ADD CONSTRAINT uk_item_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.llm_usage_event
    ADD CONSTRAINT uk_llm_usage_event_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.mentor_attempt_basis
    ADD CONSTRAINT uk_mentor_attempt_basis_owner_kind UNIQUE (account_id, owner_kind, attempt_id);

ALTER TABLE ONLY public.mentor_attempt_basis
    ADD CONSTRAINT uk_mentor_attempt_basis_team UNIQUE (team_id, workspace_id, attempt_id);

ALTER TABLE ONLY public.mentor_attempt
    ADD CONSTRAINT uk_mentor_attempt_owner UNIQUE (account_id, id);

ALTER TABLE ONLY public.mentor_attempt
    ADD CONSTRAINT uk_mentor_attempt_owner_kind UNIQUE (account_id, owner_kind, id);

ALTER TABLE ONLY public.mentor_attempt
    ADD CONSTRAINT uk_mentor_attempt_team UNIQUE (team_id, workspace_id, id);

ALTER TABLE ONLY public.mentor_attempt
    ADD CONSTRAINT uk_mentor_attempt_version UNIQUE (account_id, request_id, request_version);

ALTER TABLE ONLY public.mentor_check_in
    ADD CONSTRAINT uk_mentor_check_in_account UNIQUE (account_id, id);

ALTER TABLE ONLY public.mentor_check_in
    ADD CONSTRAINT uk_mentor_check_in_request UNIQUE (account_id, request_id);

ALTER TABLE ONLY public.mentor_effect
    ADD CONSTRAINT uk_mentor_effect_action UNIQUE (action_id);

ALTER TABLE ONLY public.mentor_effect
    ADD CONSTRAINT uk_mentor_effect_key UNIQUE (account_id, owner_kind, effect_key);

ALTER TABLE ONLY public.mentor_effect
    ADD CONSTRAINT uk_mentor_effect_owner_id UNIQUE (account_id, owner_kind, id);

ALTER TABLE ONLY public.mentor_effect
    ADD CONSTRAINT uk_mentor_effect_team_id UNIQUE (team_id, workspace_id, id);

ALTER TABLE ONLY public.mentor_effect
    ADD CONSTRAINT uk_mentor_effect_team_key UNIQUE (team_id, workspace_id, effect_key);

ALTER TABLE ONLY public.mentor_event
    ADD CONSTRAINT uk_mentor_event_key UNIQUE (binding_id, native_event_id);

ALTER TABLE ONLY public.mentor_event
    ADD CONSTRAINT uk_mentor_event_review UNIQUE (review_id, workspace_id);

ALTER TABLE ONLY public.mentor_message
    ADD CONSTRAINT uk_mentor_message_native UNIQUE (place_id, native_id);

ALTER TABLE ONLY public.mentor_message
    ADD CONSTRAINT uk_mentor_message_owner UNIQUE (account_id, id);

ALTER TABLE ONLY public.mentor_message
    ADD CONSTRAINT uk_mentor_message_place UNIQUE (account_id, place_id, id);

ALTER TABLE ONLY public.mentor_message
    ADD CONSTRAINT uk_mentor_message_request UNIQUE (request_id, kind);

ALTER TABLE ONLY public.mentor_place
    ADD CONSTRAINT uk_mentor_place_coordinates UNIQUE NULLS NOT DISTINCT (account_id, kind, workspace_id, binding_id, container_id, thread_root);

ALTER TABLE ONLY public.mentor_place
    ADD CONSTRAINT uk_mentor_place_owner UNIQUE (account_id, id);

ALTER TABLE ONLY public.mentor_request
    ADD CONSTRAINT uk_mentor_request_event UNIQUE (event_id);

ALTER TABLE ONLY public.mentor_request
    ADD CONSTRAINT uk_mentor_request_owner UNIQUE (account_id, id);

ALTER TABLE ONLY public.mentor_request
    ADD CONSTRAINT uk_mentor_request_owner_kind UNIQUE (account_id, owner_kind, id);

ALTER TABLE ONLY public.mentor_request
    ADD CONSTRAINT uk_mentor_request_source UNIQUE (account_id, source_id);

ALTER TABLE ONLY public.mentor_request
    ADD CONSTRAINT uk_mentor_request_team UNIQUE (team_id, workspace_id, id);

ALTER TABLE ONLY public.mentor_request
    ADD CONSTRAINT uk_mentor_request_work_place UNIQUE (work_place_id, workspace_id, id);

ALTER TABLE ONLY public.mentor_source
    ADD CONSTRAINT uk_mentor_source_message UNIQUE (binding_id, container_id, native_message_id);

ALTER TABLE ONLY public.mentor_source
    ADD CONSTRAINT uk_mentor_source_owner UNIQUE (account_id, id);

ALTER TABLE ONLY public.mentor_source
    ADD CONSTRAINT uk_mentor_source_owner_kind UNIQUE (account_id, owner_kind, id);

ALTER TABLE ONLY public.mentor_source
    ADD CONSTRAINT uk_mentor_source_team UNIQUE (team_id, workspace_id, id);

ALTER TABLE ONLY public.milestone
    ADD CONSTRAINT uk_milestone_number_repository UNIQUE (number, repository_id);

ALTER TABLE ONLY public.notification_subscription
    ADD CONSTRAINT uk_notification_subscription_account_kind UNIQUE (account_id, kind);

ALTER TABLE ONLY public.notification_subscription
    ADD CONSTRAINT uk_notification_subscription_token UNIQUE (unsubscribe_token);

ALTER TABLE ONLY public.outline_collection
    ADD CONSTRAINT uk_outline_collection UNIQUE (workspace_id, connection_id, collection_id);

ALTER TABLE ONLY public.outline_document
    ADD CONSTRAINT uk_outline_document UNIQUE (workspace_id, connection_id, document_id);

ALTER TABLE ONLY public.person_evidence_copy
    ADD CONSTRAINT uk_person_evidence_copy_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.practice_advice
    ADD CONSTRAINT uk_practice_advice_owner UNIQUE (id, person_account_id, workspace_id);

ALTER TABLE ONLY public.practice_advice
    ADD CONSTRAINT uk_practice_advice_practice UNIQUE (workspace_id, person_account_id, practice_id);

ALTER TABLE ONLY public.practice_advice_revision
    ADD CONSTRAINT uk_practice_advice_revision_number UNIQUE (advice_id, number);

ALTER TABLE ONLY public.practice_advice_revision
    ADD CONSTRAINT uk_practice_advice_revision_owner UNIQUE (id, person_account_id, workspace_id);

ALTER TABLE ONLY public.practice_advice_source
    ADD CONSTRAINT uk_practice_advice_source_ref UNIQUE NULLS NOT DISTINCT (revision_id, result_id, problem_id);

ALTER TABLE ONLY public.practice_group
    ADD CONSTRAINT uk_practice_group_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.practice_group
    ADD CONSTRAINT uk_practice_group_workspace_slug UNIQUE (workspace_id, slug);

ALTER TABLE ONLY public.practice_version
    ADD CONSTRAINT uk_practice_version_number UNIQUE (practice_id, number);

ALTER TABLE ONLY public.practice_version
    ADD CONSTRAINT uk_practice_version_owner UNIQUE (id, practice_id, workspace_id);

ALTER TABLE ONLY public.practice_version
    ADD CONSTRAINT uk_practice_version_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.practice
    ADD CONSTRAINT uk_practice_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.practice
    ADD CONSTRAINT uk_practice_workspace_slug UNIQUE (workspace_id, slug);

ALTER TABLE ONLY public.problem
    ADD CONSTRAINT uk_problem_key UNIQUE (result_id, key);

ALTER TABLE ONLY public.problem_lineage
    ADD CONSTRAINT uk_problem_lineage_prior UNIQUE (result_id, prior_problem_id);

ALTER TABLE ONLY public.problem_lineage
    ADD CONSTRAINT uk_problem_lineage_problem UNIQUE (result_id, workspace_id, problem_id);

ALTER TABLE ONLY public.problem
    ADD CONSTRAINT uk_problem_parent UNIQUE (id, result_id, workspace_id);

ALTER TABLE ONLY public.problem
    ADD CONSTRAINT uk_problem_position UNIQUE (result_id, "position");

ALTER TABLE ONLY public.problem
    ADD CONSTRAINT uk_problem_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.product_feedback
    ADD CONSTRAINT uk_product_feedback_rate_limit UNIQUE (account_id, submission_minute);

ALTER TABLE ONLY public.project_team_join_link
    ADD CONSTRAINT uk_project_team_join_link_token UNIQUE (token);

ALTER TABLE ONLY public.project_team_member
    ADD CONSTRAINT uk_project_team_member_account UNIQUE (team_id, account_id);

ALTER TABLE ONLY public.project_team_placement
    ADD CONSTRAINT uk_project_team_placement_key UNIQUE (workspace_id, provider_registration_id, identifier);

ALTER TABLE ONLY public.project_team_repository
    ADD CONSTRAINT uk_project_team_repository UNIQUE (team_id, repository_item_id);

ALTER TABLE ONLY public.project_team
    ADD CONSTRAINT uk_project_team_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.release_activation
    ADD CONSTRAINT uk_release_activation_rollout UNIQUE (environment, deployment_uid, revision);

ALTER TABLE ONLY public.repository_to_monitor
    ADD CONSTRAINT uk_repository_to_monitor_workspace_id UNIQUE (workspace_id, id);

ALTER TABLE ONLY public.repository_to_monitor
    ADD CONSTRAINT uk_repository_to_monitor_workspace_name UNIQUE (workspace_id, name_with_owner);

ALTER TABLE ONLY public.repository_to_monitor
    ADD CONSTRAINT uk_repository_to_monitor_workspace_native_id UNIQUE (workspace_id, native_id);

ALTER TABLE ONLY public.research_disclosure_subject
    ADD CONSTRAINT uk_research_disclosure_subject_account UNIQUE (disclosure_id, account_id);

ALTER TABLE ONLY public.research_disclosure_subject
    ADD CONSTRAINT uk_research_disclosure_subject_key UNIQUE (disclosure_id, participant_key);

ALTER TABLE ONLY public.research_disclosure
    ADD CONSTRAINT uk_research_disclosure_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.resource_reader
    ADD CONSTRAINT uk_resource_reader_monitor_reader UNIQUE (repository_to_monitor_id, workspace_id, provider_id, reader_native_id);

ALTER TABLE ONLY public.result
    ADD CONSTRAINT uk_result_assignment UNIQUE (id, practice_id, item_id, workspace_id);

ALTER TABLE ONLY public.result
    ADD CONSTRAINT uk_result_developer UNIQUE (id, person_account_id, workspace_id);

ALTER TABLE ONLY public.result_mark
    ADD CONSTRAINT uk_result_mark_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.result
    ADD CONSTRAINT uk_result_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.review_attempt_input
    ADD CONSTRAINT uk_review_attempt_input_path UNIQUE (job_id, attempt, run_id, path);

ALTER TABLE ONLY public.review_batch_target
    ADD CONSTRAINT uk_review_batch_target_tenant UNIQUE (batch_id, item_id, workspace_id);

ALTER TABLE ONLY public.review_batch
    ADD CONSTRAINT uk_review_batch_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.review_composition_basis
    ADD CONSTRAINT uk_review_composition_basis_workspace UNIQUE (job_id, workspace_id);

ALTER TABLE ONLY public.review_item
    ADD CONSTRAINT uk_review_item_workspace UNIQUE (review_id, practice_id, item_id, workspace_id);

ALTER TABLE ONLY public.review_job
    ADD CONSTRAINT uk_review_job_handed_off_run UNIQUE (handed_off_run_id, workspace_id);

ALTER TABLE ONLY public.review_job
    ADD CONSTRAINT uk_review_job_run UNIQUE (run_id, workspace_id);

ALTER TABLE ONLY public.review_job
    ADD CONSTRAINT uk_review_job_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.review_practice
    ADD CONSTRAINT uk_review_practice_tenant UNIQUE (review_id, practice_id, workspace_id);

ALTER TABLE ONLY public.review
    ADD CONSTRAINT uk_review_request UNIQUE (workspace_id, request_key);

ALTER TABLE ONLY public.review_schedule
    ADD CONSTRAINT uk_review_schedule_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.review_schedule
    ADD CONSTRAINT uk_review_schedule_workspace_kind UNIQUE (workspace_id, kind);

ALTER TABLE ONLY public.review_setup
    ADD CONSTRAINT uk_review_setup_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.review
    ADD CONSTRAINT uk_review_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.slack_channel_consent_event
    ADD CONSTRAINT uk_slack_channel_consent_event_tenant UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.slack_message
    ADD CONSTRAINT uk_slack_message UNIQUE (workspace_id, slack_channel_id, slack_ts);

ALTER TABLE ONLY public.slack_message
    ADD CONSTRAINT uk_slack_message_tenant UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.slack_monitored_channel
    ADD CONSTRAINT uk_slack_monitored_channel UNIQUE (workspace_id, slack_channel_id);

ALTER TABLE ONLY public.slack_personal_context_grant
    ADD CONSTRAINT uk_slack_personal_context_grant_binding UNIQUE (account_id, connection_id);

ALTER TABLE ONLY public.slack_thread
    ADD CONSTRAINT uk_slack_thread UNIQUE (workspace_id, slack_channel_id, slack_thread_ts);

ALTER TABLE ONLY public.slack_thread
    ADD CONSTRAINT uk_slack_thread_tenant UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.team_advice_decision_source
    ADD CONSTRAINT uk_team_advice_decision_source_ref UNIQUE (revision_id, decision_id);

ALTER TABLE ONLY public.team_advice
    ADD CONSTRAINT uk_team_advice_practice UNIQUE (workspace_id, team_id, practice_id);

ALTER TABLE ONLY public.team_advice_revision
    ADD CONSTRAINT uk_team_advice_revision_number UNIQUE (advice_id, number);

ALTER TABLE ONLY public.team_advice_revision
    ADD CONSTRAINT uk_team_advice_revision_team UNIQUE (id, team_id, workspace_id);

ALTER TABLE ONLY public.team_advice_source
    ADD CONSTRAINT uk_team_advice_source_ref UNIQUE NULLS NOT DISTINCT (revision_id, result_id, problem_id);

ALTER TABLE ONLY public.team_advice
    ADD CONSTRAINT uk_team_advice_team UNIQUE (id, team_id, workspace_id);

ALTER TABLE ONLY public.team_context
    ADD CONSTRAINT uk_team_context_version UNIQUE (version_id, workspace_id);

ALTER TABLE ONLY public.team_decision
    ADD CONSTRAINT uk_team_decision_supersedes UNIQUE (supersedes_id);

ALTER TABLE ONLY public.team_decision
    ADD CONSTRAINT uk_team_decision_team UNIQUE (id, team_id, workspace_id);

ALTER TABLE ONLY public.team_element
    ADD CONSTRAINT uk_team_element_id UNIQUE (snapshot_id, element_id);

ALTER TABLE ONLY public.team_element
    ADD CONSTRAINT uk_team_element_line UNIQUE (snapshot_id, first_line);

ALTER TABLE ONLY public.team_item_version
    ADD CONSTRAINT uk_team_item_version_request UNIQUE (item_id, request_key);

ALTER TABLE ONLY public.team_item_version
    ADD CONSTRAINT uk_team_item_version_sequence UNIQUE (item_id, sequence_number);

ALTER TABLE ONLY public.team_item_version
    ADD CONSTRAINT uk_team_item_version_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.team_item
    ADD CONSTRAINT uk_team_item_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.team_message
    ADD CONSTRAINT uk_team_message_seq UNIQUE (thread_id, seq);

ALTER TABLE ONLY public.team_message
    ADD CONSTRAINT uk_team_message_team UNIQUE (id, team_id, workspace_id);

ALTER TABLE ONLY public.team
    ADD CONSTRAINT uk_team_provider_organization_slug UNIQUE (provider_id, organization, slug);

ALTER TABLE ONLY public.team_result
    ADD CONSTRAINT uk_team_result_team UNIQUE (result_id, team_id, workspace_id);

ALTER TABLE ONLY public.team_snapshot
    ADD CONSTRAINT uk_team_snapshot_key UNIQUE (version_id, snapshot_key);

ALTER TABLE ONLY public.team_snapshot
    ADD CONSTRAINT uk_team_snapshot_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.team_thread
    ADD CONSTRAINT uk_team_thread_review UNIQUE (review_id);

ALTER TABLE ONLY public.team_thread
    ADD CONSTRAINT uk_team_thread_team UNIQUE (id, team_id, workspace_id);

ALTER TABLE ONLY public.work_place_handoff
    ADD CONSTRAINT uk_work_place_handoff_review UNIQUE (workspace_id, review_id);

ALTER TABLE ONLY public.workspace_model_assignment
    ADD CONSTRAINT uk_workspace_model_assignment_purpose_tier UNIQUE (workspace_id, purpose, data_handling_tier);

ALTER TABLE ONLY public.commit_contributor
    ADD CONSTRAINT uq_commit_contributor_commit_email_role UNIQUE (commit_id, email, role);

ALTER TABLE ONLY public.connection
    ADD CONSTRAINT uq_connection UNIQUE (workspace_id, kind, instance_key);

ALTER TABLE ONLY public.connection_provider_repair
    ADD CONSTRAINT uq_connection_provider_repair UNIQUE (workspace_id, connection_id, repair_id);

ALTER TABLE ONLY public.git_commit
    ADD CONSTRAINT uq_git_commit_sha_repository UNIQUE (sha, repository_id);

ALTER TABLE ONLY public.identity_provider
    ADD CONSTRAINT uq_identity_provider_type_server_url UNIQUE (type, server_url);

ALTER TABLE ONLY public.issue_comment
    ADD CONSTRAINT uq_issue_comment_provider_native_id UNIQUE (provider_id, native_id);

ALTER TABLE ONLY public.issue
    ADD CONSTRAINT uq_issue_provider_type_native_id UNIQUE (provider_id, issue_type, native_id);

ALTER TABLE ONLY public.issue_type
    ADD CONSTRAINT uq_issue_type_organization_native_id UNIQUE (organization_id, native_id);

ALTER TABLE ONLY public.issued_jwt
    ADD CONSTRAINT uq_issued_jwt_refresh_token_hash UNIQUE (refresh_token_hash);

ALTER TABLE ONLY public.label
    ADD CONSTRAINT uq_label_provider_native_id UNIQUE (provider_id, native_id);

ALTER TABLE ONLY public.label
    ADD CONSTRAINT uq_label_repository_name UNIQUE (repository_id, name);

ALTER TABLE ONLY public.login_provider
    ADD CONSTRAINT uq_login_provider_registration_id UNIQUE (registration_id);

ALTER TABLE ONLY public.login_provider
    ADD CONSTRAINT uq_login_provider_type_base_url UNIQUE (type, base_url);

ALTER TABLE ONLY public.milestone
    ADD CONSTRAINT uq_milestone_provider_native_id UNIQUE (provider_id, native_id);

ALTER TABLE ONLY public.organization
    ADD CONSTRAINT uq_organization_provider_login UNIQUE (provider_id, login);

ALTER TABLE ONLY public.organization
    ADD CONSTRAINT uq_organization_provider_native_id UNIQUE (provider_id, native_id);

ALTER TABLE ONLY public.person_data_external_removal
    ADD CONSTRAINT uq_person_data_external_removal_request_removal UNIQUE (request_id, removal_id);

ALTER TABLE ONLY public.person_data_reply_deletion
    ADD CONSTRAINT uq_person_data_reply_deletion_request_locator UNIQUE (request_id, locator);

ALTER TABLE ONLY public.pull_request_review_comment
    ADD CONSTRAINT uq_pr_review_comment_provider_native_id UNIQUE (provider_id, native_id);

ALTER TABLE ONLY public.pull_request_review
    ADD CONSTRAINT uq_pr_review_provider_native_id UNIQUE (provider_id, native_id);

ALTER TABLE ONLY public.pull_request_review_thread
    ADD CONSTRAINT uq_pr_review_thread_provider_native_id UNIQUE (provider_id, native_id);

ALTER TABLE ONLY public.pull_request_review_thread
    ADD CONSTRAINT uq_pr_review_thread_root_comment UNIQUE (root_comment_id);

ALTER TABLE ONLY public.provider_resource_repair
    ADD CONSTRAINT uq_provider_resource_repair_identity UNIQUE (identity_hash);

ALTER TABLE ONLY public.repository
    ADD CONSTRAINT uq_repository_provider_name_with_owner UNIQUE (provider_id, name_with_owner);

ALTER TABLE ONLY public.repository
    ADD CONSTRAINT uq_repository_provider_native_id UNIQUE (provider_id, native_id);

ALTER TABLE ONLY public.team
    ADD CONSTRAINT uq_team_provider_native_id UNIQUE (provider_id, native_id);

ALTER TABLE ONLY public."user"
    ADD CONSTRAINT uq_user_provider_native_id UNIQUE (provider_id, native_id);

ALTER TABLE ONLY public.usage_release
    ADD CONSTRAINT "usage_releasePK" PRIMARY KEY (period_start);

ALTER TABLE ONLY public."user"
    ADD CONSTRAINT user_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.connection
    ADD CONSTRAINT ux_connection_id_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.fx_rate
    ADD CONSTRAINT ux_fx_rate_date UNIQUE (rate_date);

ALTER TABLE ONLY public.llm_call_pool
    ADD CONSTRAINT ux_llm_call_pool_slug UNIQUE (slug);

ALTER TABLE ONLY public.llm_connection
    ADD CONSTRAINT ux_llm_connection_slug UNIQUE (slug);

ALTER TABLE ONLY public.llm_model
    ADD CONSTRAINT ux_llm_model_connection_slug UNIQUE (connection_id, slug);

ALTER TABLE ONLY public.llm_model
    ADD CONSTRAINT ux_llm_model_connection_upstream UNIQUE (connection_id, upstream_model_id);

ALTER TABLE ONLY public.workspace_llm_connection
    ADD CONSTRAINT ux_ws_llm_connection_id_ws UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.workspace_llm_connection
    ADD CONSTRAINT ux_ws_llm_connection_ws_slug UNIQUE (workspace_id, slug);

ALTER TABLE ONLY public.workspace_llm_model
    ADD CONSTRAINT ux_ws_llm_model_connection_upstream UNIQUE (connection_id, upstream_model_id);

ALTER TABLE ONLY public.workspace_llm_model
    ADD CONSTRAINT ux_ws_llm_model_id_ws UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.workspace_llm_model
    ADD CONSTRAINT ux_ws_llm_model_ws_slug UNIQUE (workspace_id, slug);

ALTER TABLE ONLY public.work_copy_generation
    ADD CONSTRAINT "work_copy_generationPK" PRIMARY KEY (workspace_id, copy_lane);

ALTER TABLE ONLY public.work_place_handoff
    ADD CONSTRAINT "work_place_handoffPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.workspace
    ADD CONSTRAINT "workspacePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.workspace_namespace_erasure_connection
    ADD CONSTRAINT "workspace_namespace_erasure_connectionPK" PRIMARY KEY (connection_id, workspace_id);

ALTER TABLE ONLY public.workspace_onboarding_settings
    ADD CONSTRAINT "workspace_onboarding_settingsPK" PRIMARY KEY (workspace_id);

ALTER TABLE ONLY public.workspace_practice_repository
    ADD CONSTRAINT "workspace_practice_repositoryPK" PRIMARY KEY (workspace_id);

ALTER TABLE ONLY public.workspace_slug_history
    ADD CONSTRAINT "workspace_slug_historyPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.workspace_slug_reservation
    ADD CONSTRAINT "workspace_slug_reservationPK" PRIMARY KEY (slug);

ALTER TABLE ONLY public.workspace_team_label_filter
    ADD CONSTRAINT "workspace_team_label_filterPK" PRIMARY KEY (label_id, team_id, workspace_id);

ALTER TABLE ONLY public.workspace_team_repository_settings
    ADD CONSTRAINT "workspace_team_repository_settingsPK" PRIMARY KEY (repository_id, team_id, workspace_id);

ALTER TABLE ONLY public.workspace_team_settings
    ADD CONSTRAINT "workspace_team_settingsPK" PRIMARY KEY (team_id, workspace_id);

CREATE INDEX ix_auth_event_account_occurred ON ONLY public.auth_event USING btree (account_id, occurred_at DESC) WHERE (account_id IS NOT NULL);

CREATE INDEX idx_auth_event_acting_account_id ON ONLY public.auth_event USING btree (acting_account_id);

CREATE INDEX ix_auth_event_failure_ip ON ONLY public.auth_event USING btree (ip_inet) WHERE ((result)::text = 'FAILURE'::text);

CREATE INDEX ix_auth_event_occurred ON ONLY public.auth_event USING btree (occurred_at);

CREATE INDEX ix_auth_event_viewed_account_occurred ON ONLY public.auth_event USING btree (viewed_account_id, occurred_at) WHERE (viewed_account_id IS NOT NULL);

CREATE INDEX idx_auth_event_viewed_actor_id ON ONLY public.auth_event USING btree (viewed_actor_id);

CREATE INDEX event_publication_by_completion_date_idx ON public.event_publication USING btree (completion_date);

CREATE INDEX event_publication_serialized_event_hash_idx ON public.event_publication USING hash (serialized_event);

CREATE INDEX idx_activity_event_actor_occurred ON public.activity_event USING btree (actor_id, occurred_at DESC);

CREATE INDEX idx_activity_event_repository_id ON public.activity_event USING btree (repository_id);

CREATE INDEX idx_activity_event_target ON public.activity_event USING btree (target_id, target_type);

CREATE INDEX idx_activity_event_workspace_actor_occurred ON public.activity_event USING btree (workspace_id, actor_id, occurred_at DESC);

CREATE INDEX idx_activity_event_workspace_covering ON public.activity_event USING btree (workspace_id, occurred_at) INCLUDE (actor_id, event_type, target_type, target_id, repository_id);

CREATE INDEX idx_activity_event_workspace_target ON public.activity_event USING btree (workspace_id, target_type, target_id);

CREATE INDEX idx_agent_action_due ON public.agent_action USING btree (next_attempt_at, id) WHERE ((state)::text = 'ADMITTED'::text);

CREATE INDEX idx_agent_action_ended ON public.agent_action USING btree (ended_at) WHERE (ended_at IS NOT NULL);

CREATE INDEX idx_agent_action_expiring ON public.agent_action USING btree (expires_at) WHERE (((state)::text = ANY ((ARRAY['PROPOSED'::character varying, 'ADMITTED'::character varying])::text[])) AND (expires_at IS NOT NULL));

CREATE INDEX idx_agent_action_key_prefix ON public.agent_action USING btree (workspace_id, idempotency_key COLLATE "C");

CREATE INDEX idx_agent_action_lane ON public.agent_action USING btree (lane_key, id);

CREATE INDEX idx_agent_action_leased ON public.agent_action USING btree (leased_until) WHERE ((state)::text = 'EXECUTING'::text);

CREATE INDEX idx_agent_action_native_recipient_subject ON public.agent_action USING btree (((native_recipient ->> 'subject'::text))) WHERE (native_recipient IS NOT NULL);

CREATE INDEX idx_agent_action_restore_pending ON public.agent_action USING btree (check_after, id) WHERE ((restore_outcome)::text = 'PENDING'::text);

CREATE INDEX idx_agent_action_subject_account ON public.agent_action USING btree (subject_account_id);

CREATE INDEX idx_agent_action_work_copy_unresolved ON public.agent_action USING btree (lane_key, ended_at) WHERE (((state)::text = 'UNCERTAIN'::text) AND (write_started_at IS NOT NULL) AND (uncertainty_resolution IS NULL) AND ((kind)::text = ANY ((ARRAY['DELIVER_FEEDBACK'::character varying, 'EDIT_FEEDBACK'::character varying])::text[])));

CREATE INDEX idx_agent_run_leased_until ON public.agent_run USING btree (leased_until) WHERE ((state)::text = 'LEASED'::text);

CREATE INDEX idx_agent_run_queued ON public.agent_run USING btree (available_at) WHERE ((state)::text = 'QUEUED'::text);

CREATE INDEX idx_agent_run_report ON public.agent_run USING btree (split_part((concurrency_key)::text, ':'::text, 2)) WHERE ((kind)::text = 'DRAFT_REPORT'::text);

CREATE INDEX idx_agent_run_subject ON public.agent_run USING btree (workspace_id, concurrency_key, created_at) WHERE ((state)::text <> 'ENDED'::text);

CREATE INDEX idx_agent_sandbox_state ON public.agent_sandbox USING btree (state, last_used_at);

CREATE INDEX idx_basis_advice_edge_revision ON public.basis_advice_edge USING btree (revision_id, workspace_id);

CREATE INDEX idx_basis_edge_source ON public.basis_edge USING btree (source_id, workspace_id);

CREATE INDEX idx_basis_source_edge_source ON public.basis_source_edge USING btree (workspace_id, source_kind, source_id);

CREATE INDEX idx_basis_source_edge_turn ON public.basis_source_edge USING btree (turn_id, workspace_id);

CREATE INDEX idx_card_command_copy_feedback ON public.card_command USING btree (copy_feedback_id, workspace_id);

CREATE INDEX idx_card_command_feedback ON public.card_command USING btree (feedback_id, workspace_id);

CREATE INDEX idx_card_command_workspace ON public.card_command USING btree (workspace_id);

CREATE INDEX idx_commit_contributor_user_id ON public.commit_contributor USING btree (user_id);

CREATE INDEX idx_commit_file_change_commit_id ON public.commit_file_change USING btree (commit_id);

CREATE INDEX idx_commit_identity_change_changed_at ON public.commit_identity_change USING btree (changed_at);

CREATE INDEX idx_commit_identity_change_new_user ON public.commit_identity_change USING btree (new_user_id);

CREATE INDEX idx_commit_identity_change_old_user ON public.commit_identity_change USING btree (old_user_id);

CREATE INDEX idx_commit_identity_resolution_commit ON public.commit_identity_resolution USING btree (commit_id);

CREATE INDEX idx_commit_identity_resolution_contributor ON public.commit_identity_resolution USING btree (contributor_id);

CREATE INDEX idx_commit_identity_resolution_queue ON public.commit_identity_resolution USING btree (state, attempts, id);

CREATE INDEX idx_commit_identity_resolution_repository ON public.commit_identity_resolution USING btree (repository_id);

CREATE INDEX idx_commit_pull_request_pr_id ON public.commit_pull_request USING btree (pull_request_id);

CREATE INDEX idx_composer_transcript_part_claim ON public.composer_transcript_part USING btree (run_id, workspace_id, lease_epoch, kind, digest);

CREATE INDEX idx_connection_audit_connection_workspace ON public.connection_audit USING btree (connection_id, workspace_id);

CREATE INDEX idx_conversation_entry_basis ON public.conversation_entry USING btree (basis_id);

CREATE INDEX idx_conversation_entry_turn ON public.conversation_entry USING btree (turn_id);

CREATE INDEX idx_conversation_entry_workspace_surface ON public.conversation_entry USING btree (workspace_id, surface);

CREATE INDEX idx_conversation_parent ON public.conversation USING btree (parent_conversation_id);

CREATE INDEX idx_conversation_slack ON public.conversation USING btree (slack_user_id, slack_team_id) WHERE (slack_user_id IS NOT NULL);

CREATE INDEX idx_conversation_turn_conversation_status ON public.conversation_turn USING btree (conversation_id, status);

CREATE INDEX idx_conversation_turn_status_created ON public.conversation_turn USING btree (status, created_at);

CREATE INDEX idx_conversation_turn_status_queued ON public.conversation_turn USING btree (status, queued_at);

CREATE INDEX idx_conversation_turn_workspace_surface ON public.conversation_turn USING btree (workspace_id, surface);

CREATE INDEX idx_conversation_workspace_account ON public.conversation USING btree (workspace_id, account_id);

CREATE INDEX idx_feedback_basis_order ON public.feedback_basis USING btree (feedback_id, ordinal, id);

CREATE INDEX idx_feedback_basis_problem ON public.feedback_basis USING btree (problem_id) WHERE (problem_id IS NOT NULL);

CREATE INDEX idx_feedback_basis_result ON public.feedback_basis USING btree (result_id, workspace_id);

CREATE INDEX idx_feedback_basis_workspace_id ON public.feedback_basis USING btree (workspace_id);

CREATE INDEX idx_feedback_copied_identity_feedback ON public.feedback_copied_identity USING btree (feedback_id, workspace_id);

CREATE INDEX idx_feedback_copied_identity_person ON public.feedback_copied_identity USING btree (provider_type, provider_origin, subject);

CREATE INDEX idx_feedback_copy_conversation_entry ON public.feedback_copy USING btree (conversation_entry_id) WHERE (conversation_entry_id IS NOT NULL);

CREATE INDEX idx_feedback_copy_conversation_turn ON public.feedback_copy USING btree (conversation_turn_id) WHERE (conversation_turn_id IS NOT NULL);

CREATE INDEX idx_feedback_copy_external ON public.feedback_copy USING btree (external_ref) WHERE (external_ref IS NOT NULL);

CREATE INDEX idx_feedback_copy_workspace_id ON public.feedback_copy USING btree (workspace_id);

CREATE INDEX idx_feedback_decision_actor ON public.feedback_decision USING btree (actor_account_id) WHERE (actor_account_id IS NOT NULL);

CREATE INDEX idx_feedback_decision_latest ON public.feedback_decision USING btree (feedback_id, decided_at DESC, id DESC);

CREATE INDEX idx_feedback_item ON public.feedback USING btree (workspace_id, item_id, destination, created_at DESC) WHERE (item_id IS NOT NULL);

CREATE INDEX idx_feedback_ready ON public.feedback USING btree (workspace_id, destination, created_at, id) WHERE ((state)::text = ANY (ARRAY[('READY'::character varying)::text, ('AWAITING_APPROVAL'::character varying)::text]));

CREATE INDEX idx_feedback_recipient ON public.feedback USING btree (workspace_id, person_account_id, destination, created_at DESC, id DESC);

CREATE INDEX idx_feedback_replaces ON public.feedback USING btree (replaces_id) WHERE (replaces_id IS NOT NULL);

CREATE INDEX idx_feedback_response_latest ON public.feedback_response USING btree (feedback_id, created_at DESC, id DESC);

CREATE INDEX idx_feedback_review ON public.feedback USING btree (workspace_id, review_id, destination, person_account_id);

CREATE INDEX idx_feedback_thread_resolution_copy ON public.feedback_thread_resolution USING btree (copy_id, workspace_id);

CREATE INDEX idx_git_commit_author_id ON public.git_commit USING btree (author_id);

CREATE INDEX idx_git_commit_authored_at ON public.git_commit USING btree (authored_at);

CREATE INDEX idx_git_commit_committer_id ON public.git_commit USING btree (committer_id);

CREATE INDEX idx_git_commit_repository_id ON public.git_commit USING btree (repository_id);

CREATE INDEX idx_git_commit_unresolved_author_email ON public.git_commit USING btree (repository_id, author_email) WHERE ((author_id IS NULL) AND (author_email IS NOT NULL));

CREATE INDEX idx_git_commit_unresolved_committer_email ON public.git_commit USING btree (repository_id, committer_email) WHERE ((committer_id IS NULL) AND (committer_email IS NOT NULL));

CREATE INDEX idx_github_installation_request_decided_by ON public.github_installation_request USING btree (decided_by_account_id);

CREATE INDEX idx_github_installation_request_workspace ON public.github_installation_request USING btree (workspace_id);

CREATE INDEX idx_growth_point_work_ref ON public.growth_point USING btree (work_ref, workspace_id);

CREATE INDEX idx_growth_point_workspace ON public.growth_point USING btree (workspace_id, account_id);

CREATE INDEX idx_host_pairing_approved_account ON public.host_pairing USING btree (approved_account_id);

CREATE INDEX idx_identity_account ON public.identity USING btree (account_id);

CREATE INDEX idx_identity_active_identifier ON public.identity USING btree (provider_id, identifier) WHERE ((disabled_at IS NULL) AND (identifier IS NOT NULL));

CREATE INDEX idx_issue_assignee_user_id ON public.issue_assignee USING btree (user_id);

CREATE INDEX idx_issue_author_id ON public.issue USING btree (author_id);

CREATE INDEX idx_issue_blocking_blocking_id ON public.issue_blocking USING btree (blocking_issue_id);

CREATE INDEX idx_issue_comment_author_id ON public.issue_comment USING btree (author_id);

CREATE INDEX idx_issue_comment_created_at ON public.issue_comment USING btree (created_at);

CREATE INDEX idx_issue_comment_issue ON public.issue_comment USING btree (issue_id, id);

CREATE INDEX idx_issue_issue_type_id ON public.issue USING btree (issue_type_id);

CREATE INDEX idx_issue_label_label_id ON public.issue_label USING btree (label_id);

CREATE INDEX idx_issue_merged_by_id ON public.issue USING btree (merged_by_id);

CREATE INDEX idx_issue_milestone_id ON public.issue USING btree (milestone_id);

CREATE INDEX idx_issue_parent_issue_id ON public.issue USING btree (parent_issue_id);

CREATE INDEX idx_issue_state ON public.issue USING btree (state);

CREATE INDEX idx_item_event_actor_user_id ON public.item_event USING btree (actor_user_id);

CREATE INDEX idx_item_event_evidence_expiry ON public.item_event USING btree (evidence_expires_at);

CREATE INDEX idx_item_event_queue ON public.item_event USING btree (state, retry_at, id) WHERE ((state)::text = ANY (ARRAY[('RECORDED'::character varying)::text, ('WAITING'::character varying)::text]));

CREATE INDEX idx_item_event_request_quota ON public.item_event USING btree (workspace_id, requested_by_id, occurred_at DESC) WHERE (requested_by_id IS NOT NULL);

CREATE INDEX idx_item_event_requested_by_id ON public.item_event USING btree (requested_by_id);

CREATE INDEX idx_item_event_trace ON public.item_event USING btree (workspace_id, item_id, occurred_at DESC, id);

CREATE INDEX idx_item_parent_active ON public.item USING btree (workspace_id, parent_id, id) WHERE (removed_at IS NULL);

CREATE INDEX idx_item_provider_source ON public.item USING btree (kind, source_id) WHERE (source_id IS NOT NULL);

CREATE INDEX idx_llm_call_permit_pool ON public.llm_call_permit USING btree (pool_id);

CREATE INDEX idx_llm_model_grant_workspace ON public.llm_model_workspace_grant USING btree (workspace_id);

CREATE INDEX idx_llm_model_price_model_from ON public.llm_model_price USING btree (model_id, effective_from);

CREATE INDEX idx_llm_usage_action ON public.llm_usage_event USING btree (action_id);

CREATE INDEX idx_llm_usage_occurred_at ON public.llm_usage_event USING btree (occurred_at);

CREATE INDEX idx_llm_usage_payer ON public.llm_usage_event USING btree (payer_account_id) WHERE (payer_account_id IS NOT NULL);

CREATE INDEX idx_llm_usage_personal ON public.llm_usage_event USING btree (occurred_at, payer_account_id) WHERE ((source_type)::text = 'PERSONAL_CONVERSATION'::text);

CREATE INDEX idx_llm_usage_review ON public.llm_usage_event USING btree (workspace_id, review_id, occurred_at) WHERE (review_id IS NOT NULL);

CREATE INDEX idx_llm_usage_run ON public.llm_usage_event USING btree (run_id, workspace_id, lease_epoch);

CREATE INDEX idx_llm_usage_runless_open ON public.llm_usage_event USING btree (settle_after) WHERE (((call_state)::text = 'OPEN'::text) AND (run_id IS NULL));

CREATE INDEX idx_llm_usage_unpriced ON public.llm_usage_event USING btree (occurred_at, id) WHERE (((pricing_state)::text = 'UNPRICED'::text) AND ((measurement_verification)::text = 'VERIFIED'::text) AND (unreported_calls = 0));

CREATE INDEX idx_llm_usage_ws_time ON public.llm_usage_event USING btree (workspace_id, occurred_at);

CREATE INDEX idx_membership_review_scope ON public.membership USING btree (workspace_id, account_id) WHERE ((left_at IS NULL) AND review_selected);

CREATE INDEX idx_membership_workspace_account ON public.membership USING btree (workspace_id, account_id);

CREATE INDEX idx_mentor_attempt_basis_edge_basis ON public.mentor_attempt_basis_edge USING btree (account_id, owner_kind, attempt_id);

CREATE INDEX idx_mentor_attempt_basis_edge_team ON public.mentor_attempt_basis_edge USING btree (team_id, workspace_id, attempt_id);

CREATE INDEX idx_mentor_attempt_due ON public.mentor_attempt USING btree (account_id, work_class, state, due_at);

CREATE INDEX idx_mentor_attempt_request ON public.mentor_attempt USING btree (account_id, request_id, owner_kind);

CREATE INDEX idx_mentor_attempt_team_due ON public.mentor_attempt USING btree (team_id, work_class, state, due_at);

CREATE INDEX idx_mentor_attempt_team_request ON public.mentor_attempt USING btree (team_id, workspace_id, request_id);

CREATE INDEX idx_mentor_attempt_work_place_request ON public.mentor_attempt USING btree (work_place_id, workspace_id, request_id);

CREATE INDEX idx_mentor_check_in_goal ON public.mentor_check_in USING btree (account_id, goal_id);

CREATE INDEX idx_mentor_effect_original ON public.mentor_effect USING btree (account_id, owner_kind, retracts_effect_id);

CREATE INDEX idx_mentor_effect_request ON public.mentor_effect USING btree (account_id, owner_kind, request_id);

CREATE INDEX idx_mentor_effect_team_original ON public.mentor_effect USING btree (team_id, workspace_id, retracts_effect_id);

CREATE INDEX idx_mentor_effect_team_request ON public.mentor_effect USING btree (team_id, workspace_id, request_id);

CREATE INDEX idx_mentor_effect_workspace ON public.mentor_effect USING btree (workspace_id);

CREATE INDEX idx_mentor_event_request ON public.mentor_event USING btree (account_id, request_id, owner_kind);

CREATE INDEX idx_mentor_event_source ON public.mentor_event USING btree (account_id, source_id, owner_kind);

CREATE INDEX idx_mentor_event_team_request ON public.mentor_event USING btree (team_id, workspace_id, request_id);

CREATE INDEX idx_mentor_event_team_source ON public.mentor_event USING btree (team_id, workspace_id, source_id);

CREATE INDEX idx_mentor_event_work_place_request ON public.mentor_event USING btree (work_place_id, workspace_id, request_id);

CREATE INDEX idx_mentor_message_parent ON public.mentor_message USING btree (account_id, place_id, parent_message_id);

CREATE INDEX idx_mentor_message_place ON public.mentor_message USING btree (account_id, place_id, created_at);

CREATE INDEX idx_mentor_message_request ON public.mentor_message USING btree (account_id, owner_kind, request_id);

CREATE INDEX idx_mentor_place_workspace ON public.mentor_place USING btree (workspace_id);

CREATE INDEX idx_mentor_request_source ON public.mentor_request USING btree (account_id, source_id, owner_kind);

CREATE INDEX idx_mentor_request_team_source ON public.mentor_request USING btree (team_id, workspace_id, source_id);

CREATE INDEX idx_mentor_source_review ON public.mentor_source USING btree (review_id, workspace_id);

CREATE INDEX idx_mentor_source_workspace ON public.mentor_source USING btree (workspace_id);

CREATE INDEX idx_mentor_team_owner_workspace ON public.mentor_team_owner USING btree (workspace_id);

CREATE INDEX idx_milestone_creator_id ON public.milestone USING btree (creator_id);

CREATE INDEX idx_milestone_repository_id ON public.milestone USING btree (repository_id);

CREATE INDEX idx_notification_subscription_delivery ON public.notification_subscription USING btree (kind, enabled, account_id);

CREATE INDEX idx_oauth_state_nonce_connection ON public.oauth_state_nonce USING btree (connection_id, workspace_id);

CREATE INDEX idx_organization_membership_user_id ON public.organization_membership USING btree (user_id);

CREATE INDEX idx_person_data_request_state ON public.person_data_request USING btree (state);

CREATE INDEX idx_person_evidence_copy_job ON public.person_evidence_copy USING btree (job_id);

CREATE INDEX idx_person_evidence_copy_retention ON public.person_evidence_copy USING btree (state, created_at);

CREATE INDEX idx_personal_model_assignment_model ON public.personal_model_assignment USING btree (llm_model_id);

CREATE INDEX idx_pr_review_author_id ON public.pull_request_review USING btree (author_id);

CREATE INDEX idx_pr_review_pull_request_id ON public.pull_request_review USING btree (pull_request_id);

CREATE INDEX idx_pr_review_submitted_at ON public.pull_request_review USING btree (submitted_at);

CREATE INDEX idx_practice_advice_person ON public.practice_advice USING btree (person_account_id);

CREATE INDEX idx_practice_advice_practice ON public.practice_advice USING btree (practice_id, workspace_id);

CREATE INDEX idx_practice_advice_receipt_advice ON public.practice_advice_receipt USING btree (advice_id, person_account_id, workspace_id);

CREATE INDEX idx_practice_advice_revision_advice ON public.practice_advice_revision USING btree (advice_id, person_account_id, workspace_id);

CREATE INDEX idx_practice_advice_source_problem ON public.practice_advice_source USING btree (problem_id, result_id, workspace_id);

CREATE INDEX idx_practice_advice_source_result ON public.practice_advice_source USING btree (result_id, person_account_id, workspace_id);

CREATE INDEX idx_practice_advice_source_revision ON public.practice_advice_source USING btree (revision_id, person_account_id, workspace_id);

CREATE INDEX idx_practice_catalog_slug ON public.practice USING btree (catalog_slug) WHERE (catalog_slug IS NOT NULL);

CREATE INDEX idx_practice_group_catalog_slug ON public.practice_group USING btree (catalog_slug) WHERE (catalog_slug IS NOT NULL);

CREATE INDEX idx_practice_group_order ON public.practice USING btree (workspace_id, group_id, "position", id);

CREATE INDEX idx_practice_kind ON public.practice USING btree (workspace_id, kind);

CREATE INDEX idx_practice_version_creator ON public.practice_version USING btree (created_by_account_id) WHERE (created_by_account_id IS NOT NULL);

CREATE INDEX idx_problem_lineage_prior ON public.problem_lineage USING btree (prior_result_id, workspace_id, prior_problem_id);

CREATE INDEX idx_problem_report ON public.problem USING btree (workspace_id, result_id, "position");

CREATE INDEX idx_product_feedback_consent_account ON public.product_feedback_consent USING btree (account_id, created_at);

CREATE INDEX idx_product_feedback_created_at ON public.product_feedback USING btree (created_at);

CREATE INDEX idx_product_feedback_filing_state ON public.product_feedback_filing USING btree (state, next_attempt_at);

CREATE INDEX idx_project_team_join_link_team ON public.project_team_join_link USING btree (team_id, workspace_id);

CREATE INDEX idx_project_team_member_account ON public.project_team_member USING btree (account_id, workspace_id);

CREATE INDEX idx_project_team_member_team ON public.project_team_member USING btree (team_id, workspace_id);

CREATE INDEX idx_project_team_placement_applied ON public.project_team_placement USING btree (applied_account_id) WHERE (applied_account_id IS NOT NULL);

CREATE INDEX idx_project_team_placement_pending ON public.project_team_placement USING btree (provider_registration_id, identifier) WHERE (applied_at IS NULL);

CREATE INDEX idx_project_team_placement_team ON public.project_team_placement USING btree (team_id, workspace_id);

CREATE INDEX idx_project_team_repository_item ON public.project_team_repository USING btree (repository_item_id, workspace_id);

CREATE INDEX idx_project_team_repository_team ON public.project_team_repository USING btree (team_id, workspace_id);

CREATE INDEX idx_project_team_workspace ON public.project_team USING btree (workspace_id);

CREATE INDEX idx_provider_event_dead ON public.provider_event USING btree (workspace_id, id) WHERE ((state)::text = 'DEAD'::text);

CREATE INDEX idx_provider_event_ended ON public.provider_event USING btree (ended_at) WHERE ((state)::text = ANY ((ARRAY['DONE'::character varying, 'DEAD'::character varying])::text[]));

CREATE INDEX idx_provider_event_leased_until ON public.provider_event USING btree (leased_until) WHERE ((state)::text = 'LEASED'::text);

CREATE INDEX idx_provider_event_open_scope ON public.provider_event USING btree (scope_key, id) WHERE ((state)::text = ANY ((ARRAY['QUEUED'::character varying, 'LEASED'::character varying])::text[]));

CREATE INDEX idx_provider_event_queued ON public.provider_event USING btree (available_at, id) WHERE ((state)::text = 'QUEUED'::text);

CREATE INDEX idx_pull_request_closing_issue_issue_id ON public.pull_request_closing_issue USING btree (issue_id);

CREATE INDEX idx_pull_request_requested_reviewers_user_id ON public.pull_request_requested_reviewers USING btree (user_id);

CREATE INDEX idx_pull_request_requested_team_team ON public.pull_request_requested_team USING btree (team_id);

CREATE INDEX idx_pull_request_review_comment_author_id ON public.pull_request_review_comment USING btree (author_id);

CREATE INDEX idx_pull_request_review_comment_in_reply_to_id ON public.pull_request_review_comment USING btree (in_reply_to_id);

CREATE INDEX idx_pull_request_review_comment_thread ON public.pull_request_review_comment USING btree (thread_id);

CREATE INDEX idx_pull_request_review_thread_pull_request ON public.pull_request_review_thread USING btree (pull_request_id);

CREATE INDEX idx_pull_request_review_thread_resolved_by ON public.pull_request_review_thread USING btree (resolved_by_id);

CREATE INDEX idx_reply_coverage_request ON public.reply_coverage USING btree (account_id, request_id);

CREATE INDEX idx_repository_collaborator_user_id ON public.repository_collaborator USING btree (user_id);

CREATE INDEX idx_repository_name_with_owner ON public.repository USING btree (name_with_owner);

CREATE INDEX idx_repository_organization_id ON public.repository USING btree (organization_id);

CREATE INDEX idx_research_disclosure_subject_account ON public.research_disclosure_subject USING btree (account_id);

CREATE INDEX idx_research_disclosure_subject_disclosure ON public.research_disclosure_subject USING btree (workspace_id, disclosure_id);

CREATE INDEX idx_resource_reader_provider_reader ON public.resource_reader USING btree (provider_id, reader_native_id);

CREATE INDEX idx_result_admin ON public.result USING btree (workspace_id, practice_id, outcome, recorded_at DESC, id);

CREATE INDEX idx_result_developer ON public.result USING btree (workspace_id, person_account_id, recorded_at DESC, id DESC);

CREATE INDEX idx_result_developer_current ON public.result USING btree (workspace_id, person_account_id, recorded_at DESC, id) WHERE (ended_at IS NULL);

CREATE INDEX idx_result_history ON public.result USING btree (workspace_id, practice_id, item_id, person_account_id, recorded_at, id);

CREATE INDEX idx_result_item_current ON public.result USING btree (workspace_id, item_id, practice_id, id) WHERE (ended_at IS NULL);

CREATE INDEX idx_result_mark_history ON public.result_mark USING btree (workspace_id, result_id, created_at DESC);

CREATE INDEX idx_result_open_problems ON public.result USING btree (workspace_id, item_id, practice_id, severity, id) WHERE ((ended_at IS NULL) AND ((outcome)::text = 'NOT_MET'::text));

CREATE INDEX idx_result_retention ON public.result USING btree (workspace_id, ended_at, id) WHERE (ended_at IS NOT NULL);

CREATE INDEX idx_result_review ON public.result USING btree (workspace_id, review_id, practice_id, item_id);

CREATE INDEX idx_result_setup_lineage_open ON public.result USING btree (workspace_id, lineage_setup_id) WHERE ((lineage_setup_id IS NOT NULL) AND (ended_at IS NULL));

CREATE INDEX idx_review_attempt_input_job ON public.review_attempt_input USING btree (workspace_id, job_id, attempt);

CREATE INDEX idx_review_audience_team ON public.review USING btree (audience_team_id, workspace_id) WHERE (audience_team_id IS NOT NULL);

CREATE INDEX idx_review_batch ON public.review USING btree (batch_id) WHERE (batch_id IS NOT NULL);

CREATE INDEX idx_review_batch_confirmer ON public.review_batch USING btree (confirmed_by_account_id) WHERE (confirmed_by_account_id IS NOT NULL);

CREATE INDEX idx_review_batch_cursor ON public.review_batch USING btree (cursor_item_id) WHERE (cursor_item_id IS NOT NULL);

CREATE INDEX idx_review_batch_driver ON public.review_batch USING btree (workspace_id, status, created_at, id) WHERE ((status)::text = ANY (ARRAY[('RUNNING'::character varying)::text, ('PAUSED'::character varying)::text]));

CREATE INDEX idx_review_batch_requester ON public.review_batch USING btree (requested_by_account_id);

CREATE INDEX idx_review_batch_schedule ON public.review_batch USING btree (schedule_id) WHERE (schedule_id IS NOT NULL);

CREATE INDEX idx_review_batch_target_item ON public.review_batch_target USING btree (workspace_id, item_id, batch_id);

CREATE INDEX idx_review_comment_pull_request ON public.pull_request_review_comment USING btree (pull_request_id, id);

CREATE INDEX idx_review_comment_review_reply ON public.pull_request_review_comment USING btree (review_id, in_reply_to_id);

CREATE INDEX idx_review_composition_basis_expiry ON public.review_composition_basis USING btree (expires_at, job_id);

CREATE INDEX idx_review_event ON public.review USING btree (event_id) WHERE (event_id IS NOT NULL);

CREATE INDEX idx_review_item ON public.review USING btree (workspace_id, item_id, created_at DESC, id);

CREATE INDEX idx_review_item_copied_identity_member ON public.review_item_copied_identity USING btree (review_id, practice_id, item_id, workspace_id);

CREATE INDEX idx_review_item_copied_identity_person ON public.review_item_copied_identity USING btree (provider_type, provider_origin, subject);

CREATE INDEX idx_review_item_item ON public.review_item USING btree (workspace_id, item_id, review_id);

CREATE INDEX idx_review_item_job ON public.review_item USING btree (job_id) WHERE (job_id IS NOT NULL);

CREATE INDEX idx_review_item_pending ON public.review_item USING btree (workspace_id, review_id, item_id, practice_id) WHERE ((state)::text = 'LISTED'::text);

CREATE INDEX idx_review_item_result ON public.review_item USING btree (result_id) WHERE (result_id IS NOT NULL);

CREATE INDEX idx_review_job_call_pool_status ON public.review_job USING btree (call_pool_id, status);

CREATE INDEX idx_review_job_completion ON public.review_job USING btree (completed_at, id) WHERE (((status)::text <> ALL (ARRAY[('QUEUED'::character varying)::text, ('RUNNING'::character varying)::text])) AND ((processing_status)::text = ANY (ARRAY[('NONE'::character varying)::text, ('PENDING'::character varying)::text])));

CREATE INDEX idx_review_job_retention ON public.review_job USING btree (completed_at, id) WHERE (((status)::text = ANY ((ARRAY['COMPLETED'::character varying, 'FAILED'::character varying, 'TIMED_OUT'::character varying, 'CANCELLED'::character varying])::text[])) AND ((processing_status)::text = ANY ((ARRAY['DONE'::character varying, 'FAILED'::character varying])::text[])));

CREATE INDEX idx_review_job_review ON public.review_job USING btree (workspace_id, review_id, id);

CREATE INDEX idx_review_job_script_run_job_attempt ON public.review_job_script_run USING btree (job_id, attempt, practice_id);

CREATE INDEX idx_review_job_script_run_practice ON public.review_job_script_run USING btree (workspace_id, practice_id, finished_at DESC);

CREATE INDEX idx_review_practice_practice ON public.review_practice USING btree (workspace_id, practice_id, review_id);

CREATE INDEX idx_review_requested_by_id ON public.review USING btree (requested_by_id);

CREATE INDEX idx_review_schedule_creator ON public.review_schedule USING btree (created_by_account_id);

CREATE INDEX idx_review_schedule_due ON public.review_schedule USING btree (next_run_at, id) WHERE enabled;

CREATE INDEX idx_review_scope_repository_workspace ON public.review_scope_repository USING btree (workspace_id, repository_monitor_id);

CREATE INDEX idx_review_setup ON public.review USING btree (setup_id, workspace_id) WHERE (setup_id IS NOT NULL);

CREATE INDEX idx_review_setup_practice_practice ON public.review_setup_practice USING btree (practice_id, workspace_id);

CREATE INDEX idx_review_setup_practice_setup ON public.review_setup_practice USING btree (setup_id, workspace_id);

CREATE INDEX idx_review_setup_team_setup ON public.review_setup_team USING btree (setup_id, workspace_id);

CREATE INDEX idx_review_setup_team_team ON public.review_setup_team USING btree (team_id, workspace_id);

CREATE INDEX idx_review_setup_workspace ON public.review_setup USING btree (workspace_id);

CREATE INDEX idx_review_trial_report ON public.review USING btree (completed_at) WHERE (((origin)::text = 'TRIAL'::text) AND (report IS NOT NULL));

CREATE INDEX idx_slack_binding_guard_workspace ON public.slack_binding_guard USING btree (workspace_id, connection_id);

CREATE INDEX idx_slack_channel_consent_event_channel ON public.slack_channel_consent_event USING btree (workspace_id, slack_channel_id, created_at);

CREATE INDEX idx_slack_message_ingest ON public.slack_message USING btree (workspace_id, ingested_at);

CREATE INDEX idx_slack_message_thread ON public.slack_message USING btree (workspace_id, slack_channel_id, slack_thread_ts);

CREATE INDEX idx_slack_personal_context_grant_connection ON public.slack_personal_context_grant USING btree (connection_id, workspace_id);

CREATE INDEX idx_slack_personal_context_grant_workspace ON public.slack_personal_context_grant USING btree (workspace_id, account_id);

CREATE INDEX idx_slack_thread_participants ON public.slack_thread USING gin (participant_account_ids);

CREATE INDEX idx_support_share_account ON public.support_share USING btree (account_id, created_at);

CREATE INDEX idx_support_share_recipient ON public.support_share USING btree (recipient_account_id, expires_at);

CREATE INDEX idx_support_share_workspace ON public.support_share USING btree (workspace_id);

CREATE INDEX idx_team_advice_decision_source_revision ON public.team_advice_decision_source USING btree (revision_id, team_id, workspace_id);

CREATE INDEX idx_team_advice_practice ON public.team_advice USING btree (practice_id, workspace_id);

CREATE INDEX idx_team_advice_revision_advice ON public.team_advice_revision USING btree (advice_id, team_id, workspace_id);

CREATE INDEX idx_team_advice_source_result ON public.team_advice_source USING btree (result_id, team_id, workspace_id);

CREATE INDEX idx_team_advice_source_revision ON public.team_advice_source USING btree (revision_id, team_id, workspace_id);

CREATE INDEX idx_team_advice_source_version ON public.team_advice_source USING btree (version_id);

CREATE INDEX idx_team_decision_author ON public.team_decision USING btree (decided_by);

CREATE INDEX idx_team_decision_root ON public.team_decision USING btree (root_id);

CREATE INDEX idx_team_decision_supersedes ON public.team_decision USING btree (supersedes_id, team_id, workspace_id);

CREATE INDEX idx_team_decision_team ON public.team_decision USING btree (workspace_id, team_id);

CREATE INDEX idx_team_decision_version ON public.team_decision USING btree (version_id);

CREATE INDEX idx_team_element_parent ON public.team_element USING btree (snapshot_id, parent_element_id);

CREATE INDEX idx_team_element_snapshot ON public.team_element USING btree (snapshot_id, workspace_id);

CREATE INDEX idx_team_feedback_review ON public.team_feedback USING btree (review_id, workspace_id);

CREATE INDEX idx_team_item_team ON public.team_item USING btree (team_id, workspace_id);

CREATE INDEX idx_team_item_version_item ON public.team_item_version USING btree (item_id, workspace_id);

CREATE INDEX idx_team_item_version_submitter ON public.team_item_version USING btree (submitted_by);

CREATE INDEX idx_team_join_block_account ON public.team_join_block USING btree (account_id, workspace_id);

CREATE INDEX idx_team_join_block_team ON public.team_join_block USING btree (team_id, workspace_id);

CREATE INDEX idx_team_join_block_workspace ON public.team_join_block USING btree (workspace_id, account_id);

CREATE INDEX idx_team_membership_user_id ON public.team_membership USING btree (user_id);

CREATE INDEX idx_team_message_author ON public.team_message USING btree (author_account_id);

CREATE INDEX idx_team_message_choice ON public.team_message USING btree (team_id, choice_practice_id, choice_problem_identity) WHERE (choice_problem_identity IS NOT NULL);

CREATE INDEX idx_team_message_source_message ON public.team_message_source USING btree (message_id, team_id, workspace_id);

CREATE INDEX idx_team_message_source_ref ON public.team_message_source USING btree (workspace_id, kind, ref_id);

CREATE INDEX idx_team_message_thread ON public.team_message USING btree (thread_id, team_id, workspace_id);

CREATE INDEX idx_team_result_result ON public.team_result USING btree (result_id, workspace_id);

CREATE INDEX idx_team_result_team ON public.team_result USING btree (workspace_id, team_id);

CREATE INDEX idx_team_snapshot_version ON public.team_snapshot USING btree (version_id, workspace_id);

CREATE INDEX idx_team_thread_review ON public.team_thread USING btree (review_id, workspace_id);

CREATE INDEX idx_team_thread_team ON public.team_thread USING btree (workspace_id, team_id);

CREATE INDEX idx_work_copy_generation_account ON public.work_copy_generation USING btree (account_id);

CREATE INDEX idx_workspace_namespace_erasure_connection_workspace ON public.workspace_namespace_erasure_connection USING btree (workspace_id);

CREATE INDEX idx_workspace_slug_history_old_slug ON public.workspace_slug_history USING btree (old_slug);

CREATE INDEX idx_workspace_slug_history_workspace_id ON public.workspace_slug_history USING btree (workspace_id);

CREATE INDEX idx_workspace_team_label_filter_team_id ON public.workspace_team_label_filter USING btree (team_id);

CREATE INDEX idx_workspace_team_repo_settings_team_repo ON public.workspace_team_repository_settings USING btree (team_id, repository_id);

CREATE INDEX ix_account_export_account ON public.account_export USING btree (account_id);

CREATE INDEX ix_account_export_ready_expiry ON public.account_export USING btree (expires_at) WHERE ((status)::text = 'READY'::text);

CREATE INDEX ix_account_status_nonactive ON public.account USING btree (status) WHERE ((status)::text <> 'ACTIVE'::text);

CREATE INDEX ix_auth_rate_limit_bucket_expires_at ON public.auth_rate_limit_bucket USING btree (expires_at);

CREATE INDEX ix_client_session_account_id ON public.client_session USING btree (account_id);

CREATE INDEX ix_client_session_session_expires_at ON public.client_session USING btree (session_expires_at);

CREATE INDEX ix_client_sign_in_handoff_account_id ON public.client_sign_in_handoff USING btree (account_id);

CREATE INDEX ix_client_sign_in_handoff_expires_at ON public.client_sign_in_handoff USING btree (expires_at);

CREATE INDEX ix_config_audit_event_actor ON public.config_audit_event USING btree (actor_account_id, occurred_at DESC) WHERE (actor_account_id IS NOT NULL);

CREATE INDEX ix_config_audit_event_changed_keys ON public.config_audit_event USING gin (changed_keys);

CREATE INDEX ix_config_audit_event_entity ON public.config_audit_event USING btree (workspace_id, entity_type, entity_id, occurred_at DESC, id DESC);

CREATE INDEX ix_config_audit_event_mcp_client_grant_id ON public.config_audit_event USING btree (mcp_client_grant_id);

CREATE INDEX ix_config_audit_event_occurred ON public.config_audit_event USING btree (occurred_at DESC, id DESC);

CREATE INDEX ix_config_audit_event_workspace_occurred ON public.config_audit_event USING btree (workspace_id, occurred_at DESC, id DESC);

CREATE INDEX ix_connection_activity_workspace_connection ON public.connection_activity USING btree (workspace_id, connection_id);

CREATE INDEX ix_connection_audit_lookup ON public.connection_audit USING btree (connection_id, occurred_at DESC);

CREATE INDEX ix_connection_credential_rotation ON public.connection USING btree (credentials_key_version, id) WHERE (credentials_encrypted IS NOT NULL);

CREATE INDEX ix_connection_outline_subscription ON public.connection USING btree (((config ->> 'webhookSubscriptionId'::text))) WHERE (((kind)::text = 'OUTLINE'::text) AND ((state)::text = 'ACTIVE'::text));

CREATE INDEX ix_connection_provider_repair_resource ON public.connection_provider_repair USING btree (repair_id);

CREATE INDEX ix_consent_decision_latest ON public.consent_decision USING btree (account_id, purpose, occurred_at DESC, id DESC);

CREATE INDEX ix_conversation_entry_text_search ON public.conversation_entry USING gin (to_tsvector('simple'::regconfig, search_text)) WHERE ((kind)::text = ANY (ARRAY[('USER'::character varying)::text, ('ANSWER'::character varying)::text, ('DIGEST'::character varying)::text]));

CREATE INDEX ix_conversation_entry_unredacted_copies ON public.conversation_entry USING btree (workspace_id, created_at, id) WHERE ((redacted_at IS NULL) AND ((kind)::text = 'TOOL_RESULT'::text) AND (((payload -> 'message'::text) ->> 'toolName'::text) = ANY (ARRAY['read'::text, 'bash'::text, 'load_context'::text, 'fetch_context'::text])));

CREATE INDEX ix_conversation_entry_unredacted_written ON public.conversation_entry USING btree (created_at, id) WHERE (redacted_at IS NULL);

CREATE INDEX ix_issue_repository_live ON public.issue USING btree (repository_id, issue_type) WHERE (deleted_at IS NULL);

CREATE INDEX ix_issued_jwt_account_active ON public.issued_jwt USING btree (account_id) WHERE (revoked_at IS NULL);

CREATE INDEX ix_issued_jwt_browser_session_id ON public.issued_jwt USING btree (account_id, browser_session_id);

CREATE INDEX ix_issued_jwt_expires_at ON public.issued_jwt USING btree (expires_at);

CREATE INDEX ix_issued_jwt_predecessor_jti ON public.issued_jwt USING btree (account_id, predecessor_jti, issued_at);

CREATE INDEX ix_issued_jwt_session_id ON public.issued_jwt USING btree (session_id);

CREATE INDEX ix_jwt_signing_key_active ON public.jwt_signing_key USING btree (active) WHERE (active = true);

CREATE INDEX ix_mcp_client_grant_account_id ON public.mcp_client_grant USING btree (account_id);

CREATE INDEX ix_mcp_client_grant_client_session_id ON public.mcp_client_grant USING btree (client_session_id);

CREATE INDEX ix_mcp_client_grant_workspace_id ON public.mcp_client_grant USING btree (workspace_id);

CREATE INDEX ix_oauth_state_nonce_issued_at ON public.oauth_state_nonce USING btree (issued_at);

CREATE INDEX ix_outline_collection_pending_sync ON public.outline_collection USING btree (workspace_id) WHERE (((state)::text = 'ENABLED'::text) AND ((sync_status)::text = 'PENDING'::text));

CREATE INDEX ix_outline_document_collection ON public.outline_document USING btree (workspace_id, collection_id);

CREATE INDEX ix_outline_document_eviction ON public.outline_document USING btree (workspace_id, last_materialized_at NULLS FIRST) WHERE (body_markdown IS NOT NULL);

CREATE INDEX ix_outline_document_fts ON public.outline_document USING gin (to_tsvector('simple'::regconfig, (((COALESCE(title, ''::character varying))::text || ' '::text) || "left"(COALESCE(body_markdown, ''::text), 900000))));

CREATE INDEX ix_outline_document_projection ON public.outline_document USING btree (workspace_id, deleted_at NULLS FIRST, outline_updated_at DESC NULLS LAST, id);

CREATE INDEX ix_outline_document_slug ON public.outline_document USING btree (workspace_id, slug);

CREATE INDEX ix_passkey_challenge_account ON public.passkey_challenge USING btree (account_id);

CREATE INDEX ix_passkey_challenge_expiry ON public.passkey_challenge USING btree (expires_at);

CREATE INDEX ix_passkey_credential_account ON public.passkey_credential USING btree (account_id);

CREATE INDEX ix_passkey_recovery_code_account ON public.passkey_recovery_code USING btree (account_id);

CREATE INDEX ix_privacy_journal_recorded ON public.privacy_journal USING btree (recorded_at);

CREATE INDEX ix_provider_credential_pause_workspace_connection ON public.provider_credential_pause USING btree (workspace_id, connection_id);

CREATE INDEX ix_provider_resource_repair_next_attempt ON public.provider_resource_repair USING btree (next_attempt_at, id);

CREATE INDEX ix_release_activation_environment ON public.release_activation USING btree (environment, activated_at);

CREATE INDEX ix_slack_request_claim_claimed_at ON public.slack_request_claim USING btree (claimed_at);

CREATE INDEX ix_sync_job_connection_created ON public.sync_job USING btree (connection_id, created_at DESC);

CREATE INDEX ix_work_place_handoff_expiry ON public.work_place_handoff USING btree (expires_at);

CREATE INDEX ix_work_place_handoff_item ON public.work_place_handoff USING btree (workspace_id, item_id);

CREATE INDEX ix_work_place_handoff_job ON public.work_place_handoff USING btree (job_id, workspace_id);

CREATE UNIQUE INDEX uk_card_command_pending ON public.card_command USING btree (copy_feedback_id) WHERE ((state)::text = 'PENDING'::text);

CREATE UNIQUE INDEX uk_identity_account_provider ON public.identity USING btree (account_id, provider_id, team_key) WHERE (disabled_at IS NULL);

CREATE UNIQUE INDEX uk_identity_provider_key ON public.identity USING btree (provider_id, provider_user_key, team_key) WHERE (disabled_at IS NULL);

CREATE UNIQUE INDEX uk_item_event_version ON public.item_event USING btree (workspace_id, item_id, name, item_version) WHERE ((name)::text <> 'scm.pull_request.checks_completed'::text);

CREATE UNIQUE INDEX uk_item_path ON public.item USING btree (workspace_id, parent_id, path) WHERE (path IS NOT NULL);

CREATE UNIQUE INDEX uk_item_source ON public.item USING btree (workspace_id, kind, source_id) WHERE (source_id IS NOT NULL);

CREATE UNIQUE INDEX uk_mentor_attempt_team_version ON public.mentor_attempt USING btree (team_id, request_id, request_version) WHERE ((owner_kind)::text = 'TEAM'::text);

CREATE UNIQUE INDEX uk_mentor_attempt_work_place_version ON public.mentor_attempt USING btree (work_place_id, request_id, request_version) WHERE ((owner_kind)::text = 'WORK_PLACE'::text);

CREATE UNIQUE INDEX uk_mentor_request_review ON public.mentor_request USING btree (workspace_id, review_id) WHERE ((kind)::text = 'REVIEW'::text);

CREATE UNIQUE INDEX uk_mentor_source_app ON public.mentor_source USING btree (container_id, native_message_id) WHERE ((transport)::text = 'APP'::text);

CREATE UNIQUE INDEX uk_project_team_request_key ON public.project_team USING btree (workspace_id, request_key) WHERE (request_key IS NOT NULL);

CREATE UNIQUE INDEX uk_result_current ON public.result USING btree (practice_id, item_id, person_account_id, lineage_setup_id) NULLS NOT DISTINCT WHERE (ended_at IS NULL);

CREATE UNIQUE INDEX uk_result_mark_active ON public.result_mark USING btree (result_id, kind) WHERE (removed_at IS NULL);

CREATE UNIQUE INDEX uk_result_review_claim ON public.result USING btree (review_id, practice_id, item_id, person_account_id) NULLS NOT DISTINCT WHERE (evidence_version >= 1);

CREATE UNIQUE INDEX uk_review_batch_schedule_open ON public.review_batch USING btree (schedule_id) WHERE ((schedule_id IS NOT NULL) AND ((status)::text = ANY (ARRAY[('AWAITING_CONFIRMATION'::character varying)::text, ('RUNNING'::character varying)::text, ('PAUSED'::character varying)::text])));

CREATE UNIQUE INDEX uk_review_job_active_review ON public.review_job USING btree (review_id) WHERE ((status)::text = ANY (ARRAY[('QUEUED'::character varying)::text, ('RUNNING'::character varying)::text]));

CREATE UNIQUE INDEX uk_review_scan_active_workspace ON public.review USING btree (workspace_id) WHERE (((kind)::text = 'SCAN'::text) AND ((status)::text = ANY (ARRAY[('QUEUED'::character varying)::text, ('RUNNING'::character varying)::text])));

CREATE UNIQUE INDEX uk_review_setup_request_key ON public.review_setup USING btree (workspace_id, request_key) WHERE (request_key IS NOT NULL);

CREATE UNIQUE INDEX uk_team_message_feedback ON public.team_message USING btree (thread_id) WHERE ((kind)::text = 'REVIEW_FEEDBACK'::text);

CREATE UNIQUE INDEX uk_team_message_request ON public.team_message USING btree (request_id) WHERE (request_id IS NOT NULL);

CREATE UNIQUE INDEX uk_user_provider_login ON public."user" USING btree (provider_id, lower((login)::text));

CREATE UNIQUE INDEX uq_account_export_in_flight ON public.account_export USING btree (account_id) WHERE ((status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('PROCESSING'::character varying)::text]));

CREATE UNIQUE INDEX uq_account_primary_email_active ON public.account USING btree (primary_email) WHERE ((primary_email IS NOT NULL) AND (deleted_at IS NULL));

CREATE UNIQUE INDEX uq_agent_run_leased_subject ON public.agent_run USING btree (workspace_id, concurrency_key) NULLS NOT DISTINCT WHERE ((state)::text = 'LEASED'::text);

CREATE UNIQUE INDEX uq_agent_sandbox_live_subject ON public.agent_sandbox USING btree (workspace_id, subject_key) NULLS NOT DISTINCT WHERE ((state)::text = ANY ((ARRAY['REQUESTED'::character varying, 'READY'::character varying])::text[]));

CREATE UNIQUE INDEX uq_connection_audit_idempotency ON public.connection_audit USING btree (connection_id, event_type, correlation_id) NULLS NOT DISTINCT;

CREATE UNIQUE INDEX uq_connection_one_active_scm_per_workspace ON public.connection USING btree (workspace_id) WHERE (((state)::text = 'ACTIVE'::text) AND ((kind)::text = ANY (ARRAY[('GITHUB'::character varying)::text, ('GITLAB'::character varying)::text])));

CREATE UNIQUE INDEX uq_connection_one_active_slack_per_team ON public.connection USING btree (instance_key) WHERE (((state)::text = 'ACTIVE'::text) AND ((kind)::text = 'SLACK'::text));

CREATE UNIQUE INDEX uq_connection_one_active_slack_per_workspace ON public.connection USING btree (workspace_id) WHERE (((state)::text = 'ACTIVE'::text) AND ((kind)::text = 'SLACK'::text));

CREATE UNIQUE INDEX uq_connection_one_github_installation ON public.connection USING btree (instance_key) WHERE (((kind)::text = 'GITHUB'::text) AND ((state)::text <> 'UNINSTALLED'::text) AND ((config ->> 'type'::text) = 'GITHUB_APP'::text));

CREATE UNIQUE INDEX uq_connection_pending ON public.connection USING btree (workspace_id, kind) WHERE (instance_key IS NULL);

CREATE UNIQUE INDEX uq_issued_jwt_live_successor ON public.issued_jwt USING btree (account_id, predecessor_jti) WHERE ((predecessor_jti IS NOT NULL) AND (revoked_at IS NULL));

CREATE UNIQUE INDEX uq_llm_usage_report_draft_call ON public.llm_usage_event USING btree (run_id, lease_epoch) WHERE (((source_type)::text = 'PRODUCT_FEEDBACK_DRAFT'::text) AND (run_id IS NOT NULL));

CREATE UNIQUE INDEX uq_provider_event_delivery ON public.provider_event USING btree (workspace_id, provider, delivery_key) NULLS NOT DISTINCT;

CREATE UNIQUE INDEX uq_provider_event_leased_scope ON public.provider_event USING btree (scope_key) WHERE ((state)::text = 'LEASED'::text);

CREATE UNIQUE INDEX ux_agent_action_lane_executing ON public.agent_action USING btree (lane_key) WHERE ((state)::text = 'EXECUTING'::text);

CREATE UNIQUE INDEX ux_conversation_entry_request ON public.conversation_entry USING btree (request_id) WHERE (request_id IS NOT NULL);

CREATE UNIQUE INDEX ux_conversation_main ON public.conversation USING btree (workspace_id, account_id) WHERE (parent_conversation_id IS NULL);

CREATE UNIQUE INDEX ux_conversation_turn_running ON public.conversation_turn USING btree (conversation_id) WHERE ((status)::text = 'RUNNING'::text);

CREATE UNIQUE INDEX ux_conversation_turn_stimulus ON public.conversation_entry USING btree (workspace_id, turn_id) WHERE ((turn_id IS NOT NULL) AND ((kind)::text = ANY ((ARRAY['USER'::character varying, 'DIGEST'::character varying])::text[])));

CREATE UNIQUE INDEX ux_llm_model_price_open ON public.llm_model_price USING btree (model_id) WHERE (effective_to IS NULL);

CREATE UNIQUE INDEX ux_sync_job_active ON public.sync_job USING btree (connection_id) WHERE ((status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('RUNNING'::character varying)::text]));

CREATE CONSTRAINT TRIGGER trg_export_expiry_at_commit AFTER INSERT ON lifecycle_private.export_expiry_queue DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.account_export_expire_at_commit();

CREATE TRIGGER account_status_narrows_authority BEFORE UPDATE OF status ON public.account FOR EACH ROW EXECUTE FUNCTION public.status_narrows_authority();

CREATE TRIGGER account_transition AFTER UPDATE OF status ON public.account FOR EACH ROW EXECUTE FUNCTION public.guard_account();

CREATE TRIGGER activity_organization_member_removed BEFORE DELETE ON public.organization_membership FOR EACH ROW EXECUTE FUNCTION public.invalidate_activity_listing();

CREATE TRIGGER activity_team_access_removed BEFORE DELETE ON public.team_repository_permission FOR EACH ROW EXECUTE FUNCTION public.invalidate_activity_listing();

CREATE TRIGGER activity_team_member_removed BEFORE DELETE ON public.team_membership FOR EACH ROW EXECUTE FUNCTION public.invalidate_activity_listing();

CREATE TRIGGER agent_action_lifecycle AFTER UPDATE ON public.agent_action FOR EACH ROW EXECUTE FUNCTION public.guard_agent_action();

CREATE TRIGGER agent_action_maintenance_barrier AFTER UPDATE OF lease_epoch, state ON public.agent_action FOR EACH ROW WHEN (((new.lease_epoch > old.lease_epoch) OR (((new.state)::text = 'EXECUTING'::text) AND ((old.state)::text <> 'EXECUTING'::text)))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER agent_action_maintenance_barrier_insert BEFORE INSERT ON public.agent_action FOR EACH ROW WHEN ((new.leased_until IS NOT NULL)) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER agent_run_authorization_stamp_fixed AFTER UPDATE OF authorization_stamp ON public.agent_run FOR EACH ROW EXECUTE FUNCTION public.guard_authorization_stamp();

CREATE TRIGGER agent_run_clears_composer_answers AFTER UPDATE OF state, lease_epoch ON public.agent_run FOR EACH ROW WHEN ((((old.kind)::text = 'REVIEW_COMPOSE'::text) AND ((old.state)::text = 'LEASED'::text) AND (((new.state)::text <> 'LEASED'::text) OR (new.lease_epoch <> old.lease_epoch)))) EXECUTE FUNCTION public.clear_composer_answers();

CREATE TRIGGER agent_run_deleted_report_draft AFTER DELETE ON public.agent_run FOR EACH ROW WHEN (((old.kind)::text = 'DRAFT_REPORT'::text)) EXECUTE FUNCTION public.revoke_report_draft_sandbox();

CREATE TRIGGER agent_run_ended_report_draft AFTER UPDATE OF state ON public.agent_run FOR EACH ROW WHEN ((((old.kind)::text = 'DRAFT_REPORT'::text) AND ((old.state)::text <> 'ENDED'::text) AND ((new.state)::text = 'ENDED'::text))) EXECUTE FUNCTION public.revoke_report_draft_sandbox();

CREATE CONSTRAINT TRIGGER agent_run_handed_off_has_job AFTER INSERT OR UPDATE OF state, stop_reason ON public.agent_run DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (((new.stop_reason)::text = 'HANDED_OFF'::text)) EXECUTE FUNCTION public.enforce_handed_off_run();

CREATE TRIGGER agent_run_maintenance_barrier AFTER UPDATE OF lease_epoch, state ON public.agent_run FOR EACH ROW WHEN (((new.lease_epoch > old.lease_epoch) OR (((new.state)::text = 'LEASED'::text) AND ((old.state)::text <> 'LEASED'::text)))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER agent_run_maintenance_barrier_insert BEFORE INSERT ON public.agent_run FOR EACH ROW WHEN ((new.leased_until IS NOT NULL)) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE CONSTRAINT TRIGGER agent_run_review_agrees AFTER UPDATE OF state ON public.agent_run DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (((new.kind)::text = ANY ((ARRAY['REVIEW'::character varying, 'REVIEW_COMPOSE'::character varying])::text[]))) EXECUTE FUNCTION public.enforce_review_job_run();

CREATE TRIGGER agent_run_settles_calls BEFORE DELETE ON public.agent_run FOR EACH ROW EXECUTE FUNCTION public.settle_agent_run_calls();

CREATE CONSTRAINT TRIGGER agent_run_subject_outcome AFTER INSERT OR UPDATE OF state, stop_reason ON public.agent_run DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN ((((new.state)::text = 'ENDED'::text) AND ((new.stop_reason)::text = 'COMPLETED'::text))) EXECUTE FUNCTION public.enforce_agent_run_subject_outcome();

CREATE TRIGGER agent_run_transition AFTER UPDATE ON public.agent_run FOR EACH ROW EXECUTE FUNCTION public.guard_agent_run();

CREATE CONSTRAINT TRIGGER agent_run_turn_agrees AFTER UPDATE OF state ON public.agent_run DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (((new.kind)::text = ANY ((ARRAY['TURN'::character varying, 'DIGEST'::character varying])::text[]))) EXECUTE FUNCTION public.enforce_conversation_turn_run();

CREATE TRIGGER agent_sandbox_deleted_report_draft AFTER DELETE ON public.agent_sandbox FOR EACH ROW WHEN (((old.kind)::text = 'DRAFT_REPORT'::text)) EXECUTE FUNCTION public.wake_report_draft_dispatch();

CREATE TRIGGER agent_sandbox_initial_address BEFORE INSERT ON public.agent_sandbox FOR EACH ROW EXECUTE FUNCTION public.guard_agent_sandbox();

CREATE TRIGGER agent_sandbox_transition AFTER UPDATE ON public.agent_sandbox FOR EACH ROW EXECUTE FUNCTION public.guard_agent_sandbox();

CREATE TRIGGER conversation_turn_forgets_run AFTER DELETE ON public.conversation_turn FOR EACH ROW EXECUTE FUNCTION public.forget_conversation_turn_run();

CREATE CONSTRAINT TRIGGER conversation_turn_run_agrees AFTER INSERT OR UPDATE OF status, run_id, surface ON public.conversation_turn DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.enforce_conversation_turn_run();

CREATE CONSTRAINT TRIGGER conversation_turn_run_outcome AFTER INSERT OR UPDATE OF status, run_id ON public.conversation_turn DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.enforce_agent_run_subject_outcome();

CREATE TRIGGER feedback_basis_one_audience BEFORE INSERT ON public.feedback_basis FOR EACH ROW EXECUTE FUNCTION public.admit_feedback_basis_audience();

CREATE TRIGGER feedback_basis_one_audience_update AFTER UPDATE OF feedback_id, result_id, workspace_id ON public.feedback_basis FOR EACH ROW EXECUTE FUNCTION public.admit_feedback_basis_audience();

CREATE TRIGGER feedback_copy_fence_monotonic AFTER UPDATE ON public.feedback_copy FOR EACH ROW EXECUTE FUNCTION public.guard_feedback_copy_fence();

CREATE TRIGGER feedback_decision_append_only AFTER UPDATE ON public.feedback_decision FOR EACH ROW EXECUTE FUNCTION public.guard_feedback_history();

CREATE TRIGGER feedback_response_append_only AFTER UPDATE ON public.feedback_response FOR EACH ROW EXECUTE FUNCTION public.guard_feedback_history();

CREATE TRIGGER growth_point_admit BEFORE INSERT ON public.growth_point FOR EACH ROW EXECUTE FUNCTION public.admit_growth_point();

CREATE TRIGGER growth_point_guard AFTER UPDATE ON public.growth_point FOR EACH ROW EXECUTE FUNCTION public.guard_growth_point();

CREATE TRIGGER identity_unlink_narrows_authority AFTER DELETE OR UPDATE OF disabled_at, account_id, provider_id, provider_user_key, team_key ON public.identity FOR EACH ROW EXECUTE FUNCTION public.identity_unlink_narrows_authority();

CREATE TRIGGER item_event_facts AFTER UPDATE ON public.item_event FOR EACH ROW EXECUTE FUNCTION public.guard_item_event_facts();

CREATE TRIGGER item_identity BEFORE INSERT ON public.item FOR EACH ROW EXECUTE FUNCTION public.guard_item_identity();

CREATE TRIGGER item_identity_update AFTER UPDATE ON public.item FOR EACH ROW EXECUTE FUNCTION public.guard_item_identity();

CREATE TRIGGER llm_model_end_own_call_pool AFTER DELETE OR UPDATE OF call_pool_id ON public.llm_model FOR EACH ROW EXECUTE FUNCTION public.llm_model_ends_own_call_pool();

CREATE TRIGGER llm_model_own_call_pool BEFORE INSERT OR UPDATE OF call_pool_id ON public.llm_model FOR EACH ROW EXECUTE FUNCTION public.llm_model_gets_own_call_pool('own-model-');

CREATE TRIGGER llm_usage_event_guards_call_transition AFTER UPDATE ON public.llm_usage_event FOR EACH ROW EXECUTE FUNCTION public.guard_usage_call_transition();

CREATE TRIGGER llm_usage_report_draft_call BEFORE INSERT ON public.llm_usage_event FOR EACH ROW WHEN ((((new.source_type)::text = 'PRODUCT_FEEDBACK_DRAFT'::text) AND ((new.call_state)::text = 'OPEN'::text))) EXECUTE FUNCTION public.guard_report_draft_call();

CREATE TRIGGER membership_end_project_teams AFTER UPDATE OF left_at ON public.membership FOR EACH ROW WHEN ((new.left_at IS NOT NULL)) EXECUTE FUNCTION public.end_project_team_memberships();

CREATE TRIGGER membership_narrows_authority AFTER DELETE OR UPDATE OF workspace_id, account_id, role, left_at ON public.membership FOR EACH ROW EXECUTE FUNCTION public.membership_narrows_authority();

CREATE TRIGGER membership_narrows_person AFTER DELETE OR UPDATE OF workspace_id, account_id, role, left_at ON public.membership FOR EACH ROW EXECUTE FUNCTION public.membership_narrows_person();

CREATE TRIGGER membership_personal_owner BEFORE INSERT ON public.membership FOR EACH ROW EXECUTE FUNCTION public.guard_personal_membership();

CREATE TRIGGER membership_personal_owner_kept AFTER UPDATE OF workspace_id, account_id, role ON public.membership FOR EACH ROW EXECUTE FUNCTION public.guard_personal_membership();

CREATE TRIGGER mentor_attempt_maintenance_barrier AFTER UPDATE OF lease_epoch, state ON public.mentor_attempt FOR EACH ROW WHEN (((new.lease_epoch > old.lease_epoch) OR (((new.state)::text = 'LEASED'::text) AND ((old.state)::text <> 'LEASED'::text)))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER mentor_attempt_maintenance_barrier_insert BEFORE INSERT ON public.mentor_attempt FOR EACH ROW WHEN ((new.leased_until IS NOT NULL)) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER organization_membership_removed BEFORE DELETE ON public.organization_membership FOR EACH ROW EXECUTE FUNCTION public.forget_removed_organization_member();

CREATE TRIGGER person_data_request_transition AFTER UPDATE OF state ON public.person_data_request FOR EACH ROW EXECUTE FUNCTION public.guard_person_data_request();

CREATE CONSTRAINT TRIGGER practice_current_definition_complete AFTER INSERT OR UPDATE ON public.practice DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.enforce_practice_current_definition();

CREATE TRIGGER practice_identity_immutable AFTER UPDATE ON public.practice FOR EACH ROW EXECUTE FUNCTION public.guard_practice_identity();

CREATE TRIGGER practice_version_immutable AFTER UPDATE ON public.practice_version FOR EACH ROW EXECUTE FUNCTION public.guard_practice_version();

CREATE CONSTRAINT TRIGGER problem_children AFTER INSERT OR DELETE OR UPDATE ON public.problem DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.enforce_result_children();

CREATE TRIGGER problem_delete_redacts_team_messages AFTER DELETE ON public.problem FOR EACH ROW EXECUTE FUNCTION public.redact_team_messages_resting_on_problem();

CREATE TRIGGER problem_parent_touch BEFORE INSERT OR DELETE OR UPDATE ON public.problem FOR EACH ROW EXECUTE FUNCTION public.touch_problem_parent();

CREATE TRIGGER product_feedback_detaches_draft_usage AFTER DELETE ON public.product_feedback FOR EACH ROW EXECUTE FUNCTION public.detach_product_feedback_draft_usage();

CREATE TRIGGER product_feedback_filing_maintenance_barrier AFTER UPDATE OF attempt, next_attempt_at ON public.product_feedback_filing FOR EACH ROW WHEN (((new.attempt > old.attempt) AND (new.next_attempt_at > old.next_attempt_at) AND ((new.state)::text = (old.state)::text) AND (NOT (new.drafting_started_at IS DISTINCT FROM old.drafting_started_at)))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER project_team_keeps_workspace AFTER UPDATE OF id, workspace_id ON public.project_team FOR EACH ROW EXECUTE FUNCTION public.keep_project_team_workspace();

CREATE TRIGGER project_team_member_current BEFORE INSERT ON public.project_team_member FOR EACH ROW EXECUTE FUNCTION public.refuse_ended_project_team_member();

CREATE TRIGGER project_team_member_deletes_notes AFTER DELETE ON public.project_team_member FOR EACH ROW EXECUTE FUNCTION public.delete_departed_team_member_notes();

CREATE TRIGGER project_team_member_still_current AFTER UPDATE OF account_id, workspace_id ON public.project_team_member FOR EACH ROW EXECUTE FUNCTION public.refuse_ended_project_team_member();

CREATE TRIGGER project_team_removes_items AFTER UPDATE OF removed_at ON public.project_team FOR EACH ROW WHEN ((new.removed_at IS NOT NULL)) EXECUTE FUNCTION public.remove_items_of_removed_project_team();

CREATE TRIGGER provider_event_maintenance_barrier AFTER UPDATE OF lease_epoch, state ON public.provider_event FOR EACH ROW WHEN (((new.lease_epoch > old.lease_epoch) OR (((new.state)::text = 'LEASED'::text) AND ((old.state)::text <> 'LEASED'::text)))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER provider_event_maintenance_barrier_insert BEFORE INSERT ON public.provider_event FOR EACH ROW WHEN ((new.leased_until IS NOT NULL)) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER provider_resource_repair_maintenance_barrier AFTER UPDATE OF attempt_epoch, state ON public.provider_resource_repair FOR EACH ROW WHEN (((new.attempt_epoch > old.attempt_epoch) OR (((new.state)::text = 'CHECKING'::text) AND ((old.state)::text <> 'CHECKING'::text)) OR (((new.state)::text = 'REGISTERING'::text) AND ((old.state)::text <> 'REGISTERING'::text)) OR (((new.state)::text = 'DISPATCHING'::text) AND ((old.state)::text <> ALL ((ARRAY['CHECKING'::character varying, 'DISPATCHING'::character varying])::text[]))))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER provider_resource_repair_maintenance_barrier_insert BEFORE INSERT ON public.provider_resource_repair FOR EACH ROW WHEN (((new.state)::text = ANY ((ARRAY['REGISTERING'::character varying, 'CHECKING'::character varying, 'DISPATCHING'::character varying])::text[]))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER repository_collaborator_removed BEFORE DELETE ON public.repository_collaborator FOR EACH ROW EXECUTE FUNCTION public.forget_removed_collaborator();

CREATE TRIGGER repository_confirmation_connection_changed AFTER INSERT OR DELETE ON public.connection FOR EACH ROW EXECUTE FUNCTION public.invalidate_repository_confirmations();

CREATE TRIGGER repository_confirmation_credential_changed AFTER UPDATE ON public.connection FOR EACH ROW WHEN ((((old.kind)::text = ANY ((ARRAY['GITHUB'::character varying, 'GITLAB'::character varying])::text[])) AND ((old.credentials_generation IS DISTINCT FROM new.credentials_generation) OR ((old.lifecycle_generation IS DISTINCT FROM new.lifecycle_generation) AND (NOT (((old.state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying])::text[])) AND ((new.state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying])::text[]))))) OR ((old.config ->> 'serverUrl'::text) IS DISTINCT FROM (new.config ->> 'serverUrl'::text)) OR (
        CASE
            WHEN ((old.state)::text = 'ACTIVE'::text) THEN public.repository_sync_problem((old.kind)::text, (old.attention_problem)::text)
            ELSE NULL::text
        END IS DISTINCT FROM
        CASE
            WHEN ((new.state)::text = 'ACTIVE'::text) THEN public.repository_sync_problem((new.kind)::text, (new.attention_problem)::text)
            ELSE NULL::text
        END)))) EXECUTE FUNCTION public.invalidate_repository_confirmations();

CREATE TRIGGER repository_confirmation_identity_changed AFTER UPDATE OF native_id ON public.repository_to_monitor FOR EACH ROW WHEN ((old.native_id IS DISTINCT FROM new.native_id)) EXECUTE FUNCTION public.invalidate_repository_confirmations();

CREATE TRIGGER repository_gone AFTER DELETE ON public.repository FOR EACH ROW EXECUTE FUNCTION public.narrow_monitors_of_repository();

CREATE TRIGGER repository_gone_ends_listings AFTER DELETE ON public.repository FOR EACH ROW EXECUTE FUNCTION public.end_listings_of_deleted_repository();

CREATE TRIGGER repository_not_public AFTER INSERT OR UPDATE ON public.repository FOR EACH ROW WHEN ((NOT ((NOT ((new.visibility)::text IS DISTINCT FROM 'PUBLIC'::text)) AND (NOT new.is_private)))) EXECUTE FUNCTION public.narrow_monitors_of_repository();

CREATE TRIGGER repository_proof_changed AFTER UPDATE OF visibility_class, proof_state ON public.repository_to_monitor FOR EACH ROW WHEN ((((old.visibility_class)::text IS DISTINCT FROM (new.visibility_class)::text) OR ((old.proof_state)::text IS DISTINCT FROM (new.proof_state)::text))) EXECUTE FUNCTION public.record_repository_proof_change();

CREATE TRIGGER repository_proof_generation_changed AFTER UPDATE OF proof_generation ON public.repository_to_monitor FOR EACH ROW WHEN ((old.proof_generation IS DISTINCT FROM new.proof_generation)) EXECUTE FUNCTION public.record_repository_proof_generation_time();

CREATE TRIGGER repository_proof_initial_attention BEFORE INSERT ON public.repository_to_monitor FOR EACH ROW EXECUTE FUNCTION public.keep_repository_sync_problem();

CREATE TRIGGER repository_proof_keeps_attention BEFORE UPDATE OF proof_reason ON public.repository_to_monitor FOR EACH ROW WHEN ((((old.proof_reason)::text = ANY ((ARRAY['CREDENTIAL_REVOKED'::character varying, 'PROVIDER_SUSPENDED'::character varying])::text[])) AND ((old.proof_reason)::text IS DISTINCT FROM (new.proof_reason)::text))) EXECUTE FUNCTION public.keep_repository_sync_problem();

CREATE TRIGGER require_gitlab_review_author AFTER INSERT OR UPDATE OF author_id, native_id, provider_id ON public.pull_request_review FOR EACH ROW EXECUTE FUNCTION public.enforce_gitlab_review_author();

CREATE CONSTRAINT TRIGGER result_children AFTER INSERT OR UPDATE ON public.result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.enforce_result_children();

CREATE TRIGGER result_delete_redacts_team_messages AFTER DELETE ON public.result FOR EACH ROW WHEN ((old.person_account_id IS NULL)) EXECUTE FUNCTION public.redact_team_messages_resting_on_source('RESULT');

CREATE TRIGGER result_facts AFTER UPDATE ON public.result FOR EACH ROW EXECUTE FUNCTION public.guard_result_facts();

CREATE TRIGGER result_insert BEFORE INSERT ON public.result FOR EACH ROW EXECUTE FUNCTION public.guard_result_insert();

CREATE TRIGGER result_lineage BEFORE INSERT ON public.result FOR EACH ROW EXECUTE FUNCTION public.check_result_lineage();

CREATE TRIGGER review_audience_fixed AFTER UPDATE OF audience, audience_team_id, version_kind, setup_id, lineage_setup_id, sealed_at ON public.review FOR EACH ROW EXECUTE FUNCTION public.refuse_review_audience_change();

CREATE TRIGGER review_audience_team_admit BEFORE INSERT ON public.review FOR EACH ROW WHEN ((new.audience_team_id IS NOT NULL)) EXECUTE FUNCTION public.admit_review_audience_team();

CREATE TRIGGER review_audience_team_still_admitted AFTER UPDATE OF audience_team_id, workspace_id ON public.review FOR EACH ROW WHEN (((new.audience_team_id IS NOT NULL) AND ((new.audience_team_id IS DISTINCT FROM old.audience_team_id) OR (new.workspace_id IS DISTINCT FROM old.workspace_id)))) EXECUTE FUNCTION public.admit_review_audience_team();

CREATE TRIGGER review_delete_redacts_team_messages AFTER DELETE ON public.review FOR EACH ROW WHEN (((old.audience)::text = 'TEAM'::text)) EXECUTE FUNCTION public.redact_team_messages_resting_on_source('REVIEW');

CREATE CONSTRAINT TRIGGER review_item_scope AFTER INSERT OR UPDATE ON public.review_item DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.enforce_review_item_scope();

CREATE TRIGGER review_item_team AFTER INSERT OR UPDATE OF result_id ON public.review_item FOR EACH ROW EXECUTE FUNCTION public.guard_review_item_team();

CREATE TRIGGER review_item_write BEFORE INSERT ON public.review_item FOR EACH ROW EXECUTE FUNCTION public.guard_review_item_write();

CREATE TRIGGER review_item_write_update AFTER UPDATE ON public.review_item FOR EACH ROW EXECUTE FUNCTION public.guard_review_item_write();

CREATE CONSTRAINT TRIGGER review_job_deletes_handed_off_run AFTER DELETE ON public.review_job DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN ((old.handed_off_run_id IS NOT NULL)) EXECUTE FUNCTION public.enforce_handed_off_run();

CREATE CONSTRAINT TRIGGER review_job_handed_off_run_ended AFTER INSERT OR UPDATE OF handed_off_run_id ON public.review_job DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN ((new.handed_off_run_id IS NOT NULL)) EXECUTE FUNCTION public.enforce_handed_off_run();

CREATE TRIGGER review_job_handed_off_run_once AFTER UPDATE OF handed_off_run_id ON public.review_job FOR EACH ROW WHEN (((old.handed_off_run_id IS NOT NULL) AND (new.handed_off_run_id IS DISTINCT FROM old.handed_off_run_id))) EXECUTE FUNCTION public.guard_review_job_handed_off_run();

CREATE CONSTRAINT TRIGGER review_job_run_agrees AFTER INSERT OR UPDATE OF status, run_id ON public.review_job DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.enforce_review_job_run();

CREATE CONSTRAINT TRIGGER review_job_run_outcome AFTER INSERT OR UPDATE OF status, run_id ON public.review_job DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.enforce_agent_run_subject_outcome();

CREATE TRIGGER review_setup_ends_lineage AFTER DELETE ON public.review_setup FOR EACH ROW EXECUTE FUNCTION public.end_setup_lineage();

CREATE TRIGGER review_setup_guard AFTER UPDATE ON public.review_setup FOR EACH ROW EXECUTE FUNCTION public.guard_review_setup();

CREATE TRIGGER review_setup_team_admit BEFORE INSERT ON public.review_setup_team FOR EACH ROW EXECUTE FUNCTION public.admit_review_setup_team();

CREATE TRIGGER review_setup_team_still_admitted AFTER UPDATE ON public.review_setup_team FOR EACH ROW EXECUTE FUNCTION public.admit_review_setup_team();

CREATE TRIGGER review_transition AFTER UPDATE OF status ON public.review FOR EACH ROW EXECUTE FUNCTION public.guard_review();

CREATE TRIGGER slack_binding_guard_follows_connection AFTER INSERT OR UPDATE ON public.connection FOR EACH ROW WHEN (((new.kind)::text = 'SLACK'::text)) EXECUTE FUNCTION public.slack_binding_guard_follows_connection();

CREATE TRIGGER sync_job_maintenance_barrier AFTER UPDATE OF status ON public.sync_job FOR EACH ROW WHEN (((((new.status)::text = 'RUNNING'::text) AND ((old.status)::text <> 'RUNNING'::text)) OR (((new.status)::text = 'PENDING'::text) AND ((old.status)::text <> ALL ((ARRAY['PENDING'::character varying, 'RUNNING'::character varying])::text[]))))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER sync_job_maintenance_barrier_insert BEFORE INSERT ON public.sync_job FOR EACH ROW WHEN (((new.status)::text = ANY ((ARRAY['PENDING'::character varying, 'RUNNING'::character varying])::text[]))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER team_advice_admit BEFORE INSERT ON public.team_advice FOR EACH ROW EXECUTE FUNCTION public.admit_team_advice();

CREATE TRIGGER team_advice_decision_source_admit BEFORE INSERT ON public.team_advice_decision_source FOR EACH ROW EXECUTE FUNCTION public.admit_team_advice_decision_source();

CREATE TRIGGER team_advice_decision_source_guard AFTER UPDATE ON public.team_advice_decision_source FOR EACH ROW EXECUTE FUNCTION public.guard_team_advice_reference();

CREATE TRIGGER team_advice_guard AFTER UPDATE ON public.team_advice FOR EACH ROW EXECUTE FUNCTION public.guard_team_advice();

CREATE TRIGGER team_advice_revision_delete_redacts AFTER DELETE ON public.team_advice_revision FOR EACH ROW EXECUTE FUNCTION public.redact_team_messages_resting_on_source('ADVICE');

CREATE TRIGGER team_advice_revision_guard AFTER UPDATE ON public.team_advice_revision FOR EACH ROW EXECUTE FUNCTION public.guard_team_advice_revision();

CREATE TRIGGER team_advice_revision_stale_redacts AFTER UPDATE OF text ON public.team_advice_revision FOR EACH ROW WHEN (((old.text IS NOT NULL) AND (new.text IS NULL))) EXECUTE FUNCTION public.redact_team_messages_resting_on_source('ADVICE');

CREATE TRIGGER team_advice_source_admit BEFORE INSERT ON public.team_advice_source FOR EACH ROW EXECUTE FUNCTION public.admit_team_advice_source();

CREATE TRIGGER team_advice_source_guard AFTER UPDATE ON public.team_advice_source FOR EACH ROW EXECUTE FUNCTION public.guard_team_advice_reference();

CREATE TRIGGER team_advice_source_redacts AFTER DELETE ON public.team_advice_source FOR EACH ROW EXECUTE FUNCTION public.redact_team_advice_of_deleted_source();

CREATE TRIGGER team_context_admit BEFORE INSERT ON public.team_context FOR EACH ROW EXECUTE FUNCTION public.admit_team_context();

CREATE TRIGGER team_context_guard AFTER UPDATE ON public.team_context FOR EACH ROW EXECUTE FUNCTION public.refuse_team_content_change();

CREATE TRIGGER team_decision_admit BEFORE INSERT ON public.team_decision FOR EACH ROW EXECUTE FUNCTION public.admit_team_decision();

CREATE TRIGGER team_decision_delete BEFORE DELETE ON public.team_decision FOR EACH ROW EXECUTE FUNCTION public.refuse_team_decision_delete();

CREATE TRIGGER team_decision_guard AFTER UPDATE ON public.team_decision FOR EACH ROW EXECUTE FUNCTION public.guard_team_decision();

CREATE TRIGGER team_element_admit BEFORE INSERT ON public.team_element FOR EACH ROW EXECUTE FUNCTION public.admit_team_element();

CREATE TRIGGER team_element_guard AFTER UPDATE ON public.team_element FOR EACH ROW EXECUTE FUNCTION public.refuse_team_content_change();

CREATE TRIGGER team_element_kept AFTER DELETE ON public.team_element FOR EACH ROW EXECUTE FUNCTION public.keep_team_element_of_available_version();

CREATE TRIGGER team_feedback_admit BEFORE INSERT ON public.team_feedback FOR EACH ROW EXECUTE FUNCTION public.admit_team_feedback();

CREATE TRIGGER team_feedback_guard AFTER UPDATE ON public.team_feedback FOR EACH ROW EXECUTE FUNCTION public.refuse_team_feedback_change();

CREATE TRIGGER team_feedback_kept AFTER DELETE ON public.team_feedback FOR EACH ROW EXECUTE FUNCTION public.keep_team_feedback_of_review();

CREATE TRIGGER team_item_admit BEFORE INSERT ON public.team_item FOR EACH ROW EXECUTE FUNCTION public.admit_team_item();

CREATE TRIGGER team_item_guard AFTER UPDATE ON public.team_item FOR EACH ROW EXECUTE FUNCTION public.guard_team_item();

CREATE TRIGGER team_item_removed AFTER UPDATE OF removed_at ON public.team_item FOR EACH ROW WHEN ((new.removed_at IS NOT NULL)) EXECUTE FUNCTION public.withdraw_removed_team_item();

CREATE TRIGGER team_item_removed_record AFTER UPDATE OF removed_at ON public.team_item FOR EACH ROW WHEN ((new.removed_at IS NOT NULL)) EXECUTE FUNCTION public.remove_record_of_removed_team_item();

CREATE TRIGGER team_item_version_admit BEFORE INSERT ON public.team_item_version FOR EACH ROW EXECUTE FUNCTION public.admit_team_item_version();

CREATE TRIGGER team_item_version_content AFTER UPDATE OF state ON public.team_item_version FOR EACH ROW WHEN (((new.state)::text <> 'AVAILABLE'::text)) EXECUTE FUNCTION public.delete_ended_team_version_content();

CREATE TRIGGER team_item_version_delete_redacts AFTER DELETE ON public.team_item_version FOR EACH ROW EXECUTE FUNCTION public.redact_team_messages_resting_on_source('VERSION');

CREATE TRIGGER team_item_version_delete_redacts_team_advice AFTER DELETE ON public.team_item_version FOR EACH ROW EXECUTE FUNCTION public.redact_team_advice_of_ended_version();

CREATE TRIGGER team_item_version_end_redacts AFTER UPDATE OF state ON public.team_item_version FOR EACH ROW WHEN ((((old.state)::text = 'AVAILABLE'::text) AND ((new.state)::text <> 'AVAILABLE'::text))) EXECUTE FUNCTION public.redact_team_messages_resting_on_source('VERSION');

CREATE TRIGGER team_item_version_guard AFTER UPDATE ON public.team_item_version FOR EACH ROW EXECUTE FUNCTION public.guard_team_item_version();

CREATE TRIGGER team_item_version_redacts_team_advice AFTER UPDATE OF state ON public.team_item_version FOR EACH ROW WHEN ((((old.state)::text = 'AVAILABLE'::text) AND ((new.state)::text <> 'AVAILABLE'::text))) EXECUTE FUNCTION public.redact_team_advice_of_ended_version();

CREATE TRIGGER team_membership_removed BEFORE DELETE ON public.team_membership FOR EACH ROW EXECUTE FUNCTION public.forget_removed_team_member();

CREATE TRIGGER team_message_admit_choice BEFORE INSERT ON public.team_message FOR EACH ROW WHEN ((new.choice_problem_id IS NOT NULL)) EXECUTE FUNCTION public.admit_team_message_choice();

CREATE TRIGGER team_message_admit_member BEFORE INSERT ON public.team_message FOR EACH ROW WHEN (((new.kind)::text = 'MEMBER'::text)) EXECUTE FUNCTION public.admit_member_team_message();

CREATE CONSTRAINT TRIGGER team_message_choice_source AFTER INSERT ON public.team_message DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN ((new.choice_problem_id IS NOT NULL)) EXECUTE FUNCTION public.require_team_message_choice_source();

CREATE TRIGGER team_message_delete_redacts AFTER DELETE ON public.team_message FOR EACH ROW EXECUTE FUNCTION public.redact_citers_of_team_message();

CREATE TRIGGER team_message_detach BEFORE UPDATE OF author_account_id ON public.team_message FOR EACH ROW WHEN (((old.author_account_id IS NOT NULL) AND (new.author_account_id IS NULL) AND (new.redacted_at IS NULL))) EXECUTE FUNCTION public.empty_detached_team_message();

CREATE TRIGGER team_message_guard AFTER UPDATE ON public.team_message FOR EACH ROW EXECUTE FUNCTION public.guard_team_message();

CREATE TRIGGER team_message_source_admit BEFORE INSERT ON public.team_message_source FOR EACH ROW EXECUTE FUNCTION public.admit_team_message_source();

CREATE TRIGGER team_message_source_delete BEFORE DELETE ON public.team_message_source FOR EACH ROW EXECUTE FUNCTION public.refuse_team_message_source_delete();

CREATE TRIGGER team_message_source_guard AFTER UPDATE ON public.team_message_source FOR EACH ROW EXECUTE FUNCTION public.guard_team_message_source();

CREATE CONSTRAINT TRIGGER team_message_source_version AFTER INSERT ON public.team_message_source DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (((new.kind)::text = ANY ((ARRAY['RESULT'::character varying, 'PROBLEM'::character varying, 'REVIEW'::character varying])::text[]))) EXECUTE FUNCTION public.require_team_message_source_version();

CREATE TRIGGER team_message_tombstone_redacts AFTER UPDATE ON public.team_message FOR EACH ROW WHEN ((((old.kind)::text = 'MEMBER'::text) AND (old.redacted_at IS NULL) AND (new.redacted_at IS NOT NULL))) EXECUTE FUNCTION public.redact_citers_of_team_message();

CREATE TRIGGER team_repository_permission_removed BEFORE DELETE ON public.team_repository_permission FOR EACH ROW EXECUTE FUNCTION public.forget_removed_team_access();

CREATE TRIGGER team_result_admit BEFORE INSERT ON public.team_result FOR EACH ROW EXECUTE FUNCTION public.admit_team_result();

CREATE TRIGGER team_result_guard AFTER UPDATE ON public.team_result FOR EACH ROW EXECUTE FUNCTION public.guard_team_result();

CREATE TRIGGER team_snapshot_admit BEFORE INSERT ON public.team_snapshot FOR EACH ROW EXECUTE FUNCTION public.admit_team_snapshot();

CREATE TRIGGER team_snapshot_guard AFTER UPDATE ON public.team_snapshot FOR EACH ROW EXECUTE FUNCTION public.guard_team_snapshot();

CREATE TRIGGER team_snapshot_kept AFTER DELETE ON public.team_snapshot FOR EACH ROW EXECUTE FUNCTION public.keep_team_snapshot_of_available_version();

CREATE TRIGGER team_thread_admit BEFORE INSERT ON public.team_thread FOR EACH ROW EXECUTE FUNCTION public.admit_team_thread();

CREATE TRIGGER team_thread_guard AFTER UPDATE ON public.team_thread FOR EACH ROW EXECUTE FUNCTION public.guard_team_thread();

CREATE TRIGGER trg_account_export_inserted_fenced AFTER INSERT ON public.account_export FOR EACH ROW WHEN (((new.status)::text = 'READY'::text)) EXECUTE FUNCTION public.account_export_published_fenced();

CREATE TRIGGER trg_account_export_published_fenced AFTER UPDATE OF status ON public.account_export FOR EACH ROW WHEN ((((new.status)::text = 'READY'::text) AND ((old.status)::text IS DISTINCT FROM 'READY'::text))) EXECUTE FUNCTION public.account_export_published_fenced();

CREATE TRIGGER trg_commit_contributor_skips_erased_user BEFORE INSERT ON public.commit_contributor FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE public.commit_contributor ENABLE ALWAYS TRIGGER trg_commit_contributor_skips_erased_user;

CREATE TRIGGER trg_commit_identity_change_skips_erased_user BEFORE INSERT ON public.commit_identity_change FOR EACH ROW EXECUTE FUNCTION public.commit_identity_change_skips_erased_user();

ALTER TABLE public.commit_identity_change ENABLE ALWAYS TRIGGER trg_commit_identity_change_skips_erased_user;

CREATE TRIGGER trg_consent_decision_append_only BEFORE DELETE ON public.consent_decision FOR EACH ROW EXECUTE FUNCTION public.enforce_consent_decision_append_only();

CREATE TRIGGER trg_consent_decision_append_only_update AFTER UPDATE ON public.consent_decision FOR EACH ROW EXECUTE FUNCTION public.enforce_consent_decision_append_only();

CREATE TRIGGER trg_conversation_entry_changed_exports AFTER UPDATE OF redacted_at, edited_at ON public.conversation_entry FOR EACH ROW WHEN (((old.redacted_at IS NULL) AND (((old.kind)::text = ANY ((ARRAY['USER'::character varying, 'ANSWER'::character varying, 'DIGEST'::character varying])::text[])) OR (((old.kind)::text = 'TOOL_RESULT'::text) AND (((old.payload -> 'message'::text) ->> 'toolName'::text) = 'show_feedback'::text))) AND ((new.redacted_at IS NOT NULL) OR (new.edited_at IS DISTINCT FROM old.edited_at)))) EXECUTE FUNCTION public.account_export_message_changed();

CREATE TRIGGER trg_conversation_entry_deleted_exports AFTER DELETE ON public.conversation_entry REFERENCING OLD TABLE AS deleted_entries FOR EACH STATEMENT EXECUTE FUNCTION public.account_export_messages_deleted();

CREATE TRIGGER trg_feedback_changed_exports
    AFTER UPDATE OF state, body, destination, delivered_at, person_account_id ON public.feedback
    FOR EACH ROW
    WHEN (OLD.person_account_id IS NOT NULL AND OLD.delivered_at IS NOT NULL
          AND public.account_export_feedback_state_visible(OLD.state)
          AND (NOT public.account_export_feedback_state_visible(NEW.state)
               OR (OLD.body, OLD.destination, OLD.delivered_at, OLD.person_account_id)
                  IS DISTINCT FROM (NEW.body, NEW.destination, NEW.delivered_at, NEW.person_account_id)))
    EXECUTE FUNCTION public.account_export_feedback_changed();

CREATE TRIGGER trg_feedback_copy_changed_exports
    AFTER UPDATE OF state, kind, path, start_line, end_line, body, posted_at ON public.feedback_copy
    FOR EACH ROW
    WHEN (OLD.state = 'POSTED' AND OLD.posted_at IS NOT NULL
          AND (OLD.state, OLD.kind, OLD.path, OLD.start_line, OLD.end_line, OLD.body, OLD.posted_at)
              IS DISTINCT FROM (NEW.state, NEW.kind, NEW.path, NEW.start_line, NEW.end_line, NEW.body, NEW.posted_at))
    EXECUTE FUNCTION public.account_export_feedback_copy_changed();

CREATE TRIGGER trg_feedback_copy_deleted_exports AFTER DELETE ON public.feedback_copy REFERENCING OLD TABLE AS deleted_parts FOR EACH STATEMENT EXECUTE FUNCTION public.account_export_feedback_parts_deleted();

CREATE TRIGGER trg_feedback_decision_withdrawn_exports AFTER INSERT ON public.feedback_decision REFERENCING NEW TABLE AS withdrawals FOR EACH STATEMENT EXECUTE FUNCTION public.account_export_feedback_withdrawn();

CREATE TRIGGER trg_feedback_deleted_exports AFTER DELETE ON public.feedback REFERENCING OLD TABLE AS deleted_feedback FOR EACH STATEMENT EXECUTE FUNCTION public.account_export_feedback_deleted();

CREATE TRIGGER trg_feedback_response_deleted_exports AFTER DELETE ON public.feedback_response REFERENCING OLD TABLE AS deleted_parts FOR EACH STATEMENT EXECUTE FUNCTION public.account_export_feedback_parts_deleted();

CREATE TRIGGER trg_git_commit_actors_skip_erased_user BEFORE INSERT ON public.git_commit FOR EACH ROW EXECUTE FUNCTION public.git_commit_actors_skip_erased_user();

ALTER TABLE public.git_commit ENABLE ALWAYS TRIGGER trg_git_commit_actors_skip_erased_user;

CREATE TRIGGER trg_issue_assignee_skips_erased_user BEFORE INSERT OR UPDATE OF user_id ON public.issue_assignee FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE public.issue_assignee ENABLE ALWAYS TRIGGER trg_issue_assignee_skips_erased_user;

CREATE TRIGGER trg_issue_merger_skips_erased_user BEFORE INSERT OR UPDATE OF merged_by_id ON public.issue FOR EACH ROW EXECUTE FUNCTION public.issue_merger_skips_erased_user();

ALTER TABLE public.issue ENABLE ALWAYS TRIGGER trg_issue_merger_skips_erased_user;

CREATE TRIGGER trg_issued_jwt_browser_session BEFORE INSERT ON public.issued_jwt FOR EACH ROW EXECUTE FUNCTION public.issued_jwt_browser_session();

CREATE TRIGGER trg_item_event_actor_skips_erased_user BEFORE INSERT OR UPDATE OF actor_user_id ON public.item_event FOR EACH ROW EXECUTE FUNCTION public.item_event_actor_skips_erased_user();

ALTER TABLE public.item_event ENABLE ALWAYS TRIGGER trg_item_event_actor_skips_erased_user;

CREATE TRIGGER trg_organization_membership_skips_erased_user BEFORE INSERT OR UPDATE ON public.organization_membership FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE public.organization_membership ENABLE ALWAYS TRIGGER trg_organization_membership_skips_erased_user;

CREATE TRIGGER trg_person_data_request_admitted_exports AFTER UPDATE OF state ON public.person_data_request FOR EACH ROW WHEN ((((new.state)::text = 'ERASING'::text) AND ((old.state)::text IS DISTINCT FROM 'ERASING'::text) AND (new.selections_json IS NOT NULL))) EXECUTE FUNCTION public.account_export_erasure_admitted();

CREATE TRIGGER trg_person_data_request_inserted_exports AFTER INSERT ON public.person_data_request FOR EACH ROW WHEN ((((new.state)::text = 'ERASING'::text) AND (new.selections_json IS NOT NULL))) EXECUTE FUNCTION public.account_export_erasure_admitted();

CREATE TRIGGER trg_person_data_request_reselected_exports AFTER UPDATE OF selections_json ON public.person_data_request FOR EACH ROW WHEN ((((new.state)::text = ANY ((ARRAY['ERASING'::character varying, 'FAILED'::character varying])::text[])) AND (((old.state)::text = 'ERASING'::text) OR ((new.state)::text = 'FAILED'::text)) AND (new.selections_json IS NOT NULL) AND (new.selections_json IS DISTINCT FROM old.selections_json))) EXECUTE FUNCTION public.account_export_erasure_admitted();

CREATE TRIGGER trg_personal_goal_export_changed AFTER INSERT OR DELETE OR UPDATE OF words ON public.personal_goal FOR EACH ROW EXECUTE FUNCTION public.personal_goal_export_changed();

CREATE TRIGGER trg_privacy_journal_backup_horizon_write BEFORE INSERT OR DELETE OR UPDATE OR TRUNCATE ON public.privacy_journal_backup_horizon FOR EACH STATEMENT EXECUTE FUNCTION public.privacy_journal_backup_horizon_write_fence();

CREATE TRIGGER trg_project_team_removed_work_end AFTER UPDATE OF removed_at ON public.project_team FOR EACH ROW WHEN (((old.removed_at IS NULL) AND (new.removed_at IS NOT NULL))) EXECUTE FUNCTION public.delete_work_end_of_removed_project_team();

CREATE TRIGGER trg_pull_request_requested_reviewers_skips_erased_user BEFORE INSERT OR UPDATE OF user_id ON public.pull_request_requested_reviewers FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE public.pull_request_requested_reviewers ENABLE ALWAYS TRIGGER trg_pull_request_requested_reviewers_skips_erased_user;

CREATE TRIGGER trg_repository_collaborator_skips_erased_user BEFORE INSERT OR UPDATE ON public.repository_collaborator FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE public.repository_collaborator ENABLE ALWAYS TRIGGER trg_repository_collaborator_skips_erased_user;

CREATE TRIGGER trg_reserve_workspace_slug BEFORE INSERT OR UPDATE OF slug ON public.workspace FOR EACH ROW EXECUTE FUNCTION public.reserve_workspace_slug();

CREATE TRIGGER trg_review_thread_resolver_skips_erased_user BEFORE INSERT OR UPDATE OF resolved_by_id ON public.pull_request_review_thread FOR EACH ROW EXECUTE FUNCTION public.review_thread_resolver_skips_erased_user();

ALTER TABLE public.pull_request_review_thread ENABLE ALWAYS TRIGGER trg_review_thread_resolver_skips_erased_user;

CREATE TRIGGER trg_slack_grant_changed_exports AFTER UPDATE ON public.slack_personal_context_grant FOR EACH ROW WHEN ((old.revoked_at IS DISTINCT FROM new.revoked_at)) EXECUTE FUNCTION public.account_export_slack_grant_changed();

CREATE TRIGGER trg_slack_grant_deleted_exports AFTER DELETE ON public.slack_personal_context_grant REFERENCING OLD TABLE AS deleted_grants FOR EACH STATEMENT EXECUTE FUNCTION public.account_export_slack_grants_deleted();

CREATE TRIGGER trg_team_membership_skips_erased_user BEFORE INSERT OR UPDATE ON public.team_membership FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE public.team_membership ENABLE ALWAYS TRIGGER trg_team_membership_skips_erased_user;

CREATE TRIGGER trg_team_message_deleted_exports AFTER DELETE ON public.team_message REFERENCING OLD TABLE AS deleted_messages FOR EACH STATEMENT EXECUTE FUNCTION public.account_export_team_messages_deleted();

CREATE TRIGGER trg_team_message_erased_exports AFTER UPDATE ON public.team_message FOR EACH ROW WHEN (((old.author_account_id IS NOT NULL) AND (old.redacted_at IS NULL) AND (new.redacted_at IS NOT NULL))) EXECUTE FUNCTION public.account_export_team_message_erased();

CREATE TRIGGER trg_user_keeps_erasure_tombstone BEFORE INSERT OR UPDATE ON public."user" FOR EACH ROW EXECUTE FUNCTION public.user_keeps_erasure_tombstone();

ALTER TABLE public."user" ENABLE ALWAYS TRIGGER trg_user_keeps_erasure_tombstone;

CREATE TRIGGER usage_release_no_delete BEFORE DELETE ON public.usage_release FOR EACH ROW EXECUTE FUNCTION public.guard_usage_release();

CREATE TRIGGER usage_release_no_update AFTER UPDATE ON public.usage_release FOR EACH ROW EXECUTE FUNCTION public.guard_usage_release();

CREATE TRIGGER workspace_kind_fixed AFTER UPDATE OF kind, personal_account_id ON public.workspace FOR EACH ROW EXECUTE FUNCTION public.guard_workspace_kind();

CREATE TRIGGER workspace_llm_model_end_own_call_pool AFTER DELETE OR UPDATE OF call_pool_id ON public.workspace_llm_model FOR EACH ROW EXECUTE FUNCTION public.llm_model_ends_own_call_pool();

CREATE TRIGGER workspace_llm_model_own_call_pool BEFORE INSERT OR UPDATE OF call_pool_id ON public.workspace_llm_model FOR EACH ROW EXECUTE FUNCTION public.llm_model_gets_own_call_pool('own-workspace-model-');

CREATE TRIGGER workspace_status_narrows_authority BEFORE UPDATE OF status ON public.workspace FOR EACH ROW EXECUTE FUNCTION public.status_narrows_authority();

CREATE TRIGGER workspace_status_narrows_bindings AFTER UPDATE OF status ON public.workspace FOR EACH ROW EXECUTE FUNCTION public.workspace_status_narrows_bindings();

CREATE TRIGGER workspace_transition AFTER UPDATE OF status ON public.workspace FOR EACH ROW EXECUTE FUNCTION public.guard_workspace();

ALTER TABLE ONLY public.team_repository_permission
    ADD CONSTRAINT "FK7qxvqq8p6690vtdux47lsg8b1" FOREIGN KEY (team_id) REFERENCES public.team(id);

ALTER TABLE ONLY public.team_repository_permission
    ADD CONSTRAINT "FK92gtctw6ca02527qjja7gns9f" FOREIGN KEY (repository_id) REFERENCES public.repository(id);

ALTER TABLE ONLY public.commit_identity_resolution
    ADD CONSTRAINT "FKd6udiu1dapb4dekc66f4fcxk3" FOREIGN KEY (repository_id) REFERENCES public.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.repository_to_monitor
    ADD CONSTRAINT "FKdkxnkm4a2wyw0d5k63gh2st64" FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.commit_identity_resolution
    ADD CONSTRAINT "FKe0lyki78jcrc0m3w6ms3d2bss" FOREIGN KEY (commit_id) REFERENCES public.git_commit(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_membership
    ADD CONSTRAINT "FKnkpwi3whks92uvhn5qe71v4k6" FOREIGN KEY (user_id) REFERENCES public."user"(id);

ALTER TABLE ONLY public.team_membership
    ADD CONSTRAINT "FKrf92vmiawfvyhxcmigcg10opm" FOREIGN KEY (team_id) REFERENCES public.team(id);

ALTER TABLE ONLY public.commit_identity_resolution
    ADD CONSTRAINT "FKy7gp4dsg6yb3xivtb07fljal" FOREIGN KEY (contributor_id) REFERENCES public.commit_contributor(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.connection_provider_repair
    ADD CONSTRAINT connection_provider_repair_repair_id_fkey FOREIGN KEY (repair_id) REFERENCES public.provider_resource_repair(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.label
    ADD CONSTRAINT fk2951edbl9g9y8ee1q97e2ff75 FOREIGN KEY (repository_id) REFERENCES public.repository(id);

ALTER TABLE ONLY public.issue_assignee
    ADD CONSTRAINT fk2cfu8w8wjb9vosy4hbrme0rqe FOREIGN KEY (user_id) REFERENCES public."user"(id);

ALTER TABLE ONLY public.pull_request_requested_reviewers
    ADD CONSTRAINT fk6dld06xx8rh9xhqfnca070a0i FOREIGN KEY (pull_request_id) REFERENCES public.issue(id);

ALTER TABLE ONLY public.issue
    ADD CONSTRAINT fk76s4b6ncspm9bk35y49xh4s9t FOREIGN KEY (repository_id) REFERENCES public.repository(id);

ALTER TABLE ONLY public.issue
    ADD CONSTRAINT fk7t1o4tuel06m9bn4dppqmiod6 FOREIGN KEY (milestone_id) REFERENCES public.milestone(id);

ALTER TABLE ONLY public.issue_comment
    ADD CONSTRAINT fk8wy5rxggrte2ntcq80g7o7210 FOREIGN KEY (issue_id) REFERENCES public.issue(id);

ALTER TABLE ONLY public.activity_automation
    ADD CONSTRAINT fk_activity_automation_user FOREIGN KEY (user_id) REFERENCES public."user"(id);

ALTER TABLE ONLY public.activity_automation
    ADD CONSTRAINT fk_activity_automation_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.activity_event
    ADD CONSTRAINT fk_activity_event_actor FOREIGN KEY (actor_id) REFERENCES public."user"(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.activity_event
    ADD CONSTRAINT fk_activity_event_repository FOREIGN KEY (repository_id) REFERENCES public.repository(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.activity_event
    ADD CONSTRAINT fk_activity_event_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.commit_contributor
    ADD CONSTRAINT fk_commit_contributor_commit FOREIGN KEY (commit_id) REFERENCES public.git_commit(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.commit_contributor
    ADD CONSTRAINT fk_commit_contributor_user FOREIGN KEY (user_id) REFERENCES public."user"(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.commit_file_change
    ADD CONSTRAINT fk_commit_file_change_commit FOREIGN KEY (commit_id) REFERENCES public.git_commit(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.commit_pull_request
    ADD CONSTRAINT fk_commit_pr_commit FOREIGN KEY (commit_id) REFERENCES public.git_commit(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.commit_pull_request
    ADD CONSTRAINT fk_commit_pr_pull_request FOREIGN KEY (pull_request_id) REFERENCES public.issue(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.connection_activity
    ADD CONSTRAINT fk_connection_activity_connection FOREIGN KEY (connection_id) REFERENCES public.connection(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.connection_activity
    ADD CONSTRAINT fk_connection_activity_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.connection_audit
    ADD CONSTRAINT fk_connection_audit_connection FOREIGN KEY (connection_id) REFERENCES public.connection(id);

ALTER TABLE ONLY public.connection_provider_repair
    ADD CONSTRAINT fk_connection_provider_repair_owner FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.connection
    ADD CONSTRAINT fk_connection_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.consent_decision
    ADD CONSTRAINT fk_consent_decision_account FOREIGN KEY (account_id) REFERENCES public.account(id);

ALTER TABLE ONLY public.git_commit
    ADD CONSTRAINT fk_git_commit_author FOREIGN KEY (author_id) REFERENCES public."user"(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.git_commit
    ADD CONSTRAINT fk_git_commit_committer FOREIGN KEY (committer_id) REFERENCES public."user"(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.git_commit
    ADD CONSTRAINT fk_git_commit_repository FOREIGN KEY (repository_id) REFERENCES public.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.issue_blocking
    ADD CONSTRAINT fk_issue_blocking_blocked FOREIGN KEY (blocked_issue_id) REFERENCES public.issue(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.issue_blocking
    ADD CONSTRAINT fk_issue_blocking_blocking FOREIGN KEY (blocking_issue_id) REFERENCES public.issue(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.issue_comment
    ADD CONSTRAINT fk_issue_comment_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id);

ALTER TABLE ONLY public.issue
    ADD CONSTRAINT fk_issue_issue_type FOREIGN KEY (issue_type_id) REFERENCES public.issue_type(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.issue
    ADD CONSTRAINT fk_issue_parent_issue FOREIGN KEY (parent_issue_id) REFERENCES public.issue(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.issue
    ADD CONSTRAINT fk_issue_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id);

ALTER TABLE ONLY public.issue_type
    ADD CONSTRAINT fk_issue_type_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.label
    ADD CONSTRAINT fk_label_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id);

ALTER TABLE ONLY public.llm_model
    ADD CONSTRAINT fk_llm_model_connection FOREIGN KEY (connection_id) REFERENCES public.llm_connection(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.llm_model_price
    ADD CONSTRAINT fk_llm_model_price_model FOREIGN KEY (model_id) REFERENCES public.llm_model(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.milestone
    ADD CONSTRAINT fk_milestone_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id);

ALTER TABLE ONLY public.workspace_onboarding_settings
    ADD CONSTRAINT fk_onboarding_settings_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.organization
    ADD CONSTRAINT fk_organization_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id);

ALTER TABLE ONLY public.passkey_challenge
    ADD CONSTRAINT fk_passkey_challenge_account FOREIGN KEY (account_id) REFERENCES public.account(id);

ALTER TABLE ONLY public.passkey_credential
    ADD CONSTRAINT fk_passkey_credential_account FOREIGN KEY (account_id) REFERENCES public.account(id);

ALTER TABLE ONLY public.passkey_recovery_code
    ADD CONSTRAINT fk_passkey_recovery_code_account FOREIGN KEY (account_id) REFERENCES public.account(id);

ALTER TABLE ONLY public.personal_model_assignment
    ADD CONSTRAINT fk_personal_model_assignment_model FOREIGN KEY (llm_model_id) REFERENCES public.llm_model(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.pull_request_review_comment
    ADD CONSTRAINT fk_pr_review_comment_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id);

ALTER TABLE ONLY public.pull_request_review_comment
    ADD CONSTRAINT fk_pr_review_comment_reply FOREIGN KEY (in_reply_to_id) REFERENCES public.pull_request_review_comment(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.pull_request_review_comment
    ADD CONSTRAINT fk_pr_review_comment_thread FOREIGN KEY (thread_id) REFERENCES public.pull_request_review_thread(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.pull_request_review
    ADD CONSTRAINT fk_pr_review_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id);

ALTER TABLE ONLY public.pull_request_review_thread
    ADD CONSTRAINT fk_pr_review_thread_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id);

ALTER TABLE ONLY public.pull_request_review_thread
    ADD CONSTRAINT fk_pr_review_thread_pull_request FOREIGN KEY (pull_request_id) REFERENCES public.issue(id);

ALTER TABLE ONLY public.pull_request_review_thread
    ADD CONSTRAINT fk_pr_review_thread_root_comment FOREIGN KEY (root_comment_id) REFERENCES public.pull_request_review_comment(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.practice_group
    ADD CONSTRAINT fk_practice_group_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workspace_practice_repository
    ADD CONSTRAINT fk_practice_repository_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.practice
    ADD CONSTRAINT fk_practice_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.pull_request_closing_issue
    ADD CONSTRAINT fk_pull_request_closing_issue_issue FOREIGN KEY (issue_id) REFERENCES public.issue(id);

ALTER TABLE ONLY public.pull_request_closing_issue
    ADD CONSTRAINT fk_pull_request_closing_issue_pull_request FOREIGN KEY (pull_request_id) REFERENCES public.issue(id);

ALTER TABLE ONLY public.pull_request_requested_team
    ADD CONSTRAINT fk_pull_request_requested_team_pull_request FOREIGN KEY (pull_request_id) REFERENCES public.issue(id);

ALTER TABLE ONLY public.pull_request_requested_team
    ADD CONSTRAINT fk_pull_request_requested_team_team FOREIGN KEY (team_id) REFERENCES public.team(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.pull_request_review_thread
    ADD CONSTRAINT fk_pull_request_review_thread_resolved_by FOREIGN KEY (resolved_by_id) REFERENCES public."user"(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.repository_collaborator
    ADD CONSTRAINT fk_repository_collaborator_repository FOREIGN KEY (repository_id) REFERENCES public.repository(id);

ALTER TABLE ONLY public.repository_collaborator
    ADD CONSTRAINT fk_repository_collaborator_user FOREIGN KEY (user_id) REFERENCES public."user"(id);

ALTER TABLE ONLY public.repository
    ADD CONSTRAINT fk_repository_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE ONLY public.repository
    ADD CONSTRAINT fk_repository_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id);

ALTER TABLE ONLY public.research_disclosure_subject
    ADD CONSTRAINT fk_research_disclosure_subject_disclosure FOREIGN KEY (disclosure_id, workspace_id) REFERENCES public.research_disclosure(id, workspace_id);

ALTER TABLE ONLY public.resource_reader
    ADD CONSTRAINT fk_resource_reader_repository_to_monitor FOREIGN KEY (repository_to_monitor_id, workspace_id) REFERENCES public.repository_to_monitor(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.sync_job
    ADD CONSTRAINT fk_sync_job_connection FOREIGN KEY (connection_id) REFERENCES public.connection(id);

ALTER TABLE ONLY public.sync_job
    ADD CONSTRAINT fk_sync_job_connection_workspace FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY public.sync_job
    ADD CONSTRAINT fk_sync_job_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.team
    ADD CONSTRAINT fk_team_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id);

ALTER TABLE ONLY public."user"
    ADD CONSTRAINT fk_user_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id);

ALTER TABLE ONLY public.workspace_model_assignment
    ADD CONSTRAINT fk_workspace_model_assignment_instance_model FOREIGN KEY (instance_model_id) REFERENCES public.llm_model(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workspace_model_assignment
    ADD CONSTRAINT fk_workspace_model_assignment_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_model_assignment
    ADD CONSTRAINT fk_workspace_model_assignment_workspace_model FOREIGN KEY (workspace_model_id) REFERENCES public.workspace_llm_model(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workspace_slug_history
    ADD CONSTRAINT fk_workspace_slug_history_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_team_label_filter
    ADD CONSTRAINT fk_workspace_team_label_filter_label FOREIGN KEY (label_id) REFERENCES public.label(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_team_label_filter
    ADD CONSTRAINT fk_workspace_team_label_filter_team FOREIGN KEY (team_id) REFERENCES public.team(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_team_label_filter
    ADD CONSTRAINT fk_workspace_team_label_filter_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_team_repository_settings
    ADD CONSTRAINT fk_workspace_team_repo_settings_repository FOREIGN KEY (repository_id) REFERENCES public.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_team_repository_settings
    ADD CONSTRAINT fk_workspace_team_repo_settings_team FOREIGN KEY (team_id) REFERENCES public.team(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_team_repository_settings
    ADD CONSTRAINT fk_workspace_team_repo_settings_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_team_settings
    ADD CONSTRAINT fk_workspace_team_settings_team FOREIGN KEY (team_id) REFERENCES public.team(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_team_settings
    ADD CONSTRAINT fk_workspace_team_settings_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_llm_connection
    ADD CONSTRAINT fk_ws_llm_connection_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_llm_model
    ADD CONSTRAINT fk_ws_llm_model_connection FOREIGN KEY (connection_id) REFERENCES public.workspace_llm_connection(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_llm_model
    ADD CONSTRAINT fk_ws_llm_model_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.milestone
    ADD CONSTRAINT fkbjhs37s6qmqtd330gu9mit6w0 FOREIGN KEY (repository_id) REFERENCES public.repository(id);

ALTER TABLE ONLY public.pull_request_review_comment
    ADD CONSTRAINT fkbx1g5jpdegymhyv9pbk2jdgfw FOREIGN KEY (review_id) REFERENCES public.pull_request_review(id);

ALTER TABLE ONLY public.issue_comment
    ADD CONSTRAINT fkdy6oeojymud1wna20olqgyt31 FOREIGN KEY (author_id) REFERENCES public."user"(id);

ALTER TABLE ONLY public.pull_request_review
    ADD CONSTRAINT fkeehfcwrodfu61gremlcvhgir5 FOREIGN KEY (author_id) REFERENCES public."user"(id);

ALTER TABLE ONLY public.milestone
    ADD CONSTRAINT fkg6ieho7gomiumy85puy6l13f1 FOREIGN KEY (creator_id) REFERENCES public."user"(id);

ALTER TABLE ONLY public.pull_request_review
    ADD CONSTRAINT fkio96gq2jetvy6a4in9nl8vkvd FOREIGN KEY (pull_request_id) REFERENCES public.issue(id);

ALTER TABLE ONLY public.pull_request_requested_reviewers
    ADD CONSTRAINT fkioq4g5aksr97l6qyl4g5l63tn FOREIGN KEY (user_id) REFERENCES public."user"(id);

ALTER TABLE ONLY public.issue_label
    ADD CONSTRAINT fkit5n9c0frugu5m8xqsxtps63r FOREIGN KEY (issue_id) REFERENCES public.issue(id);

ALTER TABLE ONLY public.issue_assignee
    ADD CONSTRAINT fkocgmsva4p5e8ic9k5dbjqa15u FOREIGN KEY (issue_id) REFERENCES public.issue(id);

ALTER TABLE ONLY public.pull_request_review_comment
    ADD CONSTRAINT fkohqvdiswptbm0h8cniq7r1tgq FOREIGN KEY (pull_request_id) REFERENCES public.issue(id);

ALTER TABLE ONLY public.issue
    ADD CONSTRAINT fkqvnu6vslj5txt8xencru8m6x4 FOREIGN KEY (merged_by_id) REFERENCES public."user"(id);

ALTER TABLE ONLY public.issue
    ADD CONSTRAINT fkrwr6v8fiqetuiuvfjcvie8s85 FOREIGN KEY (author_id) REFERENCES public."user"(id);

ALTER TABLE ONLY public.pull_request_review_comment
    ADD CONSTRAINT fktl08ieowbl171xem2bciho7kw FOREIGN KEY (author_id) REFERENCES public."user"(id);

ALTER TABLE ONLY public.issue_label
    ADD CONSTRAINT fkxbk5rr30kkb6k4ech7x4vh9h FOREIGN KEY (label_id) REFERENCES public.label(id);

ALTER TABLE ONLY public.account_export
    ADD CONSTRAINT sfk_account_export_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.account_feature
    ADD CONSTRAINT sfk_account_feature_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.account_public_activity_hidden_by_default
    ADD CONSTRAINT sfk_account_public_activity_hidden_by_default_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.agent_action
    ADD CONSTRAINT sfk_agent_action_subject_account FOREIGN KEY (subject_account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.agent_action
    ADD CONSTRAINT sfk_agent_action_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.agent_run
    ADD CONSTRAINT sfk_agent_run_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.agent_sandbox
    ADD CONSTRAINT sfk_agent_sandbox_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE public.auth_event
    ADD CONSTRAINT sfk_auth_event_account_id FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE public.auth_event
    ADD CONSTRAINT sfk_auth_event_acting_account_id FOREIGN KEY (acting_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE public.auth_event
    ADD CONSTRAINT sfk_auth_event_git_provider_id FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id);

ALTER TABLE public.auth_event
    ADD CONSTRAINT sfk_auth_event_identity FOREIGN KEY (identity_id) REFERENCES public.identity(id) ON DELETE SET NULL;

ALTER TABLE public.auth_event
    ADD CONSTRAINT sfk_auth_event_viewed_account FOREIGN KEY (viewed_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE public.auth_event
    ADD CONSTRAINT sfk_auth_event_viewed_user_id FOREIGN KEY (viewed_actor_id) REFERENCES public."user"(id) ON DELETE SET NULL;

ALTER TABLE public.auth_event
    ADD CONSTRAINT sfk_auth_event_workspace_id FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.basis_advice_edge
    ADD CONSTRAINT sfk_basis_advice_edge_revision FOREIGN KEY (revision_id) REFERENCES public.practice_advice_revision(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.basis_edge
    ADD CONSTRAINT sfk_basis_edge_source FOREIGN KEY (source_id, workspace_id) REFERENCES public.conversation_entry(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.basis_source_edge
    ADD CONSTRAINT sfk_basis_source_edge_turn FOREIGN KEY (turn_id, workspace_id) REFERENCES public.conversation_turn(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.card_command
    ADD CONSTRAINT sfk_card_command_copy_feedback FOREIGN KEY (copy_feedback_id, workspace_id) REFERENCES public.feedback(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.card_command
    ADD CONSTRAINT sfk_card_command_feedback FOREIGN KEY (feedback_id, workspace_id) REFERENCES public.feedback(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.card_command
    ADD CONSTRAINT sfk_card_command_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.client_session
    ADD CONSTRAINT sfk_client_session_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.client_sign_in_handoff
    ADD CONSTRAINT sfk_client_sign_in_handoff_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.composer_transcript_part
    ADD CONSTRAINT sfk_composer_transcript_part_run FOREIGN KEY (run_id, workspace_id) REFERENCES public.agent_run(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.config_audit_event
    ADD CONSTRAINT sfk_config_audit_event_acting_account_id FOREIGN KEY (acting_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.config_audit_event
    ADD CONSTRAINT sfk_config_audit_event_actor_account_id FOREIGN KEY (actor_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.config_audit_event
    ADD CONSTRAINT sfk_config_audit_event_mcp_client_grant FOREIGN KEY (mcp_client_grant_id) REFERENCES public.mcp_client_grant(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.config_audit_event
    ADD CONSTRAINT sfk_config_audit_event_workspace_id FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.connection_activity
    ADD CONSTRAINT sfk_connection_activity_connection_workspace FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.connection_audit
    ADD CONSTRAINT sfk_connection_audit_actor_account FOREIGN KEY (actor_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.connection_audit
    ADD CONSTRAINT sfk_connection_audit_connection_workspace FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY public.connection_provider_repair
    ADD CONSTRAINT sfk_connection_provider_repair_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.conversation
    ADD CONSTRAINT sfk_conversation_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.conversation_entry
    ADD CONSTRAINT sfk_conversation_entry_conversation FOREIGN KEY (conversation_id, workspace_id, account_id) REFERENCES public.conversation(id, workspace_id, account_id) ON UPDATE CASCADE ON DELETE CASCADE;

ALTER TABLE ONLY public.conversation_entry
    ADD CONSTRAINT sfk_conversation_entry_turn FOREIGN KEY (turn_id, workspace_id) REFERENCES public.conversation_turn(id, workspace_id) ON DELETE SET NULL (turn_id);

ALTER TABLE ONLY public.conversation_entry
    ADD CONSTRAINT sfk_conversation_entry_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.conversation
    ADD CONSTRAINT sfk_conversation_parent FOREIGN KEY (parent_conversation_id, workspace_id) REFERENCES public.conversation(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.conversation
    ADD CONSTRAINT sfk_conversation_parent_entry FOREIGN KEY (parent_entry_id, workspace_id) REFERENCES public.conversation_entry(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.conversation_turn
    ADD CONSTRAINT sfk_conversation_turn_conversation FOREIGN KEY (conversation_id, workspace_id, account_id) REFERENCES public.conversation(id, workspace_id, account_id) ON UPDATE CASCADE ON DELETE CASCADE;

ALTER TABLE ONLY public.conversation_turn
    ADD CONSTRAINT sfk_conversation_turn_run FOREIGN KEY (run_id, workspace_id) REFERENCES public.agent_run(id, workspace_id);

ALTER TABLE ONLY public.conversation_turn
    ADD CONSTRAINT sfk_conversation_turn_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.conversation
    ADD CONSTRAINT sfk_conversation_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.feedback_basis
    ADD CONSTRAINT sfk_feedback_basis_feedback FOREIGN KEY (feedback_id, workspace_id) REFERENCES public.feedback(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_basis
    ADD CONSTRAINT sfk_feedback_basis_feedback_person FOREIGN KEY (feedback_id, person_account_id, workspace_id) REFERENCES public.feedback(id, person_account_id, workspace_id) ON DELETE CASCADE DEFERRABLE;

ALTER TABLE ONLY public.feedback_basis
    ADD CONSTRAINT sfk_feedback_basis_problem FOREIGN KEY (problem_id, result_id, workspace_id) REFERENCES public.problem(id, result_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_basis
    ADD CONSTRAINT sfk_feedback_basis_result FOREIGN KEY (result_id, workspace_id) REFERENCES public.result(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_basis
    ADD CONSTRAINT sfk_feedback_basis_result_person FOREIGN KEY (result_id, person_account_id, workspace_id) REFERENCES public.result(id, person_account_id, workspace_id) ON DELETE CASCADE DEFERRABLE;

ALTER TABLE ONLY public.feedback_basis
    ADD CONSTRAINT sfk_feedback_basis_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.feedback_copied_identity
    ADD CONSTRAINT sfk_feedback_copied_identity_feedback FOREIGN KEY (feedback_id, workspace_id) REFERENCES public.feedback(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_copy
    ADD CONSTRAINT sfk_feedback_copy_conversation_entry FOREIGN KEY (conversation_entry_id, workspace_id) REFERENCES public.conversation_entry(id, workspace_id) ON DELETE SET NULL (conversation_entry_id);

ALTER TABLE ONLY public.feedback_copy
    ADD CONSTRAINT sfk_feedback_copy_conversation_turn FOREIGN KEY (conversation_turn_id, workspace_id) REFERENCES public.conversation_turn(id, workspace_id) ON DELETE SET NULL (conversation_turn_id);

ALTER TABLE ONLY public.feedback_copy
    ADD CONSTRAINT sfk_feedback_copy_feedback FOREIGN KEY (feedback_id, workspace_id) REFERENCES public.feedback(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_copy
    ADD CONSTRAINT sfk_feedback_copy_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.feedback_decision
    ADD CONSTRAINT sfk_feedback_decision_actor FOREIGN KEY (actor_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.feedback_decision
    ADD CONSTRAINT sfk_feedback_decision_feedback FOREIGN KEY (feedback_id, workspace_id) REFERENCES public.feedback(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_decision
    ADD CONSTRAINT sfk_feedback_decision_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.feedback
    ADD CONSTRAINT sfk_feedback_developer FOREIGN KEY (workspace_id, person_account_id) REFERENCES public.membership(workspace_id, account_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.feedback
    ADD CONSTRAINT sfk_feedback_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.feedback
    ADD CONSTRAINT sfk_feedback_replaces FOREIGN KEY (replaces_id, workspace_id) REFERENCES public.feedback(id, workspace_id) ON DELETE SET NULL (replaces_id);

ALTER TABLE ONLY public.feedback_response
    ADD CONSTRAINT sfk_feedback_response_feedback FOREIGN KEY (feedback_id, workspace_id) REFERENCES public.feedback(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_response
    ADD CONSTRAINT sfk_feedback_response_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.feedback
    ADD CONSTRAINT sfk_feedback_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.feedback_thread_resolution
    ADD CONSTRAINT sfk_feedback_thread_resolution_copy FOREIGN KEY (copy_id, workspace_id) REFERENCES public.feedback_copy(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback
    ADD CONSTRAINT sfk_feedback_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.github_installation_request
    ADD CONSTRAINT sfk_github_installation_request_decided_by FOREIGN KEY (decided_by_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.github_installation_request
    ADD CONSTRAINT sfk_github_installation_request_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.growth_point
    ADD CONSTRAINT sfk_growth_point_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.growth_point
    ADD CONSTRAINT sfk_growth_point_work_ref FOREIGN KEY (work_ref, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE SET NULL (work_ref);

ALTER TABLE ONLY public.growth_point
    ADD CONSTRAINT sfk_growth_point_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.host_pairing
    ADD CONSTRAINT sfk_host_pairing_account FOREIGN KEY (approved_account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.identity
    ADD CONSTRAINT sfk_identity_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.identity
    ADD CONSTRAINT sfk_identity_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.identity_restriction
    ADD CONSTRAINT sfk_identity_restriction_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.identity_restriction
    ADD CONSTRAINT sfk_identity_restriction_request FOREIGN KEY (active_request_id) REFERENCES public.person_data_request(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.instance_llm_settings
    ADD CONSTRAINT sfk_instance_llm_settings_updated_by_account FOREIGN KEY (updated_by_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.instance_settings
    ADD CONSTRAINT sfk_instance_settings_changed_by_account FOREIGN KEY (silent_mode_changed_by_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.issued_jwt
    ADD CONSTRAINT sfk_issued_jwt_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.issued_jwt
    ADD CONSTRAINT sfk_issued_jwt_session FOREIGN KEY (session_id) REFERENCES public.client_session(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT sfk_item_event_actor FOREIGN KEY (actor_user_id) REFERENCES public."user"(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT sfk_item_event_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT sfk_item_event_requester FOREIGN KEY (requested_by_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT sfk_item_event_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.item
    ADD CONSTRAINT sfk_item_parent FOREIGN KEY (parent_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.item
    ADD CONSTRAINT sfk_item_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.llm_call_permit
    ADD CONSTRAINT sfk_llm_call_permit_pool FOREIGN KEY (pool_id) REFERENCES public.llm_call_pool(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.llm_model
    ADD CONSTRAINT sfk_llm_model_call_pool FOREIGN KEY (call_pool_id) REFERENCES public.llm_call_pool(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.llm_model_workspace_grant
    ADD CONSTRAINT sfk_llm_model_grant_model FOREIGN KEY (model_id) REFERENCES public.llm_model(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.llm_model_workspace_grant
    ADD CONSTRAINT sfk_llm_model_grant_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.llm_usage_event
    ADD CONSTRAINT sfk_llm_usage_event_payer_account FOREIGN KEY (payer_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.llm_usage_event
    ADD CONSTRAINT sfk_llm_usage_event_report_run FOREIGN KEY (run_id) REFERENCES public.agent_run(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.llm_usage_event
    ADD CONSTRAINT sfk_llm_usage_event_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE SET NULL (review_id);

ALTER TABLE ONLY public.llm_usage_event
    ADD CONSTRAINT sfk_llm_usage_event_run FOREIGN KEY (run_id, workspace_id) REFERENCES public.agent_run(id, workspace_id) ON DELETE SET NULL (run_id);

ALTER TABLE ONLY public.llm_usage_event
    ADD CONSTRAINT sfk_llm_usage_event_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mcp_client_grant
    ADD CONSTRAINT sfk_mcp_client_grant_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.membership
    ADD CONSTRAINT sfk_membership_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.membership
    ADD CONSTRAINT sfk_membership_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.mentor_attempt_basis
    ADD CONSTRAINT sfk_mentor_attempt_basis_attempt FOREIGN KEY (account_id, owner_kind, attempt_id) REFERENCES public.mentor_attempt(account_id, owner_kind, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_attempt_basis
    ADD CONSTRAINT sfk_mentor_attempt_basis_attempt_team FOREIGN KEY (team_id, workspace_id, attempt_id) REFERENCES public.mentor_attempt(team_id, workspace_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_attempt_basis_edge
    ADD CONSTRAINT sfk_mentor_attempt_basis_edge_basis FOREIGN KEY (account_id, owner_kind, attempt_id) REFERENCES public.mentor_attempt_basis(account_id, owner_kind, attempt_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_attempt_basis_edge
    ADD CONSTRAINT sfk_mentor_attempt_basis_edge_basis_team FOREIGN KEY (team_id, workspace_id, attempt_id) REFERENCES public.mentor_attempt_basis(team_id, workspace_id, attempt_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_attempt
    ADD CONSTRAINT sfk_mentor_attempt_request FOREIGN KEY (account_id, owner_kind, request_id) REFERENCES public.mentor_request(account_id, owner_kind, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_attempt
    ADD CONSTRAINT sfk_mentor_attempt_request_team FOREIGN KEY (team_id, workspace_id, request_id) REFERENCES public.mentor_request(team_id, workspace_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_attempt
    ADD CONSTRAINT sfk_mentor_attempt_request_work_place FOREIGN KEY (work_place_id, workspace_id, request_id) REFERENCES public.mentor_request(work_place_id, workspace_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_attempt
    ADD CONSTRAINT sfk_mentor_attempt_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_check_in
    ADD CONSTRAINT sfk_mentor_check_in_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_contact_settings
    ADD CONSTRAINT sfk_mentor_contact_settings_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_effect
    ADD CONSTRAINT sfk_mentor_effect_original FOREIGN KEY (account_id, owner_kind, retracts_effect_id) REFERENCES public.mentor_effect(account_id, owner_kind, id);

ALTER TABLE ONLY public.mentor_effect
    ADD CONSTRAINT sfk_mentor_effect_original_team FOREIGN KEY (team_id, workspace_id, retracts_effect_id) REFERENCES public.mentor_effect(team_id, workspace_id, id);

ALTER TABLE ONLY public.mentor_effect
    ADD CONSTRAINT sfk_mentor_effect_request FOREIGN KEY (account_id, owner_kind, request_id) REFERENCES public.mentor_request(account_id, owner_kind, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_effect
    ADD CONSTRAINT sfk_mentor_effect_request_team FOREIGN KEY (team_id, workspace_id, request_id) REFERENCES public.mentor_request(team_id, workspace_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_effect
    ADD CONSTRAINT sfk_mentor_effect_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_event
    ADD CONSTRAINT sfk_mentor_event_request FOREIGN KEY (account_id, owner_kind, request_id) REFERENCES public.mentor_request(account_id, owner_kind, id);

ALTER TABLE ONLY public.mentor_event
    ADD CONSTRAINT sfk_mentor_event_request_team FOREIGN KEY (team_id, workspace_id, request_id) REFERENCES public.mentor_request(team_id, workspace_id, id);

ALTER TABLE ONLY public.mentor_event
    ADD CONSTRAINT sfk_mentor_event_request_work_place FOREIGN KEY (work_place_id, workspace_id, request_id) REFERENCES public.mentor_request(work_place_id, workspace_id, id);

ALTER TABLE ONLY public.mentor_event
    ADD CONSTRAINT sfk_mentor_event_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_event
    ADD CONSTRAINT sfk_mentor_event_source FOREIGN KEY (account_id, owner_kind, source_id) REFERENCES public.mentor_source(account_id, owner_kind, id);

ALTER TABLE ONLY public.mentor_event
    ADD CONSTRAINT sfk_mentor_event_source_team FOREIGN KEY (team_id, workspace_id, source_id) REFERENCES public.mentor_source(team_id, workspace_id, id);

ALTER TABLE ONLY public.mentor_event
    ADD CONSTRAINT sfk_mentor_event_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_message
    ADD CONSTRAINT sfk_mentor_message_parent FOREIGN KEY (account_id, place_id, parent_message_id) REFERENCES public.mentor_message(account_id, place_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_message
    ADD CONSTRAINT sfk_mentor_message_place FOREIGN KEY (account_id, place_id) REFERENCES public.mentor_place(account_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_message
    ADD CONSTRAINT sfk_mentor_message_request FOREIGN KEY (account_id, owner_kind, request_id) REFERENCES public.mentor_request(account_id, owner_kind, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_place
    ADD CONSTRAINT sfk_mentor_place_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_request
    ADD CONSTRAINT sfk_mentor_request_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_request
    ADD CONSTRAINT sfk_mentor_request_source FOREIGN KEY (account_id, owner_kind, source_id) REFERENCES public.mentor_source(account_id, owner_kind, id);

ALTER TABLE ONLY public.mentor_request
    ADD CONSTRAINT sfk_mentor_request_source_team FOREIGN KEY (team_id, workspace_id, source_id) REFERENCES public.mentor_source(team_id, workspace_id, id);

ALTER TABLE ONLY public.mentor_request
    ADD CONSTRAINT sfk_mentor_request_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_source
    ADD CONSTRAINT sfk_mentor_source_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_source
    ADD CONSTRAINT sfk_mentor_source_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_team_owner
    ADD CONSTRAINT sfk_mentor_team_owner_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentor_team_owner
    ADD CONSTRAINT sfk_mentor_team_owner_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.notification_subscription
    ADD CONSTRAINT sfk_notification_subscription_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.oauth_state_nonce
    ADD CONSTRAINT sfk_oauth_state_nonce_actor_account FOREIGN KEY (actor_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.oauth_state_nonce
    ADD CONSTRAINT sfk_oauth_state_nonce_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.organization_membership
    ADD CONSTRAINT sfk_organization_membership_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.organization_membership
    ADD CONSTRAINT sfk_organization_membership_user FOREIGN KEY (user_id) REFERENCES public."user"(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.outline_collection
    ADD CONSTRAINT sfk_outline_collection_connection FOREIGN KEY (connection_id) REFERENCES public.connection(id);

ALTER TABLE ONLY public.outline_collection
    ADD CONSTRAINT sfk_outline_collection_connection_workspace FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY public.outline_collection
    ADD CONSTRAINT sfk_outline_collection_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.outline_document
    ADD CONSTRAINT sfk_outline_document_connection FOREIGN KEY (connection_id) REFERENCES public.connection(id);

ALTER TABLE ONLY public.outline_document
    ADD CONSTRAINT sfk_outline_document_connection_workspace FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY public.outline_document
    ADD CONSTRAINT sfk_outline_document_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.person_data_external_removal
    ADD CONSTRAINT sfk_person_data_external_removal_request FOREIGN KEY (request_id) REFERENCES public.person_data_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.person_data_reply_deletion
    ADD CONSTRAINT sfk_person_data_reply_deletion_request FOREIGN KEY (request_id) REFERENCES public.person_data_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.person_data_request
    ADD CONSTRAINT sfk_person_data_request_administrator FOREIGN KEY (administrator_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.personal_goal
    ADD CONSTRAINT sfk_personal_goal_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.practice_advice
    ADD CONSTRAINT sfk_practice_advice_account FOREIGN KEY (person_account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.practice_advice
    ADD CONSTRAINT sfk_practice_advice_practice FOREIGN KEY (practice_id, workspace_id) REFERENCES public.practice(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.practice_advice_receipt
    ADD CONSTRAINT sfk_practice_advice_receipt_advice FOREIGN KEY (advice_id, person_account_id, workspace_id) REFERENCES public.practice_advice(id, person_account_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.practice_advice_revision
    ADD CONSTRAINT sfk_practice_advice_revision_advice FOREIGN KEY (advice_id, person_account_id, workspace_id) REFERENCES public.practice_advice(id, person_account_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.practice_advice_source
    ADD CONSTRAINT sfk_practice_advice_source_problem FOREIGN KEY (problem_id, result_id, workspace_id) REFERENCES public.problem(id, result_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.practice_advice_source
    ADD CONSTRAINT sfk_practice_advice_source_result FOREIGN KEY (result_id, person_account_id, workspace_id) REFERENCES public.result(id, person_account_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.practice_advice_source
    ADD CONSTRAINT sfk_practice_advice_source_revision FOREIGN KEY (revision_id, person_account_id, workspace_id) REFERENCES public.practice_advice_revision(id, person_account_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.practice_advice
    ADD CONSTRAINT sfk_practice_advice_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.practice
    ADD CONSTRAINT sfk_practice_current_version FOREIGN KEY (current_version_id, id, workspace_id) REFERENCES public.practice_version(id, practice_id, workspace_id) DEFERRABLE INITIALLY DEFERRED;

ALTER TABLE ONLY public.practice
    ADD CONSTRAINT sfk_practice_group FOREIGN KEY (group_id, workspace_id) REFERENCES public.practice_group(id, workspace_id) ON DELETE SET NULL (group_id);

ALTER TABLE ONLY public.practice_version
    ADD CONSTRAINT sfk_practice_version_creator FOREIGN KEY (created_by_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.practice_version
    ADD CONSTRAINT sfk_practice_version_practice FOREIGN KEY (practice_id, workspace_id) REFERENCES public.practice(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.practice_version
    ADD CONSTRAINT sfk_practice_version_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.problem_lineage
    ADD CONSTRAINT sfk_problem_lineage_prior_problem FOREIGN KEY (prior_problem_id, prior_result_id, workspace_id) REFERENCES public.problem(id, result_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.problem_lineage
    ADD CONSTRAINT sfk_problem_lineage_prior_result FOREIGN KEY (prior_result_id, workspace_id) REFERENCES public.result(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.problem_lineage
    ADD CONSTRAINT sfk_problem_lineage_problem FOREIGN KEY (problem_id, result_id, workspace_id) REFERENCES public.problem(id, result_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.problem_lineage
    ADD CONSTRAINT sfk_problem_lineage_result FOREIGN KEY (result_id, workspace_id) REFERENCES public.result(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.problem
    ADD CONSTRAINT sfk_problem_result FOREIGN KEY (result_id, workspace_id) REFERENCES public.result(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.problem
    ADD CONSTRAINT sfk_problem_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.product_feedback
    ADD CONSTRAINT sfk_product_feedback_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.product_feedback_filing
    ADD CONSTRAINT sfk_product_feedback_filing_feedback FOREIGN KEY (feedback_id) REFERENCES public.product_feedback(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.product_feedback
    ADD CONSTRAINT sfk_product_feedback_resolver FOREIGN KEY (resolved_by_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.product_feedback
    ADD CONSTRAINT sfk_product_feedback_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.project_team_join_link
    ADD CONSTRAINT sfk_project_team_join_link_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.project_team_member
    ADD CONSTRAINT sfk_project_team_member_membership FOREIGN KEY (account_id, workspace_id) REFERENCES public.membership(account_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.project_team_member
    ADD CONSTRAINT sfk_project_team_member_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.project_team_placement
    ADD CONSTRAINT sfk_project_team_placement_applied_account FOREIGN KEY (applied_account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.project_team_placement
    ADD CONSTRAINT sfk_project_team_placement_provider FOREIGN KEY (provider_registration_id) REFERENCES public.login_provider(registration_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.project_team_placement
    ADD CONSTRAINT sfk_project_team_placement_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.project_team_placement
    ADD CONSTRAINT sfk_project_team_placement_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.project_team_repository
    ADD CONSTRAINT sfk_project_team_repository_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.project_team
    ADD CONSTRAINT sfk_project_team_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.provider_credential_pause
    ADD CONSTRAINT sfk_provider_credential_pause_connection_workspace FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.provider_credential_pause
    ADD CONSTRAINT sfk_provider_credential_pause_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.provider_event_step
    ADD CONSTRAINT sfk_provider_event_step_event FOREIGN KEY (event_id) REFERENCES public.provider_event(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.provider_event
    ADD CONSTRAINT sfk_provider_event_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.reply_coverage
    ADD CONSTRAINT sfk_reply_coverage_request FOREIGN KEY (account_id, request_id) REFERENCES public.mentor_request(account_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.research_disclosure
    ADD CONSTRAINT sfk_research_disclosure_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.resource_reader
    ADD CONSTRAINT sfk_resource_reader_provider FOREIGN KEY (provider_id) REFERENCES public.identity_provider(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.result
    ADD CONSTRAINT sfk_result_developer FOREIGN KEY (workspace_id, person_account_id) REFERENCES public.membership(workspace_id, account_id) ON DELETE RESTRICT DEFERRABLE;

ALTER TABLE ONLY public.result
    ADD CONSTRAINT sfk_result_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.result_mark
    ADD CONSTRAINT sfk_result_mark_creator FOREIGN KEY (created_by_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.result_mark
    ADD CONSTRAINT sfk_result_mark_remover FOREIGN KEY (removed_by_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.result_mark
    ADD CONSTRAINT sfk_result_mark_result FOREIGN KEY (result_id, workspace_id) REFERENCES public.result(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.result_mark
    ADD CONSTRAINT sfk_result_mark_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.result
    ADD CONSTRAINT sfk_result_practice FOREIGN KEY (practice_id, workspace_id) REFERENCES public.practice(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.result
    ADD CONSTRAINT sfk_result_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.result
    ADD CONSTRAINT sfk_result_version FOREIGN KEY (practice_version_id, practice_id, workspace_id) REFERENCES public.practice_version(id, practice_id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.result
    ADD CONSTRAINT sfk_result_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_attempt_input
    ADD CONSTRAINT sfk_review_attempt_input_job FOREIGN KEY (job_id, workspace_id) REFERENCES public.review_job(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_attempt_input
    ADD CONSTRAINT sfk_review_attempt_input_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review
    ADD CONSTRAINT sfk_review_batch FOREIGN KEY (batch_id, workspace_id) REFERENCES public.review_batch(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_batch
    ADD CONSTRAINT sfk_review_batch_confirmer FOREIGN KEY (confirmed_by_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.review_batch
    ADD CONSTRAINT sfk_review_batch_cursor FOREIGN KEY (cursor_item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_batch
    ADD CONSTRAINT sfk_review_batch_requester FOREIGN KEY (requested_by_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.review_batch
    ADD CONSTRAINT sfk_review_batch_schedule FOREIGN KEY (schedule_id, workspace_id) REFERENCES public.review_schedule(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_batch_target
    ADD CONSTRAINT sfk_review_batch_target_batch FOREIGN KEY (batch_id, workspace_id) REFERENCES public.review_batch(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_batch_target
    ADD CONSTRAINT sfk_review_batch_target_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_batch_target
    ADD CONSTRAINT sfk_review_batch_target_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_batch
    ADD CONSTRAINT sfk_review_batch_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_composition_basis
    ADD CONSTRAINT sfk_review_composition_basis_job FOREIGN KEY (job_id, workspace_id) REFERENCES public.review_job(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_composition_basis
    ADD CONSTRAINT sfk_review_composition_basis_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review
    ADD CONSTRAINT sfk_review_event FOREIGN KEY (event_id, workspace_id) REFERENCES public.item_event(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review
    ADD CONSTRAINT sfk_review_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_item_copied_identity
    ADD CONSTRAINT sfk_review_item_copied_identity_member FOREIGN KEY (review_id, practice_id, item_id, workspace_id) REFERENCES public.review_item(review_id, practice_id, item_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_item
    ADD CONSTRAINT sfk_review_item_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_item
    ADD CONSTRAINT sfk_review_item_job FOREIGN KEY (job_id, workspace_id) REFERENCES public.review_job(id, workspace_id) ON DELETE SET NULL (job_id);

ALTER TABLE ONLY public.review_item
    ADD CONSTRAINT sfk_review_item_practice FOREIGN KEY (review_id, practice_id, workspace_id) REFERENCES public.review_practice(review_id, practice_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_item
    ADD CONSTRAINT sfk_review_item_result FOREIGN KEY (result_id, practice_id, item_id, workspace_id) REFERENCES public.result(id, practice_id, item_id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_item
    ADD CONSTRAINT sfk_review_item_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_job
    ADD CONSTRAINT sfk_review_job_handed_off_run FOREIGN KEY (handed_off_run_id, workspace_id) REFERENCES public.agent_run(id, workspace_id);

ALTER TABLE ONLY public.review_job
    ADD CONSTRAINT sfk_review_job_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_job
    ADD CONSTRAINT sfk_review_job_run FOREIGN KEY (run_id, workspace_id) REFERENCES public.agent_run(id, workspace_id);

ALTER TABLE ONLY public.review_job_script_run
    ADD CONSTRAINT sfk_review_job_script_run_job FOREIGN KEY (job_id, workspace_id) REFERENCES public.review_job(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_job_script_run
    ADD CONSTRAINT sfk_review_job_script_run_version FOREIGN KEY (practice_version_id, practice_id, workspace_id) REFERENCES public.practice_version(id, practice_id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_job_script_run
    ADD CONSTRAINT sfk_review_job_script_run_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_job
    ADD CONSTRAINT sfk_review_job_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_practice
    ADD CONSTRAINT sfk_review_practice_practice FOREIGN KEY (practice_id, workspace_id) REFERENCES public.practice(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_practice
    ADD CONSTRAINT sfk_review_practice_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_practice
    ADD CONSTRAINT sfk_review_practice_version FOREIGN KEY (practice_version_id, practice_id, workspace_id) REFERENCES public.practice_version(id, practice_id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_practice
    ADD CONSTRAINT sfk_review_practice_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review
    ADD CONSTRAINT sfk_review_requester FOREIGN KEY (requested_by_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.review_schedule
    ADD CONSTRAINT sfk_review_schedule_creator FOREIGN KEY (created_by_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.review_schedule
    ADD CONSTRAINT sfk_review_schedule_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_scope_repository
    ADD CONSTRAINT sfk_review_scope_repository_monitor FOREIGN KEY (repository_monitor_id, workspace_id) REFERENCES public.repository_to_monitor(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_scope_repository
    ADD CONSTRAINT sfk_review_scope_repository_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review
    ADD CONSTRAINT sfk_review_setup FOREIGN KEY (setup_id, workspace_id) REFERENCES public.review_setup(id, workspace_id) ON DELETE SET NULL (setup_id);

ALTER TABLE ONLY public.review_setup_practice
    ADD CONSTRAINT sfk_review_setup_practice_practice FOREIGN KEY (practice_id, workspace_id) REFERENCES public.practice(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_setup_practice
    ADD CONSTRAINT sfk_review_setup_practice_setup FOREIGN KEY (setup_id, workspace_id) REFERENCES public.review_setup(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_setup_team
    ADD CONSTRAINT sfk_review_setup_team_setup FOREIGN KEY (setup_id, workspace_id) REFERENCES public.review_setup(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_setup
    ADD CONSTRAINT sfk_review_setup_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review
    ADD CONSTRAINT sfk_review_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.slack_binding_guard
    ADD CONSTRAINT sfk_slack_binding_guard_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.slack_channel_consent_event
    ADD CONSTRAINT sfk_slack_channel_consent_event_actor FOREIGN KEY (actor_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.slack_channel_consent_event
    ADD CONSTRAINT sfk_slack_channel_consent_event_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.slack_message
    ADD CONSTRAINT sfk_slack_message_author FOREIGN KEY (workspace_id, author_account_id) REFERENCES public.membership(workspace_id, account_id) ON DELETE SET NULL (author_account_id);

ALTER TABLE ONLY public.slack_message
    ADD CONSTRAINT sfk_slack_message_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.slack_monitored_channel
    ADD CONSTRAINT sfk_slack_monitored_channel_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.slack_participant_consent
    ADD CONSTRAINT sfk_slack_participant_consent_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.slack_personal_context_grant
    ADD CONSTRAINT sfk_slack_personal_context_grant_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.slack_personal_context_grant
    ADD CONSTRAINT sfk_slack_personal_context_grant_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.slack_thread
    ADD CONSTRAINT sfk_slack_thread_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.support_share
    ADD CONSTRAINT sfk_support_share_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.support_share
    ADD CONSTRAINT sfk_support_share_recipient FOREIGN KEY (recipient_account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.support_share
    ADD CONSTRAINT sfk_support_share_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_advice_decision_source
    ADD CONSTRAINT sfk_team_advice_decision_source_revision FOREIGN KEY (revision_id, team_id, workspace_id) REFERENCES public.team_advice_revision(id, team_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_advice
    ADD CONSTRAINT sfk_team_advice_practice FOREIGN KEY (practice_id, workspace_id) REFERENCES public.practice(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_advice_revision
    ADD CONSTRAINT sfk_team_advice_revision_advice FOREIGN KEY (advice_id, team_id, workspace_id) REFERENCES public.team_advice(id, team_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_advice_source
    ADD CONSTRAINT sfk_team_advice_source_result FOREIGN KEY (result_id, team_id, workspace_id) REFERENCES public.team_result(result_id, team_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_advice_source
    ADD CONSTRAINT sfk_team_advice_source_revision FOREIGN KEY (revision_id, team_id, workspace_id) REFERENCES public.team_advice_revision(id, team_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_context
    ADD CONSTRAINT sfk_team_context_version FOREIGN KEY (version_id, workspace_id) REFERENCES public.team_item_version(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_decision
    ADD CONSTRAINT sfk_team_decision_author FOREIGN KEY (decided_by) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.team_decision
    ADD CONSTRAINT sfk_team_decision_supersedes FOREIGN KEY (supersedes_id, team_id, workspace_id) REFERENCES public.team_decision(id, team_id, workspace_id);

ALTER TABLE ONLY public.team_decision
    ADD CONSTRAINT sfk_team_decision_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_element
    ADD CONSTRAINT sfk_team_element_parent FOREIGN KEY (snapshot_id, parent_element_id) REFERENCES public.team_element(snapshot_id, element_id) DEFERRABLE INITIALLY DEFERRED;

ALTER TABLE ONLY public.team_element
    ADD CONSTRAINT sfk_team_element_snapshot FOREIGN KEY (snapshot_id, workspace_id) REFERENCES public.team_snapshot(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_feedback
    ADD CONSTRAINT sfk_team_feedback_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_item
    ADD CONSTRAINT sfk_team_item_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_item_version
    ADD CONSTRAINT sfk_team_item_version_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.team_item(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_item_version
    ADD CONSTRAINT sfk_team_item_version_submitter FOREIGN KEY (submitted_by) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.team_join_block
    ADD CONSTRAINT sfk_team_join_block_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_join_block
    ADD CONSTRAINT sfk_team_join_block_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_message
    ADD CONSTRAINT sfk_team_message_author FOREIGN KEY (author_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.team_message_source
    ADD CONSTRAINT sfk_team_message_source_message FOREIGN KEY (message_id, team_id, workspace_id) REFERENCES public.team_message(id, team_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_message
    ADD CONSTRAINT sfk_team_message_thread FOREIGN KEY (thread_id, team_id, workspace_id) REFERENCES public.team_thread(id, team_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_project_work_end
    ADD CONSTRAINT sfk_team_project_work_end_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_result
    ADD CONSTRAINT sfk_team_result_result FOREIGN KEY (result_id, workspace_id) REFERENCES public.result(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_snapshot
    ADD CONSTRAINT sfk_team_snapshot_version FOREIGN KEY (version_id, workspace_id) REFERENCES public.team_item_version(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_thread
    ADD CONSTRAINT sfk_team_thread_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_thread
    ADD CONSTRAINT sfk_team_thread_team FOREIGN KEY (team_id, workspace_id) REFERENCES public.project_team(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.team_work_retention
    ADD CONSTRAINT sfk_team_work_retention_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.work_copy_generation
    ADD CONSTRAINT sfk_work_copy_generation_account FOREIGN KEY (account_id) REFERENCES public.account(id);

ALTER TABLE ONLY public.work_copy_generation
    ADD CONSTRAINT sfk_work_copy_generation_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.work_place_handoff
    ADD CONSTRAINT sfk_work_place_handoff_job FOREIGN KEY (job_id, workspace_id) REFERENCES public.review_job(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.work_place_handoff
    ADD CONSTRAINT sfk_work_place_handoff_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_model_assignment
    ADD CONSTRAINT sfk_workspace_model_assignment_workspace_model_scope FOREIGN KEY (workspace_model_id, workspace_id) REFERENCES public.workspace_llm_model(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workspace_namespace_erasure_connection
    ADD CONSTRAINT sfk_workspace_namespace_erasure_connection_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace
    ADD CONSTRAINT sfk_workspace_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE ONLY public.workspace
    ADD CONSTRAINT sfk_workspace_personal_account FOREIGN KEY (personal_account_id) REFERENCES public.account(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workspace_llm_model
    ADD CONSTRAINT sfk_ws_llm_model_call_pool FOREIGN KEY (call_pool_id) REFERENCES public.llm_call_pool(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.workspace_llm_model
    ADD CONSTRAINT sfk_ws_llm_model_connection_scope FOREIGN KEY (connection_id, workspace_id) REFERENCES public.workspace_llm_connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE public.account_export ENABLE ROW LEVEL SECURITY;

CREATE POLICY account_export_owner ON public.account_export TO hephaestus_app USING ((account_id = public.current_owner_account())) WITH CHECK ((account_id = public.current_owner_account()));

ALTER TABLE public.card_command ENABLE ROW LEVEL SECURITY;

CREATE POLICY card_command_owner ON public.card_command TO hephaestus_app USING ((workspace_id = public.current_owner_workspace())) WITH CHECK ((workspace_id = public.current_owner_workspace()));

ALTER TABLE public.mentor_attempt ENABLE ROW LEVEL SECURITY;

ALTER TABLE public.mentor_attempt_basis ENABLE ROW LEVEL SECURITY;

ALTER TABLE public.mentor_attempt_basis_edge ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentor_attempt_basis_edge_member_erasure ON public.mentor_attempt_basis_edge FOR DELETE TO hephaestus_app USING ((account_id = public.current_owner_account()));

CREATE POLICY mentor_attempt_basis_edge_owner ON public.mentor_attempt_basis_edge TO hephaestus_app USING ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account()))) WITH CHECK ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account())));

CREATE POLICY mentor_attempt_basis_edge_team ON public.mentor_attempt_basis_edge TO hephaestus_app USING ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team()))) WITH CHECK ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team())));

CREATE POLICY mentor_attempt_basis_member_erasure ON public.mentor_attempt_basis FOR DELETE TO hephaestus_app USING ((account_id = public.current_owner_account()));

CREATE POLICY mentor_attempt_basis_owner ON public.mentor_attempt_basis TO hephaestus_app USING ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account()))) WITH CHECK ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account())));

CREATE POLICY mentor_attempt_basis_team ON public.mentor_attempt_basis TO hephaestus_app USING ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team()))) WITH CHECK ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team())));

CREATE POLICY mentor_attempt_member_erasure ON public.mentor_attempt FOR DELETE TO hephaestus_app USING ((account_id = public.current_owner_account()));

CREATE POLICY mentor_attempt_owner ON public.mentor_attempt TO hephaestus_app USING ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account()))) WITH CHECK ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account())));

CREATE POLICY mentor_attempt_team ON public.mentor_attempt TO hephaestus_app USING ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team()))) WITH CHECK ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team())));

CREATE POLICY mentor_attempt_work_place ON public.mentor_attempt TO hephaestus_app USING ((((owner_kind)::text = 'WORK_PLACE'::text) AND (workspace_id = public.current_owner_workspace()) AND (work_place_id = public.current_owner_work_place()))) WITH CHECK ((((owner_kind)::text = 'WORK_PLACE'::text) AND (workspace_id = public.current_owner_workspace()) AND (work_place_id = public.current_owner_work_place())));

ALTER TABLE public.mentor_check_in ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentor_check_in_owner ON public.mentor_check_in TO hephaestus_app USING ((account_id = public.current_owner_account())) WITH CHECK ((account_id = public.current_owner_account()));

ALTER TABLE public.mentor_contact_settings ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentor_contact_settings_owner ON public.mentor_contact_settings TO hephaestus_app USING ((account_id = public.current_owner_account())) WITH CHECK ((account_id = public.current_owner_account()));

ALTER TABLE public.mentor_effect ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentor_effect_member_erasure ON public.mentor_effect FOR DELETE TO hephaestus_app USING ((account_id = public.current_owner_account()));

CREATE POLICY mentor_effect_owner ON public.mentor_effect TO hephaestus_app USING ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account()))) WITH CHECK ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account())));

CREATE POLICY mentor_effect_team ON public.mentor_effect TO hephaestus_app USING ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team()))) WITH CHECK ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team())));

ALTER TABLE public.mentor_event ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentor_event_member_erasure ON public.mentor_event FOR DELETE TO hephaestus_app USING ((account_id = public.current_owner_account()));

CREATE POLICY mentor_event_owner ON public.mentor_event TO hephaestus_app USING ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account()))) WITH CHECK ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account())));

CREATE POLICY mentor_event_team ON public.mentor_event TO hephaestus_app USING ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team()))) WITH CHECK ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team())));

CREATE POLICY mentor_event_work_place ON public.mentor_event TO hephaestus_app USING ((((owner_kind)::text = 'WORK_PLACE'::text) AND (workspace_id = public.current_owner_workspace()) AND (work_place_id = public.current_owner_work_place()))) WITH CHECK ((((owner_kind)::text = 'WORK_PLACE'::text) AND (workspace_id = public.current_owner_workspace()) AND (work_place_id = public.current_owner_work_place())));

ALTER TABLE public.mentor_message ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentor_message_owner ON public.mentor_message TO hephaestus_app USING ((account_id = public.current_owner_account())) WITH CHECK ((account_id = public.current_owner_account()));

ALTER TABLE public.mentor_owner ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentor_owner_owner ON public.mentor_owner TO hephaestus_app USING ((account_id = public.current_owner_account())) WITH CHECK ((account_id = public.current_owner_account()));

ALTER TABLE public.mentor_place ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentor_place_owner ON public.mentor_place TO hephaestus_app USING ((account_id = public.current_owner_account())) WITH CHECK ((account_id = public.current_owner_account()));

ALTER TABLE public.mentor_request ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentor_request_member_erasure ON public.mentor_request FOR DELETE TO hephaestus_app USING ((account_id = public.current_owner_account()));

CREATE POLICY mentor_request_owner ON public.mentor_request TO hephaestus_app USING ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account()))) WITH CHECK ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account())));

CREATE POLICY mentor_request_team ON public.mentor_request TO hephaestus_app USING ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team()))) WITH CHECK ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team())));

CREATE POLICY mentor_request_work_place ON public.mentor_request TO hephaestus_app USING ((((owner_kind)::text = 'WORK_PLACE'::text) AND (workspace_id = public.current_owner_workspace()) AND (work_place_id = public.current_owner_work_place()))) WITH CHECK ((((owner_kind)::text = 'WORK_PLACE'::text) AND (workspace_id = public.current_owner_workspace()) AND (work_place_id = public.current_owner_work_place())));

ALTER TABLE public.mentor_source ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentor_source_member_erasure ON public.mentor_source FOR DELETE TO hephaestus_app USING ((account_id = public.current_owner_account()));

CREATE POLICY mentor_source_owner ON public.mentor_source TO hephaestus_app USING ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account()))) WITH CHECK ((((owner_kind)::text = 'PERSONAL'::text) AND (account_id = public.current_owner_account())));

CREATE POLICY mentor_source_team ON public.mentor_source TO hephaestus_app USING ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team()))) WITH CHECK ((((owner_kind)::text = 'TEAM'::text) AND (workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team())));

ALTER TABLE public.mentor_team_owner ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentor_team_owner_team ON public.mentor_team_owner TO hephaestus_app USING (((workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team()))) WITH CHECK (((workspace_id = public.current_owner_workspace()) AND (team_id = public.current_owner_team())));

ALTER TABLE public.personal_goal ENABLE ROW LEVEL SECURITY;

CREATE POLICY personal_goal_owner ON public.personal_goal TO hephaestus_app USING ((account_id = public.current_owner_account())) WITH CHECK ((account_id = public.current_owner_account()));

ALTER TABLE public.reply_coverage ENABLE ROW LEVEL SECURITY;

CREATE POLICY reply_coverage_owner ON public.reply_coverage TO hephaestus_app USING ((account_id = public.current_owner_account())) WITH CHECK ((account_id = public.current_owner_account()));

ALTER TABLE public.resource_reader ENABLE ROW LEVEL SECURITY;

CREATE POLICY resource_reader_owner ON public.resource_reader TO hephaestus_app USING ((workspace_id = public.current_owner_workspace())) WITH CHECK ((workspace_id = public.current_owner_workspace()));

REVOKE ALL ON FUNCTION public.card_command_export(command_keys jsonb) FROM PUBLIC;

GRANT ALL ON FUNCTION public.card_command_export(command_keys jsonb) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.card_command_keys(feedback_ids uuid[]) FROM PUBLIC;

GRANT ALL ON FUNCTION public.card_command_keys(feedback_ids uuid[]) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.erase_repository_readers(identities jsonb) FROM PUBLIC;

GRANT ALL ON FUNCTION public.erase_repository_readers(identities jsonb) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.maintain_auth_event_partitions() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.mentor_call_source(attempt uuid, epoch bigint) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_call_source(attempt uuid, epoch bigint) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_call_source(attempt uuid, epoch bigint, now timestamp with time zone) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_call_source(attempt uuid, epoch bigint, now timestamp with time zone) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_effect_action_owner(action uuid) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_effect_action_owner(action uuid) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_effect_owner(effect uuid) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_effect_owner(effect uuid) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_erase_member(account bigint, store text) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_erase_member(account bigint, store text) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_erase_places(workspace bigint, slack_only boolean) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_erase_places(workspace bigint, slack_only boolean) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_erase_slack(workspace bigint) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_erase_slack(workspace bigint) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_erase_workspace(workspace bigint) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_erase_workspace(workspace bigint) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_lock_workspace_rows(workspace bigint) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_lock_workspace_rows(workspace bigint) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_member_rows(account bigint, store text) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_member_rows(account bigint, store text) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_retract_states(originals uuid[]) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_retract_states(originals uuid[]) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_review_due(lim integer, max_claims integer) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_review_due(lim integer, max_claims integer) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_review_oldest_waiting() FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_review_oldest_waiting() TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_review_owners(after bigint, lim integer) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_review_owners(after bigint, lim integer) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_review_teams(after_workspace bigint, after_team uuid, lim integer) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_review_teams(after_workspace bigint, after_team uuid, lim integer) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_review_work_places(after_workspace bigint, after_place bigint, lim integer) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_review_work_places(after_workspace bigint, after_place bigint, lim integer) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_review_work_places_due(lim integer, max_claims integer, now timestamp with time zone) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_review_work_places_due(lim integer, max_claims integer, now timestamp with time zone) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentor_source_owner(binding bigint, container text, message text) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentor_source_owner(binding bigint, container text, message text) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.mentoring_due_work(work_kind text, max_age_seconds bigint, scope_workspace_id bigint, after_due timestamp with time zone, after_id uuid, skip_workspace_ids bigint[], skip_account_ids bigint[], max_rows integer) FROM PUBLIC;

GRANT ALL ON FUNCTION public.mentoring_due_work(work_kind text, max_age_seconds bigint, scope_workspace_id bigint, after_due timestamp with time zone, after_id uuid, skip_workspace_ids bigint[], skip_account_ids bigint[], max_rows integer) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.person_row_sweep(rule text, subject_id bigint, other_id bigint, cutoff timestamp with time zone) FROM PUBLIC;

GRANT ALL ON FUNCTION public.person_row_sweep(rule text, subject_id bigint, other_id bigint, cutoff timestamp with time zone) TO hephaestus_app;

REVOKE ALL ON FUNCTION public.repository_reader_keys(identities jsonb) FROM PUBLIC;

GRANT ALL ON FUNCTION public.repository_reader_keys(identities jsonb) TO hephaestus_app;

GRANT SELECT,INSERT ON TABLE public.privacy_journal_backup_horizon TO hephaestus_backup_reporter;

GRANT UPDATE(observed_at) ON TABLE public.privacy_journal_backup_horizon TO hephaestus_backup_reporter;

GRANT UPDATE(oldest_backup_at) ON TABLE public.privacy_journal_backup_horizon TO hephaestus_backup_reporter;

-- The default privileges of the roles script give the application every new table. It only reads this one.
REVOKE INSERT, UPDATE, DELETE ON public.privacy_journal_backup_horizon FROM hephaestus_app;
