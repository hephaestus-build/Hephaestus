-- Functions can refer to tables that follow them in the dump.

SET LOCAL check_function_bodies = false;

CREATE SCHEMA git;

CREATE SCHEMA github;

CREATE SCHEMA gitlab;

CREATE SCHEMA lifecycle_private;

ALTER SCHEMA lifecycle_private OWNER TO hephaestus_owner;

CREATE SCHEMA figma;

CREATE SCHEMA outline;

CREATE SCHEMA partman;

CREATE SCHEMA slack;

CREATE EXTENSION IF NOT EXISTS btree_gist WITH SCHEMA public;

CREATE EXTENSION IF NOT EXISTS citext WITH SCHEMA public;

CREATE EXTENSION IF NOT EXISTS pg_partman WITH SCHEMA partman;

CREATE FUNCTION github.comment_keeps_authored_text_erased() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        NEW.authored_text_erased := OLD.authored_text_erased OR NEW.authored_text_erased;
    END IF;
    IF NEW.authored_text_erased OR (NEW.author_id IS NOT NULL AND public.scm_user_erased(NEW.author_id)) THEN
        NEW := public.issue_comment_authored_text_erasure(NEW);
    END IF;
    RETURN NEW;
END
$$;

CREATE FUNCTION github.end_listings_of_deleted_repository() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.required_organization();
    PERFORM 1 FROM github.connected_repository m
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = OLD.server_id AND m.native_id = OLD.native_id
    ORDER BY m.id FOR UPDATE OF m;
    UPDATE github.connected_repository m
    SET proof_generation = m.proof_generation + 1,
        repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
        visibility_class = 'UNPROVEN',
        proof_state = CASE WHEN m.visibility_class = 'UNPROVEN' THEN m.proof_state ELSE 'PENDING' END,
        proof_reason = CASE WHEN m.visibility_class = 'UNPROVEN' THEN m.proof_reason ELSE 'AWAITING_READERS' END
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = OLD.server_id AND m.native_id = OLD.native_id;
    RETURN NULL;
END
$$;

CREATE FUNCTION github.end_proof_of_replaced_repository() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    UPDATE github.connected_repository
    SET repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
        proof_generation = GREATEST(proof_generation, OLD.proof_generation + 1),
        visibility_class = 'UNPROVEN', proof_state = 'PENDING', proof_reason = 'AWAITING_READERS'
    WHERE id = NEW.id AND workspace_id = NEW.workspace_id;
    RETURN NULL;
END
$$;

CREATE FUNCTION github.end_repository_listings(p_provider bigint, p_native bigint) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    ended integer;
BEGIN
    PERFORM public.required_organization();
    PERFORM 1 FROM github.connected_repository AS m
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = p_provider AND m.native_id = p_native
    ORDER BY m.id FOR UPDATE OF m;
    UPDATE github.connected_repository AS m
    SET proof_generation = m.proof_generation + 1,
        visibility_class = CASE WHEN m.visibility_class = 'RESTRICTED' THEN 'UNPROVEN' ELSE m.visibility_class END,
        proof_state = CASE WHEN m.visibility_class = 'RESTRICTED' THEN 'PENDING' ELSE m.proof_state END,
        proof_reason = CASE WHEN m.visibility_class = 'RESTRICTED' THEN 'AWAITING_READERS' ELSE m.proof_reason END
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = p_provider AND m.native_id = p_native;
    GET DIAGNOSTICS ended = ROW_COUNT;
    RETURN ended;
END
$$;

CREATE FUNCTION github.erase_repository_readers(identities jsonb) RETURNS bigint
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    WITH erased AS (
        DELETE FROM github.repository_access r USING github.repository_reader_keys(identities) k
    JOIN public.workspace_directory w ON w.id=k.workspace_id AND w.organization_id=public.current_organization()
        WHERE r.workspace_id = k.workspace_id AND r.connected_repository_id = k.connected_repository_id
          AND r.server_id = k.server_id AND r.reader_native_id = k.reader_native_id RETURNING 1
    ) SELECT count(*) FROM erased
$$;

ALTER FUNCTION github.erase_repository_readers(identities jsonb) OWNER TO hephaestus_owner;

CREATE FUNCTION github.forget_readers_after_transfer() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.required_organization();
    PERFORM FROM github.connected_repository m
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = NEW.server_id AND m.native_id = NEW.native_id
    ORDER BY m.id FOR UPDATE OF m;
    UPDATE github.connected_repository m SET proof_generation = m.proof_generation + 1
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = NEW.server_id AND m.native_id = NEW.native_id;
    DELETE FROM github.repository_access a USING github.connected_repository m
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = NEW.server_id AND m.native_id = NEW.native_id
      AND a.workspace_id = m.workspace_id AND a.connected_repository_id = m.id;
    UPDATE github.repository SET readers_listed_at = NULL, readers_generation = readers_generation + 1 WHERE id = NEW.id;
    RETURN NULL;
END $$;

CREATE FUNCTION github.forget_readers_of_repositories(p_repository_ids bigint[], p_user_ids bigint[]) RETURNS void
    LANGUAGE plpgsql
    AS $$
DECLARE
    target record;
BEGIN
    IF cardinality(p_repository_ids) = 0 OR cardinality(p_user_ids) = 0 THEN
        RETURN;
    END IF;
    FOR target IN
        SELECT r.server_id AS provider, array_agg(r.native_id ORDER BY r.native_id) AS repositories
        FROM github.repository AS r
        WHERE r.id = ANY (p_repository_ids)
        GROUP BY r.server_id
        ORDER BY r.server_id
    LOOP
        PERFORM github.forget_repository_reader(target.provider, target.repositories, u.native_number)
        FROM public.provider_user AS u
        WHERE u.id = ANY (p_user_ids) AND u.server_id = target.provider;
    END LOOP;
END
$$;

CREATE FUNCTION github.forget_removed_collaborator() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM github.forget_readers_of_repositories(ARRAY[OLD.repository_id], ARRAY[OLD.user_id]);
    RETURN OLD;
END
$$;

CREATE FUNCTION github.forget_removed_organization_member() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM github.forget_readers_of_repositories(
        ARRAY(SELECT r.id FROM github.repository AS r WHERE r.organization_id = OLD.organization_id),
        ARRAY[OLD.user_id]);
    RETURN OLD;
END
$$;

CREATE FUNCTION github.forget_removed_team_access() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM github.forget_readers_of_repositories(
        ARRAY[OLD.repository_id],
        ARRAY(SELECT t.user_id FROM github.team_member AS t WHERE t.team_id = OLD.team_id));
    RETURN OLD;
END
$$;

CREATE FUNCTION github.forget_removed_team_member() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM github.forget_readers_of_repositories(
        ARRAY(SELECT p.repository_id FROM github.team_repository AS p WHERE p.team_id = OLD.team_id),
        ARRAY[OLD.user_id]);
    RETURN OLD;
END
$$;

CREATE FUNCTION github.forget_repository_reader(p_provider bigint, p_repositories bigint[], p_reader bigint) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    moved integer;
BEGIN
    PERFORM public.required_organization();
    PERFORM 1 FROM github.connected_repository AS m
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = p_provider AND m.native_id = ANY (p_repositories)
    ORDER BY m.native_id, m.id FOR UPDATE OF m;
    UPDATE github.connected_repository AS m
    SET proof_generation = m.proof_generation + 1
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = p_provider AND m.native_id = ANY (p_repositories);
    GET DIAGNOSTICS moved = ROW_COUNT;
    DELETE FROM github.repository_access AS rr USING github.connected_repository m
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = p_provider AND m.native_id = ANY (p_repositories)
      AND rr.workspace_id = m.workspace_id AND rr.connected_repository_id = m.id
      AND rr.server_id = p_provider AND rr.reader_native_id = p_reader;
    RETURN moved;
END
$$;

CREATE FUNCTION github.invalidate_activity_listing() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_TABLE_NAME = 'team_repository' THEN
        UPDATE github.repository SET readers_listed_at = NULL, readers_generation = readers_generation + 1
        WHERE id = OLD.repository_id;
    ELSIF TG_TABLE_NAME = 'team_member' THEN
        UPDATE github.repository AS r SET readers_listed_at = NULL, readers_generation = readers_generation + 1
        WHERE r.id IN (SELECT p.repository_id FROM github.team_repository AS p WHERE p.team_id = OLD.team_id);
    ELSE
        UPDATE github.repository SET readers_listed_at = NULL, readers_generation = readers_generation + 1
        WHERE organization_id = OLD.organization_id;
    END IF;
    RETURN OLD;
END
$$;

CREATE FUNCTION github.milestone_keeps_authored_text_erased() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        NEW.authored_text_erased := OLD.authored_text_erased OR NEW.authored_text_erased;
    END IF;
    IF NEW.authored_text_erased OR (NEW.creator_id IS NOT NULL AND public.scm_user_erased(NEW.creator_id)) THEN
        NEW := public.milestone_authored_text_erasure(NEW);
    END IF;
    RETURN NEW;
END
$$;

CREATE FUNCTION github.move_connected_repositories(p_provider bigint, p_native bigint, p_from text) RETURNS void
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    UPDATE github.connected_repository m SET name_with_owner = r.name_with_owner
    FROM github.repository r WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
        AND r.server_id = p_provider AND r.native_id = p_native
        AND m.server_id = r.server_id AND m.native_id = r.native_id AND m.name_with_owner = p_from
$$;

CREATE FUNCTION github.narrow_connected_repositories(p_server_id bigint, p_native_id bigint) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
DECLARE
    narrowed integer;
BEGIN
    PERFORM public.required_organization();
    UPDATE github.connected_repository AS m
    SET repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
        proof_generation = m.proof_generation + 1,
        visibility_class = CASE WHEN m.visibility_class = 'WORKSPACE' THEN 'UNPROVEN' ELSE m.visibility_class END,
        proof_state = CASE WHEN m.visibility_class = 'WORKSPACE' THEN 'PENDING' ELSE m.proof_state END,
        proof_reason = CASE WHEN m.visibility_class = 'WORKSPACE' THEN 'AWAITING_READERS' ELSE m.proof_reason END
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = p_server_id AND m.native_id = $2;
    GET DIAGNOSTICS narrowed = ROW_COUNT;
    RETURN narrowed;
END
$_$;

CREATE FUNCTION github.narrow_connections_of_repository() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM github.narrow_connected_repositories(OLD.server_id, OLD.native_id);
    ELSE
        PERFORM github.narrow_connected_repositories(NEW.server_id, NEW.native_id);
    END IF;
    RETURN NULL;
END
$$;

CREATE FUNCTION github.number_names_one_thing() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE taken boolean;
BEGIN
    IF TG_OP = 'UPDATE' THEN IF (OLD.repository_id, OLD.number) = (NEW.repository_id, NEW.number) THEN RETURN NULL; END IF; END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('github.number:' || NEW.repository_id || ':' || NEW.number, 0));
    IF TG_TABLE_NAME = 'issue' THEN SELECT EXISTS (SELECT FROM github.pull_request w WHERE w.repository_id = NEW.repository_id AND w.number = NEW.number) INTO taken;
    ELSE SELECT EXISTS (SELECT FROM github.issue w WHERE w.repository_id = NEW.repository_id AND w.number = NEW.number) INTO taken; END IF;
    IF taken THEN RAISE EXCEPTION 'The other table of issues and pull requests already has this number' USING ERRCODE = 'unique_violation', CONSTRAINT = 'number_names_one_thing'; END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION github.record_repository_proof_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    previous_workspace text := pg_catalog.current_setting('hephaestus.owner_workspace', true);
BEGIN
    PERFORM pg_catalog.set_config('hephaestus.owner_workspace', NEW.workspace_id::text, true);
    IF NOT (NEW.visibility_class = 'RESTRICTED' AND NEW.proof_state = 'PROVEN') THEN
        DELETE FROM github.repository_access
        WHERE connected_repository_id = NEW.id AND workspace_id = NEW.workspace_id;
    END IF;
    PERFORM pg_catalog.set_config('hephaestus.owner_workspace', COALESCE(previous_workspace, ''), true);
    RETURN NULL;
END
$$;

CREATE FUNCTION github.record_repository_proof_change_time() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    NEW.proof_changed_at := clock_timestamp();
    RETURN NEW;
END
$$;

CREATE FUNCTION github.record_repository_proof_generation_time() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    NEW.proof_generation_at := GREATEST(NEW.proof_generation_at, clock_timestamp());
    RETURN NEW;
END
$$;

CREATE FUNCTION github.repository_reader_keys(identities jsonb) RETURNS TABLE(workspace_id bigint, connected_repository_id bigint, server_id bigint, reader_native_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT r.workspace_id, r.connected_repository_id, r.server_id, r.reader_native_id
    FROM github.repository_access r
    JOIN public.workspace_directory w ON w.id=r.workspace_id AND w.organization_id=public.current_organization()
    WHERE EXISTS (SELECT 1 FROM jsonb_to_recordset(identities) i("serverId" bigint, subject text)
                  WHERE i."serverId" = r.server_id AND i.subject = r.reader_native_id::text)
$$;

ALTER FUNCTION github.repository_reader_keys(identities jsonb) OWNER TO hephaestus_owner;

CREATE FUNCTION github.review_comment_keeps_authored_text_erased() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        NEW.authored_text_erased := OLD.authored_text_erased OR NEW.authored_text_erased;
    END IF;
    IF NEW.authored_text_erased OR (NEW.author_id IS NOT NULL AND public.scm_user_erased(NEW.author_id)) THEN
        NEW := public.pull_request_review_comment_authored_text_erasure(NEW);
    END IF;
    RETURN NEW;
END
$$;

CREATE FUNCTION github.review_keeps_authored_text_erased() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN NEW.authored_text_erased := OLD.authored_text_erased OR NEW.authored_text_erased; END IF;
    IF NEW.authored_text_erased OR (NEW.author_id IS NOT NULL AND public.scm_user_erased(NEW.author_id)) THEN
        NEW := public.pull_request_review_authored_text_erasure(NEW);
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION github.settle_repository_proofs(p_workspace bigint, p_monitor bigint, p_connection bigint) RETURNS integer
    LANGUAGE plpgsql
    AS $$
DECLARE
    settled integer;
BEGIN
    -- A change of the connection already holds the connection row. The monitors follow in forget_repository_reader
    -- order: native id, then id. The keys do not change, and scope inserts can hold KEY SHARE in any order.
    PERFORM 1 FROM github.connected_repository AS m
    WHERE m.workspace_id = p_workspace AND m.connection_id = p_connection AND (p_monitor IS NULL OR m.id = p_monitor)
    ORDER BY m.native_id, m.id FOR NO KEY UPDATE;
    UPDATE github.connected_repository AS m
    SET proof_connection_id = proof.connection_id, proof_access_generation = proof.access_generation,
        repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
        visibility_class = proof.visibility_class, proof_state = proof.proof_state, proof_reason = proof.proof_reason
    FROM github.repository_proof AS proof
    WHERE proof.monitor_id = m.id AND m.workspace_id = p_workspace AND m.connection_id = p_connection AND (p_monitor IS NULL OR m.id = p_monitor)
      AND NOT proof.is_current
      AND (m.proof_connection_id, m.proof_access_generation, m.visibility_class, m.proof_state, m.proof_reason,
           m.repository_visibility_confirmed_at, m.public_observation_at)
          IS DISTINCT FROM
          (proof.connection_id, proof.access_generation, proof.visibility_class, proof.proof_state, proof.proof_reason,
           NULL::timestamptz, NULL::timestamptz);
    GET DIAGNOSTICS settled = ROW_COUNT;
    RETURN settled;
END
$$;

CREATE FUNCTION github.store_repository_observation(p_workspace bigint, p_connection bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_observation text, p_visibility text, p_patch jsonb, p_current_access boolean, p_access_changed_at timestamp with time zone, p_public_proves_access boolean) RETURNS bigint
    LANGUAGE plpgsql
    AS $$
DECLARE
    moved_native bigint;
    current_row github.repository;
    candidate github.repository;
    monitor_current boolean := false;
    monitor_native bigint;
    metadata_current boolean := true;
    mirror_current boolean;
    written bigint;
    constraint_name text;
BEGIN
    IF p_workspace = 0 THEN
        IF p_observation NOT IN ('PRIVATE', 'METADATA') OR p_monitor IS NOT NULL OR p_connection IS NOT NULL THEN
            RETURN -1;
        END IF;
    ELSIF p_connection IS NULL THEN
        RETURN -1;
    END IF;
    IF p_observed_at IS NULL OR p_observed_at > statement_timestamp() THEN RETURN -1; END IF;

    -- Serialize observations even before a mirror exists. The row lock also orders legacy writes.
    PERFORM pg_advisory_xact_lock(hashtextextended('repository:' || p_provider || ':' || p_native, 0));
    -- All observations lock the mirror before its monitors, including restrictions that change no fields.
    SELECT r.* INTO current_row FROM github.repository AS r
    WHERE r.server_id = p_provider AND r.native_id = p_native
    FOR NO KEY UPDATE;

    IF p_monitor IS NOT NULL THEN
        SELECT m.proof_generation = p_generation AND m.proof_generation_at <= p_observed_at, m.native_id
        INTO monitor_current, monitor_native
        FROM github.connected_repository AS m
        WHERE m.workspace_id = p_workspace AND m.connection_id = p_connection AND m.server_id = p_provider AND m.id = p_monitor
        FOR UPDATE OF m;
        IF NOT FOUND OR monitor_native IS DISTINCT FROM p_native THEN RETURN -1; END IF;
        -- A read that began with an earlier access can end a proof but cannot give one.
        monitor_current := monitor_current AND p_current_access;
        PERFORM github.settle_repository_proofs(p_workspace, p_monitor, p_connection);
        metadata_current := monitor_current;
    ELSIF p_workspace <> 0 THEN
        -- A queued payload carries receipt time. A read of an unmonitored repository carries request time.
        -- Compare that time with the latest generation of the monitor now bound to this source.
        SELECT GREATEST(m.proof_generation_at, p_access_changed_at) < p_observed_at INTO metadata_current
        FROM github.connected_repository AS m
        WHERE m.workspace_id = p_workspace AND m.connection_id = p_connection
            AND m.server_id = p_provider AND m.native_id = p_native
        FOR UPDATE OF m;
        IF NOT FOUND THEN metadata_current := true; END IF;
    END IF;

    IF p_observation = 'NOT_FOUND' THEN
        IF p_monitor IS NULL THEN RETURN -1; END IF;
        UPDATE github.connected_repository AS m
        SET unavailable_since = COALESCE(unavailable_since, statement_timestamp()),
            unavailable_retry_at = CASE WHEN unavailable_since IS NULL THEN statement_timestamp()
                ELSE statement_timestamp() + interval '1 day' END,
            repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
            proof_generation = proof_generation + 1,
            visibility_class = 'UNPROVEN', proof_state = 'FAILED', proof_reason = 'RESOURCE_UNAVAILABLE'
        WHERE m.workspace_id = p_workspace AND m.connection_id = p_connection AND m.id = p_monitor
            AND m.server_id = p_provider AND m.native_id = p_native;
        RETURN COALESCE(current_row.id, 0);
    END IF;

    mirror_current := metadata_current
        AND (current_row.metadata_observed_at IS NULL OR current_row.metadata_observed_at < p_observed_at);
    IF p_observation = 'PUBLIC' AND monitor_current IS NOT TRUE THEN RETURN -1; END IF;
    IF p_patch IS NOT NULL AND mirror_current THEN
        candidate := jsonb_populate_record(current_row, p_patch);
        BEGIN
            IF candidate.name_with_owner IS DISTINCT FROM current_row.name_with_owner
                    AND (current_row.id IS NOT NULL OR p_workspace <> 0) THEN
                -- The provider shows this repository at the path, so the older copy there moved or is gone. It gets a
                -- path that no provider permits, until its own next answer names its present one. A locked copy stays,
                -- because another transaction writes it or its work, and the next sync asks again.
                -- Its monitors follow, including those on disconnected sources of the same provider.
                UPDATE github.repository AS r
                SET name_with_owner = left(r.name_with_owner, 129) || '~' || r.native_id
                WHERE r.id = (
                    SELECT held.id FROM github.repository AS held
                    WHERE held.server_id = p_provider AND held.name_with_owner = candidate.name_with_owner
                        AND held.native_id <> p_native
                        AND (held.metadata_observed_at IS NULL OR held.metadata_observed_at < p_observed_at)
                    FOR UPDATE SKIP LOCKED)
                RETURNING r.native_id INTO moved_native;
                IF FOUND THEN PERFORM github.move_connected_repositories(p_provider, moved_native, candidate.name_with_owner); END IF;
            END IF;
            IF current_row.id IS NULL AND candidate.name_with_owner IS NOT NULL AND p_workspace <> 0 THEN
                INSERT INTO github.repository (
                    server_id, native_id, name_with_owner, name, html_url, description, organization_id,
                    default_branch, is_archived, is_disabled, visibility, is_private, created_at, updated_at,
                    last_sync_at, metadata_observed_at
                ) VALUES (
                    p_provider, p_native, candidate.name_with_owner, candidate.name, candidate.html_url,
                    candidate.description, candidate.organization_id, COALESCE(candidate.default_branch, 'main'),
                    COALESCE(candidate.is_archived, false), COALESCE(candidate.is_disabled, false),
                    COALESCE(p_visibility, 'UNKNOWN'), p_visibility = 'PRIVATE' AND p_visibility IS NOT NULL,
                    COALESCE(candidate.created_at, statement_timestamp()),
                    COALESCE(candidate.updated_at, statement_timestamp()),
                    candidate.last_sync_at, p_observed_at
                ) ON CONFLICT DO NOTHING RETURNING id INTO written;
            ELSIF current_row.id IS NOT NULL THEN
                UPDATE github.repository
                SET name_with_owner = candidate.name_with_owner, name = candidate.name,
                    html_url = candidate.html_url, description = candidate.description,
                    organization_id = candidate.organization_id, default_branch = candidate.default_branch,
                    is_archived = candidate.is_archived, is_disabled = candidate.is_disabled,
                    visibility = COALESCE(p_visibility, current_row.visibility),
                    is_private = CASE WHEN p_visibility IS NULL THEN current_row.is_private
                        ELSE p_visibility = 'PRIVATE' END,
                    created_at = candidate.created_at, updated_at = candidate.updated_at,
                    last_sync_at = candidate.last_sync_at,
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
            UPDATE github.repository AS r
            SET visibility = p_visibility, is_private = p_visibility = 'PRIVATE'
            WHERE r.server_id = p_provider AND r.native_id = p_native AND r.visibility = 'PUBLIC';
            -- A write of a non-public mirror already invalidates its monitors through the mirror trigger.
            IF NOT FOUND THEN PERFORM github.narrow_connected_repositories(p_provider, p_native); END IF;
        END IF;
        IF monitor_current THEN
            -- A listing of readers does not depend on this answer, so its class and reason stay. A monitor that the
            -- provider stopped showing waits for its readers again.
            UPDATE github.connected_repository
            SET unavailable_since = NULL, unavailable_retry_at = NULL,
                visibility_class = CASE WHEN proof_reason = 'RESOURCE_UNAVAILABLE' THEN 'UNPROVEN' ELSE visibility_class END,
                proof_state = CASE WHEN proof_reason = 'RESOURCE_UNAVAILABLE' THEN 'PENDING' ELSE proof_state END,
                proof_reason = CASE WHEN proof_reason = 'RESOURCE_UNAVAILABLE' THEN 'AWAITING_READERS' ELSE proof_reason END
            WHERE id = p_monitor AND workspace_id = p_workspace AND connection_id = p_connection;
        END IF;
        RETURN COALESCE(written, CASE WHEN p_patch IS NULL THEN COALESCE(current_row.id, 0) ELSE -1 END);
    END IF;

    IF p_observation = 'PUBLIC' AND written IS NOT NULL THEN
        UPDATE github.connected_repository
        SET unavailable_since = NULL, unavailable_retry_at = NULL,
            repository_visibility_confirmed_at = p_observed_at, public_observation_at = p_observed_at,
            proof_generation = proof_generation + 1,
            readers_synced_at = CASE WHEN p_public_proves_access THEN p_observed_at ELSE readers_synced_at END,
            visibility_class = CASE WHEN p_public_proves_access THEN 'WORKSPACE' ELSE 'UNPROVEN' END,
            proof_state = CASE WHEN p_public_proves_access THEN 'PROVEN' ELSE 'PENDING' END,
            proof_reason = CASE WHEN p_public_proves_access THEN 'PUBLIC_ON_PROVIDER' ELSE 'AWAITING_READERS' END
        WHERE id = p_monitor AND workspace_id = p_workspace AND connection_id = p_connection;
    END IF;
    RETURN COALESCE(written, -1);
END
$$;

CREATE FUNCTION github.store_repository_readers(p_workspace bigint, p_connection bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_outcome text, p_readers bigint[]) RETURNS boolean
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
    IF p_outcome = 'LISTED' AND (p_observed_at IS NULL OR p_observed_at > statement_timestamp()) THEN
        RETURN false;
    END IF;

    SELECT m.unavailable_since IS NULL AND m.proof_generation = p_generation AND m.proof_generation_at <= p_observed_at,
           m.native_id
    INTO monitor_current, monitor_native
    FROM github.connected_repository AS m
    WHERE m.workspace_id = p_workspace AND m.connection_id = p_connection AND m.server_id = p_provider AND m.id = p_monitor
    FOR UPDATE OF m;
    IF NOT FOUND OR monitor_native IS DISTINCT FROM p_native THEN RETURN false; END IF;
    PERFORM github.settle_repository_proofs(p_workspace, p_monitor, p_connection);

    IF p_outcome = 'LISTED' THEN
        IF monitor_current IS NOT TRUE THEN RETURN false; END IF;
        PERFORM pg_catalog.set_config('hephaestus.owner_workspace', p_workspace::text, true);
        UPDATE github.connected_repository
        SET proof_generation = proof_generation + 1, readers_synced_at = p_observed_at,
            visibility_class = 'RESTRICTED', proof_state = 'PROVEN', proof_reason = 'READERS_LISTED'
        WHERE id = p_monitor AND workspace_id = p_workspace AND connection_id = p_connection;
        -- Rows that the listing names again keep their key, so an erasure that selected them still finds them.
        DELETE FROM github.repository_access AS rr
        WHERE rr.workspace_id = p_workspace AND rr.connected_repository_id = p_monitor
            AND (rr.server_id <> p_provider
                OR (rr.server_id = p_provider AND NOT (rr.reader_native_id = ANY (COALESCE(p_readers, '{}')))));
        INSERT INTO github.repository_access (workspace_id, connected_repository_id, server_id, reader_native_id)
        SELECT p_workspace, p_monitor, p_provider, reader FROM unnest(COALESCE(p_readers, '{}')) AS reader
        ON CONFLICT ON CONSTRAINT uk_repository_access_reader DO NOTHING;
        PERFORM pg_catalog.set_config('hephaestus.owner_workspace', COALESCE(previous_workspace, ''), true);
        RETURN true;
    END IF;

    -- A stopped listing fences overlapping reads even when the repository is unavailable. In that case
    -- keep the failure until a fresh availability answer, or a late listing could restart the wait.
    UPDATE github.connected_repository
    SET proof_generation = proof_generation + 1,
        visibility_class = CASE WHEN unavailable_since IS NULL AND p_outcome <> 'READERS_NOT_LISTABLE'
            AND visibility_class = 'RESTRICTED' THEN 'RESTRICTED' ELSE 'UNPROVEN' END,
        proof_state = CASE WHEN unavailable_since IS NOT NULL OR p_outcome = 'READERS_NOT_LISTABLE' THEN 'FAILED'
                           ELSE 'PENDING' END,
        proof_reason = CASE WHEN unavailable_since IS NOT NULL THEN 'RESOURCE_UNAVAILABLE' ELSE p_outcome END
    WHERE id = p_monitor AND workspace_id = p_workspace AND connection_id = p_connection;
    -- While a problem stops the sync, the problem stays the reason, also after a late answer.
    PERFORM github.settle_repository_proofs(p_workspace, p_monitor, p_connection);
    RETURN true;
END
$$;

CREATE FUNCTION github.pull_request_keeps_details_erased() RETURNS trigger
    LANGUAGE plpgsql SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    IF NEW.authored_text_erased THEN
        NEW.head_ref_name := NULL;
        NEW.rollup_sha := NULL;
        NEW.rollup_complete := NULL;
        NEW.rollup_observed_at := NULL;
        NEW.rollup_awaiting_approval := NULL;
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION github.pull_request_drops_rollup_contexts() RETURNS trigger
    LANGUAGE plpgsql SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    DELETE FROM github.status_check_rollup_context WHERE pull_request_id = NEW.id;
    RETURN NULL;
END $$;

CREATE FUNCTION github.status_check_rollup_context_needs_rollup() RETURNS trigger
    LANGUAGE plpgsql SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    PERFORM FROM github.pull_request WHERE id = NEW.pull_request_id AND rollup_sha IS NOT NULL FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'pull request % has no rollup for a check', NEW.pull_request_id
            USING ERRCODE = 'check_violation', CONSTRAINT = 'ck_status_check_rollup_context_rollup';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION github.work_keeps_authored_text_erased() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN NEW.authored_text_erased := OLD.authored_text_erased OR NEW.authored_text_erased; END IF;
    IF NEW.authored_text_erased OR (NEW.author_id IS NOT NULL AND public.scm_user_erased(NEW.author_id)) THEN
        NEW.author_id := NULL; NEW.title := 'Erased work'; NEW.body := NULL; NEW.html_url := NULL; NEW.authored_text_erased := true;
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION gitlab.connections_of_project(p_provider bigint, p_native bigint) RETURNS TABLE(workspace_id bigint, connection_id bigint, has_public_proof boolean)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT m.workspace_id, m.connection_id, proof.connection_id IS NOT NULL AND proof.public_observation_at IS NOT NULL
    FROM gitlab.connected_project m JOIN gitlab.project_proof proof ON proof.monitor_id = m.id
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = p_provider AND m.native_id = p_native
$$;

ALTER FUNCTION gitlab.connections_of_project(p_provider bigint, p_native bigint) OWNER TO hephaestus_owner;

CREATE FUNCTION gitlab.end_listings_of_deleted_project() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.required_organization();
    PERFORM 1 FROM gitlab.connected_project m
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = OLD.server_id AND m.native_id = OLD.native_id
    ORDER BY m.id FOR UPDATE OF m;
    UPDATE gitlab.connected_project m
    SET proof_generation = m.proof_generation + 1,
        repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
        visibility_class = 'UNPROVEN',
        proof_state = CASE WHEN m.visibility_class = 'UNPROVEN' THEN m.proof_state ELSE 'PENDING' END,
        proof_reason = CASE WHEN m.visibility_class = 'UNPROVEN' THEN m.proof_reason ELSE 'AWAITING_READERS' END
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = OLD.server_id AND m.native_id = OLD.native_id;
    RETURN NULL;
END
$$;

ALTER FUNCTION gitlab.end_listings_of_deleted_project() OWNER TO hephaestus_owner;

CREATE FUNCTION gitlab.end_proof_of_replaced_project() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    UPDATE gitlab.connected_project
    SET repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
        proof_generation = GREATEST(proof_generation, OLD.proof_generation + 1),
        visibility_class = 'UNPROVEN', proof_state = 'PENDING', proof_reason = 'AWAITING_READERS'
    WHERE id = NEW.id AND workspace_id = NEW.workspace_id;
    RETURN NULL;
END
$$;

CREATE FUNCTION gitlab.erase_project_readers(identities jsonb) RETURNS bigint
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    WITH erased AS (
        DELETE FROM gitlab.project_access r USING gitlab.project_reader_keys(identities) k
    JOIN public.workspace_directory w ON w.id=k.workspace_id AND w.organization_id=public.current_organization()
        WHERE r.workspace_id = k.workspace_id AND r.connected_project_id = k.connected_project_id
          AND r.server_id = k.server_id AND r.reader_native_id = k.reader_native_id RETURNING 1
    ) SELECT count(*) FROM erased
$$;

ALTER FUNCTION gitlab.erase_project_readers(identities jsonb) OWNER TO hephaestus_owner;

CREATE FUNCTION gitlab.forget_project_readers(p_provider bigint, p_projects bigint[], p_readers bigint[]) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    moved integer;
BEGIN
    PERFORM public.required_organization();
    PERFORM 1 FROM gitlab.connected_project AS m
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = p_provider AND m.native_id = ANY (p_projects)
    ORDER BY m.native_id, m.id FOR UPDATE OF m;
    UPDATE gitlab.connected_project AS m
    SET proof_generation = m.proof_generation + 1
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = p_provider AND m.native_id = ANY (p_projects);
    GET DIAGNOSTICS moved = ROW_COUNT;
    DELETE FROM gitlab.project_access AS rr USING gitlab.connected_project m
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = p_provider AND m.native_id = ANY (p_projects)
        AND rr.workspace_id = m.workspace_id AND rr.connected_project_id = m.id AND rr.server_id = p_provider
        AND (p_readers IS NULL OR rr.reader_native_id = ANY (p_readers));
    RETURN moved;
END
$$;

ALTER FUNCTION gitlab.forget_project_readers(p_provider bigint, p_projects bigint[], p_readers bigint[]) OWNER TO hephaestus_owner;

CREATE FUNCTION gitlab.forget_readers_after_move() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    was jsonb := to_jsonb(OLD); becomes jsonb := to_jsonb(NEW); parent text := TG_ARGV[0]; path text := TG_ARGV[1];
    projects bigint[];
BEGIN
    PERFORM public.required_organization();
    IF EXISTS (SELECT FROM gitlab."group" n JOIN gitlab."group" o ON starts_with(n.full_path || '/', o.full_path || '/')
        WHERE n.connection_id = o.connection_id AND n.workspace_id = o.workspace_id
          AND n.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
          AND n.id = (becomes ->> parent)::bigint AND o.id = (was ->> parent)::bigint AND n.full_path = gitlab.namespace_of(becomes ->> path)) THEN
        RETURN NULL;
    END IF;
    -- A group takes along what lies under it now, and what still names its old path: a project or a group whose own parent was never read hangs
    -- higher up, and only its path says that it lay in this group.
    -- A project has no connection of its own, so only the branch of a group may name one.
    IF TG_TABLE_NAME = 'project' THEN
        projects := ARRAY[NEW.id];
    ELSE
        projects := gitlab.projects_given_by_group(NEW.id, NULL)
            || ARRAY(SELECT p.id FROM gitlab.project p WHERE p.server_id = NEW.server_id
                AND EXISTS (SELECT 1 FROM gitlab.connected_project cp WHERE cp.server_id=p.server_id AND cp.native_id=p.native_id
                    AND cp.connection_id=NEW.connection_id AND cp.workspace_id=NEW.workspace_id)
                AND starts_with(p.path_with_namespace, (was ->> path) || '/'))
            || ARRAY(SELECT unnest(gitlab.projects_given_by_group(g.id, NULL)) FROM gitlab."group" g
                WHERE g.connection_id = NEW.connection_id AND g.workspace_id = NEW.workspace_id AND g.id <> NEW.id
                    AND starts_with(g.full_path, (was ->> path) || '/'));
    END IF;
    UPDATE gitlab.project SET readers_listed_at = NULL, readers_generation = readers_generation + 1 WHERE id = ANY (projects);
    PERFORM gitlab.forget_readers_of_projects(projects, NULL);
    RETURN NULL;
END $$;

CREATE FUNCTION gitlab.forget_readers_of_projects(p_project_ids bigint[], p_user_ids bigint[]) RETURNS void
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM gitlab.forget_project_readers(target.server_id, target.projects,
        CASE WHEN p_user_ids IS NOT NULL THEN ARRAY(SELECT u.native_number FROM public.provider_user u WHERE u.id = ANY (p_user_ids) AND u.server_id = target.server_id) END)
    FROM (SELECT r.server_id, array_agg(r.native_id) AS projects FROM gitlab.project r WHERE r.id = ANY (p_project_ids)
          GROUP BY r.server_id ORDER BY r.server_id) target;
END
$$;

CREATE FUNCTION gitlab.forget_removed_group_members() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE gone record; projects bigint[];
BEGIN
    FOR gone IN SELECT group_id, array_agg(DISTINCT user_id) AS users FROM removed GROUP BY group_id ORDER BY group_id LOOP
        projects := gitlab.projects_given_by_group(gone.group_id, gone.users);
        UPDATE gitlab.project SET readers_listed_at = NULL, readers_generation = readers_generation + 1 WHERE id = ANY (projects);
        PERFORM gitlab.forget_readers_of_projects(projects, gone.users);
    END LOOP;
    RETURN NULL;
END $$;

CREATE FUNCTION gitlab.forget_removed_project_members() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM gitlab.forget_readers_of_projects(ARRAY[gone.project_id], gone.users)
    FROM (SELECT project_id, array_agg(DISTINCT user_id) AS users FROM removed GROUP BY project_id ORDER BY project_id) gone;
    RETURN NULL;
END
$$;

CREATE FUNCTION gitlab.group_takes_its_members_along() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN DELETE FROM gitlab.group_member WHERE group_id = OLD.id; RETURN OLD; END $$;

CREATE FUNCTION gitlab.merge_request_keeps_authored_text_erased() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN  -- runs after the rule that all work shares: the name decides the order
    IF NEW.authored_text_erased THEN
        NEW.head_pipeline_path := NULL;
        NEW.head_pipeline_complete := NULL;
        NEW.tests_total := NULL;
        NEW.tests_passed := NULL;
        NEW.tests_failed := NULL;
        NEW.tests_skipped := NULL;
        NEW.tests_errors := NULL;
        NEW.tests_partial := NULL;
        NEW.source_branch := NULL;
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION gitlab.merge_request_drops_pipeline_parts() RETURNS trigger
    LANGUAGE plpgsql SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    DELETE FROM gitlab.pipeline_job WHERE merge_request_id = NEW.id;
    DELETE FROM gitlab.pipeline_test_suite WHERE merge_request_id = NEW.id;
    RETURN NULL;
END $$;

CREATE FUNCTION gitlab.pipeline_part_needs_pipeline() RETURNS trigger
    LANGUAGE plpgsql SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    PERFORM FROM gitlab.merge_request WHERE id = NEW.merge_request_id AND head_pipeline_path IS NOT NULL FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'merge request % has no stored pipeline', NEW.merge_request_id
            USING ERRCODE = 'check_violation', CONSTRAINT = 'ck_' || TG_TABLE_NAME || '_pipeline';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION gitlab.merge_user_skips_erased_user() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN IF NEW.merge_user_id IS NOT NULL AND public.scm_user_erased(NEW.merge_user_id) THEN NEW.merge_user_id := NULL; END IF; RETURN NEW; END $$;

CREATE FUNCTION gitlab.milestone_keeps_authored_text_erased() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN NEW.authored_text_erased := OLD.authored_text_erased OR NEW.authored_text_erased; END IF;
    IF NEW.authored_text_erased OR (NEW.creator_id IS NOT NULL AND public.scm_user_erased(NEW.creator_id)) THEN
        NEW.creator_id := NULL; NEW.title := 'Erased work'; NEW.description := NULL; NEW.web_url := NULL; NEW.authored_text_erased := true;
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION gitlab.move_connected_projects(p_provider bigint, p_native bigint, p_from text) RETURNS void
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    UPDATE gitlab.connected_project m SET path_with_namespace = p.path_with_namespace
    FROM gitlab.project p WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
        AND p.server_id = p_provider AND p.native_id = p_native
        AND m.server_id = p.server_id AND m.native_id = p.native_id AND m.path_with_namespace = p_from
$$;

ALTER FUNCTION gitlab.move_connected_projects(p_provider bigint, p_native bigint, p_from text) OWNER TO hephaestus_owner;

CREATE FUNCTION gitlab.namespace_of(path text) RETURNS text
    LANGUAGE sql IMMUTABLE PARALLEL SAFE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$ SELECT regexp_replace(path, '/?[^/]*$', '') $_$;

CREATE FUNCTION gitlab.narrow_connected_projects(p_server_id bigint, p_native_id bigint) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
DECLARE
    narrowed integer;
BEGIN
    PERFORM public.required_organization();
    UPDATE gitlab.connected_project AS m
    SET repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
        proof_generation = m.proof_generation + 1,
        visibility_class = CASE WHEN m.visibility_class = 'WORKSPACE' THEN 'UNPROVEN' ELSE m.visibility_class END,
        proof_state = CASE WHEN m.visibility_class = 'WORKSPACE' THEN 'PENDING' ELSE m.proof_state END,
        proof_reason = CASE WHEN m.visibility_class = 'WORKSPACE' THEN 'AWAITING_READERS' ELSE m.proof_reason END
    WHERE m.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
      AND m.server_id = p_server_id AND m.native_id = $2;
    GET DIAGNOSTICS narrowed = ROW_COUNT;
    RETURN narrowed;
END
$_$;

ALTER FUNCTION gitlab.narrow_connected_projects(p_server_id bigint, p_native_id bigint) OWNER TO hephaestus_owner;

CREATE FUNCTION gitlab.narrow_connections_of_project() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM gitlab.narrow_connected_projects(OLD.server_id, OLD.native_id);
    ELSE
        PERFORM gitlab.narrow_connected_projects(NEW.server_id, NEW.native_id);
    END IF;
    RETURN NULL;
END
$$;

CREATE FUNCTION gitlab.note_keeps_authored_text_erased() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN NEW.authored_text_erased := OLD.authored_text_erased OR NEW.authored_text_erased; END IF;
    IF NEW.authored_text_erased OR (NEW.author_id IS NOT NULL AND public.scm_user_erased(NEW.author_id)) THEN
        NEW.author_id := NULL; NEW.body := NULL; NEW.authored_text_erased := true;
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION gitlab.project_reader_keys(identities jsonb) RETURNS TABLE(workspace_id bigint, connected_project_id bigint, server_id bigint, reader_native_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT r.workspace_id, r.connected_project_id, r.server_id, r.reader_native_id
    FROM gitlab.project_access r
    JOIN public.workspace_directory w ON w.id=r.workspace_id AND w.organization_id=public.current_organization()
    WHERE EXISTS (SELECT 1 FROM jsonb_to_recordset(identities) i("serverId" bigint, subject text)
                  WHERE i."serverId" = r.server_id AND i.subject = r.reader_native_id::text)
$$;

ALTER FUNCTION gitlab.project_reader_keys(identities jsonb) OWNER TO hephaestus_owner;

CREATE FUNCTION gitlab.projects_given_by_group(p_group bigint, p_user_ids bigint[]) RETURNS bigint[]
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    WITH RECURSIVE invited AS MATERIALIZED (SELECT m.group_id, m.from_group_native_id FROM gitlab.group_member m WHERE m.from_group_native_id IS NOT NULL AND (p_user_ids IS NULL OR m.user_id = ANY (p_user_ids))),
    shared AS MATERIALIZED (SELECT m.project_id, m.from_group_native_id FROM gitlab.project_member m WHERE m.from_group_native_id IS NOT NULL AND (p_user_ids IS NULL OR m.user_id = ANY (p_user_ids))),
    reach (id, server_id, native_id, full_path, connection_id, workspace_id) AS (
        SELECT g.id, g.server_id, g.native_id, g.full_path, g.connection_id, g.workspace_id FROM gitlab."group" g WHERE g.id = p_group
            AND g.workspace_id IN (SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization())
        UNION
        SELECT g.id, g.server_id, g.native_id, g.full_path, g.connection_id, g.workspace_id FROM reach r JOIN gitlab."group" g ON g.connection_id = r.connection_id AND g.workspace_id = r.workspace_id
            AND (g.parent_group_id = r.id OR starts_with(g.full_path, r.full_path || '/') OR (g.id, r.native_id) IN (SELECT i.group_id, i.from_group_native_id FROM invited i)))
    SELECT ARRAY(SELECT DISTINCT p.id FROM reach r JOIN gitlab.project p ON p.server_id = r.server_id
        AND EXISTS (SELECT 1 FROM gitlab.connected_project cp WHERE cp.server_id=p.server_id AND cp.native_id=p.native_id
            AND cp.connection_id=r.connection_id AND cp.workspace_id=r.workspace_id)
        AND (p.group_id = r.id OR starts_with(p.path_with_namespace, r.full_path || '/') OR (p.id, r.native_id) IN (SELECT s.project_id, s.from_group_native_id FROM shared s))
    ORDER BY p.id)
$$;

CREATE FUNCTION gitlab.record_project_proof_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    previous_workspace text := pg_catalog.current_setting('hephaestus.owner_workspace', true);
BEGIN
    PERFORM pg_catalog.set_config('hephaestus.owner_workspace', NEW.workspace_id::text, true);
    IF NOT (NEW.visibility_class = 'RESTRICTED' AND NEW.proof_state = 'PROVEN') THEN
        DELETE FROM gitlab.project_access
        WHERE connected_project_id = NEW.id AND workspace_id = NEW.workspace_id;
    END IF;
    PERFORM pg_catalog.set_config('hephaestus.owner_workspace', COALESCE(previous_workspace, ''), true);
    RETURN NULL;
END
$$;

CREATE FUNCTION gitlab.record_project_proof_change_time() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    NEW.proof_changed_at := clock_timestamp();
    RETURN NEW;
END
$$;

CREATE FUNCTION gitlab.record_project_proof_generation_time() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    NEW.proof_generation_at := GREATEST(NEW.proof_generation_at, clock_timestamp());
    RETURN NEW;
END
$$;

CREATE FUNCTION gitlab.settle_project_proofs(p_workspace bigint, p_monitor bigint, p_connection bigint) RETURNS integer
    LANGUAGE plpgsql
    AS $$
DECLARE
    settled integer;
BEGIN
    -- A change of the connection already holds the connection row. The monitors follow in forget_project_readers
    -- order: native id, then id. The keys do not change, and scope inserts can hold KEY SHARE in any order.
    PERFORM 1 FROM gitlab.connected_project AS m
    WHERE m.workspace_id = p_workspace AND m.connection_id = p_connection AND (p_monitor IS NULL OR m.id = p_monitor)
    ORDER BY m.native_id, m.id FOR NO KEY UPDATE;
    UPDATE gitlab.connected_project AS m
    SET proof_connection_id = proof.connection_id, proof_access_generation = proof.access_generation,
        repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
        visibility_class = proof.visibility_class, proof_state = proof.proof_state, proof_reason = proof.proof_reason
    FROM gitlab.project_proof AS proof
    WHERE proof.monitor_id = m.id AND m.workspace_id = p_workspace AND m.connection_id = p_connection AND (p_monitor IS NULL OR m.id = p_monitor)
      AND NOT proof.is_current
      AND (m.proof_connection_id, m.proof_access_generation, m.visibility_class, m.proof_state, m.proof_reason,
           m.repository_visibility_confirmed_at, m.public_observation_at)
          IS DISTINCT FROM
          (proof.connection_id, proof.access_generation, proof.visibility_class, proof.proof_state, proof.proof_reason,
           NULL::timestamptz, NULL::timestamptz);
    GET DIAGNOSTICS settled = ROW_COUNT;
    RETURN settled;
END
$$;

CREATE FUNCTION gitlab.store_project_observation(p_workspace bigint, p_connection bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_observation text, p_visibility text, p_patch jsonb, p_current_access boolean, p_access_changed_at timestamp with time zone, p_public_proves_access boolean) RETURNS bigint
    LANGUAGE plpgsql
    AS $$
DECLARE
    current_row gitlab.project;
    candidate gitlab.project;
    monitor_current boolean := false;
    monitor_native bigint;
    metadata_current boolean := true;
    mirror_current boolean;
    written bigint;
    moved_native bigint;
    constraint_name text;
BEGIN
    IF p_workspace = 0 THEN
        IF p_observation NOT IN ('PRIVATE', 'METADATA') OR p_monitor IS NOT NULL OR p_connection IS NOT NULL THEN
            RETURN -1;
        END IF;
    ELSIF p_connection IS NULL THEN
        RETURN -1;
    END IF;
    IF p_observed_at IS NULL OR p_observed_at > statement_timestamp() THEN RETURN -1; END IF;

    -- Serialize observations even before a mirror exists. The row lock also orders legacy writes.
    PERFORM pg_advisory_xact_lock(hashtextextended('project:' || p_provider || ':' || p_native, 0));
    -- All observations lock the mirror before its monitors, including restrictions that change no fields.
    SELECT r.* INTO current_row FROM gitlab.project AS r
    WHERE r.server_id = p_provider AND r.native_id = p_native
    FOR NO KEY UPDATE;

    IF p_monitor IS NOT NULL THEN
        SELECT m.proof_generation = p_generation AND m.proof_generation_at <= p_observed_at, m.native_id
        INTO monitor_current, monitor_native
        FROM gitlab.connected_project AS m
        WHERE m.workspace_id = p_workspace AND m.connection_id = p_connection AND m.server_id = p_provider AND m.id = p_monitor
        FOR UPDATE OF m;
        IF NOT FOUND OR monitor_native IS DISTINCT FROM p_native THEN RETURN -1; END IF;
        -- A read that began with an earlier access can end a proof but cannot give one.
        monitor_current := monitor_current AND p_current_access;
        PERFORM gitlab.settle_project_proofs(p_workspace, p_monitor, p_connection);
        metadata_current := monitor_current;
    ELSIF p_workspace <> 0 THEN
        -- A queued payload carries receipt time. A read of an unmonitored repository carries request time.
        -- Compare that time with the latest generation of the monitor now bound to this source.
        SELECT GREATEST(m.proof_generation_at, p_access_changed_at) < p_observed_at INTO metadata_current
        FROM gitlab.connected_project AS m
        WHERE m.workspace_id = p_workspace AND m.connection_id = p_connection
            AND m.server_id = p_provider AND m.native_id = p_native
        FOR UPDATE OF m;
        IF NOT FOUND THEN metadata_current := true; END IF;
    END IF;

    IF p_observation = 'NOT_FOUND' THEN
        IF p_monitor IS NULL THEN RETURN -1; END IF;
        UPDATE gitlab.connected_project AS m
        SET unavailable_since = COALESCE(unavailable_since, statement_timestamp()),
            unavailable_retry_at = CASE WHEN unavailable_since IS NULL THEN statement_timestamp()
                ELSE statement_timestamp() + interval '1 day' END,
            repository_visibility_confirmed_at = NULL, public_observation_at = NULL,
            proof_generation = proof_generation + 1,
            visibility_class = 'UNPROVEN', proof_state = 'FAILED', proof_reason = 'RESOURCE_UNAVAILABLE'
        WHERE m.workspace_id = p_workspace AND m.connection_id = p_connection AND m.id = p_monitor
            AND m.server_id = p_provider AND m.native_id = p_native;
        RETURN COALESCE(current_row.id, 0);
    END IF;

    mirror_current := metadata_current
        AND (current_row.metadata_observed_at IS NULL OR current_row.metadata_observed_at < p_observed_at);
    IF p_observation = 'PUBLIC' AND monitor_current IS NOT TRUE THEN RETURN -1; END IF;
    IF p_patch IS NOT NULL AND mirror_current THEN
        candidate := jsonb_populate_record(current_row, p_patch);
        BEGIN
            IF candidate.path_with_namespace IS DISTINCT FROM current_row.path_with_namespace
                    AND (current_row.id IS NOT NULL OR p_workspace <> 0) THEN
                -- The provider shows this repository at the path, so the older copy there moved or is gone. It gets a
                -- path that no provider permits, until its own next answer names its present one. A locked copy stays,
                -- because another transaction writes it or its work, and the next sync asks again.
                -- Its monitors follow, including those on disconnected sources of the same provider.
                UPDATE gitlab.project AS r
                SET path_with_namespace = left(r.path_with_namespace, 129) || '~' || r.native_id
                WHERE r.id = (
                    SELECT held.id FROM gitlab.project AS held
                    WHERE held.server_id = p_provider AND held.path_with_namespace = candidate.path_with_namespace
                        AND held.native_id <> p_native
                        AND (held.metadata_observed_at IS NULL OR held.metadata_observed_at < p_observed_at)
                    FOR UPDATE SKIP LOCKED)
                RETURNING r.native_id INTO moved_native;
                IF FOUND THEN PERFORM gitlab.move_connected_projects(p_provider, moved_native, candidate.path_with_namespace); END IF;
            END IF;
            IF current_row.id IS NULL AND candidate.path_with_namespace IS NOT NULL AND p_workspace <> 0 THEN
                INSERT INTO gitlab.project (
                    server_id, native_id, path_with_namespace, name, web_url, description, group_id,
                    default_branch, archived, visibility, created_at, updated_at,
                    last_sync_at, metadata_observed_at
                ) VALUES (
                    p_provider, p_native, candidate.path_with_namespace, candidate.name, candidate.web_url,
                    candidate.description, candidate.group_id, COALESCE(candidate.default_branch, 'main'),
                    COALESCE(candidate.archived, false),
                    COALESCE(p_visibility, 'UNKNOWN'),
                    COALESCE(candidate.created_at, statement_timestamp()),
                    COALESCE(candidate.updated_at, statement_timestamp()),
                    candidate.last_sync_at, p_observed_at
                ) ON CONFLICT DO NOTHING RETURNING id INTO written;
            ELSIF current_row.id IS NOT NULL THEN
                UPDATE gitlab.project
                SET path_with_namespace = candidate.path_with_namespace, name = candidate.name,
                    web_url = candidate.web_url, description = candidate.description,
                    group_id = candidate.group_id, default_branch = candidate.default_branch,
                    archived = candidate.archived,
                    visibility = COALESCE(p_visibility, current_row.visibility),
                    created_at = candidate.created_at, updated_at = candidate.updated_at,
                    last_sync_at = candidate.last_sync_at,
                    metadata_observed_at = p_observed_at
                WHERE id = current_row.id RETURNING id INTO written;
            END IF;
        EXCEPTION WHEN unique_violation THEN
            GET STACKED DIAGNOSTICS constraint_name = CONSTRAINT_NAME;
            IF constraint_name <> 'uq_project_path' THEN RAISE; END IF;
        END;
    END IF;

    IF p_observation = 'PRIVATE' THEN
        IF written IS NULL THEN
            -- The path can lose its ordering check or collide. Narrow the known source even then.
            UPDATE gitlab.project AS r
            SET visibility = p_visibility
            WHERE r.server_id = p_provider AND r.native_id = p_native AND r.visibility = 'PUBLIC';
            -- A write of a non-public mirror already invalidates its monitors through the mirror trigger.
            IF NOT FOUND THEN PERFORM gitlab.narrow_connected_projects(p_provider, p_native); END IF;
        END IF;
        IF monitor_current THEN
            -- A listing of readers does not depend on this answer, so its class and reason stay. A monitor that the
            -- provider stopped showing waits for its readers again.
            UPDATE gitlab.connected_project
            SET unavailable_since = NULL, unavailable_retry_at = NULL,
                visibility_class = CASE WHEN proof_reason = 'RESOURCE_UNAVAILABLE' THEN 'UNPROVEN' ELSE visibility_class END,
                proof_state = CASE WHEN proof_reason = 'RESOURCE_UNAVAILABLE' THEN 'PENDING' ELSE proof_state END,
                proof_reason = CASE WHEN proof_reason = 'RESOURCE_UNAVAILABLE' THEN 'AWAITING_READERS' ELSE proof_reason END
            WHERE id = p_monitor AND workspace_id = p_workspace AND connection_id = p_connection;
        END IF;
        RETURN COALESCE(written, CASE WHEN p_patch IS NULL THEN COALESCE(current_row.id, 0) ELSE -1 END);
    END IF;

    IF p_observation = 'PUBLIC' AND written IS NOT NULL THEN
        UPDATE gitlab.connected_project
        SET unavailable_since = NULL, unavailable_retry_at = NULL,
            repository_visibility_confirmed_at = p_observed_at, public_observation_at = p_observed_at,
            proof_generation = proof_generation + 1,
            readers_synced_at = CASE WHEN p_public_proves_access THEN p_observed_at ELSE readers_synced_at END,
            visibility_class = CASE WHEN p_public_proves_access THEN 'WORKSPACE' ELSE 'UNPROVEN' END,
            proof_state = CASE WHEN p_public_proves_access THEN 'PROVEN' ELSE 'PENDING' END,
            proof_reason = CASE WHEN p_public_proves_access THEN 'PUBLIC_ON_PROVIDER' ELSE 'AWAITING_READERS' END
        WHERE id = p_monitor AND workspace_id = p_workspace AND connection_id = p_connection;
    END IF;
    RETURN COALESCE(written, -1);
END
$$;

CREATE FUNCTION gitlab.store_project_readers(p_workspace bigint, p_connection bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_outcome text, p_readers bigint[]) RETURNS boolean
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
    IF p_outcome = 'LISTED' AND (p_observed_at IS NULL OR p_observed_at > statement_timestamp()) THEN
        RETURN false;
    END IF;

    SELECT m.unavailable_since IS NULL AND m.proof_generation = p_generation AND m.proof_generation_at <= p_observed_at,
           m.native_id
    INTO monitor_current, monitor_native
    FROM gitlab.connected_project AS m
    WHERE m.workspace_id = p_workspace AND m.connection_id = p_connection AND m.server_id = p_provider AND m.id = p_monitor
    FOR UPDATE OF m;
    IF NOT FOUND OR monitor_native IS DISTINCT FROM p_native THEN RETURN false; END IF;
    PERFORM gitlab.settle_project_proofs(p_workspace, p_monitor, p_connection);

    IF p_outcome = 'LISTED' THEN
        IF monitor_current IS NOT TRUE THEN RETURN false; END IF;
        PERFORM pg_catalog.set_config('hephaestus.owner_workspace', p_workspace::text, true);
        UPDATE gitlab.connected_project
        SET proof_generation = proof_generation + 1, readers_synced_at = p_observed_at,
            visibility_class = 'RESTRICTED', proof_state = 'PROVEN', proof_reason = 'READERS_LISTED'
        WHERE id = p_monitor AND workspace_id = p_workspace AND connection_id = p_connection;
        -- Rows that the listing names again keep their key, so an erasure that selected them still finds them.
        DELETE FROM gitlab.project_access AS rr
        WHERE rr.workspace_id = p_workspace AND rr.connected_project_id = p_monitor
            AND (rr.server_id <> p_provider
                OR (rr.server_id = p_provider AND NOT (rr.reader_native_id = ANY (COALESCE(p_readers, '{}')))));
        INSERT INTO gitlab.project_access (workspace_id, connected_project_id, server_id, reader_native_id)
        SELECT p_workspace, p_monitor, p_provider, reader FROM unnest(COALESCE(p_readers, '{}')) AS reader
        ON CONFLICT ON CONSTRAINT project_access_pkey DO NOTHING;
        PERFORM pg_catalog.set_config('hephaestus.owner_workspace', COALESCE(previous_workspace, ''), true);
        RETURN true;
    END IF;

    -- A stopped listing fences overlapping reads even when the repository is unavailable. In that case
    -- keep the failure until a fresh availability answer, or a late listing could restart the wait.
    UPDATE gitlab.connected_project
    SET proof_generation = proof_generation + 1,
        visibility_class = CASE WHEN unavailable_since IS NULL AND p_outcome <> 'READERS_NOT_LISTABLE'
            AND visibility_class = 'RESTRICTED' THEN 'RESTRICTED' ELSE 'UNPROVEN' END,
        proof_state = CASE WHEN unavailable_since IS NOT NULL OR p_outcome = 'READERS_NOT_LISTABLE' THEN 'FAILED'
                           ELSE 'PENDING' END,
        proof_reason = CASE WHEN unavailable_since IS NOT NULL THEN 'RESOURCE_UNAVAILABLE' ELSE p_outcome END
    WHERE id = p_monitor AND workspace_id = p_workspace AND connection_id = p_connection;
    -- While a problem stops the sync, the problem stays the reason, also after a late answer.
    PERFORM gitlab.settle_project_proofs(p_workspace, p_monitor, p_connection);
    RETURN true;
END
$$;

CREATE FUNCTION gitlab.work_keeps_authored_text_erased() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN NEW.authored_text_erased := OLD.authored_text_erased OR NEW.authored_text_erased; END IF;
    IF NEW.authored_text_erased OR (NEW.author_id IS NOT NULL AND public.scm_user_erased(NEW.author_id)) THEN
        NEW.author_id := NULL; NEW.title := 'Erased work'; NEW.description := NULL; NEW.web_url := NULL; NEW.authored_text_erased := true;
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.account_export_erasure_admitted() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    -- The selection names the account that each check is about, so this reads no table of Reviews.
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', owner.account_id, NULL, NULL)
    FROM (SELECT DISTINCT CAST(frozen.row -> 'columns' ->> 'about_account_id' AS bigint)
          FROM jsonb_array_elements(COALESCE(CAST(NEW.selections_json AS jsonb) -> 'review_check' -> 'rows', '[]'::jsonb))
              frozen(row)
          WHERE frozen.row -> 'columns' ->> 'about_account_id' IS NOT NULL ORDER BY 1) owner(account_id);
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

CREATE FUNCTION public.account_export_receipt_changed() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF OLD.account_id IS NOT NULL AND OLD.finding_version_id IS NOT NULL AND OLD.delivered_at IS NOT NULL THEN
        PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', OLD.account_id, NULL, NULL);
    END IF;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.account_export_response_changed() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', OLD.account_id, NULL, NULL);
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

CREATE FUNCTION public.board_accepts_feedback(p_workspace bigint, p_review uuid, silent boolean) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM public.review r
        WHERE r.id = p_review AND r.workspace_id = p_workspace AND r.audience = 'BOARD'
          AND (r.admitted_at IS NOT NULL OR silent))
$$;
REVOKE ALL ON FUNCTION public.board_accepts_feedback(bigint, uuid, boolean) FROM PUBLIC, hephaestus_app;
GRANT EXECUTE ON FUNCTION public.board_accepts_feedback(bigint, uuid, boolean) TO hephaestus_app;

CREATE FUNCTION public.admit_review_feedback() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.audience = 'BOARD' AND OLD.state <> 'OPEN' THEN
        RAISE EXCEPTION 'the feedback record of a board that ended never changes' USING ERRCODE = '23514';
    END IF;
    IF NEW.audience = 'BOARD' THEN
        IF NOT public.board_accepts_feedback(NEW.workspace_id, NEW.review_id, NEW.state = 'SILENT') THEN
            RAISE EXCEPTION 'a board has a feedback record only for its own review, and feedback only after a run answered' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.evaluation_owners() RETURNS TABLE(workspace_id bigint, account_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT c.workspace_id,c.account_id FROM public.evaluation_case c
    WHERE public.workspace_in_current_organization(c.workspace_id)
    UNION SELECT s.workspace_id,s.account_id FROM public.workflow_conversation s
    WHERE public.workspace_in_current_organization(s.workspace_id)
    ORDER BY 1,2
$$;

ALTER FUNCTION public.evaluation_owners() OWNER TO hephaestus_owner;

CREATE FUNCTION public.evaluation_case_reviews(cases uuid[]) RETURNS TABLE(workspace_id bigint, review_id uuid)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT r.workspace_id, r.id
    FROM public.review r
    WHERE r.saved_case_id=ANY(cases) AND r.requested_by_id IS NOT NULL AND public.workspace_in_current_organization(r.workspace_id)
$$;

ALTER FUNCTION public.evaluation_case_reviews(cases uuid[]) OWNER TO hephaestus_owner;

CREATE FUNCTION public.captured_version_export_changed() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', owner.account_id, NULL, NULL)
    FROM (SELECT DISTINCT deleted.account_id FROM deleted_versions deleted ORDER BY 1) owner;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.captured_version_facts(workspace bigint, works bigint[], versions uuid[], row_lock text) RETURNS TABLE(work_id bigint, kind text, account_id bigint, version_id uuid, sequence_number integer, available boolean)
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $_$
#variable_conflict use_column
BEGIN
    PERFORM public.required_organization();
    IF NOT public.may_act_on_workspace($1) THEN RETURN; END IF;
    -- The lock is a statement of its own: a read joined to it could answer from a snapshot taken before the wait.
    IF row_lock = 'SHARE' THEN
        PERFORM FROM public.captured_version v
        WHERE v.workspace_id = $1 AND ($2 IS NULL OR v.work_id = ANY($2)) AND ($3 IS NULL OR v.id = ANY($3))
        ORDER BY v.id FOR SHARE;
    ELSIF row_lock = 'UPDATE' THEN
        PERFORM FROM public.captured_version v
        WHERE v.workspace_id = $1 AND ($2 IS NULL OR v.work_id = ANY($2)) AND ($3 IS NULL OR v.id = ANY($3))
        ORDER BY v.id FOR UPDATE;
    ELSIF row_lock IS DISTINCT FROM 'NONE' THEN
        RAISE EXCEPTION 'captured_version_facts: unknown lock' USING ERRCODE = 'invalid_parameter_value';
    END IF;
    RETURN QUERY
        SELECT w.id, w.kind::text, v.account_id, v.id, v.sequence_number, v.expires_at > statement_timestamp()
        FROM public.captured_work w
        JOIN public.captured_version v ON v.work_id = w.id AND v.workspace_id = w.workspace_id
        WHERE w.workspace_id = $1 AND ($2 IS NULL OR w.id = ANY($2)) AND ($3 IS NULL OR v.id = ANY($3))
        ORDER BY w.id, v.sequence_number;
END
$_$;

ALTER FUNCTION public.captured_version_facts(workspace bigint, works bigint[], versions uuid[], row_lock text) OWNER TO hephaestus_owner;

CREATE FUNCTION public.require_complete_check() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE r public.review_check%ROWTYPE; touched uuid;
BEGIN
 IF TG_TABLE_NAME='review_check' THEN touched := NEW.id;
 ELSIF TG_OP='DELETE' THEN touched := OLD.check_id;
 ELSE touched := NEW.check_id; END IF;
 -- Two transactions that each delete one of the last two rows must not both commit. The second waits for this write and
 -- then reads what the first left, or fails to serialize if it reads an older snapshot.
 IF TG_OP='DELETE' THEN UPDATE public.review_check SET outcome=outcome WHERE id=touched RETURNING * INTO r;
 ELSE SELECT * INTO r FROM public.review_check WHERE id=touched FOR NO KEY UPDATE; END IF;
 IF NOT FOUND THEN RETURN NULL; END IF;
 IF (r.outcome='NOT_MET') <> EXISTS(SELECT 1 FROM public.finding s WHERE s.check_id=r.id) THEN
  RAISE EXCEPTION 'result % has invalid problem count',r.id USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM public.finding s WHERE s.check_id=r.id AND (s.basis IS NULL OR s.statement IS NULL
   OR (NOT EXISTS(SELECT 1 FROM public.evidence e WHERE e.check_id=r.id AND e.problem_id=s.problem_id)
    AND NOT COALESCE(s.basis->>'type'='state'
        AND jsonb_typeof(s.basis->'search'->'lookedFor')='string' AND btrim(s.basis->'search'->>'lookedFor')<>''
        AND jsonb_typeof(s.basis->'search'->'boundary')='string' AND btrim(s.basis->'search'->>'boundary')<>''
        AND s.basis->'search'->>'hits' IS NULL,false)))) THEN
  RAISE EXCEPTION 'result % has incomplete problem proof',r.id USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;

CREATE FUNCTION public.check_review_item_scope(p_review uuid, p_practice bigint, p_item bigint) RETURNS void
    LANGUAGE plpgsql
    AS $$
DECLARE a public.review_item%ROWTYPE; v public.review%ROWTYPE;
BEGIN
 SELECT * INTO a FROM public.review_item WHERE review_id=p_review AND practice_id=p_practice AND item_id=p_item;
 IF NOT FOUND THEN RETURN; END IF;
 SELECT * INTO v FROM public.review WHERE id=a.review_id AND workspace_id=a.workspace_id;
 IF NOT FOUND THEN RAISE EXCEPTION 'assignment review is outside workspace' USING ERRCODE='23503'; END IF;
 IF a.item_id<>v.item_id THEN
  RAISE EXCEPTION 'assignment is outside review scope' USING ERRCODE='23514'; END IF;
END $$;

CREATE TABLE public.session_person (
    workspace_id bigint NOT NULL,
    session text NOT NULL,
    subject text NOT NULL
);

CREATE FUNCTION public.check_removal_ends_exports() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', owner.about_account_id, NULL, NULL)
    FROM (SELECT DISTINCT removed.about_account_id FROM removed_checks removed
          WHERE removed.about_account_id IS NOT NULL ORDER BY 1) owner;
    RETURN NULL;
END
$$;

CREATE FUNCTION public.check_move_ends_exports() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', owner.account_id, NULL, NULL)
    FROM (VALUES (OLD.about_account_id), (NEW.about_account_id) ORDER BY 1) owner(account_id);
    RETURN NULL;
END
$$;

CREATE FUNCTION public.account_in_current_organization(p_account bigint, require_active boolean DEFAULT false) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM public.account WHERE id=p_account AND organization_id=public.current_organization()
                   AND (NOT require_active OR status='ACTIVE'))
$$;
REVOKE ALL ON FUNCTION public.account_in_current_organization(bigint,boolean) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.sweep_admitted(rule text, subject_id bigint, other_id bigint) RETURNS boolean
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    -- Hash the supplied and expected MACs before comparing their bytes.
    SELECT EXISTS (
        SELECT FROM lifecycle_private.sweep_key k
        WHERE sha256(convert_to(encode(sha256(k.outer_pad || sha256(k.inner_pad || convert_to(
            concat_ws(':', 'person_row_sweep', rule, subject_id, COALESCE(other_id::text, '-'),
                      pg_current_xact_id(), pg_backend_pid(), extract(epoch FROM transaction_timestamp())),
            'UTF8'))), 'hex'), 'UTF8'))
            = sha256(convert_to(current_setting('hephaestus.sweep_admission', true), 'UTF8'))
    );
$$;
REVOKE ALL ON FUNCTION public.sweep_admitted(text, bigint, bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.claim_person_plan_rows(p_unclaimed bigint, p_claimed bigint) RETURNS SETOF public.session_person
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    before text := 'tool:' || p_unclaimed;
    now_named text := p_claimed::text;
    items bigint[];
BEGIN
    PERFORM public.required_organization();
    IF p_unclaimed IS NULL OR p_claimed IS NULL THEN
        RAISE EXCEPTION 'claim_person_plan_rows: unknown request' USING ERRCODE = 'invalid_parameter_value';
    END IF;
    IF NOT public.account_in_current_organization(p_unclaimed)
       OR NOT public.account_in_current_organization(p_claimed) THEN
        RAISE EXCEPTION 'Both accounts must belong to this organization' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF p_unclaimed = p_claimed THEN
        IF NOT public.account_in_current_organization(p_claimed, true) THEN
            RAISE EXCEPTION 'claim_person_plan_rows: the account is not claimed'
                USING ERRCODE = 'object_not_in_prerequisite_state';
        END IF;
    ELSIF NOT public.sweep_admitted('ACCOUNT_ABSORB', p_unclaimed, p_claimed) THEN
        RAISE EXCEPTION 'claim_person_plan_rows: lifecycle admission required'
            USING ERRCODE = 'object_not_in_prerequisite_state';
    END IF;

    RETURN QUERY WITH taken AS (
        DELETE FROM public.session_person s WHERE public.workspace_in_current_organization(s.workspace_id)
          AND s.subject = before RETURNING s.*
    ), given AS (
        INSERT INTO public.session_person(session, workspace_id, subject)
        SELECT t.session, t.workspace_id, now_named FROM taken t
        ON CONFLICT DO NOTHING
    ) SELECT t.* FROM taken t;

    -- Every step of a plan takes this lock first, and writes back what it read under it. A send and a piece of news can
    -- name the account after its entry is gone.
    items := ARRAY(
        SELECT e.item_id FROM public.feedback_delivery e WHERE public.workspace_in_current_organization(e.workspace_id)
          AND e.person = before
        UNION SELECT i.item_id FROM public.send_intent i
            WHERE public.workspace_in_current_organization(i.workspace_id)
              AND (i.writer_account_ids @> ARRAY[p_unclaimed]
                OR EXISTS (SELECT FROM unnest(i.covers || i.depends_on) x WHERE public.plan_text_names(x, ARRAY[before])))
        UNION SELECT n.item_id FROM public.item_news n
            WHERE public.workspace_in_current_organization(n.workspace_id)
              AND (split_part(n.news_id, '|', 2) = before
                OR EXISTS (SELECT FROM unnest(n.touches) x WHERE public.plan_text_names(x, ARRAY[before]))));
    PERFORM FROM public.item_news_head h WHERE h.item_id = ANY(items) ORDER BY h.item_id FOR UPDATE;
    UPDATE public.send_intent i SET
            covers = ARRAY(SELECT replace(x, '|' || before || '|', '|' || now_named || '|')
                FROM unnest(i.covers) WITH ORDINALITY one(x, place) GROUP BY 1 ORDER BY min(place)),
            -- Two covers that become one are told by the parts of both. An empty text says that the parts are not known.
            parts = ARRAY(SELECT CASE WHEN bool_or(part = '') THEN '' ELSE string_agg(DISTINCT part, ',') END
                FROM unnest(i.covers, i.parts) WITH ORDINALITY pair(x, part, place)
                GROUP BY replace(x, '|' || before || '|', '|' || now_named || '|') ORDER BY min(place)),
            depends_on = ARRAY(SELECT CASE WHEN x = 'quiet:' || before
                    THEN 'quiet:' || now_named
                    ELSE replace(x, '|' || before || '|', '|' || now_named || '|') END
                FROM unnest(i.depends_on) WITH ORDINALITY one(x, place) GROUP BY 1 ORDER BY min(place)),
            writer_account_ids = array_replace(i.writer_account_ids, p_unclaimed, p_claimed)
        WHERE i.item_id = ANY(items);
    UPDATE public.item_news n SET
            news_id = replace(n.news_id, '|' || before || '|', '|' || now_named || '|'),
            touches = ARRAY(SELECT CASE WHEN x = 'quiet:' || before
                    THEN 'quiet:' || now_named
                    ELSE replace(x, '|' || before || '|', '|' || now_named || '|') END
                FROM unnest(n.touches) WITH ORDINALITY one(x, place) GROUP BY 1 ORDER BY min(place))
        WHERE n.item_id = ANY(items);
    -- The person can have an entry for the same problem and place already. The one that is told further stays, so nothing
    -- is told twice, and the person's own one stays when both are equal. Each send keeps its own receipt.
    UPDATE public.feedback_delivery own SET owes = own.owes OR e.owes, took_back = own.took_back AND e.took_back
        FROM public.feedback_delivery e
        WHERE public.workspace_in_current_organization(e.workspace_id)
          AND e.person = before AND own.person = now_named AND e.state = 'SAID' AND own.state = 'SAID'
            AND (own.item_id, own.problem_id, own.place) = (e.item_id, e.problem_id, e.place);
    WITH pair AS (
        SELECT e.item_id, e.problem_id, e.place, told.person AS further
        FROM public.feedback_delivery e
        JOIN public.feedback_delivery own ON own.person = now_named
            AND (own.item_id, own.problem_id, own.place) = (e.item_id, e.problem_id, e.place)
        CROSS JOIN LATERAL (
            SELECT one.person FROM (VALUES (own.person, own.state, own.unsure, 0), (e.person, e.state, e.unsure, 1))
                one(person, state, unsure, place)
            ORDER BY CASE one.state WHEN 'SAID' THEN 3 WHEN 'SAYING' THEN 1 + one.unsure::int ELSE 0 END DESC, one.place
            LIMIT 1) told
        WHERE public.workspace_in_current_organization(e.workspace_id)
          AND e.person = before
    )
    DELETE FROM public.feedback_delivery gone USING pair p
        WHERE (gone.item_id, gone.problem_id, gone.place) = (p.item_id, p.problem_id, p.place)
            AND gone.person IN (before, now_named) AND gone.person <> p.further;
    UPDATE public.feedback_delivery e SET person = now_named, account_id = p_claimed WHERE public.workspace_in_current_organization(e.workspace_id)
          AND e.person = before;
    -- One voice for one point: what is told on the work now is not told in private too.
    UPDATE public.feedback_delivery own SET state = 'CLOSED', elsewhere = true, reason = 'told on the work'
        WHERE own.item_id = ANY(items) AND own.person = now_named AND own.place = 'PRIVATE' AND own.state = 'PLANNED'
            AND EXISTS (SELECT FROM public.feedback_delivery work
                WHERE (work.item_id, work.problem_id, work.person, work.place)
                        = (own.item_id, own.problem_id, own.person, 'WORK')
                    AND work.state IN ('SAYING', 'SAID'));
END $$;

ALTER FUNCTION public.claim_person_plan_rows(p_unclaimed bigint, p_claimed bigint) OWNER TO hephaestus_owner;

-- Only the erasure of an organization or of a personal space may end an audit trail. It names the one that it erases and
-- runs as the owner of the table. The application role can set the name, but it never is the owner.
CREATE FUNCTION public.erases_audit_of(p_kind text, p_id bigint, p_table oid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT COALESCE(p_kind || ':' || p_id = current_setting('hephaestus.erased_audit', true), false)
       AND EXISTS (SELECT FROM pg_catalog.pg_class WHERE oid = p_table AND pg_get_userbyid(relowner) = current_user)
$$;

CREATE FUNCTION public.config_audit_event_block_mutation() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
            BEGIN
                IF TG_OP = 'DELETE' THEN
                    IF public.erases_audit_of('organization', OLD.organization_id, TG_RELID)
                        OR public.erases_audit_of('workspace', OLD.workspace_id, TG_RELID) THEN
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
                        OR (OLD.entity_type IN ('WORKSPACE_ROLE', 'ACTIVITY_AUTOMATION') AND NEW.entity_id = 'ERASED'))
                   AND (to_jsonb(NEW) - 'entity_id' - 'actor_account_id' - 'acting_account_id' - 'old_value' - 'new_value' - 'mcp_client_grant_id')
                        IS NOT DISTINCT FROM (to_jsonb(OLD) - 'entity_id' - 'actor_account_id' - 'acting_account_id' - 'old_value' - 'new_value' - 'mcp_client_grant_id')
                THEN
                    RETURN NEW;
                END IF;
                RAISE EXCEPTION 'config_audit_event is append-only: only erasure (setting actor refs / snapshots to NULL, or erasing the person that the row is about) is permitted';
            END;
            $$;

CREATE FUNCTION public.connection_webhook_holders(p_target text, p_native_id text) RETURNS TABLE(workspace_id bigint, connection_id bigint, webhook_id uuid, project_id bigint, route text)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT r.workspace_id, r.connection_id, h.id, h.project_id, r.route::text
    FROM public.connection_webhook AS h
    JOIN public.connection_webhook_registration AS r ON r.id = h.registration_id AND r.workspace_id = h.workspace_id
    JOIN public.workspace_directory AS w ON w.id = r.workspace_id
    WHERE h.target = p_target AND h.native_id = p_native_id
      AND (public.current_organization() IS NULL OR w.organization_id = public.current_organization())
$$;
COMMENT ON FUNCTION public.connection_webhook_holders(text,text) IS
    'Runs without an organization: a delivery names its webhook before its organization is known.';

ALTER FUNCTION public.connection_webhook_holders(p_target text, p_native_id text) OWNER TO hephaestus_owner;

CREATE FUNCTION public.connection_webhook_recorded() RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT EXISTS (SELECT 1 FROM public.connection_webhook)
$$;
COMMENT ON FUNCTION public.connection_webhook_recorded() IS
    'Runs without an organization: one bit keeps the address that the installation registered with a provider.';

ALTER FUNCTION public.connection_webhook_recorded() OWNER TO hephaestus_owner;

CREATE FUNCTION public.count_repository_access_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    NEW.repository_access_generation := OLD.repository_access_generation + 1;
    NEW.repository_access_changed_at := clock_timestamp();
    RETURN NEW;
END
$$;

CREATE FUNCTION public.current_owner_account() RETURNS bigint
    LANGUAGE sql STABLE
    AS $$
    SELECT id FROM public.account
    WHERE id = nullif(pg_catalog.current_setting('hephaestus.owner_account', true), '')::bigint
      AND organization_id = public.current_organization()
$$;

CREATE FUNCTION public.current_owner_board() RETURNS bigint
    LANGUAGE sql STABLE
    AS $$ SELECT NULLIF(pg_catalog.current_setting('hephaestus.owner_board', true), '')::bigint $$;

CREATE FUNCTION public.current_owner_slack_users() RETURNS TABLE(slack_team_id text, slack_user_id text)
    LANGUAGE sql STABLE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT u ->> 'team', u ->> 'user' FROM jsonb_array_elements(
        NULLIF(pg_catalog.current_setting('hephaestus.owner_slack_users', true), '')::jsonb) u
$$;

-- Organization jobs can visit several workspaces before they bind one. Definers still check each workspace.
CREATE FUNCTION public.workspace_in_current_organization(p_workspace bigint) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM public.workspace WHERE id=p_workspace AND organization_id=public.current_organization())
$$;
REVOKE ALL ON FUNCTION public.workspace_in_current_organization(bigint) FROM PUBLIC, hephaestus_app;


CREATE FUNCTION public.current_owner_workspace() RETURNS bigint
    LANGUAGE sql STABLE
    AS $$
    SELECT id FROM public.workspace
    WHERE id = nullif(pg_catalog.current_setting('hephaestus.owner_workspace', true), '')::bigint
      AND organization_id = public.current_organization()
$$;

-- A definer function that takes a workspace asks this first. A step bound to one workspace cannot name another.
CREATE FUNCTION public.may_act_on_workspace(p_workspace bigint) RETURNS boolean LANGUAGE plpgsql STABLE AS $$
BEGIN
    IF p_workspace <> public.current_owner_workspace() THEN
        RAISE EXCEPTION 'another workspace is bound' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN public.workspace_in_current_organization(p_workspace);
END $$;
REVOKE ALL ON FUNCTION public.may_act_on_workspace(bigint) FROM PUBLIC, hephaestus_app;

-- The owner policies call the functions below. Nothing bound is an error and never "no rows": an export or an erasure
-- that forgot its binding must not report success. Write each call as (SELECT f()), so that a statement evaluates it
-- once and not for each row.

-- For a table that opens with its workspace alone. A request of a person binds the workspace of each row that it visits.
CREATE FUNCTION public.required_workspace() RETURNS bigint LANGUAGE plpgsql STABLE AS $$
BEGIN
    IF coalesce(pg_catalog.current_setting('hephaestus.owner_workspace',true),'') IN ('','0') THEN
        RAISE EXCEPTION 'no workspace is bound' USING ERRCODE='insufficient_privilege';
    END IF;
    RETURN public.current_owner_workspace();
END $$;

-- For a table that also holds rows of the installation, which have no workspace. They open only for a step that says so:
-- it binds 0. Compare with IS NOT DISTINCT FROM.
CREATE FUNCTION public.workspace_or_none() RETURNS bigint LANGUAGE plpgsql STABLE AS $$
DECLARE bound bigint;
BEGIN
    IF pg_catalog.current_setting('hephaestus.owner_workspace',true) = '0' THEN
        RETURN NULL;
    END IF;
    bound := public.required_workspace();
    IF bound IS NULL THEN
        RAISE EXCEPTION 'the bound workspace is not in the organization' USING ERRCODE='insufficient_privilege';
    END IF;
    RETURN bound;
END $$;

-- For a table with a policy for the people of a request. It never acquires the workspace's rights.
CREATE FUNCTION public.workspace_or_person() RETURNS bigint LANGUAGE plpgsql STABLE AS $$
BEGIN
    IF nullif(pg_catalog.current_setting('hephaestus.owner_person',true),'') IS NULL
       AND nullif(pg_catalog.current_setting('hephaestus.unlink_identity',true),'') IS NULL THEN
        RETURN public.required_workspace();
    END IF;
    RETURN public.current_owner_workspace();
END $$;

-- For a table with a policy for the account that owns the row. A person without an account owns no row.
CREATE FUNCTION public.workspace_or_account() RETURNS bigint LANGUAGE plpgsql STABLE AS $$
BEGIN
    IF nullif(pg_catalog.current_setting('hephaestus.owner_account',true),'') IS NULL
       AND nullif(pg_catalog.current_setting('hephaestus.owner_person',true),'') IS NULL THEN
        RETURN public.required_workspace();
    END IF;
    RETURN public.current_owner_workspace();
END $$;

-- For a table that opens for its account alone. A person without an account owns no row.
CREATE FUNCTION public.required_account() RETURNS bigint LANGUAGE plpgsql STABLE AS $$
BEGIN
    IF nullif(pg_catalog.current_setting('hephaestus.owner_account',true),'') IS NULL
       AND nullif(pg_catalog.current_setting('hephaestus.owner_person',true),'') IS NULL THEN
        RAISE EXCEPTION 'no account is bound' USING ERRCODE='insufficient_privilege';
    END IF;
    RETURN public.current_owner_account();
END $$;

CREATE FUNCTION public.delete_board_feedback_of_source() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    DELETE FROM public.board_feedback f WHERE f.id = OLD.feedback_id AND f.workspace_id = OLD.workspace_id;
    RETURN NULL;
END $$;

ALTER FUNCTION public.delete_board_feedback_of_source() OWNER TO hephaestus_owner;

CREATE FUNCTION public.delete_workflows(p_workspace bigint) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.required_organization();
    IF NOT public.may_act_on_workspace(p_workspace) THEN RETURN; END IF;
    IF NOT public.sweep_admitted('WORKSPACE_PURGE', p_workspace, NULL) THEN
     RAISE EXCEPTION 'delete_workflows: lifecycle admission required'
      USING ERRCODE='object_not_in_prerequisite_state'; END IF;
    DELETE FROM public.workflow_head h WHERE h.workspace_id = p_workspace;
    DELETE FROM public.workflow_version w WHERE w.workspace_id = p_workspace;
END $$;

ALTER FUNCTION public.delete_workflows(p_workspace bigint) OWNER TO hephaestus_owner;

CREATE FUNCTION public.due_review_occasions(due timestamp with time zone, expired timestamp with time zone, retired timestamp with time zone, enabled boolean, max_rows integer, skip_rows integer) RETURNS TABLE(workspace_id bigint, item_id bigint, event_id uuid)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT k.workspace_id,k.item_id,k.id FROM (
        SELECT q.workspace_id,q.item_id,q.id,q.retry_at,false AS decided FROM public.review_occasion q
        WHERE (q.state IN ('RECORDED','WAITING') AND q.recorded_at <= expired)
           OR (q.retry_at <= due AND (q.claim_until IS NULL OR q.claim_until <= due)
               AND (q.waiting_since IS NOT NULL OR (enabled AND q.item_version IS NOT NULL)))
        UNION ALL
        SELECT q.workspace_id,q.item_id,q.id,q.retry_at,true FROM public.review_occasion q
        WHERE q.state IN ('STARTED','WITHHELD','EXPIRED') AND q.decided_at < retired AND q.retry_at IS NULL
            AND NOT EXISTS (SELECT FROM public.review r WHERE r.workspace_id=q.workspace_id AND r.event_id=q.id)) k
    WHERE public.workspace_in_current_organization(k.workspace_id)
    ORDER BY k.decided,k.retry_at NULLS FIRST,k.id LIMIT max_rows OFFSET skip_rows
$$;

ALTER FUNCTION public.due_review_occasions(due timestamp with time zone, expired timestamp with time zone, retired timestamp with time zone, enabled boolean, max_rows integer, skip_rows integer) OWNER TO hephaestus_owner;

CREATE FUNCTION public.enforce_consent_decision_append_only() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 -- The ledger is append-only while its organization exists. Only the parent's cascade can remove it.
 IF TG_OP='DELETE' AND NOT EXISTS (SELECT FROM public.organization_authority WHERE id=OLD.organization_id) THEN RETURN OLD; END IF;
 IF TG_OP='DELETE' OR (to_jsonb(NEW)-'account_id') IS DISTINCT FROM (to_jsonb(OLD)-'account_id') OR (NEW.account_id IS NOT NULL AND NEW.account_id IS DISTINCT FROM OLD.account_id) THEN RAISE EXCEPTION 'consent history is append-only' USING ERRCODE='55000'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.enforce_review_item_scope() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN PERFORM check_review_item_scope(NEW.review_id,NEW.practice_id,NEW.item_id); RETURN NULL; END $$;

CREATE FUNCTION public.erase_evaluation_cases(ws bigint, cases uuid[]) RETURNS bigint
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    WITH locked AS MATERIALIZED (SELECT c.id FROM public.evaluation_case c
        WHERE c.workspace_id=ws AND c.id=ANY(cases) AND public.may_act_on_workspace(ws)
        ORDER BY c.id FOR UPDATE OF c),
    gone AS (DELETE FROM public.evaluation_case c USING locked l
             WHERE c.workspace_id=ws AND c.id=l.id RETURNING 1)
    SELECT count(*) FROM gone
$$;

ALTER FUNCTION public.erase_evaluation_cases(ws bigint, cases uuid[]) OWNER TO hephaestus_owner;

CREATE FUNCTION public.erase_evaluation_case_sources(ws bigint, kinds text, items bigint[]) RETURNS bigint
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    WITH locked AS MATERIALIZED (SELECT c.id FROM public.evaluation_case c
        WHERE c.workspace_id=ws AND public.may_act_on_workspace(ws)
        AND (kinds IS NULL OR c.dependencies->>'kind'=kinds)
        AND (items IS NULL OR c.item_id=ANY(items)) ORDER BY c.id FOR UPDATE OF c),
    gone AS (DELETE FROM public.evaluation_case c USING locked l
             WHERE c.workspace_id=ws AND c.id=l.id RETURNING 1)
    SELECT count(*) FROM gone
$$;

ALTER FUNCTION public.erase_evaluation_case_sources(ws bigint, kinds text, items bigint[]) OWNER TO hephaestus_owner;

CREATE FUNCTION public.erase_person_programs() RETURNS bigint
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    -- An admin locks the program before its people and versions, so the erasure does too. The lock is a statement of its
    -- own: the next one then sees a version that an admin published during the wait.
    SELECT FROM public.plan_program p
    WHERE p.author_id = public.current_owner_account()
       OR EXISTS (SELECT FROM public.plan_program_person k
                  WHERE k.program_id = p.id AND k.account_id = public.current_owner_account())
       OR EXISTS (SELECT FROM public.plan_program_version v
                  WHERE v.program_id = p.id AND v.author_id = public.current_owner_account())
    ORDER BY p.id FOR UPDATE;
    WITH erased AS (
        DELETE FROM public.plan_program_person p WHERE p.account_id = public.current_owner_account() RETURNING 1
    ), drafts AS (
        UPDATE public.plan_program p SET author_id = NULL WHERE p.author_id = public.current_owner_account() RETURNING 1
    ), versions AS (
        UPDATE public.plan_program_version v SET author_id = NULL
        WHERE v.author_id = public.current_owner_account() RETURNING 1
    ) SELECT (SELECT count(*) FROM erased) + (SELECT count(*) FROM drafts) + (SELECT count(*) FROM versions)
$$;

ALTER FUNCTION public.erase_person_programs() OWNER TO hephaestus_owner;

CREATE FUNCTION public.erase_person_moments(reader bigint, spaces bigint[]) RETURNS SETOF jsonb
    LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.agreed_moment t WHERE t.workspace_id=ANY(spaces) AND t.account_id=reader
    RETURNING to_jsonb(t)
$$;
REVOKE ALL ON FUNCTION public.erase_person_moments(bigint, bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erase_person_plan_rows(p_table text) RETURNS SETOF jsonb
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    reader bigint := public.current_owner_account();
    people text[] := ARRAY[reader::text, 'tool:' || reader];
BEGIN
    PERFORM public.required_organization();
    IF reader IS NULL THEN
        RAISE EXCEPTION 'erase_person_plan_rows: no account is bound' USING ERRCODE = 'object_not_in_prerequisite_state';
    END IF;
    -- A step of a plan reads these rows and writes them back whole, so its lock comes first, in the order of the items.
    IF p_table IN ('feedback_delivery', 'send_intent', 'item_news') THEN
        PERFORM FROM public.item_news_head h
            WHERE h.item_id IN (SELECT (r ->> 'item_id')::bigint FROM public.person_plan_rows(p_table) r)
            ORDER BY h.item_id FOR UPDATE;
    END IF;
    CASE p_table
    WHEN 'agreed_moment' THEN
        RETURN QUERY SELECT * FROM public.erase_person_moments(reader,
            ARRAY(SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization()));
    WHEN 'feedback_delivery' THEN
        RETURN QUERY SELECT r FROM public.person_plan_rows(p_table) r;
        -- A problem that only the person was to be told goes with its entries.
        DELETE FROM public.feedback_delivery_problem p
            WHERE public.workspace_in_current_organization(p.workspace_id)
              AND EXISTS (SELECT FROM public.feedback_delivery t
                    WHERE t.item_id = p.item_id AND t.problem_id = p.problem_id AND t.person = ANY(people))
                AND NOT EXISTS (SELECT FROM public.feedback_delivery t
                    WHERE t.item_id = p.item_id AND t.problem_id = p.problem_id AND t.person <> ALL(people));
        DELETE FROM public.feedback_delivery t WHERE public.workspace_in_current_organization(t.workspace_id)
              AND t.person = ANY(people);
    WHEN 'send_intent' THEN
        RETURN QUERY SELECT r FROM public.person_plan_rows(p_table) r;
        -- A send that only told the person goes. One that also told others keeps them.
        DELETE FROM public.send_intent t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND (t.by_session = 'personal:' || t.workspace_id || '/' || reader
                OR (cardinality(t.covers) > 0
                    AND NOT EXISTS (SELECT FROM unnest(t.covers) x WHERE NOT public.plan_text_names(x, people))));
        UPDATE public.send_intent t SET
                covers = ARRAY(SELECT x FROM unnest(t.covers) WITH ORDINALITY one(x, place)
                    WHERE NOT public.plan_text_names(x, people) ORDER BY place),
                -- The parts stand in the order of the covers, so those of the person go too.
                parts = ARRAY(SELECT part FROM unnest(t.covers, t.parts) WITH ORDINALITY pair(x, part, place)
                    WHERE NOT public.plan_text_names(x, people) ORDER BY place),
                depends_on = ARRAY(SELECT x FROM unnest(t.depends_on) WITH ORDINALITY one(x, place)
                    WHERE NOT public.plan_text_names(x, people) ORDER BY place),
                settled_by = NULLIF(t.settled_by, reader)
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND (t.settled_by = reader
                OR EXISTS (SELECT FROM unnest(t.covers || t.depends_on) x WHERE public.plan_text_names(x, people)));
    WHEN 'item_news' THEN
        RETURN QUERY SELECT r FROM public.person_plan_rows(p_table) r;
        -- News that is only about the person. Other news can name somebody else too, and keeps that.
        DELETE FROM public.item_news t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND (t.by_session = 'personal:' || t.workspace_id || '/' || reader
                OR t.news_id = 'ended:personal:' || t.workspace_id || '/' || reader
                OR starts_with(t.what, reader || ' wants quiet ')
                OR split_part(t.news_id, '|', 2) = ANY(people));
        UPDATE public.item_news t SET touches = ARRAY(SELECT x FROM unnest(t.touches) WITH ORDINALITY one(x, place)
                    WHERE NOT public.plan_text_names(x, people) ORDER BY place)
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND EXISTS (SELECT FROM unnest(t.touches) x WHERE public.plan_text_names(x, people));
    WHEN 'person_quiet' THEN
        RETURN QUERY DELETE FROM public.person_quiet t WHERE public.workspace_in_current_organization(t.workspace_id)
              AND t.account_id = reader RETURNING to_jsonb(t);
    WHEN 'send_pass' THEN
        RETURN QUERY DELETE FROM public.send_pass t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND t.sender = 'personal:' || t.workspace_id || '/' || reader RETURNING to_jsonb(t);
    WHEN 'session_item_read' THEN
        RETURN QUERY DELETE FROM public.session_item_read t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND t.session = 'personal:' || t.workspace_id || '/' || reader RETURNING to_jsonb(t);
    WHEN 'feedback_delivery_ended_session' THEN
        RETURN QUERY DELETE FROM public.feedback_delivery_ended_session t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND t.session = 'personal:' || t.workspace_id || '/' || reader RETURNING to_jsonb(t);
    WHEN 'session_person' THEN
        RETURN QUERY DELETE FROM public.session_person t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND (t.subject = ANY(people) OR t.session = 'personal:' || t.workspace_id || '/' || reader)
            RETURNING to_jsonb(t);
    ELSE
        RAISE EXCEPTION 'erase_person_plan_rows: unknown table' USING ERRCODE = 'invalid_parameter_value';
    END CASE;
END $$;

ALTER FUNCTION public.erase_person_plan_rows(p_table text) OWNER TO hephaestus_owner;

CREATE FUNCTION public.erase_person_review_feedback() RETURNS bigint
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    WITH erased AS (
        DELETE FROM public.review_feedback WHERE account_id = public.current_owner_account() RETURNING 1
    ) SELECT count(*) FROM erased
$$;

ALTER FUNCTION public.erase_person_review_feedback() OWNER TO hephaestus_owner;

CREATE FUNCTION public.erase_person_workflow_decisions() RETURNS bigint
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    WITH erased AS (
        UPDATE public.workflow_decision SET admin_id = NULL
        WHERE admin_id = public.current_owner_account() RETURNING 1
    ) SELECT count(*) FROM erased
$$;

ALTER FUNCTION public.erase_person_workflow_decisions() OWNER TO hephaestus_owner;

CREATE FUNCTION git.keep_erased_text() RETURNS trigger
    LANGUAGE plpgsql SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.text_erased THEN NEW.text_erased := true; END IF;
    IF NEW.text_erased THEN
        NEW.message := '';
        NEW.message_body := NULL;
        IF TG_OP = 'UPDATE' AND NOT OLD.text_erased THEN
            DELETE FROM git.commit_file WHERE commit_id = NEW.id;
        END IF;
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION git.keep_erased_actor() RETURNS trigger
    LANGUAGE plpgsql SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    IF EXISTS (SELECT FROM git.actor WHERE id = OLD.actor_id AND erased) THEN
        NEW.actor_id := OLD.actor_id;
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION git.repository_gives_its_id() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    INSERT INTO git.repository (id, server_id, native_id) VALUES (NEW.id, NEW.server_id, NEW.native_id) ON CONFLICT (server_id, native_id) DO NOTHING;
    SELECT g.id INTO STRICT NEW.id FROM git.repository g WHERE g.server_id = NEW.server_id AND g.native_id = NEW.native_id;
    RETURN NEW;
END $$;

CREATE FUNCTION git.repository_goes_with_its_tool() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN DELETE FROM git.repository WHERE id = OLD.id; RETURN NULL; END $$;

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
 IF NEW.subject_account_id IS DISTINCT FROM OLD.subject_account_id
    AND (to_jsonb(OLD) - 'subject_account_id') = (to_jsonb(NEW) - 'subject_account_id')
    AND EXISTS (SELECT 1 FROM public.account_view unclaimed, public.account_view claimed
                 WHERE unclaimed.account_id = OLD.subject_account_id AND unclaimed.status = 'UNCLAIMED'
                   AND claimed.account_id = NEW.subject_account_id AND claimed.status IN ('ACTIVE','BLOCKED')) THEN
  RETURN NEW;
 END IF;
 IF NEW.uncertainty_resolution IS DISTINCT FROM OLD.uncertainty_resolution THEN
  IF OLD.state = 'UNCERTAIN' AND OLD.write_started_at IS NOT NULL
     AND OLD.kind = 'WORK_COMMENT' AND OLD.operation <> 'RETRACT' AND starts_with(OLD.lane_key,'work-target:')
     AND OLD.uncertainty_resolution IS NULL AND NEW.uncertainty_resolution IS NOT NULL
     AND (to_jsonb(OLD) - 'uncertainty_resolution') = (to_jsonb(NEW) - 'uncertainty_resolution') THEN
   RETURN NEW;
  END IF;
  RAISE EXCEPTION 'only an unresolved work copy accepts a resolution' USING ERRCODE='55000';
 END IF;
 -- An uncertain action keeps its payload for one more look at the provider. The look or the retention clears it.
 IF OLD.kind = 'INTEGRATION' AND OLD.state = 'UNCERTAIN' AND OLD.payload IS NOT NULL AND NEW.payload IS NULL
    AND NEW.wanted_revision = OLD.wanted_revision THEN
  IF (to_jsonb(OLD) - ARRAY['payload','updated_at']) = (to_jsonb(NEW) - ARRAY['payload','updated_at'])
     OR ((NEW.state = 'DONE' OR (NEW.state = 'FAILED' AND NEW.stop_reason = 'ABSENT'))
       AND (to_jsonb(OLD) - ARRAY['payload','updated_at','state','stop_reason','seen','readback_ref'])
         = (to_jsonb(NEW) - ARRAY['payload','updated_at','state','stop_reason','seen','readback_ref'])) THEN
   RETURN NEW;
  END IF;
  RAISE EXCEPTION 'a look at the provider only proves or disproves the effect' USING ERRCODE='55000';
 END IF;
 IF OLD.state IN ('DONE','UNCERTAIN','FAILED','CANCELLED') AND NEW.wanted_revision = OLD.wanted_revision + 1 THEN
  IF NEW.state = 'ADMITTED' AND NEW.attempts = 0
     AND NEW.readback_ref IS NULL
     AND ROW(NEW.id,NEW.workspace_id,NEW.kind,NEW.idempotency_key,NEW.lease_epoch,NEW.seen)
         IS NOT DISTINCT FROM ROW(OLD.id,OLD.workspace_id,OLD.kind,OLD.idempotency_key,OLD.lease_epoch,OLD.seen)
     AND OLD.kind <> 'WORK_COMMENT'
     AND NOT (OLD.kind = 'EMAIL' AND OLD.seen = 'UNKNOWN') THEN
   RETURN NEW;
  END IF;
  RAISE EXCEPTION 'this ended action takes no new revision' USING ERRCODE='55000';
 END IF;
 IF ROW(NEW.id,NEW.workspace_id,NEW.kind,NEW.operation,NEW.lane_key,NEW.idempotency_key,NEW.delivery_key,NEW.subject_account_id,NEW.native_recipient,NEW.max_attempts,NEW.created_at,NEW.wanted_revision)
    IS DISTINCT FROM ROW(OLD.id,OLD.workspace_id,OLD.kind,OLD.operation,OLD.lane_key,OLD.idempotency_key,OLD.delivery_key,OLD.subject_account_id,OLD.native_recipient,OLD.max_attempts,OLD.created_at,OLD.wanted_revision)
    OR (NEW.wanted <> OLD.wanted AND NOT (NEW.wanted = 'NOT_SENT' AND OLD.state = 'EXECUTING'
      AND NEW.state = 'EXECUTING' AND OLD.write_started_at IS NULL AND NEW.lease_epoch = OLD.lease_epoch)) THEN
  RAISE EXCEPTION 'an action identity is immutable' USING ERRCODE='55000';
 END IF;
 IF OLD.state IN ('DONE','UNCERTAIN','FAILED','CANCELLED') THEN
  RAISE EXCEPTION 'an ended action is immutable' USING ERRCODE='55000';
 END IF;
 IF NEW.state <> OLD.state AND NOT (
    (OLD.state = 'ADMITTED' AND NEW.state IN ('EXECUTING','CANCELLED')) OR
    (OLD.state = 'EXECUTING' AND NEW.state IN ('ADMITTED','DONE','UNCERTAIN','FAILED','CANCELLED')) OR
    (OLD.state = 'ADMITTED' AND NEW.state = 'DONE') OR
    (OLD.state = 'ADMITTED' AND NEW.state = 'UNCERTAIN' AND NEW.stop_reason = 'RESTORE_UNPROVEN'
      AND COALESCE(OLD.restore_outcome = 'PENDING', false))) THEN
  RAISE EXCEPTION 'action transition % -> % is not allowed', OLD.state, NEW.state USING ERRCODE='23514';
 END IF;
 IF NEW.state = 'DONE' AND OLD.state = 'EXECUTING' AND OLD.leased_until > clock_timestamp()
    AND OLD.check_token IS NOT NULL
    AND COALESCE(OLD.restore_outcome = 'PENDING' AND NEW.restore_outcome = 'FOUND', false) THEN
  RAISE EXCEPTION 'a restore check cannot end an action under a live lease' USING ERRCODE='55000';
 END IF;
 IF OLD.state = 'ADMITTED' AND NEW.state = 'DONE'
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
  IF OLD.wanted = 'NOT_SENT' THEN
   RAISE EXCEPTION 'a claim never takes a withdrawn action' USING ERRCODE='55000';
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
        public.redact_role_change(OLD.payload #> '{event,change}', (OLD.payload #>> '{event,change,actorAccountId}')::bigint)) OR
      NEW.payload = jsonb_set(OLD.payload, '{event,change}',
        public.redact_role_change(OLD.payload #> '{event,change}', (OLD.payload #>> '{event,change,accountId}')::bigint)))), false) THEN
  RAISE EXCEPTION 'an action payload changes only to erase role-notice identities' USING ERRCODE='55000';
 END IF;
 IF NEW.write_started_at IS DISTINCT FROM OLD.write_started_at AND NOT (
    (OLD.write_started_at IS NULL AND OLD.state = 'EXECUTING' AND NEW.state = 'EXECUTING' AND NEW.lease_epoch = OLD.lease_epoch) OR
    (NEW.write_started_at IS NULL AND OLD.state = 'EXECUTING' AND NEW.state = 'ADMITTED')) THEN
  RAISE EXCEPTION 'a write fence is set under the lease and cleared only by a proven retry' USING ERRCODE='55000';
 END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_captured_version() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    RAISE EXCEPTION 'a captured version does not change' USING ERRCODE = '23514';
END
$$;

CREATE FUNCTION public.guard_evidence() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE place text[] := ARRAY['source_path','path','part_native_id','part_scope','part_label','call'];
BEGIN
 -- The text of a quote ends. The item goes with its work, and the writers with an erasure. A claim moves an account.
 IF (to_jsonb(NEW)-'quote'-'item_id'-'writer_keys'-'writer_account_ids'-place) IS DISTINCT FROM
    (to_jsonb(OLD)-'quote'-'item_id'-'writer_keys'-'writer_account_ids'-place)
    OR (NEW.quote IS NOT NULL AND NEW.quote IS DISTINCT FROM OLD.quote)
    OR (NEW.item_id IS NOT NULL AND NEW.item_id IS DISTINCT FROM OLD.item_id)
    OR (NEW.writer_keys IS NOT NULL AND NEW.writer_keys IS DISTINCT FROM OLD.writer_keys)
    OR (NEW.writer_account_ids IS NOT NULL AND OLD.writer_account_ids IS NULL)
    OR (jsonb_strip_nulls(to_jsonb(NEW)) - (SELECT array_agg(k) FROM jsonb_object_keys(to_jsonb(NEW)) k WHERE k<>ALL(place)))
       <@ to_jsonb(OLD) IS NOT TRUE THEN
  RAISE EXCEPTION 'a quote is immutable' USING ERRCODE='55000'; END IF;
 IF (to_jsonb(NEW)-'quote'-'item_id'-'writer_keys'-'writer_account_ids')
       IS DISTINCT FROM (to_jsonb(OLD)-'quote'-'item_id'-'writer_keys'-'writer_account_ids')
    THEN RAISE EXCEPTION 'a quote cannot change its place' USING ERRCODE='55000'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_feedback_history() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF OLD.comment IS NOT NULL AND NEW.comment='[erased]'
    AND to_jsonb(NEW)-'comment' IS NOT DISTINCT FROM to_jsonb(OLD)-'comment' THEN RETURN NEW; END IF;
 RAISE EXCEPTION 'feedback history is append-only' USING ERRCODE='55000';
END $$;

CREATE FUNCTION public.guard_item_event_facts() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF ROW(NEW.id,NEW.workspace_id,NEW.item_id,NEW.name,NEW.occurred_at,NEW.found_by,NEW.pending_fence,NEW.recorded_at,NEW.part_type,NEW.part_key,NEW.once_per_version)
    IS DISTINCT FROM ROW(OLD.id,OLD.workspace_id,OLD.item_id,OLD.name,OLD.occurred_at,OLD.found_by,OLD.pending_fence,OLD.recorded_at,OLD.part_type,OLD.part_key,OLD.once_per_version)
    OR (NEW.on_behalf_of_user_id IS NOT NULL AND NEW.on_behalf_of_user_id IS DISTINCT FROM OLD.on_behalf_of_user_id)
    OR (OLD.item_version IS NOT NULL AND NEW.item_version IS DISTINCT FROM OLD.item_version)
    OR (OLD.stop_reason IS NOT NULL AND NEW.stop_reason IS DISTINCT FROM OLD.stop_reason)
    OR (OLD.item_version IS NULL AND NEW.item_version IS NOT NULL
        AND (OLD.stop_reason IS NOT NULL OR OLD.pin_due_at IS NULL OR NEW.stop_reason IS NOT NULL))
    OR (OLD.stop_reason IS NULL AND NEW.stop_reason IS NOT NULL
        AND (OLD.item_version IS NOT NULL OR OLD.pin_due_at IS NULL
             OR NEW.stop_reason NOT IN ('REMOVED','DUPLICATE_VERSION','VERSION_MOVED'))) THEN
  RAISE EXCEPTION 'event facts are immutable' USING ERRCODE='55000'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_item_identity() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (to_jsonb(NEW) - 'removed_at')
       IS DISTINCT FROM (to_jsonb(OLD) - 'removed_at')
    THEN RAISE EXCEPTION 'Item identity is immutable.' USING ERRCODE='55000'; END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION public.guard_program_version() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- Only an erasure changes a version: it clears the author.
    IF NEW.author_id IS NULL AND to_jsonb(NEW) - 'author_id' = to_jsonb(OLD) - 'author_id' THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'a published program version never changes' USING ERRCODE = '23514';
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

CREATE FUNCTION public.guard_problem() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 -- An account claim moves the person. A key that the other account already has gets a suffix.
 IF (to_jsonb(NEW)-'about_account_id'-'key') IS DISTINCT FROM (to_jsonb(OLD)-'about_account_id'-'key')
    OR (NEW.about_account_id IS NULL) <> (OLD.about_account_id IS NULL)
    OR (NEW.key IS DISTINCT FROM OLD.key AND (NEW.about_account_id IS NOT DISTINCT FROM OLD.about_account_id
        OR NEW.key <> OLD.key||'~account-'||OLD.about_account_id)) THEN
  RAISE EXCEPTION 'a problem is immutable' USING ERRCODE='55000'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_check_facts() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF OLD.replaced_at IS NOT NULL AND NEW.replaced_at IS DISTINCT FROM OLD.replaced_at THEN
  RAISE EXCEPTION 'a replaced result stays replaced' USING ERRCODE='55000'; END IF;
 IF (to_jsonb(NEW)-'about_account_id'-'replaced_at') IS DISTINCT FROM (to_jsonb(OLD)-'about_account_id'-'replaced_at')
    THEN
  RAISE EXCEPTION 'result facts are immutable' USING ERRCODE='55000'; END IF;
 IF (NEW.about_account_id IS NULL) <> (OLD.about_account_id IS NULL) THEN
  RAISE EXCEPTION 'a result cannot gain or lose a developer' USING ERRCODE='55000'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_result_insert() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE v public.review%ROWTYPE;
BEGIN
 SELECT * INTO v FROM public.review WHERE id=NEW.review_id AND workspace_id=NEW.workspace_id;
 IF NOT FOUND THEN RAISE EXCEPTION 'result review is outside workspace' USING ERRCODE='23503'; END IF;
 IF v.kind='TRIAL' THEN RAISE EXCEPTION 'a trial review has no checks' USING ERRCODE='23514'; END IF;
 IF NOT EXISTS(SELECT 1 FROM public.review_practice p WHERE p.review_id=NEW.review_id
      AND p.practice_id=NEW.practice_id AND p.workspace_id=NEW.workspace_id
      AND p.practice_version_id=NEW.practice_version_id) THEN
  RAISE EXCEPTION 'result does not match pinned practice version' USING ERRCODE='23514'; END IF;
 IF NOT EXISTS(SELECT 1 FROM public.review_item a WHERE a.review_id=NEW.review_id AND a.practice_id=NEW.practice_id
  AND a.item_id=NEW.item_id AND a.workspace_id=NEW.workspace_id AND a.item_version=NEW.revision) THEN
  RAISE EXCEPTION 'result has no frozen review assignment' USING ERRCODE='23514'; END IF;
 IF (NEW.item_id<>v.item_id OR NEW.revision IS DISTINCT FROM v.item_version) THEN
  RAISE EXCEPTION 'item result differs from review scope/version' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_review() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF OLD.kind IS DISTINCT FROM NEW.kind THEN
  RAISE EXCEPTION 'a review keeps its kind' USING ERRCODE = '23514';
 END IF;
 IF OLD.status IN ('COMPLETE', 'PARTIAL', 'FAILED', 'CANCELLED')
    AND NEW.status IS DISTINCT FROM OLD.status THEN
  RAISE EXCEPTION 'a terminal review keeps its status' USING ERRCODE = '55000';
 END IF;
 RETURN NEW;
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
 RETURN NEW;
END $$;

CREATE FUNCTION public.guard_finding() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF NEW IS DISTINCT FROM OLD THEN RAISE EXCEPTION 'a finding is immutable' USING ERRCODE='55000'; END IF;
 RETURN NEW;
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

CREATE FUNCTION public.guard_workflow_version() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 RAISE EXCEPTION 'workflow versions are immutable' USING ERRCODE='55000';
END $$;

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
            OR ROW(NEW.account_id, NEW.server_id, NEW.provider_user_key, NEW.provider_team_id)
                IS DISTINCT FROM ROW(OLD.account_id, OLD.server_id, OLD.provider_user_key, OLD.provider_team_id)) THEN
        PERFORM public.advance_account_authority_generation(OLD.account_id);
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.issue_closer_skips_erased_user() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF NEW.closed_by_id IS NOT NULL AND public.scm_user_erased(NEW.closed_by_id) THEN
        NEW.closed_by_id := NULL;
    END IF;
    RETURN NEW;
END
$$;

CREATE SEQUENCE public.tool_row_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

CREATE TABLE github.commit (
    commit_id bigint NOT NULL,
    repository_id bigint NOT NULL,
    metadata_state character varying(16) NOT NULL,
    CONSTRAINT ck_commit_metadata_state CHECK (metadata_state IN ('PENDING','FAILED','COMPLETED','PAGE_LIMIT'))
);

CREATE TABLE github.comment (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) CONSTRAINT issue_comment_id_not_null NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    html_url character varying(255),
    author_id bigint,
    issue_id bigint,
    body text,
    native_id bigint CONSTRAINT issue_comment_native_id_not_null NOT NULL,
    server_id bigint CONSTRAINT issue_comment_server_id_not_null NOT NULL,
    authored_text_erased boolean DEFAULT false CONSTRAINT issue_comment_authored_text_erased_not_null NOT NULL,
    pull_request_id bigint,
    CONSTRAINT ck_comment_work CHECK ((num_nonnulls(issue_id, pull_request_id) = 1))
);

CREATE FUNCTION public.issue_comment_authored_text_erasure(target github.comment) RETURNS github.comment
    LANGUAGE plpgsql IMMUTABLE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    target.author_id := NULL;
    target.body := NULL;
    target.authored_text_erased := true;
    RETURN target;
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
    IF NEW.on_behalf_of_user_id IS NOT NULL AND public.scm_user_erased(NEW.on_behalf_of_user_id) THEN
        NEW.on_behalf_of_user_id := NULL;
    END IF;
    RETURN NEW;
END
$$;

CREATE FUNCTION public.keep_board_feedback_of_review() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- Where the review is being deleted, nothing is found.
    PERFORM 1 FROM public.review_subject r WHERE r.id = OLD.review_id AND r.workspace_id = OLD.workspace_id;
    IF FOUND THEN
        RAISE EXCEPTION 'the feedback record of a board goes only with its review' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.llm_adjust_charges() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
 current_month date := date_trunc('month', clock_timestamp() AT TIME ZONE 'UTC')::date;
 change record;
BEGIN
 FOR change IN
    WITH changes AS (
        SELECT c.* FROM added e CROSS JOIN LATERAL public.llm_charge(e) c
        WHERE date_trunc('month', e.occurred_at AT TIME ZONE 'UTC')::date = current_month
        UNION ALL
        SELECT c.organization_id, c.workspace_id, c.purse, -c.confirmed, -c.bounded, -c.held, -c.unmeasured, -c.unknown_count
        FROM removed e CROSS JOIN LATERAL public.llm_charge(e) c
        WHERE date_trunc('month', e.occurred_at AT TIME ZONE 'UTC')::date = current_month
    )
    SELECT organization_id, workspace_id, purse, sum(confirmed) confirmed, sum(bounded) bounded, sum(held) held,
           sum(unmeasured) unmeasured, sum(unknown_count) unknown_count
    FROM changes GROUP BY organization_id, workspace_id, purse
    ORDER BY organization_id NULLS FIRST, workspace_id NULLS FIRST, purse
 LOOP
    IF ROW(change.confirmed, change.bounded, change.held, change.unmeasured, change.unknown_count)
       = ROW(0::numeric, 0::numeric, 0::numeric, 0::bigint, 0::bigint) THEN CONTINUE; END IF;
    UPDATE public.llm_budget b SET confirmed_usd = b.confirmed_usd + change.confirmed,
        upper_bound_usd = b.upper_bound_usd + change.bounded, open_usd = b.open_usd + change.held,
        unmeasured_calls = b.unmeasured_calls + change.unmeasured, unknown_calls = b.unknown_calls + change.unknown_count
    WHERE b.organization_id IS NOT DISTINCT FROM change.organization_id
      AND b.workspace_id IS NOT DISTINCT FROM change.workspace_id
      AND b.purse = change.purse
      AND b.month_start = current_month;
 END LOOP;
 RETURN NULL;
END $$;

ALTER FUNCTION public.llm_adjust_charges() OWNER TO hephaestus_owner;

CREATE TABLE public.llm_usage_event (
    organization_id bigint,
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
    lease_epoch integer,
    initial_pricing_state character varying(16) DEFAULT 'UNPRICED'::character varying NOT NULL,
    call_state character varying(8) DEFAULT 'ENDED'::character varying NOT NULL,
    model_kind character varying(16) NOT NULL,
    practice_id bigint,
    started_at timestamp(6) with time zone NOT NULL,
    cost_bound_usd numeric(18,6),
    call_failure jsonb,
    failed_at timestamp(6) with time zone,
    settle_after timestamp(6) with time zone,
    applied_instance_model_id bigint,
    payer_account_id bigint,
    ended_at timestamp(6) with time zone,
    review_step_id uuid,
    runtime_call character varying(512),
    runtime_pool_id bigint,
    runtime_attempt jsonb,
    dispatched_at timestamp(6) with time zone,
    runtime_expires_at timestamp(6) with time zone,
    session_account_id bigint,
    CONSTRAINT ck_llm_usage_event_call_failure CHECK ((((call_failure IS NULL) AND (failed_at IS NULL)) OR ((call_failure IS NOT NULL) AND (failed_at IS NOT NULL) AND (
CASE
    WHEN (jsonb_typeof(call_failure) = 'object'::text) THEN (jsonb_exists_all(call_failure, ARRAY['kind'::text, 'status'::text]) AND (((call_failure - 'kind'::text) - 'status'::text) = '{}'::jsonb) AND (jsonb_typeof((call_failure -> 'kind'::text)) = 'string'::text) AND (length((call_failure ->> 'kind'::text)) > 0) AND (((call_failure -> 'status'::text) = 'null'::jsonb) OR ((jsonb_typeof((call_failure -> 'status'::text)) = 'number'::text) AND ((call_failure ->> 'status'::text) ~ '^[1-5][0-9]{2}$'::text))))
    ELSE false
END IS TRUE)))),
    CONSTRAINT ck_llm_usage_event_call_state CHECK (((call_state)::text = ANY (ARRAY[('OPEN'::character varying)::text, ('SETTLED'::character varying)::text, ('ENDED'::character varying)::text]))),
    CONSTRAINT ck_llm_usage_event_counts CHECK (((search_units >= 0) AND (unreported_calls >= 0))),
    CONSTRAINT ck_llm_usage_event_funding_source CHECK (((funding_source)::text = ANY (ARRAY[('INSTANCE'::character varying)::text, ('WORKSPACE'::character varying)::text]))),
    CONSTRAINT ck_llm_usage_event_initial_price CHECK (((initial_pricing_state)::text = ANY (ARRAY[('PRICED'::character varying)::text, ('NO_CHARGE'::character varying)::text, ('UNPRICED'::character varying)::text]))),
    CONSTRAINT ck_llm_usage_event_measurement_verification CHECK (((measurement_verification)::text = ANY (ARRAY[('UNKNOWN'::character varying)::text, ('VERIFIED'::character varying)::text, ('UNVERIFIABLE'::character varying)::text]))),
    CONSTRAINT ck_llm_usage_event_model_kind CHECK (((model_kind)::text = ANY (ARRAY[('CHAT'::character varying)::text, ('DECISION'::character varying)::text, ('EMBEDDING'::character varying)::text, ('RERANKING'::character varying)::text]))),
    CONSTRAINT ck_llm_usage_event_open_call CHECK ((((call_state)::text <> 'OPEN'::text) OR (((source_type)::text = 'PROBE'::text) AND (settle_after IS NOT NULL)) OR (((source_type)::text = 'PERSONAL_CONVERSATION'::text) AND (settle_after IS NOT NULL) AND (lease_epoch IS NOT NULL) AND (payer_account_id IS NOT NULL) AND (cost_bound_usd IS NOT NULL)) OR (((source_type)::text = 'MENTOR_ATTEMPT'::text) AND (settle_after IS NOT NULL) AND (cost_bound_usd IS NOT NULL)) OR (((job_type)::text = 'RUNTIME_SESSION'::text) AND ((source_type)::text = 'CONVERSATION_TURN'::text) AND (workspace_id IS NOT NULL) AND (source_id IS NOT NULL) AND (review_id IS NULL)) OR (((job_type)::text = 'RUNTIME_REVIEW'::text) AND ((source_type)::text = 'REVIEW_JOB'::text) AND (workspace_id IS NOT NULL) AND (source_id IS NOT NULL) AND (review_id IS NOT NULL)))),
    CONSTRAINT ck_llm_usage_event_payer CHECK (((payer_account_id IS NULL) OR ((source_type)::text = 'PERSONAL_CONVERSATION'::text))),
    CONSTRAINT ck_llm_usage_event_pricing_state CHECK (((pricing_state)::text = ANY (ARRAY[('PRICED'::character varying)::text, ('NO_CHARGE'::character varying)::text, ('UNPRICED'::character varying)::text]))),
    CONSTRAINT ck_llm_usage_event_runtime_attempt CHECK ((jsonb_typeof(runtime_attempt) = 'object'::text)),
    CONSTRAINT ck_llm_usage_event_scope CHECK (((((source_type)::text = 'PROBE'::text) AND (lease_epoch IS NULL) AND (source_attempt = 0) AND ((model_kind)::text = 'CHAT'::text) AND (practice_id IS NULL) AND (review_id IS NULL) AND (((workspace_id IS NULL) AND ((funding_source)::text = 'INSTANCE'::text)) OR ((workspace_id IS NOT NULL) AND ((funding_source)::text = 'WORKSPACE'::text)))) OR (((((source_type)::text = 'PERSONAL_CONVERSATION'::text) AND (workspace_id IS NULL) AND ((funding_source)::text = 'INSTANCE'::text) AND (review_id IS NULL)) OR (((source_type)::text = 'MENTOR_ATTEMPT'::text) AND (workspace_id IS NOT NULL))) AND ((model_kind)::text = 'CHAT'::text) AND (practice_id IS NULL)) OR (((source_type)::text <> ALL ((ARRAY['PROBE'::character varying, 'PERSONAL_CONVERSATION'::character varying, 'MENTOR_ATTEMPT'::character varying])::text[])) AND (workspace_id IS NOT NULL)))),
    CONSTRAINT ck_llm_usage_event_session_account CHECK (((session_account_id IS NULL) OR (((job_type)::text = 'RUNTIME_SESSION'::text) AND ((source_type)::text = 'CONVERSATION_TURN'::text)))),
    CONSTRAINT ck_llm_usage_event_source CHECK (((source_id IS NOT NULL) OR (((source_type)::text = 'PERSONAL_CONVERSATION'::text) AND (payer_account_id IS NULL)))),
    CONSTRAINT ck_llm_usage_event_source_attempt CHECK ((source_attempt >= 0)),
    CONSTRAINT ck_llm_usage_event_source_type CHECK (((source_type)::text = ANY (ARRAY[('REVIEW_JOB'::character varying)::text, ('CONVERSATION_TURN'::character varying)::text, ('PRACTICE_SCRIPT_DECISION'::character varying)::text, ('PRACTICE_SCRIPT_EMBEDDING'::character varying)::text, ('PRACTICE_SCRIPT_RERANKING'::character varying)::text, ('PROBE'::character varying)::text, ('PERSONAL_CONVERSATION'::character varying)::text, ('MENTOR_ATTEMPT'::character varying)::text]))),
    CONSTRAINT ck_llm_usage_event_unpriced_has_no_cost CHECK ((((pricing_state)::text = 'UNPRICED'::text) = (cost_usd IS NULL))),
    CONSTRAINT ck_llm_usage_event_usage_provenance CHECK (((usage_provenance IS NULL) OR ((usage_provenance)::text = ANY (ARRAY[('RUNNER'::character varying)::text, ('PROXY'::character varying)::text, ('MERGED'::character varying)::text, ('NONE'::character varying)::text])))),
    CONSTRAINT ck_mentor_open_bounds CHECK ((((call_state)::text <> 'OPEN'::text) OR ((source_type)::text <> ALL ((ARRAY['PERSONAL_CONVERSATION'::character varying, 'MENTOR_ATTEMPT'::character varying])::text[])) OR ((settle_after IS NOT NULL) AND (cost_bound_usd IS NOT NULL) AND (((source_type)::text <> 'PERSONAL_CONVERSATION'::text) OR ((payer_account_id IS NOT NULL) AND (lease_epoch IS NOT NULL))))))
);

CREATE VIEW public.run_usage WITH (security_invoker = true) AS
 SELECT workspace_id, id, review_id, source_id, source_attempt,
        runtime_call, runtime_attempt->>'end' AS attempt_end,
        started_at, dispatched_at, ended_at, model, input_tokens, cache_read_tokens,
        output_tokens, pricing_state, cost_usd
 FROM public.llm_usage_event
 WHERE workspace_id IS NOT NULL AND review_id IS NOT NULL
   AND job_type = 'RUNTIME_REVIEW' AND runtime_call IS NOT NULL;

REVOKE ALL ON public.run_usage FROM hephaestus_app;
GRANT SELECT ON public.run_usage TO hephaestus_app;

CREATE FUNCTION public.llm_charge(e public.llm_usage_event) RETURNS TABLE(organization_id bigint, workspace_id bigint, purse text, confirmed numeric, bounded numeric, held numeric, unmeasured integer, unknown_count integer)
    LANGUAGE sql IMMUTABLE
    AS $$
 SELECT charge.organization_id, charge.workspace_id, charge.purse,
        CASE WHEN NOT b AND e.pricing_state <> 'UNPRICED' THEN coalesce(e.cost_usd,0) ELSE 0 END,
        CASE WHEN b THEN e.cost_bound_usd ELSE 0 END,
        CASE WHEN e.call_state = 'OPEN' THEN coalesce(e.cost_bound_usd,0) ELSE 0 END,
        b::int, (e.pricing_state = 'UNPRICED' AND e.cost_bound_usd IS NULL)::int
 FROM (SELECT e.cost_bound_usd IS NOT NULL AND (e.call_state = 'OPEN' OR e.pricing_state = 'UNPRICED') AS b) bound
 CROSS JOIN (
     SELECT NULL::bigint, NULL::bigint, 'INSTALLATION'::text WHERE e.funding_source = 'INSTANCE'
     UNION ALL
     -- All paid work of an organization, whoever pays for the model.
     SELECT e.organization_id, NULL::bigint, 'ORGANIZATION'
     WHERE e.workspace_id IS NOT NULL OR e.source_type = 'PERSONAL_CONVERSATION'
     UNION ALL
     SELECT e.organization_id, e.workspace_id,
            CASE WHEN e.workspace_id IS NULL THEN 'PERSONAL' ELSE e.funding_source::text END
     WHERE e.workspace_id IS NOT NULL OR e.source_type = 'PERSONAL_CONVERSATION'
 ) AS charge(organization_id,workspace_id,purse)
$$;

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

-- A late charge must not recreate a budget after a purge. The usage row names its own tenant.
CREATE FUNCTION public.workspace_accepts_charges(p_workspace bigint, p_organization bigint) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM public.workspace
                   WHERE id=p_workspace AND organization_id=p_organization AND status <> 'PURGED')
$$;
REVOKE ALL ON FUNCTION public.workspace_accepts_charges(bigint,bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.llm_record_charges() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
 current_month date := date_trunc('month', clock_timestamp() AT TIME ZONE 'UTC')::date;
 change record;
BEGIN
 FOR change IN
    SELECT c.organization_id, c.workspace_id, c.purse, sum(c.confirmed) confirmed, sum(c.bounded) bounded, sum(c.held) held,
           sum(c.unmeasured) unmeasured, sum(c.unknown_count) unknown_count
    FROM added e CROSS JOIN LATERAL public.llm_charge(e) c
    WHERE date_trunc('month', e.occurred_at AT TIME ZONE 'UTC')::date = current_month
    GROUP BY c.organization_id, c.workspace_id, c.purse
    ORDER BY c.organization_id NULLS FIRST, c.workspace_id NULLS FIRST, c.purse
 LOOP
    INSERT INTO public.llm_budget AS b(id, organization_id, workspace_id, purse, version, month_start, confirmed_usd,
        upper_bound_usd, open_usd, unmeasured_calls, unknown_calls)
    SELECT gen_random_uuid(), change.organization_id, change.workspace_id, change.purse, 0, current_month, change.confirmed,
        change.bounded, change.held, change.unmeasured, change.unknown_count
    WHERE change.workspace_id IS NULL OR public.workspace_accepts_charges(change.workspace_id, change.organization_id)
    ON CONFLICT ON CONSTRAINT uk_llm_budget_purse DO UPDATE
    SET month_start = current_month,
        confirmed_usd = CASE WHEN b.month_start = current_month THEN b.confirmed_usd ELSE 0 END + change.confirmed,
        upper_bound_usd = CASE WHEN b.month_start = current_month THEN b.upper_bound_usd ELSE 0 END + change.bounded,
        open_usd = CASE WHEN b.month_start = current_month THEN b.open_usd ELSE 0 END + change.held,
        unmeasured_calls = CASE WHEN b.month_start = current_month THEN b.unmeasured_calls ELSE 0 END + change.unmeasured,
        unknown_calls = CASE WHEN b.month_start = current_month THEN b.unknown_calls ELSE 0 END + change.unknown_count
    WHERE b.month_start <= current_month;
 END LOOP;
 RETURN NULL;
END $$;

ALTER FUNCTION public.llm_record_charges() OWNER TO hephaestus_owner;

CREATE TABLE public.llm_budget (
    organization_id bigint,
    purse character varying(32) NOT NULL,
    monthly_usd numeric(12,2),
    origin character varying(16),
    version bigint NOT NULL,
    id uuid NOT NULL,
    workspace_id bigint,
    account_limit_usd numeric(10,2),
    month_start date DEFAULT (date_trunc('month'::text, (CURRENT_TIMESTAMP AT TIME ZONE 'UTC'::text)))::date NOT NULL,
    confirmed_usd numeric(24,6) DEFAULT 0 NOT NULL,
    upper_bound_usd numeric(24,6) DEFAULT 0 NOT NULL,
    open_usd numeric(24,6) DEFAULT 0 NOT NULL,
    unmeasured_calls bigint DEFAULT 0 NOT NULL,
    unknown_calls bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_llm_budget_monthly_usd CHECK ((monthly_usd >= (0)::numeric)),
    CONSTRAINT ck_llm_budget_origin CHECK (((origin)::text = ANY ((ARRAY['ADMIN'::character varying])::text[]))),
    CONSTRAINT ck_llm_budget_purse CHECK ((((workspace_id IS NOT NULL) AND ((purse)::text = ANY ((ARRAY['INSTANCE'::character varying, 'WORKSPACE'::character varying])::text[])) AND (account_limit_usd IS NULL)) OR ((workspace_id IS NULL) AND ((purse)::text = ANY ((ARRAY['INSTALLATION'::character varying, 'ORGANIZATION'::character varying])::text[])) AND (account_limit_usd IS NULL)) OR ((workspace_id IS NULL) AND ((purse)::text = 'PERSONAL'::text) AND (origin IS NULL) AND ((account_limit_usd IS NULL) OR (account_limit_usd >= (0)::numeric))))),
    CONSTRAINT ck_llm_budget_totals CHECK (((confirmed_usd >= (0)::numeric) AND (upper_bound_usd >= open_usd) AND (open_usd >= (0)::numeric) AND (unmeasured_calls >= 0) AND (unknown_calls >= 0)))
);

CREATE FUNCTION public.llm_workspace_budgets(p_workspace bigint, lock_purse text) RETURNS SETOF public.llm_budget
    LANGUAGE plpgsql SECURITY DEFINER ROWS 2
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.required_organization();
    IF NOT public.workspace_in_current_organization(p_workspace) OR p_workspace <> public.current_owner_workspace() THEN
        RAISE EXCEPTION 'llm_workspace_budgets: another workspace is bound' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF lock_purse IS NULL THEN
        RETURN QUERY SELECT b.* FROM public.llm_budget b WHERE b.workspace_id = p_workspace;
    ELSE
        RETURN QUERY SELECT b.* FROM public.llm_budget b
            WHERE b.workspace_id = p_workspace AND b.purse = lock_purse FOR UPDATE;
    END IF;
END $$;

ALTER FUNCTION public.llm_workspace_budgets(p_workspace bigint, lock_purse text) OWNER TO hephaestus_owner;

CREATE FUNCTION public.lock_board_feedback_of_source() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended('board-feedback:' || OLD.workspace_id, 0));
    RETURN OLD;
END $$;

CREATE FUNCTION public.maintain_auth_event_partitions() RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    SET "TimeZone" TO 'Europe/Berlin'
    AS $$
DECLARE
    started timestamptz := clock_timestamp();
BEGIN
    PERFORM partman.run_maintenance(p_parent_table := 'public.auth_event');
    PERFORM public.protect_auth_event_partitions();
    IF NOT EXISTS (SELECT 1 FROM partman.part_config
                   WHERE parent_table = 'public.auth_event' AND maintenance_last_run >= started) THEN
        RAISE EXCEPTION 'pg_partman did not complete the maintenance of public.auth_event'
            USING HINT = 'The message of pg_partman before this error names the cause.';
    END IF;
END
$$;
COMMENT ON FUNCTION public.maintain_auth_event_partitions() IS
    'Runs without an organization: the partitions hold the events of every organization.';

ALTER FUNCTION public.maintain_auth_event_partitions() OWNER TO hephaestus_owner;

CREATE FUNCTION public.membership_last_left() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.left_at IS NULL THEN
        NEW.last_left_at := GREATEST(NEW.last_left_at, NEW.left_at, clock_timestamp());
    ELSE
        NEW.last_left_at := GREATEST(NEW.last_left_at, NEW.left_at);
    END IF;
    RETURN NEW;
END $$;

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
        PERFORM public.advance_account_authority_generation(OLD.account_id);
    END IF;
    RETURN NULL;
END $$;

CREATE TABLE github.milestone (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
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
    last_sync_at timestamp with time zone,
    native_id bigint,
    server_id bigint NOT NULL,
    authored_text_erased boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_milestone_state CHECK (((state)::text = ANY (ARRAY[('CLOSED'::character varying)::text, ('OPEN'::character varying)::text])))
);

CREATE FUNCTION public.milestone_authored_text_erasure(target github.milestone) RETURNS github.milestone
    LANGUAGE plpgsql IMMUTABLE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    target.creator_id := NULL;
    target.title := 'Erased work';
    target.description := NULL;
    target.html_url := NULL;
    target.authored_text_erased := true;
    RETURN target;
END
$$;

-- A session that waits for a budget, a model or its workspace does so on purpose. A budget wait ends with the month.
-- This gauge runs before a workspace is bound. Apply both filters before taking the minimum.
CREATE FUNCTION public.workspace_runs_practices(p_workspace bigint, p_organization bigint) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM public.workspace WHERE id=p_workspace AND organization_id=p_organization
                   AND status='ACTIVE' AND practices_enabled)
$$;
REVOKE ALL ON FUNCTION public.workspace_runs_practices(bigint,bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.oldest_open_question() RETURNS timestamp with time zone
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT min((n.delivery->>'at')::timestamptz) FROM public.item_news n
    WHERE n.decided_at IS NULL AND n.delivery->>'message' IS NOT NULL
        AND public.workspace_runs_practices(n.workspace_id, public.current_organization())
        AND public.acting_connection(n.workspace_id,n.item_id)=(n.delivery->>'connection')::bigint
        AND n.delivery->>'effect' IN ('TURN','CLARIFY','RECHECK')
        AND NOT EXISTS (SELECT FROM public.session s
            WHERE s.workspace_id=n.workspace_id AND s.address=n.delivery->>'session'
                AND (s.state='CLOSED' OR (s.model_wait IS NOT NULL
                    AND (s.model_wait_until IS NULL OR s.model_wait_until > now()))))
$$;

ALTER FUNCTION public.oldest_open_question() OWNER TO hephaestus_owner;

CREATE FUNCTION public.oldest_review_wake() RETURNS timestamp with time zone
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT least((SELECT min(q.waiting_since) FROM public.review_occasion q
                    WHERE public.workspace_in_current_organization(q.workspace_id)
                      AND q.waiting_since IS NOT NULL),
                 (SELECT min(q.retry_at) FROM public.review_occasion q
                    WHERE public.workspace_in_current_organization(q.workspace_id)
                      AND q.state IN ('RECORDED','WAITING') AND q.item_version IS NOT NULL))
$$;

ALTER FUNCTION public.oldest_review_wake() OWNER TO hephaestus_owner;

CREATE FUNCTION public.own_programs(p_workspace bigint, p_held uuid) RETURNS TABLE(program_id uuid, document jsonb, contact_id bigint, added_at timestamp with time zone)
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.required_organization();
    IF NOT public.may_act_on_workspace(p_workspace) THEN
        RETURN;
    END IF;
    -- The lock is a statement of its own: a read joined to it could answer from a snapshot taken before the wait.
    IF p_held IS NOT NULL THEN
        PERFORM FROM public.plan_program p WHERE p.id = p_held AND p.workspace_id = p_workspace FOR SHARE;
    END IF;
    RETURN QUERY
        SELECT p.id, v.document, contact.account_id, added.created_at
        FROM public.plan_program p
        JOIN public.plan_program_version v
            ON v.program_id = p.id AND v.number = p.published_version AND v.workspace_id = p.workspace_id
        LEFT JOIN public.plan_program_person contact
            ON contact.program_id = p.id AND contact.workspace_id = p.workspace_id AND contact.role = 'CONTACT'
        LEFT JOIN public.plan_program_person added
            ON added.program_id = p.id AND added.workspace_id = p.workspace_id AND added.role = 'AUDIENCE'
           AND added.account_id = public.current_owner_account()
        WHERE p.workspace_id = p_workspace
          AND EXISTS (SELECT FROM public.member_view m
                      WHERE m.workspace_id = p.workspace_id AND m.account_id = public.current_owner_account()
                        AND m.is_current)
          AND (p.audience = 'WORKSPACE'
               OR EXISTS (SELECT FROM public.plan_program_person named
                          WHERE named.program_id = p.id AND named.workspace_id = p.workspace_id
                            AND named.account_id = public.current_owner_account()
                            AND named.role IN ('AUDIENCE', 'CONTACT')));
END
$$;

ALTER FUNCTION public.own_programs(p_workspace bigint, p_held uuid) OWNER TO hephaestus_owner;

CREATE FUNCTION public.person_evaluation_cases(person_account bigint, people jsonb, repositories bigint[], roles jsonb) RETURNS TABLE(workspace_id bigint, id uuid)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT c.workspace_id,c.id FROM public.evaluation_case c
    WHERE public.workspace_in_current_organization(c.workspace_id)
      AND (c.account_id=person_account OR EXISTS (
        SELECT 1 FROM jsonb_to_recordset(c.dependencies->'identities')
            AS k("providerType" text,"serverId" bigint,subject text,"teamId" text)
        JOIN jsonb_to_recordset(people)
            AS i("providerType" text,"serverId" bigint,subject text,"teamId" text)
        ON k."providerType"=i."providerType" AND k."serverId"=i."serverId" AND k.subject=i.subject
        WHERE COALESCE(k."teamId",'')=COALESCE(i."teamId",'') OR (i."providerType"='OUTLINE' AND i."teamId" IS NULL))
    OR EXISTS (SELECT 1 FROM jsonb_array_elements((c.dependencies->'roles') ||
                  COALESCE(c.dependencies->'partWriters','[]'::jsonb)) r
               JOIN jsonb_array_elements(roles) i ON r.value=i.value)
    OR EXISTS (SELECT 1 FROM unnest(repositories) AS r(id)
               WHERE c.dependencies->'repositories' @> jsonb_build_array(r.id))
    OR EXISTS (SELECT 1 FROM public.case_expectation e
               WHERE e.workspace_id=c.workspace_id AND e.case_id=c.id AND e.about_account_id=person_account))
    ORDER BY c.workspace_id,c.id
$$;

ALTER FUNCTION public.person_evaluation_cases(person_account bigint, people jsonb, repositories bigint[], roles jsonb) OWNER TO hephaestus_owner;

CREATE FUNCTION public.person_identity_erased(provider bigint, user_key text, team text) RETURNS boolean
    LANGUAGE sql STABLE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT EXISTS (
        SELECT 1 FROM public.identity_restriction r
        JOIN public.integration_server p ON p.id = r.server_id
        WHERE r.kind = 'ERASED' AND r.server_id = provider AND r.provider_user_key = user_key
          AND (r.provider_team_id = COALESCE(team, '') OR (p.type = 'OUTLINE' AND r.provider_team_id = '')))
$$;

CREATE FUNCTION public.person_programs() RETURNS TABLE(program_id uuid, role text, version integer, workspace_id bigint, created_at timestamp with time zone)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT p.program_id, p.role, NULL::integer, p.workspace_id, p.created_at
    FROM public.plan_program_person p WHERE p.account_id = public.current_owner_account()
    UNION ALL
    SELECT p.id, 'AUTHOR', NULL::integer, p.workspace_id, p.updated_at
    FROM public.plan_program p WHERE p.author_id = public.current_owner_account()
    UNION ALL
    SELECT v.program_id, 'AUTHOR', v.number, v.workspace_id, v.published_at
    FROM public.plan_program_version v WHERE v.author_id = public.current_owner_account()
$$;

ALTER FUNCTION public.person_programs() OWNER TO hephaestus_owner;

CREATE FUNCTION public.person_moments(reader bigint, spaces bigint[]) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT to_jsonb(t) FROM public.agreed_moment t WHERE t.workspace_id=ANY(spaces) AND t.account_id=reader
$$;
REVOKE ALL ON FUNCTION public.person_moments(bigint, bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.moment_due_at(p_workspace bigint, p_moment uuid) RETURNS SETOF timestamptz
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT due_at FROM public.agreed_moment WHERE workspace_id=p_workspace AND id=p_moment
$$;
REVOKE ALL ON FUNCTION public.moment_due_at(bigint, uuid) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.finding_recorded_at(p_workspace bigint, p_version uuid) RETURNS timestamptz
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT recorded_at FROM reviews.finding_version WHERE workspace_id=p_workspace AND id=p_version
$$;
REVOKE ALL ON FUNCTION public.finding_recorded_at(bigint, uuid) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.person_plan_rows(p_table text) RETURNS SETOF jsonb
    LANGUAGE plpgsql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    reader bigint := public.current_owner_account();
    people text[] := ARRAY[reader::text, 'tool:' || reader];
BEGIN
    PERFORM public.required_organization();
    IF reader IS NULL THEN
        RAISE EXCEPTION 'person_plan_rows: no account is bound' USING ERRCODE = 'object_not_in_prerequisite_state';
    END IF;
    CASE p_table
    WHEN 'agreed_moment' THEN
        RETURN QUERY SELECT * FROM public.person_moments(reader,
            ARRAY(SELECT id FROM public.workspace_directory WHERE organization_id=public.current_organization()));
    WHEN 'feedback_delivery' THEN
        -- An answer says nothing about what Hephaestus found after it.
        RETURN QUERY SELECT to_jsonb(t) || jsonb_build_object('found_at', public.finding_recorded_at(t.workspace_id, t.finding_version_id))
            FROM public.feedback_delivery t WHERE public.workspace_in_current_organization(t.workspace_id)
              AND t.person = ANY(people);
    WHEN 'send_intent' THEN
        -- Who only said whether a text was sent is not a person whom the text is about. A removed comment has no place.
        RETURN QUERY SELECT to_jsonb(t) || jsonb_build_object('only_settled', NOT about.person,
                'removed', EXISTS (SELECT FROM public.send_intent gone
                    WHERE gone.workspace_id = t.workspace_id AND gone.item_id = t.item_id AND gone.kind = 'TAKE_BACK'
                      AND gone.state = 'CONFIRMED' AND 'comment:' || t.receipt = ANY(gone.depends_on)))
            FROM public.send_intent t CROSS JOIN LATERAL (
                SELECT t.by_session = 'personal:' || t.workspace_id || '/' || reader
                    OR EXISTS (SELECT FROM unnest(t.covers || t.depends_on) x WHERE public.plan_text_names(x, people))
            ) about(person)
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND (about.person OR t.settled_by = reader);
    WHEN 'item_news' THEN
        RETURN QUERY SELECT to_jsonb(t) FROM public.item_news t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND (t.by_session = 'personal:' || t.workspace_id || '/' || reader
                OR t.news_id = 'ended:personal:' || t.workspace_id || '/' || reader
                OR starts_with(t.what, reader || ' wants quiet ')
                OR split_part(t.news_id, '|', 2) = ANY(people)
                OR EXISTS (SELECT FROM unnest(t.touches) x WHERE public.plan_text_names(x, people)));
    WHEN 'person_quiet' THEN
        RETURN QUERY SELECT to_jsonb(t) || jsonb_build_object('due_at', m.due_at)
            FROM public.person_quiet t CROSS JOIN LATERAL public.moment_due_at(t.workspace_id, t.moment_id) m(due_at)
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND t.account_id = reader;
    WHEN 'send_pass' THEN
        RETURN QUERY SELECT to_jsonb(t) FROM public.send_pass t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND t.sender = 'personal:' || t.workspace_id || '/' || reader;
    WHEN 'session_item_read' THEN
        RETURN QUERY SELECT to_jsonb(t) FROM public.session_item_read t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND t.session = 'personal:' || t.workspace_id || '/' || reader;
    WHEN 'feedback_delivery_ended_session' THEN
        RETURN QUERY SELECT to_jsonb(t) FROM public.feedback_delivery_ended_session t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND t.session = 'personal:' || t.workspace_id || '/' || reader;
    WHEN 'session_person' THEN
        RETURN QUERY SELECT to_jsonb(t) FROM public.session_person t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND (t.subject = ANY(people) OR t.session = 'personal:' || t.workspace_id || '/' || reader);
    ELSE
        RAISE EXCEPTION 'person_plan_rows: unknown table' USING ERRCODE = 'invalid_parameter_value';
    END CASE;
END $$;

ALTER FUNCTION public.person_plan_rows(p_table text) OWNER TO hephaestus_owner;

CREATE FUNCTION public.person_resting_comments(p_writers text[], p_looked text[]) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    -- A comment on the work can rest on the words or the work of people whom it does not tell. The rows that tell the
    -- person are in person_plan_rows. A removal names the comment that it takes back.
    SELECT jsonb_build_object('workspace_id', t.workspace_id, 'item_id', t.item_id, 'intent_key', t.intent_key,
        'state', t.state, 'receipt', t.receipt, 'removal', COALESCE((
            SELECT CASE WHEN bool_or(gone.state = 'CONFIRMED') THEN 'DONE'
                WHEN bool_or(gone.state IN ('SAVED', 'ATTEMPTING')) THEN 'OPEN'
                WHEN bool_or(gone.by_session = 'erasure') THEN 'FAILED' END
            FROM public.send_intent gone
            WHERE gone.workspace_id = t.workspace_id AND gone.item_id = t.item_id AND gone.kind = 'TAKE_BACK'
              AND 'comment:' || t.receipt = ANY(gone.depends_on)), 'NONE'))
    FROM public.send_intent t
    WHERE public.workspace_in_current_organization(t.workspace_id)
      AND t.by_session NOT IN ('author', 'erasure')
      AND (t.writer_keys && p_writers OR t.looked && p_looked
        OR t.writer_account_ids @> ARRAY[public.current_owner_account()])
      AND (public.current_owner_account() IS NULL OR NOT EXISTS (
          SELECT FROM unnest(t.covers || t.depends_on) x
          WHERE public.plan_text_names(x, ARRAY[public.current_owner_account()::text, 'tool:' || public.current_owner_account()])))
$$;

ALTER FUNCTION public.person_resting_comments(p_writers text[], p_looked text[]) OWNER TO hephaestus_owner;

CREATE FUNCTION public.hold_person_resting_comments(p_writers text[], p_looked text[]) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    reader bigint := public.current_owner_account();
BEGIN
    PERFORM public.required_organization();
    PERFORM FROM public.item_news_head h
        WHERE h.item_id IN (SELECT t.item_id FROM public.send_intent t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND t.looked && p_looked)
        ORDER BY h.item_id FOR UPDATE;
    -- The erasure deletes the rows that say which work is theirs. So the comment names the person until its own step.
    UPDATE public.send_intent t SET
            writer_keys = ARRAY(SELECT DISTINCT unnest(t.writer_keys || p_writers)),
            writer_account_ids = CASE WHEN reader IS NULL THEN t.writer_account_ids
                ELSE ARRAY(SELECT DISTINCT unnest(t.writer_account_ids || reader)) END
        WHERE public.workspace_in_current_organization(t.workspace_id)
          AND t.looked && p_looked;
END $$;

ALTER FUNCTION public.hold_person_resting_comments(p_writers text[], p_looked text[]) OWNER TO hephaestus_owner;

CREATE FUNCTION public.erase_person_resting_comments(p_writers text[]) RETURNS bigint
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    reader bigint := public.current_owner_account();
    changed bigint;
BEGIN
    PERFORM public.required_organization();
    PERFORM FROM public.item_news_head h
        WHERE h.item_id IN (SELECT t.item_id FROM public.send_intent t
            WHERE public.workspace_in_current_organization(t.workspace_id)
              AND (t.writer_keys && p_writers OR t.writer_account_ids @> ARRAY[reader]))
        ORDER BY h.item_id FOR UPDATE;
    UPDATE public.send_intent t SET
            writer_keys = ARRAY(SELECT x FROM unnest(t.writer_keys) x WHERE x <> ALL(p_writers)),
            writer_account_ids = array_remove(t.writer_account_ids, reader)
        WHERE public.workspace_in_current_organization(t.workspace_id)
          AND (t.writer_keys && p_writers OR t.writer_account_ids @> ARRAY[reader]);
    GET DIAGNOSTICS changed = ROW_COUNT;
    RETURN changed;
END $$;

ALTER FUNCTION public.erase_person_resting_comments(p_writers text[]) OWNER TO hephaestus_owner;

CREATE TABLE public.review_feedback (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    audience character varying(16) NOT NULL,
    account_id bigint,
    state character varying(16) NOT NULL,
    reason character varying(32),
    changed_at timestamp(6) with time zone DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT ck_review_feedback_account CHECK ((((audience)::text = 'PERSON'::text) = (account_id IS NOT NULL))),
    CONSTRAINT ck_review_feedback_audience CHECK (((audience)::text = ANY ((ARRAY['WORK'::character varying, 'PERSON'::character varying, 'BOARD'::character varying])::text[]))),
    CONSTRAINT ck_review_feedback_reason CHECK ((((state)::text = 'SILENT'::text) = (reason IS NOT NULL))),
    CONSTRAINT ck_review_feedback_reason_code CHECK (((reason)::text ~ '^[A-Z][A-Z_]{0,31}$'::text)),
    CONSTRAINT ck_review_feedback_state CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'FEEDBACK'::character varying, 'SILENT'::character varying])::text[])))
);

CREATE FUNCTION public.person_review_feedback() RETURNS SETOF public.review_feedback
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT f.* FROM public.review_feedback f WHERE f.account_id = public.current_owner_account()
$$;

ALTER FUNCTION public.person_review_feedback() OWNER TO hephaestus_owner;

-- Only the guarded entry points call these functions. They pass the scope that they have checked and
-- locked. Keep the calls in lock order, including when a module has work in more than one phase.
CREATE FUNCTION public.erasure_organizations_lock_workspace(target bigint, subject_id bigint) RETURNS void
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    -- A personal space is purged only by its owner's erasure, which suspends it first.
    PERFORM FROM public.workspace w
    WHERE w.id = subject_id AND w.organization_id=target
      AND ((w.kind = 'TEAM' AND w.status IN ('ACTIVE', 'SUSPENDED')) OR (w.kind = 'PERSONAL' AND w.status = 'SUSPENDED'))
    FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'person_row_sweep: workspace is unavailable for purge'
            USING ERRCODE = 'object_not_in_prerequisite_state';
    END IF;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_organizations_lock_workspace(bigint, bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_plans_programs(spaces bigint[]) RETURNS integer
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    changed integer;
BEGIN
    -- Its versions and its people go with each program.
    DELETE FROM public.plan_program WHERE workspace_id = ANY(spaces);
    GET DIAGNOSTICS changed = ROW_COUNT;
    RETURN changed;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_plans_programs(bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_context_captures(spaces bigint[]) RETURNS integer
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    changed integer;
BEGIN
    -- Its versions go with each work.
    DELETE FROM public.captured_work WHERE workspace_id = ANY(spaces);
    GET DIAGNOSTICS changed = ROW_COUNT;
    RETURN changed;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_context_captures(bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_evaluation_conversations(spaces bigint[]) RETURNS integer
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    changed integer;
BEGIN
    -- A conversation without a saved case goes with no case.
    DELETE FROM public.workflow_conversation WHERE workspace_id = ANY(spaces);
    GET DIAGNOSTICS changed = ROW_COUNT;
    RETURN changed;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_evaluation_conversations(bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_accounts_expire_exports(target bigint, cutoff timestamptz) RETURNS integer
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    changed integer;
    bound timestamptz;
BEGIN
    -- One call expires at most 100 exports, by expiry and key. Account erasure locks the account before its
    -- exports, so a busy account is skipped, and so is an export that another transaction holds: the job commits
    -- each call and calls again, and its next run retries what it skipped (ExportRetentionSweeper). The bound is a
    -- variable, so the ready-expiry index can range on it.
    bound := LEAST(cutoff, statement_timestamp());
    WITH due AS MATERIALIZED (
        SELECT x.id FROM public.account_export x JOIN public.account a ON a.id = x.account_id
        WHERE a.organization_id=target
          AND x.status = 'READY' AND x.expires_at < bound AND a.status IN ('UNCLAIMED', 'ACTIVE', 'BLOCKED')
        ORDER BY x.expires_at, x.id
        LIMIT 100
        FOR UPDATE OF x SKIP LOCKED
        FOR SHARE OF a SKIP LOCKED
    )
    UPDATE public.account_export x SET status = 'EXPIRED', payload = NULL
    FROM due
    WHERE x.id = due.id;
    GET DIAGNOSTICS changed = ROW_COUNT;
    RETURN changed;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_accounts_expire_exports(bigint, timestamptz) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_organizations_workspaces(target bigint) RETURNS bigint[]
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT ARRAY(SELECT id FROM public.workspace WHERE organization_id=target);
$$;
REVOKE ALL ON FUNCTION public.erasure_organizations_workspaces(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_context_expire_captures(spaces bigint[], cutoff timestamptz) RETURNS integer
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    changed integer;
    bound timestamptz;
    emptied bigint[];
BEGIN
    -- One call deletes at most 20 versions, each with its content, and skips what another transaction holds: the job
    -- commits each call and calls again, and its next run retries what it skipped (CapturedWorkExpirySweeper).
    bound := LEAST(cutoff, statement_timestamp());
    WITH due AS MATERIALIZED (
        SELECT v.id FROM public.captured_version v
        WHERE v.workspace_id = ANY(spaces)
          AND v.expires_at <= bound
        ORDER BY v.expires_at, v.id
        LIMIT 20
        FOR UPDATE SKIP LOCKED
    )
    DELETE FROM public.captured_version v USING due WHERE v.id = due.id;
    GET DIAGNOSTICS changed = ROW_COUNT;
    -- A capture locks its work before it adds a version. So once a work is locked here, no version can join it, and
    -- the delete, a statement of its own, sees each version that committed before the lock.
    SELECT array_agg(e.id) INTO emptied FROM (
        SELECT w.id FROM public.captured_work w
        WHERE w.workspace_id = ANY(spaces)
          AND NOT EXISTS (SELECT FROM public.captured_version v WHERE v.work_id = w.id)
        ORDER BY w.id
        LIMIT 100
        FOR UPDATE SKIP LOCKED
    ) e;
    DELETE FROM public.captured_work w
    WHERE w.id = ANY(emptied) AND NOT EXISTS (SELECT FROM public.captured_version v WHERE v.work_id = w.id);
    RETURN changed;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_context_expire_captures(bigint[], timestamptz) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_accounts_lock_pair(target bigint, subject_id bigint, other_id bigint) RETURNS void
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    -- Only an unclaimed account is absorbed, by an account that its verified owner signs in to. Both rows are locked
    -- in id order, as the account service locks them, so a concurrent claim cannot change either status.
    PERFORM FROM public.account a WHERE a.id IN (subject_id, other_id)
      AND a.organization_id=target ORDER BY a.id FOR UPDATE;
    IF NOT EXISTS (SELECT FROM public.account a WHERE a.id = subject_id AND a.organization_id=target AND a.status = 'UNCLAIMED')
       OR NOT EXISTS (SELECT FROM public.account a WHERE a.id = other_id AND a.organization_id=target AND a.status IN ('ACTIVE', 'BLOCKED')) THEN
        RAISE EXCEPTION 'person_row_sweep: only an unclaimed account is absorbed, by an active or blocked account'
            USING ERRCODE = 'object_not_in_prerequisite_state';
    END IF;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_accounts_lock_pair(bigint, bigint, bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_context_transfer_dependencies(subject_id bigint, other_id bigint) RETURNS integer
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    changed integer;
BEGIN
    UPDATE public.artifact_dependency SET account_id = other_id WHERE account_id = subject_id;
    GET DIAGNOSTICS changed = ROW_COUNT;
    RETURN changed;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_context_transfer_dependencies(bigint, bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_mentoring_merge_feedback(subject_id bigint, other_id bigint) RETURNS integer
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    changed integer;
    counted integer;
BEGIN
    -- Where both accounts have a record of one review, the claiming account's record takes the stronger state.
    UPDATE public.review_feedback kept SET state = other.state, reason = other.reason, changed_at = other.changed_at
    FROM public.review_feedback other
    WHERE kept.account_id = other_id AND other.account_id = subject_id
      AND other.review_id = kept.review_id AND other.workspace_id = kept.workspace_id
      AND ((kept.state = 'OPEN' AND other.state <> 'OPEN') OR (kept.state = 'SILENT' AND other.state = 'FEEDBACK'));
    DELETE FROM public.review_feedback other USING public.review_feedback kept
    WHERE other.account_id = subject_id AND kept.account_id = other_id
      AND kept.review_id = other.review_id AND kept.workspace_id = other.workspace_id;
    GET DIAGNOSTICS changed = ROW_COUNT;
    UPDATE public.review_feedback SET account_id = other_id WHERE account_id = subject_id;
    GET DIAGNOSTICS counted = ROW_COUNT;
    changed := changed + counted;
    RETURN changed;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_mentoring_merge_feedback(bigint, bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_plans_merge_programs(subject_id bigint, other_id bigint) RETURNS integer
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    changed integer;
    counted integer;
BEGIN
    -- A program that names both accounts keeps the row of the claiming account.
    DELETE FROM public.plan_program_person p WHERE p.account_id = subject_id
        AND EXISTS (SELECT FROM public.plan_program_person k
                    WHERE k.program_id = p.program_id AND k.role = p.role AND k.account_id = other_id);
    GET DIAGNOSTICS changed = ROW_COUNT;
    UPDATE public.plan_program_person SET account_id = other_id WHERE account_id = subject_id;
    GET DIAGNOSTICS counted = ROW_COUNT;
    changed := changed + counted;
    RETURN changed;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_plans_merge_programs(bigint, bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_mentoring_transfer_messages(subject_id bigint, other_id bigint) RETURNS integer
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    changed integer;
BEGIN
    -- The answers sent to each message follow it. An export and an erasure of the claiming account then find both.
    UPDATE public.personal_message_place SET account_id = other_id WHERE account_id = subject_id;
    GET DIAGNOSTICS changed = ROW_COUNT;
    RETURN changed;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_mentoring_transfer_messages(bigint, bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_plans_merge_goals(subject_id bigint, other_id bigint) RETURNS integer
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    changed integer;
BEGIN
    -- A person has one active goal for an outcome. The one of the claiming account stays active, and no words go.
    UPDATE public.plan_goal p SET state = 'ENDED', revision = p.revision + 1
    FROM public.plan_goal k
    WHERE p.account_id = subject_id AND k.account_id = other_id AND p.outcome_id = k.outcome_id
      AND p.state = 'ACTIVE' AND k.state = 'ACTIVE';
    UPDATE public.plan_goal SET account_id = other_id WHERE account_id = subject_id;
    GET DIAGNOSTICS changed = ROW_COUNT;
    RETURN changed;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_plans_merge_goals(bigint, bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_profile_merge_preferences_and_notes(subject_id bigint, other_id bigint) RETURNS integer
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    changed integer;
    counted integer;
BEGIN
    -- For the same target, what the claiming account says is the newer wish. A row that takes in another one keeps
    -- its id: a later deletion names both, so a backup from before this merge does not bring one back.
    UPDATE public.feedback_preference k SET joined_ids = k.joined_ids || p.id || p.joined_ids
    FROM public.feedback_preference p
    WHERE p.account_id = subject_id AND k.account_id = other_id
      AND p.on_kind IS NOT DISTINCT FROM k.on_kind AND p.on_id IS NOT DISTINCT FROM k.on_id;
    DELETE FROM public.feedback_preference p USING public.feedback_preference k
    WHERE p.account_id = subject_id AND k.account_id = other_id
      AND p.on_kind IS NOT DISTINCT FROM k.on_kind AND p.on_id IS NOT DISTINCT FROM k.on_id;
    GET DIAGNOSTICS changed = ROW_COUNT;
    UPDATE public.feedback_preference SET account_id = other_id WHERE account_id = subject_id;
    GET DIAGNOSTICS counted = ROW_COUNT;
    changed := changed + counted;
    -- Both notes are the same person's words, so neither is lost.
    UPDATE public.own_note k SET text = k.text || E'\n\n' || p.text, revision = k.revision + 1,
        joined_ids = k.joined_ids || p.id || p.joined_ids
    FROM public.own_note p WHERE k.account_id = other_id AND p.account_id = subject_id;
    DELETE FROM public.own_note p WHERE p.account_id = subject_id
        AND EXISTS (SELECT FROM public.own_note k WHERE k.account_id = other_id);
    GET DIAGNOSTICS counted = ROW_COUNT;
    changed := changed + counted;
    UPDATE public.own_note SET account_id = other_id WHERE account_id = subject_id;
    GET DIAGNOSTICS counted = ROW_COUNT;
    changed := changed + counted;
    RETURN changed;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_profile_merge_preferences_and_notes(bigint, bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_accounts_invalidate_exports(subject_id bigint) RETURNS integer
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    changed integer := 0;
BEGIN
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
    RETURN changed;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_accounts_invalidate_exports(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.person_row_sweep(rule text, subject_id bigint, other_id bigint, cutoff timestamp with time zone) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    changed integer;
    admitted boolean;
    target bigint;
    spaces bigint[];
BEGIN
    -- A trigger of an export source names the account itself, also in a cascade without an organization.
    IF rule IS DISTINCT FROM 'EXPORT_SOURCES_CHANGED' THEN
        PERFORM public.required_organization();
    END IF;
    IF rule IN ('WORKSPACE_PURGE', 'ACCOUNT_ABSORB') THEN
        admitted := public.sweep_admitted(rule, subject_id, other_id);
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
        target := public.current_organization();
        PERFORM public.erasure_organizations_lock_workspace(target, subject_id);
        spaces := ARRAY[subject_id];
        changed := public.erasure_plans_programs(spaces);
        changed := changed + public.erasure_context_captures(spaces);
        changed := changed + public.erasure_evaluation_conversations(spaces);
    ELSIF rule = 'EXPIRED_EXPORTS' THEN
        -- cutoff is now: a ready export past its expiry loses its payload. A cutoff in the future counts as now.
        IF cutoff IS NULL THEN
            RAISE EXCEPTION 'person_row_sweep: EXPIRED_EXPORTS needs the cutoff' USING ERRCODE = 'invalid_parameter_value';
        END IF;
        target := public.current_organization();
        changed := public.erasure_accounts_expire_exports(target, cutoff);
    ELSIF rule = 'EXPIRED_CAPTURES' THEN
        -- cutoff is now: a captured version past its expiry goes, and its work with the last one. A cutoff in the future
        -- counts as now.
        IF cutoff IS NULL THEN
            RAISE EXCEPTION 'person_row_sweep: EXPIRED_CAPTURES needs the cutoff' USING ERRCODE = 'invalid_parameter_value';
        END IF;
        target := public.current_organization();
        spaces := public.erasure_organizations_workspaces(target);
        changed := public.erasure_context_expire_captures(spaces, cutoff);
    ELSIF rule = 'ACCOUNT_ABSORB' THEN
        -- subject_id is the absorbed account and other_id the account that claimed it. The Mentor of the claiming account
        -- takes the conversations over in the session store.
        IF subject_id IS NULL OR other_id IS NULL OR subject_id = other_id THEN
            RAISE EXCEPTION 'person_row_sweep: ACCOUNT_ABSORB needs two different accounts'
                USING ERRCODE = 'invalid_parameter_value';
        END IF;
        IF NOT admitted THEN
            RAISE EXCEPTION 'person_row_sweep: lifecycle admission required'
                USING ERRCODE = 'object_not_in_prerequisite_state';
        END IF;
        target := public.current_organization();
        PERFORM public.erasure_accounts_lock_pair(target, subject_id, other_id);
        changed := public.erasure_context_transfer_dependencies(subject_id, other_id);
        changed := changed + public.erasure_mentoring_merge_feedback(subject_id, other_id);
        changed := changed + public.erasure_plans_merge_programs(subject_id, other_id);
        changed := changed + public.erasure_mentoring_transfer_messages(subject_id, other_id);
        changed := changed + public.erasure_plans_merge_goals(subject_id, other_id);
        changed := changed + public.erasure_profile_merge_preferences_and_notes(subject_id, other_id);
    ELSIF rule = 'EXPORT_SOURCES_CHANGED' THEN
        IF pg_catalog.pg_trigger_depth() = 0 THEN
            RAISE EXCEPTION 'person_row_sweep: EXPORT_SOURCES_CHANGED runs only from the triggers of its sources'
                USING ERRCODE = 'insufficient_privilege';
        END IF;
        changed := public.erasure_accounts_invalidate_exports(subject_id);
    ELSE
        RAISE EXCEPTION 'person_row_sweep: unknown rule %', rule USING ERRCODE = 'invalid_parameter_value';
    END IF;
    RETURN changed;
END
$$;

ALTER FUNCTION public.person_row_sweep(rule text, subject_id bigint, other_id bigint, cutoff timestamp with time zone) OWNER TO hephaestus_owner;

CREATE FUNCTION public.plan_text_names(x text, people text[]) RETURNS boolean
    LANGUAGE sql IMMUTABLE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT split_part(x, '|', 2) = ANY(people)
        OR starts_with(x, 'quiet:') AND substr(x, 7) = ANY(people)
        OR starts_with(x, 'person:') AND substr(x, 8) = ANY(people)
$$;

CREATE TABLE public.workflow_version (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    workflow_key character varying(64) NOT NULL,
    version integer NOT NULL,
    digest character varying(64) NOT NULL,
    files jsonb NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    runtime_package jsonb,
    -- The kind of work and its events, as the file says. Absent for a package of a practice.
    review_on jsonb GENERATED ALWAYS AS ((((files ->> 'criteria.json'::text))::jsonb -> 'on'::text)) STORED,
    learning_entry_id bigint,                                  -- the practice of an admin that it was made from
    learning_entry_version_id bigint,                          -- the words of that time
    CONSTRAINT ck_workflow_version_practice CHECK (((learning_entry_id IS NULL) = (learning_entry_version_id IS NULL))),
    CONSTRAINT ck_workflow_version_digest CHECK (((digest)::text ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT ck_workflow_version_files CHECK (((jsonb_typeof(files) = 'object'::text) AND (jsonb_exists(files, 'workflow.ts'::text) OR jsonb_exists(files, 'criteria.json'::text)) AND (NOT jsonb_exists(files, 'workflow.json'::text)) AND (octet_length((files)::text) <= 1589248))),
    CONSTRAINT ck_workflow_version_key CHECK (((workflow_key)::text ~ '^[a-z0-9]+(-[a-z0-9]+)*$'::text)),
    CONSTRAINT ck_workflow_version_number CHECK ((version >= 1)),
    CONSTRAINT ck_workflow_version_review_on CHECK ((jsonb_typeof(review_on) = 'object'::text)),
    CONSTRAINT ck_workflow_version_runtime_package CHECK ((jsonb_typeof(runtime_package) = 'object'::text))
);

CREATE FUNCTION public.privacy_journal_backup_horizon_write_fence() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog'
    AS $$
            BEGIN
                PERFORM pg_advisory_xact_lock(hashtext('hephaestus'), hashtext('privacy-journal-backup-horizon'));
                RETURN NULL;
            END
            $$;

CREATE FUNCTION public.profile_export_changed() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    -- A merge moves a row from one owner to the other, so the exports of both end.
    IF TG_OP <> 'INSERT' THEN
        PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', OLD.account_id, NULL, NULL);
    END IF;
    IF TG_OP = 'INSERT' OR (TG_OP = 'UPDATE' AND NEW.account_id <> OLD.account_id) THEN
        PERFORM public.person_row_sweep('EXPORT_SOURCES_CHANGED', NEW.account_id, NULL, NULL);
    END IF;
    RETURN NULL;
END
$$;

CREATE TABLE github.review (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) CONSTRAINT pull_request_review_id_not_null NOT NULL,
    commit_id character varying(255),
    html_url character varying(255),
    is_dismissed boolean CONSTRAINT pull_request_review_is_dismissed_not_null NOT NULL,
    state character varying(255),
    submitted_at timestamp with time zone,
    author_id bigint,
    pull_request_id bigint,
    body text,
    created_at timestamp(6) with time zone,
    updated_at timestamp(6) with time zone,
    native_id bigint CONSTRAINT pull_request_review_native_id_not_null NOT NULL,
    server_id bigint CONSTRAINT pull_request_review_server_id_not_null NOT NULL,
    authored_text_erased boolean DEFAULT false CONSTRAINT pull_request_review_authored_text_erased_not_null NOT NULL,
    CONSTRAINT ck_review_state CHECK (((state)::text = ANY (ARRAY[('APPROVED'::character varying)::text, ('CHANGES_REQUESTED'::character varying)::text, ('COMMENTED'::character varying)::text, ('DISMISSED'::character varying)::text, ('PENDING'::character varying)::text, ('UNKNOWN'::character varying)::text])))
);

CREATE FUNCTION public.pull_request_review_authored_text_erasure(target github.review) RETURNS github.review
    LANGUAGE plpgsql IMMUTABLE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    target.author_id := NULL;
    target.body := NULL;
    target.authored_text_erased := true;
    RETURN target;
END
$$;

CREATE TABLE github.review_comment (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) CONSTRAINT pull_request_review_comment_id_not_null NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    commit_id character varying(255),
    html_url character varying(255),
    line integer CONSTRAINT pull_request_review_comment_line_not_null NOT NULL,
    original_commit_id character varying(255),
    original_line integer CONSTRAINT pull_request_review_comment_original_line_not_null NOT NULL,
    original_start_line integer,
    path character varying(255),
    start_line integer,
    author_id bigint,
    pull_request_id bigint,
    review_id bigint,
    thread_id bigint CONSTRAINT pull_request_review_comment_thread_id_not_null NOT NULL,
    in_reply_to_id bigint,
    body text,
    diff_hunk text,
    outdated boolean,
    native_id bigint CONSTRAINT pull_request_review_comment_native_id_not_null NOT NULL,
    server_id bigint CONSTRAINT pull_request_review_comment_server_id_not_null NOT NULL,
    side character varying(16),
    start_side character varying(16),
    authored_text_erased boolean DEFAULT false CONSTRAINT pull_request_review_comment_authored_text_erased_not_null NOT NULL,
    CONSTRAINT ck_review_comment_side CHECK (((side)::text = ANY (ARRAY[('LEFT'::character varying)::text, ('RIGHT'::character varying)::text, ('UNKNOWN'::character varying)::text]))),
    CONSTRAINT ck_review_comment_start_side CHECK (((start_side)::text = ANY (ARRAY[('LEFT'::character varying)::text, ('RIGHT'::character varying)::text, ('UNKNOWN'::character varying)::text])))
);

CREATE FUNCTION public.pull_request_review_comment_authored_text_erasure(target github.review_comment) RETURNS github.review_comment
    LANGUAGE plpgsql IMMUTABLE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    target.author_id := NULL;
    target.body := NULL;
    target.authored_text_erased := true;
    RETURN target;
END
$$;

CREATE FUNCTION public.reassign_review_people(claimed bigint, unclaimed bigint) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE moved integer;
BEGIN
    PERFORM public.required_organization();
 IF NOT public.sweep_admitted('ACCOUNT_ABSORB', unclaimed, claimed) THEN
  RAISE EXCEPTION 'reassign_review_people: lifecycle admission required'
   USING ERRCODE='object_not_in_prerequisite_state'; END IF;
    IF NOT public.account_in_current_organization(claimed)
       OR NOT public.account_in_current_organization(unclaimed) THEN
        RAISE EXCEPTION 'Both accounts must belong to this organization' USING ERRCODE = 'insufficient_privilege';
    END IF;
 -- Accounts holds both person locks. Take all parent locks in one order before touching their children.
 PERFORM r.id FROM public.review r
 WHERE (r.requested_by_id=unclaimed AND r.saved_case_id IS NOT NULL)
    OR r.id IN (SELECT review_id FROM public.review_check WHERE about_account_id IN (claimed,unclaimed))
    OR r.id IN (SELECT review_id FROM public.review_target WHERE person_account_id IN (claimed,unclaimed))
 ORDER BY r.id FOR UPDATE;
 -- A decision already made belongs to its original target. Only a pending duplicate loses its place.
 UPDATE public.review_target t SET closed_at=transaction_timestamp(),reason='ACCOUNT_ABSORBED'
 WHERE t.person_account_id=unclaimed AND t.closed_at IS NULL AND EXISTS (
    SELECT FROM public.review_target k
    WHERE k.person_account_id=claimed AND k.workspace_id=t.workspace_id AND k.review_id=t.review_id
      AND k.practice_version_id=t.practice_version_id AND k.item_id=t.item_id
      AND k.role=t.role AND k.thread IS NOT DISTINCT FROM t.thread);
 UPDATE public.review_target SET person_account_id=claimed WHERE person_account_id=unclaimed;
 WITH gone AS (
  DELETE FROM public.review_person p WHERE p.account_id=unclaimed RETURNING p.workspace_id,p.review_id,p.role
 ), kept AS (
  INSERT INTO public.review_person(workspace_id,review_id,account_id,role)
  SELECT workspace_id,review_id,claimed,role FROM gone ON CONFLICT DO NOTHING
 ) SELECT count(*)::integer INTO moved FROM gone;
 RETURN moved;
END $$;

ALTER FUNCTION public.reassign_review_people(claimed bigint, unclaimed bigint) OWNER TO hephaestus_owner;

CREATE FUNCTION public.record_review_feedback(p_workspace bigint, p_review uuid, p_audience character varying, p_account bigint, p_state character varying, p_reason character varying, may_create boolean) RETURNS TABLE(recorded_state character varying, recorded_reason character varying, changed boolean)
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    written integer;
BEGIN
    PERFORM public.required_organization();
    IF NOT public.may_act_on_workspace(p_workspace) THEN
        RETURN;
    END IF;
    IF (p_account IS NOT NULL AND NOT public.account_in_current_organization(p_account))
        OR p_account <> public.current_owner_account() THEN
        RAISE EXCEPTION 'record_review_feedback: another account is bound' USING ERRCODE = 'insufficient_privilege';
    END IF;
    INSERT INTO public.review_feedback AS f (id, workspace_id, review_id, audience, account_id, state, reason)
    SELECT gen_random_uuid(), p_workspace, p_review, p_audience, p_account, p_state, p_reason
    WHERE may_create OR EXISTS (SELECT FROM public.review_feedback x WHERE x.review_id = p_review
        AND x.audience = p_audience AND x.account_id IS NOT DISTINCT FROM p_account)
    ON CONFLICT (review_id, audience, account_id) DO UPDATE
    SET state = excluded.state, reason = excluded.reason, changed_at = clock_timestamp()
    WHERE f.workspace_id = excluded.workspace_id
      AND ((f.state = 'OPEN' AND excluded.state <> 'OPEN')
        OR (f.state = 'SILENT' AND excluded.state = 'FEEDBACK' AND f.audience <> 'BOARD'));
    GET DIAGNOSTICS written = ROW_COUNT;
    -- A statement of its own: under READ COMMITTED it sees the record that the write waited for.
    RETURN QUERY SELECT x.state, x.reason, written > 0 FROM public.review_feedback x
        WHERE x.workspace_id = p_workspace AND x.review_id = p_review AND x.audience = p_audience
          AND x.account_id IS NOT DISTINCT FROM p_account;
END $$;

ALTER FUNCTION public.record_review_feedback(p_workspace bigint, p_review uuid, p_audience character varying, p_account bigint, p_state character varying, p_reason character varying, may_create boolean) OWNER TO hephaestus_owner;

CREATE FUNCTION public.recorded_review_occasions(event_keys uuid[]) RETURNS TABLE(event_id uuid, pinned boolean, pending boolean)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT q.id,q.item_version IS NOT NULL,q.state IN ('RECORDED','WAITING') FROM public.review_occasion q
    WHERE public.workspace_in_current_organization(q.workspace_id)
      AND q.id=ANY(event_keys) AND q.event_id IS NOT NULL
$$;

ALTER FUNCTION public.recorded_review_occasions(event_keys uuid[]) OWNER TO hephaestus_owner;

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
    IF (NEW.audience = 'BOARD' AND NEW.workspace_id IS DISTINCT FROM OLD.workspace_id)
        OR NEW.audience IS DISTINCT FROM OLD.audience
        OR NEW.version_kind IS DISTINCT FROM OLD.version_kind
        OR (OLD.sealed_at IS NOT NULL AND NEW.sealed_at IS DISTINCT FROM OLD.sealed_at) THEN
        RAISE EXCEPTION 'a review keeps its audience, its kind of version and its first seal' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE FUNCTION public.repository_sync_problem(kind text, problems jsonb) RETURNS text
    LANGUAGE sql IMMUTABLE STRICT
    AS $$
    SELECT CASE WHEN kind = 'GITHUB' AND problems -> 'PROVIDER_SUSPENDED' IS NOT NULL THEN 'PROVIDER_SUSPENDED'
                WHEN kind IN ('GITHUB', 'GITLAB') AND problems -> 'CREDENTIAL_REFUSED' IS NOT NULL
                    THEN 'CREDENTIAL_REVOKED' END
$$;

CREATE FUNCTION public.reserve_workspace_slug() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'INSERT' OR NEW.slug IS DISTINCT FROM OLD.slug THEN
        INSERT INTO public.workspace_slug_reservation(organization_id, slug) VALUES (NEW.organization_id, NEW.slug);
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

CREATE FUNCTION public.review_people(ws bigint, review_key uuid) RETURNS TABLE(account_id bigint, role character varying)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT p.account_id,p.role FROM public.review_person p
    WHERE p.workspace_id=ws AND p.review_id=review_key
      AND public.may_act_on_workspace(ws)
$$;

ALTER FUNCTION public.review_people(ws bigint, review_key uuid) OWNER TO hephaestus_owner;

CREATE FUNCTION public.review_requester_skips_erased_user() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF NEW.requested_by_id IS NOT NULL AND public.scm_user_erased(NEW.requested_by_id) THEN
        NEW.requested_by_id := NULL;
    END IF;
    RETURN NEW;
END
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

CREATE FUNCTION public.roster_skips_erased_user() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM public.provider_user u WHERE u.id = NEW.user_id
               AND public.person_identity_erased(u.server_id, u.provider_user_key, u.provider_team_id)) THEN
        RETURN NULL;
    END IF;
    RETURN NEW;
END
$$;

CREATE TABLE public.connection (
    repository_selection_generation bigint NOT NULL DEFAULT 0,
    app_id uuid,
    CONSTRAINT ck_slack_app CHECK (kind <> 'SLACK' OR state <> 'ACTIVE' OR app_id IS NOT NULL),
    CONSTRAINT uk_connection_team UNIQUE (workspace_id, id, provider_team_id),
    server_id bigint,
    CONSTRAINT uk_connection_source UNIQUE (workspace_id, id, server_id),
    CONSTRAINT uk_connection_server UNIQUE (workspace_id, id, kind, server_id),
    people_can_join boolean DEFAULT false NOT NULL,
    sets_roles boolean DEFAULT false NOT NULL,
    link_required boolean DEFAULT false NOT NULL,
    -- The config keeps what one integration needs. Export and erasure look for the account of a token.
    token_account_id text GENERATED ALWAYS AS (config->>'accountId') STORED,
    CONSTRAINT ck_connection_token_account CHECK (token_account_id = root_native_id::text),
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    kind character varying(48) NOT NULL,
    credentials_associated_data character varying(128) NOT NULL,
    display_name character varying(256),
    state character varying(32) NOT NULL,
    config jsonb DEFAULT '{}'::jsonb NOT NULL,
    credentials_encrypted bytea,
    credentials_alg character varying(64),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    credentials_key_version integer,
    credentials_reencryption_failed_at timestamp(6) with time zone,
    problems_revision bigint DEFAULT 0 NOT NULL,
    credentials_generation bigint DEFAULT 0 NOT NULL,
    provider_resource_cleanup_requested_at timestamp with time zone,
    lifecycle_generation bigint DEFAULT 0 NOT NULL,
    provider_resource_cleanup_recorded_for_generation bigint,
    origin character varying(512),
    server_url character varying(512),
    github_app_id bigint,
    github_installation_id bigint,
    gitlab_group_id bigint,
    provider_team_id character varying(128),
    activated_at timestamp(6) with time zone,
    authorization_generation bigint DEFAULT 1 NOT NULL,
    erase_after timestamp(6) with time zone,
    problems jsonb DEFAULT '{}'::jsonb NOT NULL,
    token_digest character varying(64),
    repository_access_generation bigint DEFAULT 1 NOT NULL,
    repository_access_changed_at timestamp with time zone DEFAULT clock_timestamp(),
    credentials_renewal_sent_at timestamp with time zone,
    webhook_check_tries integer,
    webhook_check_next_at timestamp with time zone,
    webhook_check_generation bigint,
    webhook_check_projects bigint[],
    root_native_id bigint,
    root_type character varying(10),
    root_path text,
    root_management_url text,
    paused_at timestamp(6) with time zone,
    paused_by bigint,
    CONSTRAINT ck_connection_paused CHECK (((paused_at IS NULL) OR ((state)::text = 'ACTIVE'::text)) AND ((paused_by IS NULL) OR (paused_at IS NOT NULL))),
    CONSTRAINT ck_connection_authorization_generation CHECK ((authorization_generation > 0)),
    CONSTRAINT ck_connection_config_shape CHECK (((config IS NULL) OR (jsonb_typeof(config) = 'object'::text))),
    CONSTRAINT ck_connection_credentials_key_version CHECK (((credentials_key_version IS NULL) OR (credentials_key_version > 0))),
    CONSTRAINT ck_connection_encrypted_requires_key_version CHECK (((credentials_encrypted IS NULL) OR (credentials_key_version IS NOT NULL))),
    CONSTRAINT ck_connection_kind CHECK ((((kind)::text COLLATE "C") ~ '^[A-Z][A-Z0-9_]{0,15}$'::text)),
    CONSTRAINT ck_connection_origin CHECK (
CASE
    WHEN kind='FIGMA' THEN origin IS NOT DISTINCT FROM 'https://www.figma.com'
    WHEN ((kind)::text = 'SLACK'::text) THEN (NOT ((origin)::text IS DISTINCT FROM 'https://slack.com'::text))
    ELSE (((origin IS NULL) = (server_url IS NULL)) AND (((kind)::text <> 'OUTLINE'::text) OR ((state)::text <> 'ACTIVE'::text) OR (origin IS NOT NULL)))
END),
    CONSTRAINT ck_connection_problems CHECK (((jsonb_typeof(problems) = 'object'::text) AND ((problems - ARRAY['PROVIDER_SUSPENDED'::text, 'PROVIDER_REFUSED'::text, 'CREDENTIAL_REFUSED'::text, 'CREDENTIAL_SHARED'::text, 'CREDENTIAL_EXPIRING'::text, 'WEBHOOK_UNAVAILABLE'::text, 'WEBHOOK_AT_OTHER_ADDRESS'::text, 'WEBHOOK_CONNECTION_ERROR'::text, 'WEBHOOK_HTTP_ERROR'::text]) = '{}'::jsonb) AND (NOT jsonb_path_exists(problems, 'strict $.*?(@."revision".type() != "number" || (@."revision".type() == "number") is unknown)'::jsonpath, '{}'::jsonb, true)))),
    CONSTRAINT ck_connection_provider_ids CHECK ((((github_app_id IS NULL) OR (((kind)::text = 'GITHUB'::text) AND (github_app_id > 0))) AND ((github_installation_id IS NULL) OR (((kind)::text = 'GITHUB'::text) AND (github_installation_id > 0))) AND
CASE
    WHEN ((kind)::text = 'GITLAB'::text) THEN COALESCE((gitlab_group_id > 0), false)
    ELSE (gitlab_group_id IS NULL)
END AND
CASE
    WHEN (provider_team_id IS NULL) THEN (((kind)::text <> ALL ((ARRAY['SLACK'::character varying, 'OUTLINE'::character varying])::text[])) OR ((state)::text <> 'ACTIVE'::text))
    ELSE (((kind)::text <> ALL ((ARRAY['GITHUB'::character varying, 'GITLAB'::character varying])::text[])) AND (btrim((provider_team_id)::text) <> ''::text))
END)),
    CONSTRAINT ck_connection_root CHECK (((num_nonnulls(root_native_id, root_type, root_path, root_management_url) = 0) OR ((num_nonnulls(root_native_id, root_type, root_path) = 3) AND (root_native_id > 0) AND ((root_type)::text = ANY ((ARRAY['ORG'::character varying, 'USER'::character varying])::text[])) AND (btrim(root_path) <> ''::text)))),
    CONSTRAINT ck_connection_server_url CHECK (
CASE
    WHEN ((kind)::text = ANY ((ARRAY['GITHUB'::character varying, 'GITLAB'::character varying])::text[])) THEN ((server_url IS NOT NULL) AND (btrim((server_url)::text) <> ''::text))
    WHEN ((kind)::text = ANY ((ARRAY['SLACK'::character varying, 'FIGMA'::character varying])::text[])) THEN (server_url IS NULL)
    ELSE ((server_url IS NULL) OR (btrim((server_url)::text) <> ''::text))
END),
    CONSTRAINT ck_connection_settings CHECK (((NOT jsonb_exists_any(config, ARRAY['serverUrl'::text, 'installationId'::text, 'appId'::text, 'gitlabGroupId'::text, 'teamId'::text, 'gitlabWebhookId'::text, 'projectHooks'::text, 'webhookOwnershipHash'::text, 'webhookOwnershipMarker'::text, 'webhookSubscriptionId'::text, 'webhookRoute'::text, 'type'::text])) AND COALESCE(
CASE
    WHEN ((kind)::text = 'GITHUB'::text) THEN ((config ->> 'mode'::text) = ANY (ARRAY['GITHUB_APP'::text, 'GITHUB_PAT'::text]))
    ELSE ((config ->> 'mode'::text) = (kind)::text)
END, false))),
    CONSTRAINT ck_connection_state CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISCONNECTED'::character varying])::text[])))
);

COMMENT ON COLUMN public.connection.credentials_associated_data IS 'Input of the encryption of credentials_encrypted (associated data, RFC 5116). Never change it: the credential becomes unreadable. It names nothing, and only the encryption reads it.';

CREATE FUNCTION public.scm_credential_is_active(p_connection_id bigint, p_generation bigint) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT EXISTS (SELECT FROM public.connection c
        JOIN public.workspace_directory w ON w.id=c.workspace_id AND w.organization_id=public.current_organization()
        WHERE c.id=p_connection_id AND c.credentials_generation=p_generation AND c.state='ACTIVE')
$$;
REVOKE ALL ON FUNCTION public.scm_credential_is_active(bigint,bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.scm_credential_is_active(bigint,bigint) TO hephaestus_app;

COMMENT ON FUNCTION public.scm_credential_is_active(p_connection_id bigint, p_generation bigint) IS 'Connections owns it. The Git pauses and account questions ask it if the credential of a stored row is still the one of an active connection.';

CREATE FUNCTION public.scm_user_erased(target_id bigint) RETURNS boolean
    LANGUAGE sql STABLE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT EXISTS (SELECT 1 FROM public.provider_user u WHERE u.id = target_id
                   AND public.person_identity_erased(u.server_id, u.provider_user_key, u.provider_team_id))
$$;

CREATE FUNCTION public.settled_review_occasions(ws bigint, work_id bigint, event_keys uuid[]) RETURNS bigint
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT count(*) FROM public.review_occasion q
    WHERE public.may_act_on_workspace(ws)
      AND q.workspace_id=ws AND q.item_id=work_id
        AND q.event_id=ANY(event_keys) AND q.state IN ('STARTED','WITHHELD','EXPIRED')
$$;

ALTER FUNCTION public.settled_review_occasions(ws bigint, work_id bigint, event_keys uuid[]) OWNER TO hephaestus_owner;

CREATE FUNCTION public.slack_connection_advances_authorization() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    UPDATE public.connection SET authorization_generation = authorization_generation + 1 WHERE id = NEW.id;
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

CREATE TABLE public.session (
    address text NOT NULL,
    workspace_id bigint NOT NULL,
    account_id bigint,
    state text DEFAULT 'OPEN'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    model_wait uuid,
    model_wait_until timestamp with time zone,
    copies_gone_from timestamp with time zone,
    copies_gone_to timestamp with time zone,
    copies_gone_items text[],
    CONSTRAINT ck_session_address CHECK (
CASE
    WHEN (account_id IS NULL) THEN ((address ~ '^shared:[1-9][0-9]{0,18}$'::text) OR (address ~ (('^shared:'::text || (workspace_id)::text) || '/[^[:space:]]{1,180}$'::text)))
    ELSE (address = ((('personal:'::text || (workspace_id)::text) || '/'::text) || (account_id)::text))
END),
    CONSTRAINT ck_session_copies_gone CHECK (
CASE
    WHEN (copies_gone_from IS NULL) THEN ((copies_gone_to IS NULL) AND (copies_gone_items IS NULL))
    ELSE ((copies_gone_to IS NOT NULL) AND (copies_gone_from <= copies_gone_to) AND ((copies_gone_items IS NULL) OR (cardinality(copies_gone_items) > 0)))
END),
    CONSTRAINT ck_session_state CHECK ((state = ANY (ARRAY['OPEN'::text, 'CLOSED'::text])))
);

-- A new session takes the key of its workspace. Hold the lock until the purge commits.
CREATE FUNCTION public.lock_workspace_for_purge(p_workspace bigint) RETURNS boolean
    LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    PERFORM FROM public.workspace WHERE id=p_workspace AND organization_id=public.current_organization() FOR UPDATE;
    RETURN FOUND;
END $$;
REVOKE ALL ON FUNCTION public.lock_workspace_for_purge(bigint) FROM PUBLIC, hephaestus_app;

-- Only the erasure of a personal space below may call this as the owner.
CREATE FUNCTION public.remove_workspace_audit(p_workspace bigint) RETURNS void
    LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    PERFORM set_config('hephaestus.erased_audit', 'workspace:' || p_workspace, true);
    DELETE FROM public.config_audit_event WHERE workspace_id=p_workspace;
    PERFORM set_config('hephaestus.erased_audit', '', true);
END $$;
REVOKE ALL ON FUNCTION public.remove_workspace_audit(bigint) FROM PUBLIC, hephaestus_app;

-- The erasure of a person ends their personal space, and its trail with it: the space had one member, so the trail is
-- that person's alone. The erasure suspends the space first. Every other workspace keeps its trail for the retention window.
CREATE FUNCTION public.erase_personal_space_audit(p_workspace bigint) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    PERFORM public.required_organization();
    PERFORM FROM public.workspace WHERE id=p_workspace AND public.may_act_on_workspace(p_workspace)
        AND kind='PERSONAL' AND status='SUSPENDED' FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Only a suspended personal space loses its audit trail' USING ERRCODE='55000';
    END IF;
    PERFORM public.remove_workspace_audit(p_workspace);
END $$;
REVOKE ALL ON FUNCTION public.erase_personal_space_audit(bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.erase_personal_space_audit(bigint) TO hephaestus_app;

CREATE FUNCTION public.take_sessions(rule text, subject_id bigint, other_id bigint) RETURNS SETOF public.session
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.required_organization();
    IF rule IS NULL OR rule NOT IN ('WORKSPACE_PURGE', 'ACCOUNT_ABSORB') OR subject_id IS NULL
        OR (rule = 'ACCOUNT_ABSORB') <> (other_id IS NOT NULL) THEN
        RAISE EXCEPTION 'take_sessions: unknown request' USING ERRCODE = 'invalid_parameter_value';
    END IF;
    IF NOT public.sweep_admitted(rule, subject_id, other_id) THEN
        RAISE EXCEPTION 'take_sessions: lifecycle admission required'
            USING ERRCODE = 'object_not_in_prerequisite_state';
    END IF;
    IF rule = 'WORKSPACE_PURGE' THEN
        IF NOT public.lock_workspace_for_purge(subject_id) THEN RETURN; END IF;
        RETURN QUERY DELETE FROM public.session s WHERE s.workspace_id = subject_id RETURNING s.*;
        RETURN;
    END IF;
    IF NOT public.account_in_current_organization(subject_id)
       OR NOT public.account_in_current_organization(other_id) THEN
        RAISE EXCEPTION 'Both accounts must belong to this organization' USING ERRCODE = 'insufficient_privilege';
    END IF;
    -- The Mentor that stays gets a row before its store takes the words in, so an erasure reaches it.
    -- What the other session must still end moves with its words. The lock comes first: a mark that an open transaction
    -- writes would otherwise be read without it and then deleted.
    INSERT INTO public.session AS stays (address, workspace_id, account_id, state, created_at, copies_gone_from, copies_gone_to,
        copies_gone_items)
    SELECT 'personal:' || s.workspace_id::text || '/' || other_id::text, s.workspace_id, other_id, s.state, s.created_at,
        s.copies_gone_from, s.copies_gone_to, s.copies_gone_items
    FROM public.session s WHERE s.account_id = subject_id ORDER BY s.address FOR UPDATE OF s
    ON CONFLICT (address) DO UPDATE SET
        copies_gone_from = LEAST(stays.copies_gone_from, excluded.copies_gone_from),
        copies_gone_to = GREATEST(stays.copies_gone_to, excluded.copies_gone_to),
        copies_gone_items = CASE WHEN stays.copies_gone_from IS NULL THEN excluded.copies_gone_items
            WHEN excluded.copies_gone_from IS NULL THEN stays.copies_gone_items
            WHEN stays.copies_gone_items IS NULL OR excluded.copies_gone_items IS NULL THEN NULL
            ELSE ARRAY(SELECT DISTINCT unnest(stays.copies_gone_items || excluded.copies_gone_items) ORDER BY 1) END;
    RETURN QUERY DELETE FROM public.session s WHERE s.account_id = subject_id RETURNING s.*;
END $$;

ALTER FUNCTION public.take_sessions(rule text, subject_id bigint, other_id bigint) OWNER TO hephaestus_owner;

CREATE FUNCTION public.unfinished_review_occasions(workspace_ids bigint[], lapse interval, enabled boolean) RETURNS TABLE(id uuid, state character varying, due_at timestamp with time zone)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT q.id, coalesce(q.reason,q.state), least(
        CASE WHEN q.state IN ('RECORDED','WAITING') THEN q.recorded_at + lapse END,
        CASE WHEN q.waiting_since IS NOT NULL OR (enabled AND q.item_version IS NOT NULL)
             THEN greatest(q.retry_at,q.claim_until) END)
    FROM public.review_occasion q
    WHERE q.workspace_id IN (SELECT asked.id FROM unnest(workspace_ids) AS asked(id)
                             WHERE public.may_act_on_workspace(asked.id))
      AND (q.state IN ('RECORDED','WAITING') OR q.retry_at IS NOT NULL)
$$;

ALTER FUNCTION public.unfinished_review_occasions(workspace_ids bigint[], lapse interval, enabled boolean) OWNER TO hephaestus_owner;

CREATE FUNCTION public.provider_user_keeps_erasure_tombstone() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF public.person_identity_erased(NEW.server_id, NEW.provider_user_key, NEW.provider_team_id) THEN
            NEW.login := 'erased:' || NEW.id;
            NEW.name := NULL;
            NEW.email := NULL;
            NEW.avatar_url := '';
            NEW.html_url := '';
        END IF;
        RETURN NEW;
    END IF;
    IF NOT (public.person_identity_erased(NEW.server_id, NEW.provider_user_key, NEW.provider_team_id)
            OR public.person_identity_erased(OLD.server_id, OLD.provider_user_key, OLD.provider_team_id)) THEN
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

-- Whether Hephaestus may speak, at each level, and how often a level was turned off. A level without a row keeps its
-- default. The levels of the connection are null without a connection.
-- An inactive connection still has settings. A missing connection has no defaults.
CREATE FUNCTION public.connection_in_workspace(p_workspace bigint, p_connection bigint) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM public.connection WHERE workspace_id=p_workspace AND id=p_connection)
$$;
REVOKE ALL ON FUNCTION public.connection_in_workspace(bigint,bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.connection_in_workspace(bigint,bigint) TO hephaestus_app;

CREATE FUNCTION public.mentoring_switches(p_workspace bigint, p_connection bigint) RETURNS TABLE(
        organization_on boolean, workspace_shared boolean, workspace_private boolean, connection_shared boolean,
        connection_private boolean, shared_off_count bigint, private_off_count bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
DECLARE
    has_connection boolean;
BEGIN
    PERFORM public.required_organization();
    IF NOT public.may_act_on_workspace(p_workspace) THEN RETURN; END IF;
    has_connection := public.connection_in_workspace(p_workspace, p_connection);
    RETURN QUERY SELECT coalesce(o.enabled, true), coalesce(s.shared_enabled, true), coalesce(s.private_enabled, true),
            CASE WHEN has_connection THEN coalesce(k.shared_enabled, false) END,
            CASE WHEN has_connection THEN coalesce(k.private_enabled, true) END,
            coalesce(o.off_count, 0) + coalesce(s.shared_off_count, 0) + coalesce(k.shared_off_count, 0),
            coalesce(o.off_count, 0) + coalesce(s.private_off_count, 0) + coalesce(k.private_off_count, 0)
        FROM public.workspace_directory w
        LEFT JOIN public.mentoring_organization o ON o.organization_id = w.organization_id
        LEFT JOIN public.mentoring_settings s ON s.workspace_id = w.id
        LEFT JOIN public.mentoring_connection k ON k.workspace_id = w.id AND k.connection_id = p_connection AND has_connection
        WHERE w.id = p_workspace;
END $$;

ALTER FUNCTION public.mentoring_switches(p_workspace bigint, p_connection bigint) OWNER TO hephaestus_owner;

CREATE FUNCTION public.workspace_review_scope(p_workspace bigint) RETURNS TABLE(repositories character varying, people character varying)
    LANGUAGE plpgsql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.required_organization();
    IF NOT public.may_act_on_workspace(p_workspace) THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT s.review_scope_repositories, s.review_scope_people FROM public.review_settings s
        WHERE s.workspace_id = p_workspace;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'workspace_review_scope: workspace % has no review settings', p_workspace
            USING ERRCODE = 'no_data_found';
    END IF;
END $$;

ALTER FUNCTION public.workspace_review_scope(p_workspace bigint) OWNER TO hephaestus_owner;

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
            'review', 'reviews', 'user', 'runs', 'work', 'practice-groups', 'assets',
            'static', 'cdn', 'traefik', 'grafana', 'prometheus', 'nats', 'postgres', 'registry',
            'agents', 'config-audit', 'connections', 'contributors', 'internal', 'llm', 'practice-catalog',
            'sync', 'team', 'user-view', 'notifications', 'providers'
        );
$_$;

CREATE FUNCTION public.moment_is_due(p_workspace bigint, p_moment uuid, p_now timestamptz) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM public.agreed_moment
                   WHERE workspace_id=p_workspace AND id=p_moment AND due_at <= p_now)
$$;
REVOKE ALL ON FUNCTION public.moment_is_due(bigint,uuid,timestamptz) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.workspaces_with_quiet_over(p_now timestamp with time zone) RETURNS SETOF bigint
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT DISTINCT q.workspace_id FROM public.person_quiet q
    WHERE public.workspace_in_current_organization(q.workspace_id)
      AND public.moment_is_due(q.workspace_id, q.moment_id, p_now)
$$;

ALTER FUNCTION public.workspaces_with_quiet_over(p_now timestamp with time zone) OWNER TO hephaestus_owner;

CREATE TABLE github.connected_repository (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) CONSTRAINT repository_to_monitor_id_not_null NOT NULL,
    labels_synced_at timestamp with time zone,
    milestones_synced_at timestamp with time zone,
    name_with_owner character varying(255),
    repository_synced_at timestamp with time zone,
    workspace_id bigint CONSTRAINT repository_to_monitor_workspace_id_not_null NOT NULL,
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
    native_id bigint CONSTRAINT repository_to_monitor_native_id_not_null NOT NULL,
    historical_backfill_sync_error character varying(2048),
    recent_sync_error character varying(2048),
    generated_paths text[] DEFAULT '{}'::text[] NOT NULL,
    unavailable_retry_at timestamp(6) with time zone,
    unavailable_since timestamp(6) with time zone,
    backfill_repair_provider_count integer,
    repository_visibility_confirmed_at timestamp(6) with time zone,
    issue_recent_cursor character varying(255),
    issue_recent_window_start timestamp(6) with time zone,
    pull_request_recent_cursor character varying(255),
    pull_request_recent_window_start timestamp(6) with time zone,
    readers_synced_at timestamp(6) with time zone,
    visibility_class character varying(16) DEFAULT 'UNPROVEN'::character varying CONSTRAINT repository_to_monitor_visibility_class_not_null NOT NULL,
    proof_reason character varying(32) DEFAULT 'AWAITING_READERS'::character varying CONSTRAINT repository_to_monitor_proof_reason_not_null NOT NULL,
    proof_state character varying(16) DEFAULT 'PENDING'::character varying CONSTRAINT repository_to_monitor_proof_state_not_null NOT NULL,
    proof_generation bigint DEFAULT 0 CONSTRAINT repository_to_monitor_proof_generation_not_null NOT NULL,
    public_observation_at timestamp with time zone,
    proof_generation_at timestamp with time zone DEFAULT clock_timestamp() CONSTRAINT repository_to_monitor_proof_generation_at_not_null NOT NULL,
    proof_changed_at timestamp(6) with time zone DEFAULT now() CONSTRAINT repository_to_monitor_proof_changed_at_not_null NOT NULL,
    proof_connection_id bigint,
    proof_access_generation bigint,
    connection_id bigint CONSTRAINT repository_to_monitor_connection_id_not_null NOT NULL,
    server_id bigint CONSTRAINT repository_to_monitor_server_id_not_null NOT NULL,
    CONSTRAINT ck_connected_repository_generated_paths CHECK (array_position(generated_paths, NULL) IS NULL),
    CONSTRAINT ck_connected_repository_native_id CHECK ((native_id > 0)),
    CONSTRAINT ck_connected_repository_proof_key CHECK ((((proof_connection_id IS NULL) = (proof_access_generation IS NULL)) AND ((proof_connection_id IS NOT NULL) OR (((visibility_class)::text = 'UNPROVEN'::text) AND (public_observation_at IS NULL))))),
    CONSTRAINT ck_connected_repository_proof_owner CHECK ((proof_connection_id = connection_id)),
    CONSTRAINT ck_connected_repository_proof_reason CHECK (((proof_reason)::text = ANY ((ARRAY['AWAITING_READERS'::character varying, 'PUBLIC_ON_PROVIDER'::character varying, 'READERS_LISTED'::character varying, 'RATE_LIMITED'::character varying, 'LISTING_INCOMPLETE'::character varying, 'RESOURCE_UNAVAILABLE'::character varying, 'READERS_NOT_LISTABLE'::character varying, 'CREDENTIAL_REVOKED'::character varying, 'PROVIDER_SUSPENDED'::character varying, 'OPEN_TO_TEAM'::character varying])::text[]))),
    CONSTRAINT ck_connected_repository_proof_state CHECK (((proof_state)::text = ANY (ARRAY[('PROVEN'::character varying)::text, ('PENDING'::character varying)::text, ('FAILED'::character varying)::text]))),
    CONSTRAINT ck_connected_repository_readers_proof CHECK ((((((((((((((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'AWAITING_READERS'::text)) OR (((visibility_class)::text = 'WORKSPACE'::text) AND ((proof_state)::text = 'PROVEN'::text) AND ((proof_reason)::text = 'PUBLIC_ON_PROVIDER'::text))) OR (((visibility_class)::text = 'RESTRICTED'::text) AND ((proof_state)::text = 'PROVEN'::text) AND ((proof_reason)::text = 'READERS_LISTED'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'RATE_LIMITED'::text))) OR (((visibility_class)::text = 'RESTRICTED'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'RATE_LIMITED'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'LISTING_INCOMPLETE'::text))) OR (((visibility_class)::text = 'RESTRICTED'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'LISTING_INCOMPLETE'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'FAILED'::text) AND ((proof_reason)::text = 'RESOURCE_UNAVAILABLE'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'FAILED'::text) AND ((proof_reason)::text = 'READERS_NOT_LISTABLE'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'FAILED'::text) AND ((proof_reason)::text = 'CREDENTIAL_REVOKED'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'FAILED'::text) AND ((proof_reason)::text = 'PROVIDER_SUSPENDED'::text)))),
    CONSTRAINT ck_connected_repository_visibility_class CHECK (((visibility_class)::text = ANY ((ARRAY['WORKSPACE'::character varying, 'RESTRICTED'::character varying, 'UNPROVEN'::character varying, 'PROVIDER_TEAM'::character varying])::text[])))
);

CREATE TABLE github.deleted_item (
    repository_id bigint NOT NULL,
    kind character varying(16) NOT NULL,
    native_id bigint NOT NULL,
    CONSTRAINT ck_deleted_item_kind CHECK (((kind)::text = ANY ((ARRAY['ISSUE'::character varying, 'COMMENT'::character varying, 'REVIEW_COMMENT'::character varying])::text[])))
);

CREATE TABLE github.issue (
    node_id text,
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    closed_at timestamp with time zone,
    comments_count integer,
    html_url character varying(255),
    is_locked boolean DEFAULT false NOT NULL,
    number integer NOT NULL,
    state character varying(255),
    title character varying(1024),
    author_id bigint,
    milestone_id bigint,
    repository_id bigint NOT NULL,
    last_sync_at timestamp with time zone,
    state_reason character varying(32),
    body text,
    sub_issues_total integer,
    sub_issues_completed integer,
    issue_type_id bigint,
    native_id bigint,
    server_id bigint NOT NULL,
    deleted_at timestamp with time zone,
    discussions_observed_at timestamp(6) with time zone,
    discussion_read_whole boolean,
    authored_text_erased boolean DEFAULT false NOT NULL,
    closed_by_id bigint,
    CONSTRAINT ck_issue_state CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'CLOSED'::character varying, 'MERGED'::character varying])::text[]))),
    CONSTRAINT ck_issue_state_reason CHECK (((state_reason)::text = ANY (ARRAY[('COMPLETED'::character varying)::text, ('DUPLICATE'::character varying)::text, ('NOT_PLANNED'::character varying)::text, ('REOPENED'::character varying)::text, ('UNKNOWN'::character varying)::text])))
);

CREATE TABLE github.issue_assignee (
    issue_id bigint NOT NULL,
    user_id bigint NOT NULL
);

CREATE TABLE github.issue_label (
    issue_id bigint NOT NULL,
    label_id bigint NOT NULL
);

CREATE TABLE github.issue_type (
    id bigint NOT NULL,
    name character varying(128) NOT NULL,
    description text,
    color character varying(20) NOT NULL,
    is_enabled boolean NOT NULL,
    organization_id bigint NOT NULL,
    last_sync_at timestamp with time zone,
    native_id character varying(128) NOT NULL,
    CONSTRAINT ck_issue_type_color CHECK (((color)::text = ANY (ARRAY[('BLUE'::character varying)::text, ('GRAY'::character varying)::text, ('GREEN'::character varying)::text, ('ORANGE'::character varying)::text, ('PINK'::character varying)::text, ('PURPLE'::character varying)::text, ('RED'::character varying)::text, ('YELLOW'::character varying)::text])))
);

ALTER TABLE github.issue_type ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME github.issue_type_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE github.repository (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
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
    visibility character varying(255),
    organization_id bigint,
    last_sync_at timestamp with time zone,
    native_id bigint NOT NULL,
    server_id bigint NOT NULL,
    metadata_observed_at timestamp with time zone,
    readers_listed_at timestamp(6) with time zone,
    readers_generation bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_repository_visibility CHECK (((visibility)::text = ANY (ARRAY[('INTERNAL'::character varying)::text, ('PRIVATE'::character varying)::text, ('PUBLIC'::character varying)::text, ('UNKNOWN'::character varying)::text])))
);

CREATE TABLE github.pull_request (
    node_id text,
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    server_id bigint NOT NULL,
    repository_id bigint NOT NULL,
    number integer NOT NULL,
    native_id bigint,
    title character varying(1024),
    body text,
    html_url character varying(255),
    state character varying(255),
    is_locked boolean DEFAULT false NOT NULL,
    author_id bigint,
    closed_by_id bigint,
    merged_by_id bigint,
    milestone_id bigint,
    comments_count integer,
    draft boolean,
    merged boolean,
    merge_commit_sha character varying(40),
    head_ref_name character varying(255),
    head_sha character varying(40),
    base_ref_name character varying(255),
    base_sha character varying(40),
    additions integer DEFAULT 0 NOT NULL,
    deletions integer DEFAULT 0 NOT NULL,
    changed_files integer DEFAULT 0 NOT NULL,
    commits integer DEFAULT 0 NOT NULL,
    merge_state_status character varying(255),
    mergeable boolean,
    review_decision character varying(255),
    checks_sha character varying(40),
    checks_state character varying(16),
    checks_observed_at timestamp with time zone,
    rollup_sha character varying(40),
    rollup_complete boolean,
    rollup_observed_at timestamp with time zone,
    rollup_awaiting_approval boolean,
    reviewers_observed_at timestamp with time zone,
    reviews_read_whole_at timestamp with time zone,
    discussions_observed_at timestamp with time zone,
    discussion_read_whole boolean,
    commits_read_head character varying(40),
    commits_unlisted_head character varying(40),
    authored_text_erased boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    closed_at timestamp with time zone,
    merged_at timestamp with time zone,
    read_whole_at timestamp with time zone,
    last_sync_at timestamp with time zone,
    deleted_at timestamp with time zone,
    CONSTRAINT ck_pull_request_rollup CHECK (num_nonnulls(rollup_sha, rollup_complete, rollup_observed_at, rollup_awaiting_approval) = ANY (ARRAY[0, 4])),
    CONSTRAINT ck_pull_request_rollup_complete CHECK (NOT (rollup_complete AND rollup_awaiting_approval)),
    CONSTRAINT ck_pull_request_checks_state CHECK (((checks_state)::text = ANY ((ARRAY['CANCELLED'::character varying, 'FAILURE'::character varying, 'NONE'::character varying, 'NO_PIPELINE'::character varying, 'PENDING'::character varying, 'SKIPPED'::character varying, 'SUCCESS'::character varying])::text[]))),
    CONSTRAINT ck_pull_request_merge_state_status CHECK (((merge_state_status)::text = ANY ((ARRAY['BEHIND'::character varying, 'BLOCKED'::character varying, 'CLEAN'::character varying, 'DIRTY'::character varying, 'HAS_HOOKS'::character varying, 'UNKNOWN'::character varying, 'UNSTABLE'::character varying])::text[]))),
    CONSTRAINT ck_pull_request_review_decision CHECK (((review_decision)::text = ANY ((ARRAY['APPROVED'::character varying, 'CHANGES_REQUESTED'::character varying, 'REVIEW_REQUIRED'::character varying])::text[]))),
    CONSTRAINT ck_pull_request_state CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'CLOSED'::character varying, 'MERGED'::character varying])::text[])))
);

-- pull_request.rollup_sha: The commit that the rows of github.status_check_rollup_context are about. Can differ from checks_sha and from head_sha.
-- pull_request.rollup_complete: Whether the read listed every check that GitHub knew of, and each one has ended.
-- pull_request.rollup_awaiting_approval: Whether a check suite waits for a maintainer to approve its workflows.

CREATE TABLE github.status_check_rollup_context (
    pull_request_id bigint NOT NULL,
    "position" integer NOT NULL,
    kind character varying(16) NOT NULL,
    node_id character varying(256) NOT NULL,
    name character varying(200),
    status character varying(40),
    conclusion character varying(40),
    app_id bigint,
    app_name character varying(200),
    details_url character varying(200),
    started_at timestamp with time zone,
    completed_at timestamp with time zone,
    context character varying(200),
    state character varying(40),
    target_url character varying(200),
    created_at timestamp with time zone,
    CONSTRAINT ck_status_check_rollup_context_kind CHECK (
        CASE kind
            WHEN 'CheckRun' THEN name IS NOT NULL AND status IS NOT NULL
                AND num_nonnulls(context, state, target_url, created_at) = 0
            WHEN 'StatusContext' THEN context IS NOT NULL AND state IS NOT NULL
                AND num_nonnulls(name, status, conclusion, app_id, app_name, details_url, started_at, completed_at) = 0
            ELSE false
        END),
    CONSTRAINT ck_status_check_rollup_context_node_id CHECK (btrim(node_id) <> ''),
    CONSTRAINT ck_status_check_rollup_context_position CHECK ("position" >= 0)
);

-- status_check_rollup_context: The checks of one commit of a pull request, in the order of GitHub: one row per CheckRun or StatusContext. github.pull_request.rollup_sha names the commit.

CREATE TABLE github.requested_reviewer (
    pull_request_id bigint CONSTRAINT pull_request_requested_reviewers_pull_request_id_not_null NOT NULL,
    user_id bigint CONSTRAINT pull_request_requested_reviewers_user_id_not_null NOT NULL,
    requested_at timestamp(6) with time zone,
    requested_by_id bigint
);

CREATE TABLE github.requested_team (
    pull_request_id bigint CONSTRAINT pull_request_requested_team_pull_request_id_not_null NOT NULL,
    team_id bigint CONSTRAINT pull_request_requested_team_team_id_not_null NOT NULL,
    requested_at timestamp(6) with time zone,
    requested_by_id bigint
);

CREATE TABLE github.pull_request_assignee (
    pull_request_id bigint NOT NULL,
    user_id bigint NOT NULL
);

CREATE TABLE github.label (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    color character varying(255),
    description character varying(255),
    name character varying(255),
    repository_id bigint,
    last_sync_at timestamp with time zone,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    native_id bigint,
    server_id bigint NOT NULL
);

CREATE TABLE github.organization (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    created_at timestamp(6) with time zone,
    updated_at timestamp(6) with time zone,
    avatar_url character varying(255),
    native_id bigint NOT NULL,
    html_url character varying(255),
    login character varying(255) NOT NULL,
    name character varying(255),
    last_sync_at timestamp with time zone,
    server_id bigint NOT NULL
);

CREATE TABLE github.organization_member (
    organization_id bigint CONSTRAINT organization_membership_organization_id_not_null NOT NULL,
    user_id bigint CONSTRAINT organization_membership_user_id_not_null NOT NULL,
    role character varying(32),
    CONSTRAINT ck_organization_member_role CHECK (((role)::text = ANY (ARRAY[('ADMIN'::character varying)::text, ('MEMBER'::character varying)::text])))
);

CREATE TABLE github.pull_request_commit (
    commit_id bigint CONSTRAINT commit_pull_request_commit_id_not_null NOT NULL,
    pull_request_id bigint CONSTRAINT commit_pull_request_pull_request_id_not_null NOT NULL
);

CREATE TABLE github.pull_request_label (
    pull_request_id bigint NOT NULL,
    label_id bigint NOT NULL
);

CREATE TABLE github.repository_access (
    id bigint CONSTRAINT resource_reader_id_not_null NOT NULL,
    server_id bigint CONSTRAINT resource_reader_server_id_not_null NOT NULL,
    reader_native_id bigint CONSTRAINT resource_reader_reader_native_id_not_null NOT NULL,
    connected_repository_id bigint CONSTRAINT resource_reader_repository_to_monitor_id_not_null NOT NULL,
    workspace_id bigint CONSTRAINT resource_reader_workspace_id_not_null NOT NULL
);

CREATE TABLE github.repository_collaborator (
    repository_id bigint NOT NULL,
    user_id bigint NOT NULL,
    permission text NOT NULL
);

-- The server key is unique per organization and tool. Reject a second spelling before it can own identities.
-- An OIDC issuer is an exact identifier, including the path and final slash.
CREATE FUNCTION public.canonical_server_address(address text) RETURNS boolean
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
    AS $$
    SELECT address COLLATE "C" ~ '^https?://([a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*\.?|\[(0|[1-9a-f][0-9a-f]{0,3})(:(0|[1-9a-f][0-9a-f]{0,3})){7}\])(:[1-9][0-9]{0,4})?(/[^?#[:space:][:cntrl:]"<>\[\]\\^{}|`]*)?$'
        AND address COLLATE "C" !~ '%(?![0-9a-fA-F]{2})'
        AND coalesce(substring(split_part(address, '/', 3) FROM ':([0-9]{1,5})$')::integer, 0) <= 65535
        AND address !~ '/$'
        AND address !~ '^https://[^/]+:443(/|$)'
        AND address !~ '^http://[^/]+:80(/|$)'
$$;

CREATE TABLE public.integration_server (
    CONSTRAINT ck_integration_server_address CHECK (type = 'OIDC' OR public.canonical_server_address(server_url)),
    CONSTRAINT uk_integration_server_organization UNIQUE (organization_id,id),
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    workspace_id bigint,
    id bigint CONSTRAINT git_provider_id_not_null NOT NULL,
    type character varying(10) CONSTRAINT git_provider_type_not_null NOT NULL,
    server_url character varying(512) CONSTRAINT git_provider_server_url_not_null NOT NULL,
    created_at timestamp with time zone DEFAULT now() CONSTRAINT git_provider_created_at_not_null NOT NULL,
    outline_origin character varying(512),
    CONSTRAINT ck_identity_provider_type CHECK (((type)::text = ANY (ARRAY[('FIGMA'::character varying)::text, ('GITHUB'::character varying)::text, ('GITLAB'::character varying)::text, ('OIDC'::character varying)::text, ('OUTLINE'::character varying)::text, ('SLACK'::character varying)::text]))),
    CONSTRAINT ck_outline_identity_origin CHECK ((((type)::text <> 'OUTLINE'::text) OR (outline_origin IS NOT NULL)))
);

CREATE VIEW public.active_connection WITH (security_invoker='true') AS
 SELECT c.workspace_id,
    p.id AS server_id,
    c.id AS connection_id,
    c.kind,
    c.app_id,
    c.provider_team_id,
    c.lifecycle_generation,
    c.credentials_generation,
    c.repository_access_generation,
    c.repository_access_changed_at,
    public.repository_sync_problem((c.kind)::text, c.problems) AS sync_problem
   FROM (public.connection c
     JOIN public.integration_server p ON (p.id = c.server_id AND p.type = c.kind))
  WHERE ((c.state)::text = 'ACTIVE'::text);

COMMENT ON VIEW public.active_connection IS 'Active connections visible to the caller. Compare generations to check access. The access time orders events that carry no generation. Only a repository sync refusal code is public to callers.';
GRANT SELECT ON TABLE public.active_connection TO hephaestus_app;

CREATE VIEW github.repository_proof WITH (security_invoker='true') AS
 SELECT m.id AS monitor_id,
    m.workspace_id,
    source.connection_id,
    source.repository_access_generation AS access_generation,
    k.is_current,
        CASE
            WHEN k.is_current THEN m.repository_visibility_confirmed_at
            ELSE NULL::timestamp with time zone
        END AS repository_visibility_confirmed_at,
        CASE
            WHEN k.is_current THEN m.public_observation_at
            ELSE NULL::timestamp with time zone
        END AS public_observation_at,
    shown.visibility_class,
    shown.proof_state,
    shown.proof_reason,
    m.readers_synced_at,
        CASE
            WHEN (((shown.visibility_class)::text = (m.visibility_class)::text) AND ((shown.proof_state)::text = (m.proof_state)::text)) THEN m.proof_changed_at
            ELSE GREATEST(m.proof_changed_at, source.repository_access_changed_at)
        END AS proof_changed_at
   FROM ((((github.connected_repository m
     LEFT JOIN public.active_connection source ON (((source.workspace_id = m.workspace_id) AND (source.connection_id = m.connection_id) AND (source.server_id = m.server_id))))
     CROSS JOIN LATERAL ( SELECT COALESCE(((source.connection_id = m.proof_connection_id) AND (source.repository_access_generation = m.proof_access_generation) AND (source.sync_problem IS NULL)), false) AS is_current) k)
     CROSS JOIN LATERAL ( SELECT (k.is_current OR ((source.sync_problem IS NULL) AND (m.unavailable_since IS NULL) AND ((m.visibility_class)::text = 'UNPROVEN'::text) AND ((m.proof_reason)::text <> ALL ((ARRAY['CREDENTIAL_REVOKED'::character varying, 'PROVIDER_SUSPENDED'::character varying])::text[])))) AS as_stored) s)
     CROSS JOIN LATERAL ( SELECT
                CASE
                    WHEN k.is_current THEN m.visibility_class
                    ELSE 'UNPROVEN'::character varying
                END AS visibility_class,
                CASE
                    WHEN s.as_stored THEN m.proof_state
                    WHEN ((source.sync_problem IS NOT NULL) OR (m.unavailable_since IS NOT NULL)) THEN 'FAILED'::character varying
                    ELSE 'PENDING'::character varying
                END AS proof_state,
                CASE
                    WHEN s.as_stored THEN m.proof_reason
                    WHEN (source.sync_problem IS NOT NULL) THEN (source.sync_problem)::character varying
                    WHEN (m.unavailable_since IS NOT NULL) THEN 'RESOURCE_UNAVAILABLE'::character varying
                    ELSE 'AWAITING_READERS'::character varying
                END AS proof_reason) shown);

COMMENT ON VIEW github.repository_proof IS 'The proof of who can see each monitored repository, as it counts now. A proof counts only for the connection and the number of the access that it was made with, and while no problem stops the sync. Work owns it. Read a proof here and never from the columns of repository_to_monitor.';

ALTER TABLE github.repository_access ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME github.resource_reader_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE github.review_thread (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) CONSTRAINT pull_request_review_thread_id_not_null NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    state character varying(20),
    pull_request_id bigint CONSTRAINT pull_request_review_thread_pull_request_id_not_null NOT NULL,
    root_comment_id bigint,
    node_id character varying(128),
    path text,
    line integer,
    start_line integer,
    side character varying(16),
    start_side character varying(16),
    outdated boolean,
    resolved_by_id bigint,
    native_id bigint CONSTRAINT pull_request_review_thread_native_id_not_null NOT NULL,
    server_id bigint CONSTRAINT pull_request_review_thread_server_id_not_null NOT NULL,
    commit_sha character varying(64),
    resolved_at timestamp(6) with time zone,
    resolution_changed_at timestamp(6) with time zone,
    CONSTRAINT ck_review_thread_side CHECK (((side)::text = ANY (ARRAY[('LEFT'::character varying)::text, ('RIGHT'::character varying)::text, ('UNKNOWN'::character varying)::text]))),
    CONSTRAINT ck_review_thread_start_side CHECK (((start_side)::text = ANY (ARRAY[('LEFT'::character varying)::text, ('RIGHT'::character varying)::text, ('UNKNOWN'::character varying)::text]))),
    CONSTRAINT ck_review_thread_state CHECK (((state)::text = ANY (ARRAY[('RESOLVED'::character varying)::text, ('UNRESOLVED'::character varying)::text])))
);

CREATE TABLE github.team (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    name character varying(255),
    created_at timestamp(6) with time zone,
    description text,
    html_url character varying(512),
    last_sync_at timestamp with time zone,
    parent_id bigint,
    privacy character varying(32),
    updated_at timestamp(6) with time zone,
    native_id bigint NOT NULL,
    server_id bigint NOT NULL,
    slug character varying(512),
    organization_id bigint,
    organization_missing_since timestamp(6) with time zone,
    CONSTRAINT ck_team_organization_or_missing_since CHECK (((organization_id IS NULL) = (organization_missing_since IS NOT NULL))),
    CONSTRAINT ck_team_privacy CHECK (((privacy)::text = ANY (ARRAY[('SECRET'::character varying)::text, ('VISIBLE'::character varying)::text])))
);

CREATE TABLE github.team_member (
    role character varying(32),
    user_id bigint CONSTRAINT team_membership_user_id_not_null NOT NULL,
    team_id bigint CONSTRAINT team_membership_team_id_not_null NOT NULL,
    CONSTRAINT ck_team_member_role CHECK (((role)::text = ANY (ARRAY[('MAINTAINER'::character varying)::text, ('MEMBER'::character varying)::text])))
);

CREATE TABLE github.team_repository (
    permission text CONSTRAINT team_repository_permission_permission_not_null NOT NULL,
    repository_id bigint CONSTRAINT team_repository_permission_repository_id_not_null NOT NULL,
    team_id bigint CONSTRAINT team_repository_permission_team_id_not_null NOT NULL
);

CREATE TABLE github.webhook_redelivery_position (
    id bigint CONSTRAINT github_webhook_redelivery_position_id_not_null NOT NULL,
    read_from timestamp(6) with time zone CONSTRAINT github_webhook_redelivery_position_read_from_not_null NOT NULL
);

CREATE TABLE github.workspace_organization (
    organization_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL
);

CREATE TABLE github.workspace_team (
    workspace_id bigint CONSTRAINT workspace_team_settings_workspace_id_not_null NOT NULL,
    team_id bigint CONSTRAINT workspace_team_settings_team_id_not_null NOT NULL,
    hidden boolean CONSTRAINT workspace_team_settings_hidden_not_null NOT NULL
);

CREATE TABLE gitlab.approval (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    merge_request_id bigint NOT NULL,
    user_id bigint NOT NULL,
    approved_at timestamp with time zone,
    withdrawn_at timestamp with time zone
);

CREATE TABLE gitlab.connected_project (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) CONSTRAINT repository_to_monitor_id_not_null NOT NULL,
    labels_synced_at timestamp with time zone,
    milestones_synced_at timestamp with time zone,
    path_with_namespace character varying(512),
    repository_synced_at timestamp with time zone,
    workspace_id bigint CONSTRAINT repository_to_monitor_workspace_id_not_null NOT NULL,
    backfill_last_run_at timestamp(6) with time zone,
    collaborators_synced_at timestamp(6) with time zone,
    issue_sync_cursor character varying(255),
    merge_request_sync_cursor character varying(255),
    issue_backfill_high_water_mark integer,
    issue_backfill_checkpoint integer,
    merge_request_backfill_high_water_mark integer,
    merge_request_backfill_checkpoint integer,
    issues_synced_at timestamp with time zone,
    merge_requests_synced_at timestamp with time zone,
    native_id bigint CONSTRAINT repository_to_monitor_native_id_not_null NOT NULL,
    historical_backfill_sync_error character varying(2048),
    recent_sync_error character varying(2048),
    generated_paths text[] DEFAULT '{}'::text[] NOT NULL,
    unavailable_retry_at timestamp(6) with time zone,
    unavailable_since timestamp(6) with time zone,
    backfill_repair_provider_count integer,
    repository_visibility_confirmed_at timestamp(6) with time zone,
    issue_recent_cursor character varying(255),
    issue_recent_window_start timestamp(6) with time zone,
    merge_request_recent_cursor character varying(255),
    merge_request_recent_window_start timestamp(6) with time zone,
    readers_synced_at timestamp(6) with time zone,
    visibility_class character varying(16) DEFAULT 'UNPROVEN'::character varying CONSTRAINT repository_to_monitor_visibility_class_not_null NOT NULL,
    proof_reason character varying(32) DEFAULT 'AWAITING_READERS'::character varying CONSTRAINT repository_to_monitor_proof_reason_not_null NOT NULL,
    proof_state character varying(16) DEFAULT 'PENDING'::character varying CONSTRAINT repository_to_monitor_proof_state_not_null NOT NULL,
    proof_generation bigint DEFAULT 0 CONSTRAINT repository_to_monitor_proof_generation_not_null NOT NULL,
    public_observation_at timestamp with time zone,
    proof_generation_at timestamp with time zone DEFAULT clock_timestamp() CONSTRAINT repository_to_monitor_proof_generation_at_not_null NOT NULL,
    proof_changed_at timestamp(6) with time zone DEFAULT now() CONSTRAINT repository_to_monitor_proof_changed_at_not_null NOT NULL,
    proof_connection_id bigint,
    proof_access_generation bigint,
    connection_id bigint CONSTRAINT repository_to_monitor_connection_id_not_null NOT NULL,
    server_id bigint CONSTRAINT repository_to_monitor_server_id_not_null NOT NULL,
    CONSTRAINT ck_connected_project_generated_paths CHECK (array_position(generated_paths, NULL) IS NULL),
    CONSTRAINT ck_connected_project_native_id CHECK ((native_id > 0)),
    CONSTRAINT ck_connected_project_proof_key CHECK ((((proof_connection_id IS NULL) = (proof_access_generation IS NULL)) AND ((proof_connection_id IS NOT NULL) OR (((visibility_class)::text = 'UNPROVEN'::text) AND (public_observation_at IS NULL))))),
    CONSTRAINT ck_connected_project_proof_owner CHECK ((proof_connection_id = connection_id)),
    CONSTRAINT ck_connected_project_proof_reason CHECK (((proof_reason)::text = ANY ((ARRAY['AWAITING_READERS'::character varying, 'PUBLIC_ON_PROVIDER'::character varying, 'READERS_LISTED'::character varying, 'RATE_LIMITED'::character varying, 'LISTING_INCOMPLETE'::character varying, 'RESOURCE_UNAVAILABLE'::character varying, 'READERS_NOT_LISTABLE'::character varying, 'CREDENTIAL_REVOKED'::character varying, 'PROVIDER_SUSPENDED'::character varying, 'OPEN_TO_TEAM'::character varying])::text[]))),
    CONSTRAINT ck_connected_project_proof_state CHECK (((proof_state)::text = ANY (ARRAY[('PROVEN'::character varying)::text, ('PENDING'::character varying)::text, ('FAILED'::character varying)::text]))),
    CONSTRAINT ck_connected_project_readers_proof CHECK ((((((((((((((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'AWAITING_READERS'::text)) OR (((visibility_class)::text = 'WORKSPACE'::text) AND ((proof_state)::text = 'PROVEN'::text) AND ((proof_reason)::text = 'PUBLIC_ON_PROVIDER'::text))) OR (((visibility_class)::text = 'RESTRICTED'::text) AND ((proof_state)::text = 'PROVEN'::text) AND ((proof_reason)::text = 'READERS_LISTED'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'RATE_LIMITED'::text))) OR (((visibility_class)::text = 'RESTRICTED'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'RATE_LIMITED'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'LISTING_INCOMPLETE'::text))) OR (((visibility_class)::text = 'RESTRICTED'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'LISTING_INCOMPLETE'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'FAILED'::text) AND ((proof_reason)::text = 'RESOURCE_UNAVAILABLE'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'FAILED'::text) AND ((proof_reason)::text = 'READERS_NOT_LISTABLE'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'FAILED'::text) AND ((proof_reason)::text = 'CREDENTIAL_REVOKED'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'FAILED'::text) AND ((proof_reason)::text = 'PROVIDER_SUSPENDED'::text)))),
    CONSTRAINT ck_connected_project_visibility_class CHECK (((visibility_class)::text = ANY ((ARRAY['WORKSPACE'::character varying, 'RESTRICTED'::character varying, 'UNPROVEN'::character varying, 'PROVIDER_TEAM'::character varying])::text[])))
);

CREATE TABLE gitlab.deleted_item (
    project_id bigint NOT NULL,
    kind character varying(16) NOT NULL,
    native_id bigint NOT NULL,
    CONSTRAINT ck_deleted_item_kind CHECK (((kind)::text = ANY ((ARRAY['ISSUE'::character varying, 'MERGE_REQUEST'::character varying, 'NOTE'::character varying])::text[])))
);

CREATE TABLE gitlab.discussion (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    server_id bigint NOT NULL,
    native_id character varying(128),
    merge_request_id bigint,
    issue_id bigint,
    resolved boolean,
    resolved_by_id bigint,
    resolved_at timestamp with time zone,
    resolution_changed_at timestamp with time zone,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    CONSTRAINT ck_discussion_work CHECK ((num_nonnulls(merge_request_id, issue_id) = 1))
);

CREATE TABLE gitlab."group" (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    CONSTRAINT uq_group_connection UNIQUE (connection_id, workspace_id, id),
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    server_id bigint NOT NULL,
    native_id bigint NOT NULL,
    parent_group_id bigint,
    full_path character varying(512) NOT NULL,
    name character varying(255),
    description text,
    web_url text,
    avatar_url character varying(255),
    visibility character varying(16),
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    last_sync_at timestamp with time zone
);

CREATE TABLE gitlab.group_member (
    group_id bigint NOT NULL,
    user_id bigint NOT NULL,
    origin character varying(16) NOT NULL,
    access_level character varying(32),
    from_group_native_id bigint,
    expires_at timestamp with time zone,
    CONSTRAINT ck_group_member_origin CHECK (((origin)::text = ANY ((ARRAY['DIRECT'::character varying, 'INHERITED'::character varying, 'INVITED'::character varying, 'UNKNOWN'::character varying])::text[])))
);

CREATE TABLE gitlab.issue (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    server_id bigint NOT NULL,
    native_id bigint NOT NULL,
    project_id bigint NOT NULL,
    iid integer NOT NULL,
    type character varying(128),
    title character varying(1024),
    description text,
    web_url text,
    state character varying(16),
    state_observed_at timestamp with time zone,
    closed_as_duplicate boolean DEFAULT false NOT NULL,
    confidential boolean DEFAULT false NOT NULL,
    author_id bigint,
    closed_by_id bigint,
    milestone_id bigint,
    user_notes_count integer,
    child_items_total integer,
    child_items_closed integer,
    discussions_read_whole boolean,
    discussions_unstored_notes character varying(16),
    discussions_observed_at timestamp with time zone,
    authored_text_erased boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    closed_at timestamp with time zone,
    read_whole_at timestamp with time zone,
    last_sync_at timestamp with time zone,
    deleted_at timestamp with time zone,
    CONSTRAINT ck_issue_discussions_unstored_notes CHECK (((discussions_unstored_notes)::text = ANY ((ARRAY['NONE'::character varying, 'INTERNAL'::character varying, 'REFUSED'::character varying])::text[]))),
    CONSTRAINT ck_issue_state CHECK (((state)::text = ANY ((ARRAY['opened'::character varying, 'closed'::character varying, 'locked'::character varying])::text[])))
);

CREATE TABLE gitlab.issue_assignee (
    issue_id bigint NOT NULL,
    user_id bigint NOT NULL
);

CREATE TABLE gitlab.issue_label (
    issue_id bigint NOT NULL,
    label_id bigint NOT NULL
);

CREATE TABLE gitlab.project (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    server_id bigint NOT NULL,
    native_id bigint NOT NULL,
    group_id bigint,
    path_with_namespace character varying(512) NOT NULL,
    name character varying(255),
    description text,
    web_url text,
    default_branch character varying(255),
    visibility character varying(16),
    archived boolean NOT NULL,
    issues_access character varying(16),
    merge_requests_access character varying(16),
    repository_access character varying(16),
    feature_access_read_at timestamp with time zone,
    metadata_observed_at timestamp with time zone,
    readers_listed_at timestamp with time zone,
    readers_generation bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    last_sync_at timestamp with time zone,
    CONSTRAINT ck_project_issues_access CHECK (((issues_access)::text = ANY ((ARRAY['DISABLED'::character varying, 'ENABLED'::character varying, 'PRIVATE'::character varying])::text[]))),
    CONSTRAINT ck_project_merge_requests_access CHECK (((merge_requests_access)::text = ANY ((ARRAY['DISABLED'::character varying, 'ENABLED'::character varying, 'PRIVATE'::character varying])::text[]))),
    CONSTRAINT ck_project_repository_access CHECK (((repository_access)::text = ANY ((ARRAY['DISABLED'::character varying, 'ENABLED'::character varying, 'PRIVATE'::character varying])::text[]))),
    CONSTRAINT ck_project_visibility CHECK (((visibility)::text = ANY ((ARRAY['PUBLIC'::character varying, 'INTERNAL'::character varying, 'PRIVATE'::character varying, 'UNKNOWN'::character varying])::text[])))
);

CREATE TABLE gitlab.merge_request (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    server_id bigint NOT NULL,
    native_id bigint NOT NULL,
    project_id bigint NOT NULL,
    iid integer NOT NULL,
    title character varying(1024),
    description text,
    web_url text,
    state character varying(16),
    state_observed_at timestamp with time zone,
    draft boolean,
    approved boolean,
    detailed_merge_status character varying(48),
    changes_requested boolean DEFAULT false NOT NULL,
    source_branch character varying(255),
    target_branch character varying(255),
    head_sha character varying(64),
    base_sha character varying(64),
    start_sha character varying(64),
    merge_commit_sha character varying(64),
    author_id bigint,
    merge_user_id bigint,
    closed_by_id bigint,
    milestone_id bigint,
    additions integer,
    deletions integer,
    changed_files integer,
    commits integer,
    user_notes_count integer,
    head_pipeline_sha character varying(64),
    head_pipeline_status character varying(32),
    head_pipeline_path character varying(512),
    head_pipeline_complete boolean,
    tests_total integer,
    tests_passed integer,
    tests_failed integer,
    tests_skipped integer,
    tests_errors integer,
    tests_partial boolean,
    head_pipeline_observed_at timestamp with time zone,
    reviewers_observed_at timestamp with time zone,
    reviews_read_whole boolean DEFAULT false NOT NULL,
    discussions_observed_at timestamp with time zone,
    discussions_read_whole boolean,
    discussions_unstored_notes character varying(16),
    commits_read_head character varying(64),
    commits_unlisted_head character varying(64),
    closing_issues_listed integer,
    closing_issues_read_for character varying(64),
    authored_text_erased boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    merged_at timestamp with time zone,
    closed_at timestamp with time zone,
    read_whole_at timestamp with time zone,
    last_sync_at timestamp with time zone,
    deleted_at timestamp with time zone,
    CONSTRAINT ck_merge_request_discussions_unstored_notes CHECK (((discussions_unstored_notes)::text = ANY ((ARRAY['NONE'::character varying, 'INTERNAL'::character varying, 'REFUSED'::character varying])::text[]))),
    CONSTRAINT ck_merge_request_head_pipeline CHECK ((head_pipeline_path IS NULL) = (head_pipeline_complete IS NULL) AND (head_pipeline_path IS NULL OR num_nonnulls(head_pipeline_sha, head_pipeline_status) = 2)),
    CONSTRAINT ck_merge_request_tests CHECK (num_nonnulls(tests_total, tests_passed, tests_failed, tests_skipped, tests_errors, tests_partial) = ANY (ARRAY[0, 6]) AND (tests_total IS NULL OR head_pipeline_path IS NOT NULL)),
    CONSTRAINT ck_merge_request_state CHECK (((state)::text = ANY ((ARRAY['opened'::character varying, 'closed'::character varying, 'locked'::character varying, 'merged'::character varying])::text[])))
);

-- merge_request.head_pipeline_path: The pipeline of head_pipeline_sha whose jobs are in gitlab.pipeline_job. Null when Hephaestus could not read the jobs.
-- merge_request.head_pipeline_complete: Whether the read listed every job of the pipeline.
-- merge_request.tests_total: The counts of the test report of the pipeline. Null when Hephaestus has no report.

CREATE TABLE gitlab.pipeline_job (
    merge_request_id bigint NOT NULL,
    "position" integer NOT NULL,
    native_id bigint NOT NULL,
    name text NOT NULL,
    stage text,
    status character varying(255) NOT NULL,
    started_at timestamp with time zone,
    finished_at timestamp with time zone,
    CONSTRAINT ck_pipeline_job_position CHECK ("position" >= 0)
);

-- pipeline_job: The jobs of the pipeline in gitlab.merge_request.head_pipeline_path, in the order of GitLab.

CREATE TABLE gitlab.pipeline_test_suite (
    merge_request_id bigint NOT NULL,
    "position" integer NOT NULL,
    name text NOT NULL,
    total integer NOT NULL,
    passed integer NOT NULL,
    failed integer NOT NULL,
    skipped integer NOT NULL,
    errors integer NOT NULL,
    CONSTRAINT ck_pipeline_test_suite_position CHECK ("position" >= 0)
);

-- pipeline_test_suite: The suites of the test report whose counts are in gitlab.merge_request.tests_total and its next columns.

CREATE TABLE gitlab.note (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    server_id bigint NOT NULL,
    native_id bigint NOT NULL,
    merge_request_id bigint,
    issue_id bigint,
    discussion_id bigint,
    author_id bigint,
    body text,
    web_url text,
    commit_sha character varying(64),
    old_path text,
    new_path text,
    old_line integer,
    new_line integer,
    start_old_line integer,
    start_new_line integer,
    authored_text_erased boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    CONSTRAINT ck_note_work CHECK ((num_nonnulls(merge_request_id, issue_id) = 1))
);

-- note.start_new_line: The first line of a note on more than one line. new_line is the last one. start_old_line is the same for a removed line.

CREATE TABLE gitlab.reviewer (
    merge_request_id bigint NOT NULL,
    user_id bigint NOT NULL,
    state character varying(32),
    state_changed_at timestamp with time zone,
    requested_at timestamp with time zone,
    requested_by_id bigint,
    CONSTRAINT ck_reviewer_state CHECK (((state)::text = ANY ((ARRAY['APPROVED'::character varying, 'REQUESTED_CHANGES'::character varying, 'REVIEWED'::character varying, 'REVIEW_STARTED'::character varying, 'UNAPPROVED'::character varying, 'UNREVIEWED'::character varying])::text[])))
);

CREATE TABLE gitlab.merge_request_assignee (
    merge_request_id bigint NOT NULL,
    user_id bigint NOT NULL
);

CREATE TABLE gitlab.item_retry (
    workspace_id bigint NOT NULL,
    connected_project_id bigint NOT NULL,
    kind character varying(16) NOT NULL,
    iid integer NOT NULL,
    last_attempt_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_item_retry_iid CHECK ((iid > 0)),
    CONSTRAINT ck_item_retry_kind CHECK (((kind)::text = ANY ((ARRAY['ISSUE'::character varying, 'MERGE_REQUEST'::character varying])::text[])))
);

CREATE TABLE gitlab.label (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    server_id bigint NOT NULL,
    native_id bigint,
    project_id bigint,
    group_id bigint,
    name character varying(255) NOT NULL,
    color character varying(255),
    description text,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    last_sync_at timestamp with time zone,
    CONSTRAINT ck_label_owner CHECK ((num_nonnulls(project_id, group_id) <= 1))
);

CREATE TABLE gitlab.merge_request_commit (
    merge_request_id bigint NOT NULL,
    commit_id bigint NOT NULL
);

CREATE TABLE gitlab.merge_request_label (
    merge_request_id bigint NOT NULL,
    label_id bigint NOT NULL
);

CREATE TABLE gitlab.milestone (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    server_id bigint NOT NULL,
    native_id bigint,
    project_id bigint,
    group_id bigint,
    iid integer,
    title character varying(255),
    description text,
    state character varying(16),
    due_on timestamp with time zone,
    web_url text,
    creator_id bigint,
    authored_text_erased boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    last_sync_at timestamp with time zone,
    CONSTRAINT ck_milestone_owner CHECK ((num_nonnulls(project_id, group_id) <= 1)),
    CONSTRAINT ck_milestone_state CHECK (((state)::text = ANY ((ARRAY['active'::character varying, 'closed'::character varying])::text[])))
);

CREATE TABLE gitlab.project_access (
    connected_project_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    server_id bigint NOT NULL,
    reader_native_id bigint NOT NULL
);

CREATE TABLE gitlab.project_member (
    project_id bigint NOT NULL,
    user_id bigint NOT NULL,
    origin character varying(16) NOT NULL,
    access_level character varying(32),
    from_group_native_id bigint,
    expires_at timestamp with time zone,
    CONSTRAINT ck_project_member_origin CHECK (((origin)::text = ANY ((ARRAY['DIRECT'::character varying, 'INHERITED'::character varying, 'INVITED'::character varying, 'UNKNOWN'::character varying])::text[])))
);

CREATE VIEW gitlab.project_proof WITH (security_invoker='true') AS
 SELECT m.id AS monitor_id,
    m.workspace_id,
    source.connection_id,
    source.repository_access_generation AS access_generation,
    k.is_current,
        CASE
            WHEN k.is_current THEN m.repository_visibility_confirmed_at
            ELSE NULL::timestamp with time zone
        END AS repository_visibility_confirmed_at,
        CASE
            WHEN k.is_current THEN m.public_observation_at
            ELSE NULL::timestamp with time zone
        END AS public_observation_at,
    shown.visibility_class,
    shown.proof_state,
    shown.proof_reason,
    m.readers_synced_at,
        CASE
            WHEN (((shown.visibility_class)::text = (m.visibility_class)::text) AND ((shown.proof_state)::text = (m.proof_state)::text)) THEN m.proof_changed_at
            ELSE GREATEST(m.proof_changed_at, source.repository_access_changed_at)
        END AS proof_changed_at
   FROM ((((gitlab.connected_project m
     LEFT JOIN public.active_connection source ON (((source.workspace_id = m.workspace_id) AND (source.connection_id = m.connection_id) AND (source.server_id = m.server_id))))
     CROSS JOIN LATERAL ( SELECT COALESCE(((source.connection_id = m.proof_connection_id) AND (source.repository_access_generation = m.proof_access_generation) AND (source.sync_problem IS NULL)), false) AS is_current) k)
     CROSS JOIN LATERAL ( SELECT (k.is_current OR ((source.sync_problem IS NULL) AND (m.unavailable_since IS NULL) AND ((m.visibility_class)::text = 'UNPROVEN'::text) AND ((m.proof_reason)::text <> ALL (ARRAY[('CREDENTIAL_REVOKED'::character varying)::text, ('PROVIDER_SUSPENDED'::character varying)::text])))) AS as_stored) s)
     CROSS JOIN LATERAL ( SELECT
                CASE
                    WHEN k.is_current THEN m.visibility_class
                    ELSE 'UNPROVEN'::character varying
                END AS visibility_class,
                CASE
                    WHEN s.as_stored THEN m.proof_state
                    WHEN ((source.sync_problem IS NOT NULL) OR (m.unavailable_since IS NOT NULL)) THEN 'FAILED'::character varying
                    ELSE 'PENDING'::character varying
                END AS proof_state,
                CASE
                    WHEN s.as_stored THEN m.proof_reason
                    WHEN (source.sync_problem IS NOT NULL) THEN (source.sync_problem)::character varying
                    WHEN (m.unavailable_since IS NOT NULL) THEN 'RESOURCE_UNAVAILABLE'::character varying
                    ELSE 'AWAITING_READERS'::character varying
                END AS proof_reason) shown);

CREATE TABLE gitlab.stopped_project (
    workspace_id bigint CONSTRAINT stopped_repository_workspace_id_not_null NOT NULL,
    server_id bigint CONSTRAINT stopped_repository_server_id_not_null NOT NULL,
    native_id bigint CONSTRAINT stopped_repository_native_id_not_null NOT NULL,
    receipt uuid,
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) CONSTRAINT stopped_repository_id_not_null NOT NULL,
    connection_id bigint,
    included boolean DEFAULT false CONSTRAINT stopped_repository_included_not_null NOT NULL,
    CONSTRAINT ck_stopped_project_inclusion CHECK (((NOT included) OR ((connection_id IS NOT NULL) AND (receipt IS NULL)))),
    CONSTRAINT ck_stopped_project_native_id CHECK ((native_id > 0))
);

CREATE TABLE gitlab.workspace_group (
    connection_id bigint NOT NULL,
    group_id bigint NOT NULL,
    workspace_id bigint NOT NULL
);

CREATE TABLE gitlab.workspace_group_settings (
    workspace_id bigint NOT NULL,
    group_id bigint NOT NULL,
    hidden boolean DEFAULT false NOT NULL
);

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

CREATE TABLE outline.collection (
    permission varchar(16) CHECK (permission IN ('read','read_write')),
    memberships_synced_at timestamptz,
    CONSTRAINT uk_outline_collection_workspace UNIQUE (workspace_id, connection_id, id),
    id bigint CONSTRAINT outline_collection_id_not_null NOT NULL,
    workspace_id bigint CONSTRAINT outline_collection_workspace_id_not_null NOT NULL,
    connection_id bigint CONSTRAINT outline_collection_connection_id_not_null NOT NULL,
    collection_id character varying(64) CONSTRAINT outline_collection_collection_id_not_null NOT NULL,
    name character varying(1024),
    url_id character varying(512),
    color character varying(32),
    icon character varying(64),
    state character varying(16) CONSTRAINT outline_collection_state_not_null NOT NULL,
    sync_status character varying(16) CONSTRAINT outline_collection_sync_status_not_null NOT NULL,
    documents_synced_at timestamp with time zone,
    last_sync_error character varying(2048),
    created_at timestamp with time zone DEFAULT now() CONSTRAINT outline_collection_created_at_not_null NOT NULL,
    updated_at timestamp with time zone CONSTRAINT outline_collection_updated_at_not_null NOT NULL,
    documents_upstream integer,
    exports_skipped_for_budget integer,
    description character varying(2048),
    version bigint DEFAULT 0 CONSTRAINT outline_collection_version_not_null NOT NULL,
    readers_synced_at timestamp(6) with time zone,
    proof_generation bigint DEFAULT 0 CONSTRAINT outline_collection_proof_generation_not_null NOT NULL,
    reader_lifecycle bigint,
    reader_credential bigint,
    archived_at timestamp(6) with time zone,
    CONSTRAINT ck_outline_collection_state CHECK (((state)::text = ANY ((ARRAY['ENABLED'::character varying, 'PAUSED'::character varying, 'DELETED'::character varying])::text[]))),
    CONSTRAINT ck_outline_collection_sync_status CHECK (((sync_status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('COMPLETE'::character varying)::text])))
);

ALTER TABLE outline.collection ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME outline.collection_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE outline.document (
    item_id bigint,
    CONSTRAINT ck_outline_item CHECK (item_id IS NOT NULL OR deleted_at IS NOT NULL),
    CONSTRAINT uk_outline_document_workspace UNIQUE (connection_id, id, workspace_id),
    id bigint CONSTRAINT outline_document_id_not_null NOT NULL,
    workspace_id bigint CONSTRAINT outline_document_workspace_id_not_null NOT NULL,
    connection_id bigint CONSTRAINT outline_document_connection_id_not_null NOT NULL,
    document_id character varying(64) CONSTRAINT outline_document_document_id_not_null NOT NULL,
    collection_id character varying(64) CONSTRAINT outline_document_collection_id_not_null NOT NULL,
    collection_slug character varying(512),
    parent_document_id character varying(64),
    title character varying(1024),
    slug character varying(512),
    body_markdown text,
    content_hash character varying(64),
    outline_updated_at timestamp with time zone,
    deleted_at timestamp with time zone,
    last_materialized_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() CONSTRAINT outline_document_created_at_not_null NOT NULL,
    updated_at timestamp with time zone CONSTRAINT outline_document_updated_at_not_null NOT NULL,
    created_by_subject character varying(64),
    created_by_name character varying(255),
    updated_by_subject character varying(64),
    updated_by_name character varying(255),
    outline_created_at timestamp with time zone,
    archived_at timestamp with time zone,
    version bigint DEFAULT 0 CONSTRAINT outline_document_version_not_null NOT NULL,
    outline_revision bigint,
    published_at timestamp with time zone,
    reader_registration bigint,
    reader_generation bigint,
    comments_revision bigint,
    revisions_revision bigint,
    activity_tried_at timestamp with time zone
);

ALTER TABLE outline.document ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME outline.document_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.account (
    organization_admin boolean NOT NULL DEFAULT false,
    CONSTRAINT uk_account_organization UNIQUE (organization_id,id),
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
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
    ai_choice_wording character varying(32),
    CONSTRAINT ck_account_ai_choice CHECK (((ai_choice IS NULL) OR ((ai_choice)::text = ANY (ARRAY[('NO_AI'::character varying)::text, ('IN_HOUSE_ONLY'::character varying)::text, ('CLOUD'::character varying)::text])))),
    CONSTRAINT ck_account_ai_choice_time CHECK (((ai_choice IS NULL) = (ai_choice_at IS NULL))),
    CONSTRAINT ck_account_app_role CHECK (((app_role)::text = ANY (ARRAY[('USER'::character varying)::text, ('APP_ADMIN'::character varying)::text]))),
    CONSTRAINT ck_account_authority_generation CHECK ((authority_generation >= 0)),
    CONSTRAINT ck_account_status CHECK (((status)::text = ANY (ARRAY[('UNCLAIMED'::character varying)::text, ('ACTIVE'::character varying)::text, ('BLOCKED'::character varying)::text, ('DELETING'::character varying)::text, ('DELETED'::character varying)::text]))),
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

CREATE VIEW public.account_view WITH (security_invoker='true') AS
 SELECT id AS account_id,
    status,
    COALESCE(((ai_choice)::text = 'NO_AI'::text), false) AS refuses_ai,
    feedback_delivery_enabled,
        CASE
            WHEN ((status)::text <> ALL ((ARRAY['DELETING'::character varying, 'DELETED'::character varying])::text[])) THEN display_name
            ELSE NULL::character varying
        END AS display_name
   FROM public.account;

COMMENT ON VIEW public.account_view IS 'One row for each account. Accounts owns it. A statement of another module that lists people reads it instead of the table account.';

COMMENT ON COLUMN public.account_view.status IS 'The status of the account. Each list has its own rule about the statuses that it shows.';

COMMENT ON COLUMN public.account_view.refuses_ai IS 'The person chose that AI does not read their text. An account without a choice does not refuse.';

COMMENT ON COLUMN public.account_view.feedback_delivery_enabled IS 'The person lets Hephaestus post feedback on their work. It says nothing about the practice page or a conversation.';

COMMENT ON COLUMN public.account_view.display_name IS 'The name on the account. Empty for an account in erasure or an erased account. Each list decides whether it may show the person.';

CREATE TABLE public.activity_automation (
    user_id bigint NOT NULL,
    workspace_id bigint NOT NULL
);

CREATE TABLE public.agent_action (
    action_source jsonb,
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
    readback_ref text,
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
    wanted character varying(16) NOT NULL,
    seen character varying(16) NOT NULL,
    wanted_revision integer DEFAULT 1 NOT NULL,
    operation character varying(16),
    CONSTRAINT ck_agent_action_action_source CHECK (jsonb_typeof(action_source) = 'object'),
    CONSTRAINT ck_agent_action_attempts CHECK (((attempts >= 0) AND (max_attempts >= 1) AND (attempts <= max_attempts))),
    CONSTRAINT ck_agent_action_check_lease CHECK ((((check_token IS NULL) = (check_leased_until IS NULL)) AND ((check_leased_until IS NULL) OR (NOT ((restore_outcome)::text IS DISTINCT FROM 'PENDING'::text))) AND ((check_after IS NULL) OR (NOT ((restore_outcome)::text IS DISTINCT FROM 'PENDING'::text))) AND (checks >= 0))),
    CONSTRAINT ck_agent_action_done CHECK ((((state)::text <> 'DONE'::text) OR ((stop_reason)::text = 'COMPLETED'::text))),
    CONSTRAINT ck_agent_action_end CHECK (((((state)::text = ANY (ARRAY[('DONE'::character varying)::text, ('UNCERTAIN'::character varying)::text, ('FAILED'::character varying)::text, ('CANCELLED'::character varying)::text])) = (ended_at IS NOT NULL)) AND ((ended_at IS NULL) = (stop_reason IS NULL)))),
    CONSTRAINT ck_agent_action_kind CHECK ((((kind)::text COLLATE "C") ~ '^[A-Z][A-Z0-9_]{0,31}$'::text)),
    CONSTRAINT ck_agent_action_lease CHECK ((((state)::text = 'EXECUTING'::text) = (leased_until IS NOT NULL))),
    CONSTRAINT ck_agent_action_native_recipient_shape CHECK (((native_recipient IS NULL) OR (jsonb_typeof(native_recipient) = 'object'::text))),
    CONSTRAINT ck_agent_action_operation CHECK (((operation)::text = ANY ((ARRAY['POST'::character varying, 'EDIT'::character varying, 'READBACK'::character varying, 'RETRACT'::character varying])::text[]))),
    CONSTRAINT ck_agent_action_payload CHECK (CASE WHEN ended_at IS NULL THEN payload IS NOT NULL
        ELSE payload IS NULL OR (kind = 'INTEGRATION' AND state = 'UNCERTAIN') END),
    CONSTRAINT ck_agent_action_payload_shape CHECK (((payload IS NULL) OR (jsonb_typeof(payload) = 'object'::text))),
    CONSTRAINT ck_agent_action_restore CHECK (((restore_outcome IS NULL) = (restore_barrier_at IS NULL))),
    CONSTRAINT ck_agent_action_restore_outcome CHECK (((restore_outcome IS NULL) OR ((restore_outcome)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('FOUND'::character varying)::text, ('LOCATED'::character varying)::text, ('ABSENT'::character varying)::text, ('REPEATS'::character varying)::text, ('SUPPRESSED'::character varying)::text, ('UNPROVEN'::character varying)::text, ('NOT_DECODED'::character varying)::text])))),
    CONSTRAINT ck_agent_action_restore_pending CHECK ((((restore_outcome)::text IS DISTINCT FROM 'PENDING'::text) OR (ended_at IS NULL))),
    CONSTRAINT ck_agent_action_restore_unproven CHECK ((((stop_reason)::text IS DISTINCT FROM 'RESTORE_UNPROVEN'::text) OR (((state)::text = 'UNCERTAIN'::text) AND COALESCE(((restore_outcome)::text = ANY (ARRAY[('SUPPRESSED'::character varying)::text, ('UNPROVEN'::character varying)::text])), false)))),
    CONSTRAINT ck_agent_action_seen CHECK ((((seen)::text = ANY ((ARRAY['NOTHING'::character varying, 'PRESENT'::character varying, 'GONE'::character varying, 'UNKNOWN'::character varying])::text[])) AND
CASE
    WHEN (((state)::text = 'UNCERTAIN'::text) OR (((state)::text = 'EXECUTING'::text) AND (write_started_at IS NOT NULL))) THEN ((seen)::text = 'UNKNOWN'::text)
    WHEN ((state)::text = 'DONE'::text) THEN ((seen)::text = (wanted)::text)
    ELSE true
END)),
    CONSTRAINT ck_agent_action_state CHECK (((state)::text = ANY ((ARRAY['ADMITTED'::character varying, 'EXECUTING'::character varying, 'DONE'::character varying, 'UNCERTAIN'::character varying, 'FAILED'::character varying, 'CANCELLED'::character varying])::text[]))),
    CONSTRAINT ck_agent_action_stop_reason CHECK (((stop_reason IS NULL) OR ((stop_reason)::text = ANY ((ARRAY['COMPLETED'::character varying, 'REJECTED'::character varying, 'RECIPIENT_UNAVAILABLE'::character varying, 'NOT_CONFIGURED'::character varying, 'WITHDRAWN'::character varying, 'SUPERSEDED'::character varying, 'WORKSPACE_INACTIVE'::character varying, 'SILENCED'::character varying, 'OFF_FOR_ORGANIZATION'::character varying, 'OFF_FOR_WORKSPACE'::character varying, 'OFF_FOR_CONNECTION'::character varying, 'REVIEWS_OFF'::character varying, 'OFF_MEANWHILE'::character varying, 'ATTEMPTS_EXHAUSTED'::character varying, 'EXPIRED'::character varying, 'ABSENT'::character varying, 'WRITE_UNCONFIRMED'::character varying, 'LEASE_LOST_AFTER_WRITE'::character varying, 'RESTORE_UNPROVEN'::character varying, 'RESTORE_HELD'::character varying])::text[])))),
    CONSTRAINT ck_agent_action_uncertainty_resolution CHECK (((uncertainty_resolution IS NULL) OR ((uncertainty_resolution)::text = ANY ((ARRAY['FOUND'::character varying, 'ABSENT'::character varying, 'REFUSED'::character varying, 'RECONCILED'::character varying, 'ERASED'::character varying])::text[])))),
    CONSTRAINT ck_agent_action_wanted CHECK (wanted_revision >= 1 AND wanted IN ('PRESENT', 'GONE', 'NOT_SENT')
        AND (wanted <> 'NOT_SENT' OR (write_started_at IS NULL AND state IN ('EXECUTING','CANCELLED')))),
    CONSTRAINT ck_agent_action_work_comment CHECK ((((kind)::text = 'WORK_COMMENT'::text) = (operation IS NOT NULL))),
    CONSTRAINT ck_agent_action_workspace CHECK (((workspace_id IS NOT NULL) OR ((kind)::text = 'EMAIL'::text))),
    CONSTRAINT ck_agent_action_write CHECK (((write_started_at IS NULL) OR ((state)::text <> 'ADMITTED'::text)))
);

CREATE TABLE public.artifact (
    CONSTRAINT ck_artifact_key CHECK (CASE WHEN object_key IS NULL THEN state IN ('deleted','expired') ELSE octet_length(object_key)=65 END),
    CONSTRAINT ck_artifact_ready CHECK (state <> 'ready' OR (metadata IS NOT NULL AND
        (object_version IS NULL) = (metadata->'pin'->>'ciphertext' IS NOT NULL))),
    object_key bytea,
    unreferenced_at timestamptz,
    expires_at timestamptz,
    workspace_id bigint NOT NULL,
    id uuid NOT NULL,
    review_id uuid,
    request_key character varying(64) NOT NULL,
    state character varying(16) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    object_version text,
    metadata jsonb,
    erased_at timestamp(6) with time zone,
    CONSTRAINT ck_artifact_metadata CHECK ((jsonb_typeof(metadata) = 'object'::text)),
    CONSTRAINT ck_artifact_state CHECK (((state)::text = ANY ((ARRAY['pending'::character varying, 'ready'::character varying, 'deleted'::character varying, 'expired'::character varying])::text[])))
);

CREATE TABLE public.artifact_dependency (
    workspace_id bigint NOT NULL,
    artifact_id uuid NOT NULL,
    ordinal integer NOT NULL,
    account_id bigint,
    source_key text,
    CONSTRAINT ck_artifact_dependency_owner CHECK (((account_id IS NULL) <> (source_key IS NULL)))
);

CREATE TABLE public.auth_event (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint,
    id bigint NOT NULL,
    occurred_at timestamp with time zone DEFAULT now() NOT NULL,
    account_id bigint,
    acting_account_id bigint,
    event_type character varying(48) NOT NULL,
    result character varying(16) NOT NULL,
    failure_reason character varying(64),
    server_id bigint,
    workspace_id bigint,
    identity_id bigint,
    ip_inet inet,
    user_agent character varying(512),
    details text,
    elevated_via_instance_admin boolean DEFAULT false NOT NULL,
    emergency_access_id bigint,
    CONSTRAINT ck_auth_event_event_type CHECK (((event_type)::text = ANY ((ARRAY['ORGANIZATION_CHANGED'::character varying, 'EMERGENCY_ACCESS_CHANGED'::character varying, 'INTEGRATION_APP_CHANGED'::character varying, 'FIRST_ADMIN_ASSIGNED'::character varying, 'CONNECTION_CONVERSATIONS'::character varying, 'ORGANIZATION_CREATED'::character varying, 'ORGANIZATION_ROLE_CHANGED'::character varying, 'LOGIN'::character varying, 'PASSKEY_CHANGED'::character varying, 'PASSKEY_VERIFIED'::character varying, 'LOGIN_FAILED'::character varying, 'LOGOUT'::character varying, 'TOKEN_REFRESH'::character varying, 'JWT_REVOKED'::character varying, 'IDENTITY_LINKED'::character varying, 'IDENTITY_UNLINKED'::character varying, 'IMPERSONATION_BEGIN'::character varying, 'IMPERSONATION_END'::character varying, 'ACCOUNT_DELETED'::character varying, 'EXPORT_REQUESTED'::character varying, 'PERSON_DATA_PREVIEWED'::character varying, 'PERSON_DATA_ERASURE_REQUESTED'::character varying, 'APP_ROLE_CHANGED'::character varying, 'ACCOUNT_STATUS_CHANGED'::character varying, 'RESEARCH_CONSENT_REVOKED'::character varying, 'WORKSPACE_ELEVATION'::character varying, 'WORKSPACE_OWNER_CHANGE'::character varying, 'WORKSPACE_DELETION'::character varying, 'PROVIDER_RESOURCE_RELEASE'::character varying, 'WORKSPACE_LLM_CONNECTION_CHANGE'::character varying, 'LLM_CONNECTION_CREATED'::character varying, 'LLM_CONNECTION_UPDATED'::character varying, 'LLM_CONNECTION_DELETED'::character varying, 'LLM_MODEL_CREATED'::character varying, 'LLM_MODEL_UPDATED'::character varying, 'LLM_MODEL_DELETED'::character varying, 'LLM_MODEL_PRICE_CHANGED'::character varying, 'LLM_MODEL_SHARING_CHANGED'::character varying, 'LLM_SETTINGS_CHANGED'::character varying, 'LOGIN_PROVIDER_CREATED'::character varying, 'LOGIN_PROVIDER_UPDATED'::character varying, 'LOGIN_PROVIDER_DELETED'::character varying, 'MENTORING_CHANGED'::character varying, 'RESTORE_HOLD_CONFIRMED'::character varying, 'REVIEWS_CHANGED'::character varying, 'PUBLIC_USAGE_CHANGED'::character varying, 'MCP_CLIENT_APPROVED'::character varying, 'MCP_CLIENT_REFUSED'::character varying, 'MCP_CLIENT_REVOKED'::character varying, 'OPERATOR_STATEMENT_CHANGED'::character varying, 'PERSON_DATA_NAMESPACE_REMEDIED'::character varying, 'RESTORE_CHECKS_STOPPED'::character varying, 'RESTORE_HOLD_RAISED'::character varying, 'PUBLIC_ADDRESS_CONFIRMED'::character varying, 'PROVIDER_CHANGES_HELD'::character varying, 'WORKSPACE_TOKEN_REPLACEMENT'::character varying, 'WORKSPACE_TOKEN_CONNECTION'::character varying, 'WORKSPACE_CREATION_WITH_TOKEN'::character varying])::text[]))),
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

CREATE TABLE public.board_feedback (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    board_id bigint NOT NULL,
    review_id uuid NOT NULL,
    request_id uuid NOT NULL,
    body text NOT NULL,
    created_at timestamp(6) with time zone NOT NULL
);

CREATE TABLE public.board_feedback_source (
    feedback_id uuid NOT NULL,
    ordinal integer NOT NULL,
    workspace_id bigint NOT NULL,
    finding_version_id uuid,
    board_version_id uuid,
    cited boolean NOT NULL,
    CONSTRAINT ck_board_feedback_source_cited CHECK (((NOT cited) OR (finding_version_id IS NOT NULL))),
    CONSTRAINT ck_board_feedback_source_one CHECK ((num_nonnulls(finding_version_id, board_version_id) = 1))
);

CREATE TABLE public.evaluation_case (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,
    item_id bigint NOT NULL,
    item_version character varying(1024) NOT NULL,
    captured_at timestamp with time zone NOT NULL,
    dependencies jsonb NOT NULL,
    note character varying(4000),
    note_edited_at timestamp with time zone,
    runtime_case jsonb,
    CONSTRAINT ck_evaluation_case_note CHECK (((note IS NULL) OR (note_edited_at IS NOT NULL))),
    CONSTRAINT ck_evaluation_case_runtime_case CHECK ((jsonb_typeof(runtime_case) = 'object'::text)),
    CONSTRAINT ck_evaluation_case_shape CHECK ((((jsonb_typeof(dependencies) = 'object'::text) AND (jsonb_typeof((dependencies -> 'kind'::text)) = 'string'::text) AND (length((dependencies ->> 'kind'::text)) > 0) AND (jsonb_typeof((dependencies -> 'identities'::text)) = 'array'::text) AND (jsonb_typeof((dependencies -> 'repositories'::text)) = 'array'::text) AND (jsonb_typeof((dependencies -> 'roles'::text)) = 'array'::text) AND (jsonb_typeof((dependencies -> 'writers'::text)) = 'array'::text)) IS TRUE))
);

CREATE TABLE public.workflow_conversation (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,
    workflow_key character varying(64) NOT NULL,
    case_id uuid,
    source_run uuid,
    created_at timestamp with time zone NOT NULL,
    stopped boolean NOT NULL
);

CREATE TABLE public.captured_version (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,
    work_id bigint NOT NULL,
    sequence_number integer NOT NULL,
    request_key uuid NOT NULL,
    title character varying(200),
    content bytea NOT NULL,
    content_sha256 character varying(64) NOT NULL,
    normalizer_id character varying(64) NOT NULL,
    normalizer_version integer NOT NULL,
    extent character varying(16) NOT NULL,
    captured_at timestamp(6) with time zone NOT NULL,
    expires_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_captured_version_content CHECK (((octet_length(content) >= 1) AND (octet_length(content) <= 2097152))),
    CONSTRAINT ck_captured_version_digest CHECK (((content_sha256)::text ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT ck_captured_version_expiry CHECK ((expires_at > captured_at)),
    CONSTRAINT ck_captured_version_extent CHECK (((extent)::text = ANY ((ARRAY['WHOLE_PAGE'::character varying, 'PART_OF_PAGE'::character varying])::text[]))),
    CONSTRAINT ck_captured_version_sequence CHECK ((sequence_number > 0))
);

CREATE TABLE public.captured_work (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    kind character varying(64) NOT NULL,
    source_key uuid NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_captured_work_kind CHECK (((kind)::text ~ '^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$'::text))
);

CREATE SEQUENCE public.captured_work_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.captured_work_id_seq OWNED BY public.captured_work.id;

CREATE TABLE public.case_expectation (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    case_id uuid NOT NULL,
    practice_id bigint NOT NULL,
    about_account_id bigint,
    about_role character varying(64),
    decided_at_version_id bigint NOT NULL,
    expected character varying(32),
    why character varying(4000) NOT NULL,
    proven_by character varying(16) NOT NULL,
    wrong character varying(16),
    revision bigint NOT NULL,
    changed_by bigint,
    changed_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_case_expectation_expected CHECK (((expected)::text = ANY ((ARRAY['MET'::character varying, 'NOT_MET'::character varying, 'DOES_NOT_APPLY'::character varying, 'COULD_NOT_DETERMINE'::character varying])::text[]))),
    CONSTRAINT ck_case_expectation_proven_by CHECK (((proven_by)::text = ANY ((ARRAY['work'::character varying, 'person'::character varying, 'invented'::character varying])::text[]))),
    CONSTRAINT ck_case_expectation_revision CHECK ((revision > 0)),
    CONSTRAINT ck_case_expectation_wrong CHECK (((wrong)::text = ANY ((ARRAY['criteria'::character varying, 'check'::character varying, 'workflow'::character varying, 'guidance'::character varying, 'nothing'::character varying])::text[])))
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
    CONSTRAINT ck_client_session_client_kind CHECK (((client_kind)::text = ANY (ARRAY[('BROWSER_EXTENSION'::character varying)::text, ('FIGMA_PLUGIN'::character varying)::text, ('MCP_CLIENT'::character varying)::text]))),
    CONSTRAINT ck_client_session_revoked_reason CHECK (((revoked_reason)::text = ANY (ARRAY[('ACCOUNT_DELETED'::character varying)::text, ('ACCOUNT_INACTIVE'::character varying)::text, ('ADMIN_REVOKE'::character varying)::text, ('CODE_REUSE'::character varying)::text, ('IMPERSONATION_EXIT'::character varying)::text, ('LOGOUT'::character varying)::text, ('PASSKEY_STEP_UP'::character varying)::text, ('REFRESH_REUSE'::character varying)::text, ('ROTATE'::character varying)::text, ('SELF_REVOKE'::character varying)::text, ('SIGN_OUT_EVERYWHERE'::character varying)::text, ('SUPERSEDED'::character varying)::text])))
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
    CONSTRAINT ck_client_sign_in_handoff_client_kind CHECK (((client_kind)::text = ANY (ARRAY[('BROWSER_EXTENSION'::character varying)::text, ('FIGMA_PLUGIN'::character varying)::text, ('MCP_CLIENT'::character varying)::text])))
);

CREATE TABLE git.commit_file (
    id bigint NOT NULL,
    filename character varying(1024) NOT NULL,
    change_type character varying(32) NOT NULL,
    additions integer NOT NULL,
    deletions integer NOT NULL,
    changes integer NOT NULL,
    previous_filename character varying(1024),
    commit_id bigint NOT NULL,
    CONSTRAINT ck_commit_file_change_change_type CHECK (((change_type)::text = ANY (ARRAY[('ADDED'::character varying)::text, ('CHANGED'::character varying)::text, ('COPIED'::character varying)::text, ('MODIFIED'::character varying)::text, ('REMOVED'::character varying)::text, ('RENAMED'::character varying)::text, ('UNKNOWN'::character varying)::text])))
);

ALTER TABLE git.commit_file ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME git.commit_file_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE git.actor (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    repository_id bigint NOT NULL,
    server_id bigint NOT NULL,
    name text,
    email text,
    erased boolean NOT NULL DEFAULT false,
    CONSTRAINT ck_actor_erased CHECK ((erased AND name IS NULL AND email IS NULL)
        OR (NOT erased AND name IS NOT NULL AND email IS NOT NULL)),
    CONSTRAINT uq_actor_repository UNIQUE (id, repository_id),
    CONSTRAINT uq_actor_server UNIQUE (id, server_id)
);

COMMENT ON COLUMN git.actor.server_id IS 'Copied from the repository only for the foreign keys of the actor and its account links.';

-- A missing address cannot show that two people are the same.
CREATE UNIQUE INDEX uq_actor_name_email ON git.actor (repository_id, email, name) WHERE email <> '';

CREATE TABLE git.commit_actor (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    repository_id bigint NOT NULL,
    commit_id bigint NOT NULL,
    actor_id bigint NOT NULL,
    role character varying(16) NOT NULL,
    ordinal integer NOT NULL,
    CONSTRAINT ck_commit_actor_role CHECK ((role IN ('AUTHOR', 'COMMITTER') AND ordinal = 0)
        OR (role = 'CO_AUTHOR' AND ordinal >= 0)),
    CONSTRAINT uq_commit_actor_role UNIQUE (commit_id, role, ordinal)
);

CREATE TABLE git.actor_account (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    actor_id bigint NOT NULL,
    server_id bigint NOT NULL,
    user_id bigint,
    source character varying(16) NOT NULL,
    since timestamp with time zone NOT NULL,
    until timestamp with time zone,
    CONSTRAINT ck_actor_account_source CHECK (source = 'HOST' OR (source = 'PROFILE' AND user_id IS NOT NULL)),
    CONSTRAINT ck_actor_account_time CHECK (until IS NULL OR since <= until)
);

COMMENT ON COLUMN git.actor_account.server_id IS 'Copied from the repository only so both foreign keys require the same server.';

CREATE TABLE git.account_question (
    id bigint NOT NULL,
    attempts integer NOT NULL,
    finished_at timestamp(6) with time zone,
    state character varying(16) NOT NULL,
    commit_id bigint NOT NULL,
    actor_id bigint NOT NULL,
    repository_id bigint NOT NULL,
    deferred_until timestamp(6) with time zone,
    deferred_connection_id bigint,
    deferred_credentials_generation bigint,
    CONSTRAINT ck_account_question_state CHECK (state IN ('NO_ACCOUNT','PENDING','RESOLVED','UNANSWERED')),
    CONSTRAINT uq_account_question_actor UNIQUE (actor_id)
);

ALTER TABLE git.account_question ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME git.account_question_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.config_audit_event (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint,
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
    emergency_access_id bigint,
    mcp_client_grant_id uuid,
    CONSTRAINT ck_config_audit_event_action CHECK (((action)::text = ANY (ARRAY[('CREATED'::character varying)::text, ('UPDATED'::character varying)::text, ('DELETED'::character varying)::text]))),
    CONSTRAINT ck_config_audit_event_actor_kind CHECK (((actor_kind)::text = ANY (ARRAY[('USER'::character varying)::text, ('SYSTEM'::character varying)::text, ('IMPERSONATED'::character varying)::text]))),
    CONSTRAINT ck_config_audit_event_entity_type CHECK (entity_type IN ('PROVIDER_RESOURCE_RELEASE', 'PRACTICE_REVIEW_SETTINGS', 'MENTORING_SETTINGS', 'MODEL_ASSIGNMENT', 'WORKSPACE_ROLE', 'ACTIVITY_AUTOMATION', 'WORKSPACE_FEATURES', 'PROGRAM', 'PROJECT_SELECTION', 'MEMBER_CONNECTION', 'REPOSITORY_CONNECTION', 'STOPPED_PROJECT_WORK', 'WORKSPACE_STATUS', 'WORKSPACE_TOKEN', 'WORKSPACE_VISIBILITY', 'WORKSPACE_SUPPORT_RESOURCES', 'LEARNING_ENTRY', 'LEARNING_CATALOG_ENTRY', 'WORKSPACE_INSTANCE_LLM_BUDGET', 'WORKSPACE_OWN_PROVIDER_LLM_BUDGET', 'REVIEW_BATCH', 'REVIEW_SCHEDULE', 'REVIEW_WORKFLOW', 'FEEDBACK_DELIVERY_RECHECK', 'WORKSPACE_LLM_CONNECTION', 'WORKSPACE_LLM_MODEL')),
    CONSTRAINT ck_config_audit_event_scope CHECK (((entity_type)::text = 'PROVIDER_RESOURCE_RELEASE'::text) OR (((entity_type)::text = 'LEARNING_CATALOG_ENTRY'::text) = (workspace_id IS NULL)))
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
    last_event_at timestamp with time zone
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
    CONSTRAINT ck_connection_audit_from_state CHECK (((from_state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'PENDING'::character varying, 'SUSPENDED'::character varying, 'DISCONNECTED'::character varying])::text[]))),
    CONSTRAINT ck_connection_audit_to_state CHECK (((to_state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'PENDING'::character varying, 'SUSPENDED'::character varying, 'DISCONNECTED'::character varying])::text[])))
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

CREATE TABLE public.connection_public_address (
    id bigint NOT NULL,
    public_address character varying(512),
    public_address_confirmed_at timestamp(6) with time zone,
    provider_changes_held boolean DEFAULT false NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_connection_public_address_confirmed CHECK (((public_address_confirmed_at IS NULL) OR (public_address IS NOT NULL))),
    CONSTRAINT ck_connection_public_address_singleton CHECK ((id = 1))
);

CREATE TABLE public.connection_webhook (
    subscription varchar(255),
    CONSTRAINT ck_webhook_subscription CHECK (subscription IS NULL OR target='SUBSCRIPTION'),
    id uuid NOT NULL,
    registration_id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    target character varying(16) NOT NULL,
    project_id bigint,
    native_id character varying(255) NOT NULL,
    ownership_hash character varying(64),
    CONSTRAINT ck_connection_webhook_native_id CHECK (
CASE
    WHEN ((target)::text = 'SUBSCRIPTION'::text) THEN (btrim((native_id)::text) <> ''::text)
    ELSE ((native_id)::text ~ '^[1-9][0-9]*$'::text)
END),
    CONSTRAINT ck_connection_webhook_project CHECK (
CASE
    WHEN ((target)::text = 'PROJECT'::text) THEN COALESCE((project_id > 0), false)
    ELSE (project_id IS NULL)
END),
    CONSTRAINT ck_connection_webhook_target CHECK (((target)::text = ANY ((ARRAY['GROUP'::character varying, 'PROJECT'::character varying, 'SUBSCRIPTION'::character varying])::text[])))
);

CREATE TABLE public.connection_webhook_registration (
    id uuid CONSTRAINT connection_webhook_registration_id_not_null NOT NULL,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    target character varying(16) NOT NULL,
    route character varying(255),
    CONSTRAINT ck_connection_webhook_registration_route CHECK (((route IS NULL) OR (((target)::text = 'SUBSCRIPTION'::text) AND (btrim((route)::text) <> ''::text)))),
    CONSTRAINT ck_connection_webhook_registration_target CHECK (((target)::text = ANY ((ARRAY['GROUP'::character varying, 'PROJECT'::character varying, 'SUBSCRIPTION'::character varying])::text[])))
);

CREATE TABLE public.consent_decision (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    id bigint NOT NULL,
    account_id bigint,
    purpose character varying(40) NOT NULL,
    granted boolean NOT NULL,
    mechanism character varying(32) NOT NULL,
    notice_version character varying(32) NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    research_organization character varying(255),
    CONSTRAINT ck_consent_decision_mechanism CHECK (((mechanism)::text = ANY (ARRAY[('FIRST_LOGIN_INTERSTITIAL'::character varying)::text, ('ACCOUNT_SETTINGS'::character varying)::text]))),
    CONSTRAINT ck_consent_decision_purpose CHECK (((purpose)::text = ANY (ARRAY[('TERMS_ACCEPTANCE'::character varying)::text, ('RESEARCH_PARTICIPATION'::character varying)::text])))
);

ALTER TABLE public.consent_decision ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.consent_decision_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.database_restore (
    id bigint NOT NULL,
    restored_at timestamp(6) with time zone NOT NULL,
    restore_point timestamp(6) with time zone NOT NULL,
    CONSTRAINT ck_database_restore_singleton CHECK ((id = 1))
);

CREATE TABLE public.event_publication (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint,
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

CREATE TABLE public.evidence (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    check_id uuid NOT NULL,
    problem_id uuid,
    ordinal integer NOT NULL,
    use character varying(8) NOT NULL,
    item_id bigint,
    revision text,
    source character varying(64) NOT NULL,
    source_path text,
    path text,
    side character varying(8),
    part_type character varying(64),
    part_native_id text,
    part_scope text,
    part_label text,
    from_pos integer,
    to_pos integer,
    quote text,
    digest character varying(64) NOT NULL,
    source_digest character varying(64),
    writer_keys text[],
    writer_account_ids bigint[],
    call text,
    CONSTRAINT ck_evidence_ordinal CHECK ((ordinal >= 0)),
    CONSTRAINT ck_evidence_use CHECK ((((use)::text = ANY ((ARRAY['CLAIM'::character varying, 'EXAMPLE'::character varying, 'QUESTION'::character varying])::text[])) AND ((problem_id IS NULL) OR ((use)::text = 'CLAIM'::text))))
);

CREATE TABLE public.feedback_delivery (
    delivered_at timestamptz,
    item_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    problem_id uuid NOT NULL,
    person text NOT NULL,
    account_id bigint,
    place character varying(8) NOT NULL,
    state character varying(8) NOT NULL,
    held text,
    receipt text,
    owes boolean NOT NULL,
    took_back boolean NOT NULL,
    unsure boolean NOT NULL,
    elsewhere boolean NOT NULL,
    reason text,
    because character varying(16),
    CONSTRAINT ck_feedback_delivery_because CHECK (((because)::text = ANY ((ARRAY['FIXED'::character varying, 'SAID_THERE'::character varying, 'WRONG'::character varying])::text[]))),
    CONSTRAINT ck_feedback_delivery_elsewhere CHECK (((NOT elsewhere) OR ((state)::text = 'CLOSED'::text))),
    CONSTRAINT ck_feedback_delivery_held CHECK (((held IS NULL) OR ((state)::text = 'SAYING'::text))),
    CONSTRAINT ck_feedback_delivery_person CHECK (
CASE
    WHEN (account_id IS NULL) THEN starts_with(person, 'tool:'::text)
    ELSE (person = (account_id)::text)
END),
    CONSTRAINT ck_feedback_delivery_place CHECK (((place)::text = ANY ((ARRAY['WORK'::character varying, 'PRIVATE'::character varying])::text[]))),
    CONSTRAINT ck_feedback_delivery_private CHECK ((((place)::text = 'WORK'::text) OR (account_id IS NOT NULL))),
    CONSTRAINT ck_feedback_delivery_state CHECK (((state)::text = ANY ((ARRAY['PLANNED'::character varying, 'SAYING'::character varying, 'SAID'::character varying, 'CLOSED'::character varying])::text[]))),
    CONSTRAINT ck_feedback_delivery_unsure CHECK (((NOT unsure) OR (held IS NOT NULL)))
);

CREATE TABLE public.feedback_delivery_ended_session (
    item_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    session text NOT NULL
);

CREATE TABLE public.feedback_delivery_problem (
    item_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    problem_id uuid NOT NULL,
    state character varying(16) NOT NULL,
    version integer NOT NULL,
    revision text NOT NULL,
    finding_version_id uuid NOT NULL,                          -- its newest version, which has the words
    review_id uuid NOT NULL,                                   -- the newest review that said it
    said_at timestamptz NOT NULL,                              -- when that review said it
    severity character varying(8),                              -- null for something that the person did well
    CONSTRAINT ck_feedback_delivery_problem_severity CHECK (severity IN ('MINOR', 'MAJOR', 'CRITICAL')),
    CONSTRAINT ck_feedback_delivery_problem_state CHECK (state IN ('OPEN', 'REPAIRED', 'WITHDRAWN', 'LAPSED'))
);

CREATE TABLE public.feedback_preference (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    on_kind text,
    on_id text,
    words text NOT NULL,
    joined_ids uuid[] DEFAULT '{}'::uuid[] NOT NULL,
    CONSTRAINT ck_feedback_preference_on CHECK (((on_kind IS NULL) = (on_id IS NULL))),
    CONSTRAINT ck_feedback_preference_words CHECK ((words ~ '[^[:space:]]'::text))
);

CREATE TABLE public.feedback_response (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,                                -- who answers
    recurring_feedback_id uuid,                                 -- a card of the person
    comment_key text,                                          -- the comment on the work, by the key of its send
    finding_version_id uuid,                                   -- an answer in the private conversation has no row
    resolution character varying(16),
    usefulness character varying(16),
    comment text,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_feedback_response_target CHECK (num_nonnulls(recurring_feedback_id, comment_key, finding_version_id) = 1),
    -- A disagreement is a Dispute, with its own row.
    CONSTRAINT ck_feedback_response_resolution CHECK (resolution IN ('ADDRESSED', 'NOT_APPLICABLE')),
    CONSTRAINT ck_feedback_response_usefulness CHECK (((usefulness IS NULL) OR ((usefulness)::text = ANY (ARRAY[('HELPFUL'::character varying)::text, ('UNHELPFUL'::character varying)::text]))))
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

CREATE TABLE git.commit_parent (
    commit_id bigint NOT NULL,
    ordinal integer NOT NULL CHECK (ordinal >= 0),
    sha character varying(64) NOT NULL,
    CONSTRAINT pk_commit_parent PRIMARY KEY (commit_id, ordinal)
);

CREATE TABLE git.commit (
    id bigint NOT NULL,
    sha character varying(64) NOT NULL,
    message character varying(1024) NOT NULL,
    message_body text,
    authored_at timestamp with time zone NOT NULL,
    committed_at timestamp with time zone NOT NULL,
    additions integer NOT NULL,
    deletions integer NOT NULL,
    changed_files integer NOT NULL,
    parent_count integer,
    last_sync_at timestamp with time zone,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    repository_id bigint NOT NULL,
    git_details_captured_at timestamp(6) with time zone,
    text_erased boolean DEFAULT false NOT NULL
);

ALTER TABLE git.commit ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME git.commit_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

ALTER TABLE public.integration_server ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.git_provider_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE git.repository (
    id bigint DEFAULT nextval('public.tool_row_id_seq'::regclass) NOT NULL,
    server_id bigint NOT NULL,
    native_id bigint NOT NULL
);

CREATE TABLE public.host_pairing (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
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
    CONSTRAINT ck_host_pairing_client_kind CHECK (((client_kind)::text = ANY (ARRAY[('BROWSER_EXTENSION'::character varying)::text, ('FIGMA_PLUGIN'::character varying)::text, ('MCP_CLIENT'::character varying)::text]))),
    CONSTRAINT ck_host_pairing_code_choices CHECK (((code_choices)::text ~ '^[BCDFGHJKLMNPQRSTVWXZ]{8},[BCDFGHJKLMNPQRSTVWXZ]{8},[BCDFGHJKLMNPQRSTVWXZ]{8}$'::text)),
    CONSTRAINT ck_host_pairing_status CHECK (((status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('APPROVED'::character varying)::text])))
);

CREATE TABLE public.identity (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    id bigint NOT NULL,
    account_id bigint NOT NULL,
    server_id bigint NOT NULL,
    provider_user_key character varying(255) NOT NULL,
    provider_team_id character varying(255) DEFAULT ''::character varying NOT NULL,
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

CREATE VIEW public.integration_server_view WITH (security_invoker='true') AS
 SELECT id,
    type,
    server_url
   FROM public.integration_server p;

COMMENT ON VIEW public.integration_server_view IS 'The type and the address of each identity provider. Accounts owns it. Statements of other modules read it instead of the table identity_provider.';

COMMENT ON COLUMN public.integration_server_view.server_url IS 'The canonical server address or the exact issuer for OpenID Connect.';

CREATE TABLE public.identity_restriction (
    id uuid NOT NULL,
    server_id bigint NOT NULL,
    provider_user_key character varying(255) NOT NULL,
    provider_team_id character varying(255) DEFAULT ''::character varying NOT NULL,
    kind character varying(16) NOT NULL,
    active_request_id uuid,
    CONSTRAINT ck_identity_restriction_kind CHECK (((kind)::text = ANY ((ARRAY['ERASED'::character varying, 'ERASED_ADDRESS'::character varying])::text[]))),
    CONSTRAINT ck_identity_restriction_request CHECK ((((kind)::text = ANY ((ARRAY['ERASED'::character varying, 'ERASED_ADDRESS'::character varying])::text[])) OR (active_request_id IS NULL)))
);

CREATE TABLE public.instance_llm_settings (
    id smallint NOT NULL,
    allowed_egress_hosts text,
    allow_workspace_connections boolean DEFAULT true NOT NULL,
    updated_at timestamp with time zone,
    updated_by_account_id bigint,
    new_workspace_monthly_llm_budget_usd numeric(10,2),
    new_workspace_llm_budget_unlimited boolean DEFAULT false CONSTRAINT instance_llm_settings_new_workspace_llm_budget_unlimit_not_null NOT NULL,
    CONSTRAINT ck_instance_llm_settings_new_workspace_budget CHECK (((new_workspace_monthly_llm_budget_usd IS NULL) OR (new_workspace_monthly_llm_budget_usd >= (0)::numeric))),
    CONSTRAINT ck_instance_llm_settings_singleton CHECK ((id = 1))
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
    CONSTRAINT ck_issued_jwt_revoked_reason CHECK (((revoked_reason)::text = ANY (ARRAY[('ACCOUNT_DELETED'::character varying)::text, ('ACCOUNT_INACTIVE'::character varying)::text, ('ADMIN_REVOKE'::character varying)::text, ('CODE_REUSE'::character varying)::text, ('IMPERSONATION_EXIT'::character varying)::text, ('LOGOUT'::character varying)::text, ('PASSKEY_STEP_UP'::character varying)::text, ('REFRESH_REUSE'::character varying)::text, ('ROTATE'::character varying)::text, ('SELF_REVOKE'::character varying)::text, ('SIGN_OUT_EVERYWHERE'::character varying)::text, ('SUPERSEDED'::character varying)::text])))
);

CREATE TABLE public.item (
    id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    kind varchar(64) NOT NULL,
    server_id bigint,
    source_tool varchar(48),
    native_id text,
    -- The ID as a number, for the kinds whose tool numbers them. A GitHub discussion and a project have an opaque ID.
    native_number bigint GENERATED ALWAYS AS (CASE WHEN kind IN (
        'github.repository', 'github.issue', 'github.pull_request',
        'gitlab.project', 'gitlab.work_item', 'gitlab.merge_request') THEN native_id::bigint END) STORED,
    submission_id bigint,
    created_at timestamptz NOT NULL DEFAULT now(),
    removed_at timestamptz,
    CONSTRAINT ck_item_kind CHECK (kind ~ '^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$'),
    CONSTRAINT ck_item_identity CHECK (
        (submission_id > 0 AND submission_id IS NOT NULL AND kind = 'figma.board'
            AND server_id IS NULL AND source_tool IS NULL AND native_id IS NULL)
        OR (submission_id IS NULL AND kind <> 'figma.board' AND server_id IS NOT NULL
            AND source_tool IS NOT NULL AND native_id IS NOT NULL AND btrim(native_id) <> '')),
    CONSTRAINT uk_item_server UNIQUE (workspace_id, id, source_tool, server_id),
    CONSTRAINT uk_item_native UNIQUE (workspace_id, server_id, source_tool, kind, native_id),
    CONSTRAINT uk_item_submission UNIQUE (workspace_id, kind, submission_id)
);

CREATE TABLE public.item_connection (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    item_id bigint NOT NULL,
    source_tool varchar(48) NOT NULL,
    server_id bigint NOT NULL,
    parent_item_id bigint,
    link_keys text[],
    words tsvector,
    followed_since timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_item_connection_parent CHECK (parent_item_id <> item_id)
);

CREATE TABLE public.repository_connection (
    workspace_id bigint NOT NULL,
    server_id bigint NOT NULL,
    native_id bigint NOT NULL CHECK (native_id > 0),
    connection_id bigint NOT NULL,
    chosen boolean NOT NULL DEFAULT false,
    paused_at timestamp with time zone,
    CONSTRAINT repository_connection_pkey PRIMARY KEY (workspace_id, server_id, native_id, connection_id),
    CONSTRAINT ck_repository_connection_setting CHECK (chosen OR paused_at IS NOT NULL),
    CONSTRAINT fk_repository_connection_owner FOREIGN KEY (workspace_id, connection_id, server_id)
        REFERENCES public.connection(workspace_id, id, server_id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uk_repository_connection_chosen ON public.repository_connection (workspace_id, server_id, native_id) WHERE chosen;
CREATE INDEX idx_repository_connection_owner ON public.repository_connection (workspace_id, connection_id, server_id);
ALTER TABLE public.repository_connection ENABLE ROW LEVEL SECURITY;
CREATE POLICY repository_connection_owner ON public.repository_connection TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace()))
    WITH CHECK (workspace_id = (SELECT public.required_workspace()));
GRANT SELECT, INSERT, UPDATE, DELETE ON public.repository_connection TO hephaestus_app;

CREATE INDEX idx_item_connection_root ON public.item_connection (workspace_id, item_id, connection_id) WHERE parent_item_id IS NULL;

-- An explicit pause stops the repository. A disconnected choice, or one waiting for its
-- first import, lets another connection act until the chosen copy becomes available.
-- A paused connection keeps its repositories: another connection must not review what the admin paused.
CREATE VIEW public.root_actor WITH (security_invoker=true) AS
    SELECT c.workspace_id, c.item_id, c.connection_id,
           row_number() OVER (PARTITION BY c.workspace_id, c.item_id
               ORDER BY (choice.connection_id=c.connection_id) DESC NULLS LAST, c.connection_id)=1 AS acting
    FROM public.item_connection c
    JOIN public.active_connection active USING (workspace_id, connection_id, server_id)
    JOIN public.item root ON root.workspace_id=c.workspace_id AND root.id=c.item_id
    LEFT JOIN public.repository_connection choice
        ON root.kind IN ('github.repository', 'gitlab.project') AND choice.workspace_id=root.workspace_id
        AND choice.server_id=root.server_id AND choice.native_id=root.native_number AND choice.chosen
    LEFT JOIN public.repository_connection own
        ON root.kind IN ('github.repository', 'gitlab.project') AND own.workspace_id=root.workspace_id
        AND own.server_id=root.server_id AND own.native_id=root.native_number AND own.connection_id=c.connection_id
    WHERE c.parent_item_id IS NULL AND root.removed_at IS NULL
      AND choice.paused_at IS NULL AND own.paused_at IS NULL;

-- A review is under its pull request. Other work is a root or a direct child.
-- A copy must exist on the elected connection before it can act on that item.
CREATE VIEW public.item_actor WITH (security_invoker=true) AS
    SELECT c.workspace_id, c.item_id, c.connection_id,
           root.acting AND row_number() OVER (PARTITION BY c.workspace_id,c.item_id
               ORDER BY root.acting DESC,root.item_id,c.connection_id)=1 AS acting
    FROM public.item_connection c
    JOIN public.item i ON i.workspace_id=c.workspace_id AND i.id=c.item_id AND i.removed_at IS NULL
    LEFT JOIN public.item_connection parent ON parent.workspace_id=c.workspace_id
      AND parent.connection_id=c.connection_id AND parent.item_id=c.parent_item_id
    JOIN public.root_actor root ON root.workspace_id=c.workspace_id AND root.connection_id=c.connection_id
      AND root.item_id=COALESCE(parent.parent_item_id, c.parent_item_id, c.item_id);

GRANT SELECT ON public.root_actor, public.item_actor TO hephaestus_app;

-- A single-item lookup. Lists join root_actor or item_actor once for the whole result.
CREATE FUNCTION public.acting_connection(p_workspace bigint, p_item bigint) RETURNS bigint
    LANGUAGE sql STABLE STRICT AS $$
    SELECT a.connection_id FROM public.item_actor a WHERE a.acting AND a.workspace_id=p_workspace AND a.item_id=p_item
$$;
REVOKE ALL ON FUNCTION public.acting_connection(bigint,bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.acting_connection(bigint,bigint) TO hephaestus_app;

CREATE TABLE public.item_event (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    item_id bigint NOT NULL,
    name character varying(128) NOT NULL,
    item_version text,
    occurred_at timestamp with time zone,
    found_by character varying(16) NOT NULL,
    actor_user_id bigint,
    requested_by_id bigint,
    pending_fence character varying(1024),
    evidence jsonb,
    source_key character varying(512),
    stop_reason character varying(24),
    pin_due_at timestamp with time zone,
    recorded_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    part_type character varying(64),
    part_key text,
    on_behalf_of_user_id bigint,
    once_per_version boolean DEFAULT true NOT NULL,
    CONSTRAINT ck_item_event_once_per_version CHECK (once_per_version OR (source_key IS NOT NULL)),
    CONSTRAINT ck_item_event_evidence_shape CHECK (((evidence IS NULL) OR (jsonb_typeof(evidence) = 'object'::text))),
    CONSTRAINT ck_item_event_found_by CHECK (((found_by)::text = ANY (ARRAY[('WEBHOOK'::character varying)::text, ('SYNC'::character varying)::text, ('REQUEST'::character varying)::text, ('BACKFILL'::character varying)::text, ('SCHEDULE'::character varying)::text]))),
    CONSTRAINT ck_item_event_name CHECK (((name)::text ~ '^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)?$'::text)),
    CONSTRAINT ck_item_event_part CHECK (
        num_nonnulls(part_type, part_key) IN (0, 2)
        AND (part_type IS NULL OR part_type ~ '^[a-z][a-z0-9_]*([.][a-z][a-z0-9_]*)?$')
        AND (part_key IS NULL OR (btrim(part_key) <> '' AND octet_length(part_key) <= 1024))),
    CONSTRAINT ck_item_event_pin CHECK (((pin_due_at IS NULL) OR ((item_version IS NULL) AND (pending_fence IS NOT NULL) AND (stop_reason IS NULL)))),
    CONSTRAINT ck_item_event_stop CHECK (((stop_reason)::text = ANY ((ARRAY['REMOVED'::character varying, 'DUPLICATE_VERSION'::character varying, 'VERSION_MOVED'::character varying, 'NO_RECORD'::character varying, 'ARRIVED_LATE'::character varying, 'TIME_UNKNOWN'::character varying])::text[]))),
    CONSTRAINT ck_item_event_version CHECK ((btrim(item_version) <> ''::text)),
    CONSTRAINT ck_item_event_version_or_fence CHECK (((item_version IS NOT NULL) OR (pending_fence IS NOT NULL) OR (NOT ((stop_reason)::text IS DISTINCT FROM 'NO_RECORD'::text))))
);

CREATE VIEW public.artifact_contribution WITH (security_invoker = true) AS
    SELECT a.workspace_id, a.review_id, a.created_at, d.account_id, d.source_key
    FROM public.artifact a
    JOIN public.artifact_dependency d ON d.workspace_id=a.workspace_id AND d.artifact_id=a.id
    WHERE a.review_id IS NOT NULL;

REVOKE ALL ON public.artifact_contribution FROM hephaestus_app;
GRANT SELECT ON public.artifact_contribution TO hephaestus_app;

CREATE VIEW public.current_item WITH (security_invoker = true) AS
 SELECT i.workspace_id, i.id, a.connection_id, a.acting, i.server_id, i.kind FROM public.item i
 LEFT JOIN public.item_actor a ON a.workspace_id=i.workspace_id AND a.item_id=i.id
 WHERE i.removed_at IS NULL
   AND i.workspace_id = public.required_workspace();

REVOKE ALL ON public.current_item FROM hephaestus_app;
GRANT SELECT ON public.current_item TO hephaestus_app;

CREATE VIEW public.item_connection_view WITH (security_invoker = true) AS
    SELECT workspace_id, item_id, connection_id, parent_item_id
    FROM public.item_connection;

REVOKE ALL ON public.item_connection_view FROM hephaestus_app;
GRANT SELECT ON public.item_connection_view TO hephaestus_app;

-- When something happened to an item, also after its tool removed it or its connection ended.
CREATE VIEW public.item_event_view WITH (security_invoker = true) AS
    SELECT workspace_id, item_id, recorded_at FROM public.item_event;

REVOKE ALL ON public.item_event_view FROM hephaestus_app;
GRANT SELECT ON public.item_event_view TO hephaestus_app;

CREATE VIEW public.current_item_event WITH (security_invoker = true) AS
 SELECT e.workspace_id, i.connection_id, i.kind, e.id, e.item_id, e.item_version, e.name, e.found_by,
        e.recorded_at, e.occurred_at
 FROM public.current_item i
 JOIN public.item_event e ON e.workspace_id=i.workspace_id AND e.item_id=i.id
 WHERE i.acting;

REVOKE ALL ON public.current_item_event FROM hephaestus_app;
GRANT SELECT ON public.current_item_event TO hephaestus_app;

ALTER TABLE public.item ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.item_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.item_news (
    refused_reply_call varchar(64),
    delivery jsonb,
    delivery_id uuid,
    decided_at timestamptz,
    CONSTRAINT uk_item_news_delivery UNIQUE (workspace_id, delivery_id),
    item_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    n bigint NOT NULL,
    news_id text NOT NULL,
    what text NOT NULL,
    touches text[] NOT NULL,
    stops character varying(8) NOT NULL,
    by_session text,
    CONSTRAINT ck_item_news_delivery CHECK (jsonb_typeof(delivery) = 'object'),
    CONSTRAINT ck_item_news_stops CHECK (((stops)::text = ANY ((ARRAY['ALWAYS'::character varying, 'ONCE'::character varying, 'NEVER'::character varying])::text[])))
);

CREATE TABLE public.item_news_head (
    item_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    n bigint NOT NULL,
    revision text NOT NULL
);

CREATE TABLE public.jwt_signing_key (
    kid character varying(64) NOT NULL,
    algorithm character varying(16) DEFAULT 'ES256'::character varying NOT NULL,
    public_key_pem text NOT NULL,
    private_key_pem bytea NOT NULL,
    active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


CREATE TABLE public.llm_call_permit (
    organization_id bigint,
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
    CONSTRAINT ck_llm_call_permit_band CHECK ((((band)::text = ANY (ARRAY[('INTERACTIVE'::character varying)::text, ('BATCH'::character varying)::text, ('BACKGROUND'::character varying)::text])) AND ((workspace_id IS NOT NULL) OR ((band)::text = ANY (ARRAY[('BACKGROUND'::character varying)::text, ('INTERACTIVE'::character varying)::text]))))),
    CONSTRAINT ck_llm_call_permit_closed CHECK ((((state)::text = 'CLOSED'::text) = (closed_at IS NOT NULL))),
    CONSTRAINT ck_llm_call_permit_granted CHECK ((((state)::text = 'WAITING'::text) = (granted_at IS NULL))),
    CONSTRAINT ck_llm_call_permit_state CHECK (((state)::text = ANY (ARRAY[('WAITING'::character varying)::text, ('ACTIVE'::character varying)::text, ('CLOSED'::character varying)::text])))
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
    key_refused_at timestamp with time zone,
    CONSTRAINT ck_llm_connection_api_protocol CHECK (((api_protocol)::text = 'openai-completions'::text)),
    CONSTRAINT ck_llm_connection_auth_mode CHECK (((auth_mode)::text = ANY (ARRAY[('BEARER'::character varying)::text, ('API_KEY'::character varying)::text]))),
    CONSTRAINT ck_llm_connection_connection_platform CHECK (((connection_platform)::text = ANY (ARRAY[('ALIBABA_CLOUD'::character varying)::text, ('AWS_BEDROCK'::character varying)::text, ('AZURE'::character varying)::text, ('CLOUDFLARE_AI_GATEWAY'::character varying)::text, ('DEEPINFRA'::character varying)::text, ('FIREWORKS'::character varying)::text, ('GOOGLE_AI_STUDIO'::character varying)::text, ('GOOGLE_VERTEX'::character varying)::text, ('GROQ'::character varying)::text, ('LOGOS'::character varying)::text, ('NEBIUS'::character varying)::text, ('OLLAMA'::character varying)::text, ('OPENAI'::character varying)::text, ('OPENROUTER'::character varying)::text, ('TOGETHER_AI'::character varying)::text, ('VERCEL_AI_GATEWAY'::character varying)::text, ('VLLM'::character varying)::text])))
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
    image_tokens integer,
    CONSTRAINT ck_llm_model_image_tokens CHECK (((image_tokens >= 1) AND (image_tokens <= 512000))),
    CONSTRAINT ck_llm_model_brand CHECK (((brand)::text = ANY (ARRAY[('ANTHROPIC'::character varying)::text, ('COHERE'::character varying)::text, ('DEEPSEEK'::character varying)::text, ('GEMINI'::character varying)::text, ('GEMMA'::character varying)::text, ('META'::character varying)::text, ('MISTRAL'::character varying)::text, ('MOONSHOT'::character varying)::text, ('OPENAI'::character varying)::text, ('QWEN'::character varying)::text, ('XAI'::character varying)::text, ('Z_AI'::character varying)::text]))),
    CONSTRAINT ck_llm_model_operated_by CHECK (((operated_by)::text = ANY (ARRAY[('OWN_ORGANISATION'::character varying)::text, ('PROVIDER'::character varying)::text]))),
    CONSTRAINT ck_llm_model_reasoning_effort CHECK (((reasoning_effort)::text = ANY (ARRAY[('HIGH'::character varying)::text, ('LOW'::character varying)::text, ('MAX'::character varying)::text, ('MEDIUM'::character varying)::text, ('MINIMAL'::character varying)::text, ('NONE'::character varying)::text, ('XHIGH'::character varying)::text]))),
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

CREATE TABLE public.login_provider (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    server_id bigint NOT NULL,
    app_id uuid NOT NULL,
    id bigint NOT NULL,
    registration_id character varying(64) NOT NULL,
    type character varying(10) NOT NULL,
    display_name character varying(255) NOT NULL,
    base_url character varying(512) NOT NULL,
    enabled boolean NOT NULL,
    seeded_from_env boolean NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    identifier_claim character varying(64),
    CONSTRAINT ck_login_provider_type CHECK (((type)::text = ANY (ARRAY[('FIGMA'::character varying)::text, ('GITHUB'::character varying)::text, ('GITLAB'::character varying)::text, ('OIDC'::character varying)::text, ('OUTLINE'::character varying)::text, ('SLACK'::character varying)::text])))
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
    CONSTRAINT ck_mcp_client_grant_status CHECK (((status)::text = ANY (ARRAY[('ACTIVE'::character varying)::text, ('APPROVED'::character varying)::text, ('EXPIRED'::character varying)::text, ('PENDING'::character varying)::text, ('REFUSED'::character varying)::text, ('REVOKED'::character varying)::text])))
);

CREATE TABLE public.membership (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,
    role character varying(16) DEFAULT 'MEMBER'::character varying NOT NULL,
    hidden boolean DEFAULT false NOT NULL,
    review_selected boolean DEFAULT false NOT NULL,
    onboarding_seen_revision bigint,
    joined_at timestamp with time zone DEFAULT now(),
    left_at timestamp with time zone,
    role_source character varying(16) DEFAULT 'PROVIDER'::character varying NOT NULL,
    last_left_at timestamp with time zone,
    joined_directly boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_membership_dates CHECK (((left_at IS NULL) OR (left_at >= joined_at))),
    CONSTRAINT ck_membership_joined CHECK (((joined_at IS NOT NULL) OR (left_at IS NOT NULL))),
    CONSTRAINT ck_membership_owner_role_source CHECK ((((role)::text <> 'OWNER'::text) OR ((role_source)::text = 'PERSON'::text))),
    CONSTRAINT ck_membership_role CHECK (((role)::text = ANY (ARRAY[('OWNER'::character varying)::text, ('ADMIN'::character varying)::text, ('MEMBER'::character varying)::text]))),
    CONSTRAINT ck_membership_role_source CHECK (((role_source)::text = ANY (ARRAY[('PROVIDER'::character varying)::text, ('PERSON'::character varying)::text]))),
    CONSTRAINT ck_membership_seen_revision CHECK (((onboarding_seen_revision IS NULL) OR (onboarding_seen_revision >= 0)))
);

CREATE VIEW public.member_view WITH (security_invoker='true') AS
 SELECT workspace_id,
    account_id,
    hidden,
    joined_at,
    (left_at IS NULL) AS is_current,
    (joined_at IS NOT NULL) AS has_joined,
    review_selected
   FROM public.membership;

REVOKE ALL ON public.member_view FROM hephaestus_app;
GRANT SELECT ON public.member_view TO hephaestus_app;

COMMENT ON VIEW public.member_view IS 'The membership records of each workspace. Workspaces owns it. A new statement of another module reads it instead of the table membership. It includes people who left and contributors who never joined, so each statement names its workspace and chooses its rows. It gives no access decision and no lock.';

COMMENT ON COLUMN public.member_view.workspace_id IS 'The workspace that holds this record.';

COMMENT ON COLUMN public.member_view.account_id IS 'The account of the person.';

COMMENT ON COLUMN public.member_view.hidden IS 'The workspace hides the person from activity. This also applies to a person who left or never joined.';

COMMENT ON COLUMN public.member_view.joined_at IS 'The time when the person joined. Empty if the person never joined.';

COMMENT ON COLUMN public.member_view.is_current IS 'The person is a member now.';

COMMENT ON COLUMN public.member_view.has_joined IS 'The person joined the workspace at least once.';

CREATE TABLE public.plan_goal (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    words text,                                                -- empty only if the goal names an outcome
    workspace_id bigint,                                       -- where it was written; stays when the workspace is deleted, so that the goal shows in no other one
    everywhere boolean DEFAULT false NOT NULL,                 -- the person said that every workspace may use it
    outcome_id bigint,
    outcome_chosen_as text,                                    -- its name when the person chose it
    outcome_kind varchar(32) NOT NULL DEFAULT 'OUTCOME' CONSTRAINT ck_plan_goal_kind CHECK (outcome_kind = 'OUTCOME'),
    started_by text NOT NULL,
    state text NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_plan_goal_chosen_as CHECK ((outcome_chosen_as IS NULL) = (outcome_id IS NULL) AND outcome_chosen_as ~ '[^[:space:]]'),
    CONSTRAINT ck_plan_goal_outcome CHECK (outcome_id IS NULL OR (workspace_id IS NOT NULL AND NOT everywhere)),
    CONSTRAINT ck_plan_goal_named CHECK (words IS NOT NULL OR outcome_id IS NOT NULL),
    CONSTRAINT ck_plan_goal_revision CHECK ((revision > 0)),
    CONSTRAINT ck_plan_goal_started_by CHECK ((started_by = ANY (ARRAY['PERSON'::text, 'HEPHAESTUS'::text]))),
    CONSTRAINT ck_plan_goal_state CHECK ((state = ANY (ARRAY['ACTIVE'::text, 'REACHED'::text, 'ENDED'::text]))),
    CONSTRAINT ck_plan_goal_words CHECK ((words ~ '[^[:space:]]'::text))
);
CREATE TABLE public.plan_program (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    draft jsonb NOT NULL,
    author_id bigint,
    revision bigint NOT NULL,
    audience character varying(16) NOT NULL,
    published_version integer,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_plan_program_audience CHECK (((audience)::text = ANY ((ARRAY['WORKSPACE'::character varying, 'NAMED_PEOPLE'::character varying])::text[]))),
    CONSTRAINT ck_plan_program_draft CHECK ((jsonb_typeof(draft) = 'object'::text))
);

CREATE TABLE public.plan_program_person (
    program_id uuid NOT NULL,
    role character varying(16) NOT NULL,
    account_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    created_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_plan_program_person_role CHECK (((role)::text = ANY ((ARRAY['AUDIENCE'::character varying, 'CONTACT'::character varying, 'PUBLISHER'::character varying])::text[])))
);

CREATE TABLE public.plan_program_version (
    program_id uuid NOT NULL,
    number integer NOT NULL,
    workspace_id bigint NOT NULL,
    document jsonb NOT NULL,
    author_id bigint,
    published_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_plan_program_version_document CHECK ((jsonb_typeof(document) = 'object'::text)),
    CONSTRAINT ck_plan_program_version_number CHECK ((number > 0))
);

CREATE TABLE public.plan_step (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    program_id uuid NOT NULL,
    step_key character varying(64) NOT NULL,
    days_later integer NOT NULL,
    left_out boolean NOT NULL,
    done_at timestamp(6) with time zone,
    CONSTRAINT ck_plan_step_change CHECK ((left_out OR (done_at IS NOT NULL) OR (days_later > 0))),
    CONSTRAINT ck_plan_step_days CHECK (((days_later >= 0) AND (days_later <= 365)))
);

CREATE TABLE public.notice (
    workspace_id bigint NOT NULL,
    tool character varying(48) NOT NULL,
    cause character varying(48) NOT NULL,
    action character varying(48) NOT NULL,
    closed_at timestamp(6) with time zone,
    connection_id bigint NOT NULL,
    opened_at timestamp(6) with time zone NOT NULL,
    revision bigint NOT NULL,
    CONSTRAINT ck_notice_action CHECK (((action)::text = ANY ((ARRAY['REPLACE_TOKEN'::character varying, 'RECONNECT'::character varying, 'RESTORE_AT_PROVIDER'::character varying, 'GRANT_WEBHOOK_ACCESS'::character varying, 'ASK_OPERATOR'::character varying])::text[]))),
    CONSTRAINT ck_notice_cause CHECK (((cause)::text = ANY ((ARRAY['CREDENTIAL_UNREADABLE'::character varying, 'PROVIDER_SUSPENDED'::character varying, 'PROVIDER_REFUSED'::character varying, 'CREDENTIAL_REFUSED'::character varying, 'CREDENTIAL_SHARED'::character varying, 'CREDENTIAL_EXPIRING'::character varying, 'WEBHOOK_UNAVAILABLE'::character varying, 'WEBHOOK_AT_OTHER_ADDRESS'::character varying, 'WEBHOOK_CONNECTION_ERROR'::character varying, 'WEBHOOK_HTTP_ERROR'::character varying])::text[]))),
    CONSTRAINT ck_notice_tool CHECK (((tool)::text = ANY ((ARRAY['GITHUB'::character varying, 'GITLAB'::character varying, 'SLACK'::character varying, 'OUTLINE'::character varying, 'FIGMA'::character varying])::text[])))
);

CREATE TABLE public.notification_subscription (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    enabled boolean NOT NULL,
    decided_at timestamp(6) with time zone NOT NULL,
    kind character varying(32) NOT NULL,
    unsubscribe_token_hash character varying(64) NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_notification_subscription_kind CHECK (((kind)::text = ANY (ARRAY[('WORKSPACE_ALERTS'::character varying)::text])))
);

ALTER TABLE public.notification_subscription ENABLE ROW LEVEL SECURITY;
CREATE POLICY notification_subscription_owner ON public.notification_subscription TO hephaestus_app
    USING (account_id = (SELECT public.required_account()))
    WITH CHECK (account_id = (SELECT public.required_account()));

CREATE FUNCTION public.unsubscribe_email(p_token text) RETURNS bigint
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    UPDATE public.notification_subscription
       SET enabled = false, version = version + 1,
           decided_at = greatest(clock_timestamp(), decided_at + interval '1 microsecond')
     WHERE enabled AND unsubscribe_token_hash = encode(sha256(convert_to(p_token, 'UTF8')), 'hex')
    RETURNING account_id
    $$;
COMMENT ON FUNCTION public.unsubscribe_email(text) IS
    'Runs without an organization: the link of an email has no session, and only its token finds the subscription.';

REVOKE ALL ON FUNCTION public.unsubscribe_email(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.unsubscribe_email(text) TO hephaestus_app;

CREATE TABLE public.oauth_state_nonce (
    nonce character varying(32) NOT NULL,
    workspace_id bigint NOT NULL,
    kind character varying(48) NOT NULL,
    issued_at timestamp with time zone NOT NULL,
    consumed_at timestamp with time zone,
    actor_account_id bigint,
    connection_id bigint,
    lifecycle_generation bigint NOT NULL,
    CONSTRAINT ck_oauth_state_nonce_kind CHECK (((kind)::text = ANY ((ARRAY['FIGMA'::character varying, 'GITHUB'::character varying, 'SLACK'::character varying])::text[])))
);

CREATE TABLE public.operator_statement (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    name character varying(200),
    statement_url character varying(2000),
    support_resources character varying(4000),
    revision uuid DEFAULT gen_random_uuid() NOT NULL,
    CONSTRAINT ck_operator_statement_not_blank CHECK ((((name)::text ~ '\S'::text) AND ((statement_url)::text ~ '\S'::text) AND ((support_resources)::text ~ '\S'::text)))
);

CREATE TABLE public.own_note (
    id uuid NOT NULL,
    account_id bigint NOT NULL,
    text text NOT NULL,
    revision bigint NOT NULL,
    joined_ids uuid[] DEFAULT '{}'::uuid[] NOT NULL,
    CONSTRAINT ck_own_note_revision CHECK ((revision > 0)),
    CONSTRAINT ck_own_note_text CHECK ((text ~ '[^[:space:]]'::text))
);

CREATE TABLE public.passkey_challenge (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    id uuid NOT NULL,
    expires_at timestamp(6) with time zone NOT NULL,
    options_json text NOT NULL,
    purpose character varying(16) NOT NULL,
    token_id uuid NOT NULL,
    account_id bigint,
    CONSTRAINT ck_passkey_challenge_account CHECK ((((purpose)::text = 'SIGN_IN'::text) = (account_id IS NULL)))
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

CREATE TABLE public.person_data_request (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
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
    open_writes_bound xid8,
    selected_again_at timestamp(6) with time zone,
    listed_copies_json text,
    notice_address text,
    copies_unconfirmed boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_person_data_request_notice_address CHECK (((notice_address IS NULL) OR ((state)::text = ANY (ARRAY[('ERASING'::character varying)::text, ('FAILED'::character varying)::text])))),
    CONSTRAINT ck_person_data_request_state CHECK (((state)::text = ANY (ARRAY[('PREVIEW'::character varying)::text, ('ERASING'::character varying)::text, ('FAILED'::character varying)::text, ('COMPLETE'::character varying)::text, ('EXPIRED'::character varying)::text]))),
    CONSTRAINT ck_person_data_request_waiting_for CHECK (((waiting_for)::text = ANY ((ARRAY['SLACK_REPLY_DELETION'::character varying, 'OPEN_WRITES'::character varying])::text[])))
);

CREATE TABLE public.person_quiet (
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,
    moment_id uuid NOT NULL UNIQUE
);

CREATE VIEW public.person_view WITH (security_invoker='true') AS
 SELECT i.server_id,
    i.provider_team_id,
    i.provider_user_key,
    i.account_id,
    ( SELECT p.outline_origin
           FROM public.integration_server p
          WHERE ((p.id = i.server_id) AND ((p.type)::text = 'OUTLINE'::text))) AS outline_origin,
    (EXISTS ( SELECT 1
           FROM public.account a
          WHERE ((a.id = i.account_id) AND ((a.ai_choice)::text = 'NO_AI'::text)))) AS refuses_ai,
    false AS refuses_records,
    (i.disabled_at IS NULL) AS link_stands
   FROM public.identity i
UNION ALL
 SELECT r.server_id,
    r.provider_team_id,
    r.provider_user_key,
    NULL::bigint AS account_id,
    ( SELECT p.outline_origin
           FROM public.integration_server p
          WHERE ((p.id = r.server_id) AND ((p.type)::text = 'OUTLINE'::text))) AS outline_origin,
    false AS refuses_ai,
    ((r.kind)::text = 'ERASED'::text) AS refuses_records,
    false AS link_stands
   FROM public.identity_restriction r;

COMMENT ON VIEW public.person_view IS 'What Accounts answers about a provider identity. One identity can have several rows, and a refusal in one row counts. An identity without a row has no answer. Accounts owns it. A statement of another module reads it instead of the tables account, identity, identity_provider and identity_restriction.';

COMMENT ON COLUMN public.person_view.account_id IS 'The account that the identity belongs to, also after the person removed the link. Empty if the answer has no account.';

COMMENT ON COLUMN public.person_view.outline_origin IS 'The Outline server of the identity. Empty for every other tool.';

COMMENT ON COLUMN public.person_view.refuses_ai IS 'The person chose that AI does not read their text.';

COMMENT ON COLUMN public.person_view.refuses_records IS 'Nothing new about the identity may be recorded, because the person was erased. For an Outline identity, a row without a team counts at every team.';

COMMENT ON COLUMN public.person_view.link_stands IS 'The person did not remove the link, so the identity belongs to the account now. False if the answer has no account. A statement that must also find ended links, such as one about AI, does not filter by it.';

CREATE TABLE public.personal_model_assignment (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    tier character varying(16) NOT NULL,
    changed_at timestamp with time zone NOT NULL,
    llm_model_id bigint NOT NULL,
    CONSTRAINT ck_personal_model_assignment_tier CHECK (((tier)::text = ANY (ARRAY[('CLOUD'::character varying)::text, ('IN_HOUSE'::character varying)::text, ('UNDECLARED'::character varying)::text]))),
    CONSTRAINT ck_personal_model_assignment_tier_declared CHECK (((tier)::text <> 'UNDECLARED'::text))
);

CREATE TABLE public.privacy_journal (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    id bigint NOT NULL,
    recorded_at timestamp(6) with time zone DEFAULT clock_timestamp() NOT NULL,
    entry_id uuid NOT NULL,
    kind character varying(32) NOT NULL,
    refs jsonb NOT NULL,
    id_marks jsonb,
    shipped_at timestamp(6) with time zone,
    retention_observed_at timestamp(6) with time zone,
    requires_shipping boolean DEFAULT false NOT NULL,
    erasure_request_id uuid,
    shipping_attempted_at timestamp(6) with time zone,
    CONSTRAINT ck_privacy_journal_kind CHECK (((kind)::text = ANY ((ARRAY['ACCOUNT_ERASED'::character varying, 'PERSON_ERASED'::character varying, 'WORKSPACE_PURGED'::character varying, 'ORGANIZATION_ERASED'::character varying, 'WORKSPACE_DELETION_REQUESTED'::character varying, 'CONNECTION_REMOVED'::character varying, 'CONNECTION_KEPT'::character varying, 'CONNECTION_ERASED'::character varying, 'COLLECTION_ERASED'::character varying, 'NAMESPACE_ERASED'::character varying, 'CONVERSATION_DELETED'::character varying, 'SLACK_CHANNEL_ERASED'::character varying, 'SLACK_MESSAGE_CHANGED'::character varying, 'SLACK_PARTICIPANT_WITHDRAWN'::character varying, 'REPOSITORY_REMOVED'::character varying, 'RECORD_DELETED'::character varying, 'MEMBERSHIP_ENDED'::character varying, 'ACCOUNT_SUSPENDED'::character varying, 'SESSION_REVOKED'::character varying, 'CONSENT_WITHDRAWN'::character varying, 'LOGIN_PROVIDER_DELETED'::character varying, 'AI_CHOICE_NARROWED'::character varying])::text[]))),
    CONSTRAINT ck_privacy_journal_id_marks CHECK (id_marks IS NULL OR jsonb_typeof(id_marks) = 'object'),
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
    id uuid CONSTRAINT problem_id_not_null1 NOT NULL,
    workspace_id bigint CONSTRAINT problem_workspace_id_not_null1 NOT NULL,
    item_id bigint NOT NULL,
    practice_id bigint NOT NULL,
    about_account_id bigint,
    about_role character varying(32),
    key text NOT NULL,
    CONSTRAINT ck_problem_about CHECK (((about_account_id IS NULL) = (about_role IS NULL))),
    CONSTRAINT ck_problem_key CHECK ((btrim(key) <> ''::text))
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
    organization_id bigint NOT NULL DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint,
    id bigint NOT NULL,
    workspace_id bigint,
    provider character varying(16) NOT NULL,
    subject character varying(512) NOT NULL,
    scope_key character varying(600) NOT NULL,
    delivery_key character varying(255) NOT NULL,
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
    transient_since timestamp(6) with time zone,
    handler_key character varying(550),
    lock_wait_started_at timestamp with time zone,
    credential_wait_started_at timestamp with time zone,
    server_id bigint,
    source_server_url character varying(2048),
    sender jsonb,
    about text[] DEFAULT '{}'::text[] NOT NULL,
    trace_context jsonb,
    connection_id bigint,
    unanswered character varying(32),
    closed_at timestamp(6) with time zone,
    close_reason character varying(16),
    closed_by bigint,
    CONSTRAINT ck_provider_event_unanswered CHECK (unanswered IS NULL OR (state = 'DONE' AND unanswered IN ('RESTORE_HOLD', 'TOO_LATE', 'OLD_VERSION', 'NOT_LINKED', 'NOT_AVAILABLE', 'BEFORE_CONNECTION', 'INSULT', 'TOOL_UNREACHABLE', 'OFF_FOR_ORGANIZATION', 'OFF_FOR_WORKSPACE', 'OFF_FOR_CONNECTION'))),
    CONSTRAINT ck_provider_event_closed CHECK ((closed_at IS NULL) = (close_reason IS NULL)
        AND (closed_at IS NULL OR state = 'DEAD') AND (closed_by IS NULL OR closed_at IS NOT NULL)),
    CONSTRAINT ck_provider_event_close_reason CHECK (close_reason IN ('HANDLED', 'OUTDATED', 'NOT_NEEDED')),
    CONSTRAINT ck_provider_event_counts CHECK (((attempt >= 0) AND (failures >= 0) AND (lease_epoch >= 0))),
    CONSTRAINT ck_provider_event_dead CHECK ((((state)::text = 'DEAD'::text) = (error_class IS NOT NULL))),
    CONSTRAINT ck_provider_event_ended CHECK ((((state)::text = ANY (ARRAY[('DONE'::character varying)::text, ('DEAD'::character varying)::text])) = (ended_at IS NOT NULL))),
    CONSTRAINT ck_provider_event_leased CHECK ((((state)::text = 'LEASED'::text) = (leased_until IS NOT NULL))),
    CONSTRAINT ck_provider_event_provider CHECK (((provider)::text = ANY (ARRAY[('figma'::character varying)::text, ('github'::character varying)::text, ('gitlab'::character varying)::text, ('outline'::character varying)::text, ('slack'::character varying)::text]))),
    CONSTRAINT ck_provider_event_sender_shape CHECK (((sender IS NULL) OR (jsonb_typeof(sender) = 'object'::text))),
    CONSTRAINT ck_provider_event_state CHECK (((state)::text = ANY (ARRAY[('QUEUED'::character varying)::text, ('LEASED'::character varying)::text, ('DONE'::character varying)::text, ('DEAD'::character varying)::text]))),
    CONSTRAINT ck_provider_event_trace_context_shape CHECK (((trace_context IS NULL) OR (jsonb_typeof(trace_context) = 'object'::text)))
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

CREATE TABLE public.provider_resource_operation (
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
    CONSTRAINT ck_provider_resource_operation_kind CHECK ((((kind)::text COLLATE "C") ~ '^[A-Z][A-Z0-9_]{0,15}$'::text)),
    CONSTRAINT ck_provider_resource_operation_resource_type CHECK (((resource_type)::text = ANY ((ARRAY['BOT_TOKEN'::character varying, 'BOT_USER'::character varying, 'GROUP_HOOK'::character varying, 'INSTALLATION'::character varying, 'PROJECT_HOOK'::character varying, 'REGISTRATION'::character varying, 'SUBSCRIPTION'::character varying])::text[]))),
    CONSTRAINT ck_provider_resource_operation_state CHECK (((state)::text = ANY (ARRAY[('REGISTERING'::character varying)::text, ('PENDING'::character varying)::text, ('CHECKING'::character varying)::text, ('DISPATCHING'::character varying)::text, ('AWAITING_CONFIRMATION'::character varying)::text, ('NEEDS_AUTHORIZATION'::character varying)::text, ('CONFIRMATION_REQUIRED'::character varying)::text])))
);

CREATE TABLE public.provider_resource_operation_owner (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    operation_id uuid NOT NULL,
    credentials_generation bigint CONSTRAINT provider_resource_operation_owner_credentials_generati_not_null NOT NULL,
    lifecycle_generation bigint NOT NULL,
    connection_version bigint NOT NULL
);

CREATE TABLE public.public_usage_policy (
    id bigint NOT NULL,
    public_usage_allowed boolean NOT NULL,
    CONSTRAINT ck_public_usage_policy_one CHECK ((id = 1))
);

CREATE TABLE public.restore_barrier (
    id smallint NOT NULL,
    held_since timestamp with time zone,
    lifted_at timestamp with time zone,
    lift_counts jsonb,
    raised_for_restore_point timestamp with time zone,
    CONSTRAINT ck_restore_barrier_counts CHECK ((((lift_counts IS NULL) OR (jsonb_typeof(lift_counts) = 'object'::text)) AND ((lifted_at IS NULL) OR (lift_counts IS NOT NULL)))),
    CONSTRAINT ck_restore_barrier_lift CHECK (((lifted_at IS NULL) OR (held_since IS NOT NULL))),
    CONSTRAINT ck_restore_barrier_one CHECK ((id = 1))
);

COMMENT ON COLUMN public.restore_barrier.raised_for_restore_point IS 'The database_restore.restore_point of the recovery that raised this barrier; null for a hold that an admin raised.';

CREATE TABLE public.restore_target_read (
    workspace_id bigint NOT NULL,
    provider_target text NOT NULL,
    barrier_held_since timestamp with time zone NOT NULL,
    read_at timestamp with time zone NOT NULL
);

CREATE TABLE public.review_check (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    practice_id bigint NOT NULL,
    practice_version_id bigint,
    item_id bigint NOT NULL,
    revision text,
    about_account_id bigint,
    outcome character varying(24) NOT NULL,
    summary text,
    explanation text,
    recorded_at timestamp with time zone NOT NULL,
    source_kinds text[],
    item_kind character varying(64) NOT NULL,
    evidence_copy_id uuid,
    facts jsonb,
    about_role character varying(32),
    target_id uuid,
    workflow_key character varying(64),
    workflow_version_id bigint,
    warrants jsonb,
    example_note text,
    replaced_at timestamp with time zone,
    CONSTRAINT ck_result_about CHECK (((about_account_id IS NULL) = (about_role IS NULL))),
    CONSTRAINT ck_result_bound_version CHECK ((((practice_version_id IS NOT NULL) AND (revision IS NOT NULL)))),
    CONSTRAINT ck_check_facts_type CHECK (((facts IS NULL) OR (jsonb_typeof(facts) = 'object'::text))),
    CONSTRAINT ck_result_inapplicability CHECK (((COALESCE((jsonb_typeof((warrants -> 'inapplicability'::text)) = 'object'::text), false) = ((outcome)::text = 'DOES_NOT_APPLY'::text)))),
    CONSTRAINT ck_result_open_questions CHECK ((((outcome)::text = 'NOT_MET'::text) OR (COALESCE(jsonb_path_exists(warrants, 'strict $."openQuestions"[0]'::jsonpath, '{}'::jsonb, true), false) = ((outcome)::text = 'COULD_NOT_DETERMINE'::text)))),
    CONSTRAINT ck_result_outcome CHECK (((outcome)::text = ANY (ARRAY[('MET'::character varying)::text, ('NOT_MET'::character varying)::text, ('DOES_NOT_APPLY'::character varying)::text, ('COULD_NOT_DETERMINE'::character varying)::text]))),
    CONSTRAINT ck_result_replaced_at CHECK ((replaced_at >= recorded_at)),
    CONSTRAINT ck_result_summary CHECK ((((outcome)::text = 'MET'::text) OR ((summary IS NOT NULL) AND (btrim(summary) <> ''::text)))),
    CONSTRAINT ck_result_warrants CHECK (((warrants IS NULL) OR (jsonb_typeof(warrants) = 'object'::text))),
    CONSTRAINT ck_result_workflow CHECK (((workflow_key IS NULL) = (workflow_version_id IS NULL)))
);

CREATE TABLE public.check_mark (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    check_id uuid NOT NULL,
    kind character varying(16) DEFAULT 'INCORRECT'::character varying NOT NULL,
    reason character varying(500) NOT NULL,
    created_by_id bigint,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    removed_by_id bigint,
    removed_at timestamp with time zone,
    removal_reason character varying(500),
    CONSTRAINT ck_check_mark_dates CHECK (((removed_at IS NULL) OR (removed_at >= created_at))),
    CONSTRAINT ck_check_mark_kind CHECK (((kind)::text = ANY (ARRAY[('INCORRECT'::character varying)::text, ('ACCEPTED'::character varying)::text]))),
    CONSTRAINT ck_check_mark_reason CHECK ((btrim((reason)::text) <> ''::text)),
    CONSTRAINT ck_check_mark_removed CHECK ((((removed_at IS NULL) = (removal_reason IS NULL)) AND ((removal_reason IS NULL) OR (btrim((removal_reason)::text) <> ''::text))))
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
    rollout_revision bigint DEFAULT 0 NOT NULL,
    ordered_at timestamp with time zone NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    admitted_at timestamp with time zone,
    completed_at timestamp with time zone,
    report jsonb,
    request_key uuid,
    request_digest character varying(64),
    checks jsonb DEFAULT '{}'::jsonb NOT NULL,
    cancel_requested boolean DEFAULT false NOT NULL,
    version_kind character varying(24),
    audience character varying(16),
    sealed_at timestamp(6) with time zone,
    item_kind character varying(64) NOT NULL,
    engine_build character varying(64),
    saved_case_id uuid,
    work_feedback_at timestamp with time zone,
    runtime_pin jsonb,
    runtime_manifest_id uuid,
    cause_source character varying(16),
    cause_id character varying(512),
    cause_root character varying(512),
    question text,
    question_sources jsonb,
    CONSTRAINT ck_review_audience CHECK (((audience)::text = ANY ((ARRAY['OPERATIONAL'::character varying, 'BOARD'::character varying, 'PERSONAL'::character varying])::text[]))),
    CONSTRAINT ck_review_audience_board CHECK ((((audience)::text = 'BOARD'::text) = ((version_kind)::text = 'SUBMITTED_VERSION'::text))),
    CONSTRAINT ck_review_audience_required CHECK (((audience IS NOT NULL) AND (version_kind IS NOT NULL))),
    CONSTRAINT ck_review_cause CHECK ((((cause_source IS NULL) = (cause_id IS NULL)) AND ((cause_source)::text = ANY ((ARRAY['EVENT'::character varying, 'SCHEDULE'::character varying, 'PERSON'::character varying, 'SESSION'::character varying, 'TASK'::character varying, 'MESSAGE'::character varying, 'VERSION'::character varying, 'RELEASE'::character varying])::text[])))),
    CONSTRAINT ck_review_checks CHECK ((jsonb_typeof(checks) = 'object'::text)),
    CONSTRAINT ck_review_completed CHECK ((((status)::text = ANY (ARRAY[('COMPLETE'::character varying)::text, ('PARTIAL'::character varying)::text, ('FAILED'::character varying)::text, ('CANCELLED'::character varying)::text])) = (completed_at IS NOT NULL))),
    CONSTRAINT ck_review_kind CHECK (((kind)::text = ANY ((ARRAY['ITEM'::character varying, 'TRIAL'::character varying])::text[]))),
    CONSTRAINT ck_review_origin CHECK (((origin)::text = ANY (ARRAY[('EVENT'::character varying)::text, ('REQUEST'::character varying)::text, ('BACKFILL'::character varying)::text, ('SCHEDULE'::character varying)::text, ('TRIAL'::character varying)::text]))),
    CONSTRAINT ck_review_origin_links CHECK ((((event_id IS NULL) OR ((origin)::text = 'EVENT'::text)) AND ((batch_id IS NULL) OR ((origin)::text = ANY (ARRAY[('BACKFILL'::character varying)::text, ('SCHEDULE'::character varying)::text]))) AND ((requested_by_id IS NULL) OR ((origin)::text = ANY (ARRAY[('REQUEST'::character varying)::text, ('TRIAL'::character varying)::text]))))),
    CONSTRAINT ck_review_question CHECK (((question IS NOT NULL) OR (question_sources IS NULL))),
    CONSTRAINT ck_review_question_sources CHECK ((jsonb_typeof(question_sources) = 'array'::text)),
    CONSTRAINT ck_review_reason CHECK ((((status)::text = ANY (ARRAY[('PARTIAL'::character varying)::text, ('FAILED'::character varying)::text, ('CANCELLED'::character varying)::text])) = (stop_reason IS NOT NULL))),
    CONSTRAINT ck_review_report CHECK (((report IS NULL) OR (((kind)::text = 'TRIAL'::text) AND (jsonb_typeof(report) = 'object'::text)))),
    CONSTRAINT ck_review_request_digest CHECK (((request_digest IS NULL) OR ((request_digest)::text ~ '^[0-9a-f]{64}$'::text))),
    CONSTRAINT ck_review_request_pair CHECK (((request_key IS NULL) = (request_digest IS NULL))),
    CONSTRAINT ck_review_runtime_pin CHECK ((jsonb_typeof(runtime_pin) = 'object'::text)),
    CONSTRAINT ck_review_saved_case CHECK (((saved_case_id IS NULL) OR (((kind)::text = 'TRIAL'::text) AND ((origin)::text = 'TRIAL'::text)))),
    CONSTRAINT ck_review_status CHECK (((status)::text = ANY (ARRAY[('QUEUED'::character varying)::text, ('RUNNING'::character varying)::text, ('COMPLETE'::character varying)::text, ('PARTIAL'::character varying)::text, ('FAILED'::character varying)::text, ('CANCELLED'::character varying)::text]))),
    CONSTRAINT ck_review_stop_reason CHECK (((stop_reason)::text = ANY ((ARRAY['TIMED_OUT'::character varying, 'EXECUTION_FAILED'::character varying, 'PREPARATION_FAILED'::character varying, 'PROCESSING_FAILED'::character varying, 'PERSON_DATA_ERASED'::character varying, 'STALE_ROLLOUT_REVISION'::character varying, 'CANCELLED_BY_ADMIN'::character varying, 'REPLACED'::character varying, 'EXECUTION_INCOMPLETE'::character varying, 'READINESS_REFUSED'::character varying, 'BUDGET'::character varying, 'DEADLINE'::character varying, 'CANCELLED'::character varying, 'RESTORE_HOLD'::character varying, 'MODEL_UNAVAILABLE'::character varying, 'CONTRACT_CHANGED'::character varying, 'NO_SANDBOX_ROOM'::character varying, 'COMPOSITION_UNCONFIRMED'::character varying, 'PROVIDER_UNAVAILABLE'::character varying, 'EVIDENCE_TOO_LARGE'::character varying, 'SOURCES_MOVED'::character varying, 'NOT_RUN'::character varying, 'AUTHORITY_CHANGED'::character varying, 'BOARD_REVIEWS_OFF'::character varying, 'PERSON_ATTRIBUTION_UNKNOWN'::character varying, 'PRACTICES_DISABLED'::character varying, 'LINKED_WORK_NOT_ACCESSIBLE'::character varying, 'CALL_UNKNOWN'::character varying, 'WORKFLOW_FAILED'::character varying, 'EVIDENCE_NOT_READ'::character varying, 'ENGINE_CHANGED'::character varying, 'CHECK_WITHHELD'::character varying])::text[]))),
    CONSTRAINT ck_review_trial_kind CHECK ((((kind)::text = 'TRIAL'::text) = ((origin)::text = 'TRIAL'::text))),
    CONSTRAINT ck_review_version_kind CHECK (((version_kind)::text = ANY ((ARRAY['ITEM_REVISION'::character varying, 'SUBMITTED_VERSION'::character varying])::text[])))
);

CREATE VIEW public.review_subject WITH (security_invoker = true) AS
 SELECT workspace_id, id, item_id, item_kind, kind, audience FROM public.review;

REVOKE ALL ON public.review_subject FROM hephaestus_app;
GRANT SELECT ON public.review_subject TO hephaestus_app;

CREATE TABLE public.review_assignment (
    start_attempts integer DEFAULT 0 NOT NULL CHECK (start_attempts >= 0),
    run_id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    workflow_version jsonb NOT NULL,
    dependencies jsonb NOT NULL,
    queued_at timestamp(6) with time zone NOT NULL,
    last_start_attempt_at timestamp(6) with time zone,
    start_ack_at timestamp(6) with time zone,
    ended_at timestamp(6) with time zone,
    last_position bigint NOT NULL,
    earlier_run_id uuid,
    signals jsonb,
    start_digest character varying(64),
    told_correction_ids uuid[],
    result_digest character varying(64),
    outcome text,
    CONSTRAINT ck_review_assignment_dependencies CHECK ((jsonb_typeof(dependencies) = 'array'::text)),
    CONSTRAINT ck_review_assignment_signals CHECK (jsonb_typeof(signals) = 'array'),
    CONSTRAINT ck_review_assignment_workflow_version CHECK ((jsonb_typeof(workflow_version) = 'object'::text))
);

CREATE TABLE public.review_batch (
    id uuid NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    workspace_id bigint NOT NULL,
    kind character varying(64) NOT NULL,
    origin character varying(16) DEFAULT 'BACKFILL'::character varying NOT NULL,
    schedule_id uuid,
    from_at timestamp with time zone NOT NULL,
    to_at timestamp with time zone NOT NULL,
    status character varying(24) DEFAULT 'AWAITING_CONFIRMATION'::character varying NOT NULL,
    pause_reason character varying(32),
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
    request_digest character varying(64),
    request_key uuid,
    skip_reason_counts jsonb DEFAULT '{}'::jsonb NOT NULL,
    CONSTRAINT ck_review_batch_cost CHECK (((estimated_cost_usd IS NULL) OR (estimated_cost_usd >= (0)::numeric))),
    CONSTRAINT ck_review_batch_counts CHECK (((estimated_items >= 0) AND (submitted_count >= 0) AND (skipped_count >= 0) AND (failed_count >= 0))),
    CONSTRAINT ck_review_batch_kind CHECK (((kind)::text ~ '^[a-z][a-z0-9_]*([.][a-z][a-z0-9_]*)?$'::text)),
    CONSTRAINT ck_review_batch_origin CHECK (((origin)::text = ANY (ARRAY[('BACKFILL'::character varying)::text, ('SCHEDULE'::character varying)::text]))),
    CONSTRAINT ck_review_batch_origin_link CHECK (((schedule_id IS NULL) OR ((origin)::text = 'SCHEDULE'::text))),
    CONSTRAINT ck_review_batch_pause CHECK ((((status)::text = 'PAUSED'::text) = (pause_reason IS NOT NULL))),
    CONSTRAINT ck_review_batch_pause_reason CHECK (((pause_reason IS NULL) OR ((pause_reason)::text = ANY (ARRAY[('BUDGET_EXHAUSTED'::character varying)::text, ('REVIEW_MODEL_UNBOUND'::character varying)::text, ('WORKSPACE_UNAVAILABLE'::character varying)::text, ('PAUSED_BY_ADMIN'::character varying)::text])))),
    CONSTRAINT ck_review_batch_skip_reason_counts CHECK (
CASE
    WHEN (jsonb_typeof(skip_reason_counts) = 'object'::text) THEN (((skip_reason_counts - ARRAY['BOT_AUTHOR'::text, 'GATE_WITHHELD'::text, 'ITEM_INELIGIBLE'::text, 'ITEM_NOT_VISIBLE'::text, 'NO_ACTIVE_PRACTICE'::text, 'OUT_OF_REVIEW_SCOPE'::text, 'PRACTICES_DISABLED'::text, 'REQUEST_CONFLICT'::text, 'SOURCE_UNAVAILABLE'::text]) = '{}'::jsonb) AND (NOT jsonb_path_exists(skip_reason_counts, 'strict $.*?(((@.type() != "number" || @ < 1) || @ > 2147483647) || @ != @.floor())'::jsonpath)))
    ELSE false
END),
    CONSTRAINT ck_review_batch_status CHECK (((status)::text = ANY ((ARRAY['AWAITING_CONFIRMATION'::character varying, 'RUNNING'::character varying, 'PAUSED'::character varying, 'COMPLETED'::character varying, 'CANCELLED'::character varying])::text[]))),
    CONSTRAINT ck_review_batch_version CHECK ((version >= 0)),
    CONSTRAINT ck_review_batch_window CHECK ((from_at < to_at))
);

CREATE TABLE public.review_batch_target (
    batch_id uuid NOT NULL,
    item_id bigint NOT NULL,
    workspace_id bigint NOT NULL
);

CREATE TABLE public.review_item (
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    practice_id bigint NOT NULL,
    item_id bigint NOT NULL,
    item_version text,
    state character varying(16) DEFAULT 'LISTED'::character varying NOT NULL,
    job_id uuid,
    attempted_at timestamp with time zone,
    reason character varying(128),
    detail jsonb,
    item_kind character varying(64) NOT NULL,
    evidence_copy_id uuid,
    CONSTRAINT ck_review_item_detail CHECK (((detail IS NULL) OR ((jsonb_typeof(detail) = 'object'::text) AND (octet_length((detail)::text) <= 8192)))),
    CONSTRAINT ck_review_item_reason CHECK (((((state)::text = 'WITHHELD'::text) = (reason IS NOT NULL)) AND ((reason IS NULL) OR (btrim((reason)::text) <> ''::text)))),
    CONSTRAINT ck_review_item_state CHECK (((state)::text = ANY ((ARRAY['LISTED'::character varying, 'JUDGED'::character varying, 'WITHHELD'::character varying, 'TRIED'::character varying])::text[]))),
    CONSTRAINT ck_review_item_version CHECK (((item_version IS NULL) OR ((btrim(item_version) <> ''::text) AND (length(item_version) <= 1024))))
);

CREATE TABLE public.review_item_copied_identity (
    id bigint NOT NULL,
    item_id bigint NOT NULL,
    practice_id bigint NOT NULL,
    server_id bigint NOT NULL,
    provider_type character varying(16) NOT NULL,
    review_id uuid NOT NULL,
    subject character varying(255) NOT NULL,
    team_id character varying(255),
    workspace_id bigint NOT NULL,
    only_named boolean DEFAULT false NOT NULL,
    made_change boolean,
    CONSTRAINT ck_review_item_copied_identity_provider CHECK (((provider_type)::text = ANY (ARRAY[('GITHUB'::character varying)::text, ('GITLAB'::character varying)::text, ('SLACK'::character varying)::text, ('OUTLINE'::character varying)::text])))
);

COMMENT ON COLUMN public.review_item_copied_identity.made_change IS 'True: the capture was allowed to read the change, and the person is an author, a committer or a co-author of a commit in the captured range, or of a commit that was stored for the pull request at the time of the capture. False: known, and not so. Null: not known, because the copy comes from a release before this column.';

ALTER TABLE public.review_item_copied_identity ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.review_item_copied_identity_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.review_occasion (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    item_id bigint NOT NULL,
    event_id uuid,
    name character varying(128),
    item_version text,
    recorded_at timestamp with time zone,
    state character varying(16) NOT NULL,
    reason character varying(48),
    decided_at timestamp with time zone NOT NULL,
    last_attempted_at timestamp with time zone,
    retry_at timestamp with time zone,
    source_unavailable boolean DEFAULT false NOT NULL,
    claim_id uuid,
    claim_until timestamp with time zone,
    waiting_since timestamp with time zone,
    CONSTRAINT ck_review_occasion_cause CHECK (((event_id IS NOT NULL) AND (name IS NOT NULL) AND (recorded_at IS NOT NULL) AND (id = event_id) AND ((state)::text = ANY ((ARRAY['RECORDED'::character varying, 'WAITING'::character varying, 'STARTED'::character varying, 'WITHHELD'::character varying, 'EXPIRED'::character varying])::text[])))),
    CONSTRAINT ck_review_occasion_claim CHECK ((((claim_id IS NULL) = (claim_until IS NULL)) AND ((claim_id IS NULL) OR (retry_at IS NOT NULL)))),
    CONSTRAINT ck_review_occasion_reason CHECK (((reason IS NULL) OR ((reason)::text = ANY ((ARRAY['GATE_WITHHELD'::character varying, 'COOLDOWN_ACTIVE'::character varying, 'REQUEST_COOLDOWN_ACTIVE'::character varying, 'REQUESTER_QUOTA_EXHAUSTED'::character varying, 'CONCURRENT_DUPLICATE'::character varying, 'COALESCED'::character varying, 'OUT_OF_REVIEW_SCOPE'::character varying, 'BOT_AUTHOR'::character varying, 'STALE_ROLLOUT_REVISION'::character varying, 'WORKSPACE_INACTIVE'::character varying, 'PRACTICES_DISABLED'::character varying, 'NO_ACTIVE_PRACTICE'::character varying, 'REVIEW_MODEL_UNBOUND'::character varying, 'PERSON_DATA_ERASED'::character varying, 'SUBJECT_UNLINKED'::character varying, 'MERGE_ACTOR_UNAVAILABLE'::character varying, 'MODEL_UNAVAILABLE'::character varying, 'BUDGET_EXHAUSTED'::character varying, 'ITEM_NOT_VISIBLE'::character varying, 'VERSION_SUPERSEDED'::character varying, 'PENDING_DEADLINE_EXCEEDED'::character varying, 'ITEM_GONE'::character varying, 'ITEM_CLOSED'::character varying, 'LEGACY_REVIEW_UNBOUND'::character varying, 'OCCASION_EVIDENCE_UNAVAILABLE'::character varying, 'EVIDENCE_TOO_LARGE'::character varying, 'CONSENT_WITHHELD'::character varying, 'COMMIT_AUTHOR_UNKNOWN'::character varying, 'COMMITS_UNREADABLE'::character varying, 'QUIET_WINDOW'::character varying, 'REVIEW_IN_PROGRESS'::character varying, 'ALREADY_CURRENT'::character varying])::text[]))))
);

CREATE TABLE public.review_person (
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    account_id bigint NOT NULL,
    role character varying(16) NOT NULL,
    CONSTRAINT review_person_role_check CHECK (((role)::text = ANY ((ARRAY['AUTHOR'::character varying, 'REVIEWER'::character varying, 'ASSIGNEE'::character varying, 'MERGER'::character varying])::text[])))
);

CREATE TABLE public.review_practice (
    review_id uuid NOT NULL,
    practice_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    practice_version_id bigint,
    status character varying(16) DEFAULT 'QUEUED'::character varying NOT NULL,
    reason character varying(48),
    method jsonb,
    about character varying(16),
    CONSTRAINT ck_review_practice_about CHECK (((about)::text = ANY ((ARRAY['AUTHOR'::character varying, 'REVIEWER'::character varying, 'ASSIGNEE'::character varying, 'MERGER'::character varying])::text[]))),
    CONSTRAINT ck_review_practice_method CHECK (((method IS NULL) OR ((jsonb_typeof(method) = 'object'::text) AND (((((method - 'models'::text) - 'modelDigest'::text) - 'epoch'::text) - 'engineBuild'::text) = '{}'::jsonb) AND
CASE
    WHEN (jsonb_typeof((method -> 'models'::text)) = 'array'::text) THEN COALESCE(((method ->> 'modelDigest'::text) = (public.review_model_digest((method -> 'models'::text)))::text), false)
    ELSE false
END AND
CASE
    WHEN (jsonb_typeof((method -> 'epoch'::text)) = 'number'::text) THEN ((((method ->> 'epoch'::text))::numeric >= (1)::numeric) AND (((method ->> 'epoch'::text))::numeric = trunc(((method ->> 'epoch'::text))::numeric)))
    ELSE false
END AND (((method -> 'engineBuild'::text) IS NULL) OR ((method -> 'engineBuild'::text) = 'null'::jsonb) OR ((jsonb_typeof((method -> 'engineBuild'::text)) = 'string'::text) AND ((method ->> 'engineBuild'::text) ~ '^(development|[0-9a-f]{64})$'::text)))))),
    CONSTRAINT ck_review_practice_reason CHECK ((((status)::text <> ALL (ARRAY[('WITHHELD'::character varying)::text, ('FAILED'::character varying)::text])) OR (reason IS NOT NULL))),
    CONSTRAINT ck_review_practice_status CHECK (((status)::text = ANY (ARRAY[('QUEUED'::character varying)::text, ('READY'::character varying)::text, ('RUNNING'::character varying)::text, ('DONE'::character varying)::text, ('WITHHELD'::character varying)::text, ('FAILED'::character varying)::text])))
);

CREATE TABLE public.review_schedule (
    id uuid NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    workspace_id bigint NOT NULL,
    kind character varying(64) NOT NULL,
    cadence character varying(16) DEFAULT 'DAILY'::character varying NOT NULL,
    lookback_days integer NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    moment_id uuid NOT NULL UNIQUE,
    last_run_at timestamp with time zone,
    created_by_account_id bigint,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_review_schedule_cadence CHECK (((cadence)::text = ANY (ARRAY[('DAILY'::character varying)::text, ('WEEKLY'::character varying)::text]))),
    CONSTRAINT ck_review_schedule_kind CHECK (((kind)::text ~ '^[a-z][a-z0-9_]*([.][a-z][a-z0-9_]*)?$'::text)),
    CONSTRAINT ck_review_schedule_lookback CHECK (((lookback_days >= 1) AND (lookback_days <=
CASE cadence
    WHEN 'DAILY'::text THEN 2
    WHEN 'WEEKLY'::text THEN 7
    ELSE NULL::integer
END))),
    CONSTRAINT ck_review_schedule_version CHECK ((version >= 0))
);

CREATE TABLE public.review_scope_repository (
    workspace_id bigint NOT NULL,
    base_branches text[] DEFAULT '{}'::text[] NOT NULL,
    item_id bigint NOT NULL,
    -- No branch is empty, blank or longer than 255 characters. Git allows no line break in a name.
    CONSTRAINT ck_review_scope_repository_branches CHECK (array_position(base_branches, NULL) IS NULL AND (cardinality(base_branches) = 0
        OR (E'\n' || array_to_string(base_branches, E'\n') || E'\n') !~ E'\n[[:space:]]*\n|[^\n]{255}[^\n]'))
);

CREATE TABLE public.review_settings (
    workspace_id bigint NOT NULL,
    review_scope_people character varying(24) DEFAULT 'ALL'::character varying NOT NULL,
    review_scope_repositories character varying(24) DEFAULT 'ALL'::character varying NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT ck_review_settings_scope_people CHECK (((review_scope_people)::text = ANY ((ARRAY['ALL'::character varying, 'SELECTED'::character varying])::text[]))),
    CONSTRAINT ck_review_settings_scope_repositories CHECK (((review_scope_repositories)::text = ANY ((ARRAY['ALL'::character varying, 'SELECTED'::character varying])::text[])))
);

CREATE TABLE public.review_target (
    id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    run_id uuid NOT NULL,
    practice_version_id bigint NOT NULL,
    practice_id bigint NOT NULL,
    item_id bigint NOT NULL,
    person_account_id bigint,
    role character varying(32),
    thread text,
    check_id uuid,
    closure_digest character varying(255),
    closed_at timestamp(6) with time zone,
    reason character varying(255),
    closure jsonb,
    CONSTRAINT ck_review_target_closure CHECK ((jsonb_typeof(closure) = 'object'::text)),
    CONSTRAINT ck_review_target_person CHECK (((person_account_id IS NULL) = (role IS NULL)))
);

CREATE TABLE public.run_event (
    workspace_id bigint NOT NULL,
    run_id uuid NOT NULL,
    "position" bigint NOT NULL,
    step_id uuid,
    evidence_copy_id uuid,
    digest character varying(255) NOT NULL,
    event jsonb NOT NULL,
    CONSTRAINT ck_run_event_event CHECK ((jsonb_typeof(event) = 'object'::text)),
    CONSTRAINT ck_run_event_position CHECK (("position" > 0))
);

CREATE TABLE public.send_intent (
    item_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    intent_key text NOT NULL,
    by_session text NOT NULL,
    kind character varying(16) NOT NULL,
    covers text[] NOT NULL,
    depends_on text[] NOT NULL,
    seen bigint NOT NULL,
    parts text[] NOT NULL,
    state character varying(16) NOT NULL,
    reason text,
    receipt text,
    settled_by bigint,
    settled_at timestamp with time zone,
    writer_keys text[] DEFAULT '{}'::text[] NOT NULL,
    writer_account_ids bigint[] DEFAULT '{}'::bigint[] NOT NULL,
    looked text[] DEFAULT '{}'::text[] NOT NULL,
    saved_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_send_intent_kind CHECK (((kind)::text = ANY ((ARRAY['TELL'::character varying, 'TAKE_BACK'::character varying])::text[]))),
    CONSTRAINT ck_send_intent_parts CHECK ((cardinality(parts) = cardinality(covers))),
    CONSTRAINT ck_send_intent_reason CHECK (((reason IS NULL) OR ((state)::text = ANY ((ARRAY['FAILED'::character varying, 'NOT_ATTEMPTED'::character varying])::text[])))),
    CONSTRAINT ck_send_intent_receipt CHECK (((receipt IS NOT NULL) = ((state)::text = 'CONFIRMED'::text))),
    CONSTRAINT ck_send_intent_settled CHECK (((settled_by IS NULL) OR (settled_at IS NOT NULL))),
    CONSTRAINT ck_send_intent_state CHECK (((state)::text = ANY ((ARRAY['SAVED'::character varying, 'ATTEMPTING'::character varying, 'CONFIRMED'::character varying, 'NOT_ATTEMPTED'::character varying, 'FAILED'::character varying, 'UNCERTAIN'::character varying])::text[])))
);

CREATE TABLE public.send_pass (
    item_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    sender text NOT NULL,
    n bigint NOT NULL
);

CREATE TABLE public.session_item_read (
    item_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    session text NOT NULL,
    n bigint NOT NULL
);

CREATE TABLE public.shedlock (
    name character varying(64) NOT NULL,
    lock_until timestamp without time zone NOT NULL,
    locked_at timestamp without time zone NOT NULL,
    locked_by character varying(255) NOT NULL
);

CREATE TABLE public.finding (
    id uuid NOT NULL,
    problem_id uuid,
    check_id uuid NOT NULL,
    workspace_id bigint NOT NULL,
    "position" integer,
    severity character varying(16),
    statement text,
    explanation text,
    basis jsonb,
    next_step text,
    CONSTRAINT ck_finding_basis CHECK (((basis IS NULL) OR (jsonb_typeof(basis) = 'object'::text))),
    CONSTRAINT ck_finding_position CHECK ("position" IS NOT NULL AND "position" >= 0 AND severity IS NOT NULL),
    CONSTRAINT ck_finding_severity CHECK (((severity)::text = ANY ((ARRAY['CRITICAL'::character varying, 'MAJOR'::character varying, 'MINOR'::character varying, 'TRIVIAL'::character varying])::text[])))
);

CREATE TABLE public.mentoring_organization (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    off_count bigint DEFAULT 0 NOT NULL
);

CREATE TABLE public.mentoring_settings (
    workspace_id bigint NOT NULL,
    shared_enabled boolean DEFAULT true NOT NULL,
    private_enabled boolean DEFAULT true NOT NULL,
    shared_off_count bigint DEFAULT 0 NOT NULL,
    private_off_count bigint DEFAULT 0 NOT NULL
);

CREATE TABLE public.mentoring_connection (
    connection_id bigint NOT NULL,
    workspace_id bigint NOT NULL,
    shared_enabled boolean DEFAULT false NOT NULL,
    private_enabled boolean DEFAULT true NOT NULL,
    shared_off_count bigint DEFAULT 0 NOT NULL,
    private_off_count bigint DEFAULT 0 NOT NULL
);

CREATE TABLE public.review_organization (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    off_count bigint DEFAULT 0 NOT NULL,
    off_at timestamp(6) with time zone,
    CONSTRAINT ck_review_organization_off_at CHECK (enabled OR off_at IS NOT NULL)
);

CREATE VIEW public.standing_link_view WITH (security_invoker='true') AS
 SELECT account_id,
    id AS link_id,
    server_id,
    provider_team_id,
    provider_user_key
   FROM public.identity i
  WHERE (disabled_at IS NULL);

REVOKE ALL ON public.standing_link_view, public.account_view FROM hephaestus_app;
GRANT SELECT ON public.standing_link_view, public.account_view TO hephaestus_app;

COMMENT ON VIEW public.standing_link_view IS 'The provider accounts that each account has linked now. Accounts owns it. Statements of other modules read it instead of the table identity. A link that the person removed is not in it, so an erasure or an export must never read it: it would miss the data of that link.';

COMMENT ON COLUMN public.standing_link_view.link_id IS 'The key of the link. It gives a stable order. A link that the person removed and made again can keep its earlier key.';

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
    held_by uuid,
    lost integer DEFAULT 0 NOT NULL,
    again boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_sync_job_kind CHECK ((((kind)::text COLLATE "C") ~ '^[A-Z][A-Z0-9_]{0,15}$'::text)),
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

CREATE TABLE public.provider_user (
    id bigint NOT NULL,
    created_at timestamp with time zone,
    updated_at timestamp with time zone,
    avatar_url character varying(255),
    email character varying(255),
    html_url character varying(255),
    login character varying(255),
    name character varying(255),
    type character varying(255),
    provider_user_key character varying(255) NOT NULL,
    provider_team_id character varying(255) DEFAULT ''::character varying NOT NULL,
    native_number bigint GENERATED ALWAYS AS (CASE WHEN provider_team_id <> '' OR provider_user_key !~ '^[1-9][0-9]{0,18}$' OR provider_user_key::numeric > 9223372036854775807 THEN NULL ELSE provider_user_key::bigint END) STORED,
    server_id bigint NOT NULL,
    CONSTRAINT ck_provider_user_key CHECK (btrim(provider_user_key) <> ''),
    CONSTRAINT ck_provider_user_type CHECK (((type)::text = ANY (ARRAY[('BOT'::character varying)::text, ('ORGANIZATION'::character varying)::text, ('USER'::character varying)::text])))
);

ALTER TABLE public.provider_user ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.provider_user_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE VIEW public.provider_user_view WITH (security_invoker = true) AS
    SELECT id, server_id, provider_user_key, provider_team_id, name, login, avatar_url, html_url
    FROM public.provider_user;

REVOKE ALL ON public.provider_user_view FROM hephaestus_app;
GRANT SELECT ON public.provider_user_view TO hephaestus_app;

-- provider_user: A person, bot or organization as a provider names it: one row for each server, key and team. An erased person keeps an empty row.

-- provider_user.native_number: The key as a number, for providers that number their accounts and have no teams. An index on it serves reads under row policies, which a cast of the key does not.

CREATE TABLE public.workflow_decision (
    workspace_id bigint NOT NULL,
    workflow_key character varying(64) NOT NULL,
    revision bigint NOT NULL,
    changed_at timestamp with time zone NOT NULL,
    admin_id bigint,
    setting jsonb NOT NULL,
    adoption jsonb,
    CONSTRAINT ck_workflow_decision_adoption CHECK ((jsonb_typeof(adoption) = 'object'::text)),
    CONSTRAINT ck_workflow_decision_setting CHECK ((jsonb_typeof(setting) = 'object'::text))
);

CREATE TABLE public.workflow_head (
    workspace_id bigint NOT NULL,
    workflow_key character varying(64) NOT NULL,
    active_version_id bigint,
    draft_version_id bigint,
    active_blocked_reason character varying(32),
    draft_blocked_reason character varying(32),
    setting_revision bigint NOT NULL,
    draft_revision bigint DEFAULT 0 NOT NULL,
    turned_off_at timestamp(6) with time zone,
    off_version_id bigint,                                     -- the version that is on again when an admin turns it on
    CONSTRAINT ck_workflow_head_off CHECK (((off_version_id IS NULL) OR ((active_version_id IS NULL) AND (turned_off_at IS NOT NULL)))),
    CONSTRAINT ck_workflow_head_active CHECK (((active_version_id IS NULL) OR (active_blocked_reason IS NULL))),
    CONSTRAINT ck_workflow_head_draft CHECK (((draft_version_id IS NULL) OR (draft_blocked_reason IS NULL)))
);

ALTER TABLE public.workflow_version ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.workflow_version_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.workspace (
    CONSTRAINT uk_workspace_organization UNIQUE (organization_id,id),
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    id bigint NOT NULL,
    account_login character varying(255),
    account_type character varying(10),
    created_at timestamp(6) with time zone DEFAULT now() NOT NULL,
    display_name character varying(120) NOT NULL,
    slug character varying(64) NOT NULL,
    status character varying(20) NOT NULL,
    updated_at timestamp(6) with time zone,
    members_synced_at timestamp(6) with time zone,
    practices_enabled boolean DEFAULT false NOT NULL,
    practice_review_event_enabled boolean DEFAULT true CONSTRAINT workspace_practice_review_auto_trigger_enabled_not_null NOT NULL,
    practice_review_request_enabled boolean DEFAULT true CONSTRAINT workspace_practice_review_manual_trigger_enabled_not_null NOT NULL,
    admin_passkey_required boolean DEFAULT false NOT NULL,
    kind character varying(16) DEFAULT 'TEAM'::character varying NOT NULL,
    personal_account_id bigint,
    authority_generation bigint DEFAULT 0 NOT NULL,
    board_reviews_enabled boolean DEFAULT false CONSTRAINT workspace_team_mentor_enabled_not_null NOT NULL,
    support_resources character varying(4000),
    namespace_erased_at timestamp(6) with time zone,
    namespace_erasure_pending_at timestamp(6) with time zone,
    suspended_by_admin_at timestamp with time zone,
    closing_at timestamp with time zone,
    erase_after timestamp with time zone,
    deletion_requested_at timestamp with time zone,
    CONSTRAINT chk_workspace_slug_assignable CHECK (
CASE kind
    WHEN 'PERSONAL'::text THEN (((slug)::text COLLATE "C") ~ '^me--[a-z2-7]{16}$'::text)
    ELSE public.workspace_slug_assignable((slug)::text)
END),
    CONSTRAINT ck_workspace_account_type CHECK (((account_type)::text = ANY (ARRAY[('ORG'::character varying)::text, ('USER'::character varying)::text]))),
    CONSTRAINT ck_workspace_authority_generation CHECK ((authority_generation >= 0)),
    CONSTRAINT ck_workspace_erasure_needs_closing CHECK (((erase_after IS NULL) OR (closing_at IS NOT NULL))),
    CONSTRAINT ck_workspace_kind CHECK (((kind)::text = ANY (ARRAY[('TEAM'::character varying)::text, ('PERSONAL'::character varying)::text]))),
    CONSTRAINT ck_workspace_personal_owner CHECK ((((kind)::text = 'PERSONAL'::text) = (personal_account_id IS NOT NULL))),
    CONSTRAINT ck_workspace_source_account CHECK (((((kind)::text = 'TEAM'::text) AND (account_login IS NULL) AND (account_type IS NULL)) OR ((account_login IS NOT NULL) AND (account_type IS NOT NULL)))),
    CONSTRAINT ck_workspace_status CHECK (((status)::text = ANY (ARRAY[('ACTIVE'::character varying)::text, ('SUSPENDED'::character varying)::text, ('PURGED'::character varying)::text]))),
    CONSTRAINT ck_workspace_stopped CHECK ((((status)::text = 'SUSPENDED'::text) OR (num_nonnulls(suspended_by_admin_at, closing_at, deletion_requested_at) = 0))),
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

CREATE TABLE public.workspace_join_link (
    workspace_id bigint NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    expires_at timestamp(6) with time zone NOT NULL,
    token character varying(43) NOT NULL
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
    key_refused_at timestamp with time zone,
    CONSTRAINT ck_workspace_llm_connection_connection_platform CHECK (((connection_platform)::text = ANY (ARRAY[('ALIBABA_CLOUD'::character varying)::text, ('AWS_BEDROCK'::character varying)::text, ('AZURE'::character varying)::text, ('CLOUDFLARE_AI_GATEWAY'::character varying)::text, ('DEEPINFRA'::character varying)::text, ('FIREWORKS'::character varying)::text, ('GOOGLE_AI_STUDIO'::character varying)::text, ('GOOGLE_VERTEX'::character varying)::text, ('GROQ'::character varying)::text, ('LOGOS'::character varying)::text, ('NEBIUS'::character varying)::text, ('OLLAMA'::character varying)::text, ('OPENAI'::character varying)::text, ('OPENROUTER'::character varying)::text, ('TOGETHER_AI'::character varying)::text, ('VERCEL_AI_GATEWAY'::character varying)::text, ('VLLM'::character varying)::text]))),
    CONSTRAINT ck_ws_llm_connection_api_protocol CHECK (((api_protocol)::text = 'openai-completions'::text)),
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
    image_tokens integer,
    CONSTRAINT ck_workspace_llm_model_image_tokens CHECK (((image_tokens >= 1) AND (image_tokens <= 512000))),
    CONSTRAINT ck_workspace_llm_model_brand CHECK (((brand)::text = ANY (ARRAY[('ANTHROPIC'::character varying)::text, ('COHERE'::character varying)::text, ('DEEPSEEK'::character varying)::text, ('GEMINI'::character varying)::text, ('GEMMA'::character varying)::text, ('META'::character varying)::text, ('MISTRAL'::character varying)::text, ('MOONSHOT'::character varying)::text, ('OPENAI'::character varying)::text, ('QWEN'::character varying)::text, ('XAI'::character varying)::text, ('Z_AI'::character varying)::text]))),
    CONSTRAINT ck_workspace_llm_model_operated_by CHECK (((operated_by)::text = ANY (ARRAY[('OWN_ORGANISATION'::character varying)::text, ('PROVIDER'::character varying)::text]))),
    CONSTRAINT ck_workspace_llm_model_reasoning_effort CHECK (((reasoning_effort)::text = ANY (ARRAY[('HIGH'::character varying)::text, ('LOW'::character varying)::text, ('MAX'::character varying)::text, ('MEDIUM'::character varying)::text, ('MINIMAL'::character varying)::text, ('NONE'::character varying)::text, ('XHIGH'::character varying)::text]))),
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
    CONSTRAINT ck_workspace_model_assignment_purpose CHECK (((purpose)::text = ANY (ARRAY[('CONVERSATION'::character varying)::text, ('PRACTICE_REVIEW'::character varying)::text]))),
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
    revision bigint DEFAULT 0 NOT NULL
);

CREATE TABLE public.workspace_slug_history (
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    id bigint NOT NULL,
    changed_at timestamp(6) with time zone NOT NULL,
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
    organization_id bigint DEFAULT nullif(current_setting('hephaestus.organization_id', true), '')::bigint NOT NULL,
    slug character varying(64) NOT NULL
);

-- Each branch has one source and the same column types. A condition on a branch can keep PostgreSQL
-- from using the index of the source for a join. Callers apply their conditions to the complete view.
CREATE VIEW github.place_row (id, server_id, native_id, kind, path) WITH (security_invoker = true) AS
    SELECT id, server_id, native_id, 'github.repository', name_with_owner FROM github.repository;

CREATE VIEW gitlab.place_row (id, server_id, native_id, kind, path) WITH (security_invoker = true) AS
    SELECT id, server_id, native_id, 'gitlab.project', path_with_namespace FROM gitlab.project;

CREATE VIEW public.scm_place_row WITH (security_invoker = true) AS
    SELECT id, server_id, native_id, kind, path FROM github.place_row
    UNION ALL
    SELECT id, server_id, native_id, kind, path FROM gitlab.place_row;

CREATE VIEW github.item_row (id, server_id, native_id, kind, repository_id) WITH (security_invoker = true) AS
    SELECT id, server_id, native_id, 'github.issue', repository_id FROM github.issue
    UNION ALL
    SELECT id, server_id, native_id, 'github.pull_request', repository_id FROM github.pull_request;

CREATE VIEW gitlab.item_row (id, server_id, native_id, kind, repository_id) WITH (security_invoker = true) AS
    SELECT id, server_id, native_id, 'gitlab.work_item', project_id FROM gitlab.issue
    UNION ALL
    SELECT id, server_id, native_id, 'gitlab.merge_request', project_id FROM gitlab.merge_request;

CREATE VIEW public.scm_item_row WITH (security_invoker = true) AS
    SELECT id, server_id, native_id, kind, repository_id FROM github.item_row
    UNION ALL
    SELECT id, server_id, native_id, kind, repository_id FROM gitlab.item_row;

REVOKE ALL ON github.place_row, gitlab.place_row, public.scm_place_row,
    github.item_row, gitlab.item_row, public.scm_item_row FROM hephaestus_app;
GRANT SELECT ON github.place_row, gitlab.place_row, public.scm_place_row,
    github.item_row, gitlab.item_row, public.scm_item_row TO hephaestus_app;

-- An index entry can still name work whose text was erased. Lists omit that work, and the index keeps its identity.
CREATE VIEW github.work_row (
    id, server_id, native_id, kind, repository_id, author_id, title, reference, created_at,
    changed_at, closed_at, status, checks, visible, authored_text_erased, url, updated_at, body, draft
) WITH (security_invoker = true) AS
    SELECT w.id,w.server_id,w.native_id,'github.issue' AS kind,w.repository_id,w.author_id,
       w.title,'#'||w.number AS reference,w.created_at,coalesce(w.updated_at,w.created_at) AS changed_at,
       CASE WHEN w.state='CLOSED' THEN w.closed_at END AS closed_at,
       CASE WHEN w.state='CLOSED' THEN 'closed'
            WHEN w.comments_count<=(SELECT count(*) FROM github.comment c WHERE c.issue_id=w.id AND c.author_id=w.author_id)
                THEN 'no_reply' WHEN w.state IS NOT NULL THEN 'open' END AS status,CAST(NULL AS text) AS checks,
       w.deleted_at IS NULL, w.authored_text_erased, CAST(w.html_url AS text), w.updated_at, w.body, CAST(NULL AS boolean)
    FROM github.issue w
    UNION ALL
    SELECT w.id,w.server_id,w.native_id,'github.pull_request',w.repository_id,w.author_id,
       w.title,'#'||w.number,w.created_at,coalesce(w.updated_at,w.created_at),
       CASE WHEN w.state='MERGED' OR w.merged THEN w.merged_at WHEN w.state='CLOSED' THEN w.closed_at END,
       CASE WHEN w.state='MERGED' OR w.merged THEN 'merged' WHEN w.state='CLOSED' THEN 'closed'
            WHEN w.state IS NULL THEN NULL WHEN w.draft THEN 'draft'
            WHEN w.review_decision='CHANGES_REQUESTED' THEN 'changes'
            WHEN EXISTS(SELECT FROM github.requested_reviewer q WHERE q.pull_request_id=w.id)
              OR EXISTS(SELECT FROM github.requested_team q WHERE q.pull_request_id=w.id) THEN 'review'
            WHEN w.review_decision='APPROVED' THEN 'merge' ELSE 'open' END,
       CAST(CASE WHEN w.checks_sha=w.head_sha THEN w.checks_state END AS text),
       w.deleted_at IS NULL, w.authored_text_erased, CAST(w.html_url AS text), w.updated_at, w.body, w.draft
    FROM github.pull_request w;

CREATE VIEW gitlab.work_row (
    id, server_id, native_id, kind, repository_id, author_id, title, reference, created_at,
    changed_at, closed_at, status, checks, visible, authored_text_erased, url, updated_at, body, draft
) WITH (security_invoker = true) AS
    SELECT w.id,w.server_id,w.native_id,'gitlab.work_item',w.project_id,w.author_id,
       w.title,'#'||w.iid,w.created_at,coalesce(w.updated_at,w.created_at),
       CASE WHEN w.state='closed' THEN w.closed_at END,
       CASE WHEN w.state='closed' THEN 'closed'
            WHEN w.user_notes_count<=(SELECT count(*) FROM gitlab.note n WHERE n.issue_id=w.id AND n.author_id=w.author_id)
                THEN 'no_reply' WHEN w.state IS NOT NULL THEN 'open' END,NULL,
       w.deleted_at IS NULL AND NOT w.confidential, w.authored_text_erased, w.web_url, w.updated_at, w.description, CAST(NULL AS boolean)
    FROM gitlab.issue w
    UNION ALL
    SELECT w.id,w.server_id,w.native_id,'gitlab.merge_request',w.project_id,w.author_id,
       w.title,'!'||w.iid,w.created_at,coalesce(w.updated_at,w.created_at),
       CASE WHEN w.state='merged' THEN w.merged_at WHEN w.state='closed' THEN w.closed_at END,
       CASE WHEN w.state='merged' THEN 'merged' WHEN w.state='closed' THEN 'closed'
            WHEN w.state IS NULL THEN NULL WHEN w.draft THEN 'draft'
            WHEN w.detailed_merge_status='requested_changes' OR w.changes_requested THEN 'changes'
            WHEN EXISTS(SELECT FROM gitlab.reviewer q WHERE q.merge_request_id=w.id
                     AND (q.state IS NULL OR q.state IN ('UNREVIEWED','REVIEW_STARTED'))) THEN 'review'
            WHEN w.approved THEN 'merge' ELSE 'open' END,
       CASE WHEN w.head_pipeline_sha=w.head_sha AND w.head_pipeline_status='failed' THEN 'FAILURE' END,
       w.deleted_at IS NULL, w.authored_text_erased, w.web_url, w.updated_at, w.description, w.draft
    FROM gitlab.merge_request w;

CREATE VIEW public.scm_work_row WITH (security_invoker = true) AS
    SELECT id, server_id, native_id, kind, repository_id, author_id, title, reference, created_at,
           changed_at, closed_at, status, checks, visible, authored_text_erased, url, updated_at, body, draft
    FROM github.work_row
    UNION ALL
    SELECT id, server_id, native_id, kind, repository_id, author_id, title, reference, created_at,
           changed_at, closed_at, status, checks, visible, authored_text_erased, url, updated_at, body, draft
    FROM gitlab.work_row;

REVOKE ALL ON github.work_row, gitlab.work_row, public.scm_work_row FROM hephaestus_app;
GRANT SELECT ON github.work_row, gitlab.work_row, public.scm_work_row TO hephaestus_app;

CREATE VIEW github.work_participant (work_id, kind, user_id, role, since) WITH (security_invoker = true) AS
    SELECT issue_id, 'github.issue', user_id, 'ASSIGNEE', NULL::timestamptz FROM github.issue_assignee
    UNION ALL
    SELECT pull_request_id, 'github.pull_request', user_id, 'ASSIGNEE', NULL FROM github.pull_request_assignee
    UNION ALL
    SELECT pull_request_id, 'github.pull_request', user_id, 'REQUESTED', requested_at FROM github.requested_reviewer
    UNION ALL
    SELECT pull_request_id, 'github.pull_request', author_id, 'REVIEWED', submitted_at FROM github.review
    WHERE author_id IS NOT NULL AND state IN ('APPROVED','CHANGES_REQUESTED','COMMENTED','DISMISSED');

CREATE VIEW gitlab.work_participant (work_id, kind, user_id, role, since) WITH (security_invoker = true) AS
    SELECT issue_id, 'gitlab.work_item', user_id, 'ASSIGNEE', NULL::timestamptz FROM gitlab.issue_assignee
    UNION ALL
    SELECT merge_request_id, 'gitlab.merge_request', user_id, 'ASSIGNEE', NULL FROM gitlab.merge_request_assignee
    UNION ALL
    SELECT merge_request_id, 'gitlab.merge_request', user_id, CASE WHEN pending THEN 'REQUESTED' ELSE 'REVIEWER' END,
           CASE WHEN pending THEN requested_at END
    FROM gitlab.reviewer
    CROSS JOIN LATERAL (SELECT state IS NULL OR state IN ('UNREVIEWED','REVIEW_STARTED') AS pending) q
    UNION ALL
    SELECT merge_request_id, 'gitlab.merge_request', user_id, 'REVIEWED', max(at)
    FROM (
        SELECT merge_request_id, user_id, approved_at AS at FROM gitlab.approval WHERE withdrawn_at IS NULL
        UNION ALL
        SELECT merge_request_id, user_id, state_changed_at FROM gitlab.reviewer WHERE state='REQUESTED_CHANGES'
    ) decisions GROUP BY merge_request_id, user_id;

CREATE VIEW public.scm_work_participant WITH (security_invoker = true) AS
    SELECT work_id, kind, user_id, role, since FROM github.work_participant
    UNION ALL
    SELECT work_id, kind, user_id, role, since FROM gitlab.work_participant;

REVOKE ALL ON github.work_participant, gitlab.work_participant, public.scm_work_participant FROM hephaestus_app;
GRANT SELECT ON github.work_participant, gitlab.work_participant, public.scm_work_participant TO hephaestus_app;

CREATE VIEW public.workspace_directory WITH (security_invoker = true) AS
 SELECT id, organization_id, slug, display_name, kind
 FROM public.workspace;

REVOKE ALL ON public.workspace_directory FROM hephaestus_app;
GRANT SELECT ON public.workspace_directory TO hephaestus_app;

CREATE VIEW public.workspace_standing WITH (security_invoker='true') AS
 SELECT id AS workspace_id,
    ((status)::text = 'SUSPENDED'::text) AS paused
   FROM public.workspace
  WHERE ((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying])::text[]));

COMMENT ON VIEW public.workspace_standing IS 'Whether a workspace is paused now. A removed workspace has no row. Workspaces owns it. A statement of another module that chooses among all workspaces reads it instead of the table workspace.';

CREATE TABLE public.workspace_sync_state (
    workspace_id bigint NOT NULL,
    repository_selection character varying(16),
    teams_synced_at timestamp with time zone,
    sub_issues_synced_at timestamp with time zone,
    issue_types_synced_at timestamp with time zone,
    issue_dependencies_synced_at timestamp with time zone,
    id bigint NOT NULL,
    connection_id bigint,
    CONSTRAINT ck_workspace_sync_state_selection CHECK (((repository_selection)::text = ANY ((ARRAY['ALL'::character varying, 'SELECTED'::character varying])::text[])))
);

ALTER TABLE public.workspace_sync_state ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.workspace_sync_state_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE slack.channel (
    server_id bigint NOT NULL,
    team_members_complete boolean NOT NULL DEFAULT false,
    members_complete boolean NOT NULL DEFAULT false,
    is_public boolean NOT NULL DEFAULT false,
    id bigint CONSTRAINT slack_monitored_channel_id_not_null NOT NULL,
    workspace_id bigint CONSTRAINT slack_monitored_channel_workspace_id_not_null NOT NULL,
    slack_team_id character varying(32) CONSTRAINT slack_monitored_channel_slack_team_id_not_null NOT NULL,
    slack_channel_id character varying(32) CONSTRAINT slack_monitored_channel_slack_channel_id_not_null NOT NULL,
    channel_name character varying(256),
    consent_state character varying(16) DEFAULT 'PENDING'::character varying CONSTRAINT slack_monitored_channel_consent_state_not_null NOT NULL,
    consent_announced_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() CONSTRAINT slack_monitored_channel_created_at_not_null NOT NULL,
    last_history_synced_ts character varying(32),
    history_synced_at timestamp with time zone,
    last_sync_error character varying(2048),
    history_check_cursor_ts character varying(32),
    history_checked_at timestamp(6) with time zone,
    consent_announcement_id uuid,
    ingest_after timestamp with time zone,
    readers_synced_at timestamp(6) with time zone,
    visibility_class character varying(16) DEFAULT 'UNPROVEN'::character varying CONSTRAINT slack_monitored_channel_visibility_class_not_null NOT NULL,
    proof_reason character varying(32) DEFAULT 'AWAITING_READERS'::character varying CONSTRAINT slack_monitored_channel_proof_reason_not_null NOT NULL,
    proof_state character varying(16) DEFAULT 'PENDING'::character varying CONSTRAINT slack_monitored_channel_proof_state_not_null NOT NULL,
    proof_generation bigint DEFAULT 0 CONSTRAINT slack_monitored_channel_proof_generation_not_null NOT NULL,
    history_gap_ts character varying(32),
    connection_id bigint,
    details_generation bigint DEFAULT 0 CONSTRAINT slack_monitored_channel_details_generation_not_null NOT NULL,
    readers_notice_at timestamp(6) with time zone,
    readers_notice_request_id bigint,
    readers_notice_failed boolean DEFAULT false CONSTRAINT slack_monitored_channel_readers_notice_failed_not_null NOT NULL,
    members_read_at timestamp(6) with time zone,
    member_left_at timestamp(6) with time zone,
    pause_reason character varying(16),
    archived_at timestamp(6) with time zone,
    CONSTRAINT chk_slack_monitored_channel_consent CHECK (((consent_state)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('ACTIVATING'::character varying)::text, ('ACTIVE'::character varying)::text, ('FAILED'::character varying)::text, ('PAUSED'::character varying)::text, ('REVOKED'::character varying)::text]))),
    CONSTRAINT ck_slack_monitored_channel_pause_reason CHECK (((pause_reason)::text = ANY ((ARRAY['ADMIN'::character varying, 'ARCHIVED'::character varying, 'APP_REMOVED'::character varying, 'NOT_FOUND'::character varying])::text[]))),
    CONSTRAINT ck_slack_monitored_channel_proof_reason CHECK (((proof_reason)::text = ANY ((ARRAY['AWAITING_READERS'::character varying, 'PUBLIC_ON_PROVIDER'::character varying, 'READERS_LISTED'::character varying, 'RATE_LIMITED'::character varying, 'LISTING_INCOMPLETE'::character varying, 'RESOURCE_UNAVAILABLE'::character varying, 'READERS_NOT_LISTABLE'::character varying, 'CREDENTIAL_REVOKED'::character varying, 'PROVIDER_SUSPENDED'::character varying, 'OPEN_TO_TEAM'::character varying])::text[]))),
    CONSTRAINT ck_slack_monitored_channel_proof_state CHECK (((proof_state)::text = ANY (ARRAY[('PROVEN'::character varying)::text, ('PENDING'::character varying)::text, ('FAILED'::character varying)::text]))),
    CONSTRAINT ck_slack_monitored_channel_readers_proof CHECK ((((((((((((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'AWAITING_READERS'::text)) OR (((visibility_class)::text = 'WORKSPACE'::text) AND ((proof_state)::text = 'PROVEN'::text) AND ((proof_reason)::text = 'PUBLIC_ON_PROVIDER'::text))) OR (((visibility_class)::text = 'RESTRICTED'::text) AND ((proof_state)::text = 'PROVEN'::text) AND ((proof_reason)::text = 'READERS_LISTED'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'RATE_LIMITED'::text))) OR (((visibility_class)::text = 'RESTRICTED'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'RATE_LIMITED'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'LISTING_INCOMPLETE'::text))) OR (((visibility_class)::text = 'RESTRICTED'::text) AND ((proof_state)::text = 'PENDING'::text) AND ((proof_reason)::text = 'LISTING_INCOMPLETE'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'FAILED'::text) AND ((proof_reason)::text = 'RESOURCE_UNAVAILABLE'::text))) OR (((visibility_class)::text = 'UNPROVEN'::text) AND ((proof_state)::text = 'FAILED'::text) AND ((proof_reason)::text = 'READERS_NOT_LISTABLE'::text)))),
    CONSTRAINT ck_slack_monitored_channel_visibility_class CHECK (((visibility_class)::text = ANY ((ARRAY['WORKSPACE'::character varying, 'RESTRICTED'::character varying, 'UNPROVEN'::character varying, 'PROVIDER_TEAM'::character varying])::text[])))
);

CREATE TABLE slack.channel_consent_event (
    id bigint CONSTRAINT slack_channel_consent_event_id_not_null NOT NULL,
    workspace_id bigint CONSTRAINT slack_channel_consent_event_workspace_id_not_null NOT NULL,
    slack_channel_id character varying(32) CONSTRAINT slack_channel_consent_event_slack_channel_id_not_null NOT NULL,
    from_state character varying(16),
    to_state character varying(16) CONSTRAINT slack_channel_consent_event_to_state_not_null NOT NULL,
    actor_account_id bigint,
    reason text,
    created_at timestamp with time zone DEFAULT now() CONSTRAINT slack_channel_consent_event_created_at_not_null NOT NULL,
    CONSTRAINT chk_slack_channel_consent_event_from_state CHECK (((from_state IS NULL) OR ((from_state)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('ACTIVATING'::character varying)::text, ('ACTIVE'::character varying)::text, ('FAILED'::character varying)::text, ('PAUSED'::character varying)::text, ('REVOKED'::character varying)::text])))),
    CONSTRAINT chk_slack_channel_consent_event_to_state CHECK (((to_state)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('ACTIVATING'::character varying)::text, ('ACTIVE'::character varying)::text, ('FAILED'::character varying)::text, ('PAUSED'::character varying)::text, ('REVOKED'::character varying)::text])))
);

ALTER TABLE slack.channel_consent_event ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME slack.channel_consent_event_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

ALTER TABLE slack.channel ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME slack.channel_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE slack.team_member (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    slack_team_id varchar(32) NOT NULL,
    slack_user_id varchar(32) NOT NULL CHECK (slack_user_id ~ '^[A-Z0-9]+$'),
    guest boolean NOT NULL,
    PRIMARY KEY (workspace_id, connection_id, slack_team_id, slack_user_id),
    FOREIGN KEY (workspace_id, connection_id, slack_team_id)
        REFERENCES public.connection(workspace_id, id, provider_team_id) ON DELETE CASCADE
);

CREATE INDEX idx_slack_team_member_person ON slack.team_member (slack_team_id, slack_user_id);

CREATE TABLE slack.channel_member (
    workspace_id bigint CONSTRAINT slack_channel_member_workspace_id_not_null NOT NULL,
    connection_id bigint CONSTRAINT slack_channel_member_connection_id_not_null NOT NULL,
    slack_team_id character varying(32) CONSTRAINT slack_channel_member_slack_team_id_not_null NOT NULL,
    slack_channel_id character varying(32) CONSTRAINT slack_channel_member_slack_channel_id_not_null NOT NULL,
    slack_user_id character varying(32) CONSTRAINT slack_channel_member_slack_user_id_not_null NOT NULL,
    CONSTRAINT ck_slack_channel_member_user CHECK (((slack_user_id)::text ~ '^[A-Z0-9]+$'::text))
);

CREATE TABLE slack.message (
    id bigint CONSTRAINT slack_message_id_not_null NOT NULL,
    workspace_id bigint CONSTRAINT slack_message_workspace_id_not_null NOT NULL,
    slack_team_id character varying(32) CONSTRAINT slack_message_slack_team_id_not_null NOT NULL,
    slack_channel_id character varying(32) CONSTRAINT slack_message_slack_channel_id_not_null NOT NULL,
    slack_ts character varying(32) CONSTRAINT slack_message_slack_ts_not_null NOT NULL,
    slack_thread_ts character varying(32),
    author_slack_user_id character varying(32),
    text text,
    edited_at timestamp with time zone,
    deleted_at timestamp with time zone,
    ingested_at timestamp with time zone DEFAULT now() CONSTRAINT slack_message_ingested_at_not_null NOT NULL,
    author_account_id bigint,
    connection_id bigint,
    current_details jsonb,
    CONSTRAINT ck_slack_message_details CHECK ((jsonb_typeof(current_details) = 'object'::text))
);

ALTER TABLE slack.message ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME slack.message_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE slack.participant_consent (
    workspace_id bigint CONSTRAINT slack_participant_consent_workspace_id_not_null NOT NULL,
    slack_user_id character varying(32) CONSTRAINT slack_participant_consent_slack_user_id_not_null NOT NULL,
    ingestion_opted_out boolean DEFAULT false CONSTRAINT slack_participant_consent_ingestion_opted_out_not_null NOT NULL,
    decided_at timestamp with time zone DEFAULT now() CONSTRAINT slack_participant_consent_decided_at_not_null NOT NULL,
    slack_team_id character varying(128) CONSTRAINT slack_participant_consent_slack_team_id_not_null NOT NULL,
    CONSTRAINT ck_slack_consent_team CHECK ((btrim((slack_team_id)::text) <> ''::text))
);

CREATE TABLE slack.direct_message_grant (
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    slack_user_id varchar(64) NOT NULL CHECK (slack_user_id <> ''),
    granted_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, workspace_id)
);

CREATE TABLE slack.thread (
    id bigint CONSTRAINT slack_thread_id_not_null NOT NULL,
    workspace_id bigint CONSTRAINT slack_thread_workspace_id_not_null NOT NULL,
    slack_channel_id character varying(32) CONSTRAINT slack_thread_slack_channel_id_not_null NOT NULL,
    slack_thread_ts character varying(32) CONSTRAINT slack_thread_slack_thread_ts_not_null NOT NULL,
    first_ts character varying(32),
    last_ts character varying(32),
    message_count integer DEFAULT 0 CONSTRAINT slack_thread_message_count_not_null NOT NULL,
    created_at timestamp with time zone DEFAULT now() CONSTRAINT slack_thread_created_at_not_null NOT NULL,
    participant_account_ids bigint[] DEFAULT '{}'::bigint[] CONSTRAINT slack_thread_participant_member_ids_not_null NOT NULL,
    last_reviewed_ts character varying(32),
    slack_team_id character varying(32) NOT NULL,
    connection_id bigint NOT NULL,
    item_id bigint NOT NULL,
    has_unstored_reply boolean,
    own_messages jsonb DEFAULT '[]'::jsonb NOT NULL CHECK (jsonb_typeof(own_messages) = 'array')
);

ALTER TABLE slack.thread ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME slack.thread_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

ALTER TABLE ONLY public.auth_event ALTER COLUMN id SET DEFAULT nextval('public.auth_event_id_seq'::regclass);

ALTER TABLE ONLY public.captured_work ALTER COLUMN id SET DEFAULT nextval('public.captured_work_id_seq'::regclass);

ALTER TABLE ONLY public.config_audit_event ALTER COLUMN id SET DEFAULT nextval('public.config_audit_event_id_seq'::regclass);

ALTER TABLE ONLY github.comment
    ADD CONSTRAINT comment_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.connected_repository
    ADD CONSTRAINT connected_repository_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.deleted_item
    ADD CONSTRAINT deleted_item_pkey PRIMARY KEY (repository_id, kind, native_id);

ALTER TABLE ONLY github.issue_assignee
    ADD CONSTRAINT issue_assignee_pkey PRIMARY KEY (issue_id, user_id);

ALTER TABLE ONLY github.issue_label
    ADD CONSTRAINT issue_label_pkey PRIMARY KEY (issue_id, label_id);

ALTER TABLE ONLY github.issue
    ADD CONSTRAINT issue_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.issue_type
    ADD CONSTRAINT issue_type_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.label
    ADD CONSTRAINT label_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.milestone
    ADD CONSTRAINT milestone_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.organization_member
    ADD CONSTRAINT organization_member_pkey PRIMARY KEY (organization_id, user_id);

ALTER TABLE ONLY github.organization
    ADD CONSTRAINT organization_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.pull_request_assignee
    ADD CONSTRAINT pull_request_assignee_pkey PRIMARY KEY (pull_request_id, user_id);

ALTER TABLE ONLY github.pull_request_commit
    ADD CONSTRAINT pull_request_commit_pkey PRIMARY KEY (commit_id, pull_request_id);

ALTER TABLE ONLY github.pull_request_label
    ADD CONSTRAINT pull_request_label_pkey PRIMARY KEY (pull_request_id, label_id);

ALTER TABLE ONLY github.status_check_rollup_context
    ADD CONSTRAINT status_check_rollup_context_pkey PRIMARY KEY (pull_request_id, "position");

-- Hibernate writes a changed list one position at a time, so a check can have two positions until the commit.
ALTER TABLE ONLY github.status_check_rollup_context
    ADD CONSTRAINT uq_status_check_rollup_context_node UNIQUE (pull_request_id, node_id) DEFERRABLE INITIALLY DEFERRED;

ALTER TABLE ONLY github.pull_request
    ADD CONSTRAINT pull_request_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.repository_access
    ADD CONSTRAINT repository_access_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.repository_collaborator
    ADD CONSTRAINT repository_collaborator_pkey PRIMARY KEY (repository_id, user_id);

ALTER TABLE ONLY github.repository
    ADD CONSTRAINT repository_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.requested_reviewer
    ADD CONSTRAINT requested_reviewer_pkey PRIMARY KEY (pull_request_id, user_id);

ALTER TABLE ONLY github.requested_team
    ADD CONSTRAINT requested_team_pkey PRIMARY KEY (pull_request_id, team_id);

ALTER TABLE ONLY github.review_comment
    ADD CONSTRAINT review_comment_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.review
    ADD CONSTRAINT review_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.review_thread
    ADD CONSTRAINT review_thread_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.team_member
    ADD CONSTRAINT team_member_pkey PRIMARY KEY (team_id, user_id);

ALTER TABLE ONLY github.team
    ADD CONSTRAINT team_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.team_repository
    ADD CONSTRAINT team_repository_pkey PRIMARY KEY (repository_id, team_id);

ALTER TABLE ONLY github.connected_repository
    ADD CONSTRAINT uk_connected_repository_native UNIQUE (workspace_id, connection_id, native_id);

ALTER TABLE ONLY github.connected_repository
    ADD CONSTRAINT uk_connected_repository_workspace_id UNIQUE (workspace_id, id);

ALTER TABLE ONLY github.milestone
    ADD CONSTRAINT uk_milestone_number_repository UNIQUE (number, repository_id);

ALTER TABLE ONLY github.repository_access
    ADD CONSTRAINT uk_repository_access_reader UNIQUE (connected_repository_id, workspace_id, server_id, reader_native_id);

ALTER TABLE ONLY github.team
    ADD CONSTRAINT uk_team_organization_slug UNIQUE (organization_id, slug);

ALTER TABLE ONLY github.comment
    ADD CONSTRAINT uq_comment_provider_native_id UNIQUE (server_id, native_id);

ALTER TABLE ONLY github.issue
    ADD CONSTRAINT uq_issue UNIQUE (repository_id, number);

ALTER TABLE ONLY github.issue_type
    ADD CONSTRAINT uq_issue_type_organization_native_id UNIQUE (organization_id, native_id);

ALTER TABLE ONLY github.label
    ADD CONSTRAINT uq_label_repository_name UNIQUE (repository_id, name);

ALTER TABLE ONLY github.organization
    ADD CONSTRAINT uq_organization_provider_login UNIQUE (server_id, login);

ALTER TABLE ONLY github.organization
    ADD CONSTRAINT uq_organization_provider_native_id UNIQUE (server_id, native_id);

ALTER TABLE ONLY github.pull_request
    ADD CONSTRAINT uq_pull_request UNIQUE (repository_id, number);

ALTER TABLE ONLY github.repository
    ADD CONSTRAINT uq_repository_provider_name_with_owner UNIQUE (server_id, name_with_owner);

ALTER TABLE ONLY github.repository
    ADD CONSTRAINT uq_repository_provider_native_id UNIQUE (server_id, native_id);

ALTER TABLE ONLY github.review_comment
    ADD CONSTRAINT uq_review_comment_provider_native_id UNIQUE (server_id, native_id);

ALTER TABLE ONLY github.review
    ADD CONSTRAINT uq_review_provider_native_id UNIQUE (server_id, native_id);

ALTER TABLE ONLY github.review_thread
    ADD CONSTRAINT uq_review_thread_provider_native_id UNIQUE (server_id, native_id);

ALTER TABLE ONLY github.review_thread
    ADD CONSTRAINT uq_review_thread_root_comment UNIQUE (root_comment_id);

ALTER TABLE ONLY github.team
    ADD CONSTRAINT uq_team_provider_native_id UNIQUE (server_id, native_id);

ALTER TABLE ONLY github.webhook_redelivery_position
    ADD CONSTRAINT webhook_redelivery_position_pkey PRIMARY KEY (id);

ALTER TABLE ONLY github.workspace_organization
    ADD CONSTRAINT workspace_organization_pkey PRIMARY KEY (workspace_id, connection_id);

ALTER TABLE ONLY github.workspace_team
    ADD CONSTRAINT workspace_team_pkey PRIMARY KEY (team_id, workspace_id);

ALTER TABLE ONLY gitlab.approval
    ADD CONSTRAINT approval_pkey PRIMARY KEY (id);

ALTER TABLE ONLY gitlab.connected_project
    ADD CONSTRAINT connected_project_pkey PRIMARY KEY (id);

ALTER TABLE ONLY gitlab.deleted_item
    ADD CONSTRAINT deleted_item_pkey PRIMARY KEY (project_id, kind, native_id);

ALTER TABLE ONLY gitlab.discussion
    ADD CONSTRAINT discussion_pkey PRIMARY KEY (id);

ALTER TABLE ONLY gitlab.group_member
    ADD CONSTRAINT group_member_pkey PRIMARY KEY (group_id, user_id, origin);

ALTER TABLE ONLY gitlab."group"
    ADD CONSTRAINT group_pkey PRIMARY KEY (id);

ALTER TABLE ONLY gitlab.issue_assignee
    ADD CONSTRAINT issue_assignee_pkey PRIMARY KEY (issue_id, user_id);

ALTER TABLE ONLY gitlab.issue_label
    ADD CONSTRAINT issue_label_pkey PRIMARY KEY (issue_id, label_id);

ALTER TABLE ONLY gitlab.issue
    ADD CONSTRAINT issue_pkey PRIMARY KEY (id);

ALTER TABLE ONLY gitlab.item_retry
    ADD CONSTRAINT item_retry_pkey PRIMARY KEY (connected_project_id, kind, iid);

ALTER TABLE ONLY gitlab.label
    ADD CONSTRAINT label_pkey PRIMARY KEY (id);

ALTER TABLE ONLY gitlab.merge_request_assignee
    ADD CONSTRAINT merge_request_assignee_pkey PRIMARY KEY (merge_request_id, user_id);

ALTER TABLE ONLY gitlab.merge_request_commit
    ADD CONSTRAINT merge_request_commit_pkey PRIMARY KEY (merge_request_id, commit_id);

ALTER TABLE ONLY gitlab.merge_request_label
    ADD CONSTRAINT merge_request_label_pkey PRIMARY KEY (merge_request_id, label_id);

ALTER TABLE ONLY gitlab.pipeline_job
    ADD CONSTRAINT pipeline_job_pkey PRIMARY KEY (merge_request_id, "position");

-- Hibernate writes a changed list one position at a time, so a job can have two positions until the commit.
ALTER TABLE ONLY gitlab.pipeline_job
    ADD CONSTRAINT uq_pipeline_job_native UNIQUE (merge_request_id, native_id) DEFERRABLE INITIALLY DEFERRED;

ALTER TABLE ONLY gitlab.pipeline_test_suite
    ADD CONSTRAINT pipeline_test_suite_pkey PRIMARY KEY (merge_request_id, "position");

ALTER TABLE ONLY gitlab.merge_request
    ADD CONSTRAINT merge_request_pkey PRIMARY KEY (id);

ALTER TABLE ONLY gitlab.milestone
    ADD CONSTRAINT milestone_pkey PRIMARY KEY (id);

ALTER TABLE ONLY gitlab.note
    ADD CONSTRAINT note_pkey PRIMARY KEY (id);

ALTER TABLE ONLY gitlab.project_access
    ADD CONSTRAINT project_access_pkey PRIMARY KEY (connected_project_id, reader_native_id);

ALTER TABLE ONLY gitlab.project_member
    ADD CONSTRAINT project_member_pkey PRIMARY KEY (project_id, user_id, origin);

ALTER TABLE ONLY gitlab.project
    ADD CONSTRAINT project_pkey PRIMARY KEY (id);

ALTER TABLE ONLY gitlab.reviewer
    ADD CONSTRAINT reviewer_pkey PRIMARY KEY (merge_request_id, user_id);

ALTER TABLE ONLY gitlab.stopped_project
    ADD CONSTRAINT stopped_project_pkey PRIMARY KEY (id);

ALTER TABLE ONLY gitlab.connected_project
    ADD CONSTRAINT uk_connected_project_native UNIQUE (workspace_id, connection_id, native_id);

ALTER TABLE ONLY gitlab.connected_project
    ADD CONSTRAINT uk_connected_project_workspace UNIQUE (workspace_id, id);

ALTER TABLE ONLY gitlab.stopped_project
    ADD CONSTRAINT uk_stopped_project UNIQUE NULLS NOT DISTINCT (workspace_id, connection_id, server_id, native_id);

ALTER TABLE ONLY gitlab.workspace_group
    ADD CONSTRAINT uk_workspace_group_connection UNIQUE NULLS NOT DISTINCT (workspace_id, connection_id);

ALTER TABLE ONLY gitlab.approval
    ADD CONSTRAINT uq_approval UNIQUE (merge_request_id, user_id);

ALTER TABLE ONLY gitlab."group"
    ADD CONSTRAINT uq_group UNIQUE (connection_id, native_id);

ALTER TABLE ONLY gitlab.issue
    ADD CONSTRAINT uq_issue UNIQUE (server_id, native_id);

ALTER TABLE ONLY gitlab.label
    ADD CONSTRAINT uq_label UNIQUE (server_id, native_id);

ALTER TABLE ONLY gitlab.merge_request
    ADD CONSTRAINT uq_merge_request UNIQUE (server_id, native_id);

ALTER TABLE ONLY gitlab.milestone
    ADD CONSTRAINT uq_milestone UNIQUE (server_id, native_id);

ALTER TABLE ONLY gitlab.note
    ADD CONSTRAINT uq_note UNIQUE (server_id, native_id);

ALTER TABLE ONLY gitlab.project
    ADD CONSTRAINT uq_project UNIQUE (server_id, native_id);

ALTER TABLE ONLY gitlab.project
    ADD CONSTRAINT uq_project_path UNIQUE (server_id, path_with_namespace);

ALTER TABLE ONLY gitlab.workspace_group
    ADD CONSTRAINT workspace_group_pkey PRIMARY KEY (group_id);

ALTER TABLE ONLY gitlab.workspace_group_settings
    ADD CONSTRAINT workspace_group_settings_pkey PRIMARY KEY (workspace_id, group_id);

ALTER TABLE ONLY lifecycle_private.export_expiry_queue
    ADD CONSTRAINT export_expiry_queue_pkey PRIMARY KEY (transaction_id, account_id);

ALTER TABLE ONLY lifecycle_private.sweep_key
    ADD CONSTRAINT sweep_key_pkey PRIMARY KEY (singleton);

ALTER TABLE ONLY outline.collection
    ADD CONSTRAINT outline_collection_pkey PRIMARY KEY (id);

ALTER TABLE ONLY outline.document
    ADD CONSTRAINT outline_document_pkey PRIMARY KEY (id);

ALTER TABLE ONLY outline.collection
    ADD CONSTRAINT uk_outline_collection UNIQUE (workspace_id, connection_id, collection_id);

ALTER TABLE ONLY outline.document
    ADD CONSTRAINT uk_outline_document UNIQUE (workspace_id, connection_id, document_id);

ALTER TABLE ONLY public.account_export
    ADD CONSTRAINT account_export_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.account
    ADD CONSTRAINT account_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.activity_automation
    ADD CONSTRAINT "activity_automationPK" PRIMARY KEY (user_id, workspace_id);

ALTER TABLE ONLY public.agent_action
    ADD CONSTRAINT "agent_actionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.artifact_dependency
    ADD CONSTRAINT artifact_dependency_pk PRIMARY KEY (workspace_id, artifact_id, ordinal);

ALTER TABLE ONLY public.artifact
    ADD CONSTRAINT artifact_pk PRIMARY KEY (workspace_id, id);

ALTER TABLE ONLY public.auth_event
    ADD CONSTRAINT pk_auth_event PRIMARY KEY (id, occurred_at);

ALTER TABLE ONLY public.auth_rate_limit_bucket
    ADD CONSTRAINT auth_rate_limit_bucket_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.board_feedback
    ADD CONSTRAINT "board_feedbackPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.board_feedback_source
    ADD CONSTRAINT "board_feedback_sourcePK" PRIMARY KEY (feedback_id, ordinal);

ALTER TABLE ONLY public.evaluation_case
    ADD CONSTRAINT evaluation_case_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.workflow_conversation
    ADD CONSTRAINT workflow_conversation_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.captured_version
    ADD CONSTRAINT captured_version_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.captured_work
    ADD CONSTRAINT captured_work_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.case_expectation
    ADD CONSTRAINT case_expectation_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.client_session
    ADD CONSTRAINT "client_sessionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.client_sign_in_handoff
    ADD CONSTRAINT "client_sign_in_handoffPK" PRIMARY KEY (code_hash);

ALTER TABLE ONLY git.account_question
    ADD CONSTRAINT "account_questionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.config_audit_event
    ADD CONSTRAINT config_audit_event_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.connection_public_address
    ADD CONSTRAINT "connection_public_addressPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.connection_webhook_registration
    ADD CONSTRAINT connection_webhook_registrationpk PRIMARY KEY (id);

ALTER TABLE ONLY public.connection_webhook
    ADD CONSTRAINT connection_webhookpk PRIMARY KEY (id);

ALTER TABLE ONLY public.database_restore
    ADD CONSTRAINT "database_restorePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.event_publication
    ADD CONSTRAINT event_publication_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.evidence
    ADD CONSTRAINT evidence_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.llm_model_price
    ADD CONSTRAINT ex_llm_model_price_no_overlap EXCLUDE USING gist (model_id WITH =, tstzrange(effective_from, effective_to) WITH &&);

ALTER TABLE ONLY public.feedback_delivery_ended_session
    ADD CONSTRAINT feedback_delivery_ended_session_pkey PRIMARY KEY (item_id, session);

ALTER TABLE ONLY public.feedback_delivery
    ADD CONSTRAINT feedback_delivery_pkey PRIMARY KEY (item_id, problem_id, person, place);

ALTER TABLE ONLY public.feedback_delivery_problem
    ADD CONSTRAINT feedback_delivery_problem_pkey PRIMARY KEY (item_id, problem_id);

ALTER TABLE ONLY public.feedback_preference
    ADD CONSTRAINT feedback_preference_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.feedback_response
    ADD CONSTRAINT feedback_response_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.mentoring_organization
    ADD CONSTRAINT "mentoring_organizationPK" PRIMARY KEY (organization_id);

ALTER TABLE ONLY public.mentoring_settings
    ADD CONSTRAINT "mentoring_settingsPK" PRIMARY KEY (workspace_id);

ALTER TABLE ONLY public.mentoring_connection
    ADD CONSTRAINT "mentoring_connectionPK" PRIMARY KEY (connection_id);

ALTER TABLE ONLY public.review_organization
    ADD CONSTRAINT "review_organizationPK" PRIMARY KEY (organization_id);

ALTER TABLE ONLY git.repository
    ADD CONSTRAINT git_repository_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.host_pairing
    ADD CONSTRAINT host_pairingpk PRIMARY KEY (id);

ALTER TABLE ONLY public.identity
    ADD CONSTRAINT identity_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.identity_restriction
    ADD CONSTRAINT identity_restriction_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.issued_jwt
    ADD CONSTRAINT issued_jwt_pkey PRIMARY KEY (jti);

ALTER TABLE ONLY public.item_connection
    ADD CONSTRAINT item_connection_pkey PRIMARY KEY (workspace_id, connection_id, item_id);

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT item_event_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.item_news_head
    ADD CONSTRAINT item_news_head_pkey PRIMARY KEY (item_id);

ALTER TABLE ONLY public.item_news
    ADD CONSTRAINT item_news_pkey PRIMARY KEY (item_id, n);

ALTER TABLE ONLY public.item
    ADD CONSTRAINT item_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.jwt_signing_key
    ADD CONSTRAINT jwt_signing_key_pkey PRIMARY KEY (kid);

ALTER TABLE ONLY public.plan_goal
    ADD CONSTRAINT plan_goal_pkey PRIMARY KEY (id);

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

ALTER TABLE ONLY public.plan_program
    ADD CONSTRAINT "plan_programPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.plan_program_person
    ADD CONSTRAINT "plan_program_personPK" PRIMARY KEY (program_id, role, account_id);

ALTER TABLE ONLY public.plan_step
    ADD CONSTRAINT "plan_stepPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.plan_program_version
    ADD CONSTRAINT "plan_program_versionPK" PRIMARY KEY (program_id, number);

ALTER TABLE ONLY public.notice
    ADD CONSTRAINT "noticePK" PRIMARY KEY (workspace_id, tool, cause);

ALTER TABLE ONLY public.notification_subscription
    ADD CONSTRAINT "notification_subscriptionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.operator_statement
    ADD CONSTRAINT "operator_statementPK" PRIMARY KEY (organization_id);

ALTER TABLE ONLY public.own_note
    ADD CONSTRAINT own_note_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.passkey_challenge
    ADD CONSTRAINT "passkey_challengePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.passkey_credential
    ADD CONSTRAINT "passkey_credentialPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.passkey_recovery_code
    ADD CONSTRAINT "passkey_recovery_codePK" PRIMARY KEY (hash);

ALTER TABLE ONLY public.person_data_request
    ADD CONSTRAINT "person_data_requestPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.person_quiet
    ADD CONSTRAINT person_quiet_pkey PRIMARY KEY (workspace_id, account_id);

ALTER TABLE ONLY public.personal_model_assignment
    ADD CONSTRAINT "personal_model_assignmentPK" PRIMARY KEY (organization_id, tier);

ALTER TABLE ONLY public.account_feature
    ADD CONSTRAINT pk_account_feature PRIMARY KEY (account_id, flag);

ALTER TABLE ONLY git.commit_file
    ADD CONSTRAINT pk_commit_file_change PRIMARY KEY (id);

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

ALTER TABLE ONLY git.commit
    ADD CONSTRAINT pk_git_commit PRIMARY KEY (id);

ALTER TABLE ONLY public.integration_server
    ADD CONSTRAINT pk_identity_provider PRIMARY KEY (id);

ALTER TABLE ONLY public.instance_llm_settings
    ADD CONSTRAINT pk_instance_llm_settings PRIMARY KEY (id);

ALTER TABLE ONLY public.llm_budget
    ADD CONSTRAINT pk_llm_budget PRIMARY KEY (id);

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

ALTER TABLE ONLY public.restore_target_read
    ADD CONSTRAINT pk_restore_target_read PRIMARY KEY (workspace_id, provider_target, barrier_held_since);

ALTER TABLE ONLY public.shedlock
    ADD CONSTRAINT pk_shedlock PRIMARY KEY (name);

ALTER TABLE ONLY public.sync_job
    ADD CONSTRAINT pk_sync_job PRIMARY KEY (id);

ALTER TABLE ONLY public.workspace_llm_connection
    ADD CONSTRAINT pk_workspace_llm_connection PRIMARY KEY (id);

ALTER TABLE ONLY public.workspace_llm_model
    ADD CONSTRAINT pk_workspace_llm_model PRIMARY KEY (id);

ALTER TABLE ONLY public.workspace_model_assignment
    ADD CONSTRAINT pk_workspace_model_assignment PRIMARY KEY (id);

ALTER TABLE ONLY public.privacy_journal
    ADD CONSTRAINT "privacy_journalPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.privacy_journal_backup_horizon
    ADD CONSTRAINT "privacy_journal_backup_horizonPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.privacy_journal_prune_floor
    ADD CONSTRAINT "privacy_journal_prune_floorPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.problem
    ADD CONSTRAINT problem_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.provenance_signing_key
    ADD CONSTRAINT "provenance_signing_keyPK" PRIMARY KEY (kid);

ALTER TABLE ONLY public.provider_credential_pause
    ADD CONSTRAINT "provider_credential_pausePK" PRIMARY KEY (connection_id);

ALTER TABLE ONLY public.provider_event
    ADD CONSTRAINT provider_event_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.provider_event_step
    ADD CONSTRAINT provider_event_step_pkey PRIMARY KEY (event_id, step_name);

ALTER TABLE ONLY public.provider_resource_operation_owner
    ADD CONSTRAINT provider_resource_operation_owner_pkey PRIMARY KEY (workspace_id, connection_id, operation_id);

ALTER TABLE ONLY public.provider_resource_operation
    ADD CONSTRAINT provider_resource_operation_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.public_usage_policy
    ADD CONSTRAINT pk_public_usage_policy PRIMARY KEY (id);

ALTER TABLE ONLY public.restore_barrier
    ADD CONSTRAINT restore_barrier_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.check_mark
    ADD CONSTRAINT check_mark_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.review_check
    ADD CONSTRAINT result_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.review_assignment
    ADD CONSTRAINT review_assignment_pkey PRIMARY KEY (run_id);

ALTER TABLE ONLY public.review_batch
    ADD CONSTRAINT review_batch_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.review_batch_target
    ADD CONSTRAINT review_batch_target_pkey PRIMARY KEY (batch_id, item_id);

ALTER TABLE ONLY public.review_feedback
    ADD CONSTRAINT "review_feedbackPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.review_item_copied_identity
    ADD CONSTRAINT "review_item_copied_identityPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.review_item
    ADD CONSTRAINT review_item_pkey PRIMARY KEY (review_id, practice_id, item_id);

ALTER TABLE ONLY public.review_occasion
    ADD CONSTRAINT review_occasion_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.review_person
    ADD CONSTRAINT review_person_pkey PRIMARY KEY (workspace_id, review_id, account_id, role);

ALTER TABLE ONLY public.review
    ADD CONSTRAINT review_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.review_practice
    ADD CONSTRAINT review_practice_pkey PRIMARY KEY (review_id, practice_id);

ALTER TABLE ONLY public.review_schedule
    ADD CONSTRAINT review_schedule_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.review_scope_repository
    ADD CONSTRAINT review_scope_repository_pkey PRIMARY KEY (item_id, workspace_id);

ALTER TABLE ONLY public.review_settings
    ADD CONSTRAINT "review_settingsPK" PRIMARY KEY (workspace_id);

ALTER TABLE ONLY public.review_target
    ADD CONSTRAINT review_target_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.run_event
    ADD CONSTRAINT run_event_pk PRIMARY KEY (workspace_id, run_id, "position");

ALTER TABLE ONLY public.send_intent
    ADD CONSTRAINT send_intent_pkey PRIMARY KEY (item_id, intent_key);

ALTER TABLE ONLY public.send_pass
    ADD CONSTRAINT send_pass_pkey PRIMARY KEY (item_id, sender);

ALTER TABLE ONLY public.session_item_read
    ADD CONSTRAINT session_item_read_pkey PRIMARY KEY (item_id, session);

ALTER TABLE ONLY public.session_person
    ADD CONSTRAINT session_person_pkey PRIMARY KEY (workspace_id, session, subject);

ALTER TABLE ONLY public.session
    ADD CONSTRAINT session_pkey PRIMARY KEY (address);

ALTER TABLE ONLY public.finding
    ADD CONSTRAINT finding_pk PRIMARY KEY (id);

ALTER TABLE ONLY public.system_secret
    ADD CONSTRAINT system_secret_pkey PRIMARY KEY (name);

ALTER TABLE ONLY public.account
    ADD CONSTRAINT uc_accountpasskey_user_handle_col UNIQUE (passkey_user_handle);

ALTER TABLE ONLY public.privacy_journal
    ADD CONSTRAINT uc_privacy_journalentry_id_col UNIQUE (entry_id);

ALTER TABLE ONLY public.workspace
    ADD CONSTRAINT uc_workspacepersonal_account_id_col UNIQUE (personal_account_id, organization_id);

ALTER TABLE ONLY public.workspace
    ADD CONSTRAINT uq_workspace_slug UNIQUE (organization_id, slug);

ALTER TABLE ONLY public.agent_action
    ADD CONSTRAINT uk_agent_action_delivery_key UNIQUE NULLS NOT DISTINCT (workspace_id, delivery_key);

ALTER TABLE ONLY public.agent_action
    ADD CONSTRAINT uk_agent_action_idempotency_key UNIQUE (idempotency_key);

ALTER TABLE ONLY public.artifact
    ADD CONSTRAINT uk_artifact_request UNIQUE (workspace_id, request_key);

ALTER TABLE ONLY public.board_feedback
    ADD CONSTRAINT uk_board_feedback_review UNIQUE (review_id, workspace_id);

ALTER TABLE ONLY public.board_feedback
    ADD CONSTRAINT uk_board_feedback_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.evaluation_case
    ADD CONSTRAINT uk_evaluation_case_owner UNIQUE (id, workspace_id, account_id);

ALTER TABLE ONLY public.evaluation_case
    ADD CONSTRAINT uk_evaluation_case_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.captured_version
    ADD CONSTRAINT uk_captured_version_request UNIQUE (workspace_id, account_id, request_key);

ALTER TABLE ONLY public.captured_version
    ADD CONSTRAINT uk_captured_version_sequence UNIQUE (work_id, sequence_number);

ALTER TABLE ONLY public.captured_version
    ADD CONSTRAINT uk_captured_version_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.captured_work
    ADD CONSTRAINT uk_captured_work_source UNIQUE (workspace_id, kind, source_key);

ALTER TABLE ONLY public.captured_work
    ADD CONSTRAINT uk_captured_work_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.case_expectation
    ADD CONSTRAINT uk_case_expectation_about UNIQUE NULLS NOT DISTINCT (workspace_id, case_id, practice_id, about_account_id, about_role);

ALTER TABLE ONLY public.evidence
    ADD CONSTRAINT uk_evidence_ordinal UNIQUE (check_id, workspace_id, ordinal);

ALTER TABLE ONLY public.evidence
    ADD CONSTRAINT uk_evidence_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.feedback_response
    ADD CONSTRAINT uk_feedback_response_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.host_pairing
    ADD CONSTRAINT uk_host_pairing_code UNIQUE (code_hash);

ALTER TABLE ONLY public.identity_restriction
    ADD CONSTRAINT uk_identity_restriction_key UNIQUE (server_id, provider_user_key, provider_team_id, kind);

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT uk_item_event_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.item_news_head
    ADD CONSTRAINT uk_item_news_head_workspace UNIQUE (item_id, workspace_id);

ALTER TABLE ONLY public.item_news
    ADD CONSTRAINT uk_item_news_id UNIQUE (item_id, news_id);

ALTER TABLE ONLY public.item
    ADD CONSTRAINT uk_item_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.llm_budget
    ADD CONSTRAINT uk_llm_budget_purse UNIQUE NULLS NOT DISTINCT (organization_id, workspace_id, purse);

ALTER TABLE ONLY public.llm_usage_event
    ADD CONSTRAINT uk_llm_usage_event_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.llm_usage_event
    ADD CONSTRAINT uk_llm_usage_runtime_attempt UNIQUE (workspace_id, source_id, runtime_call, source_attempt);

ALTER TABLE ONLY public.plan_program
    ADD CONSTRAINT uk_plan_program_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.plan_step
    ADD CONSTRAINT uk_plan_step_program UNIQUE (account_id, program_id, step_key);

ALTER TABLE ONLY public.notification_subscription
    ADD CONSTRAINT uk_notification_subscription_account_kind UNIQUE (account_id, kind);

ALTER TABLE ONLY public.notification_subscription
    ADD CONSTRAINT uk_notification_subscription_token UNIQUE (unsubscribe_token_hash);

ALTER TABLE ONLY public.problem
    ADD CONSTRAINT uk_problem_subject UNIQUE NULLS NOT DISTINCT (workspace_id, item_id, practice_id, about_account_id, about_role, key);

ALTER TABLE ONLY public.problem
    ADD CONSTRAINT uk_problem_workspace UNIQUE (id, workspace_id);


ALTER TABLE ONLY public.review_check
    ADD CONSTRAINT uk_check_about UNIQUE (id, about_account_id, workspace_id);

ALTER TABLE ONLY public.review_check
    ADD CONSTRAINT uk_check_assignment UNIQUE (id, practice_id, item_id, workspace_id);

ALTER TABLE ONLY public.check_mark
    ADD CONSTRAINT uk_check_mark_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.review_check
    ADD CONSTRAINT uk_check_target UNIQUE (workspace_id, target_id);

ALTER TABLE ONLY public.review_check
    ADD CONSTRAINT uk_check_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.review_assignment
    ADD CONSTRAINT uk_review_assignment_review UNIQUE (workspace_id, review_id, run_id);

ALTER TABLE ONLY public.review_assignment
    ADD CONSTRAINT uk_review_assignment_run UNIQUE (workspace_id, run_id);

ALTER TABLE ONLY public.review_batch
    ADD CONSTRAINT uk_review_batch_request UNIQUE (workspace_id, request_key);

ALTER TABLE ONLY public.review_batch_target
    ADD CONSTRAINT uk_review_batch_target_tenant UNIQUE (batch_id, item_id, workspace_id);

ALTER TABLE ONLY public.review_batch
    ADD CONSTRAINT uk_review_batch_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.review_feedback
    ADD CONSTRAINT uk_review_feedback_audience UNIQUE NULLS NOT DISTINCT (review_id, audience, account_id);

ALTER TABLE ONLY public.review_item
    ADD CONSTRAINT uk_review_item_workspace UNIQUE (review_id, practice_id, item_id, workspace_id);

ALTER TABLE ONLY public.review_practice
    ADD CONSTRAINT uk_review_practice_tenant UNIQUE (review_id, practice_id, workspace_id);

ALTER TABLE ONLY public.review
    ADD CONSTRAINT uk_review_request UNIQUE (workspace_id, request_key);

ALTER TABLE ONLY public.review_schedule
    ADD CONSTRAINT uk_review_schedule_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.review_schedule
    ADD CONSTRAINT uk_review_schedule_workspace_kind UNIQUE (workspace_id, kind);

ALTER TABLE ONLY public.review
    ADD CONSTRAINT uk_review_workspace UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.send_intent
    ADD CONSTRAINT uk_send_intent_key UNIQUE (workspace_id, intent_key);

ALTER TABLE ONLY public.finding
    ADD CONSTRAINT uk_finding_problem UNIQUE (check_id, workspace_id, problem_id);

ALTER TABLE ONLY public.workflow_version
    ADD CONSTRAINT uk_workflow_version_digest UNIQUE (workspace_id, workflow_key, digest);

ALTER TABLE ONLY public.workflow_version
    ADD CONSTRAINT uk_workflow_version_head UNIQUE (workspace_id, workflow_key, id);

ALTER TABLE ONLY public.workflow_version
    ADD CONSTRAINT uk_workflow_version_number UNIQUE (workspace_id, workflow_key, version);

ALTER TABLE ONLY public.workflow_version
    ADD CONSTRAINT uk_workflow_version_workspace_id UNIQUE (id, workspace_id);

ALTER TABLE ONLY public.workspace_join_link
    ADD CONSTRAINT uk_workspace_join_link_token UNIQUE (token);

ALTER TABLE ONLY public.workspace_model_assignment
    ADD CONSTRAINT uk_workspace_model_assignment_purpose_tier UNIQUE (workspace_id, purpose, data_handling_tier);

ALTER TABLE ONLY public.connection_webhook
    ADD CONSTRAINT uq_connection_webhook_project UNIQUE NULLS NOT DISTINCT (registration_id, workspace_id, target, project_id, subscription);

ALTER TABLE ONLY public.connection_webhook_registration
    ADD CONSTRAINT uq_connection_webhook_registration_connection UNIQUE (connection_id, workspace_id);

ALTER TABLE ONLY public.connection_webhook_registration
    ADD CONSTRAINT uq_connection_webhook_registration_target UNIQUE (id, workspace_id, target);

ALTER TABLE ONLY public.connection
    ADD CONSTRAINT uq_connection_workspace_provider_team UNIQUE (workspace_id, kind, provider_team_id);

ALTER TABLE ONLY public.feedback_preference
    ADD CONSTRAINT uq_feedback_preference_on UNIQUE NULLS NOT DISTINCT (account_id, on_kind, on_id);

ALTER TABLE ONLY github.commit
    ADD CONSTRAINT pk_commit PRIMARY KEY (commit_id);

ALTER TABLE ONLY git.commit
    ADD CONSTRAINT uq_git_commit_id_repository UNIQUE (id, repository_id);

ALTER TABLE ONLY git.commit
    ADD CONSTRAINT uq_git_commit_sha_repository UNIQUE (sha, repository_id);

ALTER TABLE ONLY git.repository
    ADD CONSTRAINT uq_git_repository UNIQUE (server_id, native_id);

ALTER TABLE ONLY git.repository
    ADD CONSTRAINT uq_git_repository_identity UNIQUE (id, server_id, native_id);

ALTER TABLE ONLY git.repository
    ADD CONSTRAINT uq_git_repository_server UNIQUE (id, server_id);

ALTER TABLE ONLY public.integration_server
    ADD CONSTRAINT uq_integration_server UNIQUE (organization_id, type, server_url);

ALTER TABLE ONLY public.issued_jwt
    ADD CONSTRAINT uq_issued_jwt_refresh_token_hash UNIQUE (refresh_token_hash);

ALTER TABLE ONLY public.login_provider
    ADD CONSTRAINT uq_login_provider_registration UNIQUE (organization_id, registration_id);

ALTER TABLE ONLY public.login_provider
    ADD CONSTRAINT uq_login_provider_server UNIQUE (organization_id, server_id);

ALTER TABLE ONLY public.own_note
    ADD CONSTRAINT uq_own_note_account UNIQUE (account_id);

ALTER TABLE ONLY public.provider_resource_operation
    ADD CONSTRAINT uq_provider_resource_operation_identity UNIQUE (identity_hash);

ALTER TABLE ONLY public.provider_user
    ADD CONSTRAINT uq_provider_user_person UNIQUE (server_id, provider_user_key, provider_team_id);

ALTER TABLE ONLY public.provider_user
    ADD CONSTRAINT uq_provider_user_server UNIQUE (id, server_id);

ALTER TABLE ONLY public.provider_user
    ADD CONSTRAINT provider_user_pkey PRIMARY KEY (id);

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

ALTER TABLE ONLY public.workflow_decision
    ADD CONSTRAINT workflow_decision_pkey PRIMARY KEY (workspace_id, workflow_key, revision);

ALTER TABLE ONLY public.workflow_head
    ADD CONSTRAINT workflow_head_pk PRIMARY KEY (workspace_id, workflow_key);

ALTER TABLE ONLY public.workflow_version
    ADD CONSTRAINT "workflow_versionPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.workspace
    ADD CONSTRAINT "workspacePK" PRIMARY KEY (id);

ALTER TABLE ONLY public.workspace_join_link
    ADD CONSTRAINT "workspace_join_linkPK" PRIMARY KEY (workspace_id);

ALTER TABLE ONLY public.workspace_namespace_erasure_connection
    ADD CONSTRAINT "workspace_namespace_erasure_connectionPK" PRIMARY KEY (connection_id, workspace_id);

ALTER TABLE ONLY public.workspace_onboarding_settings
    ADD CONSTRAINT "workspace_onboarding_settingsPK" PRIMARY KEY (workspace_id);

ALTER TABLE ONLY public.workspace_slug_history
    ADD CONSTRAINT "workspace_slug_historyPK" PRIMARY KEY (id);

ALTER TABLE ONLY public.workspace_slug_reservation
    ADD CONSTRAINT "workspace_slug_reservationPK" PRIMARY KEY (organization_id, slug);

ALTER TABLE ONLY public.workspace_sync_state
    ADD CONSTRAINT workspace_sync_state_pkey PRIMARY KEY (id);

ALTER TABLE ONLY slack.channel_member
    ADD CONSTRAINT pk_slack_channel_member PRIMARY KEY (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_user_id);

ALTER TABLE ONLY slack.participant_consent
    ADD CONSTRAINT pk_slack_participant_consent PRIMARY KEY (slack_team_id, slack_user_id, workspace_id);

ALTER TABLE ONLY slack.channel_consent_event
    ADD CONSTRAINT slack_channel_consent_event_pkey PRIMARY KEY (id);

ALTER TABLE ONLY slack.message
    ADD CONSTRAINT slack_message_pkey PRIMARY KEY (id);

ALTER TABLE ONLY slack.channel
    ADD CONSTRAINT slack_monitored_channel_pkey PRIMARY KEY (id);

ALTER TABLE ONLY slack.thread
    ADD CONSTRAINT slack_thread_pkey PRIMARY KEY (id);

ALTER TABLE ONLY slack.message
    ADD CONSTRAINT uk_slack_message UNIQUE NULLS NOT DISTINCT (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_ts);

ALTER TABLE ONLY slack.channel
    ADD CONSTRAINT uk_slack_monitor_source UNIQUE (workspace_id, connection_id, slack_team_id, slack_channel_id);

ALTER TABLE ONLY slack.channel
    ADD CONSTRAINT uk_slack_monitored_channel UNIQUE (workspace_id, slack_channel_id);

ALTER TABLE ONLY slack.thread
    ADD CONSTRAINT uk_slack_thread UNIQUE NULLS NOT DISTINCT (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_thread_ts);

CREATE INDEX idx_comment_author_id ON github.comment USING btree (author_id);

CREATE INDEX idx_comment_created_at ON github.comment USING btree (created_at);

CREATE INDEX idx_comment_issue ON github.comment USING btree (issue_id, id);

CREATE INDEX idx_comment_pull_request ON github.comment USING btree (pull_request_id, id);

CREATE INDEX idx_connected_repository_provider_native ON github.connected_repository USING btree (server_id, native_id, id);

CREATE INDEX idx_issue_assignee_user_id ON github.issue_assignee USING btree (user_id);

CREATE INDEX idx_issue_author_id ON github.issue USING btree (author_id);

CREATE INDEX idx_issue_closed_by_id ON github.issue USING btree (closed_by_id);

CREATE INDEX idx_issue_created ON github.issue USING btree (repository_id, created_at) WHERE (deleted_at IS NULL);

CREATE INDEX idx_issue_issue_type_id ON github.issue USING btree (issue_type_id);

CREATE INDEX idx_issue_label_label_id ON github.issue_label USING btree (label_id);

CREATE INDEX idx_issue_live ON github.issue USING btree (repository_id, COALESCE(updated_at, created_at)) WHERE (deleted_at IS NULL);

CREATE INDEX idx_issue_milestone_id ON github.issue USING btree (milestone_id);

CREATE INDEX idx_issue_native ON github.issue USING btree (server_id, native_id);

CREATE INDEX idx_label_provider ON github.label USING btree (server_id);

CREATE INDEX idx_milestone_creator_id ON github.milestone USING btree (creator_id);

CREATE INDEX idx_milestone_provider ON github.milestone USING btree (server_id);

CREATE INDEX idx_milestone_repository_id ON github.milestone USING btree (repository_id);

CREATE INDEX idx_organization_member_user_id ON github.organization_member USING btree (user_id);

CREATE INDEX idx_pull_request_assignee_user ON github.pull_request_assignee USING btree (user_id);

CREATE INDEX idx_pull_request_author ON github.pull_request USING btree (author_id);

CREATE INDEX idx_pull_request_closed_by ON github.pull_request USING btree (closed_by_id);

CREATE INDEX idx_pull_request_commit_pull_request ON github.pull_request_commit USING btree (pull_request_id);

CREATE INDEX idx_pull_request_label_label ON github.pull_request_label USING btree (label_id);

CREATE INDEX idx_pull_request_created ON github.pull_request USING btree (repository_id, created_at) WHERE (deleted_at IS NULL);

CREATE INDEX idx_pull_request_live ON github.pull_request USING btree (repository_id, COALESCE(updated_at, created_at)) WHERE (deleted_at IS NULL);

CREATE INDEX idx_pull_request_merged_by ON github.pull_request USING btree (merged_by_id);

CREATE INDEX idx_pull_request_milestone ON github.pull_request USING btree (milestone_id);

CREATE INDEX idx_pull_request_native ON github.pull_request USING btree (server_id, native_id);

CREATE INDEX idx_repository_access_provider_reader ON github.repository_access USING btree (server_id, reader_native_id);

CREATE INDEX idx_repository_collaborator_user_id ON github.repository_collaborator USING btree (user_id);

CREATE INDEX idx_commit_git_commit ON github.commit (commit_id, repository_id);

CREATE INDEX idx_commit_repository ON github.commit USING btree (repository_id, metadata_state);

CREATE INDEX idx_repository_git_repository ON github.repository USING btree (id, server_id, native_id);

CREATE INDEX idx_repository_name_with_owner ON github.repository USING btree (name_with_owner);

CREATE INDEX idx_repository_organization_id ON github.repository USING btree (organization_id);

CREATE INDEX idx_requested_reviewer_requested_by ON github.requested_reviewer USING btree (requested_by_id);

CREATE INDEX idx_requested_reviewer_user_id ON github.requested_reviewer USING btree (user_id);

CREATE INDEX idx_requested_team_requested_by ON github.requested_team USING btree (requested_by_id);

CREATE INDEX idx_requested_team_team ON github.requested_team USING btree (team_id);

CREATE INDEX idx_review_author_id ON github.review USING btree (author_id);

CREATE INDEX idx_review_comment_author_id ON github.review_comment USING btree (author_id);

CREATE INDEX idx_review_comment_in_reply_to_id ON github.review_comment USING btree (in_reply_to_id);

CREATE INDEX idx_review_comment_pull_request ON github.review_comment USING btree (pull_request_id, id);

CREATE INDEX idx_review_comment_review_reply ON github.review_comment USING btree (review_id, in_reply_to_id);

CREATE INDEX idx_review_comment_thread ON github.review_comment USING btree (thread_id);

CREATE INDEX idx_review_pull_request_id ON github.review USING btree (pull_request_id);

CREATE INDEX idx_review_submitted_at ON github.review USING btree (submitted_at);

CREATE INDEX idx_review_thread_pull_request ON github.review_thread USING btree (pull_request_id);

CREATE INDEX idx_review_thread_resolved_by ON github.review_thread USING btree (resolved_by_id);

CREATE INDEX idx_team_member_user_id ON github.team_member USING btree (user_id);

CREATE INDEX idx_team_repository_team ON github.team_repository USING btree (team_id);

CREATE INDEX idx_workspace_team_workspace ON github.workspace_team USING btree (workspace_id);


CREATE UNIQUE INDEX uk_connected_repository_path ON github.connected_repository USING btree (workspace_id, connection_id, lower((name_with_owner)::text));

CREATE INDEX ix_workspace_organization_organization ON github.workspace_organization USING btree (organization_id);

CREATE INDEX idx_approval_user ON gitlab.approval USING btree (user_id);

CREATE INDEX idx_connected_project_native ON gitlab.connected_project USING btree (server_id, native_id, id);

CREATE INDEX idx_discussion_issue ON gitlab.discussion USING btree (issue_id);

CREATE INDEX idx_discussion_merge_request ON gitlab.discussion USING btree (merge_request_id);

CREATE INDEX idx_discussion_provider ON gitlab.discussion USING btree (server_id);

CREATE INDEX idx_discussion_resolved_by ON gitlab.discussion USING btree (resolved_by_id);

CREATE INDEX idx_group_member_user ON gitlab.group_member USING btree (user_id);

CREATE INDEX idx_group_parent ON gitlab."group" USING btree (parent_group_id);

CREATE INDEX idx_issue_assignee_user ON gitlab.issue_assignee USING btree (user_id);

CREATE INDEX idx_issue_author ON gitlab.issue USING btree (author_id);

CREATE INDEX idx_issue_closed_by ON gitlab.issue USING btree (closed_by_id);

CREATE INDEX idx_issue_label_label ON gitlab.issue_label USING btree (label_id);

CREATE INDEX idx_issue_created ON gitlab.issue USING btree (project_id, created_at) WHERE (deleted_at IS NULL);

CREATE INDEX idx_issue_live ON gitlab.issue USING btree (project_id, COALESCE(updated_at, created_at)) WHERE (deleted_at IS NULL);

CREATE INDEX idx_issue_milestone ON gitlab.issue USING btree (milestone_id);

CREATE INDEX idx_item_retry_oldest ON gitlab.item_retry USING btree (workspace_id, connected_project_id, kind, last_attempt_at, iid);

CREATE INDEX idx_merge_request_assignee_user ON gitlab.merge_request_assignee USING btree (user_id);

CREATE INDEX idx_merge_request_author ON gitlab.merge_request USING btree (author_id);

CREATE INDEX idx_merge_request_closed_by ON gitlab.merge_request USING btree (closed_by_id);

CREATE INDEX idx_merge_request_commit_commit ON gitlab.merge_request_commit USING btree (commit_id);

CREATE INDEX idx_merge_request_label_label ON gitlab.merge_request_label USING btree (label_id);

CREATE INDEX idx_merge_request_created ON gitlab.merge_request USING btree (project_id, created_at) WHERE (deleted_at IS NULL);

CREATE INDEX idx_merge_request_live ON gitlab.merge_request USING btree (project_id, COALESCE(updated_at, created_at)) WHERE (deleted_at IS NULL);

CREATE INDEX idx_merge_request_merge_user ON gitlab.merge_request USING btree (merge_user_id);

CREATE INDEX idx_merge_request_milestone ON gitlab.merge_request USING btree (milestone_id);

CREATE INDEX idx_milestone_creator ON gitlab.milestone USING btree (creator_id);

CREATE INDEX idx_note_author ON gitlab.note USING btree (author_id);

CREATE INDEX idx_note_discussion ON gitlab.note USING btree (discussion_id);

CREATE INDEX idx_note_issue ON gitlab.note USING btree (issue_id);

CREATE INDEX idx_note_merge_request ON gitlab.note USING btree (merge_request_id);

CREATE INDEX idx_project_access_connected_project ON gitlab.project_access USING btree (workspace_id, connected_project_id);

CREATE INDEX idx_project_access_reader ON gitlab.project_access USING btree (server_id, reader_native_id);

CREATE INDEX idx_project_git_repository ON gitlab.project USING btree (id, server_id, native_id);

CREATE INDEX idx_project_group ON gitlab.project USING btree (group_id);

CREATE INDEX idx_project_member_user ON gitlab.project_member USING btree (user_id);

CREATE INDEX idx_reviewer_requested_by ON gitlab.reviewer USING btree (requested_by_id);

CREATE INDEX idx_reviewer_user ON gitlab.reviewer USING btree (user_id);

CREATE INDEX idx_stopped_project_provider ON gitlab.stopped_project USING btree (server_id);

CREATE INDEX idx_workspace_group_settings_group ON gitlab.workspace_group_settings USING btree (group_id);


CREATE UNIQUE INDEX uk_connected_project_path ON gitlab.connected_project USING btree (workspace_id, connection_id, lower((path_with_namespace)::text));

CREATE UNIQUE INDEX uq_discussion ON gitlab.discussion USING btree (merge_request_id, issue_id, native_id) NULLS NOT DISTINCT WHERE (native_id IS NOT NULL);

CREATE UNIQUE INDEX uq_issue_iid ON gitlab.issue USING btree (project_id, iid) WHERE (deleted_at IS NULL);

CREATE UNIQUE INDEX uq_label_group_name ON gitlab.label USING btree (group_id, name);

CREATE UNIQUE INDEX uq_label_project_name ON gitlab.label USING btree (project_id, name);

CREATE UNIQUE INDEX uq_merge_request_iid ON gitlab.merge_request USING btree (project_id, iid) WHERE (deleted_at IS NULL);

CREATE UNIQUE INDEX uq_milestone_group_iid ON gitlab.milestone USING btree (group_id, iid);

CREATE UNIQUE INDEX uq_milestone_project_iid ON gitlab.milestone USING btree (project_id, iid);

CREATE INDEX ix_outline_collection_pending_sync ON outline.collection USING btree (workspace_id) WHERE (((state)::text = 'ENABLED'::text) AND ((sync_status)::text = 'PENDING'::text));

CREATE INDEX ix_outline_document_collection ON outline.document USING btree (workspace_id, collection_id);

CREATE INDEX ix_outline_document_projection ON outline.document USING btree (workspace_id, deleted_at NULLS FIRST, outline_updated_at DESC NULLS LAST, id);

CREATE INDEX ix_outline_document_slug ON outline.document USING btree (workspace_id, slug);

CREATE INDEX ix_auth_event_account_occurred ON public.auth_event USING btree (account_id, occurred_at DESC) WHERE (account_id IS NOT NULL);

CREATE INDEX idx_auth_event_acting_account_id ON public.auth_event USING btree (acting_account_id);

CREATE INDEX ix_auth_event_failure_ip ON public.auth_event USING btree (ip_inet) WHERE ((result)::text = 'FAILURE'::text);

CREATE INDEX ix_auth_event_occurred ON public.auth_event USING btree (occurred_at);

CREATE INDEX event_publication_by_completion_date_idx ON public.event_publication USING btree (completion_date);

CREATE INDEX event_publication_serialized_event_hash_idx ON public.event_publication USING hash (serialized_event);

CREATE INDEX idx_agent_action_due ON public.agent_action USING btree (next_attempt_at, id) WHERE ((state)::text = 'ADMITTED'::text);

CREATE INDEX idx_agent_action_ended ON public.agent_action USING btree (ended_at) WHERE (ended_at IS NOT NULL);

CREATE INDEX idx_agent_action_expiring ON public.agent_action USING btree (expires_at) WHERE (((state)::text = 'ADMITTED'::text) AND (expires_at IS NOT NULL));

CREATE INDEX idx_agent_action_key_prefix ON public.agent_action USING btree (workspace_id, idempotency_key COLLATE "C");

CREATE INDEX idx_agent_action_lane ON public.agent_action USING btree (lane_key, id);

CREATE INDEX idx_agent_action_leased ON public.agent_action USING btree (leased_until) WHERE ((state)::text = 'EXECUTING'::text);

CREATE INDEX idx_agent_action_native_recipient_subject ON public.agent_action USING btree (((native_recipient ->> 'subject'::text))) WHERE (native_recipient IS NOT NULL);

CREATE INDEX ix_agent_action_restore ON public.agent_action USING btree (restore_barrier_at, workspace_id) WHERE (restore_barrier_at IS NOT NULL);

CREATE INDEX idx_agent_action_restore_pending ON public.agent_action USING btree (check_after, id) WHERE ((restore_outcome)::text = 'PENDING'::text);

CREATE INDEX idx_agent_action_subject_account ON public.agent_action USING btree (subject_account_id);

CREATE INDEX idx_agent_action_work_copy_unresolved ON public.agent_action USING btree (lane_key, ended_at) WHERE (((state)::text = 'UNCERTAIN'::text) AND (write_started_at IS NOT NULL) AND (uncertainty_resolution IS NULL) AND ((kind)::text = 'WORK_COMMENT'::text) AND ((operation)::text <> 'RETRACT'::text));

CREATE INDEX idx_artifact_dependency_person ON public.artifact_dependency USING btree (account_id, workspace_id, artifact_id);

CREATE INDEX idx_artifact_dependency_source ON public.artifact_dependency USING btree (workspace_id, source_key, artifact_id);

CREATE INDEX idx_artifact_expiry ON public.artifact USING btree (state, expires_at);

CREATE INDEX idx_board_feedback_board ON public.board_feedback USING btree (board_id, workspace_id);

CREATE INDEX idx_board_feedback_source_feedback ON public.board_feedback_source USING btree (feedback_id, workspace_id);

CREATE INDEX idx_board_feedback_source_finding ON public.board_feedback_source USING btree (finding_version_id, workspace_id);

CREATE INDEX idx_board_feedback_source_board ON public.board_feedback_source USING btree (board_version_id, workspace_id);

CREATE INDEX idx_evaluation_case_item ON public.evaluation_case USING btree (workspace_id, item_id);

CREATE INDEX idx_evaluation_case_list ON public.evaluation_case USING btree (account_id, workspace_id, captured_at, id);

CREATE INDEX idx_workflow_conversation_owner ON public.workflow_conversation USING btree (account_id, workspace_id, case_id);

CREATE INDEX idx_workflow_conversation_workspace ON public.workflow_conversation USING btree (workspace_id);

CREATE INDEX idx_captured_version_account ON public.captured_version USING btree (account_id);

CREATE INDEX idx_captured_version_expiry ON public.captured_version USING btree (expires_at);

CREATE INDEX idx_captured_version_work ON public.captured_version USING btree (work_id, workspace_id);

CREATE INDEX idx_case_expectation_about ON public.case_expectation USING btree (about_account_id);

CREATE INDEX idx_case_expectation_changed_by ON public.case_expectation USING btree (changed_by);

CREATE INDEX idx_case_expectation_version ON public.case_expectation USING btree (decided_at_version_id, practice_id, workspace_id);

CREATE INDEX idx_commit_file_change_commit_id ON git.commit_file USING btree (commit_id);

CREATE INDEX idx_account_question_commit ON git.account_question (commit_id, repository_id);

CREATE INDEX idx_account_question_actor ON git.account_question (actor_id, repository_id);

CREATE INDEX idx_actor_email ON git.actor (lower(email));

CREATE INDEX idx_actor_repository ON git.actor (repository_id, id);

CREATE INDEX idx_commit_actor_actor ON git.commit_actor (actor_id, repository_id);

CREATE INDEX idx_commit_actor_commit ON git.commit_actor (commit_id, repository_id);

CREATE INDEX idx_commit_actor_repository ON git.commit_actor (repository_id);

CREATE UNIQUE INDEX uq_actor_account_current ON git.actor_account (actor_id) WHERE until IS NULL;

CREATE INDEX idx_actor_account_actor ON git.actor_account (actor_id, since);

CREATE INDEX idx_actor_account_user ON git.actor_account (user_id);

CREATE INDEX idx_actor_account_until ON git.actor_account (until) WHERE until IS NOT NULL;

CREATE INDEX idx_account_question_queue ON git.account_question USING btree (state, attempts, id);

CREATE INDEX idx_account_question_repository ON git.account_question USING btree (repository_id);

CREATE INDEX idx_connection_audit_connection_workspace ON public.connection_audit USING btree (connection_id, workspace_id);

CREATE INDEX idx_connection_webhook_native ON public.connection_webhook USING btree (native_id, target);

CREATE INDEX idx_evidence_item ON public.evidence USING btree (workspace_id, item_id, revision);

CREATE INDEX idx_evidence_problem ON public.evidence USING btree (workspace_id, problem_id, check_id);

CREATE INDEX idx_evidence_writer_accounts ON public.evidence USING gin (writer_account_ids);

CREATE INDEX idx_evidence_writer_keys ON public.evidence USING gin (writer_keys);

CREATE INDEX idx_feedback_delivery_account ON public.feedback_delivery USING btree (account_id);

CREATE INDEX idx_feedback_delivery_ended_session_workspace ON public.feedback_delivery_ended_session USING btree (item_id, workspace_id);

CREATE INDEX idx_feedback_delivery_problem_workspace ON public.feedback_delivery_problem USING btree (item_id, workspace_id);

CREATE INDEX idx_feedback_delivery_workspace ON public.feedback_delivery USING btree (item_id, workspace_id);

CREATE INDEX idx_git_commit_authored_at ON git.commit USING btree (authored_at);

CREATE INDEX idx_git_commit_repository_id ON git.commit USING btree (repository_id);

CREATE INDEX idx_host_pairing_approved_account ON public.host_pairing USING btree (organization_id, approved_account_id);

CREATE INDEX idx_identity_account ON public.identity USING btree (account_id);

CREATE INDEX idx_identity_active_identifier ON public.identity USING btree (server_id, identifier) WHERE ((disabled_at IS NULL) AND (identifier IS NOT NULL));

CREATE INDEX idx_item_event_actor_user_id ON public.item_event USING btree (actor_user_id);

CREATE INDEX idx_item_event_on_behalf_of_user_id ON public.item_event USING btree (on_behalf_of_user_id);

CREATE INDEX idx_item_event_age ON public.item_event USING btree (recorded_at, id);

CREATE INDEX idx_item_event_pin ON public.item_event USING btree (pin_due_at, id) WHERE (pin_due_at IS NOT NULL);

CREATE INDEX idx_item_event_request_quota ON public.item_event USING btree (workspace_id, requested_by_id, recorded_at DESC) WHERE (requested_by_id IS NOT NULL);

CREATE INDEX idx_item_event_requested_by_id ON public.item_event USING btree (requested_by_id);

CREATE INDEX idx_item_event_trace ON public.item_event USING btree (workspace_id, item_id, recorded_at DESC, id);

CREATE INDEX idx_item_news_head_workspace ON public.item_news_head USING btree (workspace_id);

CREATE INDEX idx_item_news_open_question ON public.item_news USING btree (workspace_id) WHERE decided_at IS NULL AND delivery->>'message' IS NOT NULL AND delivery->>'effect' IN ('TURN','CLARIFY','RECHECK');

CREATE INDEX idx_item_news_workspace ON public.item_news USING btree (item_id, workspace_id);

CREATE INDEX idx_item_workspace_active ON public.item USING btree (workspace_id, id) WHERE (removed_at IS NULL);

CREATE INDEX idx_llm_call_permit_pool ON public.llm_call_permit USING btree (pool_id);

CREATE INDEX idx_llm_model_grant_workspace ON public.llm_model_workspace_grant USING btree (workspace_id);

CREATE INDEX idx_llm_model_price_model_from ON public.llm_model_price USING btree (model_id, effective_from);

CREATE INDEX idx_llm_usage_occurred_at ON public.llm_usage_event USING btree (occurred_at);

CREATE INDEX idx_llm_usage_open ON public.llm_usage_event USING btree (settle_after) WHERE ((call_state)::text = 'OPEN'::text);

CREATE INDEX idx_llm_usage_payer ON public.llm_usage_event USING btree (payer_account_id) WHERE (payer_account_id IS NOT NULL);

CREATE INDEX idx_llm_usage_personal ON public.llm_usage_event USING btree (occurred_at, payer_account_id) WHERE ((source_type)::text = 'PERSONAL_CONVERSATION'::text);

CREATE INDEX idx_llm_usage_review ON public.llm_usage_event USING btree (workspace_id, review_id, occurred_at) WHERE (review_id IS NOT NULL);

CREATE INDEX idx_llm_usage_runtime_pool ON public.llm_usage_event USING btree (runtime_pool_id, call_state, occurred_at);

CREATE INDEX idx_llm_usage_session_account ON public.llm_usage_event USING btree (session_account_id, workspace_id) WHERE (session_account_id IS NOT NULL);

CREATE INDEX idx_llm_usage_unpriced ON public.llm_usage_event USING btree (occurred_at, id) WHERE (((pricing_state)::text = 'UNPRICED'::text) AND ((measurement_verification)::text = 'VERIFIED'::text) AND (unreported_calls = 0));

CREATE INDEX idx_llm_usage_ws_time ON public.llm_usage_event USING btree (workspace_id, occurred_at);

CREATE INDEX idx_membership_review_scope ON public.membership USING btree (workspace_id, account_id) WHERE ((left_at IS NULL) AND review_selected);

CREATE INDEX idx_membership_workspace_account ON public.membership USING btree (workspace_id, account_id);

CREATE INDEX idx_plan_program_author ON public.plan_program USING btree (author_id);

CREATE INDEX idx_plan_program_version_author ON public.plan_program_version USING btree (author_id);

CREATE INDEX idx_plan_program_person_account ON public.plan_program_person USING btree (account_id, workspace_id);

CREATE INDEX idx_plan_step_program ON public.plan_step USING btree (program_id, workspace_id);

CREATE INDEX idx_plan_program_person_program ON public.plan_program_person USING btree (program_id, workspace_id);

CREATE INDEX idx_plan_program_published_version ON public.plan_program USING btree (id, published_version);

CREATE INDEX idx_plan_program_version_program ON public.plan_program_version USING btree (program_id, workspace_id);

CREATE INDEX idx_plan_program_workspace ON public.plan_program USING btree (workspace_id);

CREATE INDEX idx_notice_connection ON public.notice USING btree (connection_id, workspace_id);

CREATE INDEX idx_oauth_state_nonce_connection ON public.oauth_state_nonce USING btree (connection_id, workspace_id);

CREATE INDEX idx_person_data_request_state ON public.person_data_request USING btree (state);

CREATE INDEX idx_person_quiet_account ON public.person_quiet USING btree (account_id);

CREATE INDEX idx_personal_model_assignment_model ON public.personal_model_assignment USING btree (llm_model_id);

CREATE INDEX idx_problem_practice ON public.problem USING btree (workspace_id, practice_id);

CREATE INDEX idx_provider_event_dead ON public.provider_event USING btree (workspace_id, id) WHERE ((state)::text = 'DEAD'::text);

CREATE INDEX idx_provider_event_ended ON public.provider_event USING btree (ended_at) WHERE ((state)::text = ANY (ARRAY[('DONE'::character varying)::text, ('DEAD'::character varying)::text]));

CREATE INDEX idx_provider_event_handler ON public.provider_event USING btree (handler_key, available_at, id) WHERE ((state)::text = 'QUEUED'::text);

CREATE INDEX idx_provider_event_leased_until ON public.provider_event USING btree (leased_until) WHERE ((state)::text = 'LEASED'::text);

CREATE INDEX idx_provider_event_open_scope ON public.provider_event USING btree (scope_key, id) WHERE ((state)::text = ANY (ARRAY[('QUEUED'::character varying)::text, ('LEASED'::character varying)::text]));

CREATE INDEX idx_provider_event_queued ON public.provider_event USING btree (available_at, id) WHERE ((state)::text = 'QUEUED'::text);

CREATE INDEX idx_check_about ON public.review_check USING btree (workspace_id, about_account_id, recorded_at DESC, id DESC);

CREATE INDEX idx_result_admin ON public.review_check USING btree (workspace_id, practice_id, outcome, recorded_at DESC, id);

CREATE INDEX idx_check_mark_history ON public.check_mark USING btree (workspace_id, check_id, created_at DESC);

CREATE INDEX idx_check_now ON public.review_check USING btree (workspace_id, item_id, practice_id, about_account_id, about_role, workflow_key, recorded_at DESC, id);

CREATE INDEX idx_result_review ON public.review_check USING btree (workspace_id, review_id, practice_id, item_id);

CREATE INDEX idx_result_workflow ON public.review_check USING btree (workspace_id, workflow_key, workflow_version_id) WHERE (workflow_version_id IS NOT NULL);

CREATE INDEX idx_review_assignment_earlier ON public.review_assignment USING btree (workspace_id, earlier_run_id);

CREATE INDEX idx_review_assignment_pending ON public.review_assignment USING btree (workspace_id, start_ack_at, queued_at);

CREATE INDEX idx_review_batch ON public.review USING btree (batch_id) WHERE (batch_id IS NOT NULL);

CREATE INDEX idx_review_batch_confirmer ON public.review_batch USING btree (confirmed_by_account_id) WHERE (confirmed_by_account_id IS NOT NULL);

CREATE INDEX idx_review_batch_cursor ON public.review_batch USING btree (cursor_item_id) WHERE (cursor_item_id IS NOT NULL);

CREATE INDEX idx_review_batch_driver ON public.review_batch USING btree (workspace_id, status, created_at, id) WHERE ((status)::text = ANY (ARRAY[('RUNNING'::character varying)::text, ('PAUSED'::character varying)::text]));

CREATE INDEX idx_review_batch_requester ON public.review_batch USING btree (requested_by_account_id);

CREATE INDEX idx_review_batch_schedule ON public.review_batch USING btree (schedule_id) WHERE (schedule_id IS NOT NULL);

CREATE INDEX idx_review_batch_target_item ON public.review_batch_target USING btree (workspace_id, item_id, batch_id);

CREATE INDEX idx_review_event ON public.review USING btree (event_id) WHERE (event_id IS NOT NULL);

CREATE INDEX idx_review_feedback_account ON public.review_feedback USING btree (account_id);

CREATE INDEX idx_review_feedback_changed ON public.review_feedback USING btree (workspace_id, changed_at);

CREATE INDEX idx_review_feedback_review ON public.review_feedback USING btree (review_id, workspace_id);

CREATE INDEX idx_review_item ON public.review USING btree (workspace_id, item_id, created_at DESC, id);

CREATE INDEX idx_review_item_copied_identity_member ON public.review_item_copied_identity USING btree (review_id, practice_id, item_id, workspace_id);

CREATE INDEX idx_review_item_copied_identity_person ON public.review_item_copied_identity USING btree (provider_type, server_id, subject);

CREATE INDEX idx_review_item_item ON public.review_item USING btree (workspace_id, item_id, review_id);

CREATE INDEX idx_review_item_job ON public.review_item USING btree (job_id) WHERE (job_id IS NOT NULL);

CREATE INDEX idx_review_item_pending ON public.review_item USING btree (workspace_id, review_id, item_id, practice_id) WHERE ((state)::text = 'LISTED'::text);

CREATE INDEX idx_review_occasion_age ON public.review_occasion USING btree (recorded_at, id) WHERE ((state)::text = ANY ((ARRAY['RECORDED'::character varying, 'WAITING'::character varying])::text[]));

CREATE INDEX idx_review_occasion_closed ON public.review_occasion USING btree (decided_at, id) WHERE ((state)::text = ANY ((ARRAY['STARTED'::character varying, 'WITHHELD'::character varying, 'EXPIRED'::character varying])::text[]));

CREATE INDEX idx_review_occasion_due ON public.review_occasion USING btree (retry_at, id) WHERE (retry_at IS NOT NULL);

CREATE INDEX idx_review_occasion_item ON public.review_occasion USING btree (workspace_id, item_id, recorded_at, id);

CREATE INDEX idx_review_occasion_wait ON public.review_occasion USING btree (waiting_since, id) WHERE (waiting_since IS NOT NULL);

CREATE INDEX idx_review_occasion_window ON public.review_occasion USING btree (retry_at, id) WHERE (((state)::text = 'WAITING'::text) AND ((reason)::text = ANY ((ARRAY['QUIET_WINDOW'::character varying, 'REVIEW_IN_PROGRESS'::character varying])::text[])));

CREATE INDEX idx_review_person_account ON public.review_person USING btree (account_id, workspace_id, review_id);

CREATE INDEX idx_review_practice_practice ON public.review_practice USING btree (workspace_id, practice_id, review_id);

CREATE INDEX idx_review_profile_attempt ON public.review USING btree (workspace_id, ordered_at DESC, id DESC) WHERE (((kind)::text = 'ITEM'::text) AND (completed_at IS NOT NULL));

CREATE INDEX idx_review_requested_by_id ON public.review USING btree (requested_by_id);

CREATE INDEX idx_review_runtime_manifest ON public.review USING btree (workspace_id, runtime_manifest_id);

CREATE INDEX idx_review_saved_case ON public.review USING btree (workspace_id, requested_by_id, saved_case_id) WHERE (saved_case_id IS NOT NULL);

CREATE INDEX idx_review_schedule_creator ON public.review_schedule USING btree (created_by_account_id);

CREATE INDEX idx_review_scope_repository_workspace ON public.review_scope_repository USING btree (workspace_id, item_id);

CREATE INDEX idx_review_target_person ON public.review_target USING btree (person_account_id, workspace_id, review_id);

CREATE INDEX idx_review_target_run ON public.review_target USING btree (workspace_id, review_id, run_id);

CREATE INDEX idx_review_target_version ON public.review_target USING btree (practice_version_id, workspace_id);

CREATE INDEX idx_review_trial_report ON public.review USING btree (completed_at) WHERE (((origin)::text = 'TRIAL'::text) AND (report IS NOT NULL));

CREATE INDEX idx_run_event_copy ON public.run_event USING btree (workspace_id, evidence_copy_id);

CREATE INDEX idx_run_event_step ON public.run_event USING btree (workspace_id, step_id);

CREATE INDEX idx_send_intent_settled_by ON public.send_intent USING btree (settled_by);

CREATE INDEX idx_send_intent_workspace ON public.send_intent USING btree (item_id, workspace_id);

CREATE INDEX idx_send_pass_workspace ON public.send_pass USING btree (item_id, workspace_id);

CREATE INDEX idx_session_item_read_workspace ON public.session_item_read USING btree (item_id, workspace_id);

CREATE INDEX idx_session_person_subject ON public.session_person USING btree (workspace_id, subject);

CREATE INDEX idx_finding_problem ON public.finding USING btree (workspace_id, problem_id);

CREATE INDEX idx_usage_review_journal_call ON public.llm_usage_event USING btree (workspace_id, source_id, review_step_id) WHERE (review_step_id IS NOT NULL);

CREATE INDEX idx_workflow_decision_admin ON public.workflow_decision USING btree (admin_id);

CREATE INDEX idx_workflow_head_active ON public.workflow_head USING btree (workspace_id, workflow_key, active_version_id);

CREATE INDEX idx_workflow_head_off ON public.workflow_head USING btree (workspace_id, workflow_key, off_version_id);

CREATE INDEX idx_workflow_head_draft ON public.workflow_head USING btree (workspace_id, workflow_key, draft_version_id);

CREATE INDEX idx_workspace_namespace_erasure_connection_workspace ON public.workspace_namespace_erasure_connection USING btree (workspace_id);

CREATE INDEX idx_workspace_slug_history_old_slug ON public.workspace_slug_history USING btree (old_slug);

CREATE INDEX idx_workspace_slug_history_workspace_id ON public.workspace_slug_history USING btree (workspace_id);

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

CREATE INDEX ix_connection_credential_reencryption ON public.connection USING btree (credentials_key_version, id) WHERE (credentials_encrypted IS NOT NULL);

CREATE INDEX ix_consent_decision_latest ON public.consent_decision USING btree (organization_id, account_id, purpose, occurred_at DESC, id DESC);

CREATE INDEX ix_identity_person ON public.identity USING btree (server_id, provider_user_key, provider_team_id);

CREATE INDEX ix_issued_jwt_account_active ON public.issued_jwt USING btree (account_id) WHERE (revoked_at IS NULL);

CREATE INDEX ix_issued_jwt_browser_session_id ON public.issued_jwt USING btree (account_id, browser_session_id);

CREATE INDEX ix_issued_jwt_expires_at ON public.issued_jwt USING btree (expires_at);

CREATE INDEX ix_issued_jwt_predecessor_jti ON public.issued_jwt USING btree (account_id, predecessor_jti, issued_at);

CREATE INDEX ix_issued_jwt_session_id ON public.issued_jwt USING btree (session_id);

CREATE INDEX ix_jwt_signing_key_active ON public.jwt_signing_key USING btree (active) WHERE (active = true);

CREATE INDEX ix_plan_goal_account ON public.plan_goal USING btree (account_id);

CREATE INDEX ix_mcp_client_grant_account_id ON public.mcp_client_grant USING btree (account_id);

CREATE INDEX ix_mcp_client_grant_client_session_id ON public.mcp_client_grant USING btree (client_session_id);

CREATE INDEX ix_mcp_client_grant_workspace_id ON public.mcp_client_grant USING btree (workspace_id);

CREATE INDEX ix_oauth_state_nonce_issued_at ON public.oauth_state_nonce USING btree (issued_at);

CREATE INDEX ix_passkey_challenge_account ON public.passkey_challenge USING btree (organization_id, account_id);

CREATE INDEX ix_passkey_challenge_expiry ON public.passkey_challenge USING btree (expires_at);

CREATE INDEX ix_passkey_credential_account ON public.passkey_credential USING btree (account_id);

CREATE INDEX ix_passkey_recovery_code_account ON public.passkey_recovery_code USING btree (account_id);

CREATE INDEX ix_privacy_journal_recorded ON public.privacy_journal USING btree (recorded_at);

CREATE INDEX ix_provider_credential_pause_workspace_connection ON public.provider_credential_pause USING btree (workspace_id, connection_id);

CREATE INDEX ix_provider_resource_operation_next_attempt ON public.provider_resource_operation USING btree (next_attempt_at, id);

CREATE INDEX ix_provider_resource_operation_owner_operation ON public.provider_resource_operation_owner USING btree (operation_id);

CREATE INDEX ix_session_account ON public.session USING btree (account_id) WHERE (account_id IS NOT NULL);

CREATE INDEX ix_session_workspace ON public.session USING btree (workspace_id);

CREATE INDEX ix_sync_job_connection_created ON public.sync_job USING btree (connection_id, created_at DESC);

CREATE INDEX ix_sync_job_workspace_connection ON public.sync_job USING btree (workspace_id, connection_id);


CREATE UNIQUE INDEX uk_identity_account_provider ON public.identity USING btree (account_id, server_id, provider_team_id) WHERE (disabled_at IS NULL);

CREATE UNIQUE INDEX uk_identity_provider_key ON public.identity USING btree (organization_id, server_id, provider_user_key, provider_team_id) WHERE (disabled_at IS NULL);

CREATE UNIQUE INDEX uk_item_event_source ON public.item_event USING btree (workspace_id, item_id, name, source_key, part_type, part_key) NULLS NOT DISTINCT WHERE (source_key IS NOT NULL);

CREATE UNIQUE INDEX uk_item_event_version ON public.item_event USING btree (workspace_id, item_id, name, item_version, part_type, part_key) NULLS NOT DISTINCT WHERE ((item_version IS NOT NULL) AND once_per_version);

CREATE UNIQUE INDEX uk_plan_program_person_one ON public.plan_program_person USING btree (program_id, role) WHERE ((role)::text = ANY ((ARRAY['CONTACT'::character varying, 'PUBLISHER'::character varying])::text[]));

CREATE UNIQUE INDEX uk_check_mark_active ON public.check_mark USING btree (check_id, kind) WHERE (removed_at IS NULL);

CREATE UNIQUE INDEX uk_review_batch_schedule_open ON public.review_batch USING btree (schedule_id) WHERE ((schedule_id IS NOT NULL) AND ((status)::text = ANY (ARRAY[('AWAITING_CONFIRMATION'::character varying)::text, ('RUNNING'::character varying)::text, ('PAUSED'::character varying)::text])));

CREATE UNIQUE INDEX uk_review_target_result ON public.review_target USING btree (workspace_id, check_id) WHERE (check_id IS NOT NULL);

CREATE UNIQUE INDEX uk_review_target_subject ON public.review_target USING btree (workspace_id, review_id, practice_version_id, item_id, person_account_id, role, thread) NULLS NOT DISTINCT WHERE (closed_at IS NULL);

CREATE UNIQUE INDEX uk_sync_connection ON public.workspace_sync_state USING btree (workspace_id, connection_id) NULLS NOT DISTINCT;

CREATE UNIQUE INDEX uk_provider_user_login ON public.provider_user USING btree (server_id, lower((login)::text));

CREATE INDEX ix_provider_user_number ON public.provider_user USING btree (server_id, native_number);

CREATE UNIQUE INDEX uq_account_export_in_flight ON public.account_export USING btree (account_id) WHERE ((status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('PROCESSING'::character varying)::text]));

CREATE UNIQUE INDEX uq_account_verified_email_active ON public.account USING btree (organization_id, primary_email) WHERE ((primary_email_verified_at IS NOT NULL) AND (deleted_at IS NULL));

CREATE UNIQUE INDEX uq_connection_one_active_holder_per_token ON public.connection USING btree (origin, token_digest) WHERE (((state)::text = 'ACTIVE'::text) AND ((problems -> 'CREDENTIAL_SHARED'::text) IS NULL));

CREATE UNIQUE INDEX uq_connection_one_active_slack_per_team ON public.connection USING btree (app_id, provider_team_id) WHERE (((state)::text = 'ACTIVE'::text) AND ((kind)::text = 'SLACK'::text));

CREATE UNIQUE INDEX uq_connection_one_active_slack_per_workspace ON public.connection USING btree (workspace_id) WHERE (((state)::text = 'ACTIVE'::text) AND ((kind)::text = 'SLACK'::text));

CREATE UNIQUE INDEX uq_connection_one_github_token_per_workspace ON public.connection USING btree (workspace_id) WHERE (((kind)::text = 'GITHUB'::text) AND ((config ->> 'mode'::text) = 'GITHUB_PAT'::text));

CREATE UNIQUE INDEX uq_connection_one_sets_roles ON public.connection USING btree (workspace_id) WHERE sets_roles;

CREATE UNIQUE INDEX uq_connection_workspace_github_installation
    ON public.connection (github_app_id, github_installation_id, workspace_id) NULLS NOT DISTINCT
    WHERE github_installation_id IS NOT NULL AND state <> 'DISCONNECTED';

CREATE UNIQUE INDEX uq_issued_jwt_live_successor ON public.issued_jwt USING btree (account_id, predecessor_jti) WHERE ((predecessor_jti IS NOT NULL) AND (revoked_at IS NULL));

CREATE UNIQUE INDEX uq_llm_usage_event_instance_runtime_call ON public.llm_usage_event USING btree (source_id, runtime_call, source_attempt) WHERE ((workspace_id IS NULL) AND (runtime_call IS NOT NULL));

CREATE UNIQUE INDEX uq_provider_event_delivery ON public.provider_event USING btree (organization_id, workspace_id, connection_id, provider, delivery_key) NULLS NOT DISTINCT;

CREATE UNIQUE INDEX uq_provider_event_leased_scope ON public.provider_event USING btree (organization_id, scope_key) NULLS NOT DISTINCT WHERE ((state)::text = 'LEASED'::text);

CREATE UNIQUE INDEX ux_llm_model_price_open ON public.llm_model_price USING btree (model_id) WHERE (effective_to IS NULL);

CREATE UNIQUE INDEX ux_sync_job_active ON public.sync_job USING btree (connection_id) WHERE ((status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('RUNNING'::character varying)::text]));

CREATE INDEX idx_slack_channel_consent_event_channel ON slack.channel_consent_event USING btree (workspace_id, slack_channel_id, created_at);

CREATE INDEX idx_slack_channel_connection ON slack.channel USING btree (workspace_id, connection_id, server_id);

CREATE INDEX idx_slack_channel_member_person ON slack.channel_member USING btree (slack_team_id, slack_user_id);

CREATE INDEX idx_slack_message_author ON slack.message USING btree (workspace_id, author_account_id) WHERE (author_account_id IS NOT NULL);

CREATE INDEX idx_slack_message_ingest ON slack.message USING btree (workspace_id, ingested_at);

CREATE INDEX idx_slack_message_thread ON slack.message USING btree (workspace_id, slack_team_id, slack_channel_id, slack_thread_ts);

CREATE INDEX idx_slack_direct_message_grant_connection ON slack.direct_message_grant USING btree (connection_id, workspace_id);

CREATE INDEX idx_slack_thread_participants ON slack.thread USING gin (participant_account_ids);

CREATE TRIGGER activity_organization_member_removed BEFORE DELETE ON github.organization_member FOR EACH ROW EXECUTE FUNCTION github.invalidate_activity_listing();

CREATE TRIGGER activity_team_access_removed BEFORE DELETE ON github.team_repository FOR EACH ROW EXECUTE FUNCTION github.invalidate_activity_listing();

CREATE TRIGGER activity_team_member_removed BEFORE DELETE ON github.team_member FOR EACH ROW EXECUTE FUNCTION github.invalidate_activity_listing();

CREATE TRIGGER organization_member_removed BEFORE DELETE ON github.organization_member FOR EACH ROW EXECUTE FUNCTION github.forget_removed_organization_member();

CREATE TRIGGER repository_collaborator_removed BEFORE DELETE ON github.repository_collaborator FOR EACH ROW EXECUTE FUNCTION github.forget_removed_collaborator();

CREATE TRIGGER repository_goes_with_its_git_repository AFTER DELETE ON github.repository FOR EACH ROW EXECUTE FUNCTION git.repository_goes_with_its_tool();

ALTER TABLE github.repository ENABLE ALWAYS TRIGGER repository_goes_with_its_git_repository;

CREATE TRIGGER repository_gone_ends_listings AFTER DELETE ON github.repository FOR EACH ROW EXECUTE FUNCTION github.end_listings_of_deleted_repository();

CREATE TRIGGER repository_not_public AFTER INSERT OR UPDATE ON github.repository FOR EACH ROW WHEN ((NOT ((NOT ((new.visibility)::text IS DISTINCT FROM 'PUBLIC'::text)) AND (NOT new.is_private)))) EXECUTE FUNCTION github.narrow_connections_of_repository();

CREATE TRIGGER repository_proof_change_time BEFORE UPDATE OF visibility_class, proof_state ON github.connected_repository FOR EACH ROW WHEN ((((old.visibility_class)::text IS DISTINCT FROM (new.visibility_class)::text) OR ((old.proof_state)::text IS DISTINCT FROM (new.proof_state)::text))) EXECUTE FUNCTION github.record_repository_proof_change_time();

CREATE TRIGGER repository_proof_changed AFTER UPDATE OF visibility_class, proof_state ON github.connected_repository FOR EACH ROW WHEN ((((old.visibility_class)::text IS DISTINCT FROM (new.visibility_class)::text) OR ((old.proof_state)::text IS DISTINCT FROM (new.proof_state)::text))) EXECUTE FUNCTION github.record_repository_proof_change();

CREATE TRIGGER repository_proof_generation_changed BEFORE UPDATE OF proof_generation ON github.connected_repository FOR EACH ROW WHEN ((old.proof_generation IS DISTINCT FROM new.proof_generation)) EXECUTE FUNCTION github.record_repository_proof_generation_time();

CREATE TRIGGER repository_proof_identity_changed AFTER UPDATE OF native_id ON github.connected_repository FOR EACH ROW WHEN ((old.native_id IS DISTINCT FROM new.native_id)) EXECUTE FUNCTION github.end_proof_of_replaced_repository();

CREATE TRIGGER repository_takes_its_git_repository BEFORE INSERT ON github.repository FOR EACH ROW EXECUTE FUNCTION git.repository_gives_its_id();

ALTER TABLE github.repository ENABLE ALWAYS TRIGGER repository_takes_its_git_repository;

CREATE TRIGGER repository_transferred AFTER UPDATE OF organization_id, name_with_owner ON github.repository FOR EACH ROW WHEN ((((old.organization_id IS NOT NULL) AND (old.organization_id IS DISTINCT FROM new.organization_id)) OR (lower(split_part((old.name_with_owner)::text, '/'::text, 1)) IS DISTINCT FROM lower(split_part((new.name_with_owner)::text, '/'::text, 1))))) EXECUTE FUNCTION github.forget_readers_after_transfer();

CREATE TRIGGER team_member_removed BEFORE DELETE ON github.team_member FOR EACH ROW EXECUTE FUNCTION github.forget_removed_team_member();

CREATE TRIGGER team_repository_removed BEFORE DELETE ON github.team_repository FOR EACH ROW EXECUTE FUNCTION github.forget_removed_team_access();

CREATE TRIGGER trg_comment_keeps_authored_text_erased BEFORE INSERT OR UPDATE OF author_id, body, authored_text_erased ON github.comment FOR EACH ROW EXECUTE FUNCTION github.comment_keeps_authored_text_erased();

ALTER TABLE github.comment ENABLE ALWAYS TRIGGER trg_comment_keeps_authored_text_erased;

CREATE TRIGGER trg_issue_assignee_skips_erased_user BEFORE INSERT OR UPDATE OF user_id ON github.issue_assignee FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE github.issue_assignee ENABLE ALWAYS TRIGGER trg_issue_assignee_skips_erased_user;

CREATE TRIGGER trg_issue_closer_skips_erased_user BEFORE INSERT OR UPDATE OF closed_by_id ON github.issue FOR EACH ROW EXECUTE FUNCTION public.issue_closer_skips_erased_user();

ALTER TABLE github.issue ENABLE ALWAYS TRIGGER trg_issue_closer_skips_erased_user;

CREATE TRIGGER trg_issue_keeps_authored_text_erased BEFORE INSERT OR UPDATE OF author_id, title, body, html_url, authored_text_erased ON github.issue FOR EACH ROW EXECUTE FUNCTION github.work_keeps_authored_text_erased();

ALTER TABLE github.issue ENABLE ALWAYS TRIGGER trg_issue_keeps_authored_text_erased;

CREATE TRIGGER trg_issue_number_names_one_thing AFTER INSERT OR UPDATE OF repository_id, number ON github.issue FOR EACH ROW EXECUTE FUNCTION github.number_names_one_thing();

ALTER TABLE github.issue ENABLE ALWAYS TRIGGER trg_issue_number_names_one_thing;

CREATE TRIGGER trg_milestone_keeps_authored_text_erased BEFORE INSERT OR UPDATE OF creator_id, title, description, html_url, authored_text_erased ON github.milestone FOR EACH ROW EXECUTE FUNCTION github.milestone_keeps_authored_text_erased();

ALTER TABLE github.milestone ENABLE ALWAYS TRIGGER trg_milestone_keeps_authored_text_erased;

CREATE TRIGGER trg_organization_member_skips_erased_user BEFORE INSERT OR UPDATE ON github.organization_member FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE github.organization_member ENABLE ALWAYS TRIGGER trg_organization_member_skips_erased_user;

CREATE TRIGGER trg_pull_request_assignee_skips_erased_user BEFORE INSERT OR UPDATE OF user_id ON github.pull_request_assignee FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE github.pull_request_assignee ENABLE ALWAYS TRIGGER trg_pull_request_assignee_skips_erased_user;

CREATE TRIGGER trg_pull_request_closer_skips_erased_user BEFORE INSERT OR UPDATE OF closed_by_id ON github.pull_request FOR EACH ROW EXECUTE FUNCTION public.issue_closer_skips_erased_user();

ALTER TABLE github.pull_request ENABLE ALWAYS TRIGGER trg_pull_request_closer_skips_erased_user;

CREATE TRIGGER trg_pull_request_keeps_authored_text_erased BEFORE INSERT OR UPDATE OF author_id, title, body, html_url, authored_text_erased ON github.pull_request FOR EACH ROW EXECUTE FUNCTION github.work_keeps_authored_text_erased();

ALTER TABLE github.pull_request ENABLE ALWAYS TRIGGER trg_pull_request_keeps_authored_text_erased;

-- PostgreSQL runs the shared authored text guard before this guard in name order.
CREATE TRIGGER trg_pull_request_keeps_details_erased BEFORE INSERT OR UPDATE ON github.pull_request
    FOR EACH ROW EXECUTE FUNCTION github.pull_request_keeps_details_erased();
ALTER TABLE github.pull_request ENABLE ALWAYS TRIGGER trg_pull_request_keeps_details_erased;
REVOKE ALL ON FUNCTION github.pull_request_keeps_details_erased() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION github.pull_request_keeps_details_erased() TO hephaestus_app;

CREATE TRIGGER trg_pull_request_drops_rollup_contexts AFTER UPDATE ON github.pull_request
    FOR EACH ROW WHEN (old.rollup_sha IS NOT NULL AND new.rollup_sha IS NULL)
    EXECUTE FUNCTION github.pull_request_drops_rollup_contexts();
ALTER TABLE github.pull_request ENABLE ALWAYS TRIGGER trg_pull_request_drops_rollup_contexts;
REVOKE ALL ON FUNCTION github.pull_request_drops_rollup_contexts() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION github.pull_request_drops_rollup_contexts() TO hephaestus_app;

CREATE TRIGGER trg_status_check_rollup_context_needs_rollup AFTER INSERT OR UPDATE OF pull_request_id ON github.status_check_rollup_context
    FOR EACH ROW EXECUTE FUNCTION github.status_check_rollup_context_needs_rollup();
ALTER TABLE github.status_check_rollup_context ENABLE ALWAYS TRIGGER trg_status_check_rollup_context_needs_rollup;
REVOKE ALL ON FUNCTION github.status_check_rollup_context_needs_rollup() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION github.status_check_rollup_context_needs_rollup() TO hephaestus_app;

CREATE TRIGGER trg_pull_request_merger_skips_erased_user BEFORE INSERT OR UPDATE OF merged_by_id ON github.pull_request FOR EACH ROW EXECUTE FUNCTION public.issue_merger_skips_erased_user();

ALTER TABLE github.pull_request ENABLE ALWAYS TRIGGER trg_pull_request_merger_skips_erased_user;

CREATE TRIGGER trg_pull_request_number_names_one_thing AFTER INSERT OR UPDATE OF repository_id, number ON github.pull_request FOR EACH ROW EXECUTE FUNCTION github.number_names_one_thing();

ALTER TABLE github.pull_request ENABLE ALWAYS TRIGGER trg_pull_request_number_names_one_thing;

CREATE TRIGGER trg_repository_collaborator_skips_erased_user BEFORE INSERT OR UPDATE ON github.repository_collaborator FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE github.repository_collaborator ENABLE ALWAYS TRIGGER trg_repository_collaborator_skips_erased_user;

CREATE TRIGGER trg_requested_reviewer_requester_skips_erased_user BEFORE INSERT OR UPDATE OF requested_by_id ON github.requested_reviewer FOR EACH ROW EXECUTE FUNCTION public.review_requester_skips_erased_user();

ALTER TABLE github.requested_reviewer ENABLE ALWAYS TRIGGER trg_requested_reviewer_requester_skips_erased_user;

CREATE TRIGGER trg_requested_reviewer_skips_erased_user BEFORE INSERT OR UPDATE OF user_id ON github.requested_reviewer FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE github.requested_reviewer ENABLE ALWAYS TRIGGER trg_requested_reviewer_skips_erased_user;

CREATE TRIGGER trg_requested_team_requester_skips_erased_user BEFORE INSERT OR UPDATE OF requested_by_id ON github.requested_team FOR EACH ROW EXECUTE FUNCTION public.review_requester_skips_erased_user();

ALTER TABLE github.requested_team ENABLE ALWAYS TRIGGER trg_requested_team_requester_skips_erased_user;

CREATE TRIGGER trg_review_comment_keeps_authored_text_erased BEFORE INSERT OR UPDATE OF author_id, body, authored_text_erased ON github.review_comment FOR EACH ROW EXECUTE FUNCTION github.review_comment_keeps_authored_text_erased();

ALTER TABLE github.review_comment ENABLE ALWAYS TRIGGER trg_review_comment_keeps_authored_text_erased;

CREATE TRIGGER trg_review_keeps_authored_text_erased BEFORE INSERT OR UPDATE OF author_id, body, native_id, authored_text_erased ON github.review FOR EACH ROW EXECUTE FUNCTION github.review_keeps_authored_text_erased();

ALTER TABLE github.review ENABLE ALWAYS TRIGGER trg_review_keeps_authored_text_erased;

CREATE TRIGGER trg_review_thread_resolver_skips_erased_user BEFORE INSERT OR UPDATE OF resolved_by_id ON github.review_thread FOR EACH ROW EXECUTE FUNCTION public.review_thread_resolver_skips_erased_user();

ALTER TABLE github.review_thread ENABLE ALWAYS TRIGGER trg_review_thread_resolver_skips_erased_user;

CREATE TRIGGER trg_team_member_skips_erased_user BEFORE INSERT OR UPDATE ON github.team_member FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE github.team_member ENABLE ALWAYS TRIGGER trg_team_member_skips_erased_user;

CREATE TRIGGER group_members_removed AFTER DELETE ON gitlab.group_member REFERENCING OLD TABLE AS removed FOR EACH STATEMENT EXECUTE FUNCTION gitlab.forget_removed_group_members();

CREATE TRIGGER group_moved AFTER UPDATE OF parent_group_id, full_path ON gitlab."group" FOR EACH ROW WHEN ((((old.parent_group_id IS NOT NULL) AND (old.parent_group_id IS DISTINCT FROM new.parent_group_id)) OR ((gitlab.namespace_of((old.full_path)::text) <> ''::text) AND (gitlab.namespace_of((old.full_path)::text) <> gitlab.namespace_of((new.full_path)::text))))) EXECUTE FUNCTION gitlab.forget_readers_after_move('parent_group_id', 'full_path');

CREATE TRIGGER group_takes_its_members_along BEFORE DELETE ON gitlab."group" FOR EACH ROW EXECUTE FUNCTION gitlab.group_takes_its_members_along();

CREATE TRIGGER project_goes_with_its_git_repository AFTER DELETE ON gitlab.project FOR EACH ROW EXECUTE FUNCTION git.repository_goes_with_its_tool();

ALTER TABLE gitlab.project ENABLE ALWAYS TRIGGER project_goes_with_its_git_repository;

CREATE TRIGGER project_gone_ends_listings AFTER DELETE ON gitlab.project FOR EACH ROW EXECUTE FUNCTION gitlab.end_listings_of_deleted_project();

CREATE TRIGGER project_members_removed AFTER DELETE ON gitlab.project_member REFERENCING OLD TABLE AS removed FOR EACH STATEMENT EXECUTE FUNCTION gitlab.forget_removed_project_members();

CREATE TRIGGER project_moved AFTER UPDATE OF group_id, path_with_namespace ON gitlab.project FOR EACH ROW WHEN ((((old.group_id IS NOT NULL) AND (old.group_id IS DISTINCT FROM new.group_id)) OR ((gitlab.namespace_of((old.path_with_namespace)::text) <> ''::text) AND (gitlab.namespace_of((old.path_with_namespace)::text) <> gitlab.namespace_of((new.path_with_namespace)::text))))) EXECUTE FUNCTION gitlab.forget_readers_after_move('group_id', 'path_with_namespace');

CREATE TRIGGER project_not_public AFTER INSERT OR UPDATE ON gitlab.project FOR EACH ROW WHEN (((new.visibility)::text IS DISTINCT FROM 'PUBLIC'::text)) EXECUTE FUNCTION gitlab.narrow_connections_of_project();

CREATE TRIGGER project_proof_change_time BEFORE UPDATE OF visibility_class, proof_state ON gitlab.connected_project FOR EACH ROW WHEN ((((old.visibility_class)::text IS DISTINCT FROM (new.visibility_class)::text) OR ((old.proof_state)::text IS DISTINCT FROM (new.proof_state)::text))) EXECUTE FUNCTION gitlab.record_project_proof_change_time();

CREATE TRIGGER project_proof_changed AFTER UPDATE OF visibility_class, proof_state ON gitlab.connected_project FOR EACH ROW WHEN ((((old.visibility_class)::text IS DISTINCT FROM (new.visibility_class)::text) OR ((old.proof_state)::text IS DISTINCT FROM (new.proof_state)::text))) EXECUTE FUNCTION gitlab.record_project_proof_change();

CREATE TRIGGER project_proof_generation_changed BEFORE UPDATE OF proof_generation ON gitlab.connected_project FOR EACH ROW WHEN ((old.proof_generation IS DISTINCT FROM new.proof_generation)) EXECUTE FUNCTION gitlab.record_project_proof_generation_time();

CREATE TRIGGER project_proof_identity_changed AFTER UPDATE OF native_id ON gitlab.connected_project FOR EACH ROW WHEN ((old.native_id IS DISTINCT FROM new.native_id)) EXECUTE FUNCTION gitlab.end_proof_of_replaced_project();

CREATE TRIGGER project_takes_its_git_repository BEFORE INSERT ON gitlab.project FOR EACH ROW EXECUTE FUNCTION git.repository_gives_its_id();

ALTER TABLE gitlab.project ENABLE ALWAYS TRIGGER project_takes_its_git_repository;

CREATE TRIGGER trg_approval_skips_erased_user BEFORE INSERT OR UPDATE OF user_id ON gitlab.approval FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE gitlab.approval ENABLE ALWAYS TRIGGER trg_approval_skips_erased_user;

CREATE TRIGGER trg_discussion_resolver_skips_erased_user BEFORE INSERT OR UPDATE OF resolved_by_id ON gitlab.discussion FOR EACH ROW EXECUTE FUNCTION public.review_thread_resolver_skips_erased_user();

ALTER TABLE gitlab.discussion ENABLE ALWAYS TRIGGER trg_discussion_resolver_skips_erased_user;

CREATE TRIGGER trg_group_member_skips_erased_user BEFORE INSERT OR UPDATE OF user_id ON gitlab.group_member FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE gitlab.group_member ENABLE ALWAYS TRIGGER trg_group_member_skips_erased_user;

CREATE TRIGGER trg_issue_assignee_skips_erased_user BEFORE INSERT OR UPDATE OF user_id ON gitlab.issue_assignee FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE gitlab.issue_assignee ENABLE ALWAYS TRIGGER trg_issue_assignee_skips_erased_user;

CREATE TRIGGER trg_issue_closer_skips_erased_user BEFORE INSERT OR UPDATE OF closed_by_id ON gitlab.issue FOR EACH ROW EXECUTE FUNCTION public.issue_closer_skips_erased_user();

ALTER TABLE gitlab.issue ENABLE ALWAYS TRIGGER trg_issue_closer_skips_erased_user;

CREATE TRIGGER trg_issue_keeps_authored_text_erased BEFORE INSERT OR UPDATE ON gitlab.issue FOR EACH ROW EXECUTE FUNCTION gitlab.work_keeps_authored_text_erased();

ALTER TABLE gitlab.issue ENABLE ALWAYS TRIGGER trg_issue_keeps_authored_text_erased;

CREATE TRIGGER trg_merge_request_assignee_skips_erased_user BEFORE INSERT OR UPDATE OF user_id ON gitlab.merge_request_assignee FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE gitlab.merge_request_assignee ENABLE ALWAYS TRIGGER trg_merge_request_assignee_skips_erased_user;

CREATE TRIGGER trg_merge_request_closer_skips_erased_user BEFORE INSERT OR UPDATE OF closed_by_id ON gitlab.merge_request FOR EACH ROW EXECUTE FUNCTION public.issue_closer_skips_erased_user();

ALTER TABLE gitlab.merge_request ENABLE ALWAYS TRIGGER trg_merge_request_closer_skips_erased_user;

CREATE TRIGGER trg_merge_request_keeps_authored_text_erased BEFORE INSERT OR UPDATE ON gitlab.merge_request FOR EACH ROW EXECUTE FUNCTION gitlab.work_keeps_authored_text_erased();

ALTER TABLE gitlab.merge_request ENABLE ALWAYS TRIGGER trg_merge_request_keeps_authored_text_erased;

CREATE TRIGGER trg_merge_request_keeps_pipeline_erased BEFORE INSERT OR UPDATE ON gitlab.merge_request FOR EACH ROW EXECUTE FUNCTION gitlab.merge_request_keeps_authored_text_erased();

ALTER TABLE gitlab.merge_request ENABLE ALWAYS TRIGGER trg_merge_request_keeps_pipeline_erased;

CREATE TRIGGER trg_merge_request_drops_pipeline_parts AFTER UPDATE ON gitlab.merge_request
    FOR EACH ROW WHEN (old.head_pipeline_path IS NOT NULL AND new.head_pipeline_path IS NULL)
    EXECUTE FUNCTION gitlab.merge_request_drops_pipeline_parts();
ALTER TABLE gitlab.merge_request ENABLE ALWAYS TRIGGER trg_merge_request_drops_pipeline_parts;
REVOKE ALL ON FUNCTION gitlab.merge_request_drops_pipeline_parts() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION gitlab.merge_request_drops_pipeline_parts() TO hephaestus_app;

CREATE TRIGGER trg_pipeline_job_needs_pipeline AFTER INSERT OR UPDATE OF merge_request_id ON gitlab.pipeline_job
    FOR EACH ROW EXECUTE FUNCTION gitlab.pipeline_part_needs_pipeline();
ALTER TABLE gitlab.pipeline_job ENABLE ALWAYS TRIGGER trg_pipeline_job_needs_pipeline;
CREATE TRIGGER trg_pipeline_test_suite_needs_pipeline AFTER INSERT OR UPDATE OF merge_request_id ON gitlab.pipeline_test_suite
    FOR EACH ROW EXECUTE FUNCTION gitlab.pipeline_part_needs_pipeline();
ALTER TABLE gitlab.pipeline_test_suite ENABLE ALWAYS TRIGGER trg_pipeline_test_suite_needs_pipeline;
REVOKE ALL ON FUNCTION gitlab.pipeline_part_needs_pipeline() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION gitlab.pipeline_part_needs_pipeline() TO hephaestus_app;

CREATE TRIGGER trg_merge_request_merge_user_skips_erased_user BEFORE INSERT OR UPDATE OF merge_user_id ON gitlab.merge_request FOR EACH ROW EXECUTE FUNCTION gitlab.merge_user_skips_erased_user();

ALTER TABLE gitlab.merge_request ENABLE ALWAYS TRIGGER trg_merge_request_merge_user_skips_erased_user;

CREATE TRIGGER trg_milestone_keeps_authored_text_erased BEFORE INSERT OR UPDATE ON gitlab.milestone FOR EACH ROW EXECUTE FUNCTION gitlab.milestone_keeps_authored_text_erased();

ALTER TABLE gitlab.milestone ENABLE ALWAYS TRIGGER trg_milestone_keeps_authored_text_erased;

CREATE TRIGGER trg_note_keeps_authored_text_erased BEFORE INSERT OR UPDATE ON gitlab.note FOR EACH ROW EXECUTE FUNCTION gitlab.note_keeps_authored_text_erased();

ALTER TABLE gitlab.note ENABLE ALWAYS TRIGGER trg_note_keeps_authored_text_erased;

CREATE TRIGGER trg_project_member_skips_erased_user BEFORE INSERT OR UPDATE OF user_id ON gitlab.project_member FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE gitlab.project_member ENABLE ALWAYS TRIGGER trg_project_member_skips_erased_user;

CREATE TRIGGER trg_reviewer_requester_skips_erased_user BEFORE INSERT OR UPDATE OF requested_by_id ON gitlab.reviewer FOR EACH ROW EXECUTE FUNCTION public.review_requester_skips_erased_user();

ALTER TABLE gitlab.reviewer ENABLE ALWAYS TRIGGER trg_reviewer_requester_skips_erased_user;

CREATE TRIGGER trg_reviewer_skips_erased_user BEFORE INSERT OR UPDATE OF user_id ON gitlab.reviewer FOR EACH ROW EXECUTE FUNCTION public.roster_skips_erased_user();

ALTER TABLE gitlab.reviewer ENABLE ALWAYS TRIGGER trg_reviewer_skips_erased_user;

CREATE CONSTRAINT TRIGGER trg_export_expiry_at_commit AFTER INSERT ON lifecycle_private.export_expiry_queue DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.account_export_expire_at_commit();

CREATE FUNCTION public.advance_account_authority_generation(p_account bigint) RETURNS void
    LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    UPDATE public.account SET authority_generation = authority_generation + 1
        WHERE id = p_account AND status NOT IN ('DELETING', 'DELETED')
$$;

REVOKE ALL ON FUNCTION public.advance_account_authority_generation(bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.advance_account_authority_generation(bigint) TO hephaestus_app;

CREATE FUNCTION public.check_account_authority() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.app_role = 'APP_ADMIN' AND NOT EXISTS (
        SELECT FROM public.organization_authority WHERE id = NEW.organization_id AND first_organization
    ) THEN RAISE EXCEPTION 'Only the first organization has instance administrators.' USING ERRCODE='23514'; END IF;
    IF TG_OP = 'UPDATE' AND (
        (OLD.status = 'ACTIVE' AND NEW.status IS DISTINCT FROM 'ACTIVE')
        OR OLD.app_role <> NEW.app_role OR OLD.organization_admin <> NEW.organization_admin
    ) THEN NEW.authority_generation := OLD.authority_generation + 1; END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER account_authority BEFORE INSERT OR UPDATE OF status, app_role, organization_admin, organization_id
    ON public.account FOR EACH ROW EXECUTE FUNCTION public.check_account_authority();

CREATE TRIGGER account_transition AFTER UPDATE OF status ON public.account FOR EACH ROW EXECUTE FUNCTION public.guard_account();

CREATE TRIGGER agent_action_lifecycle AFTER UPDATE ON public.agent_action FOR EACH ROW EXECUTE FUNCTION public.guard_agent_action();

CREATE TRIGGER agent_action_maintenance_barrier AFTER UPDATE OF lease_epoch, state ON public.agent_action FOR EACH ROW WHEN (((new.lease_epoch > old.lease_epoch) OR (((new.state)::text = 'EXECUTING'::text) AND ((old.state)::text <> 'EXECUTING'::text)))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER agent_action_maintenance_barrier_insert BEFORE INSERT ON public.agent_action FOR EACH ROW WHEN ((new.leased_until IS NOT NULL)) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER board_feedback_source_gone AFTER DELETE ON public.board_feedback_source FOR EACH ROW EXECUTE FUNCTION public.delete_board_feedback_of_source();

CREATE TRIGGER board_feedback_source_lock BEFORE DELETE ON public.board_feedback_source FOR EACH ROW EXECUTE FUNCTION public.lock_board_feedback_of_source();

CREATE TRIGGER connection_counts_repository_access BEFORE UPDATE ON public.connection FOR EACH ROW WHEN ((((old.kind)::text = ANY ((ARRAY['GITHUB'::character varying, 'GITLAB'::character varying])::text[])) AND ((old.credentials_generation IS DISTINCT FROM new.credentials_generation) OR ((old.lifecycle_generation IS DISTINCT FROM new.lifecycle_generation) AND (NOT (((old.state)::text = 'ACTIVE'::text) AND ((new.state)::text = 'ACTIVE'::text)))) OR ((old.server_url)::text IS DISTINCT FROM (new.server_url)::text) OR (
        CASE
            WHEN ((old.state)::text = 'ACTIVE'::text) THEN public.repository_sync_problem((old.kind)::text, old.problems)
            ELSE NULL::text
        END IS DISTINCT FROM
        CASE
            WHEN ((new.state)::text = 'ACTIVE'::text) THEN public.repository_sync_problem((new.kind)::text, new.problems)
            ELSE NULL::text
        END)))) EXECUTE FUNCTION public.count_repository_access_change();

CREATE TRIGGER evidence_facts AFTER UPDATE ON public.evidence FOR EACH ROW EXECUTE FUNCTION public.guard_evidence();

CREATE CONSTRAINT TRIGGER evidence_whole AFTER DELETE ON public.evidence DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.require_complete_check();

CREATE TRIGGER feedback_response_append_only AFTER UPDATE ON public.feedback_response FOR EACH ROW EXECUTE FUNCTION public.guard_feedback_history();

CREATE TRIGGER identity_unlink_narrows_authority AFTER DELETE OR UPDATE OF disabled_at, account_id, server_id, provider_user_key, provider_team_id ON public.identity FOR EACH ROW EXECUTE FUNCTION public.identity_unlink_narrows_authority();

CREATE TRIGGER item_event_facts AFTER UPDATE ON public.item_event FOR EACH ROW EXECUTE FUNCTION public.guard_item_event_facts();

CREATE TRIGGER item_identity_update AFTER UPDATE ON public.item FOR EACH ROW EXECUTE FUNCTION public.guard_item_identity();

CREATE TRIGGER llm_adjust_charges AFTER UPDATE ON public.llm_usage_event REFERENCING OLD TABLE AS removed NEW TABLE AS added FOR EACH STATEMENT EXECUTE FUNCTION public.llm_adjust_charges();

CREATE TRIGGER llm_model_end_own_call_pool AFTER DELETE OR UPDATE OF call_pool_id ON public.llm_model FOR EACH ROW EXECUTE FUNCTION public.llm_model_ends_own_call_pool();

CREATE TRIGGER llm_model_own_call_pool BEFORE INSERT OR UPDATE OF call_pool_id ON public.llm_model FOR EACH ROW EXECUTE FUNCTION public.llm_model_gets_own_call_pool('own-model-');

CREATE TRIGGER llm_record_charges AFTER INSERT ON public.llm_usage_event REFERENCING NEW TABLE AS added FOR EACH STATEMENT EXECUTE FUNCTION public.llm_record_charges();

CREATE TRIGGER llm_usage_event_guards_call_transition AFTER UPDATE ON public.llm_usage_event FOR EACH ROW EXECUTE FUNCTION public.guard_usage_call_transition();

-- The end of a workspace deletes its memberships. A ready export of a member still holds records of that workspace.
CREATE TRIGGER membership_export_changed AFTER DELETE ON public.membership FOR EACH ROW EXECUTE FUNCTION public.profile_export_changed();

CREATE TRIGGER membership_last_left BEFORE INSERT OR UPDATE OF left_at ON public.membership FOR EACH ROW WHEN (((new.left_at IS NOT NULL) AND (new.joined_at IS NOT NULL))) EXECUTE FUNCTION public.membership_last_left();

CREATE TRIGGER membership_narrows_authority AFTER DELETE OR UPDATE OF workspace_id, account_id, role, left_at ON public.membership FOR EACH ROW EXECUTE FUNCTION public.membership_narrows_authority();

CREATE TRIGGER membership_narrows_person AFTER DELETE OR UPDATE OF workspace_id, account_id, role, left_at ON public.membership FOR EACH ROW EXECUTE FUNCTION public.membership_narrows_person();

CREATE TRIGGER membership_personal_owner BEFORE INSERT ON public.membership FOR EACH ROW EXECUTE FUNCTION public.guard_personal_membership();

CREATE TRIGGER membership_personal_owner_kept AFTER UPDATE OF workspace_id, account_id, role ON public.membership FOR EACH ROW EXECUTE FUNCTION public.guard_personal_membership();

CREATE TRIGGER plan_program_version_immutable AFTER UPDATE ON public.plan_program_version FOR EACH ROW EXECUTE FUNCTION public.guard_program_version();

CREATE TRIGGER person_data_request_transition AFTER UPDATE OF state ON public.person_data_request FOR EACH ROW EXECUTE FUNCTION public.guard_person_data_request();

CREATE TRIGGER problem_facts AFTER UPDATE ON public.problem FOR EACH ROW EXECUTE FUNCTION public.guard_problem();

CREATE TRIGGER provider_event_maintenance_barrier AFTER UPDATE OF lease_epoch, state ON public.provider_event FOR EACH ROW WHEN (((new.lease_epoch > old.lease_epoch) OR (((new.state)::text = 'LEASED'::text) AND ((old.state)::text <> 'LEASED'::text)))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER provider_event_maintenance_barrier_insert BEFORE INSERT ON public.provider_event FOR EACH ROW WHEN ((new.leased_until IS NOT NULL)) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER provider_resource_operation_maintenance_barrier AFTER UPDATE OF attempt_epoch, state ON public.provider_resource_operation FOR EACH ROW WHEN (((new.attempt_epoch > old.attempt_epoch) OR (((new.state)::text = 'CHECKING'::text) AND ((old.state)::text <> 'CHECKING'::text)) OR (((new.state)::text = 'REGISTERING'::text) AND ((old.state)::text <> 'REGISTERING'::text)) OR (((new.state)::text = 'DISPATCHING'::text) AND ((old.state)::text <> ALL (ARRAY[('CHECKING'::character varying)::text, ('DISPATCHING'::character varying)::text]))))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER provider_resource_operation_maintenance_barrier_insert BEFORE INSERT ON public.provider_resource_operation FOR EACH ROW WHEN (((new.state)::text = ANY (ARRAY[('REGISTERING'::character varying)::text, ('CHECKING'::character varying)::text, ('DISPATCHING'::character varying)::text]))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER check_facts AFTER UPDATE ON public.review_check FOR EACH ROW EXECUTE FUNCTION public.guard_check_facts();

CREATE TRIGGER check_removal_ends_exports AFTER DELETE ON public.review_check REFERENCING OLD TABLE AS removed_checks FOR EACH STATEMENT EXECUTE FUNCTION public.check_removal_ends_exports();

CREATE TRIGGER check_move_ends_exports AFTER UPDATE OF about_account_id ON public.review_check FOR EACH ROW WHEN ((old.about_account_id IS DISTINCT FROM new.about_account_id)) EXECUTE FUNCTION public.check_move_ends_exports();

CREATE TRIGGER result_insert BEFORE INSERT ON public.review_check FOR EACH ROW EXECUTE FUNCTION public.guard_result_insert();

CREATE CONSTRAINT TRIGGER check_whole AFTER INSERT ON public.review_check DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.require_complete_check();

CREATE TRIGGER review_audience_fixed AFTER UPDATE OF workspace_id, audience, version_kind, sealed_at ON public.review FOR EACH ROW EXECUTE FUNCTION public.refuse_review_audience_change();

CREATE TRIGGER review_feedback_admit AFTER INSERT OR UPDATE ON public.review_feedback FOR EACH ROW EXECUTE FUNCTION public.admit_review_feedback();

CREATE TRIGGER review_feedback_kept AFTER DELETE ON public.review_feedback FOR EACH ROW WHEN (((old.audience)::text = 'BOARD'::text)) EXECUTE FUNCTION public.keep_board_feedback_of_review();

CREATE CONSTRAINT TRIGGER review_item_scope AFTER INSERT OR UPDATE ON public.review_item DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.enforce_review_item_scope();

CREATE TRIGGER review_item_write BEFORE INSERT ON public.review_item FOR EACH ROW EXECUTE FUNCTION public.guard_review_item_write();

CREATE TRIGGER review_item_write_update AFTER UPDATE ON public.review_item FOR EACH ROW EXECUTE FUNCTION public.guard_review_item_write();

CREATE TRIGGER review_transition AFTER UPDATE OF status, kind ON public.review FOR EACH ROW EXECUTE FUNCTION public.guard_review();

CREATE TRIGGER finding_facts AFTER UPDATE ON public.finding FOR EACH ROW EXECUTE FUNCTION public.guard_finding();

CREATE CONSTRAINT TRIGGER finding_whole AFTER INSERT OR DELETE ON public.finding DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.require_complete_check();

CREATE TRIGGER slack_connection_advances_authorization AFTER UPDATE ON public.connection FOR EACH ROW WHEN ((((new.kind)::text = 'SLACK'::text) AND (((((new.state)::text IS DISTINCT FROM (old.state)::text) OR (new.lifecycle_generation IS DISTINCT FROM old.lifecycle_generation)) OR (new.credentials_generation IS DISTINCT FROM old.credentials_generation)) OR (new.app_id IS DISTINCT FROM old.app_id) OR ((new.provider_team_id)::text IS DISTINCT FROM (old.provider_team_id)::text)))) EXECUTE FUNCTION public.slack_connection_advances_authorization();

CREATE TRIGGER sync_job_maintenance_barrier AFTER UPDATE OF status ON public.sync_job FOR EACH ROW WHEN (((((new.status)::text = 'RUNNING'::text) AND ((old.status)::text <> 'RUNNING'::text)) OR (((new.status)::text = 'PENDING'::text) AND ((old.status)::text <> ALL (ARRAY[('PENDING'::character varying)::text, ('RUNNING'::character varying)::text]))))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER sync_job_maintenance_barrier_insert BEFORE INSERT ON public.sync_job FOR EACH ROW WHEN (((new.status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('RUNNING'::character varying)::text]))) EXECUTE FUNCTION public.refuse_lease_during_migration();

CREATE TRIGGER trg_account_export_inserted_fenced AFTER INSERT ON public.account_export FOR EACH ROW WHEN (((new.status)::text = 'READY'::text)) EXECUTE FUNCTION public.account_export_published_fenced();

CREATE TRIGGER trg_account_export_published_fenced AFTER UPDATE OF status ON public.account_export FOR EACH ROW WHEN ((((new.status)::text = 'READY'::text) AND ((old.status)::text IS DISTINCT FROM 'READY'::text))) EXECUTE FUNCTION public.account_export_published_fenced();

CREATE TRIGGER trg_captured_version_deleted_exports AFTER DELETE ON public.captured_version REFERENCING OLD TABLE AS deleted_versions FOR EACH STATEMENT EXECUTE FUNCTION public.captured_version_export_changed();

CREATE TRIGGER trg_captured_version_unchanged AFTER UPDATE ON public.captured_version FOR EACH ROW EXECUTE FUNCTION public.guard_captured_version();

CREATE TRIGGER trg_consent_decision_append_only BEFORE DELETE ON public.consent_decision FOR EACH ROW EXECUTE FUNCTION public.enforce_consent_decision_append_only();

CREATE TRIGGER trg_consent_decision_append_only_update AFTER UPDATE ON public.consent_decision FOR EACH ROW EXECUTE FUNCTION public.enforce_consent_decision_append_only();

CREATE TRIGGER trg_feedback_preference_export_changed AFTER INSERT OR DELETE OR UPDATE ON public.feedback_preference FOR EACH ROW EXECUTE FUNCTION public.profile_export_changed();

CREATE TRIGGER trg_feedback_response_changed_exports AFTER DELETE OR UPDATE OF comment ON public.feedback_response FOR EACH ROW EXECUTE FUNCTION public.account_export_response_changed();

CREATE TRIGGER trg_issued_jwt_browser_session BEFORE INSERT ON public.issued_jwt FOR EACH ROW EXECUTE FUNCTION public.issued_jwt_browser_session();

CREATE TRIGGER trg_item_event_actor_skips_erased_user BEFORE INSERT OR UPDATE OF actor_user_id, on_behalf_of_user_id ON public.item_event FOR EACH ROW EXECUTE FUNCTION public.item_event_actor_skips_erased_user();

ALTER TABLE public.item_event ENABLE ALWAYS TRIGGER trg_item_event_actor_skips_erased_user;

CREATE TRIGGER trg_plan_goal_export_changed AFTER INSERT OR DELETE OR UPDATE ON public.plan_goal FOR EACH ROW EXECUTE FUNCTION public.profile_export_changed();

CREATE TRIGGER trg_own_note_export_changed AFTER INSERT OR DELETE OR UPDATE ON public.own_note FOR EACH ROW EXECUTE FUNCTION public.profile_export_changed();

CREATE TRIGGER trg_person_data_request_admitted_exports AFTER UPDATE OF state ON public.person_data_request FOR EACH ROW WHEN ((((new.state)::text = 'ERASING'::text) AND ((old.state)::text IS DISTINCT FROM 'ERASING'::text) AND (new.selections_json IS NOT NULL))) EXECUTE FUNCTION public.account_export_erasure_admitted();

CREATE TRIGGER trg_person_data_request_inserted_exports AFTER INSERT ON public.person_data_request FOR EACH ROW WHEN ((((new.state)::text = 'ERASING'::text) AND (new.selections_json IS NOT NULL))) EXECUTE FUNCTION public.account_export_erasure_admitted();

CREATE TRIGGER trg_person_data_request_reselected_exports AFTER UPDATE OF selections_json ON public.person_data_request FOR EACH ROW WHEN ((((new.state)::text = ANY (ARRAY[('ERASING'::character varying)::text, ('FAILED'::character varying)::text])) AND (((old.state)::text = 'ERASING'::text) OR ((new.state)::text = 'FAILED'::text)) AND (new.selections_json IS NOT NULL) AND (new.selections_json IS DISTINCT FROM old.selections_json))) EXECUTE FUNCTION public.account_export_erasure_admitted();

CREATE TRIGGER trg_privacy_journal_backup_horizon_write BEFORE INSERT OR DELETE OR UPDATE OR TRUNCATE ON public.privacy_journal_backup_horizon FOR EACH STATEMENT EXECUTE FUNCTION public.privacy_journal_backup_horizon_write_fence();

CREATE TRIGGER trg_reserve_workspace_slug BEFORE INSERT OR UPDATE OF slug ON public.workspace FOR EACH ROW EXECUTE FUNCTION public.reserve_workspace_slug();

CREATE TRIGGER trg_provider_user_keeps_erasure_tombstone BEFORE INSERT OR UPDATE ON public.provider_user FOR EACH ROW EXECUTE FUNCTION public.provider_user_keeps_erasure_tombstone();

ALTER TABLE public.provider_user ENABLE ALWAYS TRIGGER trg_provider_user_keeps_erasure_tombstone;

CREATE TRIGGER workflow_version_immutable AFTER UPDATE ON public.workflow_version FOR EACH ROW EXECUTE FUNCTION public.guard_workflow_version();

CREATE TRIGGER workspace_kind_fixed AFTER UPDATE OF kind, personal_account_id ON public.workspace FOR EACH ROW EXECUTE FUNCTION public.guard_workspace_kind();

CREATE TRIGGER workspace_llm_model_end_own_call_pool AFTER DELETE OR UPDATE OF call_pool_id ON public.workspace_llm_model FOR EACH ROW EXECUTE FUNCTION public.llm_model_ends_own_call_pool();

CREATE TRIGGER workspace_llm_model_own_call_pool BEFORE INSERT OR UPDATE OF call_pool_id ON public.workspace_llm_model FOR EACH ROW EXECUTE FUNCTION public.llm_model_gets_own_call_pool('own-workspace-model-');

CREATE TRIGGER workspace_status_narrows_authority BEFORE UPDATE OF status ON public.workspace FOR EACH ROW EXECUTE FUNCTION public.status_narrows_authority();

CREATE TRIGGER workspace_transition AFTER UPDATE OF status ON public.workspace FOR EACH ROW EXECUTE FUNCTION public.guard_workspace();

CREATE TRIGGER direct_message_grant_exports AFTER INSERT OR DELETE ON slack.direct_message_grant
    FOR EACH ROW EXECUTE FUNCTION public.profile_export_changed();

ALTER TABLE ONLY github.comment
    ADD CONSTRAINT fk_comment_author FOREIGN KEY (author_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.comment
    ADD CONSTRAINT fk_comment_issue FOREIGN KEY (issue_id) REFERENCES github.issue(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.comment
    ADD CONSTRAINT fk_comment_pull_request FOREIGN KEY (pull_request_id) REFERENCES github.pull_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.deleted_item
    ADD CONSTRAINT fk_deleted_item_repository FOREIGN KEY (repository_id) REFERENCES github.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.issue_assignee
    ADD CONSTRAINT fk_issue_assignee_issue FOREIGN KEY (issue_id) REFERENCES github.issue(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.issue_assignee
    ADD CONSTRAINT fk_issue_assignee_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.issue
    ADD CONSTRAINT fk_issue_author FOREIGN KEY (author_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.issue
    ADD CONSTRAINT fk_issue_closed_by FOREIGN KEY (closed_by_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.issue
    ADD CONSTRAINT fk_issue_issue_type FOREIGN KEY (issue_type_id) REFERENCES github.issue_type(id) ON DELETE SET NULL;

ALTER TABLE ONLY github.issue_label
    ADD CONSTRAINT fk_issue_label_issue FOREIGN KEY (issue_id) REFERENCES github.issue(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.issue_label
    ADD CONSTRAINT fk_issue_label_label FOREIGN KEY (label_id) REFERENCES github.label(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.issue
    ADD CONSTRAINT fk_issue_milestone FOREIGN KEY (milestone_id) REFERENCES github.milestone(id) ON DELETE SET NULL;

ALTER TABLE ONLY github.issue
    ADD CONSTRAINT fk_issue_repository FOREIGN KEY (repository_id) REFERENCES github.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.issue_type
    ADD CONSTRAINT fk_issue_type_organization FOREIGN KEY (organization_id) REFERENCES github.organization(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.label
    ADD CONSTRAINT fk_label_repository FOREIGN KEY (repository_id) REFERENCES github.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.milestone
    ADD CONSTRAINT fk_milestone_creator FOREIGN KEY (creator_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.milestone
    ADD CONSTRAINT fk_milestone_repository FOREIGN KEY (repository_id) REFERENCES github.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.pull_request_assignee
    ADD CONSTRAINT fk_pull_request_assignee_pull_request FOREIGN KEY (pull_request_id) REFERENCES github.pull_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.pull_request_assignee
    ADD CONSTRAINT fk_pull_request_assignee_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.pull_request
    ADD CONSTRAINT fk_pull_request_author FOREIGN KEY (author_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.pull_request
    ADD CONSTRAINT fk_pull_request_closed_by FOREIGN KEY (closed_by_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.commit
    ADD CONSTRAINT sfk_commit_git_commit FOREIGN KEY (commit_id, repository_id) REFERENCES git.commit(id, repository_id) ON DELETE CASCADE;

ALTER TABLE ONLY github.commit
    ADD CONSTRAINT sfk_commit_repository FOREIGN KEY (repository_id) REFERENCES github.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.pull_request_commit
    ADD CONSTRAINT fk_pull_request_commit_commit FOREIGN KEY (commit_id) REFERENCES git.commit(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.pull_request_commit
    ADD CONSTRAINT fk_pull_request_commit_pull_request FOREIGN KEY (pull_request_id) REFERENCES github.pull_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.pull_request_label
    ADD CONSTRAINT fk_pull_request_label_label FOREIGN KEY (label_id) REFERENCES github.label(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.pull_request_label
    ADD CONSTRAINT fk_pull_request_label_pull_request FOREIGN KEY (pull_request_id) REFERENCES github.pull_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.status_check_rollup_context
    ADD CONSTRAINT fk_status_check_rollup_context_pull_request FOREIGN KEY (pull_request_id) REFERENCES github.pull_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.pull_request
    ADD CONSTRAINT fk_pull_request_merged_by FOREIGN KEY (merged_by_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.pull_request
    ADD CONSTRAINT fk_pull_request_milestone FOREIGN KEY (milestone_id) REFERENCES github.milestone(id) ON DELETE SET NULL;

ALTER TABLE ONLY github.pull_request
    ADD CONSTRAINT fk_pull_request_repository FOREIGN KEY (repository_id) REFERENCES github.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.repository_access
    ADD CONSTRAINT fk_repository_access_connected_repository FOREIGN KEY (connected_repository_id, workspace_id) REFERENCES github.connected_repository(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY github.repository_collaborator
    ADD CONSTRAINT fk_repository_collaborator_repository FOREIGN KEY (repository_id) REFERENCES github.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.repository_collaborator
    ADD CONSTRAINT fk_repository_collaborator_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.repository
    ADD CONSTRAINT fk_repository_organization FOREIGN KEY (organization_id) REFERENCES github.organization(id);

ALTER TABLE ONLY github.requested_reviewer
    ADD CONSTRAINT fk_requested_reviewer_pull_request FOREIGN KEY (pull_request_id) REFERENCES github.pull_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.requested_reviewer
    ADD CONSTRAINT fk_requested_reviewer_requested_by FOREIGN KEY (requested_by_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.requested_reviewer
    ADD CONSTRAINT fk_requested_reviewer_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.requested_team
    ADD CONSTRAINT fk_requested_team_pull_request FOREIGN KEY (pull_request_id) REFERENCES github.pull_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.requested_team
    ADD CONSTRAINT fk_requested_team_requested_by FOREIGN KEY (requested_by_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.requested_team
    ADD CONSTRAINT fk_requested_team_team FOREIGN KEY (team_id) REFERENCES github.team(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.review
    ADD CONSTRAINT fk_review_author FOREIGN KEY (author_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.review_comment
    ADD CONSTRAINT fk_review_comment_author FOREIGN KEY (author_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.review_comment
    ADD CONSTRAINT fk_review_comment_in_reply_to FOREIGN KEY (in_reply_to_id) REFERENCES github.review_comment(id) ON DELETE SET NULL;

ALTER TABLE ONLY github.review_comment
    ADD CONSTRAINT fk_review_comment_pull_request FOREIGN KEY (pull_request_id) REFERENCES github.pull_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.review_comment
    ADD CONSTRAINT fk_review_comment_review FOREIGN KEY (review_id) REFERENCES github.review(id);

ALTER TABLE ONLY github.review_comment
    ADD CONSTRAINT fk_review_comment_thread FOREIGN KEY (thread_id) REFERENCES github.review_thread(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.review
    ADD CONSTRAINT fk_review_pull_request FOREIGN KEY (pull_request_id) REFERENCES github.pull_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.review_thread
    ADD CONSTRAINT fk_review_thread_pull_request FOREIGN KEY (pull_request_id) REFERENCES github.pull_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.review_thread
    ADD CONSTRAINT fk_review_thread_resolved_by FOREIGN KEY (resolved_by_id) REFERENCES public.provider_user(id) ON DELETE SET NULL;

ALTER TABLE ONLY github.review_thread
    ADD CONSTRAINT fk_review_thread_root_comment FOREIGN KEY (root_comment_id) REFERENCES github.review_comment(id) ON DELETE SET NULL;

ALTER TABLE ONLY github.team_member
    ADD CONSTRAINT fk_team_member_team FOREIGN KEY (team_id) REFERENCES github.team(id);

ALTER TABLE ONLY github.team_member
    ADD CONSTRAINT fk_team_member_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY github.team
    ADD CONSTRAINT fk_team_organization FOREIGN KEY (organization_id) REFERENCES github.organization(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.team_repository
    ADD CONSTRAINT fk_team_repository_repository FOREIGN KEY (repository_id) REFERENCES github.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.team_repository
    ADD CONSTRAINT fk_team_repository_team FOREIGN KEY (team_id) REFERENCES github.team(id);

ALTER TABLE ONLY github.workspace_team
    ADD CONSTRAINT fk_workspace_team_team FOREIGN KEY (team_id) REFERENCES github.team(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.comment
    ADD CONSTRAINT sfk_comment_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY github.connected_repository
    ADD CONSTRAINT sfk_connected_repository_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY github.connected_repository
    ADD CONSTRAINT sfk_connected_repository_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY github.connected_repository
    ADD CONSTRAINT sfk_connected_repository_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY github.issue
    ADD CONSTRAINT sfk_issue_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY github.label
    ADD CONSTRAINT sfk_label_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY github.milestone
    ADD CONSTRAINT sfk_milestone_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY github.organization_member
    ADD CONSTRAINT sfk_organization_member_organization FOREIGN KEY (organization_id) REFERENCES github.organization(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.organization_member
    ADD CONSTRAINT sfk_organization_member_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.organization
    ADD CONSTRAINT sfk_organization_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY github.pull_request
    ADD CONSTRAINT sfk_pull_request_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY github.repository_access
    ADD CONSTRAINT sfk_repository_access_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.repository
    ADD CONSTRAINT sfk_repository_git_repository FOREIGN KEY (id, server_id, native_id) REFERENCES git.repository(id, server_id, native_id) ON DELETE CASCADE;

ALTER TABLE ONLY github.repository
    ADD CONSTRAINT sfk_repository_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY github.review_comment
    ADD CONSTRAINT sfk_review_comment_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY github.review
    ADD CONSTRAINT sfk_review_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY github.review_thread
    ADD CONSTRAINT sfk_review_thread_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY github.team
    ADD CONSTRAINT sfk_team_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY github.workspace_organization
    ADD CONSTRAINT sfk_workspace_organization_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY github.workspace_organization
    ADD CONSTRAINT sfk_workspace_organization_organization FOREIGN KEY (organization_id) REFERENCES github.organization(id);

ALTER TABLE ONLY github.workspace_organization
    ADD CONSTRAINT sfk_workspace_organization_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY github.workspace_team
    ADD CONSTRAINT sfk_workspace_team_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.approval
    ADD CONSTRAINT fk_approval_merge_request FOREIGN KEY (merge_request_id) REFERENCES gitlab.merge_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.approval
    ADD CONSTRAINT fk_approval_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.discussion
    ADD CONSTRAINT fk_discussion_issue FOREIGN KEY (issue_id) REFERENCES gitlab.issue(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.discussion
    ADD CONSTRAINT fk_discussion_merge_request FOREIGN KEY (merge_request_id) REFERENCES gitlab.merge_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.discussion
    ADD CONSTRAINT fk_discussion_resolved_by FOREIGN KEY (resolved_by_id) REFERENCES public.provider_user(id) ON DELETE SET NULL;

ALTER TABLE ONLY gitlab.group_member
    ADD CONSTRAINT fk_group_member_group FOREIGN KEY (group_id) REFERENCES gitlab."group"(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.group_member
    ADD CONSTRAINT fk_group_member_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab."group"
    ADD CONSTRAINT fk_group_parent_group FOREIGN KEY (connection_id, workspace_id, parent_group_id) REFERENCES gitlab."group"(connection_id, workspace_id, id);

ALTER TABLE ONLY gitlab.issue_assignee
    ADD CONSTRAINT fk_issue_assignee_issue FOREIGN KEY (issue_id) REFERENCES gitlab.issue(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.issue_assignee
    ADD CONSTRAINT fk_issue_assignee_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.issue
    ADD CONSTRAINT fk_issue_author FOREIGN KEY (author_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.issue
    ADD CONSTRAINT fk_issue_closed_by FOREIGN KEY (closed_by_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.issue_label
    ADD CONSTRAINT fk_issue_label_issue FOREIGN KEY (issue_id) REFERENCES gitlab.issue(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.issue_label
    ADD CONSTRAINT fk_issue_label_label FOREIGN KEY (label_id) REFERENCES gitlab.label(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.issue
    ADD CONSTRAINT fk_issue_milestone FOREIGN KEY (milestone_id) REFERENCES gitlab.milestone(id) ON DELETE SET NULL;

ALTER TABLE ONLY gitlab.issue
    ADD CONSTRAINT fk_issue_project FOREIGN KEY (project_id) REFERENCES gitlab.project(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.label
    ADD CONSTRAINT fk_label_group FOREIGN KEY (group_id) REFERENCES gitlab."group"(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.label
    ADD CONSTRAINT fk_label_project FOREIGN KEY (project_id) REFERENCES gitlab.project(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.merge_request_assignee
    ADD CONSTRAINT fk_merge_request_assignee_merge_request FOREIGN KEY (merge_request_id) REFERENCES gitlab.merge_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.merge_request_assignee
    ADD CONSTRAINT fk_merge_request_assignee_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.merge_request
    ADD CONSTRAINT fk_merge_request_author FOREIGN KEY (author_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.merge_request
    ADD CONSTRAINT fk_merge_request_closed_by FOREIGN KEY (closed_by_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.merge_request_commit
    ADD CONSTRAINT fk_merge_request_commit_commit FOREIGN KEY (commit_id) REFERENCES git.commit(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.merge_request_commit
    ADD CONSTRAINT fk_merge_request_commit_merge_request FOREIGN KEY (merge_request_id) REFERENCES gitlab.merge_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.merge_request_label
    ADD CONSTRAINT fk_merge_request_label_label FOREIGN KEY (label_id) REFERENCES gitlab.label(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.merge_request_label
    ADD CONSTRAINT fk_merge_request_label_merge_request FOREIGN KEY (merge_request_id) REFERENCES gitlab.merge_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.pipeline_job
    ADD CONSTRAINT fk_pipeline_job_merge_request FOREIGN KEY (merge_request_id) REFERENCES gitlab.merge_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.pipeline_test_suite
    ADD CONSTRAINT fk_pipeline_test_suite_merge_request FOREIGN KEY (merge_request_id) REFERENCES gitlab.merge_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.merge_request
    ADD CONSTRAINT fk_merge_request_merge_user FOREIGN KEY (merge_user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.merge_request
    ADD CONSTRAINT fk_merge_request_milestone FOREIGN KEY (milestone_id) REFERENCES gitlab.milestone(id) ON DELETE SET NULL;

ALTER TABLE ONLY gitlab.merge_request
    ADD CONSTRAINT fk_merge_request_project FOREIGN KEY (project_id) REFERENCES gitlab.project(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.milestone
    ADD CONSTRAINT fk_milestone_creator FOREIGN KEY (creator_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.milestone
    ADD CONSTRAINT fk_milestone_group FOREIGN KEY (group_id) REFERENCES gitlab."group"(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.milestone
    ADD CONSTRAINT fk_milestone_project FOREIGN KEY (project_id) REFERENCES gitlab.project(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.note
    ADD CONSTRAINT fk_note_author FOREIGN KEY (author_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.note
    ADD CONSTRAINT fk_note_discussion FOREIGN KEY (discussion_id) REFERENCES gitlab.discussion(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.note
    ADD CONSTRAINT fk_note_issue FOREIGN KEY (issue_id) REFERENCES gitlab.issue(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.note
    ADD CONSTRAINT fk_note_merge_request FOREIGN KEY (merge_request_id) REFERENCES gitlab.merge_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.project
    ADD CONSTRAINT fk_project_group FOREIGN KEY (group_id) REFERENCES gitlab."group"(id);

ALTER TABLE ONLY gitlab.project_member
    ADD CONSTRAINT fk_project_member_project FOREIGN KEY (project_id) REFERENCES gitlab.project(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.project_member
    ADD CONSTRAINT fk_project_member_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.reviewer
    ADD CONSTRAINT fk_reviewer_merge_request FOREIGN KEY (merge_request_id) REFERENCES gitlab.merge_request(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.reviewer
    ADD CONSTRAINT fk_reviewer_requested_by FOREIGN KEY (requested_by_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.reviewer
    ADD CONSTRAINT fk_reviewer_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY gitlab.connected_project
    ADD CONSTRAINT sfk_connected_project_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY gitlab.connected_project
    ADD CONSTRAINT sfk_connected_project_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY gitlab.connected_project
    ADD CONSTRAINT sfk_connected_project_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY gitlab.deleted_item
    ADD CONSTRAINT sfk_deleted_item_project FOREIGN KEY (project_id) REFERENCES gitlab.project(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.discussion
    ADD CONSTRAINT sfk_discussion_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY gitlab."group"
    ADD CONSTRAINT sfk_group_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY gitlab.issue
    ADD CONSTRAINT sfk_issue_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY gitlab.item_retry
    ADD CONSTRAINT sfk_item_retry_connected_project FOREIGN KEY (workspace_id, connected_project_id) REFERENCES gitlab.connected_project(workspace_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.label
    ADD CONSTRAINT sfk_label_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY gitlab.merge_request
    ADD CONSTRAINT sfk_merge_request_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY gitlab.milestone
    ADD CONSTRAINT sfk_milestone_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY gitlab.note
    ADD CONSTRAINT sfk_note_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY gitlab.project_access
    ADD CONSTRAINT sfk_project_access_connected_project FOREIGN KEY (workspace_id, connected_project_id) REFERENCES gitlab.connected_project(workspace_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.project_access
    ADD CONSTRAINT sfk_project_access_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.project
    ADD CONSTRAINT sfk_project_git_repository FOREIGN KEY (id, server_id, native_id) REFERENCES git.repository(id, server_id, native_id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.project
    ADD CONSTRAINT sfk_project_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY gitlab.stopped_project
    ADD CONSTRAINT sfk_stopped_project_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY gitlab.stopped_project
    ADD CONSTRAINT sfk_stopped_project_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.stopped_project
    ADD CONSTRAINT sfk_stopped_project_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.workspace_group
    ADD CONSTRAINT sfk_workspace_group_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY gitlab.workspace_group
    ADD CONSTRAINT sfk_workspace_group_group FOREIGN KEY (connection_id, workspace_id, group_id) REFERENCES gitlab."group"(connection_id, workspace_id, id);

ALTER TABLE ONLY gitlab.workspace_group_settings
    ADD CONSTRAINT sfk_workspace_group_settings_group FOREIGN KEY (group_id) REFERENCES gitlab."group"(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.workspace_group_settings
    ADD CONSTRAINT sfk_workspace_group_settings_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY gitlab.workspace_group
    ADD CONSTRAINT sfk_workspace_group_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY outline.collection
    ADD CONSTRAINT sfk_outline_collection_connection_workspace FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY outline.collection
    ADD CONSTRAINT sfk_outline_collection_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY outline.document
    ADD CONSTRAINT sfk_outline_document_connection_workspace FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY outline.document
    ADD CONSTRAINT sfk_outline_document_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY git.account_question
    ADD CONSTRAINT sfk_question_commit FOREIGN KEY (commit_id, repository_id) REFERENCES git.commit(id, repository_id) ON DELETE CASCADE;

ALTER TABLE ONLY git.account_question
    ADD CONSTRAINT sfk_question_actor FOREIGN KEY (actor_id, repository_id) REFERENCES git.actor(id, repository_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.activity_automation
    ADD CONSTRAINT fk_activity_automation_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id);

ALTER TABLE ONLY git.commit_file
    ADD CONSTRAINT fk_commit_file_change_commit FOREIGN KEY (commit_id) REFERENCES git.commit(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.consent_decision
    ADD CONSTRAINT fk_consent_decision_account FOREIGN KEY (organization_id, account_id) REFERENCES public.account(organization_id, id);

CREATE TRIGGER trg_keep_erased_actor BEFORE UPDATE OF actor_id ON git.commit_actor FOR EACH ROW EXECUTE FUNCTION git.keep_erased_actor();

ALTER TABLE git.commit_actor ENABLE ALWAYS TRIGGER trg_keep_erased_actor;

CREATE TRIGGER trg_keep_erased_text BEFORE INSERT OR UPDATE OF message, message_body, text_erased ON git.commit FOR EACH ROW EXECUTE FUNCTION git.keep_erased_text();

ALTER TABLE git.commit ENABLE ALWAYS TRIGGER trg_keep_erased_text;

ALTER TABLE ONLY git.actor
    ADD CONSTRAINT sfk_actor_repository FOREIGN KEY (repository_id, server_id) REFERENCES git.repository(id, server_id) ON DELETE CASCADE;

ALTER TABLE ONLY git.commit_actor
    ADD CONSTRAINT sfk_commit_actor_commit FOREIGN KEY (commit_id, repository_id) REFERENCES git.commit(id, repository_id) ON DELETE CASCADE;

ALTER TABLE ONLY git.commit_actor
    ADD CONSTRAINT sfk_commit_actor_actor FOREIGN KEY (actor_id, repository_id) REFERENCES git.actor(id, repository_id) DEFERRABLE INITIALLY DEFERRED;

ALTER TABLE ONLY git.commit_actor
    ADD CONSTRAINT sfk_commit_actor_repository FOREIGN KEY (repository_id) REFERENCES git.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY git.actor_account
    ADD CONSTRAINT sfk_actor_account_actor FOREIGN KEY (actor_id, server_id) REFERENCES git.actor(id, server_id) ON DELETE CASCADE;

ALTER TABLE ONLY git.actor_account
    ADD CONSTRAINT sfk_actor_account_user FOREIGN KEY (user_id, server_id) REFERENCES public.provider_user(id, server_id) ON DELETE CASCADE;

ALTER TABLE ONLY git.commit_parent
    ADD CONSTRAINT sfk_commit_parent_commit FOREIGN KEY (commit_id) REFERENCES git.commit(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.llm_model
    ADD CONSTRAINT fk_llm_model_connection FOREIGN KEY (connection_id) REFERENCES public.llm_connection(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.llm_model_price
    ADD CONSTRAINT fk_llm_model_price_model FOREIGN KEY (model_id) REFERENCES public.llm_model(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_onboarding_settings
    ADD CONSTRAINT fk_onboarding_settings_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.passkey_challenge
    ADD CONSTRAINT fk_passkey_challenge_account FOREIGN KEY (organization_id, account_id) REFERENCES public.account(organization_id, id);

ALTER TABLE ONLY public.passkey_credential
    ADD CONSTRAINT fk_passkey_credential_account FOREIGN KEY (account_id) REFERENCES public.account(id);

ALTER TABLE ONLY public.passkey_recovery_code
    ADD CONSTRAINT fk_passkey_recovery_code_account FOREIGN KEY (account_id) REFERENCES public.account(id);

ALTER TABLE ONLY public.personal_model_assignment
    ADD CONSTRAINT fk_personal_model_assignment_model FOREIGN KEY (llm_model_id) REFERENCES public.llm_model(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_model_assignment
    ADD CONSTRAINT fk_workspace_model_assignment_instance_model FOREIGN KEY (instance_model_id) REFERENCES public.llm_model(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workspace_slug_history
    ADD CONSTRAINT fk_workspace_slug_history_workspace FOREIGN KEY (organization_id, workspace_id) REFERENCES public.workspace(organization_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.provider_resource_operation_owner
    ADD CONSTRAINT provider_resource_operation_owner_operation_id_fkey FOREIGN KEY (operation_id) REFERENCES public.provider_resource_operation(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.account_export
    ADD CONSTRAINT sfk_account_export_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.account_feature
    ADD CONSTRAINT sfk_account_feature_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.activity_automation
    ADD CONSTRAINT sfk_activity_automation_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.agent_action
    ADD CONSTRAINT sfk_agent_action_subject_account FOREIGN KEY (subject_account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.agent_action
    ADD CONSTRAINT sfk_agent_action_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.artifact_dependency
    ADD CONSTRAINT sfk_artifact_dependency_artifact FOREIGN KEY (workspace_id, artifact_id) REFERENCES public.artifact(workspace_id, id) ON DELETE CASCADE;

ALTER TABLE public.auth_event
    ADD CONSTRAINT sfk_auth_event_account_id FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE public.auth_event
    ADD CONSTRAINT sfk_auth_event_acting_account_id FOREIGN KEY (acting_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE public.auth_event
    ADD CONSTRAINT sfk_auth_event_git_server_id FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE public.auth_event
    ADD CONSTRAINT sfk_auth_event_identity FOREIGN KEY (identity_id) REFERENCES public.identity(id) ON DELETE SET NULL;

ALTER TABLE public.auth_event
    ADD CONSTRAINT sfk_auth_event_workspace_id FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.board_feedback
    ADD CONSTRAINT sfk_board_feedback_board FOREIGN KEY (board_id, workspace_id) REFERENCES public.captured_work(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.board_feedback
    ADD CONSTRAINT sfk_board_feedback_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.board_feedback_source
    ADD CONSTRAINT sfk_board_feedback_source_feedback FOREIGN KEY (feedback_id, workspace_id) REFERENCES public.board_feedback(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.board_feedback_source
    ADD CONSTRAINT sfk_board_feedback_source_board FOREIGN KEY (board_version_id, workspace_id) REFERENCES public.captured_version(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.evaluation_case
    ADD CONSTRAINT sfk_evaluation_case_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.evaluation_case
    ADD CONSTRAINT sfk_evaluation_case_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.evaluation_case
    ADD CONSTRAINT sfk_evaluation_case_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workflow_conversation
    ADD CONSTRAINT sfk_workflow_conversation_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workflow_conversation
    ADD CONSTRAINT sfk_workflow_conversation_case FOREIGN KEY (case_id, workspace_id, account_id) REFERENCES public.evaluation_case(id, workspace_id, account_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workflow_conversation
    ADD CONSTRAINT sfk_workflow_conversation_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.captured_version
    ADD CONSTRAINT sfk_captured_version_work FOREIGN KEY (work_id, workspace_id) REFERENCES public.captured_work(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.captured_work
    ADD CONSTRAINT sfk_captured_work_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.case_expectation
    ADD CONSTRAINT sfk_case_expectation_about FOREIGN KEY (about_account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.case_expectation
    ADD CONSTRAINT sfk_case_expectation_case FOREIGN KEY (case_id, workspace_id) REFERENCES public.evaluation_case(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.case_expectation
    ADD CONSTRAINT sfk_case_expectation_changed_by FOREIGN KEY (changed_by) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.case_expectation
    ADD CONSTRAINT sfk_case_expectation_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.client_session
    ADD CONSTRAINT sfk_client_session_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.client_sign_in_handoff
    ADD CONSTRAINT sfk_client_sign_in_handoff_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY git.account_question
    ADD CONSTRAINT sfk_account_question_git_repository FOREIGN KEY (repository_id) REFERENCES git.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.config_audit_event
    ADD CONSTRAINT sfk_config_audit_event_acting_account_id FOREIGN KEY (acting_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.config_audit_event
    ADD CONSTRAINT sfk_config_audit_event_actor_account_id FOREIGN KEY (actor_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.config_audit_event
    ADD CONSTRAINT sfk_config_audit_event_mcp_client_grant FOREIGN KEY (mcp_client_grant_id) REFERENCES public.mcp_client_grant(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.config_audit_event
    ADD CONSTRAINT sfk_config_audit_event_workspace_id FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.connection_activity
    ADD CONSTRAINT sfk_connection_activity_connection_workspace FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY public.connection_activity
    ADD CONSTRAINT sfk_connection_activity_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.connection
    ADD CONSTRAINT sfk_connection_paused_by FOREIGN KEY (paused_by) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.connection_audit
    ADD CONSTRAINT sfk_connection_audit_actor_account FOREIGN KEY (actor_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.connection_audit
    ADD CONSTRAINT sfk_connection_audit_connection_workspace FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY public.connection_webhook
    ADD CONSTRAINT sfk_connection_webhook_registration FOREIGN KEY (registration_id, workspace_id, target) REFERENCES public.connection_webhook_registration(id, workspace_id, target) ON DELETE CASCADE;

ALTER TABLE ONLY public.connection_webhook_registration
    ADD CONSTRAINT sfk_connection_webhook_registration_owner FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.connection
    ADD CONSTRAINT sfk_connection_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY public.evidence
    ADD CONSTRAINT sfk_evidence_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE SET NULL (item_id);

ALTER TABLE ONLY public.evidence
    ADD CONSTRAINT sfk_evidence_result FOREIGN KEY (check_id, workspace_id) REFERENCES public.review_check(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.evidence
    ADD CONSTRAINT sfk_evidence_finding FOREIGN KEY (problem_id, check_id, workspace_id) REFERENCES public.finding(problem_id, check_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_delivery
    ADD CONSTRAINT sfk_feedback_delivery_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_delivery_ended_session
    ADD CONSTRAINT sfk_feedback_delivery_ended_session_head FOREIGN KEY (item_id, workspace_id) REFERENCES public.item_news_head(item_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_delivery
    ADD CONSTRAINT sfk_feedback_delivery_head FOREIGN KEY (item_id, workspace_id) REFERENCES public.item_news_head(item_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_delivery
    ADD CONSTRAINT sfk_feedback_delivery_problem FOREIGN KEY (item_id, problem_id) REFERENCES public.feedback_delivery_problem(item_id, problem_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_delivery_problem
    ADD CONSTRAINT sfk_feedback_delivery_problem_head FOREIGN KEY (item_id, workspace_id) REFERENCES public.item_news_head(item_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.feedback_preference
    ADD CONSTRAINT sfk_feedback_preference_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE public.finding ADD CONSTRAINT uk_finding_workspace UNIQUE (id,workspace_id);

ALTER TABLE ONLY public.feedback_response
    ADD CONSTRAINT sfk_feedback_response_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.mentoring_settings
    ADD CONSTRAINT sfk_mentoring_settings_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mentoring_connection
    ADD CONSTRAINT sfk_mentoring_connection_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY git.commit
    ADD CONSTRAINT sfk_git_commit_git_repository FOREIGN KEY (repository_id) REFERENCES git.repository(id) ON DELETE CASCADE;

ALTER TABLE ONLY git.repository
    ADD CONSTRAINT sfk_git_repository_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY public.host_pairing
    ADD CONSTRAINT sfk_host_pairing_account FOREIGN KEY (organization_id, approved_account_id) REFERENCES public.account(organization_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.identity
    ADD CONSTRAINT sfk_identity_account FOREIGN KEY (organization_id, account_id) REFERENCES public.account(organization_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.identity
    ADD CONSTRAINT sfk_identity_provider FOREIGN KEY (organization_id, server_id) REFERENCES public.integration_server(organization_id, id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.identity_restriction
    ADD CONSTRAINT sfk_identity_restriction_provider FOREIGN KEY (server_id) REFERENCES public.integration_server(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.identity_restriction
    ADD CONSTRAINT sfk_identity_restriction_request FOREIGN KEY (active_request_id) REFERENCES public.person_data_request(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.instance_llm_settings
    ADD CONSTRAINT sfk_instance_llm_settings_updated_by_account FOREIGN KEY (updated_by_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.issued_jwt
    ADD CONSTRAINT sfk_issued_jwt_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.issued_jwt
    ADD CONSTRAINT sfk_issued_jwt_session FOREIGN KEY (session_id) REFERENCES public.client_session(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT sfk_item_event_actor FOREIGN KEY (actor_user_id) REFERENCES public.provider_user(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT sfk_item_event_on_behalf_of FOREIGN KEY (on_behalf_of_user_id) REFERENCES public.provider_user(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT sfk_item_event_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT sfk_item_event_requester FOREIGN KEY (requested_by_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.item_event
    ADD CONSTRAINT sfk_item_event_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.item_news
    ADD CONSTRAINT sfk_item_news_head FOREIGN KEY (item_id, workspace_id) REFERENCES public.item_news_head(item_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.item_news_head
    ADD CONSTRAINT sfk_item_news_head_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.item
    ADD CONSTRAINT sfk_item_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.plan_goal
    ADD CONSTRAINT sfk_plan_goal_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.llm_budget
    ADD CONSTRAINT sfk_llm_budget_workspace FOREIGN KEY (organization_id, workspace_id) REFERENCES public.workspace(organization_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.llm_call_permit
    ADD CONSTRAINT sfk_llm_call_permit_pool FOREIGN KEY (pool_id) REFERENCES public.llm_call_pool(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.llm_model
    ADD CONSTRAINT sfk_llm_model_call_pool FOREIGN KEY (call_pool_id) REFERENCES public.llm_call_pool(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.llm_model_workspace_grant
    ADD CONSTRAINT sfk_llm_model_grant_model FOREIGN KEY (model_id) REFERENCES public.llm_model(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.llm_model_workspace_grant
    ADD CONSTRAINT sfk_llm_model_grant_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.llm_usage_event
    ADD CONSTRAINT sfk_llm_usage_event_payer_account FOREIGN KEY (organization_id, payer_account_id) REFERENCES public.account(organization_id, id) ON DELETE SET NULL (payer_account_id);

ALTER TABLE ONLY public.llm_usage_event
    ADD CONSTRAINT sfk_llm_usage_event_session_account FOREIGN KEY (organization_id, session_account_id) REFERENCES public.account(organization_id, id) ON DELETE SET NULL (session_account_id);

ALTER TABLE ONLY public.llm_usage_event
    ADD CONSTRAINT sfk_llm_usage_event_workspace FOREIGN KEY (organization_id, workspace_id) REFERENCES public.workspace(organization_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.mcp_client_grant
    ADD CONSTRAINT sfk_mcp_client_grant_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.membership
    ADD CONSTRAINT sfk_membership_account FOREIGN KEY (organization_id, account_id) REFERENCES public.account(organization_id, id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.membership
    ADD CONSTRAINT sfk_membership_workspace FOREIGN KEY (organization_id, workspace_id) REFERENCES public.workspace(organization_id, id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.plan_program_person
    ADD CONSTRAINT sfk_plan_program_person_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.plan_step
    ADD CONSTRAINT sfk_plan_step_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.plan_step
    ADD CONSTRAINT sfk_plan_step_program FOREIGN KEY (program_id, workspace_id) REFERENCES public.plan_program(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.plan_program_person
    ADD CONSTRAINT sfk_plan_program_person_program FOREIGN KEY (program_id, workspace_id) REFERENCES public.plan_program(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.plan_program
    ADD CONSTRAINT sfk_plan_program_published_version FOREIGN KEY (id, published_version) REFERENCES public.plan_program_version(program_id, number);

ALTER TABLE ONLY public.plan_program
    ADD CONSTRAINT sfk_plan_program_author FOREIGN KEY (author_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.plan_program_version
    ADD CONSTRAINT sfk_plan_program_version_author FOREIGN KEY (author_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.plan_program_version
    ADD CONSTRAINT sfk_plan_program_version_program FOREIGN KEY (program_id, workspace_id) REFERENCES public.plan_program(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.plan_program
    ADD CONSTRAINT sfk_plan_program_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.notice
    ADD CONSTRAINT sfk_notice_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.notification_subscription
    ADD CONSTRAINT sfk_notification_subscription_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.oauth_state_nonce
    ADD CONSTRAINT sfk_oauth_state_nonce_actor_account FOREIGN KEY (actor_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.oauth_state_nonce
    ADD CONSTRAINT sfk_oauth_state_nonce_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.own_note
    ADD CONSTRAINT sfk_own_note_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.person_data_request
    ADD CONSTRAINT sfk_person_data_request_administrator FOREIGN KEY (administrator_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.person_quiet
    ADD CONSTRAINT sfk_person_quiet_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.person_quiet
    ADD CONSTRAINT sfk_person_quiet_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.problem
    ADD CONSTRAINT sfk_problem_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.problem
    ADD CONSTRAINT sfk_problem_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.provider_credential_pause
    ADD CONSTRAINT sfk_provider_credential_pause_connection_workspace FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY public.provider_credential_pause
    ADD CONSTRAINT sfk_provider_credential_pause_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.provider_event_step
    ADD CONSTRAINT sfk_provider_event_step_event FOREIGN KEY (event_id) REFERENCES public.provider_event(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.provider_event
    ADD CONSTRAINT sfk_provider_event_workspace FOREIGN KEY (organization_id, workspace_id) REFERENCES public.workspace(organization_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY public.provider_resource_operation_owner
    ADD CONSTRAINT sfk_provider_resource_operation_owner_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.provider_resource_operation_owner
    ADD CONSTRAINT sfk_provider_resource_operation_owner_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_check
    ADD CONSTRAINT sfk_result_developer FOREIGN KEY (workspace_id, about_account_id) REFERENCES public.membership(workspace_id, account_id) ON DELETE RESTRICT DEFERRABLE;

ALTER TABLE ONLY public.review_check
    ADD CONSTRAINT sfk_result_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.check_mark
    ADD CONSTRAINT sfk_check_mark_creator FOREIGN KEY (created_by_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.check_mark
    ADD CONSTRAINT sfk_check_mark_remover FOREIGN KEY (removed_by_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.check_mark
    ADD CONSTRAINT sfk_check_mark_result FOREIGN KEY (check_id, workspace_id) REFERENCES public.review_check(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.check_mark
    ADD CONSTRAINT sfk_check_mark_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_check
    ADD CONSTRAINT sfk_result_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_check
    ADD CONSTRAINT sfk_result_workflow FOREIGN KEY (workspace_id, workflow_key, workflow_version_id) REFERENCES public.workflow_version(workspace_id, workflow_key, id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_check
    ADD CONSTRAINT sfk_result_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_assignment
    ADD CONSTRAINT sfk_review_assignment_earlier FOREIGN KEY (workspace_id, earlier_run_id) REFERENCES public.review_assignment(workspace_id, run_id) ON DELETE SET NULL (earlier_run_id);

ALTER TABLE ONLY public.review_assignment
    ADD CONSTRAINT sfk_review_assignment_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE CASCADE;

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

ALTER TABLE ONLY public.review
    ADD CONSTRAINT sfk_review_event FOREIGN KEY (event_id, workspace_id) REFERENCES public.item_event(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_feedback
    ADD CONSTRAINT sfk_review_feedback_account FOREIGN KEY (account_id) REFERENCES public.account(id);

ALTER TABLE ONLY public.review_feedback
    ADD CONSTRAINT sfk_review_feedback_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review
    ADD CONSTRAINT sfk_review_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_item_copied_identity
    ADD CONSTRAINT sfk_review_item_copied_identity_member FOREIGN KEY (review_id, practice_id, item_id, workspace_id) REFERENCES public.review_item(review_id, practice_id, item_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_item
    ADD CONSTRAINT sfk_review_item_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_item
    ADD CONSTRAINT sfk_review_item_practice FOREIGN KEY (review_id, practice_id, workspace_id) REFERENCES public.review_practice(review_id, practice_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_item
    ADD CONSTRAINT sfk_review_item_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_occasion
    ADD CONSTRAINT sfk_review_occasion_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_person
    ADD CONSTRAINT sfk_review_person_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_person
    ADD CONSTRAINT sfk_review_person_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_practice
    ADD CONSTRAINT sfk_review_practice_review FOREIGN KEY (review_id, workspace_id) REFERENCES public.review(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_practice
    ADD CONSTRAINT sfk_review_practice_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review
    ADD CONSTRAINT sfk_review_requester FOREIGN KEY (requested_by_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.review
    ADD CONSTRAINT sfk_review_runtime_manifest FOREIGN KEY (workspace_id, runtime_manifest_id) REFERENCES public.artifact(workspace_id, id);

ALTER TABLE ONLY public.review
    ADD CONSTRAINT sfk_review_saved_case FOREIGN KEY (saved_case_id, workspace_id, requested_by_id) REFERENCES public.evaluation_case(id, workspace_id, account_id) ON DELETE SET NULL (saved_case_id);

ALTER TABLE ONLY public.review_schedule
    ADD CONSTRAINT sfk_review_schedule_creator FOREIGN KEY (created_by_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.review_schedule
    ADD CONSTRAINT sfk_review_schedule_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_scope_repository
    ADD CONSTRAINT sfk_review_scope_repository_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_scope_repository
    ADD CONSTRAINT sfk_review_scope_repository_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.review_settings
    ADD CONSTRAINT sfk_review_settings_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_target
    ADD CONSTRAINT sfk_review_target_assignment FOREIGN KEY (workspace_id, review_id, run_id) REFERENCES public.review_assignment(workspace_id, review_id, run_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.review_target
    ADD CONSTRAINT sfk_review_target_result FOREIGN KEY (check_id, workspace_id) REFERENCES public.review_check(id, workspace_id) ON DELETE SET NULL (check_id);

ALTER TABLE ONLY public.review
    ADD CONSTRAINT sfk_review_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.run_event
    ADD CONSTRAINT sfk_run_event_assignment FOREIGN KEY (workspace_id, run_id) REFERENCES public.review_assignment(workspace_id, run_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.send_intent
    ADD CONSTRAINT sfk_send_intent_head FOREIGN KEY (item_id, workspace_id) REFERENCES public.item_news_head(item_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.send_intent
    ADD CONSTRAINT sfk_send_intent_settled_by FOREIGN KEY (settled_by) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.send_pass
    ADD CONSTRAINT sfk_send_pass_head FOREIGN KEY (item_id, workspace_id) REFERENCES public.item_news_head(item_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.session
    ADD CONSTRAINT sfk_session_account FOREIGN KEY (account_id) REFERENCES public.account(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.session_item_read
    ADD CONSTRAINT sfk_session_item_read_head FOREIGN KEY (item_id, workspace_id) REFERENCES public.item_news_head(item_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.session_person
    ADD CONSTRAINT sfk_session_person_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.session
    ADD CONSTRAINT sfk_session_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.finding
    ADD CONSTRAINT sfk_finding_problem FOREIGN KEY (problem_id, workspace_id) REFERENCES public.problem(id, workspace_id);

ALTER TABLE ONLY public.finding
    ADD CONSTRAINT sfk_finding_result FOREIGN KEY (check_id, workspace_id) REFERENCES public.review_check(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_sync_state
    ADD CONSTRAINT sfk_sync_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY public.sync_job
    ADD CONSTRAINT sfk_sync_job_connection_workspace FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id);

ALTER TABLE ONLY public.sync_job
    ADD CONSTRAINT sfk_sync_job_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);


ALTER TABLE ONLY public.provider_user
    ADD CONSTRAINT sfk_provider_user_server FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE ONLY public.workflow_decision
    ADD CONSTRAINT sfk_workflow_decision_admin FOREIGN KEY (admin_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.workflow_decision
    ADD CONSTRAINT sfk_workflow_decision_head FOREIGN KEY (workspace_id, workflow_key) REFERENCES public.workflow_head(workspace_id, workflow_key) ON DELETE CASCADE;

ALTER TABLE ONLY public.workflow_head
    ADD CONSTRAINT sfk_workflow_head_active FOREIGN KEY (workspace_id, workflow_key, active_version_id) REFERENCES public.workflow_version(workspace_id, workflow_key, id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workflow_head
    ADD CONSTRAINT sfk_workflow_head_draft FOREIGN KEY (workspace_id, workflow_key, draft_version_id) REFERENCES public.workflow_version(workspace_id, workflow_key, id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workflow_head
    ADD CONSTRAINT sfk_workflow_head_off FOREIGN KEY (workspace_id, workflow_key, off_version_id) REFERENCES public.workflow_version(workspace_id, workflow_key, id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workflow_head
    ADD CONSTRAINT sfk_workflow_head_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workflow_version
    ADD CONSTRAINT sfk_workflow_version_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workspace_join_link
    ADD CONSTRAINT sfk_workspace_join_link_workspace_id FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_model_assignment
    ADD CONSTRAINT sfk_workspace_model_assignment_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_model_assignment
    ADD CONSTRAINT sfk_workspace_model_assignment_workspace_model_scope FOREIGN KEY (workspace_model_id, workspace_id) REFERENCES public.workspace_llm_model(id, workspace_id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workspace_namespace_erasure_connection
    ADD CONSTRAINT sfk_workspace_namespace_erasure_connection_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace
    ADD CONSTRAINT sfk_workspace_personal_account FOREIGN KEY (organization_id, personal_account_id) REFERENCES public.account(organization_id, id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.workspace_sync_state
    ADD CONSTRAINT sfk_workspace_sync_state_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_llm_connection
    ADD CONSTRAINT sfk_ws_llm_connection_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_llm_model
    ADD CONSTRAINT sfk_ws_llm_model_call_pool FOREIGN KEY (call_pool_id) REFERENCES public.llm_call_pool(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.workspace_llm_model
    ADD CONSTRAINT sfk_ws_llm_model_connection_scope FOREIGN KEY (connection_id, workspace_id) REFERENCES public.workspace_llm_connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.workspace_llm_model
    ADD CONSTRAINT sfk_ws_llm_model_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id) ON DELETE CASCADE;

ALTER TABLE ONLY slack.channel_consent_event
    ADD CONSTRAINT sfk_slack_channel_consent_event_actor FOREIGN KEY (actor_account_id) REFERENCES public.account(id) ON DELETE SET NULL;

ALTER TABLE ONLY slack.channel_consent_event
    ADD CONSTRAINT sfk_slack_channel_consent_event_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY slack.channel_member
    ADD CONSTRAINT sfk_slack_channel_member_channel FOREIGN KEY (workspace_id, connection_id, slack_team_id, slack_channel_id) REFERENCES slack.channel(workspace_id, connection_id, slack_team_id, slack_channel_id) ON DELETE CASCADE;

ALTER TABLE ONLY slack.message
    ADD CONSTRAINT sfk_slack_message_author FOREIGN KEY (workspace_id, author_account_id) REFERENCES public.membership(workspace_id, account_id) ON DELETE SET NULL (author_account_id);

ALTER TABLE ONLY slack.message
    ADD CONSTRAINT sfk_slack_message_monitor FOREIGN KEY (workspace_id, connection_id, slack_team_id, slack_channel_id) REFERENCES slack.channel(workspace_id, connection_id, slack_team_id, slack_channel_id);

ALTER TABLE ONLY slack.message
    ADD CONSTRAINT sfk_slack_message_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY slack.channel
    ADD CONSTRAINT sfk_slack_monitor_connection FOREIGN KEY (workspace_id, connection_id, server_id) REFERENCES public.connection(workspace_id, id, server_id);

ALTER TABLE ONLY slack.channel
    ADD CONSTRAINT sfk_slack_monitored_channel_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY slack.participant_consent
    ADD CONSTRAINT sfk_slack_participant_consent_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

ALTER TABLE ONLY slack.direct_message_grant
    ADD CONSTRAINT sfk_slack_direct_message_grant_member FOREIGN KEY (account_id, workspace_id) REFERENCES public.membership(account_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY slack.direct_message_grant
    ADD CONSTRAINT sfk_slack_direct_message_grant_connection FOREIGN KEY (connection_id, workspace_id) REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE;

ALTER TABLE ONLY slack.thread
    ADD CONSTRAINT sfk_slack_thread_monitor FOREIGN KEY (workspace_id, connection_id, slack_team_id, slack_channel_id) REFERENCES slack.channel(workspace_id, connection_id, slack_team_id, slack_channel_id);

ALTER TABLE ONLY slack.thread
    ADD CONSTRAINT sfk_slack_thread_workspace FOREIGN KEY (workspace_id) REFERENCES public.workspace(id);

CREATE POLICY organization_owner ON github.workspace_organization TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE github.repository_access ENABLE ROW LEVEL SECURITY;

CREATE POLICY resource_reader_owner ON github.repository_access TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE github.workspace_organization ENABLE ROW LEVEL SECURITY;

ALTER TABLE gitlab.connected_project ENABLE ROW LEVEL SECURITY;

CREATE POLICY connected_project_owner ON gitlab.connected_project TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE gitlab.item_retry ENABLE ROW LEVEL SECURITY;

CREATE POLICY item_retry_owner ON gitlab.item_retry TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE gitlab.project_access ENABLE ROW LEVEL SECURITY;

CREATE POLICY project_access_owner ON gitlab.project_access TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE gitlab.stopped_project ENABLE ROW LEVEL SECURITY;

CREATE POLICY stopped_project_owner ON gitlab.stopped_project TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE gitlab.workspace_group ENABLE ROW LEVEL SECURITY;

CREATE POLICY workspace_group_owner ON gitlab.workspace_group TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE gitlab.workspace_group_settings ENABLE ROW LEVEL SECURITY;

CREATE POLICY workspace_group_settings_owner ON gitlab.workspace_group_settings TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.account_export ENABLE ROW LEVEL SECURITY;

CREATE POLICY account_export_owner ON public.account_export TO hephaestus_app USING ((account_id = (SELECT public.required_account()))) WITH CHECK ((account_id = (SELECT public.required_account())));

ALTER TABLE public.artifact ENABLE ROW LEVEL SECURITY;

ALTER TABLE public.artifact_dependency ENABLE ROW LEVEL SECURITY;

CREATE POLICY artifact_dependency_owner ON public.artifact_dependency TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.board_feedback ENABLE ROW LEVEL SECURITY;

CREATE POLICY board_feedback_owner ON public.board_feedback TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.board_feedback_source ENABLE ROW LEVEL SECURITY;

CREATE POLICY board_feedback_source_owner ON public.board_feedback_source TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.evaluation_case ENABLE ROW LEVEL SECURITY;

CREATE POLICY evaluation_case_owner ON public.evaluation_case TO hephaestus_app USING ((account_id = (SELECT public.required_account()))) WITH CHECK ((account_id = (SELECT public.required_account())));


ALTER TABLE public.workflow_conversation ENABLE ROW LEVEL SECURITY;

CREATE POLICY workflow_conversation_owner ON public.workflow_conversation TO hephaestus_app USING ((account_id = (SELECT public.required_account()))) WITH CHECK ((account_id = (SELECT public.required_account())));

ALTER TABLE public.captured_version ENABLE ROW LEVEL SECURITY;

CREATE POLICY captured_version_owner ON public.captured_version TO hephaestus_app USING ((account_id = (SELECT public.required_account()))) WITH CHECK ((account_id = (SELECT public.required_account())));

ALTER TABLE public.captured_work ENABLE ROW LEVEL SECURITY;

CREATE POLICY captured_work_owner ON public.captured_work TO hephaestus_app
    USING (workspace_id = (SELECT public.workspace_or_account())) WITH CHECK (workspace_id = (SELECT public.workspace_or_account()));
-- The sender reads what they sent, in the export and before they delete it. A version refuses a caller without an
-- account, so a workspace alone must not read one.
CREATE POLICY captured_work_sender ON public.captured_work FOR SELECT TO hephaestus_app
    USING (CASE WHEN (SELECT public.current_owner_account()) IS NULL THEN false ELSE EXISTS (
        SELECT FROM public.captured_version v WHERE v.workspace_id = captured_work.workspace_id
            AND v.work_id = captured_work.id AND v.account_id = (SELECT public.current_owner_account())) END);

ALTER TABLE public.case_expectation ENABLE ROW LEVEL SECURITY;

CREATE POLICY case_expectation_owner ON public.case_expectation TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.connection_webhook ENABLE ROW LEVEL SECURITY;

CREATE POLICY connection_webhook_owner ON public.connection_webhook TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.connection_webhook_registration ENABLE ROW LEVEL SECURITY;

CREATE POLICY connection_webhook_registration_owner ON public.connection_webhook_registration TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.evidence ENABLE ROW LEVEL SECURITY;

CREATE POLICY evidence_owner ON public.evidence TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.feedback_delivery ENABLE ROW LEVEL SECURITY;

ALTER TABLE public.feedback_delivery_ended_session ENABLE ROW LEVEL SECURITY;

CREATE POLICY feedback_delivery_ended_session_owner ON public.feedback_delivery_ended_session TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

CREATE POLICY feedback_delivery_owner ON public.feedback_delivery TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.feedback_delivery_problem ENABLE ROW LEVEL SECURITY;

CREATE POLICY feedback_delivery_problem_owner ON public.feedback_delivery_problem TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.feedback_preference ENABLE ROW LEVEL SECURITY;

CREATE POLICY feedback_preference_owner ON public.feedback_preference TO hephaestus_app USING ((account_id = (SELECT public.required_account()))) WITH CHECK ((account_id = (SELECT public.required_account())));

ALTER TABLE public.mentoring_settings ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentoring_settings_owner ON public.mentoring_settings TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.mentoring_connection ENABLE ROW LEVEL SECURITY;

CREATE POLICY mentoring_connection_owner ON public.mentoring_connection TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.item_connection ENABLE ROW LEVEL SECURITY;

CREATE POLICY item_connection_owner ON public.item_connection TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.item_news ENABLE ROW LEVEL SECURITY;

ALTER TABLE public.item_news_head ENABLE ROW LEVEL SECURITY;

CREATE POLICY item_news_head_owner ON public.item_news_head TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

CREATE POLICY item_news_owner ON public.item_news TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.plan_goal ENABLE ROW LEVEL SECURITY;

CREATE POLICY plan_goal_owner ON public.plan_goal TO hephaestus_app USING ((account_id = (SELECT public.required_account()))) WITH CHECK ((account_id = (SELECT public.required_account())));

ALTER TABLE public.llm_budget ENABLE ROW LEVEL SECURITY;

-- A step of a workspace also reads the limits of its organization and of the installation, which have no workspace.
CREATE POLICY llm_budget_owner ON public.llm_budget TO hephaestus_app
    USING (workspace_id IS NULL OR workspace_id = (SELECT public.workspace_or_none()))
    WITH CHECK (workspace_id IS NULL OR workspace_id = (SELECT public.workspace_or_none()));

ALTER TABLE public.plan_program ENABLE ROW LEVEL SECURITY;

CREATE POLICY plan_program_owner ON public.plan_program TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.plan_program_person ENABLE ROW LEVEL SECURITY;

ALTER TABLE public.plan_step ENABLE ROW LEVEL SECURITY;

CREATE POLICY plan_step_owner ON public.plan_step TO hephaestus_app USING ((account_id = (SELECT public.required_account()))) WITH CHECK ((account_id = (SELECT public.required_account())));

CREATE POLICY plan_program_person_owner ON public.plan_program_person TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.plan_program_version ENABLE ROW LEVEL SECURITY;

CREATE POLICY plan_program_version_owner ON public.plan_program_version TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.notice ENABLE ROW LEVEL SECURITY;

CREATE POLICY notice_owner ON public.notice TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.own_note ENABLE ROW LEVEL SECURITY;

CREATE POLICY own_note_owner ON public.own_note TO hephaestus_app USING ((account_id = (SELECT public.required_account()))) WITH CHECK ((account_id = (SELECT public.required_account())));

ALTER TABLE public.person_quiet ENABLE ROW LEVEL SECURITY;

CREATE POLICY person_quiet_owner ON public.person_quiet TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.problem ENABLE ROW LEVEL SECURITY;

CREATE POLICY problem_owner ON public.problem TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.review_assignment ENABLE ROW LEVEL SECURITY;

CREATE POLICY review_assignment_owner ON public.review_assignment TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.review_feedback ENABLE ROW LEVEL SECURITY;

CREATE POLICY review_feedback_owner ON public.review_feedback TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.review_occasion ENABLE ROW LEVEL SECURITY;

CREATE POLICY review_occasion_owner ON public.review_occasion TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.review_person ENABLE ROW LEVEL SECURITY;

CREATE POLICY review_person_erase ON public.review_person FOR DELETE TO hephaestus_app USING ((account_id = (SELECT public.required_account())));

CREATE POLICY review_person_plan ON public.review_person FOR INSERT TO hephaestus_app WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

CREATE POLICY review_person_read ON public.review_person FOR SELECT TO hephaestus_app USING (((workspace_id = (SELECT public.workspace_or_account())) OR (account_id = (SELECT public.current_owner_account()))));

ALTER TABLE public.review_settings ENABLE ROW LEVEL SECURITY;

CREATE POLICY review_settings_owner ON public.review_settings TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.review_target ENABLE ROW LEVEL SECURITY;

CREATE POLICY review_target_owner ON public.review_target TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.run_event ENABLE ROW LEVEL SECURITY;

CREATE POLICY run_event_owner ON public.run_event TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.send_intent ENABLE ROW LEVEL SECURITY;

CREATE POLICY send_intent_owner ON public.send_intent TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.send_pass ENABLE ROW LEVEL SECURITY;

CREATE POLICY send_pass_owner ON public.send_pass TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.session ENABLE ROW LEVEL SECURITY;

ALTER TABLE public.session_item_read ENABLE ROW LEVEL SECURITY;

CREATE POLICY session_item_read_owner ON public.session_item_read TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

CREATE POLICY session_owner ON public.session TO hephaestus_app USING ((((workspace_id = (SELECT public.workspace_or_account())) AND (public.current_owner_board() IS NULL)) OR (account_id = (SELECT public.current_owner_account())))) WITH CHECK ((((workspace_id = (SELECT public.workspace_or_account())) AND (public.current_owner_board() IS NULL)) OR (account_id = (SELECT public.current_owner_account()))));

ALTER TABLE public.session_person ENABLE ROW LEVEL SECURITY;

CREATE POLICY session_person_owner ON public.session_person TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.finding ENABLE ROW LEVEL SECURITY;

CREATE POLICY finding_owner ON public.finding TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.workflow_decision ENABLE ROW LEVEL SECURITY;

CREATE POLICY workflow_decision_owner ON public.workflow_decision TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.workflow_head ENABLE ROW LEVEL SECURITY;

CREATE POLICY workflow_head_owner ON public.workflow_head TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.workflow_version ENABLE ROW LEVEL SECURITY;

CREATE POLICY workflow_version_owner ON public.workflow_version TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.workspace_join_link ENABLE ROW LEVEL SECURITY;

CREATE POLICY workspace_join_link_owner ON public.workspace_join_link TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.workspace_sync_state ENABLE ROW LEVEL SECURITY;

CREATE POLICY workspace_sync_state_owner ON public.workspace_sync_state TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE slack.channel_member ENABLE ROW LEVEL SECURITY;

CREATE POLICY slack_channel_member_owner ON slack.channel_member TO hephaestus_app USING ((workspace_id = (SELECT public.workspace_or_person()))) WITH CHECK ((workspace_id = (SELECT public.workspace_or_person())));

CREATE POLICY slack_channel_member_person_erasure ON slack.channel_member FOR DELETE TO hephaestus_app USING ((((slack_team_id)::text, (slack_user_id)::text) IN ( SELECT u.slack_team_id,
    u.slack_user_id
   FROM public.current_owner_slack_users() u(slack_team_id, slack_user_id))));

CREATE POLICY slack_channel_member_person_read ON slack.channel_member FOR SELECT TO hephaestus_app USING ((((slack_team_id)::text, (slack_user_id)::text) IN ( SELECT u.slack_team_id,
    u.slack_user_id
   FROM public.current_owner_slack_users() u(slack_team_id, slack_user_id))));

-- Erasure can delete one membership without permission to edit the channel or connection.
CREATE FUNCTION slack.invalidate_members() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    IF TG_TABLE_NAME='channel_member' THEN
        UPDATE slack.channel SET members_complete=false
        WHERE workspace_id=OLD.workspace_id AND connection_id=OLD.connection_id AND slack_team_id=OLD.slack_team_id
            AND slack_channel_id=OLD.slack_channel_id AND members_complete;
    ELSE
        UPDATE slack.channel SET team_members_complete=false
        WHERE workspace_id=OLD.workspace_id AND connection_id=OLD.connection_id AND slack_team_id=OLD.slack_team_id
            AND team_members_complete;
    END IF;
    RETURN NULL;
END $$;

REVOKE ALL ON FUNCTION slack.invalidate_members() FROM PUBLIC, hephaestus_app;
CREATE TRIGGER invalidate_members AFTER DELETE ON slack.channel_member
    FOR EACH ROW EXECUTE FUNCTION slack.invalidate_members();
CREATE TRIGGER invalidate_members AFTER DELETE ON slack.team_member
    FOR EACH ROW EXECUTE FUNCTION slack.invalidate_members();

ALTER TABLE slack.team_member ENABLE ROW LEVEL SECURITY;

CREATE POLICY slack_team_member_owner ON slack.team_member TO hephaestus_app USING ((workspace_id = (SELECT public.workspace_or_person()))) WITH CHECK ((workspace_id = (SELECT public.workspace_or_person())));

CREATE POLICY slack_team_member_person_erasure ON slack.team_member FOR DELETE TO hephaestus_app USING ((((slack_team_id)::text, (slack_user_id)::text) IN ( SELECT u.slack_team_id,
    u.slack_user_id
   FROM public.current_owner_slack_users() u(slack_team_id, slack_user_id))));

CREATE POLICY slack_team_member_person_read ON slack.team_member FOR SELECT TO hephaestus_app USING ((((slack_team_id)::text, (slack_user_id)::text) IN ( SELECT u.slack_team_id,
    u.slack_user_id
   FROM public.current_owner_slack_users() u(slack_team_id, slack_user_id))));

GRANT USAGE ON SCHEMA git TO hephaestus_app;

GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA git TO hephaestus_app;

GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA git TO hephaestus_app;

GRANT USAGE ON SCHEMA github TO hephaestus_app;

GRANT USAGE ON SCHEMA gitlab TO hephaestus_app;

GRANT USAGE ON SCHEMA outline TO hephaestus_app;

GRANT USAGE ON SCHEMA slack TO hephaestus_app;


REVOKE ALL ON FUNCTION github.comment_keeps_authored_text_erased() FROM PUBLIC;
GRANT ALL ON FUNCTION github.comment_keeps_authored_text_erased() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.end_listings_of_deleted_repository() FROM PUBLIC;

REVOKE ALL ON FUNCTION github.end_proof_of_replaced_repository() FROM PUBLIC;
GRANT ALL ON FUNCTION github.end_proof_of_replaced_repository() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.end_repository_listings(p_provider bigint, p_native bigint) FROM PUBLIC;
GRANT ALL ON FUNCTION github.end_repository_listings(p_provider bigint, p_native bigint) TO hephaestus_app;

REVOKE ALL ON FUNCTION github.erase_repository_readers(identities jsonb) FROM PUBLIC;
GRANT ALL ON FUNCTION github.erase_repository_readers(identities jsonb) TO hephaestus_app;

REVOKE ALL ON FUNCTION github.forget_readers_after_transfer() FROM PUBLIC;

REVOKE ALL ON FUNCTION github.forget_readers_of_repositories(p_repository_ids bigint[], p_user_ids bigint[]) FROM PUBLIC;
GRANT ALL ON FUNCTION github.forget_readers_of_repositories(p_repository_ids bigint[], p_user_ids bigint[]) TO hephaestus_app;

REVOKE ALL ON FUNCTION github.forget_removed_collaborator() FROM PUBLIC;
GRANT ALL ON FUNCTION github.forget_removed_collaborator() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.forget_removed_organization_member() FROM PUBLIC;
GRANT ALL ON FUNCTION github.forget_removed_organization_member() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.forget_removed_team_access() FROM PUBLIC;
GRANT ALL ON FUNCTION github.forget_removed_team_access() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.forget_removed_team_member() FROM PUBLIC;
GRANT ALL ON FUNCTION github.forget_removed_team_member() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.forget_repository_reader(p_provider bigint, p_repositories bigint[], p_reader bigint) FROM PUBLIC;
GRANT ALL ON FUNCTION github.forget_repository_reader(p_provider bigint, p_repositories bigint[], p_reader bigint) TO hephaestus_app;

REVOKE ALL ON FUNCTION github.invalidate_activity_listing() FROM PUBLIC;
GRANT ALL ON FUNCTION github.invalidate_activity_listing() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.milestone_keeps_authored_text_erased() FROM PUBLIC;
GRANT ALL ON FUNCTION github.milestone_keeps_authored_text_erased() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.move_connected_repositories(p_provider bigint, p_native bigint, p_from text) FROM PUBLIC;
GRANT ALL ON FUNCTION github.move_connected_repositories(p_provider bigint, p_native bigint, p_from text) TO hephaestus_app;

REVOKE ALL ON FUNCTION github.narrow_connected_repositories(p_server_id bigint, p_native_id bigint) FROM PUBLIC;
GRANT ALL ON FUNCTION github.narrow_connected_repositories(p_server_id bigint, p_native_id bigint) TO hephaestus_app;

REVOKE ALL ON FUNCTION github.narrow_connections_of_repository() FROM PUBLIC;
GRANT ALL ON FUNCTION github.narrow_connections_of_repository() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.number_names_one_thing() FROM PUBLIC;
GRANT ALL ON FUNCTION github.number_names_one_thing() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.record_repository_proof_change() FROM PUBLIC;
GRANT ALL ON FUNCTION github.record_repository_proof_change() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.record_repository_proof_change_time() FROM PUBLIC;
GRANT ALL ON FUNCTION github.record_repository_proof_change_time() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.record_repository_proof_generation_time() FROM PUBLIC;
GRANT ALL ON FUNCTION github.record_repository_proof_generation_time() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.repository_reader_keys(identities jsonb) FROM PUBLIC;
GRANT ALL ON FUNCTION github.repository_reader_keys(identities jsonb) TO hephaestus_app;

REVOKE ALL ON FUNCTION github.review_comment_keeps_authored_text_erased() FROM PUBLIC;
GRANT ALL ON FUNCTION github.review_comment_keeps_authored_text_erased() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.review_keeps_authored_text_erased() FROM PUBLIC;
GRANT ALL ON FUNCTION github.review_keeps_authored_text_erased() TO hephaestus_app;

REVOKE ALL ON FUNCTION github.settle_repository_proofs(p_workspace bigint, p_monitor bigint, p_connection bigint) FROM PUBLIC;
GRANT ALL ON FUNCTION github.settle_repository_proofs(p_workspace bigint, p_monitor bigint, p_connection bigint) TO hephaestus_app;

REVOKE ALL ON FUNCTION github.store_repository_observation(p_workspace bigint, p_connection bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_observation text, p_visibility text, p_patch jsonb, p_current_access boolean, p_access_changed_at timestamp with time zone, p_public_proves_access boolean) FROM PUBLIC;
GRANT ALL ON FUNCTION github.store_repository_observation(p_workspace bigint, p_connection bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_observation text, p_visibility text, p_patch jsonb, p_current_access boolean, p_access_changed_at timestamp with time zone, p_public_proves_access boolean) TO hephaestus_app;

REVOKE ALL ON FUNCTION github.store_repository_readers(p_workspace bigint, p_connection bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_outcome text, p_readers bigint[]) FROM PUBLIC;
GRANT ALL ON FUNCTION github.store_repository_readers(p_workspace bigint, p_connection bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_outcome text, p_readers bigint[]) TO hephaestus_app;

REVOKE ALL ON FUNCTION github.work_keeps_authored_text_erased() FROM PUBLIC;
GRANT ALL ON FUNCTION github.work_keeps_authored_text_erased() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.connections_of_project(p_provider bigint, p_native bigint) FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.connections_of_project(p_provider bigint, p_native bigint) TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.end_listings_of_deleted_project() FROM PUBLIC;

REVOKE ALL ON FUNCTION gitlab.end_proof_of_replaced_project() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.end_proof_of_replaced_project() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.erase_project_readers(identities jsonb) FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.erase_project_readers(identities jsonb) TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.forget_project_readers(p_provider bigint, p_projects bigint[], p_readers bigint[]) FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.forget_project_readers(p_provider bigint, p_projects bigint[], p_readers bigint[]) TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.forget_readers_after_move() FROM PUBLIC;

REVOKE ALL ON FUNCTION gitlab.forget_readers_of_projects(p_project_ids bigint[], p_user_ids bigint[]) FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.forget_readers_of_projects(p_project_ids bigint[], p_user_ids bigint[]) TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.forget_removed_group_members() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.forget_removed_group_members() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.forget_removed_project_members() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.forget_removed_project_members() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.group_takes_its_members_along() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.group_takes_its_members_along() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.merge_request_keeps_authored_text_erased() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.merge_request_keeps_authored_text_erased() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.merge_user_skips_erased_user() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.merge_user_skips_erased_user() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.milestone_keeps_authored_text_erased() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.milestone_keeps_authored_text_erased() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.move_connected_projects(p_provider bigint, p_native bigint, p_from text) FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.move_connected_projects(p_provider bigint, p_native bigint, p_from text) TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.namespace_of(path text) FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.namespace_of(path text) TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.narrow_connected_projects(p_server_id bigint, p_native_id bigint) FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.narrow_connected_projects(p_server_id bigint, p_native_id bigint) TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.narrow_connections_of_project() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.narrow_connections_of_project() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.note_keeps_authored_text_erased() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.note_keeps_authored_text_erased() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.project_reader_keys(identities jsonb) FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.project_reader_keys(identities jsonb) TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.projects_given_by_group(p_group bigint, p_user_ids bigint[]) FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.projects_given_by_group(p_group bigint, p_user_ids bigint[]) TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.record_project_proof_change() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.record_project_proof_change() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.record_project_proof_change_time() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.record_project_proof_change_time() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.record_project_proof_generation_time() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.record_project_proof_generation_time() TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.settle_project_proofs(p_workspace bigint, p_monitor bigint, p_connection bigint) FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.settle_project_proofs(p_workspace bigint, p_monitor bigint, p_connection bigint) TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.store_project_observation(p_workspace bigint, p_connection bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_observation text, p_visibility text, p_patch jsonb, p_current_access boolean, p_access_changed_at timestamp with time zone, p_public_proves_access boolean) FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.store_project_observation(p_workspace bigint, p_connection bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_observation text, p_visibility text, p_patch jsonb, p_current_access boolean, p_access_changed_at timestamp with time zone, p_public_proves_access boolean) TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.store_project_readers(p_workspace bigint, p_connection bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_outcome text, p_readers bigint[]) FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.store_project_readers(p_workspace bigint, p_connection bigint, p_provider bigint, p_native bigint, p_monitor bigint, p_generation bigint, p_observed_at timestamp with time zone, p_outcome text, p_readers bigint[]) TO hephaestus_app;

REVOKE ALL ON FUNCTION gitlab.work_keeps_authored_text_erased() FROM PUBLIC;
GRANT ALL ON FUNCTION gitlab.work_keeps_authored_text_erased() TO hephaestus_app;

REVOKE ALL ON FUNCTION public.evaluation_owners() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.evaluation_case_reviews(cases uuid[]) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.captured_version_facts(workspace bigint, works bigint[], versions uuid[], row_lock text) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.claim_person_plan_rows(p_unclaimed bigint, p_claimed bigint) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.connection_webhook_holders(p_target text, p_native_id text) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.connection_webhook_recorded() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.delete_board_feedback_of_source() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.delete_workflows(p_workspace bigint) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.due_review_occasions(due timestamp with time zone, expired timestamp with time zone, retired timestamp with time zone, enabled boolean, max_rows integer, skip_rows integer) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.erase_evaluation_cases(ws bigint, cases uuid[]) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.erase_evaluation_case_sources(ws bigint, kinds text, items bigint[]) FROM PUBLIC;


REVOKE ALL ON FUNCTION public.erase_person_programs() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.erase_person_plan_rows(p_table text) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.erase_person_review_feedback() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.erase_person_workflow_decisions() FROM PUBLIC;

REVOKE ALL ON FUNCTION git.repository_gives_its_id() FROM PUBLIC;

REVOKE ALL ON FUNCTION git.repository_goes_with_its_tool() FROM PUBLIC;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.comment TO hephaestus_app;

REVOKE ALL ON FUNCTION public.llm_adjust_charges() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.llm_record_charges() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.llm_workspace_budgets(p_workspace bigint, lock_purse text) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.maintain_auth_event_partitions() FROM PUBLIC;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.milestone TO hephaestus_app;

REVOKE ALL ON FUNCTION public.oldest_open_question() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.oldest_review_wake() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.own_programs(p_workspace bigint, p_held uuid) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.person_evaluation_cases(person_account bigint, people jsonb, repositories bigint[], roles jsonb) FROM PUBLIC;


REVOKE ALL ON FUNCTION public.person_programs() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.person_plan_rows(p_table text) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.person_resting_comments(p_writers text[], p_looked text[]) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.hold_person_resting_comments(p_writers text[], p_looked text[]) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.erase_person_resting_comments(p_writers text[]) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.person_review_feedback() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.person_row_sweep(rule text, subject_id bigint, other_id bigint, cutoff timestamp with time zone) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.plan_text_names(x text, people text[]) FROM PUBLIC;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.review TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.review_comment TO hephaestus_app;

REVOKE ALL ON FUNCTION public.reassign_review_people(claimed bigint, unclaimed bigint) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.record_review_feedback(p_workspace bigint, p_review uuid, p_audience character varying, p_account bigint, p_state character varying, p_reason character varying, may_create boolean) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.recorded_review_occasions(event_keys uuid[]) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.review_people(ws bigint, review_key uuid) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.settled_review_occasions(ws bigint, work_id bigint, event_keys uuid[]) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.take_sessions(rule text, subject_id bigint, other_id bigint) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.unfinished_review_occasions(workspace_ids bigint[], lapse interval, enabled boolean) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.mentoring_switches(p_workspace bigint, p_connection bigint) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.workspace_review_scope(p_workspace bigint) FROM PUBLIC;

REVOKE ALL ON FUNCTION public.workspaces_with_quiet_over(p_now timestamp with time zone) FROM PUBLIC;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.connected_repository TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.deleted_item TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.issue TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.issue_assignee TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.issue_label TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.issue_type TO hephaestus_app;

GRANT ALL ON SEQUENCE github.issue_type_id_seq TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.repository TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.pull_request TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.requested_reviewer TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.requested_team TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.pull_request_assignee TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.label TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.organization TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.organization_member TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.commit TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.pull_request_commit TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.pull_request_label TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.status_check_rollup_context TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.repository_access TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.repository_collaborator TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.repository_proof TO hephaestus_app;

GRANT ALL ON SEQUENCE github.resource_reader_id_seq TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.review_thread TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.team TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.team_member TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.team_repository TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.webhook_redelivery_position TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.workspace_organization TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE github.workspace_team TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.approval TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.connected_project TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.deleted_item TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.discussion TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab."group" TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.group_member TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.issue TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.issue_assignee TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.issue_label TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.project TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.merge_request TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.note TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.reviewer TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.merge_request_assignee TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.item_retry TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.label TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.merge_request_commit TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.merge_request_label TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.pipeline_job TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.pipeline_test_suite TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.milestone TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.project_access TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.project_member TO hephaestus_app;

GRANT SELECT ON TABLE gitlab.project_proof TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.stopped_project TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.workspace_group TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE gitlab.workspace_group_settings TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE outline.collection TO hephaestus_app;

GRANT ALL ON SEQUENCE outline.collection_id_seq TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE outline.document TO hephaestus_app;

GRANT ALL ON SEQUENCE outline.document_id_seq TO hephaestus_app;

REVOKE ALL ON TABLE public.evaluation_case FROM hephaestus_app;
GRANT SELECT,INSERT,DELETE ON TABLE public.evaluation_case TO hephaestus_app;

GRANT UPDATE(note) ON TABLE public.evaluation_case TO hephaestus_app;

GRANT UPDATE(note_edited_at) ON TABLE public.evaluation_case TO hephaestus_app;

GRANT UPDATE(runtime_case) ON TABLE public.evaluation_case TO hephaestus_app;

REVOKE UPDATE ON public.item FROM hephaestus_app;
GRANT UPDATE(removed_at) ON public.item TO hephaestus_app;

REVOKE ALL ON TABLE public.privacy_journal_backup_horizon FROM hephaestus_app;
GRANT SELECT,INSERT ON TABLE public.privacy_journal_backup_horizon TO hephaestus_backup_reporter;
GRANT SELECT ON TABLE public.privacy_journal_backup_horizon TO hephaestus_app;

GRANT UPDATE(observed_at) ON TABLE public.privacy_journal_backup_horizon TO hephaestus_backup_reporter;

GRANT UPDATE(oldest_backup_at) ON TABLE public.privacy_journal_backup_horizon TO hephaestus_backup_reporter;

REVOKE ALL ON TABLE public.review_person FROM hephaestus_app;
GRANT SELECT,INSERT,DELETE ON TABLE public.review_person TO hephaestus_app;

REVOKE ALL ON TABLE public.workflow_decision FROM hephaestus_app;
GRANT SELECT,INSERT ON TABLE public.workflow_decision TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE slack.channel TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE slack.channel_consent_event TO hephaestus_app;

GRANT ALL ON SEQUENCE slack.channel_consent_event_id_seq TO hephaestus_app;

GRANT ALL ON SEQUENCE slack.channel_id_seq TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE slack.channel_member TO hephaestus_app;
GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE slack.team_member TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE slack.message TO hephaestus_app;

GRANT ALL ON SEQUENCE slack.message_id_seq TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE slack.participant_consent TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE(granted_at) ON TABLE slack.direct_message_grant TO hephaestus_app;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE slack.thread TO hephaestus_app;

GRANT ALL ON SEQUENCE slack.thread_id_seq TO hephaestus_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hephaestus_owner IN SCHEMA github GRANT ALL ON SEQUENCES TO hephaestus_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hephaestus_owner IN SCHEMA github GRANT ALL ON FUNCTIONS TO hephaestus_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hephaestus_owner IN SCHEMA github GRANT SELECT,INSERT,DELETE,UPDATE ON TABLES TO hephaestus_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hephaestus_owner IN SCHEMA gitlab GRANT ALL ON SEQUENCES TO hephaestus_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hephaestus_owner IN SCHEMA gitlab GRANT ALL ON FUNCTIONS TO hephaestus_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hephaestus_owner IN SCHEMA gitlab GRANT SELECT,INSERT,DELETE,UPDATE ON TABLES TO hephaestus_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hephaestus_owner IN SCHEMA outline GRANT ALL ON SEQUENCES TO hephaestus_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hephaestus_owner IN SCHEMA outline GRANT ALL ON FUNCTIONS TO hephaestus_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hephaestus_owner IN SCHEMA outline GRANT SELECT,INSERT,DELETE,UPDATE ON TABLES TO hephaestus_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hephaestus_owner IN SCHEMA slack GRANT ALL ON SEQUENCES TO hephaestus_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hephaestus_owner IN SCHEMA slack GRANT ALL ON FUNCTIONS TO hephaestus_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hephaestus_owner IN SCHEMA slack GRANT SELECT,INSERT,DELETE,UPDATE ON TABLES TO hephaestus_app;

REVOKE ALL ON FUNCTION public.delete_board_feedback_of_source() FROM hephaestus_app;
REVOKE ALL ON FUNCTION git.repository_gives_its_id() FROM hephaestus_app;
REVOKE ALL ON FUNCTION git.repository_goes_with_its_tool() FROM hephaestus_app;
REVOKE ALL ON FUNCTION public.llm_adjust_charges() FROM hephaestus_app;
REVOKE ALL ON FUNCTION public.llm_record_charges() FROM hephaestus_app;
REVOKE ALL ON FUNCTION public.plan_text_names(x text, people text[]) FROM hephaestus_app;

CREATE TABLE public.organization (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    name varchar(255) NOT NULL,
    host varchar(253) UNIQUE NOT NULL,
    first_organization boolean NOT NULL DEFAULT false,
    state varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE','SUSPENDED','ERASING')),
    erase_after timestamptz,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT ck_organization CHECK (host = lower(host) AND (NOT first_organization OR state = 'ACTIVE')
        AND ((state = 'ERASING') = (erase_after IS NOT NULL)))
);

CREATE UNIQUE INDEX uq_first_organization ON public.organization(first_organization) WHERE first_organization;

-- The sign-in and consent checks need to know whether a tenant exists and which one may have instance admins.
CREATE VIEW public.organization_authority WITH (security_invoker = true) AS
 SELECT id, first_organization FROM public.organization;

REVOKE ALL ON public.organization_authority FROM PUBLIC, hephaestus_app;
GRANT SELECT ON public.organization_authority TO hephaestus_app;

CREATE FUNCTION public.current_organization() RETURNS bigint LANGUAGE sql STABLE PARALLEL SAFE AS $$
    SELECT nullif(current_setting('hephaestus.organization_id',true),'')::bigint
$$;

-- A SECURITY DEFINER function that is no trigger calls this first. With no organization bound it would find no row, and
-- its caller would take that for an answer. A function that may run without one says why in its comment. This reads the
-- setting itself, because an erasure step may call only a helper that calls no other function.
CREATE FUNCTION public.required_organization() RETURNS bigint LANGUAGE plpgsql STABLE AS $$
DECLARE
    bound bigint := nullif(pg_catalog.current_setting('hephaestus.organization_id',true),'')::bigint;
BEGIN
    IF bound IS NULL THEN
        RAISE EXCEPTION 'no organization is bound' USING ERRCODE='insufficient_privilege';
    END IF;
    RETURN bound;
END $$;

-- A keyless artifact can outlive its workspace until the bucket confirms deletion.
ALTER TABLE public.artifact ADD COLUMN organization_id bigint NOT NULL
    DEFAULT public.current_organization() REFERENCES public.organization(id);

-- The artifact can outlive the workspace. Hold its key until the insert commits.
CREATE FUNCTION public.lock_workspace_owner(p_workspace bigint, p_organization bigint) RETURNS boolean
    LANGUAGE sql VOLATILE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM public.workspace
                   WHERE id=p_workspace AND organization_id=p_organization FOR KEY SHARE)
$$;
REVOKE ALL ON FUNCTION public.lock_workspace_owner(bigint,bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.lock_workspace_owner(bigint,bigint) TO hephaestus_app;

CREATE FUNCTION public.check_artifact_owner() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='UPDATE' THEN
        IF (NEW.workspace_id, NEW.organization_id) IS DISTINCT FROM (OLD.workspace_id, OLD.organization_id) THEN
            RAISE EXCEPTION 'The owner of an artifact cannot change.' USING ERRCODE='23514';
        END IF;
    ELSIF NOT public.lock_workspace_owner(NEW.workspace_id, NEW.organization_id) THEN
        RAISE EXCEPTION 'The workspace does not belong to this organization.' USING ERRCODE='23503';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER check_artifact_owner AFTER INSERT OR UPDATE OF workspace_id,organization_id ON public.artifact
    FOR EACH ROW EXECUTE FUNCTION public.check_artifact_owner();

-- The restrictive organization policy still applies after the workspace is gone.
CREATE POLICY artifact_owner ON public.artifact TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace()) OR
        (state IN ('deleted','expired') AND metadata IS NULL AND object_key IS NULL
         AND workspace_id = nullif(current_setting('hephaestus.owner_workspace',true),'')::bigint))
    WITH CHECK (workspace_id = (SELECT public.required_workspace()) OR
        (state IN ('deleted','expired') AND metadata IS NULL AND object_key IS NULL
         AND workspace_id = nullif(current_setting('hephaestus.owner_workspace',true),'')::bigint));

ALTER TABLE public.integration_server ADD CONSTRAINT fk_server_workspace
    FOREIGN KEY (organization_id,workspace_id) REFERENCES public.workspace(organization_id,id);
CREATE INDEX idx_server_workspace ON public.integration_server(organization_id,workspace_id);

CREATE TABLE public.integration_app (
    disabled_at timestamptz,
    client_secret_set_at timestamptz NOT NULL DEFAULT now(),
    signing_secret_set_at timestamptz,
    CONSTRAINT ck_integration_app_type CHECK (type IN ('FIGMA','GITHUB','GITLAB','OIDC','OUTLINE','SLACK')),
    native_app_id varchar(128) CHECK (btrim(native_app_id) <> ''),
    native_app_type varchar(10),
    signing_secret text CHECK (btrim(signing_secret) <> ''),
    CONSTRAINT uk_native_app UNIQUE (native_app_type, native_app_id),
    CONSTRAINT ck_app_registration CHECK ((native_app_id IS NULL) = (native_app_type IS NULL)
        AND (signing_secret IS NULL OR native_app_id IS NOT NULL)
        AND (native_app_type <> 'SLACK' OR signing_secret IS NOT NULL)),
    id uuid PRIMARY KEY,
    organization_id bigint,
    workspace_id bigint,
    server_id bigint,
    type varchar(10),
    server_url varchar(512),
    client_id varchar(512) NOT NULL,
    client_secret text NOT NULL,
    scopes varchar(512) NOT NULL,
    version bigint NOT NULL,
    CONSTRAINT fk_app_workspace FOREIGN KEY (organization_id,workspace_id) REFERENCES public.workspace(organization_id,id),
    CONSTRAINT fk_app_server FOREIGN KEY (organization_id,server_id) REFERENCES public.integration_server(organization_id,id),
    CONSTRAINT ck_app_owner CHECK (
        (organization_id IS NULL AND workspace_id IS NULL AND server_id IS NULL AND type IS NOT NULL AND server_url IS NOT NULL)
        OR (organization_id IS NOT NULL AND server_id IS NOT NULL AND type IS NULL AND server_url IS NULL))
);

ALTER TABLE public.connection ADD CONSTRAINT ck_connection_address CHECK (public.canonical_server_address(server_url));

ALTER TABLE public.integration_app ADD CONSTRAINT ck_integration_app_address CHECK (type = 'OIDC' OR public.canonical_server_address(server_url));

ALTER TABLE public.login_provider ADD CONSTRAINT ck_login_provider_address CHECK (type = 'OIDC' OR public.canonical_server_address(base_url));

ALTER TABLE public.integration_server ADD COLUMN installation_app_id uuid
    REFERENCES public.integration_app(id) ON DELETE SET NULL;
CREATE INDEX idx_server_installation_app ON public.integration_server(installation_app_id)
    WHERE installation_app_id IS NOT NULL;

ALTER TABLE public.login_provider
    ADD CONSTRAINT fk_login_server FOREIGN KEY (organization_id,server_id) REFERENCES public.integration_server(organization_id,id),
    ADD CONSTRAINT fk_login_app FOREIGN KEY (app_id) REFERENCES public.integration_app(id);

CREATE FUNCTION public.check_app_server() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME='integration_server' THEN
        IF NEW.installation_app_id IS NOT NULL AND (NEW.workspace_id IS NOT NULL OR NOT EXISTS (
            SELECT FROM public.integration_app a WHERE a.id=NEW.installation_app_id
                AND a.organization_id IS NULL AND a.type=NEW.type AND a.server_url=NEW.server_url
        )) THEN RAISE EXCEPTION 'Choose an installation app for this organization server.' USING ERRCODE='23503'; END IF;
        RETURN NEW;
    END IF;
    IF TG_OP='UPDATE' AND OLD.organization_id IS NULL AND
        (NEW.organization_id,NEW.type,NEW.server_url) IS DISTINCT FROM (OLD.organization_id,OLD.type,OLD.server_url)
    THEN RAISE EXCEPTION 'Register a new installation app to change its server.' USING ERRCODE='23503'; END IF;
    IF NEW.server_id IS NOT NULL AND NOT EXISTS (
        SELECT FROM public.integration_server s WHERE s.id=NEW.server_id AND s.organization_id=NEW.organization_id
            AND (s.workspace_id IS NULL OR s.workspace_id=NEW.workspace_id)
    ) THEN RAISE EXCEPTION 'The app and server must have the same owner.' USING ERRCODE='23503'; END IF;
    -- Shared and organization registrations compete for the same provider identifier.
    NEW.native_app_type := CASE WHEN NEW.native_app_id IS NOT NULL THEN
        coalesce(NEW.type, (SELECT s.type FROM public.integration_server s WHERE s.id=NEW.server_id)) END;
    RETURN NEW;
END $$;

CREATE TRIGGER app_server BEFORE INSERT OR UPDATE ON public.integration_app
    FOR EACH ROW EXECUTE FUNCTION public.check_app_server();

CREATE TRIGGER server_installation_app AFTER INSERT OR UPDATE OF installation_app_id,workspace_id,type,server_url
    ON public.integration_server FOR EACH ROW EXECUTE FUNCTION public.check_app_server();

ALTER TABLE public.connection ADD CONSTRAINT fk_connection_app FOREIGN KEY (app_id)
    REFERENCES public.integration_app(id) ON DELETE SET NULL;
CREATE INDEX idx_connection_app ON public.connection(app_id) WHERE app_id IS NOT NULL;

CREATE FUNCTION public.connection_app_available(p_app uuid, p_server bigint, p_workspace bigint,
        p_organization bigint, p_kind text, p_address text, p_state text) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (
        SELECT FROM public.integration_app a
        LEFT JOIN public.integration_server s ON s.id=a.server_id
        WHERE a.id=p_app AND (p_state <> 'ACTIVE' OR a.disabled_at IS NULL)
          AND (a.workspace_id IS NULL OR a.workspace_id=p_workspace)
          AND ((a.organization_id=p_organization AND s.id=p_server AND s.type=p_kind)
               OR (a.type=p_kind AND a.server_url=p_address))
          AND (p_kind <> 'SLACK' OR p_state <> 'ACTIVE' OR a.native_app_id IS NOT NULL)
    )
$$;
REVOKE ALL ON FUNCTION public.connection_app_available(uuid,bigint,bigint,bigint,text,text,text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.connection_app_available(uuid,bigint,bigint,bigint,text,text,text) TO hephaestus_app;

CREATE FUNCTION public.check_connection_app() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.app_id IS NOT NULL AND NOT EXISTS (
        SELECT FROM public.workspace_directory w WHERE w.id=NEW.workspace_id
          AND public.connection_app_available(NEW.app_id, NEW.server_id, w.id, w.organization_id,
                                              NEW.kind, coalesce(NEW.server_url, NEW.origin), NEW.state)
    ) THEN RAISE EXCEPTION 'This app is not available for the connection.' USING ERRCODE='23503'; END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER connection_app AFTER INSERT OR UPDATE OF workspace_id,app_id,server_id,kind,origin,server_url,state
    ON public.connection FOR EACH ROW EXECUTE FUNCTION public.check_connection_app();

-- The request host already selected the organization. The app policy admits its apps and installation apps.
CREATE FUNCTION public.webhook_registration(p_app uuid) RETURNS TABLE(native_app_id varchar, signing_secret text)
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT a.native_app_id, a.signing_secret FROM public.integration_app a
    WHERE a.id=p_app AND a.disabled_at IS NULL AND a.native_app_type='SLACK'
      AND public.current_organization() IS NOT NULL AND current_setting('hephaestus.webhook_registration',true)='on'
$$;

REVOKE ALL ON FUNCTION public.webhook_registration(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.webhook_registration(uuid) TO hephaestus_app;

CREATE FUNCTION public.check_login_app() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM public.integration_server s JOIN public.integration_app a ON a.id=NEW.app_id
        WHERE s.id=NEW.server_id AND s.organization_id=NEW.organization_id AND s.workspace_id IS NULL
            AND s.type=NEW.type AND s.server_url=NEW.base_url AND a.workspace_id IS NULL
            AND ((a.server_id=s.id AND a.organization_id=s.organization_id) OR (a.type=s.type AND a.server_url=s.server_url))
    ) THEN RAISE EXCEPTION 'Sign-in requires an app for this organization and server.' USING ERRCODE='23503'; END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER login_app AFTER INSERT OR UPDATE ON public.login_provider
    FOR EACH ROW EXECUTE FUNCTION public.check_login_app();

CREATE TABLE public.first_admin (
    organization_id bigint DEFAULT public.current_organization() PRIMARY KEY REFERENCES public.organization(id) ON DELETE CASCADE,
    server_id bigint NOT NULL,
    -- Null after the erasure of the person. The organization then still waits for its first administrator.
    subject varchar(255) CHECK (btrim(subject) <> ''),
    FOREIGN KEY (organization_id,server_id) REFERENCES public.integration_server(organization_id,id)
);

-- Keep the actor in the first host's audit log and hold the grant until the assignment commits.
CREATE FUNCTION public.audit_first_admin(p_created boolean) RETURNS boolean
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    acting bigint := nullif(current_setting('hephaestus.first_admin_actor',true),'')::bigint;
    target bigint := public.current_organization();
    source bigint;
BEGIN
    PERFORM public.required_organization();
    SELECT a.organization_id INTO source FROM public.account a JOIN public.organization_authority o ON o.id=a.organization_id
    WHERE a.id=acting AND a.status='ACTIVE' AND a.app_role='APP_ADMIN' AND o.first_organization
        AND EXISTS (SELECT FROM public.organization_authority t WHERE t.id=target AND NOT t.first_organization)
    FOR SHARE OF a;
    IF NOT FOUND THEN RETURN false; END IF;
    INSERT INTO public.auth_event (organization_id, acting_account_id, event_type, result, details)
    VALUES (source, acting, 'FIRST_ADMIN_ASSIGNED', 'SUCCESS',
            json_build_object('organizationId',target,'created',p_created)::text);
    RETURN true;
END $$;

REVOKE ALL ON FUNCTION public.audit_first_admin(boolean) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.audit_first_admin(boolean) TO hephaestus_app;

CREATE TABLE public.emergency_access (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL REFERENCES public.workspace(id) ON DELETE CASCADE,
    -- Both are null after the erasure of the instance admin.
    instance_admin_id bigint REFERENCES public.account(id),
    reason varchar(500),
    started_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    ended_at timestamptz,
    CONSTRAINT ck_emergency_access CHECK ((instance_admin_id IS NULL) = (reason IS NULL)
        AND length(trim(reason)) > 0 AND expires_at = started_at + interval '1 hour' AND (ended_at IS NULL OR ended_at >= started_at))
);

-- Only the host change below may call this as the owner. Sign-in challenges do not have an account.
CREATE FUNCTION public.remove_organization_passkeys(p_organization bigint) RETURNS bigint
    LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    WITH people AS (
        SELECT id FROM public.account WHERE organization_id=p_organization
    ), codes AS (DELETE FROM public.passkey_recovery_code WHERE account_id IN (SELECT id FROM people)),
    challenges AS (DELETE FROM public.passkey_challenge WHERE organization_id=p_organization),
    passkeys AS (DELETE FROM public.passkey_credential WHERE account_id IN (SELECT id FROM people) RETURNING 1)
    SELECT count(*) FROM passkeys
$$;
REVOKE ALL ON FUNCTION public.remove_organization_passkeys(bigint) FROM PUBLIC, hephaestus_app;

-- A passkey works only at the address where it was registered. An organization that gets another address starts without one.
CREATE FUNCTION public.forget_passkeys(p_organization bigint) RETURNS bigint
    LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT coalesce((
        SELECT public.remove_organization_passkeys(o.id) FROM public.organization o
        WHERE o.id=p_organization AND NOT o.first_organization AND public.first_host()
    ), 0)
$$;
REVOKE ALL ON FUNCTION public.forget_passkeys(bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.forget_passkeys(bigint) TO hephaestus_app;

CREATE TABLE public.problem_absence (
    workspace_id bigint NOT NULL,
    check_id uuid NOT NULL,
    problem_id uuid NOT NULL,
    PRIMARY KEY (check_id,problem_id),
    FOREIGN KEY (check_id,workspace_id) REFERENCES public.review_check(id,workspace_id) ON DELETE CASCADE,
    FOREIGN KEY (problem_id,workspace_id) REFERENCES public.problem(id,workspace_id)
);

CREATE INDEX idx_absence_problem ON public.problem_absence(workspace_id,problem_id);

CREATE TABLE public.artifact_trace (
    workspace_id bigint NOT NULL REFERENCES public.workspace(id) ON DELETE CASCADE,
    owner_id uuid NOT NULL,
    ended_at timestamptz NOT NULL,
    PRIMARY KEY (workspace_id,owner_id)
);
CREATE INDEX idx_artifact_trace_end ON public.artifact_trace (workspace_id,ended_at);
ALTER TABLE public.artifact_trace ENABLE ROW LEVEL SECURITY;
CREATE POLICY artifact_trace_owner ON public.artifact_trace TO hephaestus_app
    USING (workspace_id=(SELECT public.required_workspace())) WITH CHECK (workspace_id=(SELECT public.required_workspace()));
GRANT SELECT,INSERT,DELETE,UPDATE ON public.artifact_trace TO hephaestus_app;

CREATE TABLE public.artifact_reference (
    workspace_id bigint NOT NULL,
    artifact_id uuid NOT NULL,
    owner_kind varchar(16) NOT NULL,
    owner_id uuid NOT NULL,
    connection_id bigint,
    item_id bigint,
    authority varchar(64) NOT NULL,
    read_at timestamptz NOT NULL,
    address jsonb NOT NULL,
    CONSTRAINT ck_artifact_reference_address CHECK (jsonb_typeof(address) = 'object'),
    CONSTRAINT ck_artifact_work CHECK ((owner_kind='WORK') = (connection_id IS NOT NULL)
        AND (connection_id IS NULL) = (item_id IS NULL)),
    PRIMARY KEY (workspace_id,artifact_id,owner_kind,owner_id),
    FOREIGN KEY (workspace_id,artifact_id) REFERENCES public.artifact(workspace_id,id) ON DELETE CASCADE
);

ALTER TABLE gitlab."group" ADD CONSTRAINT fk_group_connection
    FOREIGN KEY (connection_id,workspace_id) REFERENCES public.connection(id,workspace_id);

ALTER TABLE public.integration_app ENABLE ROW LEVEL SECURITY;
CREATE FUNCTION public.first_host() RETURNS boolean
    LANGUAGE sql STABLE SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM public.organization
                   WHERE id=public.current_organization() AND first_organization)
$$;

ALTER TABLE public.llm_budget
    ALTER COLUMN organization_id SET DEFAULT public.current_organization(),
    ADD FOREIGN KEY (organization_id) REFERENCES public.organization(id),
    ADD CONSTRAINT ck_llm_budget_owner CHECK ((organization_id IS NULL) = (purse='INSTALLATION'));

-- Admission locks the installation budget on every host. The owner and balances are never application writes.
REVOKE UPDATE ON public.llm_budget FROM hephaestus_app;
GRANT UPDATE(monthly_usd, account_limit_usd, origin, version) ON public.llm_budget TO hephaestus_app;
CREATE POLICY register_budget ON public.llm_budget AS RESTRICTIVE FOR INSERT TO hephaestus_app
    WITH CHECK (organization_id IS NOT NULL OR public.first_host());
CREATE POLICY change_budget ON public.llm_budget AS RESTRICTIVE FOR UPDATE TO hephaestus_app
    USING (true) WITH CHECK (organization_id IS NOT NULL OR public.first_host());
CREATE POLICY remove_budget ON public.llm_budget AS RESTRICTIVE FOR DELETE TO hephaestus_app
    USING (organization_id IS NOT NULL);

ALTER TABLE public.llm_usage_event
    ALTER COLUMN organization_id SET DEFAULT public.current_organization(),
    ADD FOREIGN KEY (organization_id) REFERENCES public.organization(id),
    ADD CONSTRAINT ck_llm_usage_owner CHECK (organization_id IS NOT NULL OR
        (workspace_id IS NULL AND payer_account_id IS NULL AND session_account_id IS NULL
         AND source_type = 'PROBE'));
ALTER TABLE public.llm_call_permit
    ALTER COLUMN organization_id SET DEFAULT public.current_organization(),
    ADD FOREIGN KEY (organization_id) REFERENCES public.organization(id),
    ADD FOREIGN KEY (organization_id,workspace_id) REFERENCES public.workspace(organization_id,id) ON DELETE CASCADE,
    ADD CONSTRAINT ck_llm_permit_owner CHECK (organization_id IS NOT NULL OR (workspace_id IS NULL AND band='BACKGROUND'));

CREATE INDEX idx_llm_permit_owner ON public.llm_call_permit (organization_id,workspace_id);
CREATE INDEX idx_llm_usage_owner ON public.llm_usage_event (organization_id,workspace_id);
CREATE INDEX idx_llm_usage_owner_payer ON public.llm_usage_event (organization_id,payer_account_id) WHERE payer_account_id IS NOT NULL;
CREATE INDEX idx_llm_usage_owner_session ON public.llm_usage_event (organization_id,session_account_id) WHERE session_account_id IS NOT NULL;

CREATE FUNCTION public.llm_organization_totals(p_month date)
    RETURNS TABLE(organization_id bigint, confirmed_usd numeric, upper_bound_usd numeric, unmeasured_calls bigint, unknown boolean)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT e.organization_id, sum(c.confirmed), sum(c.bounded), sum(c.unmeasured), bool_or(c.unknown_count > 0)
    FROM public.llm_usage_event e CROSS JOIN LATERAL public.llm_charge(e) c
    WHERE public.first_host() AND c.purse='INSTALLATION'
      AND e.occurred_at >= p_month::timestamp AT TIME ZONE 'UTC'
      AND e.occurred_at < (p_month + INTERVAL '1 month') AT TIME ZONE 'UTC'
    GROUP BY e.organization_id
$$;
REVOKE ALL ON FUNCTION public.llm_organization_totals(date) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.llm_organization_totals(date) TO hephaestus_app;

-- Every organization can use an installation app. Only the first host can change it.
CREATE POLICY integration_app_owner ON public.integration_app TO hephaestus_app
    USING (organization_id = public.current_organization() OR organization_id IS NULL)
    WITH CHECK (organization_id = public.current_organization() OR organization_id IS NULL);
CREATE POLICY register_app ON public.integration_app AS RESTRICTIVE FOR INSERT TO hephaestus_app
    WITH CHECK (organization_id IS NOT NULL OR public.first_host());
CREATE POLICY change_app ON public.integration_app AS RESTRICTIVE FOR UPDATE TO hephaestus_app
    USING (organization_id IS NOT NULL OR public.first_host())
    WITH CHECK (organization_id IS NOT NULL OR public.first_host());
CREATE POLICY remove_app ON public.integration_app AS RESTRICTIVE FOR DELETE TO hephaestus_app
    USING (organization_id IS NOT NULL OR public.first_host());

-- All organizations share the unresolved removals, and each sees only its own owners of them. Without this one bit, the
-- removal of another organization looks like one whose owner is gone.
CREATE FUNCTION public.provider_resource_has_owner(p_operation uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT 1 FROM public.provider_resource_operation_owner o WHERE o.operation_id=p_operation)
$$;
COMMENT ON FUNCTION public.provider_resource_has_owner(uuid) IS
    'Runs without an organization: one bit tells a removal of another organization from one without an owner.';
REVOKE ALL ON FUNCTION public.provider_resource_has_owner(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.provider_resource_has_owner(uuid) TO hephaestus_app;

ALTER TABLE public.account ADD CONSTRAINT fk_account_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE public.membership ADD CONSTRAINT fk_membership_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE public.identity ADD CONSTRAINT fk_identity_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE public.provider_event ADD CONSTRAINT fk_provider_event_server
    FOREIGN KEY (organization_id,server_id) REFERENCES public.integration_server(organization_id,id);
CREATE INDEX idx_provider_event_server ON public.provider_event(organization_id,server_id) WHERE server_id IS NOT NULL;

ALTER TABLE public.provider_event ADD CONSTRAINT fk_provider_event_organization
    FOREIGN KEY (organization_id) REFERENCES public.organization(id) ON DELETE CASCADE;

ALTER TABLE public.workspace ADD CONSTRAINT fk_workspace_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE public.integration_server ADD CONSTRAINT fk_integration_server_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE public.login_provider ADD CONSTRAINT fk_login_provider_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE public.workspace_slug_history ADD CONSTRAINT fk_workspace_slug_history_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE public.workspace_slug_reservation ADD CONSTRAINT fk_workspace_slug_reservation_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE public.problem_absence ENABLE ROW LEVEL SECURITY;
CREATE POLICY problem_absence_owner ON public.problem_absence TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));

ALTER TABLE public.emergency_access ENABLE ROW LEVEL SECURITY;
CREATE POLICY emergency_access_owner ON public.emergency_access TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));

CREATE FUNCTION public.active_instance_admin(p_account bigint, p_organization bigint) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM public.account
                   WHERE id=p_account AND organization_id=p_organization AND status='ACTIVE' AND app_role='APP_ADMIN')
$$;
REVOKE ALL ON FUNCTION public.active_instance_admin(bigint,bigint) FROM PUBLIC, hephaestus_app;

-- On the first host this admits a route. In the target it verifies the same grant at the audit write.
CREATE FUNCTION public.emergency_route(p_workspace bigint, p_actor bigint)
    RETURNS TABLE (organization_id bigint, host text, grant_id bigint, organization_name text, expires_at timestamptz)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT o.id, o.host::text, g.id, o.name::text, g.expires_at
      FROM public.emergency_access g
      JOIN public.workspace w ON w.id=g.workspace_id AND w.kind='TEAM'
      JOIN public.organization o ON o.id=w.organization_id AND o.state='ACTIVE'
      JOIN public.organization home ON home.first_organization AND public.active_instance_admin(g.instance_admin_id,home.id)
     WHERE g.workspace_id=p_workspace AND g.instance_admin_id=p_actor
       AND g.ended_at IS NULL AND g.started_at <= statement_timestamp() AND g.expires_at > statement_timestamp()
       AND (home.id=public.current_organization() OR
            (o.id=public.current_organization() AND w.id=public.current_owner_workspace()))
$$;
REVOKE ALL ON FUNCTION public.emergency_route(bigint,bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.emergency_route(bigint,bigint) TO hephaestus_app;

-- The accounts of the grants are in the first organization, which row security hides from the organization of the workspace.
CREATE FUNCTION public.emergency_actors(p_workspace bigint) RETURNS TABLE (account_id bigint, name text)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT a.account_id, a.display_name::text
      FROM public.account_view a
     WHERE a.display_name IS NOT NULL
       AND EXISTS (SELECT FROM public.emergency_access g JOIN public.workspace w ON w.id=g.workspace_id
                    WHERE g.instance_admin_id=a.account_id AND w.id=p_workspace
                      AND w.id=public.current_owner_workspace() AND w.organization_id=public.current_organization())
$$;
REVOKE ALL ON FUNCTION public.emergency_actors(bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.emergency_actors(bigint) TO hephaestus_app;

-- Keep the grant number after the workspace itself is erased.
CREATE POLICY emergency_auth ON public.auth_event AS RESTRICTIVE FOR INSERT TO hephaestus_app
    WITH CHECK ((NOT elevated_via_instance_admin AND emergency_access_id IS NULL) OR
        (elevated_via_instance_admin AND EXISTS
            (SELECT FROM public.emergency_route(workspace_id,coalesce(acting_account_id,account_id)) r
              WHERE r.grant_id=emergency_access_id AND r.organization_id=auth_event.organization_id)));
CREATE POLICY emergency_config ON public.config_audit_event AS RESTRICTIVE FOR INSERT TO hephaestus_app
    WITH CHECK ((NOT elevated_via_instance_admin AND emergency_access_id IS NULL) OR
        (elevated_via_instance_admin AND EXISTS
            (SELECT FROM public.emergency_route(workspace_id,actor_account_id) r
              WHERE r.grant_id=emergency_access_id AND r.organization_id=config_audit_event.organization_id)));

ALTER TABLE public.artifact_reference ENABLE ROW LEVEL SECURITY;
CREATE POLICY artifact_reference_owner ON public.artifact_reference TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));

ALTER TABLE gitlab."group" ENABLE ROW LEVEL SECURITY;
CREATE POLICY group_owner ON gitlab."group" TO hephaestus_app
    USING (workspace_id = (SELECT public.workspace_or_person())) WITH CHECK (workspace_id = (SELECT public.workspace_or_person()));
-- An export or an erasure binds a person and no workspace. A membership is visible only with its group.
-- The policy of a membership reads its group, so the policy of the group cannot read the membership itself.
CREATE FUNCTION public.person_gitlab_groups() RETURNS TABLE(group_id bigint)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    WITH bound AS (
        SELECT nullif(current_setting('hephaestus.owner_person',true),'')::jsonb AS person
    )
    SELECT DISTINCT m.group_id
    FROM bound b
    CROSS JOIN LATERAL (
        SELECT identity_row.provider AS server_id, identity_row.subject
        FROM jsonb_to_recordset(b.person->'identities') identity_row(provider bigint, subject text)
    ) s
    JOIN public.provider_user u ON u.server_id=s.server_id AND u.provider_user_key=s.subject
        AND u.provider_team_id=''
    JOIN gitlab.group_member m ON m.user_id=u.id
    JOIN gitlab."group" g ON g.id=m.group_id
    WHERE public.workspace_in_current_organization(g.workspace_id)
      AND public.current_owner_workspace() IS NULL AND public.current_owner_board() IS NULL
      AND (b.person->>'account')::bigint IS NOT DISTINCT FROM public.current_owner_account()
$$;
REVOKE ALL ON FUNCTION public.person_gitlab_groups() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.person_gitlab_groups() TO hephaestus_app;
CREATE POLICY group_person ON gitlab."group" FOR SELECT TO hephaestus_app
    USING (id IN (SELECT p.group_id FROM public.person_gitlab_groups() p));

-- A person can own text without a link. A grant must match the exact link, including after unlinking.
CREATE FUNCTION public.person_matches_identity(p_server bigint, p_subject text, p_team text,
        p_account bigint, p_link bigint) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT coalesce(bool_or((p_account IS NULL OR i.account_id=p_account) AND (p_link IS NULL OR i.id=p_link)),
                    p_link IS NULL)
    FROM public.identity i
    WHERE i.server_id=p_server AND i.provider_user_key=p_subject
      AND (i.provider_team_id='' OR i.provider_team_id=p_team)
$$;
REVOKE ALL ON FUNCTION public.person_matches_identity(bigint,text,text,bigint,bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.person_matches_identity(bigint,text,text,bigint,bigint) TO hephaestus_app;

-- Ordinary account and workspace requests bind no verified person. A restore can bind identities without an account.
-- The person has no workspace, and a connection opens only with its workspace. The body keeps the organization and the
-- person that are bound, and returns keys only.
CREATE FUNCTION public.tool_person_subjects(tool text, link bigint DEFAULT NULL)
RETURNS TABLE(workspace_id bigint, connection_id bigint, subject text, identity_id bigint, server_id bigint, team_id text)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    WITH bound AS (
        SELECT nullif(current_setting('hephaestus.owner_person',true),'')::jsonb AS person
    )
    SELECT DISTINCT c.workspace_id, c.id, s.subject, link, p.id, c.provider_team_id::text
    FROM bound b
    CROSS JOIN LATERAL jsonb_to_recordset(b.person->'identities') s(provider bigint, subject text, team text)
    JOIN public.integration_server_view p ON p.id=s.provider AND p.type=tool
    JOIN public.connection c ON c.server_id=p.id AND c.kind=p.type
        AND (s.team IS NULL OR c.provider_team_id=s.team)
    JOIN public.workspace_directory w ON w.id=c.workspace_id AND w.organization_id=public.current_organization()
        AND public.server_in_workspace(p.id,w.id,w.organization_id)
    WHERE public.current_owner_workspace() IS NULL AND public.current_owner_board() IS NULL
      AND (b.person->>'account')::bigint IS NOT DISTINCT FROM public.current_owner_account()
      AND public.person_matches_identity(p.id,s.subject,c.provider_team_id,public.current_owner_account(),link)
$$;
REVOKE ALL ON FUNCTION public.tool_person_subjects(text,bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.tool_person_subjects(text,bigint) TO hephaestus_app;

-- An UPDATE must pass the SELECT policy on its new row too. The statement snapshot still has the old author.
-- Return only keys, only for a role installed by the migration owner, and never query through a caller's search path.
CREATE FUNCTION public.tool_person_rows(target regclass, role_column name, tool text)
RETURNS TABLE(workspace_id bigint, connection_id bigint, id text)
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    source text;
BEGIN
    PERFORM public.required_organization();
    IF nullif(current_setting('hephaestus.owner_person',true),'') IS NULL OR public.current_owner_workspace() IS NOT NULL THEN
        RETURN;
    END IF;
    SELECT format('%I.%I',n.nspname,c.relname) INTO STRICT source
    FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
    JOIN pg_catalog.pg_policy p ON p.polrelid=c.oid AND p.polname='read_'||role_column
    WHERE c.oid=target AND c.relowner=current_user::regrole AND c.relkind='r'
      AND c.relrowsecurity AND role_column ~ '_subject$';
    RETURN QUERY EXECUTE format('SELECT r.workspace_id,r.connection_id,r.id::text FROM %s r
        JOIN public.workspace_directory w ON w.id=r.workspace_id AND w.organization_id=public.current_organization()
        WHERE (r.workspace_id,r.connection_id,r.%I) IN
        (SELECT s.workspace_id,s.connection_id,s.subject FROM public.tool_person_subjects($1) s)',source,role_column)
        USING tool;
END $$;
REVOKE ALL ON FUNCTION public.tool_person_rows(regclass,name,text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.tool_person_rows(regclass,name,text) TO hephaestus_app;

-- Called once by the owner after creating the tool's strict workspace policies. The role columns determine the joins.
CREATE FUNCTION public.install_tool_person_policies(ns regnamespace, tool text) RETURNS void
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    t record;
    access text;
    write_check text;
BEGIN
    FOR t IN
        SELECT c.oid::regclass AS target, c.relname || '_owner' AS policy, a.attname AS col,
               a.attnotnull AS required
        FROM pg_catalog.pg_class c JOIN pg_catalog.pg_attribute a ON a.attrelid=c.oid
        WHERE c.relnamespace=ns AND c.relkind IN ('r','p') AND NOT c.relispartition
          AND a.attnum>0 AND NOT a.attisdropped AND (a.attname='identity_id' OR a.attname ~ '_subject$')
        ORDER BY c.oid,a.attnum
    LOOP
        IF NOT (SELECT relrowsecurity FROM pg_catalog.pg_class WHERE oid=t.target) THEN
            RAISE EXCEPTION 'Missing workspace policy for %', t.target;
        END IF;
        -- The workspace policy steps aside for a person only where the person has a policy.
        EXECUTE format('ALTER POLICY %I ON %s USING (workspace_id = (SELECT public.workspace_or_person()))
            WITH CHECK (workspace_id = (SELECT public.workspace_or_person()))', t.policy, t.target);
        access := format('(workspace_id,connection_id,%I) IN
            (SELECT s.workspace_id,s.connection_id,s.%I FROM public.tool_person_subjects(%L%s) s)',
            t.col, CASE WHEN t.col='identity_id' THEN 'identity_id' ELSE 'subject' END,
            tool, CASE WHEN t.col='identity_id' THEN ',identity_id' ELSE '' END);
        IF t.col='identity_id' THEN
            access := access || ' OR (identity_id=nullif(current_setting(''hephaestus.unlink_identity'',true),'''')::bigint
                AND public.current_owner_workspace() IS NULL
                AND EXISTS (SELECT FROM public.identity i WHERE i.id=identity_id AND i.disabled_at IS NOT NULL))';
        END IF;
        EXECUTE format('CREATE POLICY %I ON %s FOR SELECT TO hephaestus_app USING (%s)',
            'read_'||t.col,t.target,CASE WHEN t.required THEN access ELSE
                format('(workspace_id,connection_id,id::text) IN
                    (SELECT s.workspace_id,s.connection_id,s.id FROM public.tool_person_rows(%L,%L,%L) s)',
                    t.target::text,t.col,tool) END);
        IF t.required THEN
            EXECUTE format('CREATE POLICY %I ON %s FOR DELETE TO hephaestus_app USING (%s)',
                'erase_'||t.col,t.target,access);
        ELSE
            write_check := format('%I IS NULL AND (workspace_id,connection_id) IN
                (SELECT s.workspace_id,s.connection_id FROM public.tool_person_subjects(%L) s)',t.col,tool);
            EXECUTE format('CREATE POLICY %I ON %s FOR UPDATE TO hephaestus_app USING (%s) WITH CHECK (%s)',
                'erase_'||t.col,t.target,access,write_check);
        END IF;
    END LOOP;
END $$;
REVOKE ALL ON FUNCTION public.install_tool_person_policies(regnamespace,text) FROM PUBLIC, hephaestus_app;

ALTER TABLE outline.collection
    ADD CONSTRAINT ck_outline_collection_access CHECK (
        (state = 'ENABLED' AND readers_synced_at IS NOT NULL) OR
        (permission IS NULL AND readers_synced_at IS NULL AND memberships_synced_at IS NULL
            AND reader_lifecycle IS NULL AND reader_credential IS NULL));
CREATE TABLE outline."group" (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    group_id varchar(64) NOT NULL,
    name varchar(255) NOT NULL CHECK (btrim(name) <> ''),
    synced_at timestamptz NOT NULL,
    UNIQUE (workspace_id, connection_id, group_id),
    CONSTRAINT sfk_outline_group_connection FOREIGN KEY (connection_id, workspace_id)
        REFERENCES public.connection(id, workspace_id) ON DELETE CASCADE
);

CREATE TABLE outline.group_membership (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    group_id varchar(64) NOT NULL,
    identity_id bigint NOT NULL REFERENCES public.identity(id) ON DELETE CASCADE,
    UNIQUE (workspace_id, connection_id, group_id, identity_id),
    CONSTRAINT sfk_outline_group_membership FOREIGN KEY (workspace_id, connection_id, group_id)
        REFERENCES outline."group"(workspace_id, connection_id, group_id) ON DELETE CASCADE
);

CREATE TABLE outline.collection_membership (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    collection_id bigint NOT NULL,
    identity_id bigint NOT NULL REFERENCES public.identity(id) ON DELETE CASCADE,
    permission varchar(16) NOT NULL CHECK (permission IN ('read','read_write','admin')),
    UNIQUE (workspace_id, connection_id, collection_id, identity_id),
    CONSTRAINT sfk_outline_collection_membership FOREIGN KEY (workspace_id, connection_id, collection_id)
        REFERENCES outline.collection(workspace_id, connection_id, id) ON DELETE CASCADE
);

CREATE TABLE outline.collection_group_membership (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    collection_id bigint NOT NULL,
    group_id varchar(64) NOT NULL,
    permission varchar(16) NOT NULL CHECK (permission IN ('read','read_write','admin')),
    UNIQUE (workspace_id, connection_id, collection_id, group_id),
    CONSTRAINT sfk_outline_collection_group_collection FOREIGN KEY (workspace_id, connection_id, collection_id)
        REFERENCES outline.collection(workspace_id, connection_id, id) ON DELETE CASCADE,
    CONSTRAINT sfk_outline_collection_group FOREIGN KEY (workspace_id, connection_id, group_id)
        REFERENCES outline."group"(workspace_id, connection_id, group_id) ON DELETE CASCADE
);

CREATE TABLE outline.document_user (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    document_id bigint NOT NULL,
    identity_id bigint NOT NULL REFERENCES public.identity(id) ON DELETE CASCADE,
    revision bigint NOT NULL,
    checked_at timestamptz NOT NULL,
    guest boolean NOT NULL,
    UNIQUE (workspace_id, connection_id, document_id, identity_id),
    CONSTRAINT sfk_outline_document_user FOREIGN KEY (workspace_id, connection_id, document_id)
        REFERENCES outline.document(workspace_id, connection_id, id) ON DELETE CASCADE
);
CREATE INDEX ix_outline_document_user_identity ON outline.document_user(identity_id);
CREATE INDEX ix_outline_collection_membership_identity ON outline.collection_membership(identity_id);
CREATE INDEX ix_outline_group_membership_identity ON outline.group_membership(identity_id);
CREATE INDEX ix_outline_collection_group ON outline.collection_group_membership(workspace_id, connection_id, group_id);

GRANT SELECT, INSERT, UPDATE, DELETE ON outline."group", outline.group_membership,
    outline.collection_membership, outline.collection_group_membership, outline.document_user TO hephaestus_app;
GRANT USAGE, SELECT ON SEQUENCE outline.group_id_seq, outline.collection_group_membership_id_seq,
    outline.group_membership_id_seq, outline.collection_membership_id_seq,
    outline.document_user_id_seq TO hephaestus_app;

CREATE TABLE outline.comment (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    document_id bigint NOT NULL,
    comment_id varchar(64) NOT NULL,
    parent_comment_id varchar(64),
    author_subject varchar(64),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    body text,
    anchor_text text,
    resolved_at timestamptz,
    resolver_subject varchar(64),
    reader_registration bigint NOT NULL,
    reader_generation bigint NOT NULL,
    document_revision bigint NOT NULL,
    UNIQUE (workspace_id, connection_id, document_id, comment_id),
    CONSTRAINT sfk_outline_comment_document FOREIGN KEY (workspace_id, connection_id, document_id)
        REFERENCES outline.document(workspace_id, connection_id, id) ON DELETE CASCADE,
    CONSTRAINT ck_outline_comment_body CHECK (author_subject IS NOT NULL OR (body IS NULL AND anchor_text IS NULL))
);

CREATE TABLE outline.revision (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    document_id bigint NOT NULL,
    revision_id varchar(64) NOT NULL,
    author_subject varchar(64),
    created_at timestamptz NOT NULL,
    reader_registration bigint NOT NULL,
    reader_generation bigint NOT NULL,
    document_revision bigint NOT NULL,
    UNIQUE (workspace_id, connection_id, document_id, revision_id),
    CONSTRAINT sfk_outline_revision_document FOREIGN KEY (workspace_id, connection_id, document_id)
        REFERENCES outline.document(workspace_id, connection_id, id) ON DELETE CASCADE
);

CREATE TABLE outline.document_collaborator (
    id bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    document_id bigint NOT NULL,
    collaborator_subject varchar(64) NOT NULL,
    PRIMARY KEY (connection_id, document_id, workspace_id, collaborator_subject),
    CONSTRAINT sfk_outline_document_collaborator_document FOREIGN KEY (workspace_id, connection_id, document_id)
        REFERENCES outline.document(workspace_id, connection_id, id) ON DELETE CASCADE
);

ALTER TABLE outline.document ADD CONSTRAINT ck_outline_document_tombstone CHECK (deleted_at IS NULL OR
    (body_markdown IS NULL AND content_hash IS NULL AND created_by_subject IS NULL AND updated_by_subject IS NULL));

GRANT SELECT, INSERT, UPDATE, DELETE ON outline.comment, outline.revision, outline.document_collaborator TO hephaestus_app;
GRANT USAGE, SELECT ON SEQUENCE outline.comment_id_seq, outline.revision_id_seq, outline.document_collaborator_id_seq TO hephaestus_app;

DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['collection','document','comment','revision','document_collaborator',
            'group','group_membership','collection_membership',
            'collection_group_membership','document_user'] LOOP
        EXECUTE format('ALTER TABLE outline.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY %1$s_owner ON outline.%1$I TO hephaestus_app
            USING (workspace_id = (SELECT public.required_workspace()))
            WITH CHECK (workspace_id = (SELECT public.required_workspace()))', t);
    END LOOP;
END $$;
SELECT public.install_tool_person_policies('outline','OUTLINE');

CREATE TABLE figma.selection (
    id uuid PRIMARY KEY,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    scope varchar(255) NOT NULL,
    workspace_visible boolean NOT NULL,
    name text NOT NULL,
    synced_at timestamptz NOT NULL,
    CONSTRAINT uk_figma_selection UNIQUE (workspace_id,connection_id,scope),
    CONSTRAINT uk_figma_selection_id UNIQUE (workspace_id,connection_id,id),
    FOREIGN KEY (workspace_id,connection_id) REFERENCES public.connection(workspace_id,id) ON DELETE CASCADE
);

CREATE TABLE figma.file (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    item_id bigint NOT NULL,
    selection_id uuid NOT NULL,
    name text NOT NULL,
    editor_type varchar(255) NOT NULL,
    version varchar(255) NOT NULL,
    reported_version varchar(255) NOT NULL,
    version_author_subject varchar(255),
    comments_checked_at timestamptz NOT NULL,
    last_touched_at timestamptz NOT NULL,
    revision bigint NOT NULL,
    CONSTRAINT uk_figma_file UNIQUE (workspace_id,connection_id,item_id),
    FOREIGN KEY (workspace_id,connection_id,item_id)
        REFERENCES public.item_connection(workspace_id,connection_id,item_id) ON DELETE CASCADE,
    FOREIGN KEY (workspace_id,connection_id,selection_id)
        REFERENCES figma.selection(workspace_id,connection_id,id) ON DELETE CASCADE
);

CREATE INDEX idx_figma_file_selection ON figma.file(workspace_id,connection_id,selection_id);

CREATE TABLE figma.member_grant (
    id uuid PRIMARY KEY,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    identity_id bigint NOT NULL REFERENCES public.identity(id) ON DELETE CASCADE,
    app_id uuid NOT NULL REFERENCES public.integration_app(id) ON DELETE CASCADE,
    lifecycle bigint NOT NULL,
    revision bigint NOT NULL,
    state_hash varchar(64),
    state_expires_at timestamptz,
    credentials_encrypted bytea,
    key_version integer,
    renewing_until timestamptz,
    CONSTRAINT uk_figma_member_grant UNIQUE (workspace_id,connection_id,identity_id),
    FOREIGN KEY (workspace_id,connection_id) REFERENCES public.connection(workspace_id,id) ON DELETE CASCADE
);

CREATE INDEX idx_figma_member_identity ON figma.member_grant(identity_id);
CREATE INDEX idx_figma_member_app ON figma.member_grant(app_id);

CREATE TABLE figma.file_access (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    item_id bigint NOT NULL,
    identity_id bigint NOT NULL REFERENCES public.identity(id) ON DELETE CASCADE,
    figma_user_id varchar(255) NOT NULL,
    expires_at timestamptz NOT NULL,
    CONSTRAINT uk_figma_file_access UNIQUE (workspace_id,connection_id,item_id,figma_user_id),
    FOREIGN KEY (workspace_id,connection_id,item_id)
        REFERENCES figma.file(workspace_id,connection_id,item_id) ON DELETE CASCADE,
    FOREIGN KEY (workspace_id,connection_id,identity_id)
        REFERENCES figma.member_grant(workspace_id,connection_id,identity_id) ON DELETE CASCADE
);

CREATE INDEX idx_figma_file_access_identity ON figma.file_access(identity_id,workspace_id,connection_id);

GRANT USAGE ON SCHEMA figma TO hephaestus_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA figma TO hephaestus_app;
GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA figma TO hephaestus_app;

DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['selection','file','member_grant','file_access'] LOOP
        EXECUTE format('ALTER TABLE figma.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY %1$s_owner ON figma.%1$I TO hephaestus_app
            USING (workspace_id = (SELECT public.required_workspace()))
            WITH CHECK (workspace_id = (SELECT public.required_workspace()))', t);
    END LOOP;
END $$;
SELECT public.install_tool_person_policies('figma','FIGMA');

-- Only the definer below needs installation-wide totals. Keep the identity rows in Accounts.
CREATE FUNCTION public.app_login_totals(p_app uuid, OUT organization_id bigint, OUT sign_ins bigint,
        OUT linked_accounts bigint) RETURNS record
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT a.organization_id, (SELECT count(*) FROM public.login_provider p WHERE p.app_id=a.id),
           (SELECT count(DISTINCT i.account_id) FROM public.identity i
              JOIN public.login_provider p ON p.server_id=i.server_id
             WHERE p.app_id=a.id AND i.disabled_at IS NULL)
    FROM public.integration_app a WHERE a.id=p_app
$$;
REVOKE ALL ON FUNCTION public.app_login_totals(uuid) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.app_signs_in_account(p_app uuid, p_account bigint) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM public.identity i JOIN public.login_provider p ON p.server_id=i.server_id
                   WHERE p.app_id=p_app AND i.account_id=p_account AND i.disabled_at IS NULL)
$$;
REVOKE ALL ON FUNCTION public.app_signs_in_account(uuid,bigint) FROM PUBLIC, hephaestus_app;

-- Count an account once, even if it signed in and gave one or more file grants.
CREATE FUNCTION public.app_dependents(p_app uuid) RETURNS TABLE (connections bigint, sign_ins bigint, linked_accounts bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT (SELECT count(*) FROM public.connection c WHERE c.app_id=p_app AND c.state='ACTIVE'),
           a.sign_ins, a.linked_accounts + (
               SELECT count(DISTINCT i.account_id) FROM figma.member_grant g
               JOIN public.standing_link_view i ON i.link_id=g.identity_id
               WHERE g.app_id=p_app AND (a.sign_ins=0 OR NOT public.app_signs_in_account(p_app,i.account_id)))
      FROM public.app_login_totals(p_app) a
     WHERE a.sign_ins IS NOT NULL AND (a.organization_id=public.current_organization()
                           OR (a.organization_id IS NULL AND public.first_host()))
$$;
REVOKE ALL ON FUNCTION public.app_dependents(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.app_dependents(uuid) TO hephaestus_app;

ALTER TABLE public.consent_decision ADD CONSTRAINT fk_consent_decision_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id) ON DELETE CASCADE;

ALTER TABLE public.person_data_request ADD CONSTRAINT fk_person_data_request_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);


ALTER TABLE public.privacy_journal ADD CONSTRAINT fk_privacy_journal_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id) ON DELETE CASCADE;

ALTER TABLE public.passkey_challenge ADD CONSTRAINT fk_passkey_challenge_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE public.host_pairing ADD CONSTRAINT fk_host_pairing_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id) ON DELETE CASCADE;

ALTER TABLE public.auth_event ADD CONSTRAINT fk_auth_event_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE public.config_audit_event ADD CONSTRAINT fk_config_audit_event_organization FOREIGN KEY (organization_id) REFERENCES public.organization(id);

ALTER TABLE public.operator_statement ADD CONSTRAINT fk_statement_organization
    FOREIGN KEY (organization_id) REFERENCES public.organization(id);

CREATE FUNCTION public.keep_integration_owner() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'The integration owner and server cannot change.' USING ERRCODE='23503';
END $$;

CREATE TRIGGER keep_server_owner AFTER UPDATE ON public.integration_server
    FOR EACH ROW WHEN ((OLD.organization_id, OLD.workspace_id, OLD.id, OLD.type, OLD.server_url)
        IS DISTINCT FROM (NEW.organization_id, NEW.workspace_id, NEW.id, NEW.type, NEW.server_url))
    EXECUTE FUNCTION public.keep_integration_owner();

CREATE TRIGGER keep_app_owner AFTER UPDATE ON public.integration_app
    FOR EACH ROW WHEN ((OLD.organization_id, OLD.workspace_id, OLD.server_id, OLD.type, OLD.server_url, OLD.native_app_id)
        IS DISTINCT FROM (NEW.organization_id, NEW.workspace_id, NEW.server_id, NEW.type, NEW.server_url, NEW.native_app_id))
    EXECUTE FUNCTION public.keep_integration_owner();

ALTER TABLE public.connection ADD CONSTRAINT fk_connection_server
    FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

ALTER TABLE public.item ADD CONSTRAINT fk_item_server
    FOREIGN KEY (server_id) REFERENCES public.integration_server(id);

-- A workspace server belongs to one workspace. An organization server can serve any of its workspaces.
CREATE FUNCTION public.server_in_workspace(p_server bigint, p_workspace bigint, p_organization bigint) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM public.integration_server s WHERE s.id=p_server AND s.organization_id=p_organization
                   AND (s.workspace_id IS NULL OR s.workspace_id=p_workspace))
$$;
REVOKE ALL ON FUNCTION public.server_in_workspace(bigint,bigint,bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.server_in_workspace(bigint,bigint,bigint) TO hephaestus_app;

CREATE FUNCTION public.organization_of_workspace(p_workspace bigint) RETURNS bigint
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT organization_id FROM public.workspace WHERE id=p_workspace
$$;
REVOKE ALL ON FUNCTION public.organization_of_workspace(bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.organization_of_workspace(bigint) TO hephaestus_app;

CREATE FUNCTION public.check_workspace_server() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.server_id IS NOT NULL AND NOT public.server_in_workspace(
            NEW.server_id, NEW.workspace_id, public.organization_of_workspace(NEW.workspace_id)) THEN
        RAISE EXCEPTION 'The server is not available in this workspace.' USING ERRCODE='23503';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER provider_event_server_owner AFTER INSERT OR UPDATE OF workspace_id,server_id ON public.provider_event
    FOR EACH ROW WHEN (NEW.workspace_id IS NOT NULL) EXECUTE FUNCTION public.check_workspace_server();
ALTER TABLE public.integration_server ADD CONSTRAINT uk_copy_server_type UNIQUE (id,type);

ALTER TABLE public.review_item_copied_identity ADD CONSTRAINT fk_review_item_copied_identity_server
    FOREIGN KEY (server_id,provider_type) REFERENCES public.integration_server(id,type);
CREATE TRIGGER review_item_copied_identity_server_owner AFTER INSERT OR UPDATE OF workspace_id,server_id ON public.review_item_copied_identity
    FOR EACH ROW EXECUTE FUNCTION public.check_workspace_server();

CREATE TRIGGER connection_server_owner AFTER INSERT OR UPDATE OF workspace_id,server_id ON public.connection
    FOR EACH ROW EXECUTE FUNCTION public.check_workspace_server();
CREATE TRIGGER item_server_owner AFTER INSERT OR UPDATE OF workspace_id,server_id ON public.item
    FOR EACH ROW EXECUTE FUNCTION public.check_workspace_server();

ALTER TABLE public.item_connection
    ADD CONSTRAINT fk_item_connection_connection FOREIGN KEY (workspace_id, connection_id, source_tool, server_id)
        REFERENCES public.connection(workspace_id, id, kind, server_id) ON DELETE CASCADE,
    ADD CONSTRAINT fk_item_connection_item FOREIGN KEY (workspace_id, item_id, source_tool, server_id)
        REFERENCES public.item(workspace_id, id, source_tool, server_id) ON DELETE CASCADE,
    ADD CONSTRAINT fk_item_connection_parent FOREIGN KEY (workspace_id, connection_id, parent_item_id)
        REFERENCES public.item_connection(workspace_id, connection_id, item_id) ON DELETE CASCADE;

CREATE INDEX idx_item_connection_item ON public.item_connection (workspace_id, item_id, connection_id);
CREATE INDEX idx_item_connection_parent ON public.item_connection (workspace_id, connection_id, parent_item_id);


-- A relation of one item or part to another. The provider states it, or a text has a link.
-- A part has a type and a key. Without them, the relation is a fact of the item itself.
CREATE TABLE public.item_relation (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    from_item_id bigint NOT NULL,
    from_part_type varchar(64),
    from_part_key text,
    from_version text NOT NULL,
    type varchar(64) NOT NULL,
    native_type varchar(64),
    to_item_id bigint,
    to_link varchar(64),
    to_part_type varchar(64),
    to_part_key text,
    to_version text,
    since timestamptz,
    until timestamptz,
    origin varchar(8) NOT NULL,
    CONSTRAINT ck_item_relation_origin CHECK (origin IN ('PROVIDER', 'TEXT')),
    CONSTRAINT ck_item_relation_from_part CHECK (
        num_nonnulls(from_part_type, from_part_key) IN (0, 2) AND octet_length(from_part_key) <= 1024),
    CONSTRAINT ck_item_relation_to_part CHECK (
        num_nonnulls(to_part_type, to_part_key) IN (0, 2) AND octet_length(to_part_key) <= 1024),
    CONSTRAINT ck_item_relation_period CHECK (until >= since),
    -- A link in a text can wait for an item that is not imported yet.
    CONSTRAINT ck_item_relation_target CHECK (
        num_nonnulls(to_item_id, to_link) = 1
        AND (to_link IS NULL OR (origin = 'TEXT' AND length(to_link) = 64))),
    CONSTRAINT ck_item_relation_self CHECK (
        from_item_id <> to_item_id
        OR (num_nonnulls(from_part_type, to_part_type) = 2
            AND (from_part_type, from_part_key) IS DISTINCT FROM (to_part_type, to_part_key))),
    FOREIGN KEY (workspace_id, connection_id, from_item_id)
        REFERENCES public.item_connection(workspace_id, connection_id, item_id) ON DELETE CASCADE,
    FOREIGN KEY (workspace_id, to_item_id)
        REFERENCES public.item(workspace_id, id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_item_relation_native ON public.item_relation (workspace_id, connection_id, from_item_id,
        from_part_type, from_part_key, type, to_item_id, to_part_type, to_part_key, since) NULLS NOT DISTINCT
    WHERE origin = 'PROVIDER';
CREATE UNIQUE INDEX uq_item_relation_parent ON public.item_relation (workspace_id, connection_id, from_item_id)
    WHERE type = 'parent';
CREATE INDEX idx_item_connection_links ON public.item_connection USING gin (link_keys);
CREATE INDEX idx_item_connection_words ON public.item_connection USING gin (words);

-- Keep a searchable prefix if the vector exceeds PostgreSQL's one MiB limit.
CREATE FUNCTION public.item_words(body text) RETURNS tsvector
    LANGUAGE plpgsql IMMUTABLE STRICT PARALLEL SAFE
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    RETURN strip(to_tsvector('simple', body));
EXCEPTION WHEN program_limit_exceeded THEN
    RETURN strip(to_tsvector('simple', left(body, 32768)));
END
$$;

-- Under row security PostgreSQL cannot use the GIN index for the @@ operator.
CREATE FUNCTION public.matching_items(ws bigint, source bigint, terms text) RETURNS SETOF bigint
    LANGUAGE plpgsql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    PERFORM public.required_organization();
    IF ws IS NULL OR ws IS DISTINCT FROM public.current_owner_workspace() THEN
        RAISE EXCEPTION 'No matching workspace is bound' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN QUERY SELECT item_id FROM public.item_connection
        WHERE workspace_id = ws AND connection_id = source
          AND words @@ plainto_tsquery('simple', terms);
END
$$;

REVOKE ALL ON FUNCTION public.matching_items(bigint, bigint, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.matching_items(bigint, bigint, text) TO hephaestus_app;

CREATE INDEX idx_item_relation_pending ON public.item_relation (workspace_id, to_link) WHERE to_link IS NOT NULL;
CREATE INDEX idx_item_relation_source ON public.item_relation (workspace_id, connection_id, from_item_id, type);
CREATE INDEX idx_item_relation_target ON public.item_relation (workspace_id, to_item_id, type, from_item_id);

ALTER TABLE public.item_relation ENABLE ROW LEVEL SECURITY;
CREATE POLICY item_relation_owner ON public.item_relation TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));

-- What an event changed, one row for each side. A row without content says that the field changed and that
-- Hephaestus does not hold what it was: a free text, a long value, an unknown person, or content that was erased.
CREATE TABLE public.item_event_change (
    workspace_id bigint NOT NULL,
    event_id uuid NOT NULL,
    n smallint NOT NULL,
    field varchar(64) NOT NULL,
    side varchar(3) NOT NULL,
    value text,
    user_id bigint,
    item_id bigint,
    CONSTRAINT item_event_change_pkey PRIMARY KEY (workspace_id, event_id, n),
    CONSTRAINT ck_item_event_change_field CHECK (field ~ '^[a-z][a-z0-9_]*([.][a-z][a-z0-9_]*)?$'),
    CONSTRAINT ck_item_event_change_side CHECK (side IN ('OLD', 'NEW')),
    CONSTRAINT ck_item_event_change_content CHECK (num_nonnulls(value, user_id, item_id) <= 1),
    CONSTRAINT ck_item_event_change_value CHECK (octet_length(value) <= 1024),
    CONSTRAINT sfk_item_event_change_event FOREIGN KEY (event_id, workspace_id)
        REFERENCES public.item_event(id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT sfk_item_event_change_item FOREIGN KEY (item_id, workspace_id)
        REFERENCES public.item(id, workspace_id) ON DELETE SET NULL (item_id),
    CONSTRAINT sfk_item_event_change_user FOREIGN KEY (user_id) REFERENCES public.provider_user(id) ON DELETE SET NULL
);

CREATE INDEX idx_item_event_change_user ON public.item_event_change (user_id);
CREATE INDEX idx_item_event_change_item ON public.item_event_change (workspace_id, item_id);

CREATE FUNCTION public.guard_item_event_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF ROW(NEW.workspace_id, NEW.event_id, NEW.n, NEW.field, NEW.side)
        IS DISTINCT FROM ROW(OLD.workspace_id, OLD.event_id, OLD.n, OLD.field, OLD.side)
        OR (NEW.value IS NOT NULL AND NEW.value IS DISTINCT FROM OLD.value)
        OR (NEW.user_id IS NOT NULL AND NEW.user_id IS DISTINCT FROM OLD.user_id)
        OR (NEW.item_id IS NOT NULL AND NEW.item_id IS DISTINCT FROM OLD.item_id) THEN
        RAISE EXCEPTION 'what an event changed can only be removed' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER item_event_change_facts AFTER UPDATE ON public.item_event_change
    FOR EACH ROW EXECUTE FUNCTION public.guard_item_event_change();

CREATE FUNCTION public.item_event_change_skips_erased_user() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    IF NEW.user_id IS NOT NULL AND public.scm_user_erased(NEW.user_id) THEN
        NEW.user_id := NULL;
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER trg_item_event_change_skips_erased_user BEFORE INSERT OR UPDATE OF user_id ON public.item_event_change
    FOR EACH ROW EXECUTE FUNCTION public.item_event_change_skips_erased_user();
ALTER TABLE public.item_event_change ENABLE ALWAYS TRIGGER trg_item_event_change_skips_erased_user;

ALTER TABLE public.item_event ENABLE ROW LEVEL SECURITY;
CREATE POLICY item_event_owner ON public.item_event TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

ALTER TABLE public.item_event_change ENABLE ROW LEVEL SECURITY;
CREATE POLICY item_event_change_owner ON public.item_event_change TO hephaestus_app USING ((workspace_id = (SELECT public.required_workspace()))) WITH CHECK ((workspace_id = (SELECT public.required_workspace())));

-- Shared native rows can disappear in a different workspace or during erasure outside any workspace.
-- A trigger can invalidate only the imports of the row that changed, and returns no workspace data.
-- It removes each mention of the item and names no part type: the index writes the mentions of all parts together.
CREATE FUNCTION public.clear_work_description() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    WITH copies AS (
        UPDATE public.item_connection c SET words = NULL, link_keys = NULL
        FROM public.item i
        WHERE i.server_id = OLD.server_id AND i.kind = TG_ARGV[0] AND i.native_number = OLD.native_id
          AND c.workspace_id = i.workspace_id AND c.item_id = i.id
        RETURNING c.workspace_id, c.connection_id, c.item_id
    )
    DELETE FROM public.item_relation r USING copies c
    WHERE r.workspace_id = c.workspace_id AND r.connection_id = c.connection_id
      AND r.from_item_id = c.item_id AND r.type = 'mentions';
    RETURN NULL;
END
$$;
REVOKE ALL ON FUNCTION public.clear_work_description() FROM PUBLIC, hephaestus_app;

CREATE TRIGGER clear_description_after_edit AFTER UPDATE ON github.issue
    FOR EACH ROW WHEN (OLD.title IS DISTINCT FROM NEW.title OR OLD.body IS DISTINCT FROM NEW.body
        OR OLD.deleted_at IS DISTINCT FROM NEW.deleted_at OR OLD.authored_text_erased IS DISTINCT FROM NEW.authored_text_erased)
    EXECUTE FUNCTION public.clear_work_description('github.issue');
CREATE TRIGGER clear_description_after_delete AFTER DELETE ON github.issue
    FOR EACH ROW EXECUTE FUNCTION public.clear_work_description('github.issue');

CREATE TRIGGER clear_description_after_edit AFTER UPDATE ON github.pull_request
    FOR EACH ROW WHEN (OLD.title IS DISTINCT FROM NEW.title OR OLD.body IS DISTINCT FROM NEW.body
        OR OLD.deleted_at IS DISTINCT FROM NEW.deleted_at OR OLD.authored_text_erased IS DISTINCT FROM NEW.authored_text_erased)
    EXECUTE FUNCTION public.clear_work_description('github.pull_request');
CREATE TRIGGER clear_description_after_delete AFTER DELETE ON github.pull_request
    FOR EACH ROW EXECUTE FUNCTION public.clear_work_description('github.pull_request');

CREATE TRIGGER clear_description_after_edit AFTER UPDATE ON gitlab.issue
    FOR EACH ROW WHEN (OLD.title IS DISTINCT FROM NEW.title OR OLD.description IS DISTINCT FROM NEW.description
        OR OLD.deleted_at IS DISTINCT FROM NEW.deleted_at OR OLD.authored_text_erased IS DISTINCT FROM NEW.authored_text_erased
        OR OLD.confidential IS DISTINCT FROM NEW.confidential)
    EXECUTE FUNCTION public.clear_work_description('gitlab.work_item');
CREATE TRIGGER clear_description_after_delete AFTER DELETE ON gitlab.issue
    FOR EACH ROW EXECUTE FUNCTION public.clear_work_description('gitlab.work_item');

CREATE TRIGGER clear_description_after_edit AFTER UPDATE ON gitlab.merge_request
    FOR EACH ROW WHEN (OLD.title IS DISTINCT FROM NEW.title OR OLD.description IS DISTINCT FROM NEW.description
        OR OLD.deleted_at IS DISTINCT FROM NEW.deleted_at OR OLD.authored_text_erased IS DISTINCT FROM NEW.authored_text_erased)
    EXECUTE FUNCTION public.clear_work_description('gitlab.merge_request');
CREATE TRIGGER clear_description_after_delete AFTER DELETE ON gitlab.merge_request
    FOR EACH ROW EXECUTE FUNCTION public.clear_work_description('gitlab.merge_request');

-- GitHub Discussions and Projects. Each connection has its own copy, under GitHub's node IDs.
CREATE TABLE github.discussion (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    id varchar(255) NOT NULL,
    item_id bigint NOT NULL,
    number integer NOT NULL,
    author_subject varchar(255),
    title text,
    body text,
    category_id varchar(255) NOT NULL,
    category varchar(255) NOT NULL,
    answerable boolean NOT NULL,
    answer_id varchar(255),
    chosen_by_subject varchar(255),
    answer_chosen_at timestamptz,
    closed boolean NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    observed_at timestamptz NOT NULL,
    url text NOT NULL,
    PRIMARY KEY (workspace_id, connection_id, id),
    CONSTRAINT uk_discussion_item UNIQUE (workspace_id, connection_id, item_id),
    CONSTRAINT ck_discussion_answer CHECK (answer_id IS NOT NULL OR (chosen_by_subject IS NULL AND answer_chosen_at IS NULL)),
    FOREIGN KEY (workspace_id, connection_id, item_id)
        REFERENCES public.item_connection(workspace_id, connection_id, item_id) ON DELETE CASCADE
);

CREATE TABLE github.discussion_comment (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    id varchar(255) NOT NULL,
    item_id bigint NOT NULL,
    parent_id varchar(255),
    deleted_at timestamptz,
    author_subject varchar(255),
    body text,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    url text NOT NULL,
    PRIMARY KEY (workspace_id, connection_id, id),
    CONSTRAINT uk_discussion_comment_item UNIQUE (workspace_id, connection_id, item_id, id),
    CONSTRAINT ck_discussion_comment_parent CHECK (parent_id <> id),
    CONSTRAINT ck_discussion_comment_deleted CHECK (deleted_at IS NULL OR (author_subject IS NULL AND body IS NULL)),
    FOREIGN KEY (workspace_id, connection_id, item_id)
        REFERENCES github.discussion(workspace_id, connection_id, item_id) ON DELETE CASCADE,
    CONSTRAINT fk_discussion_comment_parent FOREIGN KEY (workspace_id, connection_id, item_id, parent_id)
        REFERENCES github.discussion_comment(workspace_id, connection_id, item_id, id) DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX idx_discussion_comment_parent ON github.discussion_comment (workspace_id, connection_id, item_id, parent_id);
CREATE INDEX idx_discussion_comment_list ON github.discussion_comment (workspace_id, connection_id, item_id, created_at, id);

ALTER TABLE github.discussion ADD CONSTRAINT fk_discussion_answer FOREIGN KEY (workspace_id, connection_id, item_id, answer_id)
    REFERENCES github.discussion_comment(workspace_id, connection_id, item_id, id) DEFERRABLE INITIALLY DEFERRED;
CREATE INDEX idx_discussion_answer ON github.discussion (workspace_id, connection_id, item_id, answer_id);

CREATE TABLE github.project (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    id varchar(255) NOT NULL,
    item_id bigint NOT NULL,
    owner_id varchar(255) NOT NULL,
    number integer NOT NULL,
    creator_subject varchar(255),
    title text,
    description text,
    readme text,
    closed boolean NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    observed_at timestamptz NOT NULL,
    url text NOT NULL,
    PRIMARY KEY (workspace_id, connection_id, id),
    CONSTRAINT uk_project_item UNIQUE (workspace_id, connection_id, item_id),
    FOREIGN KEY (workspace_id, connection_id, item_id)
        REFERENCES public.item_connection(workspace_id, connection_id, item_id) ON DELETE CASCADE
);

CREATE TABLE github.project_item (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    id varchar(255) NOT NULL,
    item_id bigint NOT NULL,
    member_item_id bigint NOT NULL,
    archived boolean NOT NULL,
    updated_at timestamptz NOT NULL,
    PRIMARY KEY (workspace_id, connection_id, id),
    CONSTRAINT uk_project_item_member UNIQUE (workspace_id, connection_id, item_id, member_item_id),
    FOREIGN KEY (workspace_id, connection_id, item_id)
        REFERENCES github.project(workspace_id, connection_id, item_id) ON DELETE CASCADE,
    FOREIGN KEY (workspace_id, connection_id, member_item_id)
        REFERENCES public.item_connection(workspace_id, connection_id, item_id) ON DELETE CASCADE
);
CREATE INDEX idx_project_item_member ON github.project_item (workspace_id, connection_id, member_item_id);

CREATE TABLE github.project_field (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    id varchar(255) NOT NULL,
    item_id bigint NOT NULL,
    name varchar(255) NOT NULL,
    data_type varchar(255) NOT NULL,
    issue_field_id varchar(255),
    PRIMARY KEY (workspace_id, connection_id, id),
    FOREIGN KEY (workspace_id, connection_id, item_id)
        REFERENCES github.project(workspace_id, connection_id, item_id) ON DELETE CASCADE
);
CREATE INDEX idx_project_field_project ON github.project_field (workspace_id, connection_id, item_id);

-- An iteration has a start and a duration. An option of a select field has neither.
CREATE TABLE github.project_field_option (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    field_id varchar(255) NOT NULL,
    id varchar(255) NOT NULL,
    name varchar(255) NOT NULL,
    start_date date,
    duration integer,
    PRIMARY KEY (workspace_id, connection_id, field_id, id),
    CONSTRAINT ck_project_field_option_iteration CHECK ((start_date IS NULL) = (duration IS NULL)),
    FOREIGN KEY (workspace_id, connection_id, field_id)
        REFERENCES github.project_field(workspace_id, connection_id, id) ON DELETE CASCADE
);

-- The options and the iteration are the choice of the person who set the value. They stay in this row with their names,
-- so an export gives them and an erasure clears them with the person.
CREATE TABLE github.project_field_value (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    id varchar(255) NOT NULL,
    membership_id varchar(255) NOT NULL,
    field_id varchar(255) NOT NULL,
    creator_subject varchar(255),
    text_value text,
    number_value numeric,
    date_value date,
    options jsonb,
    updated_at timestamptz NOT NULL,
    PRIMARY KEY (workspace_id, connection_id, id),
    CONSTRAINT uk_project_field_value UNIQUE (workspace_id, connection_id, membership_id, field_id),
    CONSTRAINT ck_project_field_value_options CHECK (jsonb_typeof(options) = 'array'),
    CONSTRAINT ck_project_field_value_one CHECK (num_nonnulls(text_value, number_value, date_value, options) <= 1),
    FOREIGN KEY (workspace_id, connection_id, membership_id)
        REFERENCES github.project_item(workspace_id, connection_id, id) ON DELETE CASCADE,
    FOREIGN KEY (workspace_id, connection_id, field_id)
        REFERENCES github.project_field(workspace_id, connection_id, id) ON DELETE CASCADE
);
CREATE INDEX idx_project_field_value_field ON github.project_field_value (workspace_id, connection_id, field_id);

CREATE TABLE github.project_status_update (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    id varchar(255) NOT NULL,
    item_id bigint NOT NULL,
    creator_subject varchar(255),
    body text,
    status varchar(255),
    start_date date,
    target_date date,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    PRIMARY KEY (workspace_id, connection_id, id),
    FOREIGN KEY (workspace_id, connection_id, item_id)
        REFERENCES github.project(workspace_id, connection_id, item_id) ON DELETE CASCADE
);
CREATE INDEX idx_project_status_update_list ON github.project_status_update (workspace_id, connection_id, item_id, created_at DESC, id DESC);

CREATE TABLE github.discussion_label (
    workspace_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    discussion_id varchar(255) NOT NULL,
    label_id bigint NOT NULL REFERENCES github.label(id) ON DELETE CASCADE,
    PRIMARY KEY (workspace_id, connection_id, discussion_id, label_id),
    FOREIGN KEY (workspace_id, connection_id, discussion_id)
        REFERENCES github.discussion(workspace_id, connection_id, id) ON DELETE CASCADE
);
CREATE INDEX idx_discussion_label_label ON github.discussion_label (label_id);

-- Each relation of a workspace, one row per connection that states it. A provider table that holds a relation adds its
-- own branch, and item_relation then has no copy of it. Access to the two ends is checked by the reader of this view.
-- The home of an item, such as its repository, is a column of item_connection and has such a branch.
CREATE VIEW public.relation_edge WITH (security_invoker='true') AS
 SELECT r.workspace_id, r.connection_id, r.id::text AS key,
    r.from_item_id, r.from_part_type, r.from_part_key, r.from_version,
    r.type, r.native_type,
    r.to_item_id, r.to_part_type, r.to_part_key, r.to_version,
    r.since, r.until, r.origin, NULL::jsonb AS fields
   FROM public.item_relation r
  WHERE r.to_item_id IS NOT NULL
UNION ALL
-- GitHub gives the time of the last change of a project item, but not its start.
-- A field value has the key "field id:field name:option id", or "value" in place of the option.
-- A relation has no author to ask, so the words of a person who chose No AI are left out here.
 SELECT m.workspace_id, m.connection_id, m.id::text,
    m.member_item_id, NULL, NULL, NULL,
    'planned_in', 'ProjectV2Item',
    m.item_id, NULL, NULL, NULL,
    NULL, NULL, 'PROVIDER',
    jsonb_build_object('membership', m.id, 'archived', m.archived::text,
        'updatedAt', to_char(m.updated_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'))
    || coalesce((
        SELECT jsonb_object_agg(f.id || ':' || f.name || ':' || coalesce(chosen.id, 'value') || shown.suffix, shown.value)
        FROM github.project_field_value v
        JOIN public.item_connection c ON c.workspace_id = v.workspace_id AND c.connection_id = v.connection_id
            AND c.item_id = m.item_id
        JOIN github.project_field f ON f.workspace_id = v.workspace_id AND f.connection_id = v.connection_id
            AND f.id = v.field_id
        LEFT JOIN LATERAL jsonb_to_recordset(v.options) chosen(id text, name text) ON true
        LEFT JOIN github.project_field_option o ON o.workspace_id = v.workspace_id
            AND o.connection_id = v.connection_id AND o.field_id = v.field_id
            AND o.id = chosen.id
        CROSS JOIN LATERAL (VALUES
            ('', coalesce(v.text_value, v.number_value::text, v.date_value::text, chosen.name)),
            (':start', o.start_date::text),
            (':duration', o.duration::text)) shown(suffix, value)
        WHERE v.workspace_id = m.workspace_id AND v.connection_id = m.connection_id AND v.membership_id = m.id
          AND shown.value IS NOT NULL
          AND (v.creator_subject IS NULL OR NOT public.person_identity_erased(c.server_id, v.creator_subject, ''))
          AND (v.text_value IS NULL OR NOT EXISTS (SELECT FROM public.person_view p
              WHERE p.refuses_ai AND p.server_id = c.server_id AND p.provider_user_key = v.creator_subject))
    ), '{}'::jsonb)
   FROM github.project_item m
UNION ALL
 SELECT c.workspace_id, c.connection_id, 'in:' || c.item_id AS key,
    c.item_id AS from_item_id, NULL AS from_part_type, NULL AS from_part_key, NULL AS from_version,
    'contained_in' AS type, NULL AS native_type,
    c.parent_item_id AS to_item_id, NULL AS to_part_type, NULL AS to_part_key, NULL AS to_version,
    NULL::timestamp with time zone AS since, NULL::timestamp with time zone AS until, 'PROVIDER' AS origin,
    NULL::jsonb AS fields
   FROM public.item_connection c
  WHERE c.parent_item_id IS NOT NULL;

-- The words and the mentions of an item come from all its texts. An erasure has no workspace, so the owner of the
-- function clears them. The writer stores both again after its rows.
CREATE FUNCTION public.clear_item_text() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    UPDATE public.item_connection SET words = NULL
    WHERE (workspace_id, connection_id, item_id) = (OLD.workspace_id, OLD.connection_id, OLD.item_id) AND words IS NOT NULL;
    DELETE FROM public.item_relation
    WHERE (workspace_id, connection_id, from_item_id) = (OLD.workspace_id, OLD.connection_id, OLD.item_id)
      AND type = 'mentions';
    RETURN NULL;
END
$$;
REVOKE ALL ON FUNCTION public.clear_item_text() FROM PUBLIC, hephaestus_app;

CREATE TRIGGER clear_text_after_edit AFTER UPDATE ON github.discussion
    FOR EACH ROW WHEN (OLD.title IS DISTINCT FROM NEW.title OR OLD.body IS DISTINCT FROM NEW.body)
    EXECUTE FUNCTION public.clear_item_text();
CREATE TRIGGER clear_text_after_delete AFTER DELETE ON github.discussion
    FOR EACH ROW EXECUTE FUNCTION public.clear_item_text();
CREATE TRIGGER clear_text_after_edit AFTER UPDATE ON github.discussion_comment
    FOR EACH ROW WHEN (OLD.body IS DISTINCT FROM NEW.body)
    EXECUTE FUNCTION public.clear_item_text();
CREATE TRIGGER clear_text_after_delete AFTER DELETE ON github.discussion_comment
    FOR EACH ROW EXECUTE FUNCTION public.clear_item_text();
CREATE TRIGGER clear_text_after_edit AFTER UPDATE ON github.project
    FOR EACH ROW WHEN (OLD.title IS DISTINCT FROM NEW.title OR OLD.description IS DISTINCT FROM NEW.description OR OLD.readme IS DISTINCT FROM NEW.readme)
    EXECUTE FUNCTION public.clear_item_text();
CREATE TRIGGER clear_text_after_delete AFTER DELETE ON github.project
    FOR EACH ROW EXECUTE FUNCTION public.clear_item_text();
CREATE TRIGGER clear_text_after_edit AFTER UPDATE ON github.project_status_update
    FOR EACH ROW WHEN (OLD.body IS DISTINCT FROM NEW.body)
    EXECUTE FUNCTION public.clear_item_text();
CREATE TRIGGER clear_text_after_delete AFTER DELETE ON github.project_status_update
    FOR EACH ROW EXECUTE FUNCTION public.clear_item_text();

DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['discussion','discussion_comment','discussion_label','project','project_item','project_field',
            'project_field_option','project_field_value','project_status_update'] LOOP
        EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON github.%I TO hephaestus_app', t);
        EXECUTE format('ALTER TABLE github.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY %1$s_owner ON github.%1$I TO hephaestus_app
            USING (workspace_id = (SELECT public.required_workspace()))
            WITH CHECK (workspace_id = (SELECT public.required_workspace()))', t);
    END LOOP;
END $$;
SELECT public.install_tool_person_policies('github','GITHUB');

CREATE TABLE public.agreed_moment (
    id uuid PRIMARY KEY,
    workspace_id bigint NOT NULL REFERENCES public.workspace(id) ON DELETE CASCADE,
    run_id uuid,
    destination varchar(255) NOT NULL,
    cause_id text NOT NULL,
    due_at timestamptz NOT NULL,
    item_id bigint,
    connection_id bigint,
    account_id bigint REFERENCES public.account(id) ON DELETE CASCADE,
    workflow_id uuid,
    step varchar(255),
    selector varchar(255),
    reached_by varchar(255),
    delivered boolean NOT NULL,
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, workflow_id, step),
    CHECK ((item_id IS NULL) = (connection_id IS NULL)),
    FOREIGN KEY (workspace_id, workflow_id) REFERENCES public.review_assignment(workspace_id, run_id) ON DELETE CASCADE
);

CREATE INDEX idx_moment_due ON public.agreed_moment (workspace_id, run_id, due_at);
CREATE UNIQUE INDEX uk_moment_session ON public.agreed_moment (workspace_id, step)
    WHERE item_id IS NOT NULL AND workflow_id IS NULL;

ALTER TABLE public.agreed_moment ENABLE ROW LEVEL SECURITY;
CREATE POLICY agreed_moment_owner ON public.agreed_moment TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));

CREATE FUNCTION public.workspaces_with_session_moments(p_now timestamptz) RETURNS SETOF bigint
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT DISTINCT m.workspace_id FROM public.agreed_moment m
    WHERE m.item_id IS NOT NULL AND workflow_id IS NULL AND run_id IS NULL AND due_at <= p_now AND reached_by IS NULL
      AND public.workspace_in_current_organization(m.workspace_id)
$$;

REVOKE ALL ON FUNCTION public.workspaces_with_session_moments(timestamptz) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.workspaces_with_session_moments(timestamptz) TO hephaestus_app;

ALTER TABLE public.person_quiet ADD CONSTRAINT fk_person_quiet_moment FOREIGN KEY (workspace_id, moment_id)
    REFERENCES public.agreed_moment(workspace_id, id) ON DELETE CASCADE;
ALTER TABLE public.review_schedule ADD CONSTRAINT fk_review_schedule_moment FOREIGN KEY (workspace_id, moment_id)
    REFERENCES public.agreed_moment(workspace_id, id) ON DELETE CASCADE;

CREATE FUNCTION public.remove_owned_moment(p_workspace bigint, p_moment uuid) RETURNS void
    LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.agreed_moment WHERE workspace_id=p_workspace AND id=p_moment
$$;
REVOKE ALL ON FUNCTION public.remove_owned_moment(bigint, uuid) FROM PUBLIC, hephaestus_app;
GRANT EXECUTE ON FUNCTION public.remove_owned_moment(bigint, uuid) TO hephaestus_app;

CREATE FUNCTION public.delete_owned_moment() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM public.remove_owned_moment(OLD.workspace_id, OLD.moment_id);
    RETURN NULL;
END $$;

CREATE TRIGGER delete_quiet_moment AFTER DELETE ON public.person_quiet
    FOR EACH ROW EXECUTE FUNCTION public.delete_owned_moment();
CREATE TRIGGER delete_schedule_moment AFTER DELETE ON public.review_schedule
    FOR EACH ROW EXECUTE FUNCTION public.delete_owned_moment();

-- A pending write loses its authority with its copy. Keep receipts and undo requests.
ALTER TABLE public.agent_action
    ADD COLUMN connection_id bigint GENERATED ALWAYS AS (CASE WHEN kind='INTEGRATION' AND ended_at IS NULL
        AND action_source #>> '{source,undo}'='false' THEN (action_source #>> '{source,owner,connection}')::bigint END) STORED,
    ADD COLUMN item_id bigint GENERATED ALWAYS AS (CASE WHEN kind='INTEGRATION' AND ended_at IS NULL
        AND action_source #>> '{source,undo}'='false' THEN (action_source #>> '{source,item}')::bigint END) STORED,
    ADD COLUMN target_account_id bigint GENERATED ALWAYS AS (CASE WHEN kind='INTEGRATION' AND ended_at IS NULL
        AND action_source #>> '{source,undo}'='false' THEN (action_source #>> '{source,targetAccount}')::bigint END) STORED,
    ADD COLUMN organization_id bigint DEFAULT public.current_organization() REFERENCES public.organization(id),
    ADD CONSTRAINT ck_action_organization CHECK (organization_id IS NOT NULL OR (workspace_id IS NULL AND subject_account_id IS NULL)),
    ADD CONSTRAINT ck_action_target CHECK (kind <> 'INTEGRATION' OR ended_at IS NOT NULL
        OR (action_source #>> '{source,undo}') IS NOT DISTINCT FROM 'true'
        OR (workspace_id IS NOT NULL AND organization_id IS NOT NULL AND connection_id IS NOT NULL
            AND num_nonnulls(item_id,target_account_id)=1)),
    ADD FOREIGN KEY (organization_id,workspace_id) REFERENCES public.workspace(organization_id,id) ON DELETE CASCADE,
    ADD FOREIGN KEY (organization_id,subject_account_id) REFERENCES public.account(organization_id,id) ON DELETE CASCADE,
    ADD FOREIGN KEY (organization_id,target_account_id) REFERENCES public.account(organization_id,id) ON DELETE CASCADE,
    ADD FOREIGN KEY (connection_id,workspace_id) REFERENCES public.connection(id,workspace_id) ON DELETE CASCADE;

CREATE UNIQUE INDEX ux_agent_action_lane_executing ON public.agent_action USING btree (organization_id, workspace_id, lane_key) NULLS NOT DISTINCT WHERE ((state)::text = 'EXECUTING'::text);
CREATE INDEX idx_agent_action_item ON public.agent_action (workspace_id, connection_id, item_id);
CREATE INDEX idx_agent_action_restore_marked ON public.agent_action (workspace_id, restore_barrier_at, created_at, id) WHERE restore_barrier_at IS NOT NULL;

-- A write past the fence can still return a receipt. A restore check can still find one.
CREATE FUNCTION public.withdraw_item_actions() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE public.agent_action
       SET state='CANCELLED', stop_reason='WITHDRAWN', payload=NULL, leased_until=NULL,
           ended_at=statement_timestamp(), updated_at=statement_timestamp()
     WHERE (workspace_id, connection_id, item_id) = (OLD.workspace_id, OLD.connection_id, OLD.item_id)
       AND ended_at IS NULL AND write_started_at IS NULL AND restore_outcome IS DISTINCT FROM 'PENDING';
    RETURN NULL;
END $$;

CREATE TRIGGER withdraw_item_actions AFTER DELETE ON public.item_connection
    FOR EACH ROW EXECUTE FUNCTION public.withdraw_item_actions();

CREATE INDEX idx_agent_action_target ON public.agent_action (organization_id, target_account_id) WHERE target_account_id IS NOT NULL;

CREATE TABLE public.personal_message_place (
    organization_id bigint DEFAULT public.current_organization() NOT NULL,
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,
    id uuid NOT NULL,
    connection_id bigint NOT NULL,
    channel text NOT NULL,
    sender text NOT NULL,
    native_id text NOT NULL,
    thread text,
    revision text NOT NULL,
    removed boolean NOT NULL DEFAULT false,
    PRIMARY KEY (organization_id,id),
    UNIQUE (organization_id,workspace_id,connection_id,channel,native_id),
    UNIQUE (organization_id,workspace_id,account_id,connection_id,channel,id),
    FOREIGN KEY (organization_id,workspace_id) REFERENCES public.workspace(organization_id,id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id,account_id) REFERENCES public.account(organization_id,id) ON DELETE CASCADE,
    FOREIGN KEY (connection_id,workspace_id) REFERENCES public.connection(id,workspace_id) ON DELETE CASCADE
);

CREATE INDEX idx_personal_place_connection ON public.personal_message_place (workspace_id,connection_id);
CREATE INDEX idx_personal_place_account ON public.personal_message_place (organization_id,account_id);
ALTER TABLE slack.direct_message_grant ENABLE ROW LEVEL SECURITY;
CREATE POLICY direct_message_grant_owner ON slack.direct_message_grant TO hephaestus_app
    USING (workspace_id=(SELECT public.workspace_or_account())) WITH CHECK (workspace_id=(SELECT public.workspace_or_account()));
CREATE POLICY direct_message_grant_export ON slack.direct_message_grant FOR SELECT TO hephaestus_app
    USING (account_id=(SELECT public.current_owner_account()));
CREATE POLICY direct_message_grant_erasure ON slack.direct_message_grant FOR DELETE TO hephaestus_app
    USING (account_id=(SELECT public.current_owner_account()));

ALTER TABLE public.personal_message_place ENABLE ROW LEVEL SECURITY;
CREATE POLICY place_owner ON public.personal_message_place TO hephaestus_app
    USING (workspace_id=(SELECT public.workspace_or_account())) WITH CHECK (workspace_id=(SELECT public.workspace_or_account()));
CREATE POLICY place_export ON public.personal_message_place FOR SELECT TO hephaestus_app
    USING (account_id=(SELECT public.current_owner_account()));
CREATE POLICY place_erasure ON public.personal_message_place FOR DELETE TO hephaestus_app
    USING (account_id=(SELECT public.current_owner_account()));
CREATE TRIGGER place_export_changed AFTER INSERT OR UPDATE OR DELETE ON public.personal_message_place
    FOR EACH ROW EXECUTE FUNCTION public.profile_export_changed();
GRANT SELECT,INSERT,UPDATE,DELETE ON public.personal_message_place TO hephaestus_app;

CREATE TABLE public.personal_message_delivery (
    place_id uuid NOT NULL,
    FOREIGN KEY (organization_id,workspace_id,account_id,connection_id,channel,place_id)
        REFERENCES public.personal_message_place(organization_id,workspace_id,account_id,connection_id,channel,id)
        ON UPDATE CASCADE ON DELETE CASCADE,
    organization_id bigint DEFAULT public.current_organization() NOT NULL,
    account_id bigint NOT NULL,
    message_id uuid NOT NULL,
    connection_id bigint NOT NULL,
    channel text NOT NULL,
    workspace_id bigint NOT NULL,
    delivery_key text NOT NULL,
    state text NOT NULL,
    native_id text,
    updated_at timestamptz NOT NULL,
    PRIMARY KEY (organization_id, workspace_id, account_id, message_id),
    FOREIGN KEY (organization_id,workspace_id) REFERENCES public.workspace(organization_id,id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id,account_id) REFERENCES public.account(organization_id,id) ON DELETE CASCADE,
    FOREIGN KEY (connection_id,workspace_id) REFERENCES public.connection(id,workspace_id) ON DELETE CASCADE
);

CREATE INDEX idx_personal_delivery_account ON public.personal_message_delivery (organization_id,account_id);
CREATE INDEX idx_personal_delivery_connection ON public.personal_message_delivery (workspace_id,connection_id);
ALTER TABLE public.personal_message_delivery ENABLE ROW LEVEL SECURITY;
CREATE POLICY delivery_owner ON public.personal_message_delivery TO hephaestus_app
    USING (workspace_id=(SELECT public.workspace_or_account())) WITH CHECK (workspace_id=(SELECT public.workspace_or_account()));
CREATE POLICY delivery_export ON public.personal_message_delivery FOR SELECT TO hephaestus_app
    USING (account_id=(SELECT public.current_owner_account()));
CREATE POLICY delivery_erasure ON public.personal_message_delivery FOR DELETE TO hephaestus_app
    USING (account_id=(SELECT public.current_owner_account()));
CREATE TRIGGER delivery_export_changed AFTER INSERT OR UPDATE OR DELETE ON public.personal_message_delivery
    FOR EACH ROW EXECUTE FUNCTION public.profile_export_changed();
GRANT SELECT,INSERT,UPDATE,DELETE ON public.personal_message_delivery TO hephaestus_app;

-- The members whom a connection listed when it was last read.
CREATE TABLE public.connection_member (
    workspace_id bigint NOT NULL,
    account_id bigint NOT NULL,
    connection_id bigint NOT NULL,
    CONSTRAINT connection_memberpk PRIMARY KEY (workspace_id, account_id, connection_id),
    CONSTRAINT sfk_connection_member_membership FOREIGN KEY (workspace_id, account_id)
        REFERENCES public.membership(workspace_id, account_id) ON DELETE CASCADE,
    CONSTRAINT sfk_connection_member_connection FOREIGN KEY (workspace_id, connection_id)
        REFERENCES public.connection(workspace_id, id) ON DELETE CASCADE
);
CREATE INDEX idx_connection_member_connection ON public.connection_member (workspace_id, connection_id);
GRANT SELECT, INSERT, UPDATE, DELETE ON public.connection_member TO hephaestus_app;
ALTER TABLE public.connection_member ENABLE ROW LEVEL SECURITY;
CREATE POLICY connection_member_owner ON public.connection_member TO hephaestus_app
    USING (workspace_id = (SELECT public.workspace_or_account()))
    WITH CHECK (workspace_id = (SELECT public.workspace_or_account()));
CREATE POLICY connection_member_export ON public.connection_member FOR SELECT TO hephaestus_app
    USING (account_id = (SELECT public.current_owner_account()));
CREATE POLICY connection_member_erasure ON public.connection_member FOR DELETE TO hephaestus_app
    USING (account_id = (SELECT public.current_owner_account()));

DO $$
DECLARE t regclass;
BEGIN
    FOREACH t IN ARRAY ARRAY['public.agreed_moment', 'public.artifact_reference',
                            'outline.document', 'slack.thread']::regclass[] LOOP
        EXECUTE format('ALTER TABLE %s ADD FOREIGN KEY (workspace_id, connection_id, item_id)
            REFERENCES public.item_connection(workspace_id, connection_id, item_id) ON DELETE CASCADE', t);
        EXECUTE format('CREATE INDEX ON %s (workspace_id, connection_id, item_id)', t);
    END LOOP;
END $$;

CREATE INDEX idx_artifact_reference_owner ON public.artifact_reference (workspace_id, owner_kind, owner_id);
CREATE INDEX idx_artifact_reference_reader ON public.artifact_reference (workspace_id, authority);

CREATE FUNCTION public.release_artifact() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE public.artifact a SET unreferenced_at=now()
    WHERE (a.workspace_id, a.id) = (OLD.workspace_id, OLD.artifact_id)
      AND NOT EXISTS (SELECT FROM public.artifact_reference r
                      WHERE (r.workspace_id, r.artifact_id) = (a.workspace_id, a.id));
    RETURN NULL;
END $$;

CREATE TRIGGER release_artifact AFTER DELETE ON public.artifact_reference
    FOR EACH ROW EXECUTE FUNCTION public.release_artifact();

-- Serialize the last two releases of one object before the delete trigger checks for other references.
CREATE FUNCTION public.release_artifacts(p_workspace bigint, p_kind text, p_owner uuid)
    RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    PERFORM a.id FROM public.artifact a
    JOIN public.artifact_reference r ON (r.workspace_id,r.artifact_id)=(a.workspace_id,a.id)
    WHERE a.workspace_id=p_workspace AND r.owner_kind=p_kind AND r.owner_id=p_owner
    ORDER BY a.id FOR UPDATE OF a;
    DELETE FROM public.artifact_reference
    WHERE workspace_id=p_workspace AND owner_kind=p_kind AND owner_id=p_owner;
END $$;
REVOKE ALL ON FUNCTION public.release_artifacts(bigint,text,uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.release_artifacts(bigint,text,uuid) TO hephaestus_app;

CREATE FUNCTION public.release_owned_artifacts() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM public.release_artifacts(OLD.workspace_id,TG_ARGV[0],OLD.id);
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION public.release_owned_artifacts() FROM PUBLIC, hephaestus_app;
CREATE TRIGGER release_finding_artifacts AFTER DELETE ON public.finding
    FOR EACH ROW EXECUTE FUNCTION public.release_owned_artifacts('FINDING');
CREATE TRIGGER release_check_artifacts AFTER DELETE ON public.review_check
    FOR EACH ROW EXECUTE FUNCTION public.release_owned_artifacts('CHECK');

-- Learning: outcomes say what someone can do, activities are what someone does to get there, and resources explain it.
-- A text lies in a version. A published version stays as it is; an entry has at most one draft.
CREATE TABLE public.learning_entry (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL REFERENCES public.workspace (id),
    type varchar(32) NOT NULL CONSTRAINT ck_learning_entry_type
        CHECK (type IN ('COMPETENCY', 'LEARNING_OUTCOME', 'ACTIVITY', 'PRACTICE', 'GUIDE', 'EXAMPLE', 'CASE')),
    kind varchar(32) GENERATED ALWAYS AS (CASE WHEN type IN ('COMPETENCY', 'LEARNING_OUTCOME') THEN 'OUTCOME'
        WHEN type = 'ACTIVITY' THEN 'ACTIVITY' ELSE 'RESOURCE' END) STORED,
    key varchar(64) NOT NULL CONSTRAINT ck_learning_entry_key CHECK (key ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND length(key) >= 3),
    "position" integer CHECK ("position" >= 0),                 -- of a competency in the workspace. Everything else has its place in a link
    icon varchar(64),
    color varchar(32),
    CONSTRAINT ck_learning_entry_position CHECK ((type = 'COMPETENCY') = ("position" IS NOT NULL)),
    CONSTRAINT ck_learning_entry_look CHECK (type = 'COMPETENCY' OR num_nonnulls(icon, color) = 0),
    state varchar(8) NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'ACTIVE', 'ARCHIVED')),
    current_version_id bigint,
    catalog_key varchar(64),                                   -- the entry of the instance catalog that it came from
    catalog_version_id bigint,                                 -- the catalog's text at the admin's last decision
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_learning_entry_current CHECK ((state = 'DRAFT') = (current_version_id IS NULL)),
    CONSTRAINT ck_learning_entry_catalog CHECK ((catalog_key IS NULL) = (catalog_version_id IS NULL)),
    CONSTRAINT uk_learning_entry_key UNIQUE (workspace_id, key),
    CONSTRAINT uk_learning_entry_workspace UNIQUE (id, workspace_id),
    CONSTRAINT uk_learning_entry_kind UNIQUE (id, kind, workspace_id),
    CONSTRAINT uk_learning_entry_type UNIQUE (id, type, workspace_id)
);
-- Names one save of one draft. A number never comes back, so an old page cannot pass for the draft of today.
CREATE SEQUENCE public.learning_draft_revision_seq AS integer;
CREATE TABLE public.learning_entry_version (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    learning_entry_id bigint NOT NULL,
    type varchar(32) NOT NULL,                                 -- of its entry
    number integer NOT NULL CHECK (number >= 1),
    name varchar(128) NOT NULL CHECK (btrim(name) <> ''),
    summary varchar(300) NOT NULL,
    page text CHECK (btrim(page) <> '' AND length(page) <= 12000),
    done_when varchar(300) CHECK (btrim(done_when) <> ''),     -- how someone notices that the activity worked
    minutes smallint CHECK (minutes BETWEEN 1 AND 600),
    source varchar(8) CHECK (source IN ('PAGE', 'WEB', 'ITEM')),  -- where the words of a resource are
    web_address varchar(2048) CHECK (web_address ~ '^https://[^[:space:]]+$'),
    item_id bigint,                                            -- only a pointer. Empty in a published version: the item is gone
    part_type varchar(64),
    part_key text CHECK (octet_length(part_key) <= 1024),
    from_catalog boolean NOT NULL DEFAULT false,               -- the words are those of the instance catalog; never a draft of an admin
    created_by_id bigint REFERENCES public.account (id) ON DELETE SET NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_by_id bigint REFERENCES public.account (id) ON DELETE SET NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    revision integer NOT NULL DEFAULT nextval('public.learning_draft_revision_seq') CHECK (revision >= 1),
    published_at timestamptz,                                  -- empty: a draft
    CONSTRAINT ck_learning_entry_version_activity CHECK (CASE WHEN type = 'ACTIVITY'
        THEN published_at IS NULL OR done_when IS NOT NULL ELSE num_nonnulls(done_when, minutes) = 0 END),
    CONSTRAINT ck_learning_entry_version_source CHECK (CASE
        WHEN type IN ('COMPETENCY', 'LEARNING_OUTCOME', 'ACTIVITY') THEN num_nonnulls(source, web_address, item_id, part_type, part_key) = 0
        WHEN source IS NULL OR (type = 'PRACTICE' AND source <> 'PAGE') THEN false
        WHEN source = 'PAGE' THEN num_nonnulls(web_address, item_id, part_type, part_key) = 0 AND (published_at IS NULL OR page IS NOT NULL)
        WHEN source = 'WEB' THEN num_nonnulls(page, item_id, part_type, part_key) = 0 AND (published_at IS NULL OR web_address IS NOT NULL)
        ELSE num_nonnulls(page, web_address) = 0 END),
    CONSTRAINT ck_learning_entry_version_place CHECK ((item_id IS NOT NULL OR part_type IS NULL) AND (part_type IS NOT NULL OR part_key IS NULL)),
    CONSTRAINT uk_learning_entry_version_number UNIQUE (learning_entry_id, number),
    CONSTRAINT uk_learning_entry_version_entry UNIQUE (id, learning_entry_id, workspace_id),
    CONSTRAINT uk_learning_entry_version_workspace UNIQUE (id, workspace_id),
    CONSTRAINT fk_learning_entry_version_entry FOREIGN KEY (learning_entry_id, type, workspace_id)
        REFERENCES public.learning_entry (id, type, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_learning_entry_version_item FOREIGN KEY (item_id, workspace_id)
        REFERENCES public.item (id, workspace_id) ON DELETE SET NULL (item_id)
);
CREATE INDEX idx_learning_entry_version_entry ON public.learning_entry_version (learning_entry_id, type, workspace_id);
CREATE INDEX idx_learning_entry_version_item ON public.learning_entry_version (item_id, workspace_id) WHERE item_id IS NOT NULL;
ALTER TABLE ONLY public.review_practice
    ADD CONSTRAINT sfk_review_practice_practice FOREIGN KEY (practice_id, workspace_id) REFERENCES public.learning_entry(id, workspace_id) ON DELETE RESTRICT;
ALTER TABLE ONLY public.review_practice
    ADD CONSTRAINT sfk_review_practice_version FOREIGN KEY (practice_version_id, practice_id, workspace_id) REFERENCES public.learning_entry_version(id, learning_entry_id, workspace_id) ON DELETE RESTRICT;
ALTER TABLE ONLY public.review_target
    ADD CONSTRAINT sfk_review_target_practice FOREIGN KEY (practice_version_id, workspace_id) REFERENCES public.learning_entry_version(id, workspace_id) ON DELETE RESTRICT;
ALTER TABLE ONLY public.case_expectation
    ADD CONSTRAINT sfk_case_expectation_version FOREIGN KEY (decided_at_version_id, practice_id, workspace_id) REFERENCES public.learning_entry_version(id, learning_entry_id, workspace_id) ON DELETE CASCADE;

ALTER TABLE public.plan_goal ADD CONSTRAINT sfk_plan_goal_outcome
    FOREIGN KEY (outcome_id, outcome_kind, workspace_id)
    REFERENCES public.learning_entry (id, kind, workspace_id) ON DELETE SET NULL (outcome_id);
CREATE INDEX ix_plan_goal_outcome ON public.plan_goal (outcome_id, outcome_kind, workspace_id);
CREATE UNIQUE INDEX uk_plan_goal_active ON public.plan_goal (account_id, outcome_id)
    WHERE state = 'ACTIVE' AND outcome_id IS NOT NULL;
-- A goal never loses its meaning with its outcome: the name that the person chose becomes its words, unless it has words.
CREATE FUNCTION public.keep_goal_without_outcome() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    NEW.words := coalesce(NEW.words, OLD.outcome_chosen_as);
    NEW.outcome_chosen_as := NULL;
    NEW.revision := OLD.revision + 1;
    RETURN NEW;
END
$$;
CREATE TRIGGER keep_goal_without_outcome BEFORE UPDATE OF outcome_id ON public.plan_goal
    FOR EACH ROW WHEN (OLD.outcome_id IS NOT NULL AND NEW.outcome_id IS NULL)
    EXECUTE FUNCTION public.keep_goal_without_outcome();
-- A person reads their goals of every workspace at once, also of one that they left. The name is the one in use now, so they also see a later rename there.
CREATE FUNCTION public.outcome_names(ids bigint[])
    RETURNS TABLE(outcome_id bigint, key text, type text, name text)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
    SELECT public.required_organization();
    SELECT e.id, e.key::text, e.type::text, v.name::text
    FROM public.learning_entry e
    JOIN public.learning_entry_version v ON v.id = e.current_version_id AND v.workspace_id = e.workspace_id
    WHERE e.id = ANY(ids) AND e.kind = 'OUTCOME' AND public.workspace_in_current_organization(e.workspace_id)
$$;
ALTER TABLE public.workflow_version ADD CONSTRAINT sfk_workflow_version_practice
    FOREIGN KEY (learning_entry_version_id, learning_entry_id, workspace_id)
    REFERENCES public.learning_entry_version (id, learning_entry_id, workspace_id);
CREATE INDEX idx_workflow_version_practice ON public.workflow_version (learning_entry_version_id, learning_entry_id, workspace_id)
    WHERE learning_entry_version_id IS NOT NULL;
CREATE INDEX idx_learning_entry_version_created_by ON public.learning_entry_version (created_by_id) WHERE created_by_id IS NOT NULL;
CREATE INDEX idx_learning_entry_version_updated_by ON public.learning_entry_version (updated_by_id) WHERE updated_by_id IS NOT NULL;
CREATE UNIQUE INDEX uk_learning_entry_version_draft ON public.learning_entry_version (learning_entry_id) WHERE published_at IS NULL AND NOT from_catalog;
ALTER TABLE public.learning_entry
    ADD CONSTRAINT fk_learning_entry_current_version FOREIGN KEY (current_version_id, id, workspace_id)
        REFERENCES public.learning_entry_version (id, learning_entry_id, workspace_id),
    ADD CONSTRAINT fk_learning_entry_catalog_version FOREIGN KEY (catalog_version_id, id, workspace_id)
        REFERENCES public.learning_entry_version (id, learning_entry_id, workspace_id);
CREATE INDEX idx_learning_entry_current_version ON public.learning_entry (current_version_id, id, workspace_id)
    WHERE current_version_id IS NOT NULL;
CREATE INDEX idx_learning_entry_catalog_version ON public.learning_entry (catalog_version_id, id, workspace_id)
    WHERE catalog_version_id IS NOT NULL;
CREATE TABLE public.learning_entry_picture (
    workspace_id bigint NOT NULL,
    learning_entry_version_id bigint NOT NULL,
    file_name varchar(128) NOT NULL CHECK (file_name ~ '^[a-z0-9-]+\.svg$'),
    svg text NOT NULL CHECK (btrim(svg) <> ''),
    PRIMARY KEY (learning_entry_version_id, file_name),
    CONSTRAINT fk_learning_entry_picture_version FOREIGN KEY (learning_entry_version_id, workspace_id)
        REFERENCES public.learning_entry_version (id, workspace_id) ON DELETE CASCADE
);
CREATE INDEX idx_learning_entry_picture_version ON public.learning_entry_picture (learning_entry_version_id, workspace_id);
-- "from" helps with "to". Types have one order, COMPETENCY < LEARNING_OUTCOME < ACTIVITY < PRACTICE < GUIDE, EXAMPLE, CASE,
-- and a link only goes down in it, so that no cycle can exist.
CREATE TABLE public.learning_link (
    workspace_id bigint NOT NULL,
    from_id bigint NOT NULL,
    from_type varchar(32) NOT NULL,
    to_id bigint NOT NULL,
    to_type varchar(32) NOT NULL,
    "position" integer NOT NULL CHECK ("position" >= 0),        -- the place of "from" in the list of "to"
    PRIMARY KEY (to_id, from_id),
    CONSTRAINT ck_learning_link_pair CHECK (CASE to_type
        WHEN 'COMPETENCY' THEN from_type <> 'COMPETENCY'
        WHEN 'LEARNING_OUTCOME' THEN from_type NOT IN ('COMPETENCY', 'LEARNING_OUTCOME')
        WHEN 'ACTIVITY' THEN from_type IN ('PRACTICE', 'GUIDE', 'EXAMPLE', 'CASE')
        WHEN 'PRACTICE' THEN from_type IN ('GUIDE', 'EXAMPLE', 'CASE')
        ELSE false END),
    CONSTRAINT fk_learning_link_from FOREIGN KEY (from_id, from_type, workspace_id)
        REFERENCES public.learning_entry (id, type, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_learning_link_to FOREIGN KEY (to_id, to_type, workspace_id)
        REFERENCES public.learning_entry (id, type, workspace_id) ON DELETE CASCADE
);
CREATE INDEX idx_learning_link_to ON public.learning_link (to_id, to_type, workspace_id);
CREATE INDEX idx_learning_link_from ON public.learning_link (from_id, from_type, workspace_id);
CREATE FUNCTION public.keep_entry_identity() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    RAISE EXCEPTION 'an entry keeps its key and its type' USING ERRCODE = '55000';
END $$;
CREATE TRIGGER learning_entry_identity AFTER UPDATE OF key, type ON public.learning_entry FOR EACH ROW
    WHEN (NEW.key <> OLD.key OR NEW.type <> OLD.type) EXECUTE FUNCTION public.keep_entry_identity();
CREATE FUNCTION public.keep_published_entry_version() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp' AS $$
DECLARE may_go text[] := '{created_by_id,updated_by_id,item_id,part_type,part_key}';
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.published_at IS NOT NULL AND EXISTS (SELECT 1 FROM public.learning_entry WHERE id = OLD.learning_entry_id) THEN
            RAISE EXCEPTION 'a published version stays as it is' USING ERRCODE = '55000';
        END IF;
        RETURN OLD;
    END IF;
    -- A person and an item can be erased. The part goes with the item, because a path or a heading is words of the item.
    IF NEW.item_id IS NULL AND OLD.item_id IS NOT NULL THEN
        NEW.part_type := NULL;
        NEW.part_key := NULL;
    END IF;
    IF (to_jsonb(NEW) - may_go) = (to_jsonb(OLD) - may_go)
        AND (NEW.created_by_id IS NULL OR NEW.created_by_id IS NOT DISTINCT FROM OLD.created_by_id)
        AND (NEW.updated_by_id IS NULL OR NEW.updated_by_id IS NOT DISTINCT FROM OLD.updated_by_id)
        AND (NEW.item_id IS NULL OR (NEW.item_id, NEW.part_type, NEW.part_key) IS NOT DISTINCT FROM (OLD.item_id, OLD.part_type, OLD.part_key)) THEN
        RETURN NEW;
    END IF;
    IF OLD.published_at IS NOT NULL THEN
        RAISE EXCEPTION 'a published version stays as it is' USING ERRCODE = '55000';
    END IF;
    IF NEW.revision <= OLD.revision THEN
        RAISE EXCEPTION 'a save of a draft needs a new revision' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END $$;
CREATE FUNCTION public.keep_published_entry_picture() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp' AS $$
DECLARE published timestamptz;
BEGIN
    SELECT published_at INTO published FROM public.learning_entry_version
     WHERE id = CASE WHEN TG_OP = 'INSERT' THEN NEW.learning_entry_version_id ELSE OLD.learning_entry_version_id END
       FOR SHARE;
    IF published IS NOT NULL THEN
        RAISE EXCEPTION 'a published version stays as it is' USING ERRCODE = '55000';
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.learning_entry_version_id <> OLD.learning_entry_version_id THEN
        RAISE EXCEPTION 'a picture stays with its version' USING ERRCODE = '55000';
    END IF;
    RETURN NULL;
END $$;
CREATE FUNCTION public.refuse_draft_version() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM public.learning_entry_version
                WHERE id = (to_jsonb(NEW) ->> TG_ARGV[0])::bigint AND published_at IS NULL) THEN
        RAISE EXCEPTION '% points to a draft', TG_ARGV[0] USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER learning_entry_version_published BEFORE UPDATE OR DELETE ON public.learning_entry_version FOR EACH ROW EXECUTE FUNCTION public.keep_published_entry_version();
CREATE TRIGGER learning_entry_picture_published AFTER INSERT OR UPDATE OR DELETE ON public.learning_entry_picture FOR EACH ROW EXECUTE FUNCTION public.keep_published_entry_picture();
CREATE TRIGGER learning_entry_current_published AFTER INSERT OR UPDATE OF current_version_id ON public.learning_entry FOR EACH ROW EXECUTE FUNCTION public.refuse_draft_version('current_version_id');
CREATE TRIGGER learning_entry_catalog_published AFTER INSERT OR UPDATE OF catalog_version_id ON public.learning_entry FOR EACH ROW EXECUTE FUNCTION public.refuse_draft_version('catalog_version_id');

-- The changes of the instance admins to the entries that a release brings, and the entries that they added.
CREATE TABLE public.learning_catalog_entry (
    key varchar(64) PRIMARY KEY CONSTRAINT ck_learning_catalog_entry_key CHECK (key ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND length(key) >= 3),
    type varchar(32) NOT NULL CONSTRAINT ck_learning_catalog_entry_type
        CHECK (type IN ('COMPETENCY', 'LEARNING_OUTCOME', 'ACTIVITY', 'PRACTICE', 'GUIDE', 'EXAMPLE', 'CASE')),
    content jsonb CONSTRAINT ck_learning_catalog_entry_content CHECK (jsonb_typeof(content) = 'object'),  -- empty: as released
    base jsonb CONSTRAINT ck_learning_catalog_entry_base CHECK (jsonb_typeof(base) = 'object'),           -- the released text that the admin last saw
    "position" integer CONSTRAINT ck_learning_catalog_entry_position CHECK ("position" >= 0),             -- only of a competency; empty: as released
    excluded_at timestamptz,                                                                              -- workspaces cannot take it
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_learning_catalog_entry_changed CHECK (base IS NULL OR content IS NOT NULL),
    CONSTRAINT ck_learning_catalog_entry_place CHECK (type = 'COMPETENCY' OR "position" IS NULL)
);
ALTER TABLE public.learning_catalog_entry OWNER TO hephaestus_owner;
GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE public.learning_catalog_entry TO hephaestus_app;

CREATE TABLE public.learning_settings (
    workspace_id bigint PRIMARY KEY REFERENCES public.workspace (id),
    catalog_installed_at timestamptz NOT NULL
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['learning_entry','learning_entry_version','learning_entry_picture','learning_link','learning_settings'] LOOP
        EXECUTE format('ALTER TABLE public.%I OWNER TO hephaestus_owner', t);
        EXECUTE format('GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE public.%I TO hephaestus_app', t);
        EXECUTE format('ALTER TABLE public.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY %I ON public.%I TO hephaestus_app USING (workspace_id = (SELECT public.required_workspace()))
            WITH CHECK (workspace_id = (SELECT public.required_workspace()))', t || '_owner', t);
    END LOOP;
END $$;
DO $$
DECLARE f text;
BEGIN
    FOREACH f IN ARRAY ARRAY['keep_published_entry_version', 'keep_published_entry_picture', 'refuse_draft_version',
            'keep_entry_identity', 'keep_goal_without_outcome'] LOOP
        EXECUTE format('ALTER FUNCTION public.%I() OWNER TO hephaestus_owner', f);
        EXECUTE format('REVOKE ALL ON FUNCTION public.%I() FROM PUBLIC, hephaestus_app', f);
    END LOOP;
END $$;
ALTER FUNCTION public.outcome_names(bigint[]) OWNER TO hephaestus_owner;
REVOKE ALL ON FUNCTION public.outcome_names(bigint[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.outcome_names(bigint[]) TO hephaestus_app;

-- A workflow must distinguish an unpublished key from a missing one. Only published text can support a review.
CREATE VIEW public.learning_entry_view WITH (security_invoker = true) AS
    SELECT id, workspace_id, key, type, state, current_version_id
    FROM public.learning_entry;

CREATE VIEW public.learning_entry_version_view WITH (security_invoker = true) AS
    SELECT id, workspace_id, learning_entry_id, number, name, summary, published_at
    FROM public.learning_entry_version
    WHERE published_at IS NOT NULL;

REVOKE ALL ON public.learning_entry_view, public.learning_entry_version_view FROM hephaestus_app;
GRANT SELECT ON public.learning_entry_view, public.learning_entry_version_view TO hephaestus_app;

-- What a Workflow asks, what a Review answered, and what it concluded.
-- The names review_check, finding and evidence still belong to the earlier model in the schema public. These tables
-- take the names over when the last Workflow answers criteria.
-- Every writer first locks the row of the item. A replacement first ends the old Check, then inserts the new one.
CREATE SCHEMA reviews AUTHORIZATION hephaestus_owner;
GRANT USAGE ON SCHEMA reviews TO hephaestus_app;

-- Guards.
-- Published and admitted rows never change, except in the named columns. Quoted words can be taken away, never changed.
CREATE FUNCTION reviews.refuse_change() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp' AS $$
DECLARE may_change text[] := coalesce(TG_ARGV, '{}');          -- without arguments TG_ARGV is null
BEGIN
    IF (to_jsonb(NEW) - may_change) IS DISTINCT FROM (to_jsonb(OLD) - may_change) THEN
        RAISE EXCEPTION '% rows do not change', TG_TABLE_NAME USING ERRCODE = '55000';
    END IF;
    IF EXISTS (SELECT 1 FROM jsonb_each_text(to_jsonb(NEW)) n
                WHERE n.key IN ('quote', 'quote_before', 'quote_after', 'example')
                  AND n.value IS NOT NULL AND n.value IS DISTINCT FROM to_jsonb(OLD) ->> n.key) THEN
        RAISE EXCEPTION 'quoted words can only be taken away' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION reviews.end_check_once() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    IF OLD.ended_at IS NOT NULL AND (NEW.ended_at, NEW.end_reason) IS DISTINCT FROM (OLD.ended_at, OLD.end_reason) THEN
        RAISE EXCEPTION 'an ended Check stays ended' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION reviews.decide_dispute_once() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    IF OLD.decision IS NOT NULL AND (NEW.decision, NEW.decided_at) IS DISTINCT FROM (OLD.decision, OLD.decided_at) THEN
        RAISE EXCEPTION 'a decided dispute stays decided' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END $$;

-- The foreign key can only clear its own column. The words of a source go with the source. Arguments: the columns with words.
CREATE FUNCTION reviews.clear_words_without_source() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    IF (OLD.connection_id IS NOT NULL AND NEW.connection_id IS NULL)
       OR (OLD.item_id IS NOT NULL AND NEW.item_id IS NULL) THEN
        NEW := jsonb_populate_record(NEW, (SELECT jsonb_object_agg(a, NULL) FROM unnest(TG_ARGV) a));
    END IF;
    RETURN NEW;
END $$;

-- A Finding stands on its own: an active version has evidence, and an explanation or a basis, also if a Check is linked.
-- The place that it is about lies in its own item.
-- Looked at once, at the end of the transaction. A later erasure may take them away.
CREATE FUNCTION reviews.require_finding_support() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM reviews.evidence e JOIN reviews.finding f ON f.id = NEW.finding_id
                WHERE e.finding_version_id = NEW.id AND e.is_subject AND e.item_id <> f.item_id) THEN
        RAISE EXCEPTION 'a Finding is about a place in its own item' USING ERRCODE = '23514';
    END IF;
    IF NEW.state <> 'ACTIVE' THEN
        RETURN NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM reviews.evidence WHERE finding_version_id = NEW.id) THEN
        RAISE EXCEPTION 'a Finding needs evidence' USING ERRCODE = '23514';
    END IF;
    IF NEW.explanation IS NULL AND NOT EXISTS (SELECT 1 FROM reviews.finding_basis WHERE finding_version_id = NEW.id) THEN
        RAISE EXCEPTION 'a Finding needs an explanation or a basis' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

-- A Finding explains only an answer about the same item.
CREATE FUNCTION reviews.require_same_item() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    IF (SELECT item_id FROM reviews.review_check WHERE id = NEW.check_id) IS DISTINCT FROM
       (SELECT f.item_id FROM reviews.finding_version v JOIN reviews.finding f ON f.id = v.finding_id
         WHERE v.id = NEW.finding_version_id) THEN
        RAISE EXCEPTION 'a Finding and its Check are about the same item' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

-- An interpretation says how an answer stands to the expectation. So each answer has one, or there is no expectation.
-- Both rows are written once and never change, so it is enough to look when the answer is written.
CREATE FUNCTION reviews.require_interpretation() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    IF (SELECT expectation IS NULL FROM reviews.criterion_version WHERE id = NEW.criterion_version_id)
       IS DISTINCT FROM (NEW.interpretation IS NULL) THEN
        RAISE EXCEPTION 'an answer has an interpretation exactly when its criterion has an expectation' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

-- A number is no answer that can meet an expectation. A limit is a DECISION of its own.
CREATE FUNCTION reviews.refuse_expected_measurement() RETURNS trigger LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'pg_temp' AS $$
BEGIN
    IF NEW.expectation IS NOT NULL AND EXISTS (SELECT 1 FROM reviews.criterion
        WHERE id = NEW.criterion_id AND answer_form = 'MEASUREMENT') THEN
        RAISE EXCEPTION 'a MEASUREMENT has no expectation' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

-- The question.
CREATE TABLE reviews.criterion (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL REFERENCES public.workspace (id),
    workflow_key varchar(64) NOT NULL,                         -- a Workflow has no id today
    subject_type varchar(64) CHECK (subject_type ~ '^[a-z][a-z0-9_]*$'),
    requirement_type varchar(64) CHECK (requirement_type ~ '^[a-z][a-z0-9_]*$'),
    responsible_scope varchar(8) CHECK (responsible_scope IN ('SUBJECT', 'ITEM')),
    responsible_role varchar(64) CHECK (responsible_role ~ '^[a-z][a-z0-9_]*$'),
    answer_form varchar(16) NOT NULL CHECK (answer_form IN ('DECISION', 'RUBRIC', 'CATEGORY', 'MEASUREMENT')),
    unit varchar(64) CHECK (btrim(unit) <> ''),
    CONSTRAINT ck_criterion_responsible CHECK ((responsible_scope IS NULL) = (responsible_role IS NULL)
        AND (subject_type IS NOT NULL OR responsible_scope IS DISTINCT FROM 'SUBJECT')),
    CONSTRAINT ck_criterion_unit CHECK ((answer_form = 'MEASUREMENT') = (unit IS NOT NULL)),
    CONSTRAINT uk_criterion_workspace UNIQUE (id, workspace_id),
    CONSTRAINT uk_criterion_form UNIQUE (id, answer_form, workspace_id),
    CONSTRAINT uk_criterion_workflow UNIQUE (id, workflow_key, workspace_id),
    CONSTRAINT fk_criterion_workflow FOREIGN KEY (workspace_id, workflow_key)
        REFERENCES public.workflow_head (workspace_id, workflow_key)
);
CREATE INDEX idx_criterion_workflow ON reviews.criterion (workspace_id, workflow_key);

CREATE TABLE reviews.criterion_version (
    id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    criterion_id bigint NOT NULL,
    number integer NOT NULL CHECK (number >= 1),
    question text NOT NULL CHECK (btrim(question) <> ''),
    expectation text CHECK (btrim(expectation) <> ''),         -- what we want to see; empty: the criterion only informs
    applies_when text CHECK (btrim(applies_when) <> ''),
    instructions text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uk_criterion_version_number UNIQUE (criterion_id, number),
    CONSTRAINT uk_criterion_version_criterion UNIQUE (id, criterion_id, workspace_id),
    CONSTRAINT uk_criterion_version_workspace UNIQUE (id, workspace_id),
    CONSTRAINT fk_criterion_version_criterion FOREIGN KEY (criterion_id, workspace_id)
        REFERENCES reviews.criterion (id, workspace_id)
);

-- The answers that can be chosen, and how each stands to the expectation. Never about a person.
-- Publishing checks: the keys and positions are those of the version before (other answers are another criterion), and in a
-- RUBRIC the interpretation never falls when the position rises. A changed expectation or interpretation is a new version.
-- A DECISION has the keys met and not_met, so it always has an expectation. A MEASUREMENT has no options.
CREATE TABLE reviews.answer_option (
    workspace_id bigint NOT NULL,
    criterion_version_id bigint NOT NULL,
    key varchar(64) NOT NULL CHECK (key ~ '^[a-z][a-z0-9_]*$'),
    "position" smallint NOT NULL CHECK ("position" BETWEEN 0 AND 19),
    label varchar(120) NOT NULL CHECK (btrim(label) <> ''),
    description text NOT NULL CHECK (btrim(description) <> ''),
    example text CHECK (btrim(example) <> ''),                 -- may be emptied: somebody may have copied a person's words
    interpretation varchar(16) CHECK (interpretation IN ('MET', 'PARTLY_MET', 'NOT_MET')),
    PRIMARY KEY (criterion_version_id, key),
    CONSTRAINT ck_answer_option_decision CHECK (interpretation IS NOT DISTINCT FROM CASE key
        WHEN 'met' THEN 'MET' WHEN 'not_met' THEN 'NOT_MET' ELSE interpretation END),
    CONSTRAINT uk_answer_option_position UNIQUE (criterion_version_id, "position"),
    CONSTRAINT uk_answer_option_workspace UNIQUE (criterion_version_id, key, workspace_id),
    CONSTRAINT fk_answer_option_version FOREIGN KEY (criterion_version_id, workspace_id)
        REFERENCES reviews.criterion_version (id, workspace_id)
);

-- By what right we ask. Publishing demands a row or a requirement_type. An erased document takes its row along.
-- Erasure of a person: quote, quote_before and quote_after go in every row whose item this person wrote or edited
-- (the integration names these items). The link to the place stays. So no table of people is needed here.
CREATE TABLE reviews.criterion_basis (
    workspace_id bigint NOT NULL,
    criterion_version_id bigint NOT NULL,
    ordinal smallint NOT NULL CHECK (ordinal >= 0),
    learning_entry_id bigint,                                  -- a practice: only what the team works by gives a right to ask
    learning_entry_type varchar(32) DEFAULT 'PRACTICE' NOT NULL CHECK (learning_entry_type = 'PRACTICE'),
    learning_entry_version_id bigint,                          -- the words of that time
    item_id bigint,
    version text,
    connection_id bigint,                                      -- without it the words would outlive a disconnect
    part_type varchar(64),
    part_key text CHECK (octet_length(part_key) <= 1024),
    start_line integer,
    end_line integer,
    quote text CHECK (btrim(quote) <> ''),                     -- null only after an erasure; publishing and admission demand it
    quote_before varchar(32),
    quote_after varchar(32),
    source_digest varchar(64) CHECK (source_digest ~ '^[0-9a-f]{64}$'),
    PRIMARY KEY (criterion_version_id, ordinal),
    CONSTRAINT ck_criterion_basis_one CHECK (CASE WHEN learning_entry_version_id IS NOT NULL
        THEN num_nonnulls(item_id, version, connection_id, part_type, part_key, start_line, quote, source_digest) = 0
        ELSE num_nonnulls(item_id, version, source_digest) = 3 AND (part_key IS NULL OR part_type IS NOT NULL) END),
    CONSTRAINT ck_criterion_basis_entry CHECK ((learning_entry_id IS NULL) = (learning_entry_version_id IS NULL)),
    CONSTRAINT ck_criterion_basis_range CHECK ((start_line IS NULL) = (end_line IS NULL) AND start_line >= 1 AND end_line >= start_line),
    CONSTRAINT ck_criterion_basis_words CHECK (quote IS NOT NULL OR num_nonnulls(quote_before, quote_after) = 0),
    CONSTRAINT fk_criterion_basis_version FOREIGN KEY (criterion_version_id, workspace_id)
        REFERENCES reviews.criterion_version (id, workspace_id),
    CONSTRAINT fk_criterion_basis_learning FOREIGN KEY (learning_entry_version_id, learning_entry_id, workspace_id)
        REFERENCES public.learning_entry_version (id, learning_entry_id, workspace_id),
    CONSTRAINT fk_criterion_basis_practice FOREIGN KEY (learning_entry_id, learning_entry_type, workspace_id)
        REFERENCES public.learning_entry (id, type, workspace_id),
    CONSTRAINT fk_criterion_basis_item FOREIGN KEY (item_id, workspace_id)
        REFERENCES public.item (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_criterion_basis_connection FOREIGN KEY (workspace_id, connection_id)
        REFERENCES public.connection (workspace_id, id) ON DELETE SET NULL (connection_id)
);
CREATE INDEX idx_criterion_basis_connection ON reviews.criterion_basis (connection_id, workspace_id) WHERE connection_id IS NOT NULL;
CREATE INDEX idx_criterion_basis_learning ON reviews.criterion_basis (learning_entry_id, learning_entry_version_id) WHERE learning_entry_id IS NOT NULL;
CREATE INDEX idx_criterion_basis_item ON reviews.criterion_basis (item_id) WHERE item_id IS NOT NULL;

-- Related guidance: what helps to understand the answer or to do better. A plain link: it says nothing about an answer.
CREATE TABLE reviews.criterion_learning (
    workspace_id bigint NOT NULL,
    criterion_version_id bigint NOT NULL,
    learning_entry_id bigint NOT NULL,
    learning_entry_version_id bigint NOT NULL,                  -- the words of that time
    PRIMARY KEY (criterion_version_id, learning_entry_id),
    CONSTRAINT fk_criterion_learning_version FOREIGN KEY (criterion_version_id, workspace_id)
        REFERENCES reviews.criterion_version (id, workspace_id),
    CONSTRAINT fk_criterion_learning_entry FOREIGN KEY (learning_entry_version_id, learning_entry_id, workspace_id)
        REFERENCES public.learning_entry_version (id, learning_entry_id, workspace_id)
);
CREATE INDEX idx_criterion_learning_entry ON reviews.criterion_learning (learning_entry_id, learning_entry_version_id);

CREATE TABLE reviews.workflow_version_criterion (
    workspace_id bigint NOT NULL,
    workflow_version_id bigint NOT NULL,
    workflow_key varchar(64) NOT NULL,                         -- guarded copy: version and criterion have one Workflow
    key varchar(64) NOT NULL CHECK (key ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    criterion_version_id bigint NOT NULL,
    criterion_id bigint NOT NULL,
    "position" smallint NOT NULL CHECK ("position" >= 0),
    PRIMARY KEY (workflow_version_id, key),
    CONSTRAINT uk_workflow_version_criterion UNIQUE (workflow_version_id, criterion_id),
    CONSTRAINT uk_workflow_version_criterion_version
        UNIQUE (workflow_version_id, criterion_version_id, criterion_id, workspace_id),
    CONSTRAINT fk_workflow_version_criterion_workflow FOREIGN KEY (workspace_id, workflow_key, workflow_version_id)
        REFERENCES public.workflow_version (workspace_id, workflow_key, id),
    CONSTRAINT fk_workflow_version_criterion_same_workflow FOREIGN KEY (criterion_id, workflow_key, workspace_id)
        REFERENCES reviews.criterion (id, workflow_key, workspace_id),
    CONSTRAINT fk_workflow_version_criterion_version FOREIGN KEY (criterion_version_id, criterion_id, workspace_id)
        REFERENCES reviews.criterion_version (id, criterion_id, workspace_id)
);
CREATE INDEX idx_workflow_version_criterion_version
    ON reviews.workflow_version_criterion (criterion_version_id, criterion_id, workspace_id);
CREATE INDEX idx_workflow_version_criterion_criterion ON reviews.workflow_version_criterion (criterion_id);

-- An event of the Workflow that an admin turned off. Without a row the event is on, as the file says.
CREATE TABLE reviews.workflow_event_off (
    workspace_id bigint NOT NULL,
    workflow_key varchar(64) NOT NULL,
    event varchar(64) NOT NULL CHECK (event ~ '^[a-z][a-z0-9_]*$'),
    PRIMARY KEY (workspace_id, workflow_key, event),
    CONSTRAINT fk_workflow_event_off_workflow FOREIGN KEY (workspace_id, workflow_key)
        REFERENCES public.workflow_head (workspace_id, workflow_key) ON DELETE CASCADE
);

-- The Workflows of a Review, and how each of them ended.
CREATE TABLE reviews.review_workflow (
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    workflow_key varchar(64) NOT NULL,
    workflow_version_id bigint NOT NULL,
    state varchar(16) NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'ANSWERED', 'WITHHELD')),
    reason varchar(64),                                        -- why it has no answer, or what its answers leave open
    method jsonb NOT NULL CHECK (jsonb_typeof(method) = 'object'
        AND method ->> 'modelDigest' IS NOT DISTINCT FROM public.review_model_digest(method -> 'models')::text),
    PRIMARY KEY (review_id, workflow_key),
    CONSTRAINT ck_review_workflow_reason CHECK (CASE state WHEN 'OPEN' THEN reason IS NULL
        WHEN 'WITHHELD' THEN reason IS NOT NULL ELSE true END),
    CONSTRAINT fk_review_workflow_review FOREIGN KEY (review_id, workspace_id)
        REFERENCES public.review (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_review_workflow_version FOREIGN KEY (workspace_id, workflow_key, workflow_version_id)
        REFERENCES public.workflow_version (workspace_id, workflow_key, id)
);
CREATE INDEX idx_review_workflow_version ON reviews.review_workflow (workspace_id, workflow_key, workflow_version_id);
ALTER TABLE reviews.review_workflow OWNER TO hephaestus_owner;
GRANT SELECT, INSERT, UPDATE, DELETE ON reviews.review_workflow TO hephaestus_app;

-- What was looked at.
-- No own id: (review, criterion, item) is the identity, and the rows below already carry it.
CREATE TABLE reviews.review_coverage (
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    criterion_id bigint NOT NULL,
    item_id bigint NOT NULL,
    criterion_version_id bigint NOT NULL,
    workflow_version_id bigint NOT NULL,                       -- who asked; also when no Check came of it
    item_version text NOT NULL CHECK (btrim(item_version) <> ''),
    complete boolean NOT NULL,
    not_selected integer NOT NULL DEFAULT 0 CHECK (not_selected >= 0),
    PRIMARY KEY (review_id, criterion_id, item_id),
    CONSTRAINT uk_review_coverage_check
        UNIQUE (review_id, criterion_id, item_id, criterion_version_id, item_version, workspace_id),
    CONSTRAINT uk_review_coverage_workspace UNIQUE (review_id, criterion_id, item_id, workspace_id),
    CONSTRAINT fk_review_coverage_review FOREIGN KEY (review_id, workspace_id)
        REFERENCES public.review (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_review_coverage_question
        FOREIGN KEY (workflow_version_id, criterion_version_id, criterion_id, workspace_id)
        REFERENCES reviews.workflow_version_criterion (workflow_version_id, criterion_version_id, criterion_id, workspace_id),
    CONSTRAINT fk_review_coverage_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item (id, workspace_id)
);
CREATE INDEX idx_review_coverage_question
    ON reviews.review_coverage (workflow_version_id, criterion_version_id, criterion_id, workspace_id);
CREATE INDEX idx_review_coverage_item ON reviews.review_coverage (item_id, workspace_id);

-- The answer.
CREATE TABLE reviews.review_check (
    id uuid PRIMARY KEY,
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    criterion_id bigint NOT NULL,
    criterion_version_id bigint NOT NULL,
    item_id bigint NOT NULL,
    item_version text NOT NULL,
    answer_form varchar(16) NOT NULL,
    part_type varchar(64),
    part_key text CHECK (octet_length(part_key) <= 1024),
    subject_digest varchar(64) CHECK (subject_digest ~ '^[0-9a-f]{64}$'),
    requirement_item_id bigint,
    requirement_item_version text,
    requirement_key varchar(64) CHECK (requirement_key ~ '^[0-9a-f]{64}$'),   -- its words are the evidence with is_requirement
    status varchar(16) NOT NULL CHECK (status IN ('ANSWERED', 'NOT_APPLICABLE', 'INCONCLUSIVE')),
    inconclusive_reason varchar(24) CHECK (inconclusive_reason IN
        ('NOT_ENOUGH_EVIDENCE', 'EVALUATORS_DISAGREE', 'BELOW_THRESHOLD', 'REFUSED')),
    option_key varchar(64),
    value numeric,
    total numeric CHECK (total > 0),
    explanation text,                                          -- null: the description of the option is the explanation
    occurred_at timestamptz NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT now(),
    ended_at timestamptz,
    end_reason varchar(16) CHECK (end_reason IN
        ('REPLACED', 'CORRECTED', 'SUBJECT_CHANGED', 'NO_LONGER_ASKED')),
    replaces_id uuid,
    CONSTRAINT ck_review_check_place CHECK (part_key IS NULL OR part_type IS NOT NULL),
    CONSTRAINT ck_review_check_requirement CHECK (
        num_nonnulls(requirement_item_id, requirement_item_version, requirement_key) IN (0, 3)),
    CONSTRAINT ck_review_check_reason CHECK ((status = 'INCONCLUSIVE') = (inconclusive_reason IS NOT NULL)),
    CONSTRAINT ck_review_check_answer CHECK (
        CASE WHEN status <> 'ANSWERED' THEN num_nonnulls(option_key, value, total) = 0
             WHEN answer_form = 'MEASUREMENT' THEN value IS NOT NULL AND option_key IS NULL
             ELSE option_key IS NOT NULL AND num_nonnulls(value, total) = 0 END),
    CONSTRAINT ck_review_check_end CHECK (
        (ended_at IS NULL) = (end_reason IS NULL) AND (ended_at IS NULL OR ended_at >= recorded_at)),
    CONSTRAINT ck_review_check_replaces CHECK (replaces_id <> id),
    CONSTRAINT uk_review_check_criterion UNIQUE (id, criterion_id, workspace_id),
    CONSTRAINT uk_review_check_version UNIQUE (id, criterion_version_id, workspace_id),   -- for evaluator_output
    CONSTRAINT uk_review_check_workspace UNIQUE (id, workspace_id),
    CONSTRAINT fk_review_check_coverage
        FOREIGN KEY (review_id, criterion_id, item_id, criterion_version_id, item_version, workspace_id)
        REFERENCES reviews.review_coverage (review_id, criterion_id, item_id, criterion_version_id, item_version, workspace_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_review_check_form FOREIGN KEY (criterion_id, answer_form, workspace_id)
        REFERENCES reviews.criterion (id, answer_form, workspace_id),
    -- To the version: an answer always has the words under which it was given.
    CONSTRAINT fk_review_check_option FOREIGN KEY (criterion_version_id, option_key, workspace_id)
        REFERENCES reviews.answer_option (criterion_version_id, key, workspace_id),
    CONSTRAINT fk_review_check_requirement FOREIGN KEY (requirement_item_id, workspace_id)
        REFERENCES public.item (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_review_check_replaces FOREIGN KEY (replaces_id, criterion_id, workspace_id)
        REFERENCES reviews.review_check (id, criterion_id, workspace_id) ON DELETE SET NULL (replaces_id)
);
-- An index row holds at most 2704 bytes. part_key has at most 1024 and requirement_key 64, so each row fits, here and in
-- uk_review_not_checked.
CREATE UNIQUE INDEX uk_review_check_in_force ON reviews.review_check
    (item_id, criterion_id, part_type, part_key, requirement_item_id, requirement_key) NULLS NOT DISTINCT
    WHERE ended_at IS NULL;
CREATE UNIQUE INDEX uk_review_check_replaces ON reviews.review_check (replaces_id, criterion_id, workspace_id)
    WHERE replaces_id IS NOT NULL;
CREATE INDEX idx_review_check_coverage ON reviews.review_check (review_id, criterion_id, item_id);
CREATE INDEX idx_review_check_criterion ON reviews.review_check (criterion_id);
CREATE INDEX idx_review_check_option ON reviews.review_check (criterion_version_id, option_key);
CREATE INDEX idx_review_check_requirement ON reviews.review_check (requirement_item_id, workspace_id)
    WHERE requirement_item_id IS NOT NULL;
-- No index on option keys here and on evaluator_output: options are never deleted alone.

CREATE TABLE reviews.review_not_checked (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    review_id uuid NOT NULL,
    criterion_id bigint NOT NULL,
    item_id bigint NOT NULL,
    part_type varchar(64),
    part_key text CHECK (octet_length(part_key) <= 1024),
    requirement_item_id bigint,
    requirement_key varchar(64) CHECK (requirement_key ~ '^[0-9a-f]{64}$'),
    reason varchar(24) NOT NULL CHECK (reason IN
        ('NOT_SELECTED', 'TOO_LARGE', 'UNREADABLE', 'NO_ACCESS', 'LIMIT', 'FAILED', 'WITHHELD', 'CORRECTION_STANDS')),
    corrected_check_id uuid,
    CONSTRAINT ck_review_not_checked_place CHECK (part_key IS NULL OR part_type IS NOT NULL),
    CONSTRAINT ck_review_not_checked_requirement CHECK ((requirement_item_id IS NULL) = (requirement_key IS NULL)),
    CONSTRAINT ck_review_not_checked_correction CHECK ((reason = 'CORRECTION_STANDS') = (corrected_check_id IS NOT NULL)),
    CONSTRAINT uk_review_not_checked UNIQUE NULLS NOT DISTINCT
        (review_id, criterion_id, item_id, part_type, part_key, requirement_item_id, requirement_key),
    CONSTRAINT fk_review_not_checked_coverage FOREIGN KEY (review_id, criterion_id, item_id, workspace_id)
        REFERENCES reviews.review_coverage (review_id, criterion_id, item_id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_review_not_checked_requirement FOREIGN KEY (requirement_item_id, workspace_id)
        REFERENCES public.item (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_review_not_checked_check FOREIGN KEY (corrected_check_id, criterion_id, workspace_id)
        REFERENCES reviews.review_check (id, criterion_id, workspace_id) ON DELETE CASCADE
);
CREATE INDEX idx_review_not_checked_requirement ON reviews.review_not_checked (requirement_item_id, workspace_id)
    WHERE requirement_item_id IS NOT NULL;
CREATE INDEX idx_review_not_checked_check ON reviews.review_not_checked (corrected_check_id, criterion_id, workspace_id)
    WHERE corrected_check_id IS NOT NULL;

-- Who reads the Checks of a person starts with them: WITH k AS MATERIALIZED (check_person JOIN review_check ...), then the questions.
-- Without MATERIALIZED, PostgreSQL may start from the questions and read all Checks in force (1 million: 5 s, not 20 ms).
CREATE TABLE reviews.check_person (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    check_id uuid NOT NULL,
    provider_user_id bigint REFERENCES public.provider_user (id),
    account_id bigint REFERENCES public.account (id) ON DELETE CASCADE,
    CONSTRAINT ck_check_person_one CHECK (num_nonnulls(provider_user_id, account_id) = 1),
    CONSTRAINT uk_check_person UNIQUE NULLS NOT DISTINCT (check_id, provider_user_id, account_id),
    CONSTRAINT fk_check_person_check FOREIGN KEY (check_id, workspace_id)
        REFERENCES reviews.review_check (id, workspace_id) ON DELETE CASCADE
);
CREATE INDEX idx_check_person_provider_user ON reviews.check_person (provider_user_id, check_id)
    WHERE provider_user_id IS NOT NULL;
CREATE INDEX idx_check_person_account ON reviews.check_person (account_id, check_id) WHERE account_id IS NOT NULL;

CREATE TABLE reviews.evaluator_output (
    workspace_id bigint NOT NULL,
    check_id uuid NOT NULL,
    criterion_version_id bigint NOT NULL,
    "position" smallint NOT NULL CHECK ("position" >= 0),
    run_id uuid,
    evaluator varchar(8) NOT NULL CHECK (evaluator IN ('MODEL', 'RULE', 'TOOL', 'PERSON')),
    evaluator_name varchar(128),
    evaluator_version varchar(128),
    model_call_id uuid,                                        -- no foreign key: the record of a call is deleted earlier
    account_id bigint REFERENCES public.account (id) ON DELETE SET NULL,
    status varchar(16) NOT NULL CHECK (status IN ('ANSWERED', 'NOT_APPLICABLE', 'INCONCLUSIVE', 'REFUSED')),
    option_key varchar(64),
    value numeric,
    total numeric CHECK (total > 0),
    applies_probability real CHECK (applies_probability BETWEEN 0 AND 1),
    confidence real CHECK (confidence BETWEEN 0 AND 1),
    probabilities real[],                                      -- in the order of answer_option.position; admission checks the length
    PRIMARY KEY (check_id, "position"),
    CONSTRAINT ck_evaluator_output_probabilities CHECK (cardinality(probabilities) BETWEEN 1 AND 20
        AND array_position(probabilities, NULL) IS NULL AND 0 <= ALL (probabilities) AND 1 >= ALL (probabilities)),
    -- One direction only: a deleted Run or account must not break the row.
    CONSTRAINT ck_evaluator_output_person CHECK (
        CASE WHEN evaluator = 'PERSON' THEN num_nonnulls(run_id, model_call_id, evaluator_name, evaluator_version) = 0
             ELSE account_id IS NULL AND evaluator_name IS NOT NULL END),
    CONSTRAINT ck_evaluator_output_model CHECK (
        evaluator = 'MODEL' OR num_nonnulls(model_call_id, applies_probability, confidence, probabilities) = 0),
    CONSTRAINT ck_evaluator_output_answer CHECK (
        num_nonnulls(option_key, value) = CASE WHEN status = 'ANSWERED' THEN 1 ELSE 0 END
        AND (total IS NULL OR value IS NOT NULL)),
    CONSTRAINT fk_evaluator_output_check FOREIGN KEY (check_id, criterion_version_id, workspace_id)
        REFERENCES reviews.review_check (id, criterion_version_id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_evaluator_output_option FOREIGN KEY (criterion_version_id, option_key, workspace_id)
        REFERENCES reviews.answer_option (criterion_version_id, key, workspace_id),
    CONSTRAINT fk_evaluator_output_run FOREIGN KEY (workspace_id, run_id)
        REFERENCES public.review_assignment (workspace_id, run_id) ON DELETE SET NULL (run_id)
);
CREATE INDEX idx_evaluator_output_run ON reviews.evaluator_output (run_id, workspace_id) WHERE run_id IS NOT NULL;
CREATE INDEX idx_evaluator_output_option ON reviews.evaluator_output (criterion_version_id, option_key);
CREATE INDEX idx_evaluator_output_account ON reviews.evaluator_output (account_id) WHERE account_id IS NOT NULL;

-- The conclusion.
CREATE TABLE reviews.finding (
    id uuid PRIMARY KEY,
    workspace_id bigint NOT NULL,
    item_id bigint NOT NULL,
    kind varchar(8) NOT NULL CHECK (kind IN ('POSITIVE', 'NEGATIVE')),
    duplicate_of_id uuid,
    CONSTRAINT ck_finding_duplicate CHECK (duplicate_of_id <> id),
    CONSTRAINT uk_finding_same UNIQUE (id, item_id, kind, workspace_id),
    CONSTRAINT uk_finding_kind UNIQUE (id, kind, workspace_id),
    CONSTRAINT fk_finding_item FOREIGN KEY (item_id, workspace_id) REFERENCES public.item (id, workspace_id),
    CONSTRAINT fk_finding_duplicate FOREIGN KEY (duplicate_of_id, item_id, kind, workspace_id)
        REFERENCES reviews.finding (id, item_id, kind, workspace_id) ON DELETE SET NULL (duplicate_of_id)
);
CREATE INDEX idx_finding_item ON reviews.finding (item_id, workspace_id);
CREATE INDEX idx_finding_duplicate ON reviews.finding (duplicate_of_id, item_id, kind, workspace_id)
    WHERE duplicate_of_id IS NOT NULL;

-- Where it is: the one evidence row with is_subject. None: the Finding is about the whole item.
CREATE TABLE reviews.finding_version (
    id uuid PRIMARY KEY,
    workspace_id bigint NOT NULL,
    finding_id uuid NOT NULL,
    kind varchar(8) NOT NULL,
    number integer NOT NULL CHECK (number >= 1),
    review_id uuid,
    run_id uuid,
    item_version text NOT NULL,
    state varchar(16) NOT NULL CHECK (state IN ('ACTIVE', 'RESOLVED', 'WITHDRAWN')),
    statement text NOT NULL CHECK (btrim(statement) <> ''),
    severity varchar(8) CHECK (severity IN ('MINOR', 'MAJOR', 'CRITICAL')),
    explanation text CHECK (btrim(explanation) <> ''),         -- why it matters
    recorded_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_finding_version_severity CHECK ((kind = 'NEGATIVE') = (severity IS NOT NULL)),
    CONSTRAINT uk_finding_version_number UNIQUE (finding_id, number),
    CONSTRAINT uk_finding_version_workspace UNIQUE (id, workspace_id),
    CONSTRAINT fk_finding_version_finding FOREIGN KEY (finding_id, kind, workspace_id)
        REFERENCES reviews.finding (id, kind, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_finding_version_review FOREIGN KEY (review_id, workspace_id)
        REFERENCES public.review (id, workspace_id) ON DELETE SET NULL (review_id),
    CONSTRAINT fk_finding_version_run FOREIGN KEY (workspace_id, run_id)
        REFERENCES public.review_assignment (workspace_id, run_id) ON DELETE SET NULL (run_id)
);
CREATE INDEX idx_finding_version_review ON reviews.finding_version (review_id, workspace_id) WHERE review_id IS NOT NULL;
CREATE INDEX idx_finding_version_run ON reviews.finding_version (run_id, workspace_id) WHERE run_id IS NOT NULL;

-- By what right the Finding says it: a published version of a practice, or a place in a document.
-- Erasure of a person: quote, quote_before and quote_after go in every row whose item this person wrote or edited
-- (the integration names these items). The link to the place stays. So no table of people is needed here.
CREATE TABLE reviews.finding_basis (
    workspace_id bigint NOT NULL,
    finding_version_id uuid NOT NULL,
    ordinal smallint NOT NULL CHECK (ordinal >= 0),
    learning_entry_id bigint,                                  -- a practice: only what the team works by gives a right to ask
    learning_entry_type varchar(32) DEFAULT 'PRACTICE' NOT NULL CHECK (learning_entry_type = 'PRACTICE'),
    learning_entry_version_id bigint,                          -- the words of that time
    item_id bigint,
    version text,
    connection_id bigint,                                      -- without it the words would outlive a disconnect
    part_type varchar(64),
    part_key text CHECK (octet_length(part_key) <= 1024),
    start_line integer,
    end_line integer,
    quote text CHECK (btrim(quote) <> ''),                     -- null only after an erasure; publishing and admission demand it
    quote_before varchar(32),
    quote_after varchar(32),
    source_digest varchar(64) CHECK (source_digest ~ '^[0-9a-f]{64}$'),
    PRIMARY KEY (finding_version_id, ordinal),
    CONSTRAINT ck_finding_basis_one CHECK (CASE WHEN learning_entry_version_id IS NOT NULL
        THEN num_nonnulls(item_id, version, connection_id, part_type, part_key, start_line, quote, source_digest) = 0
        ELSE num_nonnulls(item_id, version, source_digest) = 3 AND (part_key IS NULL OR part_type IS NOT NULL) END),
    CONSTRAINT ck_finding_basis_entry CHECK ((learning_entry_id IS NULL) = (learning_entry_version_id IS NULL)),
    CONSTRAINT ck_finding_basis_range CHECK ((start_line IS NULL) = (end_line IS NULL) AND start_line >= 1 AND end_line >= start_line),
    CONSTRAINT ck_finding_basis_words CHECK (quote IS NOT NULL OR num_nonnulls(quote_before, quote_after) = 0),
    CONSTRAINT fk_finding_basis_version FOREIGN KEY (finding_version_id, workspace_id)
        REFERENCES reviews.finding_version (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_finding_basis_learning FOREIGN KEY (learning_entry_version_id, learning_entry_id, workspace_id)
        REFERENCES public.learning_entry_version (id, learning_entry_id, workspace_id),
    CONSTRAINT fk_finding_basis_practice FOREIGN KEY (learning_entry_id, learning_entry_type, workspace_id)
        REFERENCES public.learning_entry (id, type, workspace_id),
    CONSTRAINT fk_finding_basis_item FOREIGN KEY (item_id, workspace_id)
        REFERENCES public.item (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_finding_basis_connection FOREIGN KEY (workspace_id, connection_id)
        REFERENCES public.connection (workspace_id, id) ON DELETE SET NULL (connection_id)
);
CREATE INDEX idx_finding_basis_connection ON reviews.finding_basis (connection_id, workspace_id) WHERE connection_id IS NOT NULL;
CREATE INDEX idx_finding_basis_learning ON reviews.finding_basis (learning_entry_id, learning_entry_version_id) WHERE learning_entry_id IS NOT NULL;
CREATE INDEX idx_finding_basis_item ON reviews.finding_basis (item_id) WHERE item_id IS NOT NULL;

-- Related Learning that the Workflow itself names. On the version: a later version can name something better.
CREATE TABLE reviews.finding_learning (
    workspace_id bigint NOT NULL,
    finding_version_id uuid NOT NULL,
    learning_entry_id bigint NOT NULL,
    learning_entry_version_id bigint NOT NULL,                  -- the words of that time
    PRIMARY KEY (finding_version_id, learning_entry_id),
    CONSTRAINT fk_finding_learning_version FOREIGN KEY (finding_version_id, workspace_id)
        REFERENCES reviews.finding_version (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_finding_learning_entry FOREIGN KEY (learning_entry_version_id, learning_entry_id, workspace_id)
        REFERENCES public.learning_entry_version (id, learning_entry_id, workspace_id)
);
CREATE INDEX idx_finding_learning_entry ON reviews.finding_learning (learning_entry_id, learning_entry_version_id);

-- This Finding explains or supports this answer. Written only if it does.
CREATE TABLE reviews.check_finding (
    workspace_id bigint NOT NULL,
    check_id uuid NOT NULL,
    finding_version_id uuid NOT NULL,
    PRIMARY KEY (check_id, finding_version_id),
    CONSTRAINT fk_check_finding_check FOREIGN KEY (check_id, workspace_id)
        REFERENCES reviews.review_check (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_check_finding_version FOREIGN KEY (finding_version_id, workspace_id)
        REFERENCES reviews.finding_version (id, workspace_id) ON DELETE CASCADE
);
CREATE INDEX idx_check_finding_version ON reviews.check_finding (finding_version_id, workspace_id);

CREATE TABLE reviews.dispute (
    id uuid PRIMARY KEY,
    workspace_id bigint NOT NULL,
    check_id uuid,
    finding_version_id uuid,
    about varchar(16) NOT NULL,
    reason varchar(4000) CHECK (btrim(reason) <> ''),          -- nobody has to give one; null also after an erasure
    created_by_id bigint REFERENCES public.account (id) ON DELETE SET NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    decision varchar(24),
    decision_reason varchar(4000) CHECK (btrim(decision_reason) <> ''),
    decided_by_id bigint REFERENCES public.account (id) ON DELETE SET NULL,
    decided_at timestamptz,
    CONSTRAINT ck_dispute_target CHECK (num_nonnulls(check_id, finding_version_id) = 1),
    CONSTRAINT ck_dispute_about CHECK (CASE WHEN check_id IS NOT NULL
        THEN about IN ('ANSWER', 'CRITERION', 'COVERAGE', 'PERSON') ELSE about IN ('CLAIM', 'EVIDENCE') END),
    -- A Check is corrected (also to "does not apply" or "inconclusive"), a Finding is corrected or withdrawn.
    CONSTRAINT ck_dispute_decision CHECK (decision IN ('CORRECTED', 'STANDS')
        OR (decision = 'CRITERION_UNCLEAR' AND check_id IS NOT NULL)
        OR (decision = 'WITHDRAWN' AND finding_version_id IS NOT NULL)),
    CONSTRAINT ck_dispute_decided CHECK (num_nonnulls(decision, decision_reason, decided_at) IN (0, 3)
        AND (decided_by_id IS NULL OR decision IS NOT NULL)),
    CONSTRAINT uk_dispute_workspace UNIQUE (id, workspace_id),
    CONSTRAINT fk_dispute_check FOREIGN KEY (check_id, workspace_id)
        REFERENCES reviews.review_check (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_dispute_finding_version FOREIGN KEY (finding_version_id, workspace_id)
        REFERENCES reviews.finding_version (id, workspace_id) ON DELETE CASCADE
);
CREATE INDEX idx_dispute_check ON reviews.dispute (check_id, workspace_id) WHERE check_id IS NOT NULL;
CREATE INDEX idx_dispute_finding_version ON reviews.dispute (finding_version_id, workspace_id)
    WHERE finding_version_id IS NOT NULL;
CREATE INDEX idx_dispute_created_by ON reviews.dispute (created_by_id) WHERE created_by_id IS NOT NULL;
CREATE INDEX idx_dispute_decided_by ON reviews.dispute (decided_by_id) WHERE decided_by_id IS NOT NULL;

-- part_type and part_key name what the integration can open; also a field or an event of the item. The location in it is
-- lines or words: side names one of the two texts of a changed file, and the lines are those of that text. The
-- quote with the words around it finds it again. version is that of the part if the part changes on its own (a comment),
-- else that of the item. That of a changed file names base and head, because an OLD line exists only in the base.
CREATE TABLE reviews.evidence (
    id uuid PRIMARY KEY,
    workspace_id bigint NOT NULL,
    check_id uuid,
    finding_version_id uuid,
    dispute_id uuid,
    ordinal integer NOT NULL CHECK (ordinal >= 0),
    kind varchar(8) NOT NULL CHECK (kind IN ('LOCATION', 'SEARCH')),
    is_subject boolean NOT NULL DEFAULT false,                 -- the place that the Finding is about; a comment goes there
    is_requirement boolean NOT NULL DEFAULT false,             -- the sentence that the answer is measured against
    note text CHECK (btrim(note) <> ''),                       -- what this shows; goes with the words
    item_id bigint,                                            -- null: the source is no longer available
    version text NOT NULL,
    connection_id bigint,
    part_type varchar(64),
    part_key text CHECK (octet_length(part_key) <= 1024),
    side varchar(3) CHECK (side IN ('OLD', 'NEW')),
    start_line integer,
    end_line integer,
    quote text CHECK (btrim(quote) <> ''),
    quoted boolean NOT NULL DEFAULT false,                     -- also after the words were erased
    quote_before varchar(32),
    quote_after varchar(32),
    source_digest varchar(64) CHECK (source_digest ~ '^[0-9a-f]{64}$'),
    search_text text,
    search_relation varchar(64),
    searched_count integer CHECK (searched_count >= 0),
    CONSTRAINT ck_evidence_owner CHECK (num_nonnulls(check_id, finding_version_id, dispute_id) = 1),
    CONSTRAINT ck_evidence_part CHECK ((part_key IS NULL OR part_type IS NOT NULL) AND (side IS NULL OR part_key IS NOT NULL)),
    CONSTRAINT ck_evidence_subject CHECK (NOT is_subject OR (finding_version_id IS NOT NULL AND kind = 'LOCATION')),
    CONSTRAINT ck_evidence_requirement CHECK (NOT is_requirement OR (check_id IS NOT NULL AND kind = 'LOCATION')),
    CONSTRAINT ck_evidence_range CHECK ((start_line IS NULL) = (end_line IS NULL) AND start_line >= 1 AND end_line >= start_line),
    CONSTRAINT ck_evidence_words CHECK (quote IS NOT NULL OR num_nonnulls(quote_before, quote_after) = 0),
    CONSTRAINT ck_evidence_quoted CHECK (quote IS NULL OR quoted),
    CONSTRAINT ck_evidence_search CHECK (CASE WHEN kind = 'SEARCH'
        THEN searched_count IS NOT NULL AND num_nonnulls(search_text, search_relation) <= 1 AND quote IS NULL
        ELSE num_nonnulls(search_text, search_relation, searched_count) = 0 END),
    CONSTRAINT uk_evidence_workspace UNIQUE (id, workspace_id),
    CONSTRAINT fk_evidence_check FOREIGN KEY (check_id, workspace_id)
        REFERENCES reviews.review_check (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_evidence_finding_version FOREIGN KEY (finding_version_id, workspace_id)
        REFERENCES reviews.finding_version (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_evidence_dispute FOREIGN KEY (dispute_id, workspace_id)
        REFERENCES reviews.dispute (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_evidence_item FOREIGN KEY (item_id, workspace_id)
        REFERENCES public.item (id, workspace_id) ON DELETE SET NULL (item_id),
    CONSTRAINT fk_evidence_connection FOREIGN KEY (workspace_id, connection_id)
        REFERENCES public.connection (workspace_id, id) ON DELETE SET NULL (connection_id)
);
CREATE UNIQUE INDEX uk_evidence_check ON reviews.evidence (check_id, ordinal) WHERE check_id IS NOT NULL;
CREATE UNIQUE INDEX uk_evidence_finding_version ON reviews.evidence (finding_version_id, ordinal)
    WHERE finding_version_id IS NOT NULL;
CREATE UNIQUE INDEX uk_evidence_subject ON reviews.evidence (finding_version_id) WHERE is_subject;
CREATE UNIQUE INDEX uk_evidence_requirement ON reviews.evidence (check_id) WHERE is_requirement;
CREATE UNIQUE INDEX uk_evidence_dispute ON reviews.evidence (dispute_id, ordinal) WHERE dispute_id IS NOT NULL;
CREATE INDEX idx_evidence_item ON reviews.evidence (item_id, workspace_id);
CREATE INDEX idx_evidence_connection ON reviews.evidence (connection_id, workspace_id) WHERE connection_id IS NOT NULL;

CREATE TABLE reviews.evidence_person (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id bigint NOT NULL,
    evidence_id uuid NOT NULL,
    provider_user_id bigint REFERENCES public.provider_user (id),
    account_id bigint REFERENCES public.account (id) ON DELETE CASCADE,
    CONSTRAINT ck_evidence_person_one CHECK (num_nonnulls(provider_user_id, account_id) = 1),
    CONSTRAINT uk_evidence_person UNIQUE NULLS NOT DISTINCT (evidence_id, provider_user_id, account_id),
    CONSTRAINT fk_evidence_person_evidence FOREIGN KEY (evidence_id, workspace_id)
        REFERENCES reviews.evidence (id, workspace_id) ON DELETE CASCADE
);
CREATE INDEX idx_evidence_person_provider_user ON reviews.evidence_person (provider_user_id, evidence_id)
    WHERE provider_user_id IS NOT NULL;
CREATE INDEX idx_evidence_person_account ON reviews.evidence_person (account_id, evidence_id) WHERE account_id IS NOT NULL;

-- Triggers.
CREATE TRIGGER criterion_fixed AFTER UPDATE ON reviews.criterion FOR EACH ROW EXECUTE FUNCTION reviews.refuse_change();
CREATE TRIGGER criterion_version_fixed AFTER UPDATE ON reviews.criterion_version FOR EACH ROW EXECUTE FUNCTION reviews.refuse_change();
CREATE TRIGGER criterion_version_expectation BEFORE INSERT ON reviews.criterion_version FOR EACH ROW EXECUTE FUNCTION reviews.refuse_expected_measurement();
CREATE TRIGGER answer_option_interpretation BEFORE INSERT ON reviews.answer_option FOR EACH ROW EXECUTE FUNCTION reviews.require_interpretation();
CREATE TRIGGER answer_option_fixed AFTER UPDATE ON reviews.answer_option FOR EACH ROW EXECUTE FUNCTION reviews.refuse_change('example');
CREATE TRIGGER criterion_learning_fixed AFTER UPDATE ON reviews.criterion_learning FOR EACH ROW EXECUTE FUNCTION reviews.refuse_change();
CREATE TRIGGER criterion_basis_cleared BEFORE UPDATE OF connection_id ON reviews.criterion_basis FOR EACH ROW
    EXECUTE FUNCTION reviews.clear_words_without_source('quote', 'quote_before', 'quote_after');
CREATE TRIGGER criterion_basis_fixed AFTER UPDATE ON reviews.criterion_basis FOR EACH ROW
    EXECUTE FUNCTION reviews.refuse_change('connection_id', 'quote', 'quote_before', 'quote_after');
CREATE TRIGGER workflow_version_criterion_fixed AFTER UPDATE ON reviews.workflow_version_criterion FOR EACH ROW EXECUTE FUNCTION reviews.refuse_change();
CREATE TRIGGER review_check_fixed AFTER UPDATE ON reviews.review_check FOR EACH ROW
    EXECUTE FUNCTION reviews.refuse_change('ended_at', 'end_reason', 'replaces_id', 'explanation');
CREATE TRIGGER review_check_end AFTER UPDATE OF ended_at, end_reason ON reviews.review_check FOR EACH ROW EXECUTE FUNCTION reviews.end_check_once();
CREATE TRIGGER evaluator_output_fixed AFTER UPDATE ON reviews.evaluator_output FOR EACH ROW EXECUTE FUNCTION reviews.refuse_change('run_id', 'account_id');
CREATE TRIGGER finding_fixed AFTER UPDATE ON reviews.finding FOR EACH ROW EXECUTE FUNCTION reviews.refuse_change('duplicate_of_id');
CREATE TRIGGER finding_version_fixed AFTER UPDATE ON reviews.finding_version FOR EACH ROW EXECUTE FUNCTION reviews.refuse_change('review_id', 'run_id', 'statement', 'explanation');
CREATE CONSTRAINT TRIGGER finding_version_supported AFTER INSERT ON reviews.finding_version DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION reviews.require_finding_support();
CREATE TRIGGER finding_basis_cleared BEFORE UPDATE OF connection_id ON reviews.finding_basis FOR EACH ROW
    EXECUTE FUNCTION reviews.clear_words_without_source('quote', 'quote_before', 'quote_after');
CREATE TRIGGER finding_basis_fixed AFTER UPDATE ON reviews.finding_basis FOR EACH ROW
    EXECUTE FUNCTION reviews.refuse_change('connection_id', 'quote', 'quote_before', 'quote_after');
CREATE TRIGGER check_finding_same_item AFTER INSERT OR UPDATE ON reviews.check_finding FOR EACH ROW EXECUTE FUNCTION reviews.require_same_item();
CREATE TRIGGER finding_learning_fixed AFTER UPDATE ON reviews.finding_learning FOR EACH ROW EXECUTE FUNCTION reviews.refuse_change();
CREATE TRIGGER dispute_fixed AFTER UPDATE ON reviews.dispute FOR EACH ROW
    EXECUTE FUNCTION reviews.refuse_change('reason', 'created_by_id', 'decision', 'decision_reason', 'decided_by_id', 'decided_at');
CREATE TRIGGER dispute_decided AFTER UPDATE OF decision, decided_at ON reviews.dispute FOR EACH ROW EXECUTE FUNCTION reviews.decide_dispute_once();
CREATE TRIGGER evidence_source BEFORE UPDATE OF item_id, connection_id ON reviews.evidence FOR EACH ROW
    EXECUTE FUNCTION reviews.clear_words_without_source('quote', 'quote_before', 'quote_after', 'note', 'search_text');
CREATE TRIGGER evidence_source_then_fixed AFTER UPDATE ON reviews.evidence FOR EACH ROW
    EXECUTE FUNCTION reviews.refuse_change('item_id', 'connection_id', 'quote', 'quote_before', 'quote_after', 'note', 'search_text');

-- Isolation.
DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['criterion', 'criterion_version', 'answer_option',
        'criterion_basis', 'criterion_learning', 'workflow_version_criterion', 'workflow_event_off', 'review_coverage',
        'review_not_checked', 'review_check', 'check_person', 'evaluator_output', 'finding', 'finding_version', 'finding_basis', 'finding_learning', 'check_finding',
        'dispute', 'evidence', 'evidence_person'] LOOP
        EXECUTE format('ALTER TABLE reviews.%I OWNER TO hephaestus_owner', t);
        EXECUTE format('ALTER TABLE reviews.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY %I ON reviews.%I TO hephaestus_app USING (workspace_id = (SELECT public.required_workspace()))
            WITH CHECK (workspace_id = (SELECT public.required_workspace()))', t || '_owner', t);
        EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON reviews.%I TO hephaestus_app', t);
    END LOOP;
END $$;
GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA reviews TO hephaestus_app;

GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA reviews TO hephaestus_app;

DO $$
DECLARE f text;
BEGIN
    FOREACH f IN ARRAY ARRAY['refuse_change', 'end_check_once', 'decide_dispute_once', 'clear_words_without_source', 'require_finding_support', 'require_same_item', 'require_interpretation', 'refuse_expected_measurement'] LOOP
        EXECUTE format('ALTER FUNCTION reviews.%I() OWNER TO hephaestus_owner', f);
        EXECUTE format('REVOKE ALL ON FUNCTION reviews.%I() FROM PUBLIC', f);
    END LOOP;
END $$;

-- The answers and the versions of a Finding that name or quote a person whose erasure still runs. The erasure removes
-- the words in several steps, so until it ends no reader gets any of them.
CREATE VIEW reviews.leaving_words WITH (security_invoker = true) AS
    SELECT said.workspace_id, said.check_id, said.finding_version_id
    FROM (
        SELECT p.workspace_id, p.check_id, CAST(NULL AS uuid) AS finding_version_id, p.provider_user_id, p.account_id
        FROM reviews.check_person p
        UNION ALL
        SELECT e.workspace_id, e.check_id, e.finding_version_id, p.provider_user_id, p.account_id
        FROM reviews.evidence e
        JOIN reviews.evidence_person p ON p.evidence_id = e.id AND p.workspace_id = e.workspace_id
    ) said
    LEFT JOIN public.provider_user_view u ON u.id = said.provider_user_id
    LEFT JOIN public.account_view a ON a.account_id = said.account_id
    WHERE a.status IN ('DELETING', 'DELETED')
       OR public.person_identity_erased(u.server_id, u.provider_user_key, u.provider_team_id);

-- A Finding stays away as a whole, also when it explains an answer that stays away.
CREATE VIEW reviews.leaving_finding WITH (security_invoker = true) AS
    SELECT v.workspace_id, v.finding_id
    FROM reviews.finding_version v
    WHERE EXISTS (SELECT FROM reviews.leaving_words w
            WHERE w.workspace_id = v.workspace_id AND w.finding_version_id = v.id)
       OR EXISTS (SELECT FROM reviews.check_finding l
            JOIN reviews.leaving_words w ON w.workspace_id = l.workspace_id AND w.check_id = l.check_id
            WHERE l.workspace_id = v.workspace_id AND l.finding_version_id = v.id);

-- What feedback needs to know of a Finding that it tells. What a person decided has no review: it belongs to the one
-- that said the version before.
CREATE VIEW public.finding_version_view WITH (security_invoker = true) AS
    SELECT v.workspace_id, v.id, v.finding_id, f.item_id, v.review_id, v.recorded_at,
           (SELECT b.review_id FROM reviews.finding_version b
            WHERE b.workspace_id = v.workspace_id AND b.finding_id = v.finding_id AND b.number <= v.number
              AND b.review_id IS NOT NULL ORDER BY b.number DESC LIMIT 1) AS said_review_id,
           EXISTS (SELECT FROM reviews.leaving_finding l
            WHERE l.workspace_id = v.workspace_id AND l.finding_id = v.finding_id) AS leaving
    FROM reviews.finding_version v
    JOIN reviews.finding f ON f.workspace_id = v.workspace_id AND f.id = v.finding_id;

-- A Finding can name a practice as its basis and as related Learning.
CREATE VIEW public.finding_entry_view WITH (security_invoker = true) AS
    SELECT workspace_id, finding_version_id, learning_entry_id FROM reviews.finding_basis
    WHERE learning_entry_id IS NOT NULL
    UNION ALL
    SELECT workspace_id, finding_version_id, learning_entry_id FROM reviews.finding_learning;

REVOKE ALL ON reviews.leaving_words, reviews.leaving_finding, public.finding_version_view, public.finding_entry_view
    FROM hephaestus_app;
GRANT SELECT ON reviews.leaving_words, reviews.leaving_finding, public.finding_version_view, public.finding_entry_view
    TO hephaestus_app;

-- Feedback for one person, when the answers to one question were not met on several pieces of work.
CREATE TABLE public.recurring_feedback (
    id uuid PRIMARY KEY,
    workspace_id bigint NOT NULL REFERENCES public.workspace (id) ON DELETE CASCADE,
    account_id bigint NOT NULL REFERENCES public.account (id) ON DELETE CASCADE,
    criterion_id bigint NOT NULL,
    headline varchar(255) NOT NULL CHECK (btrim(headline) <> ''),
    text varchar(8000) NOT NULL CHECK (btrim(text) <> ''),
    next_step varchar(2000) CHECK (btrim(next_step) <> ''),
    prepared_at timestamptz NOT NULL,
    read_at timestamptz,
    replaces_id uuid,
    -- What the writer had looked at beside the work of the answers, by the names of a look. Its words can repeat that too.
    looked text[] NOT NULL,
    CONSTRAINT ck_recurring_feedback_replaces CHECK (replaces_id <> id),
    CONSTRAINT uk_recurring_feedback_workspace UNIQUE (id, workspace_id),
    CONSTRAINT uk_recurring_feedback_replaces UNIQUE (replaces_id, workspace_id),
    CONSTRAINT fk_recurring_feedback_criterion FOREIGN KEY (criterion_id, workspace_id)
        REFERENCES reviews.criterion (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_recurring_feedback_replaces FOREIGN KEY (replaces_id, workspace_id)
        REFERENCES public.recurring_feedback (id, workspace_id) ON DELETE SET NULL (replaces_id)
);
CREATE INDEX idx_recurring_feedback_person ON public.recurring_feedback (workspace_id, account_id, criterion_id, prepared_at);
CREATE INDEX idx_recurring_feedback_account ON public.recurring_feedback (account_id);
CREATE INDEX idx_recurring_feedback_criterion ON public.recurring_feedback (criterion_id, workspace_id);

-- The answers that the feedback rests on. Its words can repeat each of them, so it goes with the first one that goes.
CREATE TABLE public.recurring_feedback_basis (
    workspace_id bigint NOT NULL,
    recurring_feedback_id uuid NOT NULL,
    check_id uuid NOT NULL,
    PRIMARY KEY (recurring_feedback_id, check_id),
    CONSTRAINT fk_recurring_feedback_basis_feedback FOREIGN KEY (recurring_feedback_id, workspace_id)
        REFERENCES public.recurring_feedback (id, workspace_id) ON DELETE CASCADE,
    CONSTRAINT fk_recurring_feedback_basis_check FOREIGN KEY (check_id, workspace_id)
        REFERENCES reviews.review_check (id, workspace_id) ON DELETE CASCADE
);
CREATE INDEX idx_recurring_feedback_basis_feedback ON public.recurring_feedback_basis (recurring_feedback_id, workspace_id);
CREATE INDEX idx_recurring_feedback_basis_check ON public.recurring_feedback_basis (check_id, workspace_id);

CREATE FUNCTION public.delete_recurring_feedback_of_basis() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    DELETE FROM public.recurring_feedback f WHERE f.id = OLD.recurring_feedback_id AND f.workspace_id = OLD.workspace_id
      AND public.workspace_in_current_organization(f.workspace_id);
    RETURN NULL;
END $$;
ALTER FUNCTION public.delete_recurring_feedback_of_basis() OWNER TO hephaestus_owner;
REVOKE ALL ON FUNCTION public.delete_recurring_feedback_of_basis() FROM PUBLIC, hephaestus_app;
CREATE TRIGGER recurring_feedback_basis_gone AFTER DELETE ON public.recurring_feedback_basis
    FOR EACH ROW EXECUTE FUNCTION public.delete_recurring_feedback_of_basis();
CREATE TRIGGER recurring_feedback_export_changed AFTER INSERT OR UPDATE OR DELETE ON public.recurring_feedback
    FOR EACH ROW EXECUTE FUNCTION public.profile_export_changed();

ALTER TABLE public.recurring_feedback OWNER TO hephaestus_owner;
ALTER TABLE public.recurring_feedback ENABLE ROW LEVEL SECURITY;
CREATE POLICY recurring_feedback_owner ON public.recurring_feedback TO hephaestus_app
    USING (workspace_id = (SELECT public.workspace_or_account())) WITH CHECK (workspace_id = (SELECT public.workspace_or_account()));
CREATE POLICY recurring_feedback_export ON public.recurring_feedback FOR SELECT TO hephaestus_app
    USING (account_id = (SELECT public.current_owner_account()));
CREATE POLICY recurring_feedback_erasure ON public.recurring_feedback FOR DELETE TO hephaestus_app
    USING (account_id = (SELECT public.current_owner_account()));
GRANT SELECT, INSERT, UPDATE, DELETE ON public.recurring_feedback TO hephaestus_app;

ALTER TABLE public.recurring_feedback_basis OWNER TO hephaestus_owner;
ALTER TABLE public.recurring_feedback_basis ENABLE ROW LEVEL SECURITY;
CREATE POLICY recurring_feedback_basis_owner ON public.recurring_feedback_basis TO hephaestus_app
    USING (workspace_id = (SELECT public.workspace_or_account())) WITH CHECK (workspace_id = (SELECT public.workspace_or_account()));
CREATE POLICY recurring_feedback_basis_export ON public.recurring_feedback_basis FOR SELECT TO hephaestus_app
    USING (recurring_feedback_id IN (SELECT f.id FROM public.recurring_feedback f
        WHERE f.account_id = (SELECT public.current_owner_account())));
GRANT SELECT, INSERT, UPDATE, DELETE ON public.recurring_feedback_basis TO hephaestus_app;

ALTER TABLE slack.channel ENABLE ROW LEVEL SECURITY;
CREATE POLICY slack_channel_owner ON slack.channel TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));

ALTER TABLE slack.message ENABLE ROW LEVEL SECURITY;
CREATE POLICY slack_message_owner ON slack.message TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));

ALTER TABLE slack.thread ENABLE ROW LEVEL SECURITY;
CREATE POLICY slack_thread_owner ON slack.thread TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));

ALTER TABLE slack.participant_consent ENABLE ROW LEVEL SECURITY;
CREATE POLICY slack_participant_consent_owner ON slack.participant_consent TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));

ALTER TABLE slack.channel_consent_event ENABLE ROW LEVEL SECURITY;
CREATE POLICY slack_channel_consent_event_owner ON slack.channel_consent_event TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));

-- A delete of a parent row reads the child by these columns.
CREATE INDEX idx_activity_automation_workspace_id ON public.activity_automation (workspace_id);
CREATE INDEX idx_auth_event_server_id ON public.auth_event (server_id) WHERE server_id IS NOT NULL;
CREATE INDEX idx_auth_event_identity_id ON public.auth_event (identity_id) WHERE identity_id IS NOT NULL;
CREATE INDEX idx_auth_event_workspace_id ON public.auth_event (workspace_id) WHERE workspace_id IS NOT NULL;
CREATE INDEX idx_config_audit_event_acting_account_id ON public.config_audit_event (acting_account_id) WHERE acting_account_id IS NOT NULL;
CREATE INDEX idx_connection_audit_actor_account_id ON public.connection_audit (actor_account_id) WHERE actor_account_id IS NOT NULL;
CREATE INDEX idx_identity_restriction_active_request_id ON public.identity_restriction (active_request_id) WHERE active_request_id IS NOT NULL;
CREATE INDEX idx_instance_llm_settings_updated_by_account_id ON public.instance_llm_settings (updated_by_account_id) WHERE updated_by_account_id IS NOT NULL;
CREATE INDEX idx_llm_model_call_pool_id ON public.llm_model (call_pool_id);
CREATE INDEX idx_oauth_state_nonce_actor_account_id ON public.oauth_state_nonce (actor_account_id) WHERE actor_account_id IS NOT NULL;
CREATE INDEX idx_person_data_request_administrator_account_id ON public.person_data_request (administrator_account_id) WHERE administrator_account_id IS NOT NULL;
CREATE INDEX idx_review_practice_practice_version_id ON public.review_practice (practice_version_id) WHERE practice_version_id IS NOT NULL;
CREATE INDEX idx_slack_channel_consent_event_actor_account_id ON slack.channel_consent_event (actor_account_id) WHERE actor_account_id IS NOT NULL;
CREATE INDEX idx_slack_participant_consent_workspace_id ON slack.participant_consent (workspace_id);
CREATE INDEX idx_workspace_llm_model_call_pool_id ON public.workspace_llm_model (call_pool_id);
CREATE INDEX idx_workspace_model_assignment_instance_model_id ON public.workspace_model_assignment (instance_model_id) WHERE instance_model_id IS NOT NULL;
CREATE INDEX idx_workspace_model_assignment_workspace_model_id ON public.workspace_model_assignment (workspace_model_id) WHERE workspace_model_id IS NOT NULL;

-- A row with no workspace opens only for a step that says so, and with nothing bound no row opens.
ALTER TABLE public.config_audit_event ENABLE ROW LEVEL SECURITY;
CREATE POLICY config_audit_event_owner ON public.config_audit_event TO hephaestus_app
    USING (workspace_id IS NOT DISTINCT FROM (SELECT public.workspace_or_none()))
    WITH CHECK (workspace_id IS NOT DISTINCT FROM (SELECT public.workspace_or_none()));

-- The workspaces that have AI settings or a model grant, for an instance admin and for a gauge. The caller then binds each one.
CREATE FUNCTION public.workspaces_with_models() RETURNS SETOF bigint
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT w.id FROM public.workspace_directory w
    WHERE w.organization_id=public.current_organization()
      AND (EXISTS (SELECT FROM public.llm_model_workspace_grant g WHERE g.workspace_id=w.id)
        OR EXISTS (SELECT FROM public.workspace_llm_connection c WHERE c.workspace_id=w.id)
        OR EXISTS (SELECT FROM public.workspace_model_assignment a WHERE a.workspace_id=w.id))
    ORDER BY w.id
$$;
REVOKE ALL ON FUNCTION public.workspaces_with_models() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.workspaces_with_models() TO hephaestus_app;

-- The use of one pool by every workspace of the organization, and whether this caller has the next turn. Workspaces share
-- a pool, and no answer names another one.
CREATE FUNCTION public.runtime_capacity(pool bigint, p_workspace bigint, run uuid)
    RETURNS TABLE(busy bigint, reviews bigint, turn boolean, calls bigint, inputs numeric, outputs numeric)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    WITH grants AS (
      SELECT e.workspace_id, e.source_id, e.review_id, e.occurred_at, e.runtime_attempt,
        e.call_state='OPEN' AND e.runtime_attempt->>'end' IS NULL
          AND (e.dispatched_at IS NOT NULL OR e.runtime_expires_at>statement_timestamp()) AS busy,
        coalesce(e.dispatched_at,e.occurred_at)>statement_timestamp()-interval '1 minute' AS recent
      FROM public.llm_usage_event e WHERE e.runtime_pool_id=pool AND e.organization_id=public.current_organization()
        AND e.occurred_at>statement_timestamp()-interval '28 minutes'
        AND coalesce(e.dispatched_at,e.occurred_at)>statement_timestamp()-interval '27 minutes'
    ), waiting AS (
      SELECT p.workspace_id, p.source_id, p.acquired_at FROM public.llm_call_permit p
      WHERE p.pool_id=pool AND p.organization_id=public.current_organization() AND p.state='WAITING'
        AND p.worker_id='runtime' AND p.renewed_at>statement_timestamp()-interval '8 seconds'
      UNION ALL SELECT p_workspace, run, statement_timestamp()
    ), first_in_line AS (
      SELECT w.workspace_id, w.source_id FROM waiting w
      LEFT JOIN (SELECT g.workspace_id, count(*) FILTER (WHERE g.busy) AS active, max(g.occurred_at) AS last_grant
        FROM grants g GROUP BY g.workspace_id) ws USING (workspace_id)
      LEFT JOIN (SELECT g.workspace_id, g.source_id, count(*) FILTER (WHERE g.busy) AS active,
          max(g.occurred_at) AS last_grant
        FROM grants g GROUP BY g.workspace_id, g.source_id) r USING (workspace_id, source_id)
      ORDER BY coalesce(ws.active,0), ws.last_grant NULLS FIRST, coalesce(r.active,0),
        r.last_grant NULLS FIRST, w.acquired_at, w.source_id LIMIT 1
    )
    SELECT count(*) FILTER (WHERE g.busy), count(*) FILTER (WHERE g.busy AND g.review_id IS NOT NULL),
      EXISTS (SELECT FROM first_in_line f WHERE f.workspace_id=p_workspace AND f.source_id=run),
      count(*), coalesce(sum((g.runtime_attempt->>'maxInput')::bigint),0),
      coalesce(sum((g.runtime_attempt->>'maxOutput')::bigint),0)
    FROM grants g WHERE (g.busy OR g.recent) AND (p_workspace IS NULL OR public.may_act_on_workspace(p_workspace))
$$;
REVOKE ALL ON FUNCTION public.runtime_capacity(bigint, bigint, uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.runtime_capacity(bigint, bigint, uuid) TO hephaestus_app;

-- A personal call and a test of a model of the instance have no workspace. A step that asks for them says so.
ALTER TABLE public.llm_usage_event ENABLE ROW LEVEL SECURITY;
CREATE POLICY llm_usage_event_owner ON public.llm_usage_event TO hephaestus_app
    USING (workspace_id IS NOT DISTINCT FROM (SELECT public.workspace_or_none()))
    WITH CHECK (workspace_id IS NOT DISTINCT FROM (SELECT public.workspace_or_none()));

ALTER TABLE public.llm_model_workspace_grant ENABLE ROW LEVEL SECURITY;
CREATE POLICY llm_model_workspace_grant_owner ON public.llm_model_workspace_grant TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.workspace_llm_connection ENABLE ROW LEVEL SECURITY;
CREATE POLICY workspace_llm_connection_owner ON public.workspace_llm_connection TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.workspace_llm_model ENABLE ROW LEVEL SECURITY;
CREATE POLICY workspace_llm_model_owner ON public.workspace_llm_model TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.workspace_model_assignment ENABLE ROW LEVEL SECURITY;
CREATE POLICY workspace_model_assignment_owner ON public.workspace_model_assignment TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.workspace_onboarding_settings ENABLE ROW LEVEL SECURITY;
CREATE POLICY workspace_onboarding_settings_owner ON public.workspace_onboarding_settings TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));


ALTER TABLE public.restore_target_read ENABLE ROW LEVEL SECURITY;
CREATE POLICY restore_target_read_owner ON public.restore_target_read TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
-- A row with no workspace opens only for a step that says so, and with nothing bound no row opens.
ALTER TABLE public.agent_action ENABLE ROW LEVEL SECURITY;
CREATE POLICY agent_action_owner ON public.agent_action TO hephaestus_app
    USING (workspace_id IS NOT DISTINCT FROM (SELECT public.workspace_or_none()))
    WITH CHECK (workspace_id IS NOT DISTINCT FROM (SELECT public.workspace_or_none()));
ALTER TABLE public.review ENABLE ROW LEVEL SECURITY;
CREATE POLICY review_owner ON public.review TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.review_batch ENABLE ROW LEVEL SECURITY;
CREATE POLICY review_batch_owner ON public.review_batch TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.review_batch_target ENABLE ROW LEVEL SECURITY;
CREATE POLICY review_batch_target_owner ON public.review_batch_target TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.review_check ENABLE ROW LEVEL SECURITY;
CREATE POLICY review_check_owner ON public.review_check TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.check_mark ENABLE ROW LEVEL SECURITY;
CREATE POLICY check_mark_owner ON public.check_mark TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.review_item ENABLE ROW LEVEL SECURITY;
CREATE POLICY review_item_owner ON public.review_item TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.review_item_copied_identity ENABLE ROW LEVEL SECURITY;
CREATE POLICY review_item_copied_identity_owner ON public.review_item_copied_identity TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.review_practice ENABLE ROW LEVEL SECURITY;
CREATE POLICY review_practice_owner ON public.review_practice TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.review_schedule ENABLE ROW LEVEL SECURITY;
CREATE POLICY review_schedule_owner ON public.review_schedule TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.review_scope_repository ENABLE ROW LEVEL SECURITY;
CREATE POLICY review_scope_repository_owner ON public.review_scope_repository TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.activity_automation ENABLE ROW LEVEL SECURITY;
CREATE POLICY activity_automation_owner ON public.activity_automation TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.feedback_response ENABLE ROW LEVEL SECURITY;
CREATE POLICY feedback_response_owner ON public.feedback_response TO hephaestus_app
    USING (workspace_id = (SELECT public.workspace_or_account())) WITH CHECK (workspace_id = (SELECT public.workspace_or_account()));
CREATE POLICY feedback_response_export ON public.feedback_response FOR SELECT TO hephaestus_app USING (account_id = (SELECT public.current_owner_account()));
CREATE POLICY feedback_response_erasure ON public.feedback_response FOR DELETE TO hephaestus_app USING (account_id = (SELECT public.current_owner_account()));

ALTER TABLE reviews.review_workflow ENABLE ROW LEVEL SECURITY;
CREATE POLICY review_workflow_owner ON reviews.review_workflow TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace()))
    WITH CHECK (workspace_id = (SELECT public.required_workspace()));

-- A connection opens only with its workspace bound. An event of a provider knows an installation, a team or a repository
-- and no workspace. The functions below name the workspaces of the organization that it concerns. They give no setting
-- and no credential. The caller binds each workspace before it reads or writes a row.
-- Recovery and retention use one cursor across all workspaces. The order also breaks ties at page boundaries.
CREATE FUNCTION public.item_event_page(p_after timestamptz, p_id uuid, p_until timestamptz, p_inclusive boolean, p_limit integer)
    RETURNS TABLE(workspace_id bigint, id uuid, item_id bigint, recorded_at timestamptz, pinned boolean, stopped boolean)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT e.workspace_id,e.id,e.item_id,e.recorded_at,e.item_version IS NOT NULL,e.stop_reason IS NOT NULL
    FROM public.item_event e
    JOIN public.workspace_directory w ON w.id=e.workspace_id AND w.organization_id=public.current_organization()
    WHERE (e.recorded_at,e.id) > (coalesce(p_after,'-infinity'),coalesce(p_id,'00000000-0000-0000-0000-000000000000'))
      AND e.recorded_at<=p_until AND (p_inclusive OR e.recorded_at<p_until)
    ORDER BY e.recorded_at,e.id LIMIT p_limit
$$;

CREATE FUNCTION public.claim_item_pins(p_now timestamptz, p_cutoff timestamptz, p_next timestamptz, p_batch integer)
    RETURNS TABLE(workspace_id bigint, event_id uuid, item_id bigint)
    LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    WITH due AS MATERIALIZED (
        SELECT e.workspace_id,e.id FROM public.item_event e
        JOIN public.workspace_directory w ON w.id=e.workspace_id AND w.organization_id=public.current_organization()
        WHERE e.pin_due_at<=p_now AND e.recorded_at>p_cutoff
        ORDER BY e.pin_due_at,e.id FOR UPDATE OF e SKIP LOCKED LIMIT p_batch
    )
    UPDATE public.item_event e SET pin_due_at=p_next FROM due
    WHERE e.workspace_id=due.workspace_id AND e.id=due.id
    RETURNING e.workspace_id,e.id,e.item_id
$$;
REVOKE ALL ON FUNCTION public.item_event_page(timestamptz,uuid,timestamptz,boolean,integer),
    public.claim_item_pins(timestamptz,timestamptz,timestamptz,integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.item_event_page(timestamptz,uuid,timestamptz,boolean,integer),
    public.claim_item_pins(timestamptz,timestamptz,timestamptz,integer) TO hephaestus_app;

-- A withdrawal notifies even an import that has lost its connection. Person erasure follows
-- a selection only when the parent repository still matches the provider row.
CREATE FUNCTION public.scm_item_places(p_ids bigint[])
    RETURNS TABLE(workspace_id bigint, item_id bigint, kind text, present boolean, selected boolean)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT i.workspace_id, i.id, i.kind::text, i.removed_at IS NULL,
        EXISTS (SELECT FROM public.item_connection c
            JOIN public.item root ON root.workspace_id=c.workspace_id AND root.server_id=i.server_id
                AND root.id=coalesce(c.parent_item_id,c.item_id)
            JOIN public.scm_place_row p ON p.kind=root.kind AND p.server_id=root.server_id AND p.native_id=root.native_number
            WHERE c.workspace_id=i.workspace_id AND c.item_id=i.id AND p.id=r.repository_id)
    FROM (SELECT w.server_id,w.native_id,w.kind,w.repository_id FROM public.scm_item_row w WHERE w.id=ANY(p_ids)
          UNION ALL
          SELECT p.server_id,p.native_id,p.kind,p.id FROM public.scm_place_row p WHERE p.id=ANY(p_ids)) r
    JOIN public.item i ON i.kind=r.kind AND i.server_id=r.server_id AND i.native_number=r.native_id
    JOIN public.workspace_directory s ON s.id=i.workspace_id AND s.organization_id=public.current_organization()
$$;
REVOKE ALL ON FUNCTION public.scm_item_places(bigint[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.scm_item_places(bigint[]) TO hephaestus_app;

CREATE FUNCTION public.workspaces_following(p_path text, p_kind text)
    RETURNS TABLE(workspace_id bigint, connection_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT m.workspace_id, m.connection_id FROM (
        SELECT r.workspace_id, r.connection_id, r.server_id FROM github.connected_repository r
        WHERE p_kind='GITHUB' AND r.name_with_owner=p_path
        UNION ALL
        SELECT p.workspace_id, p.connection_id, p.server_id FROM gitlab.connected_project p
        WHERE p_kind='GITLAB' AND p.path_with_namespace=p_path
    ) m JOIN public.active_connection s USING (workspace_id,connection_id,server_id)
    JOIN public.workspace_directory w ON w.id=m.workspace_id AND w.organization_id=public.current_organization()
    WHERE s.kind=p_kind
$$;
REVOKE ALL ON FUNCTION public.workspaces_following(text,text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.workspaces_following(text,text) TO hephaestus_app;

CREATE FUNCTION public.connection_places(p_kind text) RETURNS TABLE(workspace_id bigint, connection_id bigint,
        state text, server_id bigint, app_id uuid, github_app_id bigint, github_installation_id bigint,
        provider_team_id text, root_native_id bigint, active_since timestamptz,
        provider_account_id text, has_data boolean)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT c.workspace_id, c.id, c.state::text, c.server_id, c.app_id, c.github_app_id, c.github_installation_id,
           c.provider_team_id::text, c.root_native_id, coalesce(c.activated_at, c.created_at),
           coalesce(c.github_installation_id::text, c.gitlab_group_id::text, c.provider_team_id::text),
           c.state='ACTIVE' OR (c.state='DISCONNECTED' AND c.erase_after IS NOT NULL)
    FROM public.connection c JOIN public.workspace_directory w ON w.id=c.workspace_id AND w.organization_id=public.current_organization()
    WHERE c.kind=p_kind
$$;

-- Each monitor of these repositories, also one that a disconnected workspace keeps.
CREATE FUNCTION github.connections_of_repositories(p_server bigint, p_natives bigint[]) RETURNS TABLE(
        workspace_id bigint, connection_id bigint, connected_repository_id bigint, native_id bigint, active boolean,
        has_public_proof boolean)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT m.workspace_id, m.connection_id, m.id, m.native_id, c.state='ACTIVE',
           coalesce(c.state='ACTIVE' AND proof.public_observation_at IS NOT NULL, false)
    FROM github.connected_repository m JOIN public.workspace_directory w ON w.id=m.workspace_id AND w.organization_id=public.current_organization()
    JOIN public.connection c ON c.id=m.connection_id AND c.workspace_id=m.workspace_id
    LEFT JOIN github.repository_proof proof ON proof.monitor_id=m.id
    WHERE m.server_id=p_server AND m.native_id=ANY(p_natives)
$$;

-- The teams of a released GitHub organization stay while any workspace still uses it.
CREATE FUNCTION github.organization_is_linked(p_organization bigint) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT EXISTS (SELECT FROM github.workspace_organization l JOIN public.workspace_directory w ON w.id=l.workspace_id AND w.organization_id=public.current_organization()
                   WHERE l.organization_id=p_organization)
$$;

-- The queue of the sync jobs. The caller binds the workspace of a job before it takes the job.
CREATE FUNCTION public.waiting_sync_jobs(p_kinds text[]) RETURNS TABLE(id bigint, workspace_id bigint,
        connection_id bigint, kind text, waited_seconds bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT j.id, j.workspace_id, j.connection_id, j.kind::text,
           extract(epoch FROM now() - coalesce(j.heartbeat_at, j.created_at))::bigint
    FROM public.sync_job j JOIN public.workspace_directory w ON w.id=j.workspace_id AND w.organization_id=public.current_organization()
    WHERE j.status='PENDING' AND j.kind=ANY(p_kinds) ORDER BY j.created_at, j.id
$$;

-- The jobs whose server gave no sign for the time.
CREATE FUNCTION public.lost_sync_jobs(p_silence interval) RETURNS TABLE(id bigint, workspace_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT j.id, j.workspace_id FROM public.sync_job j JOIN public.workspace_directory w ON w.id=j.workspace_id AND w.organization_id=public.current_organization()
    WHERE j.status='RUNNING' AND coalesce(j.heartbeat_at, j.created_at) < now() - p_silence ORDER BY j.id
$$;

-- A workspace that set something for a team without an organization can still claim it with its own team sync.
CREATE FUNCTION github.team_awaits_sync(p_team bigint) RETURNS boolean
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    PERFORM public.required_organization();
    RETURN EXISTS (
        SELECT FROM github.team t
        JOIN github.workspace_team own ON own.team_id=t.id
        JOIN public.workspace_directory w ON w.id=own.workspace_id AND w.organization_id=public.current_organization()
        LEFT JOIN public.active_connection src ON src.workspace_id=w.id AND src.server_id=t.server_id AND src.kind='GITHUB'
        LEFT JOIN github.workspace_organization link ON link.workspace_id=w.id AND link.connection_id=src.connection_id
        LEFT JOIN github.organization org ON org.id=link.organization_id AND org.server_id=t.server_id
        LEFT JOIN public.workspace_sync_state s ON s.workspace_id=w.id AND s.connection_id=src.connection_id
        WHERE t.id=p_team AND (org.id IS NULL OR s.teams_synced_at IS NULL OR s.teams_synced_at <= t.organization_missing_since));
END $$;

-- The dispatcher of a removal binds the workspace of each connection that owns it.
CREATE FUNCTION public.operation_owners(p_operations uuid[])
    RETURNS TABLE(operation_id uuid, workspace_id bigint, connection_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT o.operation_id, o.workspace_id, o.connection_id FROM public.provider_resource_operation_owner o
    JOIN public.workspace_directory w ON w.id=o.workspace_id AND w.organization_id=public.current_organization()
    WHERE o.operation_id=ANY(p_operations)
$$;

-- No organization owns a removal without an owner. Any of them can finish it.
CREATE FUNCTION public.provider_resource_is_own_or_orphan(p_operation uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT EXISTS (SELECT FROM public.provider_resource_operation_owner o
                   JOIN public.workspace_directory w ON w.id=o.workspace_id AND w.organization_id=public.current_organization()
                   WHERE o.operation_id=p_operation)
        OR NOT public.provider_resource_has_owner(p_operation)
$$;

-- The rotation of the key binds each of these workspaces in turn.
CREATE FUNCTION public.workspaces_to_reencrypt(p_version integer) RETURNS TABLE(workspace_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT DISTINCT c.workspace_id FROM public.connection c
    JOIN public.workspace_directory w ON w.id=c.workspace_id AND w.organization_id=public.current_organization()
    WHERE c.credentials_encrypted IS NOT NULL AND c.credentials_key_version IS DISTINCT FROM p_version
      AND c.credentials_reencryption_failed_at IS NULL
$$;

REVOKE ALL ON FUNCTION public.connection_places(text),
    github.connections_of_repositories(bigint, bigint[]),
    github.organization_is_linked(bigint),
    public.waiting_sync_jobs(text[]),
    public.lost_sync_jobs(interval),
    github.team_awaits_sync(bigint),
    public.operation_owners(uuid[]),
    public.provider_resource_is_own_or_orphan(uuid),
    public.workspaces_to_reencrypt(integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.connection_places(text),
    github.connections_of_repositories(bigint, bigint[]),
    github.organization_is_linked(bigint),
    public.waiting_sync_jobs(text[]),
    public.lost_sync_jobs(interval),
    github.team_awaits_sync(bigint),
    public.operation_owners(uuid[]),
    public.provider_resource_is_own_or_orphan(uuid),
    public.workspaces_to_reencrypt(integer) TO hephaestus_app;

ALTER TABLE public.connection ENABLE ROW LEVEL SECURITY;
CREATE POLICY connection_owner ON public.connection TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.connection_activity ENABLE ROW LEVEL SECURITY;
CREATE POLICY connection_activity_owner ON public.connection_activity TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.connection_audit ENABLE ROW LEVEL SECURITY;
CREATE POLICY connection_audit_owner ON public.connection_audit TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.provider_credential_pause ENABLE ROW LEVEL SECURITY;
CREATE POLICY provider_credential_pause_owner ON public.provider_credential_pause TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.provider_resource_operation_owner ENABLE ROW LEVEL SECURITY;
CREATE POLICY provider_resource_operation_owner_owner ON public.provider_resource_operation_owner TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.sync_job ENABLE ROW LEVEL SECURITY;
CREATE POLICY sync_job_owner ON public.sync_job TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.workspace_namespace_erasure_connection ENABLE ROW LEVEL SECURITY;
CREATE POLICY workspace_namespace_erasure_connection_owner ON public.workspace_namespace_erasure_connection TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE public.item ENABLE ROW LEVEL SECURITY;
CREATE POLICY item_owner ON public.item TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE github.connected_repository ENABLE ROW LEVEL SECURITY;
CREATE POLICY connected_repository_owner ON github.connected_repository TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));
ALTER TABLE github.workspace_team ENABLE ROW LEVEL SECURITY;
CREATE POLICY workspace_team_owner ON github.workspace_team TO hephaestus_app
    USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (workspace_id = (SELECT public.required_workspace()));

-- A row with no workspace opens only for a step that says so, and with nothing bound no row opens.
-- The receiver gives a removal a scope of its own. The same rules decide the lease,
-- the wait shown to operators, and when retention may end a wait.
CREATE FUNCTION public.event_only_removes(e public.provider_event) RETURNS boolean
    LANGUAGE sql IMMUTABLE SECURITY INVOKER
    RETURN e.workspace_id IS NOT NULL AND e.scope_key = e.workspace_id || ':' || regexp_replace(e.subject, '[^.]*$', 'removal');

CREATE FUNCTION public.event_connection_paused(e public.provider_event) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER
    RETURN CASE WHEN e.connection_id IS NULL THEN false ELSE EXISTS (
        SELECT FROM public.connection c WHERE c.workspace_id=e.workspace_id AND c.id=e.connection_id AND c.paused_at IS NOT NULL
    ) END;

CREATE FUNCTION public.event_connection_refused(e public.provider_event) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER
    RETURN CASE WHEN e.connection_id IS NULL THEN false ELSE EXISTS (
        SELECT FROM public.connection c WHERE c.workspace_id=e.workspace_id AND c.id=e.connection_id AND c.state='ACTIVE'
          AND (c.problems -> 'CREDENTIAL_REFUSED' IS NOT NULL OR c.problems -> 'PROVIDER_SUSPENDED' IS NOT NULL)
    ) END;

CREATE FUNCTION public.event_waits_for_credential(e public.provider_event) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER
    RETURN e.credential_wait_started_at IS NOT NULL AND public.event_connection_refused(e);

CREATE FUNCTION public.event_waits_for_resume(e public.provider_event, paused boolean) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER
    RETURN (paused OR public.event_connection_paused(e)) AND NOT public.event_only_removes(e);

-- The caller learns only the key of the row and its lease. It must bind the owner to read the payload.
CREATE FUNCTION public.claim_provider_event(p_seconds bigint, p_providers text[], p_full text, p_allowance integer,
    p_relax boolean, p_served text[], p_keys text[], p_skipped bigint[], p_after_time timestamptz, p_after_id bigint)
    RETURNS TABLE(id bigint, workspace_id bigint, lease_epoch integer)
    LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    WITH picked AS (
        SELECT e.id FROM public.provider_event e
        WHERE e.organization_id=public.current_organization()
          AND e.state='QUEUED' AND e.available_at <= (SELECT clock_timestamp())
          AND (p_relax OR ((e.provider || ':' || coalesce(e.workspace_id, 0)) <> ALL(p_served)
            AND (e.workspace_id IS NULL OR e.workspace_id NOT IN (
                SELECT l.workspace_id FROM public.provider_event l WHERE l.organization_id=public.current_organization()
                  AND l.state='LEASED' AND l.workspace_id IS NOT NULL
                GROUP BY l.workspace_id HAVING count(*) >= p_allowance))))
          AND e.provider=ANY(p_providers) AND (e.handler_key IS NULL OR e.handler_key=ANY(p_keys))
          AND e.id <> ALL(p_skipped)
          AND (e.available_at,e.id) > (p_after_time,p_after_id)
          AND (e.provider <> p_full OR NOT EXISTS (
              SELECT FROM public.connection c JOIN public.workspace_standing w ON w.workspace_id=c.workspace_id
              WHERE public.workspace_in_current_organization(c.workspace_id)
                AND c.state='ACTIVE' AND c.paused_at IS NULL AND NOT w.paused
                AND lower(c.kind)=ANY(p_providers) AND lower(c.kind) <> p_full))
          AND (SELECT pg_try_advisory_xact_lock_shared(hashtext('hephaestus'), hashtext('database-migration')))
          AND (e.workspace_id IS NULL OR EXISTS (
              SELECT FROM public.workspace_standing w WHERE w.workspace_id=e.workspace_id
                AND NOT public.event_waits_for_resume(e,w.paused)))
          AND NOT public.event_waits_for_credential(e)
          AND NOT EXISTS (
              SELECT FROM public.provider_event o WHERE o.organization_id=e.organization_id
                AND o.scope_key=e.scope_key AND o.state IN ('QUEUED','LEASED')
                AND (o.state='LEASED' OR (o.id < e.id AND NOT public.event_waits_for_credential(o)
                    AND NOT public.event_connection_paused(o))))
        ORDER BY e.available_at,e.id LIMIT 1 FOR UPDATE OF e SKIP LOCKED)
    UPDATE public.provider_event e SET state='LEASED', attempt=e.attempt+1, lease_epoch=e.lease_epoch+1,
        credential_wait_started_at=NULL, leased_until=clock_timestamp()+make_interval(secs => p_seconds)
    FROM picked WHERE e.organization_id=public.current_organization() AND e.id=picked.id
    RETURNING e.id,e.workspace_id,e.lease_epoch
$$;

CREATE FUNCTION public.reap_provider_events(p_attempts integer)
    RETURNS TABLE(id bigint, workspace_id bigint, subject text, attempt integer, state text)
    LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    WITH expired AS (
        SELECT r.id FROM public.provider_event r WHERE r.organization_id=public.current_organization()
          AND r.state='LEASED' AND r.leased_until < clock_timestamp() FOR UPDATE SKIP LOCKED)
    UPDATE public.provider_event e SET leased_until=NULL, failures=e.failures+1, transient_since=NULL, lock_wait_started_at=NULL,
        state=CASE WHEN e.failures+1 >= p_attempts THEN 'DEAD' ELSE 'QUEUED' END,
        ended_at=CASE WHEN e.failures+1 >= p_attempts THEN clock_timestamp() END,
        error_class=CASE WHEN e.failures+1 >= p_attempts THEN 'LeaseExpired' END,
        available_at=clock_timestamp()
    FROM expired WHERE e.organization_id=public.current_organization() AND e.id=expired.id
    RETURNING e.id,e.workspace_id,e.subject::text,e.attempt,e.state::text
$$;

CREATE FUNCTION public.provider_event_backlog()
    RETURNS TABLE(provider text, state text, events bigint, oldest_due_seconds bigint, oldest_lock_wait_seconds bigint,
                  newest_failed_epoch_seconds bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT e.provider::text,e.state::text,count(*),
        coalesce(extract(epoch FROM clock_timestamp() - min(e.received_at)
            FILTER (WHERE e.state='QUEUED' AND e.available_at <= clock_timestamp()
                AND NOT public.event_waits_for_credential(e)
                AND NOT (public.event_connection_paused(e) AND NOT public.event_only_removes(e))
                AND (e.lock_wait_started_at IS NULL OR public.event_waits_for_resume(e,w.paused))))::bigint,0),
        coalesce(extract(epoch FROM clock_timestamp() - min(e.lock_wait_started_at)
            FILTER (WHERE e.state IN ('QUEUED','LEASED') AND public.event_waits_for_resume(e,w.paused) IS NOT TRUE))::bigint,0),
        coalesce(extract(epoch FROM max(e.ended_at) FILTER (WHERE e.state='DEAD'))::bigint,0)
    FROM public.provider_event e LEFT JOIN public.workspace_standing w ON w.workspace_id=e.workspace_id
    WHERE e.organization_id=public.current_organization() AND e.state IN ('QUEUED','LEASED','DEAD') AND e.closed_at IS NULL
    GROUP BY e.provider,e.state
$$;

REVOKE ALL ON FUNCTION public.event_only_removes(public.provider_event), public.event_connection_paused(public.provider_event),
    public.event_connection_refused(public.provider_event), public.event_waits_for_credential(public.provider_event),
    public.event_waits_for_resume(public.provider_event,boolean),
    public.claim_provider_event(bigint,text[],text,integer,boolean,text[],text[],bigint[],timestamptz,bigint),
    public.reap_provider_events(integer), public.provider_event_backlog() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.event_only_removes(public.provider_event), public.event_connection_paused(public.provider_event),
    public.event_connection_refused(public.provider_event), public.event_waits_for_credential(public.provider_event),
    public.event_waits_for_resume(public.provider_event,boolean),
    public.claim_provider_event(bigint,text[],text,integer,boolean,text[],text[],bigint[],timestamptz,bigint),
    public.reap_provider_events(integer), public.provider_event_backlog() TO hephaestus_app;

ALTER TABLE public.provider_event ENABLE ROW LEVEL SECURITY;
CREATE POLICY provider_event_owner ON public.provider_event TO hephaestus_app
    USING (workspace_id IS NOT DISTINCT FROM (SELECT public.workspace_or_none()))
    WITH CHECK (workspace_id IS NOT DISTINCT FROM (SELECT public.workspace_or_none()));

-- Scope each row through its organization or its parent. A second permissive policy
-- would let either the owner or the organization grant access on its own.
-- A restrictive policy grants nothing, so a table that has only restrictive ones still needs this one to open.
DO $$
DECLARE
    t record;
    rule text;
    mode text;
BEGIN
    FOR t IN
        SELECT c.oid::regclass AS relation, n.nspname AS schema_name, c.relname AS table_name,
               (c.relrowsecurity OR EXISTS (SELECT FROM pg_policy p WHERE p.polrelid=c.oid AND p.polpermissive)) AS has_owner,
               array_agg(a.attname) AS columns, array_agg(a.attname) FILTER (WHERE a.attnotnull) AS required
        FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
        JOIN pg_attribute a ON a.attrelid=c.oid AND a.attnum>0 AND NOT a.attisdropped
        WHERE c.relkind IN ('r','p') AND NOT c.relispartition
          AND n.nspname NOT LIKE 'pg\_%'
          AND n.nspname NOT IN ('information_schema','partman','monitoring','diagnosis','lifecycle_private')
        GROUP BY c.oid, n.nspname
    LOOP
        -- A list of visible parents is read whole for each statement. Use it only for the small parents workspace,
        -- connection and integration_server. For any other parent, look up the one row.
        -- A deployment app can serve several organizations. Its own policy also limits writes.
        -- llm_model.connection_id names an instance model connection.
        -- The publication handler binds the stored organization before it reads.
        IF t.relation IN ('public.integration_app'::regclass, 'public.llm_model'::regclass,
                          'public.event_publication'::regclass) THEN CONTINUE; END IF;
        -- In GitHub, organization_id is a native identifier.
        rule := CASE
            WHEN t.relation='public.llm_budget'::regclass THEN
                'organization_id IS NULL OR organization_id = public.current_organization()'
            WHEN t.schema_name='public' AND 'organization_id'=ANY(t.columns)
                THEN CASE WHEN 'organization_id'=ANY(t.required)
                    THEN 'organization_id = public.current_organization()'
                    ELSE 'organization_id IS NOT DISTINCT FROM public.current_organization()' END
            WHEN t.relation='github.workspace_organization'::regclass
                THEN 'workspace_id IN (SELECT id FROM public.workspace) AND organization_id IN (SELECT id FROM github.organization)'
            WHEN 'workspace_id'=ANY(t.required)
                THEN 'workspace_id IN (SELECT id FROM public.workspace)'
            WHEN 'account_id'=ANY(t.required) AND t.schema_name <> 'github'
                THEN format('EXISTS (SELECT FROM public.account parent WHERE parent.id = %I.account_id)', t.table_name)
            WHEN 'connection_id'=ANY(t.required)
                THEN 'connection_id IN (SELECT id FROM public.connection)'
            WHEN t.relation='public.provider_event_step'::regclass
                THEN 'EXISTS (SELECT FROM public.provider_event parent WHERE parent.id = provider_event_step.event_id)'
            WHEN 'server_id'=ANY(t.required)
                THEN 'server_id IN (SELECT id FROM public.integration_server)'
            WHEN 'workspace_id'=ANY(t.columns) THEN
                'CASE WHEN workspace_id IS NOT NULL THEN workspace_id IN (SELECT id FROM public.workspace) ' ||
                CASE WHEN 'connection_id'=ANY(t.columns)
                    THEN 'WHEN connection_id IS NOT NULL THEN connection_id IN (SELECT id FROM public.connection) '
                    ELSE '' END ||
                CASE WHEN 'subject_account_id'=ANY(t.columns)
                    THEN 'WHEN subject_account_id IS NOT NULL THEN EXISTS (SELECT FROM public.account parent WHERE parent.id = ' || quote_ident(t.table_name) || '.subject_account_id) '
                    WHEN 'session_account_id'=ANY(t.columns)
                    THEN 'WHEN coalesce(session_account_id,payer_account_id) IS NOT NULL THEN EXISTS (SELECT FROM public.account parent WHERE parent.id = coalesce(' || quote_ident(t.table_name) || '.session_account_id, ' || quote_ident(t.table_name) || '.payer_account_id)) '
                    ELSE '' END ||
                'ELSE public.current_organization() IS NULL END'
        END;
        -- Link rows have no server column. Every end of the link must be visible, including a nullable author.
        IF rule IS NULL AND t.schema_name IN ('github','gitlab','git') THEN
            SELECT string_agg(
                    format('(%sEXISTS (SELECT FROM %s parent WHERE parent.%I = %I.%I))',
                        CASE WHEN a.attnotnull THEN '' ELSE format('%I IS NULL OR ', a.attname) END,
                        f.confrelid::regclass, parent.attname, t.table_name, a.attname),
                    ' AND ' ORDER BY a.attname)
            INTO rule
            FROM pg_constraint f
            JOIN pg_attribute a ON a.attrelid=f.conrelid AND a.attnum=f.conkey[1]
            JOIN pg_attribute parent ON parent.attrelid=f.confrelid AND parent.attnum=f.confkey[1]
            WHERE f.conrelid=t.relation AND f.contype='f' AND cardinality(f.conkey)=1;
        END IF;
        IF rule IS NULL THEN CONTINUE; END IF;
        mode := CASE WHEN t.has_owner THEN 'RESTRICTIVE' ELSE 'PERMISSIVE' END;
        EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', t.relation);
        EXECUTE format('CREATE POLICY organization_scope ON %s AS %s TO hephaestus_app USING (%s) WITH CHECK (%s)',
                       t.relation, mode, rule, rule);
    END LOOP;
END $$;

-- Direct access to a partition bypasses the policy of its parent.
CREATE FUNCTION public.protect_auth_event_partitions() RETURNS void
    LANGUAGE plpgsql SET search_path TO 'pg_catalog', 'pg_temp' AS $$
DECLARE child regclass;
BEGIN
    FOR child IN SELECT inhrelid::regclass FROM pg_catalog.pg_inherits
        WHERE inhparent='public.auth_event'::regclass
          AND has_table_privilege('hephaestus_app', inhrelid, 'SELECT,INSERT,UPDATE,DELETE')
    LOOP
        EXECUTE format('REVOKE ALL ON %s FROM hephaestus_app', child);
    END LOOP;
END $$;

REVOKE ALL ON FUNCTION public.protect_auth_event_partitions() FROM PUBLIC, hephaestus_app;

ALTER TABLE public.personal_model_assignment ADD CONSTRAINT fk_personal_model_assignment_organization
    FOREIGN KEY (organization_id) REFERENCES public.organization(id) ON DELETE CASCADE;

ALTER TABLE public.mentoring_organization ADD CONSTRAINT fk_mentoring_organization_organization
    FOREIGN KEY (organization_id) REFERENCES public.organization(id) ON DELETE CASCADE;

ALTER TABLE public.review_organization ADD CONSTRAINT fk_review_organization_organization
    FOREIGN KEY (organization_id) REFERENCES public.organization(id) ON DELETE CASCADE;

-- A recovery starts before any organization is bound. Only the owner can record its event.
CREATE FUNCTION public.audit_restore_hold(held timestamptz)
    RETURNS bigint LANGUAGE sql VOLATILE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    INSERT INTO public.auth_event (organization_id, occurred_at, event_type, result, details)
    VALUES (NULL, held, 'RESTORE_HOLD_RAISED', 'SUCCESS', json_build_object('heldSince', held)::text)
    RETURNING id
$$;
REVOKE ALL ON FUNCTION public.audit_restore_hold(timestamptz) FROM PUBLIC, hephaestus_app;

-- An instance admin must release the restore hold, so only an active instance admin reads its audit event.
CREATE FUNCTION public.restore_hold_events(p_actor bigint)
    RETURNS SETOF public.auth_event LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT e.* FROM public.auth_event e
     WHERE e.organization_id IS NULL AND e.event_type='RESTORE_HOLD_RAISED'
       AND EXISTS (SELECT FROM public.account a JOIN public.organization_authority o ON o.id=a.organization_id
                    WHERE a.id=p_actor AND a.organization_id=public.current_organization()
                      AND a.status='ACTIVE' AND a.app_role='APP_ADMIN' AND o.first_organization)
$$;
REVOKE ALL ON FUNCTION public.restore_hold_events(bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.restore_hold_events(bigint) TO hephaestus_app;

-- The instance admin sees totals across organizations, never the addresses or the account changes.
CREATE FUNCTION public.restore_email_counts(p_actor bigint, held timestamptz)
    RETURNS TABLE(waiting bigint, expired bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT count(*) FILTER (WHERE b.lifted_at IS NULL AND a.state='ADMITTED'
                             AND a.payload->>'kind'='ACCOUNT_SECURITY_CHANGED'
                             AND a.restore_barrier_at IS DISTINCT FROM held),
           count(*) FILTER (WHERE a.expires_at BETWEEN held AND COALESCE(b.lifted_at, statement_timestamp())
                             AND (a.stop_reason IN ('EXPIRED','RESTORE_HELD') OR (a.state='ADMITTED' AND a.write_started_at IS NULL)))
      FROM public.restore_barrier b JOIN public.agent_action a ON a.kind='EMAIL'
     WHERE b.id=1 AND b.held_since=held AND (a.state='ADMITTED' OR a.stop_reason IN ('EXPIRED','RESTORE_HELD'))
       AND public.first_host() AND public.active_instance_admin(p_actor, public.current_organization())
$$;
REVOKE ALL ON FUNCTION public.restore_email_counts(bigint,timestamptz) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.restore_email_counts(bigint,timestamptz) TO hephaestus_app;

-- The immediate sender and the scheduled worker must agree on which action heads a lane.
CREATE FUNCTION public.action_lane_available(candidate public.agent_action)
    RETURNS boolean LANGUAGE sql STABLE SECURITY INVOKER
    RETURN NOT EXISTS (
      SELECT 1 FROM public.agent_action b
      WHERE b.organization_id = public.current_organization() AND b.lane_key = (candidate).lane_key AND b.id <> (candidate).id
        AND b.workspace_id IS NOT DISTINCT FROM (candidate).workspace_id
        AND (b.state = 'EXECUTING'
          OR ((candidate).state = 'ADMITTED' AND b.id < (candidate).id AND (
            (b.state = 'ADMITTED' AND NOT EXISTS (
              SELECT 1 FROM public.agent_action proof
               WHERE proof.organization_id = public.current_organization() AND proof.workspace_id = (candidate).workspace_id AND proof.lane_key = (candidate).lane_key
                 AND proof.id::text = (candidate).payload->>'reconciles'
                 AND proof.state = 'UNCERTAIN' AND proof.write_started_at IS NOT NULL
                 AND proof.kind = 'WORK_COMMENT' AND proof.operation = 'POST'
                 AND proof.uncertainty_resolution IS NULL))
            OR (b.state = 'UNCERTAIN' AND b.write_started_at IS NOT NULL
              AND b.uncertainty_resolution IS NULL AND starts_with(b.lane_key, 'work-target:')
              AND b.kind = 'WORK_COMMENT' AND b.operation = 'POST'
              AND b.id::text IS DISTINCT FROM (candidate).payload->>'reconciles')))))
    AND NOT EXISTS (
      SELECT 1 FROM public.agent_action blocked
      WHERE blocked.organization_id = public.current_organization() AND (candidate).operation = 'RETRACT'
        AND blocked.workspace_id = (candidate).workspace_id
        AND blocked.id = CAST((candidate).payload->>'waitsForProofOf' AS uuid)
        AND blocked.operation = 'POST' AND blocked.state = 'UNCERTAIN' AND blocked.uncertainty_resolution IS NULL);
REVOKE ALL ON FUNCTION public.action_lane_available(public.agent_action) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.action_lane_available(public.agent_action) TO hephaestus_app;

-- The organization samples the outbox without opening any workspace or reading the content of an action.
CREATE FUNCTION public.action_backlog(p_kinds text[])
    RETURNS TABLE(kind varchar, state varchar, actions bigint, oldest_due_seconds bigint, oldest_open_seconds bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT a.kind, a.state, count(*),
           COALESCE(floor(max(EXTRACT(EPOCH FROM statement_timestamp()
               - CASE a.state WHEN 'ADMITTED' THEN a.next_attempt_at ELSE a.leased_until END))
               FILTER (WHERE (a.state = 'ADMITTED' AND a.next_attempt_at <= statement_timestamp())
                          OR (a.state = 'EXECUTING' AND a.leased_until <= statement_timestamp()))), 0)::bigint,
           COALESCE(floor(max(EXTRACT(EPOCH FROM statement_timestamp() - a.created_at))), 0)::bigint
      FROM public.agent_action a
     WHERE a.organization_id = public.current_organization()
       AND a.state IN ('ADMITTED', 'EXECUTING') AND a.kind = ANY(p_kinds)
     GROUP BY a.kind, a.state
$$;
REVOKE ALL ON FUNCTION public.action_backlog(text[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.action_backlog(text[]) TO hephaestus_app;

CREATE FUNCTION public.blocked_action_lanes()
    RETURNS TABLE(lanes bigint, oldest_seconds bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    WITH uncertain AS (
        SELECT id, workspace_id, lane_key, ended_at FROM public.agent_action
         WHERE organization_id = public.current_organization()
           AND state = 'UNCERTAIN' AND write_started_at IS NOT NULL AND uncertainty_resolution IS NULL
           AND starts_with(lane_key, 'work-target:') AND kind = 'WORK_COMMENT' AND operation = 'POST'
    )
    SELECT count(DISTINCT u.lane_key),
           COALESCE(floor(EXTRACT(EPOCH FROM statement_timestamp() - min(u.ended_at))), 0)::bigint
      FROM uncertain u WHERE EXISTS (
        SELECT 1 FROM public.agent_action waiting
         WHERE waiting.organization_id = public.current_organization()
           AND waiting.workspace_id = u.workspace_id AND waiting.lane_key = u.lane_key
           AND waiting.id > u.id AND waiting.state = 'ADMITTED' AND waiting.next_attempt_at <= statement_timestamp()
           AND (waiting.expires_at IS NULL OR waiting.expires_at > statement_timestamp())
           AND waiting.restore_outcome IS DISTINCT FROM 'PENDING'
           AND waiting.kind = 'WORK_COMMENT' AND waiting.operation = 'POST'
           AND jsonb_exists(waiting.payload, 'copyLane'))
$$;
REVOKE ALL ON FUNCTION public.blocked_action_lanes() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.blocked_action_lanes() TO hephaestus_app;

CREATE FUNCTION public.oldest_pending_action_check()
    RETURNS bigint
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT COALESCE(CAST(EXTRACT(EPOCH FROM
               statement_timestamp() - min(GREATEST(restore_barrier_at, created_at))) AS bigint), 0)
      FROM public.agent_action
     WHERE organization_id = public.current_organization() AND restore_outcome = 'PENDING'
$$;
REVOKE ALL ON FUNCTION public.oldest_pending_action_check() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.oldest_pending_action_check() TO hephaestus_app;

CREATE FUNCTION public.last_action_attempt(p_kind text)
    RETURNS TABLE(state varchar, attempted_at timestamptz, waiting_for_retry bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT newest.state AS "state", newest.at AS "at",
           (SELECT count(*) FROM public.agent_action
             WHERE organization_id = public.current_organization() AND kind = p_kind AND state = 'ADMITTED' AND attempts > 0
               AND restore_outcome IS DISTINCT FROM 'PENDING') AS "waitingForRetry"
      FROM ((SELECT state, ended_at AS at FROM public.agent_action
              WHERE organization_id = public.current_organization() AND kind = p_kind AND ended_at IS NOT NULL AND attempts > 0
                AND (stop_reason IN ('COMPLETED', 'WRITE_UNCONFIRMED', 'LEASE_LOST_AFTER_WRITE', 'REJECTED',
                                     'ATTEMPTS_EXHAUSTED')
                  OR (stop_reason IN ('EXPIRED', 'SILENCED', 'WITHDRAWN', 'RECIPIENT_UNAVAILABLE', 'NOT_CONFIGURED')
                      AND attempts > 1))
              ORDER BY ended_at DESC LIMIT 1)
            UNION ALL
            (SELECT state, updated_at AS at FROM public.agent_action
              WHERE organization_id = public.current_organization() AND kind = p_kind AND state = 'ADMITTED' AND attempts > 0
                AND restore_outcome IS DISTINCT FROM 'PENDING'
              ORDER BY updated_at DESC LIMIT 1)) newest
     ORDER BY newest.at DESC LIMIT 1
$$;
REVOKE ALL ON FUNCTION public.last_action_attempt(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.last_action_attempt(text) TO hephaestus_app;

-- A lease identifies the workspace. Its payload stays behind the workspace policy.
CREATE FUNCTION public.claim_agent_actions(p_limit integer, p_lease bigint, p_once text[], p_kinds text[])
    RETURNS TABLE(id uuid, workspace_id bigint, epoch bigint)
    LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    WITH due AS (
        SELECT a.id FROM public.agent_action a
         WHERE a.organization_id = public.current_organization() AND a.kind = ANY(p_kinds)
           AND (SELECT pg_try_advisory_xact_lock_shared(hashtext('hephaestus'), hashtext('database-migration')))
           AND NOT EXISTS (SELECT 1 FROM public.restore_barrier WHERE held_since IS NOT NULL AND lifted_at IS NULL)
           AND a.restore_outcome IS DISTINCT FROM 'PENDING'
           AND ((a.state = 'ADMITTED' AND a.next_attempt_at <= clock_timestamp()
                 AND (a.expires_at IS NULL OR a.expires_at > clock_timestamp()))
             OR (a.state = 'EXECUTING' AND a.leased_until <= clock_timestamp()
                 AND a.attempts < a.max_attempts AND a.wanted <> 'NOT_SENT'
                 AND (a.write_started_at IS NULL OR a.kind <> ALL(p_once))
                 AND ((a.write_started_at IS NOT NULL AND a.wanted = 'PRESENT')
                   OR a.expires_at IS NULL OR a.expires_at > clock_timestamp())))
           AND public.action_lane_available(a)
         ORDER BY a.next_attempt_at, a.id LIMIT p_limit FOR UPDATE OF a SKIP LOCKED
    )
    UPDATE public.agent_action c
       SET state = 'EXECUTING', lease_epoch = c.lease_epoch + 1, attempts = c.attempts + 1,
           leased_until = clock_timestamp() + make_interval(secs => p_lease), updated_at = clock_timestamp(),
           next_attempt_at = LEAST(c.next_attempt_at, now())
      FROM due WHERE c.organization_id = public.current_organization() AND c.id = due.id
    RETURNING c.id, c.workspace_id, c.lease_epoch
$$;
REVOKE ALL ON FUNCTION public.claim_agent_actions(integer,bigint,text[],text[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.claim_agent_actions(integer,bigint,text[],text[]) TO hephaestus_app;

CREATE FUNCTION public.stale_agent_actions(p_once text[], p_kinds text[], p_limit integer)
    RETURNS SETOF uuid
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT a.id FROM public.agent_action a
     WHERE a.organization_id = public.current_organization() AND a.kind = ANY(p_kinds)
       AND NOT EXISTS (SELECT 1 FROM public.restore_barrier WHERE held_since IS NOT NULL AND lifted_at IS NULL)
       AND a.restore_outcome IS DISTINCT FROM 'PENDING'
       AND ((a.state = 'ADMITTED' AND a.expires_at <= statement_timestamp())
         OR (a.state = 'EXECUTING' AND a.leased_until <= statement_timestamp()
             AND (a.attempts >= a.max_attempts OR a.wanted = 'NOT_SENT'
               OR (a.write_started_at IS NOT NULL AND a.kind = ANY(p_once))
               OR ((a.write_started_at IS NULL OR a.wanted = 'GONE') AND a.expires_at <= statement_timestamp()))))
     ORDER BY a.id LIMIT p_limit
$$;
REVOKE ALL ON FUNCTION public.stale_agent_actions(text[],text[],integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.stale_agent_actions(text[],text[],integer) TO hephaestus_app;

-- A stored action id lets a worker bind its owner before the transaction locks or reads the action.
CREATE FUNCTION public.action_place(p_id uuid)
    RETURNS TABLE(id uuid, workspace_id bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT a.id, a.workspace_id FROM public.agent_action a
     WHERE a.organization_id = public.current_organization() AND a.id = p_id
$$;
REVOKE ALL ON FUNCTION public.action_place(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.action_place(uuid) TO hephaestus_app;

-- Restore checks use a separate lease. Only the bound reader can see the action that needs checking.
CREATE FUNCTION public.claim_action_checks(p_limit integer, p_lease bigint, p_check text[])
    RETURNS TABLE(id uuid, workspace_id bigint, token uuid)
    LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    WITH due AS (
        SELECT d.id FROM public.agent_action d
         WHERE d.organization_id = public.current_organization()
           AND d.restore_outcome = 'PENDING' AND d.kind = ANY(p_check) AND d.check_after <= clock_timestamp()
           AND (d.check_leased_until IS NULL OR d.check_leased_until <= clock_timestamp())
           AND (d.state <> 'EXECUTING' OR d.leased_until <= clock_timestamp())
           AND (SELECT pg_try_advisory_xact_lock_shared(hashtext('hephaestus'), hashtext('database-migration')))
         ORDER BY d.check_after, d.id LIMIT p_limit FOR UPDATE OF d SKIP LOCKED
    )
    UPDATE public.agent_action c SET check_token = gen_random_uuid(), checks = c.checks + 1,
           check_leased_until = clock_timestamp() + make_interval(secs => p_lease)
      FROM due WHERE c.organization_id = public.current_organization() AND c.id = due.id
    RETURNING c.id, c.workspace_id, c.check_token
$$;
REVOKE ALL ON FUNCTION public.claim_action_checks(integer,bigint,text[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.claim_action_checks(integer,bigint,text[]) TO hephaestus_app;

CREATE FUNCTION public.suppressible_actions(p_kinds text[], p_limit integer)
    RETURNS SETOF uuid
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT public.required_organization();
    SELECT a.id FROM public.agent_action a
     WHERE a.organization_id = public.current_organization()
       AND a.restore_outcome = 'PENDING' AND a.kind = ANY(p_kinds)
       AND (a.state <> 'EXECUTING' OR a.leased_until <= statement_timestamp())
     ORDER BY a.id LIMIT p_limit
$$;
REVOKE ALL ON FUNCTION public.suppressible_actions(text[],integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.suppressible_actions(text[],integer) TO hephaestus_app;

-- A restore puts one hold on the installation. Mark and count actions across organizations
-- without returning any organization, workspace, recipient or payload to the caller.
CREATE FUNCTION public.mark_restored_actions(held timestamptz, kinds text[])
    RETURNS integer LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    -- An admin re-hold has its own actor and audit. Only a new recovery needs this event.
    SELECT public.audit_restore_hold(held) FROM public.restore_barrier
     WHERE id = 1 AND held_since = held AND lifted_at IS NULL AND raised_for_restore_point IS NOT NULL;
    WITH locked AS MATERIALIZED (
        SELECT id, kind = ANY(kinds) AS known,
               kind = 'SLACK_REMOVE' OR operation IS NOT DISTINCT FROM 'RETRACT' AS repeats
          FROM public.agent_action
         WHERE state IN ('ADMITTED', 'EXECUTING') AND wanted <> 'NOT_SENT'
           AND EXISTS (SELECT FROM public.restore_barrier WHERE id = 1 AND held_since = held AND lifted_at IS NULL)
         -- A claim of an account visits each workspace, then the rows of none. Another order can deadlock with it.
         ORDER BY workspace_id NULLS LAST, id FOR UPDATE
    ), marked AS (
        UPDATE public.agent_action a SET restore_barrier_at = held,
               restore_outcome = CASE WHEN NOT locked.known THEN 'NOT_DECODED'
                                      WHEN locked.repeats THEN 'REPEATS' ELSE 'PENDING' END,
               check_after = CASE WHEN locked.known AND NOT locked.repeats THEN clock_timestamp() END,
               check_leased_until = NULL, check_token = NULL, checks = 0
          FROM locked WHERE a.id = locked.id RETURNING 1
    )
    SELECT count(*)::integer FROM marked
$$;
COMMENT ON FUNCTION public.mark_restored_actions(timestamptz,text[]) IS
    'Runs without an organization: one restore barrier holds the sends of the whole installation.';
REVOKE ALL ON FUNCTION public.mark_restored_actions(timestamptz,text[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.mark_restored_actions(timestamptz,text[]) TO hephaestus_app;

CREATE FUNCTION public.lift_restore_barrier()
    RETURNS integer LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    WITH lifted AS (
        UPDATE public.restore_barrier b SET lifted_at = clock_timestamp(), lift_counts = COALESCE((
                 SELECT jsonb_object_agg(o.restore_outcome, o.actions)
                   FROM (SELECT restore_outcome, count(*) AS actions FROM public.agent_action
                          WHERE restore_barrier_at = b.held_since GROUP BY restore_outcome) o), '{}'::jsonb)
         WHERE b.id = 1 AND b.held_since IS NOT NULL AND b.lifted_at IS NULL
           AND NOT EXISTS (SELECT FROM public.agent_action
                            WHERE restore_outcome = 'PENDING'
                               OR (state = 'EXECUTING' AND leased_until > clock_timestamp()))
        RETURNING 1
    )
    SELECT count(*)::integer FROM lifted
$$;
COMMENT ON FUNCTION public.lift_restore_barrier() IS
    'Runs without an organization: one restore barrier holds the sends of the whole installation.';
REVOKE ALL ON FUNCTION public.lift_restore_barrier() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.lift_restore_barrier() TO hephaestus_app;

-- The authenticated runtime addresses a workspace before it can open an organization transaction.
CREATE FUNCTION public.runtime_workspace_organization(p_workspace bigint) RETURNS bigint
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT organization_id FROM public.workspace
    WHERE id = p_workspace AND public.current_organization() IS NULL
        AND current_setting('hephaestus.runtime_callback', true) = 'on'
$$;
COMMENT ON FUNCTION public.runtime_workspace_organization(bigint) IS
    'Runs without an organization: a callback of the runtime asks here which organization to bind.';

REVOKE ALL ON FUNCTION public.runtime_workspace_organization(bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.runtime_workspace_organization(bigint) TO hephaestus_app;

-- The restore receipt outlives the organization. It carries no host, account or display name.
CREATE TABLE public.organization_erasure (
    organization_id bigint PRIMARY KEY,
    erased_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
REVOKE ALL ON public.organization_erasure FROM PUBLIC, hephaestus_app;
REVOKE DELETE, TRUNCATE ON public.organization FROM hephaestus_app;

CREATE FUNCTION public.erasure_organizations_lock_due(target bigint) RETURNS boolean
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    PERFORM FROM public.organization
        WHERE id=target AND NOT first_organization AND state='ERASING' AND erase_after <= CURRENT_TIMESTAMP
        FOR UPDATE;
    IF NOT FOUND THEN RETURN false; END IF;
    RETURN NOT EXISTS (SELECT FROM public.workspace WHERE organization_id=target AND status <> 'PURGED');
END
$$;
REVOKE ALL ON FUNCTION public.erasure_organizations_lock_due(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_accounts_ready(target bigint) RETURNS boolean
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT NOT (EXISTS (SELECT FROM public.account WHERE organization_id=target AND status <> 'DELETED')
        OR EXISTS (SELECT FROM public.privacy_journal WHERE organization_id=target AND requires_shipping AND shipped_at IS NULL)
        OR NOT EXISTS (SELECT FROM public.privacy_journal WHERE organization_id=target AND kind='ORGANIZATION_ERASED'
                       AND refs=jsonb_build_object('organizationId',target)));
$$;
REVOKE ALL ON FUNCTION public.erasure_accounts_ready(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_accounts_people(target bigint) RETURNS bigint[]
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT ARRAY(SELECT id FROM public.account WHERE organization_id=target);
$$;
REVOKE ALL ON FUNCTION public.erasure_accounts_people(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_accounts_servers(target bigint) RETURNS bigint[]
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT ARRAY(SELECT id FROM public.integration_server WHERE organization_id=target);
$$;
REVOKE ALL ON FUNCTION public.erasure_accounts_servers(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_mentoring_check_sessions(spaces bigint[]) RETURNS void
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    IF EXISTS (SELECT FROM public.session WHERE workspace_id=ANY(spaces)) THEN
        RAISE EXCEPTION 'Organization purge is incomplete in session' USING ERRCODE='55000', TABLE='session';
    END IF;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_mentoring_check_sessions(bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_reviews_check_purge(spaces bigint[]) RETURNS void
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    IF EXISTS (SELECT FROM public.review WHERE workspace_id=ANY(spaces)) THEN
        RAISE EXCEPTION 'Organization purge is incomplete in review' USING ERRCODE='55000', TABLE='review';
    END IF;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_reviews_check_purge(bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_mentoring_check_feedback(spaces bigint[]) RETURNS void
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    IF EXISTS (SELECT FROM public.board_feedback WHERE workspace_id=ANY(spaces)) THEN
        RAISE EXCEPTION 'Organization purge is incomplete in board_feedback' USING ERRCODE='55000', TABLE='board_feedback';
    END IF;
    IF EXISTS (SELECT FROM public.review_feedback WHERE workspace_id=ANY(spaces)) THEN
        RAISE EXCEPTION 'Organization purge is incomplete in review_feedback' USING ERRCODE='55000', TABLE='review_feedback';
    END IF;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_mentoring_check_feedback(bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_context_check_purge(target bigint, spaces bigint[]) RETURNS void
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    IF EXISTS (SELECT FROM public.captured_work WHERE workspace_id=ANY(spaces)) THEN
        RAISE EXCEPTION 'Organization purge is incomplete in captured_work' USING ERRCODE='55000', TABLE='captured_work';
    END IF;
    IF EXISTS (SELECT FROM public.item WHERE workspace_id=ANY(spaces)) THEN
        RAISE EXCEPTION 'Organization purge is incomplete in item' USING ERRCODE='55000', TABLE='item';
    END IF;
    IF EXISTS (SELECT FROM public.artifact WHERE organization_id=target AND (object_key IS NOT NULL OR erased_at IS NULL)) THEN
        RAISE EXCEPTION 'Organization purge is incomplete in artifact' USING ERRCODE='55000', TABLE='artifact';
    END IF;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_context_check_purge(bigint, bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_accounts_check_exports(people bigint[]) RETURNS void
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    IF EXISTS (SELECT FROM public.account_export WHERE account_id=ANY(people)) THEN
        RAISE EXCEPTION 'Organization purge is incomplete in account_export' USING ERRCODE='55000', TABLE='account_export';
    END IF;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_accounts_check_exports(bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_accounts_audit(target bigint) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.auth_event WHERE organization_id=target;
    DELETE FROM public.config_audit_event WHERE organization_id=target;
$$;
REVOKE ALL ON FUNCTION public.erasure_accounts_audit(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_accounts_challenges(target bigint) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.passkey_challenge WHERE organization_id=target;
$$;
REVOKE ALL ON FUNCTION public.erasure_accounts_challenges(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_platform_publications(target bigint) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.event_publication WHERE organization_id=target;
$$;
REVOKE ALL ON FUNCTION public.erasure_platform_publications(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_context_events(target bigint) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.provider_event WHERE organization_id=target;
$$;
REVOKE ALL ON FUNCTION public.erasure_context_events(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_accounts_identities(target bigint, people bigint[], servers bigint[]) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.person_data_request WHERE organization_id=target;
    DELETE FROM public.passkey_credential WHERE account_id=ANY(people);
    DELETE FROM public.passkey_recovery_code WHERE account_id=ANY(people);
    DELETE FROM public.operator_statement WHERE organization_id=target;
    DELETE FROM public.identity WHERE organization_id=target;
    DELETE FROM public.identity_restriction WHERE server_id=ANY(servers);
    DELETE FROM public.login_provider WHERE organization_id=target;
    DELETE FROM public.first_admin WHERE organization_id=target;
$$;
REVOKE ALL ON FUNCTION public.erasure_accounts_identities(bigint, bigint[], bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_ai_usage(target bigint) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.llm_call_permit WHERE organization_id=target;
    DELETE FROM public.llm_usage_event WHERE organization_id=target;
    DELETE FROM public.llm_budget WHERE organization_id=target;
$$;
REVOKE ALL ON FUNCTION public.erasure_ai_usage(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_organizations_membership(target bigint) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.workspace_slug_reservation WHERE organization_id=target;
    DELETE FROM public.workspace_slug_history WHERE organization_id=target;
    DELETE FROM public.membership WHERE organization_id=target;
$$;
REVOKE ALL ON FUNCTION public.erasure_organizations_membership(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_context_artifacts(target bigint) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.artifact WHERE organization_id=target;
$$;
REVOKE ALL ON FUNCTION public.erasure_context_artifacts(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_organizations_onboarding(spaces bigint[]) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.workspace_onboarding_settings WHERE workspace_id=ANY(spaces);
$$;
REVOKE ALL ON FUNCTION public.erasure_organizations_onboarding(bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_context_connections(spaces bigint[], servers bigint[]) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.activity_automation WHERE workspace_id=ANY(spaces);
    DELETE FROM public.connection_activity WHERE workspace_id=ANY(spaces);
    DELETE FROM public.connection_audit WHERE workspace_id=ANY(spaces);
    DELETE FROM public.provider_credential_pause WHERE workspace_id=ANY(spaces);
    DELETE FROM public.workspace_sync_state WHERE workspace_id=ANY(spaces);
    DELETE FROM public.sync_job WHERE workspace_id=ANY(spaces);
    DELETE FROM github.connected_repository WHERE workspace_id=ANY(spaces);
    DELETE FROM github.workspace_organization WHERE workspace_id=ANY(spaces);
    DELETE FROM gitlab.connected_project WHERE workspace_id=ANY(spaces);
    DELETE FROM gitlab.stopped_project WHERE workspace_id=ANY(spaces);
    DELETE FROM gitlab.workspace_group WHERE workspace_id=ANY(spaces);

    -- A provider account can have the same native ID in a different organization.
    DELETE FROM github.team_member WHERE team_id IN (SELECT id FROM github.team WHERE server_id=ANY(servers));
    DELETE FROM github.team_repository WHERE team_id IN (SELECT id FROM github.team WHERE server_id=ANY(servers));
    DELETE FROM github.team WHERE server_id=ANY(servers);
    DELETE FROM github.repository WHERE server_id=ANY(servers);
    DELETE FROM github.organization WHERE server_id=ANY(servers);
    DELETE FROM gitlab.project WHERE server_id=ANY(servers);
    DELETE FROM gitlab."group" WHERE server_id=ANY(servers);
    DELETE FROM git.repository WHERE server_id=ANY(servers);
    DELETE FROM public.provider_user WHERE server_id=ANY(servers);
    DELETE FROM public.connection WHERE workspace_id=ANY(spaces);
$$;
REVOKE ALL ON FUNCTION public.erasure_context_connections(bigint[], bigint[]) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_accounts_servers_and_apps(target bigint) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.integration_app WHERE organization_id=target;
    DELETE FROM public.integration_server WHERE organization_id=target;
$$;
REVOKE ALL ON FUNCTION public.erasure_accounts_servers_and_apps(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_organizations_remove_workspaces(target bigint) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.workspace WHERE organization_id=target;
$$;
REVOKE ALL ON FUNCTION public.erasure_organizations_remove_workspaces(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_accounts_record_erasure(target bigint) RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    DELETE FROM public.account WHERE organization_id=target;
    INSERT INTO public.organization_erasure(organization_id) VALUES(target) ON CONFLICT DO NOTHING;
$$;
REVOKE ALL ON FUNCTION public.erasure_accounts_record_erasure(bigint) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.erasure_organizations_remove(target bigint) RETURNS boolean
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    DELETE FROM public.organization WHERE id=target;
    RETURN FOUND;
END
$$;
REVOKE ALL ON FUNCTION public.erasure_organizations_remove(bigint) FROM PUBLIC, hephaestus_app;

-- The workspace and account purges run first. Their tombstones make a stopped pass resumable.
-- A caller cannot name a target. Even the last step must still be bound to the due organization.
CREATE FUNCTION public.finish_organization_erasure() RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    target bigint := public.current_organization();
    spaces bigint[];
    people bigint[];
    servers bigint[];
BEGIN
    PERFORM public.required_organization();
    IF NOT public.erasure_organizations_lock_due(target) THEN RETURN false; END IF;
    IF NOT public.erasure_accounts_ready(target) THEN RETURN false; END IF;

    spaces := public.erasure_organizations_workspaces(target);
    people := public.erasure_accounts_people(target);
    servers := public.erasure_accounts_servers(target);
    PERFORM public.erasure_mentoring_check_sessions(spaces);
    PERFORM public.erasure_reviews_check_purge(spaces);
    PERFORM public.erasure_mentoring_check_feedback(spaces);
    PERFORM public.erasure_context_check_purge(target, spaces);
    PERFORM public.erasure_accounts_check_exports(people);

    -- These records still refer to the server, workspace or account that must go before the organization.
    PERFORM set_config('hephaestus.erased_audit', 'organization:' || target, true);
    PERFORM public.erasure_accounts_audit(target);
    PERFORM set_config('hephaestus.erased_audit', '', true);
    PERFORM public.erasure_accounts_challenges(target);
    PERFORM public.erasure_platform_publications(target);
    PERFORM public.erasure_context_events(target);
    PERFORM public.erasure_accounts_identities(target, people, servers);
    PERFORM public.erasure_ai_usage(target);
    PERFORM public.erasure_organizations_membership(target);
    PERFORM public.erasure_context_artifacts(target);
    PERFORM public.erasure_organizations_onboarding(spaces);
    PERFORM public.erasure_context_connections(spaces, servers);
    PERFORM public.erasure_accounts_servers_and_apps(target);
    PERFORM public.erasure_organizations_remove_workspaces(target);
    PERFORM public.erasure_accounts_record_erasure(target);
    RETURN public.erasure_organizations_remove(target);
END $$;
REVOKE ALL ON FUNCTION public.finish_organization_erasure() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.finish_organization_erasure() TO hephaestus_app;

ALTER TABLE public.feedback_delivery
    ADD COLUMN finding_version_id uuid,
    ADD CONSTRAINT sfk_feedback_delivery_finding_version FOREIGN KEY (finding_version_id, workspace_id)
        REFERENCES reviews.finding_version (id, workspace_id) ON DELETE SET NULL (finding_version_id);
CREATE INDEX idx_feedback_delivery_finding_version ON public.feedback_delivery (finding_version_id, workspace_id)
    WHERE finding_version_id IS NOT NULL;

ALTER TABLE public.board_feedback_source
    ADD CONSTRAINT sfk_board_feedback_source_finding FOREIGN KEY (finding_version_id, workspace_id)
        REFERENCES reviews.finding_version (id, workspace_id) ON DELETE CASCADE;

ALTER TABLE public.feedback_response
    ADD CONSTRAINT sfk_feedback_response_finding_version FOREIGN KEY (finding_version_id, workspace_id)
        REFERENCES reviews.finding_version (id, workspace_id) ON DELETE CASCADE,
    ADD CONSTRAINT sfk_feedback_response_account FOREIGN KEY (account_id) REFERENCES public.account (id) ON DELETE CASCADE,
    ADD CONSTRAINT sfk_feedback_response_recurring_feedback FOREIGN KEY (recurring_feedback_id, workspace_id)
        REFERENCES public.recurring_feedback (id, workspace_id) ON DELETE CASCADE,
    ADD CONSTRAINT sfk_feedback_response_comment FOREIGN KEY (workspace_id, comment_key)
        REFERENCES public.send_intent (workspace_id, intent_key) ON DELETE CASCADE;

-- What a person answered, for each Finding. A comment can explain several, and its answer then counts for each of them
-- that is about this person. An edited comment stays the same comment, but an older answer says nothing about a Finding
-- that came later.
CREATE VIEW public.finding_response WITH (security_invoker='true') AS
    SELECT r.finding_version_id AS finding_id, r.id, r.workspace_id, r.account_id, r.resolution, r.usefulness, r.comment,
           r.created_at
    FROM public.feedback_response r WHERE r.finding_version_id IS NOT NULL
    UNION ALL
    SELECT v.id, r.id, r.workspace_id, r.account_id, r.resolution, r.usefulness, r.comment,
           r.created_at
    FROM public.feedback_response r
    JOIN public.send_intent s ON s.workspace_id = r.workspace_id AND s.intent_key = r.comment_key
    JOIN public.feedback_delivery p ON p.workspace_id = s.workspace_id AND p.item_id = s.item_id AND p.receipt = s.receipt
        AND p.place = 'WORK' AND p.account_id = r.account_id
    JOIN reviews.finding_version v ON v.workspace_id = p.workspace_id AND v.id = p.finding_version_id
    WHERE r.created_at >= v.recorded_at;
ALTER VIEW public.finding_response OWNER TO hephaestus_owner;
GRANT SELECT ON public.finding_response TO hephaestus_app;

-- An answer to a comment can repeat what the comment explained, so it goes with the last Finding of the comment.
CREATE FUNCTION public.finding_remains(p_workspace bigint, p_version uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY INVOKER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT FROM reviews.finding_version v WHERE v.id=p_version AND v.workspace_id=p_workspace)
$$;
REVOKE ALL ON FUNCTION public.finding_remains(bigint, uuid) FROM PUBLIC, hephaestus_app;

CREATE FUNCTION public.delete_response_of_gone_findings() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'pg_temp'
    AS $$
BEGIN
    -- A new plan for the same problem also clears the Finding, and then the Finding is still there.
    IF public.finding_remains(OLD.workspace_id, OLD.finding_version_id) THEN
        RETURN NULL;
    END IF;
    DELETE FROM public.feedback_response r USING public.send_intent s
    WHERE s.workspace_id = OLD.workspace_id AND s.item_id = OLD.item_id AND s.receipt = OLD.receipt
      AND r.workspace_id = s.workspace_id AND r.comment_key = s.intent_key
      AND public.workspace_in_current_organization(r.workspace_id)
      AND NOT EXISTS (SELECT 1 FROM public.feedback_delivery p WHERE p.workspace_id = OLD.workspace_id
          AND p.item_id = OLD.item_id AND p.receipt = OLD.receipt
          AND p.finding_version_id IS NOT NULL);
    RETURN NULL;
END $$;
ALTER FUNCTION public.delete_response_of_gone_findings() OWNER TO hephaestus_owner;
REVOKE ALL ON FUNCTION public.delete_response_of_gone_findings() FROM PUBLIC, hephaestus_app;
CREATE TRIGGER feedback_delivery_finding_gone AFTER UPDATE OF finding_version_id ON public.feedback_delivery FOR EACH ROW
    WHEN (OLD.finding_version_id IS NOT NULL AND NEW.finding_version_id IS NULL
          AND OLD.receipt IS NOT NULL)
    EXECUTE FUNCTION public.delete_response_of_gone_findings();

CREATE TRIGGER trg_feedback_receipt_deleted_exports AFTER DELETE ON public.feedback_delivery FOR EACH ROW EXECUTE FUNCTION public.account_export_receipt_changed();

CREATE TRIGGER trg_feedback_receipt_changed_exports AFTER UPDATE ON public.feedback_delivery FOR EACH ROW
    WHEN ((OLD.account_id, OLD.finding_version_id, OLD.state, OLD.delivered_at, OLD.took_back,
           OLD.receipt)
          IS DISTINCT FROM (NEW.account_id, NEW.finding_version_id, NEW.state, NEW.delivered_at,
           NEW.took_back, NEW.receipt))
    EXECUTE FUNCTION public.account_export_receipt_changed();

CREATE INDEX idx_group_connection_id_workspace_id_parent_group_id ON gitlab."group" (connection_id, workspace_id, parent_group_id);
CREATE INDEX idx_group_server_id ON gitlab."group" (server_id);
CREATE INDEX idx_workspace_group_connection_id_workspace_id_group_id ON gitlab.workspace_group (connection_id, workspace_id, group_id);
CREATE INDEX idx_agent_action_organization_id_subject_account_id ON public.agent_action (organization_id, subject_account_id);
CREATE INDEX idx_agent_action_organization_id_workspace_id ON public.agent_action (organization_id, workspace_id);
CREATE INDEX idx_agreed_moment_account_id ON public.agreed_moment (account_id);
CREATE INDEX idx_artifact_organization_id ON public.artifact (organization_id);
CREATE INDEX idx_auth_event_organization_id ON public.auth_event (organization_id);
CREATE INDEX idx_check_mark_created_by_id ON public.check_mark (created_by_id);
CREATE INDEX idx_check_mark_removed_by_id ON public.check_mark (removed_by_id);
CREATE INDEX idx_config_audit_event_organization_id ON public.config_audit_event (organization_id);
CREATE INDEX idx_connection_paused_by ON public.connection (paused_by);
CREATE INDEX idx_connection_server_id ON public.connection (server_id);
CREATE INDEX idx_emergency_access_instance_admin_id ON public.emergency_access (instance_admin_id);
CREATE INDEX idx_emergency_access_workspace_id ON public.emergency_access (workspace_id);
CREATE INDEX idx_feedback_response_finding_version ON public.feedback_response (finding_version_id, workspace_id);
CREATE INDEX idx_feedback_response_account_id ON public.feedback_response (account_id);
CREATE INDEX idx_feedback_response_comment ON public.feedback_response (workspace_id, comment_key, created_at);
CREATE INDEX idx_feedback_response_recurring_feedback ON public.feedback_response (recurring_feedback_id, workspace_id, created_at);
CREATE INDEX idx_first_admin_organization_id_server_id ON public.first_admin (organization_id, server_id);
CREATE INDEX idx_identity_organization_id_account_id ON public.identity (organization_id, account_id);
CREATE INDEX idx_integration_app_organization_id_server_id ON public.integration_app (organization_id, server_id);
CREATE INDEX idx_integration_app_organization_id_workspace_id ON public.integration_app (organization_id, workspace_id);
CREATE INDEX idx_item_server_kind_native ON public.item (server_id, kind, native_number, workspace_id);
CREATE INDEX idx_item_connection_workspace_id_connection_id_source_tool_serv ON public.item_connection (workspace_id, connection_id, source_tool, server_id);
CREATE INDEX idx_item_connection_workspace_id_item_id_source_tool_server_id ON public.item_connection (workspace_id, item_id, source_tool, server_id);
CREATE INDEX idx_login_provider_app_id ON public.login_provider (app_id);
CREATE INDEX idx_membership_organization_id_account_id ON public.membership (organization_id, account_id);
CREATE INDEX idx_membership_organization_id_workspace_id ON public.membership (organization_id, workspace_id);
CREATE INDEX idx_person_data_request_organization_id ON public.person_data_request (organization_id);
CREATE INDEX idx_person_quiet_workspace_id_moment_id ON public.person_quiet (workspace_id, moment_id);
CREATE INDEX idx_personal_delivery_place ON public.personal_message_delivery
    (organization_id,workspace_id,account_id,connection_id,channel,place_id);
CREATE INDEX idx_privacy_journal_organization_id ON public.privacy_journal (organization_id);
CREATE INDEX idx_problem_absence_check_id_workspace_id ON public.problem_absence (check_id, workspace_id);
CREATE INDEX idx_review_check_practice_version_id_practice_id_workspace_id ON public.review_check (practice_version_id, practice_id, workspace_id);
CREATE INDEX idx_review_schedule_workspace_id_moment_id ON public.review_schedule (workspace_id, moment_id);
CREATE INDEX idx_workspace_slug_history_organization_id_workspace_id ON public.workspace_slug_history (organization_id, workspace_id);
