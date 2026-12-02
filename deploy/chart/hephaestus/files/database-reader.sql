-- The read-only login for diagnosis (docs/admin/monitoring.mdx § Give read access for diagnosis). Run it as the
-- PostgreSQL administrator, connected to the migrated Hephaestus database, after database-quiet.sql in the same
-- session. It takes the SCRAM-SHA-256 verifier of the password from the environment of psql, never the password, and
-- the last day of access, in UTC, from the psql variable reader_valid_until:
--
--   export DATABASE_READER_VERIFIER="$(perl scram-sha-256.pl DATABASE_READER_PASSWORD)"
--   psql -v reader_valid_until=2026-12-31 -f database-quiet.sql -f database-reader.sql
--
-- hephaestus_reader holds no role attribute and no membership. It reads only the columns of the allowlist below: the
-- identifiers, states, reasons, counts and times of the review queue, its runs and attempts, the practices they
-- measure and the model connections that serve them. It reads no free text, no feedback, no evidence and no
-- credential, it writes nothing, and its access ends on the given day. PostgreSQL logs each of its statements. Each
-- statement is idempotent: a new run sets a new verifier and a new last day, and grants the allowlist again.
\set ON_ERROR_STOP on
\if :{?hephaestus_quiet}
\else
DO $$ BEGIN RAISE EXCEPTION 'database-reader.sql sets a verifier: run database-quiet.sql first, in the same psql session'; END $$;
\endif

\getenv reader_verifier DATABASE_READER_VERIFIER
\if :{?reader_verifier}
\else
DO $$ BEGIN RAISE EXCEPTION 'database-reader.sql needs DATABASE_READER_VERIFIER in the environment of psql, from scram-sha-256.pl'; END $$;
\endif
-- PostgreSQL stores any other value as a password, which it then hashes itself: only a verifier may pass.
SELECT :'reader_verifier' ~ '^SCRAM-SHA-256\$[0-9]+:[A-Za-z0-9+/]+=*\$[A-Za-z0-9+/]+=*:[A-Za-z0-9+/]+=*$' AS hephaestus_verifier \gset
\if :hephaestus_verifier
\else
DO $$ BEGIN RAISE EXCEPTION 'database-reader.sql takes a SCRAM-SHA-256 verifier, never a password: compute it with scram-sha-256.pl'; END $$;
\endif

-- Access that expires is the default: a run without a last day stops, and the last day is at most 30 days ahead.
\if :{?reader_valid_until}
\else
DO $$ BEGIN RAISE EXCEPTION 'database-reader.sql needs the last day of access, such as -v reader_valid_until=2026-12-31'; END $$;
\endif
SELECT :'reader_valid_until' ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' AS hephaestus_valid_until_date \gset
\if :hephaestus_valid_until_date
\else
DO $$ BEGIN RAISE EXCEPTION 'database-reader.sql takes the last day of access as YYYY-MM-DD'; END $$;
\endif
SELECT :'reader_valid_until'::date BETWEEN (now() AT TIME ZONE 'UTC')::date AND (now() AT TIME ZONE 'UTC')::date + 30
           AS hephaestus_valid_until_near,
       ((:'reader_valid_until'::date + 1)::timestamp AT TIME ZONE 'UTC')::text AS reader_expires_at \gset
\if :hephaestus_valid_until_near
\else
DO $$ BEGIN RAISE EXCEPTION 'database-reader.sql takes a last day of access from today to 30 days ahead, in UTC'; END $$;
\endif

BEGIN;

SELECT 'CREATE ROLE hephaestus_reader' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'hephaestus_reader') \gexec
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'hephaestus_reader'
               AND (rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb OR rolreplication)) THEN
        RAISE EXCEPTION 'hephaestus_reader must hold no role attribute: it reads the allowlisted columns only'
            USING HINT = 'As a superuser, ALTER ROLE hephaestus_reader NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB NOREPLICATION.';
    END IF;
END
$$;
ALTER ROLE hephaestus_reader WITH LOGIN NOINHERIT CONNECTION LIMIT 2 VALID UNTIL :'reader_expires_at'
    PASSWORD :'reader_verifier';
-- default_transaction_read_only and the timeouts protect the server from a mistake: the role can change them, and the
-- grants alone keep it from writing. Only a superuser can change log_statement, so every statement reaches the log.
ALTER ROLE hephaestus_reader SET default_transaction_read_only = on;
ALTER ROLE hephaestus_reader SET statement_timeout = '30s';
ALTER ROLE hephaestus_reader SET lock_timeout = '5s';
ALTER ROLE hephaestus_reader SET idle_in_transaction_session_timeout = '60s';
ALTER ROLE hephaestus_reader SET idle_session_timeout = '15min';
ALTER ROLE hephaestus_reader SET log_statement = 'all';

-- A revoke of a table privilege also revokes it on each column, so a column that left the allowlist loses its grant.
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM hephaestus_reader;
REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM hephaestus_reader;
GRANT USAGE ON SCHEMA public TO hephaestus_reader;

DO $$
DECLARE
    -- The one home of the allowlist. Left out on purpose: every JSON column (inputs, captures, outputs, reports,
    -- checks, details, staged payloads, authorization stamps, call failures), every message or error text, every
    -- name, description and note, every person and actor reference except who asked for a review, every URL and
    -- base URL, and every credential.
    allowed CONSTANT jsonb := $allowed$ {
        "agent_run": ["id", "workspace_id", "kind", "band", "concurrency_key", "state", "attempt", "lease_epoch",
            "leased_until", "available_at", "deadline", "stop_reason", "hold_reason", "start_within_seconds",
            "deferred_until", "created_at", "started_at", "ended_at"],
        "review_job": ["id", "review_id", "workspace_id", "run_id", "handed_off_run_id", "trace_id", "status",
            "processing_status", "cancellation_reason", "exit_code", "admission_attempt", "call_pool_id",
            "feedback_producer", "feedback_producer_reason", "submitted_at", "admitted_at", "started_at",
            "execution_started_at", "completed_at", "conversation_prepared_at", "practice_page_prepared_at",
            "scan_call_until"],
        "review_job_script_run": ["job_id", "attempt", "practice_id", "workspace_id", "practice_version_id", "status",
            "script_kind", "stop_reason", "finished_at", "duration_ms"],
        "review": ["id", "workspace_id", "item_id", "kind", "version_kind", "item_version", "base_version", "origin",
            "event_id", "batch_id", "setup_id", "lineage_setup_id", "requested_by_id", "request_key", "audience",
            "audience_team_id", "status", "stop_reason", "cancel_requested", "feedback_producer", "rollout_revision",
            "ordered_at", "created_at", "admitted_at", "completed_at", "sealed_at", "public_review_at"],
        "review_practice": ["review_id", "practice_id", "workspace_id", "practice_version_id", "status", "reason",
            "items_listed", "listing_complete", "sealed_feedback_mode"],
        "review_item": ["review_id", "practice_id", "item_id", "workspace_id", "item_version", "state", "reason",
            "result_id", "job_id", "attempted_at", "staged_attempt"],
        "review_batch": ["id", "workspace_id", "kind", "origin", "schedule_id", "status", "pause_reason", "from_at",
            "to_at", "estimated_items", "submitted_count", "skipped_count", "failed_count", "created_at", "started_at",
            "finished_at", "updated_at"],
        "review_schedule": ["id", "workspace_id", "kind", "cadence", "lookback_days", "enabled", "next_run_at",
            "last_run_at"],
        "review_setup": ["id", "workspace_id", "item_kind", "audience", "cadence", "enabled", "created_at",
            "removed_at"],
        "review_setup_practice": ["setup_id", "practice_id", "workspace_id"],
        "practice": ["id", "workspace_id", "slug", "kind", "group_id", "state", "current_version_id", "feedback_mode",
            "catalog_slug", "edited_in", "created_at", "updated_at"],
        "practice_version": ["id", "workspace_id", "practice_id", "number", "review_digest", "tried", "source_commit",
            "identity_key", "comparability_class", "created_at"],
        "item_event": ["id", "workspace_id", "item_id", "name", "item_version", "found_by", "requested_by_id", "state",
            "reason", "occurred_at", "decided_at", "last_attempted_at", "retry_at"],
        "item": ["id", "workspace_id", "kind", "parent_id", "source_id", "created_at", "removed_at"],
        "issue": ["id", "issue_type", "repository_id", "state", "is_draft", "is_merged", "head_ref_oid", "closed_at",
            "merged_at", "deleted_at", "last_sync_at"],
        "workspace": ["id", "kind", "status", "practices_enabled", "practice_review_event_enabled",
            "practice_review_request_enabled", "practice_deliver_to_merged", "practice_cooldown_minutes",
            "practice_delivery_status", "practice_rollout_revision", "practice_config_version"],
        "workspace_model_assignment": ["id", "workspace_id", "purpose", "enabled", "timeout_seconds",
            "instance_model_id", "workspace_model_id", "data_handling_tier", "created_at", "updated_at"],
        "workspace_llm_connection": ["id", "workspace_id", "slug", "api_protocol", "auth_mode", "connection_platform",
            "enabled", "created_at", "updated_at"],
        "workspace_llm_model": ["id", "workspace_id", "connection_id", "slug", "upstream_model_id", "call_pool_id",
            "context_window", "max_output_tokens", "discovered_context_window", "discovered_max_output_tokens",
            "reasoning_effort", "forced_tool_choice", "operated_by", "brand", "enabled", "created_at", "updated_at"],
        "llm_connection": ["id", "slug", "api_protocol", "auth_mode", "connection_platform", "enabled", "created_at",
            "updated_at"],
        "llm_model": ["id", "connection_id", "slug", "upstream_model_id", "call_pool_id", "visibility",
            "context_window", "max_output_tokens", "discovered_context_window", "discovered_max_output_tokens",
            "reasoning_effort", "forced_tool_choice", "operated_by", "brand", "enabled", "created_at", "updated_at"],
        "llm_call_pool": ["id", "slug", "display_name", "dedicated", "max_concurrent_calls", "requests_per_minute",
            "tokens_per_minute", "tokens_per_call", "input_tokens_per_minute", "output_tokens_per_minute",
            "learned_limit", "limit_credit", "throttled_at", "no_call_before", "baseline_first_token_ms",
            "window_first_token_ms", "window_samples", "created_at", "updated_at"],
        "llm_call_permit": ["id", "pool_id", "workspace_id", "source_id", "attempt", "band", "state", "worker_id",
            "session_rank", "lapsed", "requests", "tokens", "input_tokens", "output_tokens", "acquired_at",
            "granted_at", "renewed_at", "closed_at"]
    } $allowed$;
    reader CONSTANT oid := 'hephaestus_reader'::regrole;
    allowed_table record;
    widened text;
BEGIN
    FOR allowed_table IN SELECT key, value FROM jsonb_each(allowed) LOOP
        EXECUTE format('GRANT SELECT (%s) ON TABLE public.%I TO hephaestus_reader',
                       (SELECT string_agg(quote_ident(name), ', ') FROM jsonb_array_elements_text(allowed_table.value) AS name),
                       allowed_table.key);
    END LOOP;

    -- What the role can reach through PUBLIC, a membership or an earlier grant counts too. A trigger function cannot
    -- be called directly.
    SELECT string_agg(privilege, ', ' ORDER BY privilege) INTO widened
    FROM (
        SELECT format('SELECT on %s.%I', c.oid::regclass, a.attname) AS privilege
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped
        WHERE c.relkind IN ('r', 'p', 'v', 'm', 'f')
          AND n.nspname NOT IN ('pg_catalog', 'information_schema')
          AND has_schema_privilege(reader, n.oid, 'USAGE')
          AND has_column_privilege(reader, c.oid, a.attnum, 'SELECT')
          AND NOT (n.nspname = 'public' AND coalesce((allowed -> c.relname::text) ? a.attname::text, false))
        UNION ALL
        SELECT format('a write on %s', c.oid::regclass)
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE c.relkind IN ('r', 'p', 'v', 'm', 'f')
          AND n.nspname NOT IN ('pg_catalog', 'information_schema')
          AND has_schema_privilege(reader, n.oid, 'USAGE')
          AND (has_table_privilege(reader, c.oid, 'INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER')
               OR has_any_column_privilege(reader, c.oid, 'INSERT, UPDATE, REFERENCES'))
        UNION ALL
        SELECT format('the sequence %s', c.oid::regclass)
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE c.relkind = 'S'
          AND n.nspname NOT IN ('pg_catalog', 'information_schema')
          AND has_schema_privilege(reader, n.oid, 'USAGE')
          AND has_sequence_privilege(reader, c.oid, 'USAGE, SELECT, UPDATE')
        UNION ALL
        SELECT format('EXECUTE on %s, which runs as its owner', p.oid::regprocedure)
        FROM pg_proc p
        JOIN pg_namespace n ON n.oid = p.pronamespace
        WHERE p.prosecdef
          AND p.prorettype NOT IN ('trigger'::regtype, 'event_trigger'::regtype)
          AND n.nspname NOT IN ('pg_catalog', 'information_schema')
          AND has_schema_privilege(reader, n.oid, 'USAGE')
          AND has_function_privilege(reader, p.oid, 'EXECUTE')
        UNION ALL
        SELECT format('CREATE in the schema %I', n.nspname)
        FROM pg_namespace n
        WHERE has_schema_privilege(reader, n.oid, 'CREATE')
        UNION ALL
        SELECT 'CREATE or TEMPORARY on the database'
        WHERE has_database_privilege(reader, current_database(), 'CREATE, TEMPORARY')
        UNION ALL
        SELECT format('membership of %s', m.roleid::regrole)
        FROM pg_auth_members m
        WHERE m.member = reader
    ) AS widening;
    IF widened IS NOT NULL THEN
        RAISE EXCEPTION 'hephaestus_reader would reach more than its allowlist: %', widened
            USING HINT = 'Revoke each of these from PUBLIC or from hephaestus_reader, and run again.';
    END IF;
END
$$;

COMMIT;
