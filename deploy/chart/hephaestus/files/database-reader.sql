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
-- measure and the model connections that serve them. Functions of the schema diagnosis add narrow projections
-- of the runner's timings, a job's limits and model calls, a script run's calls, composition times, a composition basis's size, a
-- connection's host and the pause of sending in a workspace. It reads no free text, no feedback, no evidence and no credential, it writes nothing, and its
-- access ends on the given day. PostgreSQL logs each of its statements. Each statement is idempotent: a new run sets
-- a new verifier and a new last day, and grants the allowlist again.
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

-- Projections that a column grant cannot narrow include protected rows, JSON fields and URL parts. Each
-- function reads as hephaestus_owner, and returns only identifiers, numbers, booleans, times, closed codes that match
-- diagnosis.code, and a host. A view would do the same, but PostgreSQL would then refuse a migration that drops or
-- changes a column it reads; a function body records no such dependency, and fails only when it is called.
CREATE SCHEMA IF NOT EXISTS diagnosis AUTHORIZATION hephaestus_owner;
ALTER SCHEMA diagnosis OWNER TO hephaestus_owner;
REVOKE ALL ON SCHEMA diagnosis FROM PUBLIC;
GRANT USAGE ON SCHEMA diagnosis TO hephaestus_reader;

-- Each function names the schema of every table and function it uses, and searches pg_temp last: an object that a
-- caller creates cannot stand in for one. Only hephaestus_reader may execute the functions that read rows.
-- A JSON string that is a closed code, or NULL: free text never matches.
CREATE OR REPLACE FUNCTION diagnosis.code(value jsonb) RETURNS text
    LANGUAGE sql IMMUTABLE SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT value #>> '{}' WHERE jsonb_typeof(value) = 'string' AND value #>> '{}' ~ '^[A-Za-z0-9_.:-]{1,96}$'
$function$;

-- A JSON value of the given type, or NULL.
CREATE OR REPLACE FUNCTION diagnosis.typed(value jsonb, kind text) RETURNS jsonb
    LANGUAGE sql IMMUTABLE SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT value WHERE jsonb_typeof(value) = kind
$function$;

-- The number fields of a JSON object whose keys are closed codes, such as counts by kind.
CREATE OR REPLACE FUNCTION diagnosis.numbers(value jsonb) RETURNS jsonb
    LANGUAGE sql IMMUTABLE SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT jsonb_object_agg(field.key, field.value)
    FROM jsonb_each(CASE WHEN jsonb_typeof(value) = 'object' THEN value END) AS field
    WHERE jsonb_typeof(field.value) = 'number' AND field.key ~ '^[A-Za-z0-9_]{1,64}$'
$function$;

-- The runner's per-practice timings of each review job that ended since the given time (runnerDebug in the job's
-- output). The output also holds results and candidate text, and each turn holds refusal and tool error texts: only
-- these keys pass.
CREATE OR REPLACE FUNCTION diagnosis.review_job_runner_timing(since timestamptz DEFAULT now() - interval '1 day')
    RETURNS TABLE (job_id uuid, workspace_id bigint, review_id uuid, admission_attempt integer,
                   execution_started_at timestamptz, completed_at timestamptz, end_event text, end_reason text,
                   end_error text, turns jsonb)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT j.id, j.workspace_id, j.review_id, j.admission_attempt, j.execution_started_at, j.completed_at,
           diagnosis.code(j.output #> '{runnerDebug,end,event}'),
           diagnosis.code(j.output #> '{runnerDebug,end,reason}'),
           diagnosis.code(j.output #> '{runnerDebug,end,error}'),
           (SELECT jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
                       'practiceSlug', diagnosis.code(turn.value -> 'practiceSlug'),
                       'label', diagnosis.code(turn.value -> 'label'),
                       'phase', diagnosis.code(turn.value -> 'phase'),
                       'durationMs', diagnosis.typed(turn.value -> 'durationMs', 'number'),
                       'calls', diagnosis.typed(turn.value -> 'calls', 'number'),
                       'stored', diagnosis.typed(turn.value -> 'stored', 'number'),
                       'refused', diagnosis.typed(turn.value -> 'refused', 'number'),
                       'modelError', diagnosis.typed(turn.value -> 'modelError', 'boolean'),
                       'runtimeError', diagnosis.typed(turn.value -> 'runtimeError', 'boolean'),
                       'modelFailures', diagnosis.numbers(turn.value -> 'modelFailures'),
                       'modelCallTiming', diagnosis.numbers(turn.value -> 'modelCallTiming'),
                       'inputTokens', diagnosis.typed(turn.value -> 'inputTokens', 'number'),
                       'outputTokens', diagnosis.typed(turn.value -> 'outputTokens', 'number'),
                       'lastPromptTokens', diagnosis.typed(turn.value -> 'lastPromptTokens', 'number'),
                       'stoppedBy', diagnosis.code(turn.value -> 'stoppedBy'))) ORDER BY turn.ord)
            FROM jsonb_array_elements(diagnosis.typed(j.output #> '{runnerDebug,turns}', 'array'))
                     WITH ORDINALITY AS turn (value, ord))
    FROM public.review_job j
    WHERE j.completed_at >= since
$function$;

-- The session width and time limit that each review job submitted since the given time ran with (config_snapshot).
CREATE OR REPLACE FUNCTION diagnosis.review_job_limits(since timestamptz DEFAULT now() - interval '1 day')
    RETURNS TABLE (job_id uuid, workspace_id bigint, review_id uuid, submitted_at timestamptz,
                   review_session_limit numeric, timeout_seconds numeric)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT j.id, j.workspace_id, j.review_id, j.submitted_at,
           (diagnosis.typed(j.config_snapshot -> 'reviewSessionLimit', 'number') #>> '{}')::numeric,
           (diagnosis.typed(j.config_snapshot -> 'timeoutSeconds', 'number') #>> '{}')::numeric
    FROM public.review_job j
    WHERE j.submitted_at >= since
$function$;

-- The calls of each practice script run that finished since the given time (calls): the host's calls by kind and the
-- runner's review-session counts. The runner writes this object, so only numbers under closed keys pass.
CREATE OR REPLACE FUNCTION diagnosis.review_job_script_run_calls(since timestamptz DEFAULT now() - interval '1 day')
    RETURNS TABLE (job_id uuid, attempt integer, workspace_id bigint, practice_id bigint, finished_at timestamptz,
                   calls jsonb)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT r.job_id, r.attempt, r.workspace_id, r.practice_id, r.finished_at,
           jsonb_strip_nulls(coalesce(diagnosis.numbers(r.calls), '{}'::jsonb)
                             || jsonb_build_object('reviewSessions', diagnosis.numbers(r.calls -> 'reviewSessions')))
    FROM public.review_job_script_run r
    WHERE r.finished_at >= since
$function$;

-- The model calls of review jobs and their practice scripts that started since the given time (llm_usage_event). The
-- table also holds the calls of conversations, mentor attempts, product feedback drafts and probes, which a diagnosis
-- of reviews has no purpose for, so only these four source types pass. The model, the costs, the payer and the pricing
-- stay closed.
CREATE OR REPLACE FUNCTION diagnosis.review_job_llm_calls(since timestamptz DEFAULT now() - interval '1 day')
    RETURNS TABLE (call_id uuid, workspace_id bigint, job_id uuid, job_attempt integer, review_id uuid,
                   practice_id bigint, run_id uuid, lease_epoch integer, source_type text, job_type text,
                   call_state text,
                   failure_kind text, failure_status integer, input_tokens bigint, output_tokens bigint,
                   cache_read_tokens bigint, cache_write_tokens bigint, total_calls integer, started_at timestamptz,
                   occurred_at timestamptz, failed_at timestamptz)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT e.id, e.workspace_id, e.source_id, e.source_attempt, e.review_id, e.practice_id, e.run_id, e.lease_epoch,
           e.source_type::text, e.job_type::text, e.call_state::text, diagnosis.code(e.call_failure -> 'kind'),
           (diagnosis.typed(e.call_failure -> 'status', 'number') #>> '{}')::integer,
           e.input_tokens, e.output_tokens, e.cache_read_tokens, e.cache_write_tokens, e.total_calls, e.started_at,
           e.occurred_at, e.failed_at
    FROM public.llm_usage_event e
    WHERE e.source_type IN ('REVIEW_JOB', 'PRACTICE_SCRIPT_DECISION', 'PRACTICE_SCRIPT_EMBEDDING',
                            'PRACTICE_SCRIPT_RERANKING')
      AND e.started_at >= since
$function$;

-- Expose decisions and times only. The reader has no direct access to review_occasion.
CREATE OR REPLACE FUNCTION diagnosis.review_occasions()
    RETURNS TABLE (workspace_id bigint, event_id uuid, state varchar, reason varchar, decided_at timestamptz,
                   last_attempted_at timestamptz, retry_at timestamptz)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT q.workspace_id, q.event_id, q.state,
           CASE WHEN q.source_unavailable AND q.state IN ('RECORDED', 'WAITING')
                THEN 'SOURCE_UNAVAILABLE'::varchar ELSE q.reason END,
           q.decided_at, q.last_attempted_at, coalesce(q.wake_retry_at, q.retry_at)
    FROM public.review_occasion q WHERE q.event_id IS NOT NULL
$function$;

-- The review and job times used to be readable columns. The owner now reads them for the diagnostic role.
-- The reader has no grant on the protected table. A job with only a digest contributes no row.
CREATE OR REPLACE FUNCTION diagnosis.review_composition_times()
    RETURNS TABLE (workspace_id bigint, review_id uuid, job_id uuid, public_review_at timestamptz,
                   practice_page_prepared_at timestamptz, conversation_prepared_at timestamptz)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT c.workspace_id, c.review_id, c.job_id, c.public_review_at,
           c.practice_page_prepared_at, c.conversation_prepared_at
    FROM public.composition_record c
    WHERE c.public_review_at IS NOT NULL OR c.practice_page_prepared_at IS NOT NULL
       OR c.conversation_prepared_at IS NOT NULL
$function$;

-- The size of each composition basis, by class of file (review_composition_basis.payload). The payload holds the
-- captured work itself, so only sizes pass, never a path or a byte of content. A basis is sealed once its admission
-- digest is set; until then it is the root copy, with the full manifest. Cited file texts are kept under
-- context/staged/. Each call reads every payload in full: a session sets a longer statement_timeout first.
CREATE OR REPLACE FUNCTION diagnosis.review_composition_basis_sizes()
    RETURNS TABLE (job_id uuid, workspace_id bigint, admission_attempt integer, basis_version integer, sealed boolean,
                   expires_at timestamptz, payload_bytes integer, files bigint, manifest_bytes bigint,
                   index_bytes bigint, context_bytes bigint, cited_text_bytes bigint, practice_bytes bigint,
                   history_bytes bigint, checkout_bytes bigint, other_bytes bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT b.job_id, b.workspace_id, b.admission_attempt, b.basis_version, b.admission_digest IS NOT NULL,
           b.expires_at, pg_column_size(b.payload), count(f.key),
           coalesce(sum(length(f.value)) FILTER (WHERE f.key = 'INDEX.json'), 0),
           coalesce(sum(length(f.value)) FILTER (WHERE f.key LIKE 'INDEX.%' AND f.key <> 'INDEX.json'), 0),
           coalesce(sum(length(f.value)) FILTER (WHERE f.key LIKE 'context/%'
               AND f.key NOT LIKE 'context/staged/%'), 0),
           coalesce(sum(length(f.value)) FILTER (WHERE f.key LIKE 'context/staged/%'), 0),
           coalesce(sum(length(f.value)) FILTER (WHERE f.key LIKE 'inputs/practices/%'), 0),
           coalesce(sum(length(f.value)) FILTER (WHERE f.key LIKE 'inputs/history/%'), 0),
           coalesce(sum(length(f.value)) FILTER (WHERE f.key LIKE 'repos/%'), 0),
           coalesce(sum(length(f.value)) FILTER (WHERE NOT (f.key LIKE 'INDEX.%' OR f.key LIKE 'context/%'
               OR f.key LIKE 'inputs/practices/%' OR f.key LIKE 'inputs/history/%' OR f.key LIKE 'repos/%')), 0)
    FROM public.review_composition_basis b
    LEFT JOIN LATERAL jsonb_each_text(diagnosis.typed(b.payload -> 'files', 'object')) AS f ON true
    GROUP BY b.job_id
$function$;

-- The host of each model connection's base URL, which names who serves the model. The user information of a URL can
-- hold a credential, so the host starts after its last @, and a URL without a host gives NULL.
CREATE OR REPLACE FUNCTION diagnosis.model_connection_hosts()
    RETURNS TABLE (scope text, connection_id bigint, workspace_id bigint, host text)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT c.scope, c.id, c.workspace_id,
           lower(substring(c.base_url FROM '^[A-Za-z][A-Za-z0-9+.-]*://(?:[^/?#]*@)?([^/?#:@]+)(?=[:/?#]|$)'))
    FROM (SELECT 'instance' AS scope, id, NULL::bigint AS workspace_id, base_url FROM public.llm_connection
          UNION ALL
          SELECT 'workspace', id, workspace_id, base_url FROM public.workspace_llm_connection) AS c
$function$;

-- Whether each workspace sends feedback or has paused it. The row-level security of the table hides its rows from the reader.
CREATE OR REPLACE FUNCTION diagnosis.feedback_sending()
    RETURNS TABLE (workspace_id bigint, delivery_status text, pause_count bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT s.workspace_id, s.delivery_status::text, s.pause_count FROM public.feedback_settings AS s
$function$;

-- Only the version that the reader could see on the workspace before the move.
CREATE OR REPLACE FUNCTION diagnosis.review_settings()
    RETURNS TABLE (workspace_id bigint, version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $function$
    SELECT s.workspace_id, s.version FROM public.review_settings AS s
$function$;

ALTER FUNCTION diagnosis.review_settings() OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.code(jsonb) OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.typed(jsonb, text) OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.numbers(jsonb) OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.review_job_runner_timing(timestamptz) OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.review_job_limits(timestamptz) OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.review_job_script_run_calls(timestamptz) OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.review_job_llm_calls(timestamptz) OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.review_occasions() OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.review_composition_times() OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.review_composition_basis_sizes() OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.model_connection_hosts() OWNER TO hephaestus_owner;
ALTER FUNCTION diagnosis.feedback_sending() OWNER TO hephaestus_owner;
REVOKE ALL ON ALL FUNCTIONS IN SCHEMA diagnosis FROM PUBLIC, hephaestus_reader;
GRANT EXECUTE ON FUNCTION diagnosis.review_job_runner_timing(timestamptz), diagnosis.review_job_limits(timestamptz),
    diagnosis.review_job_script_run_calls(timestamptz), diagnosis.review_job_llm_calls(timestamptz),
    diagnosis.review_occasions(), diagnosis.review_composition_times(), diagnosis.review_composition_basis_sizes(),
    diagnosis.model_connection_hosts(), diagnosis.feedback_sending(), diagnosis.review_settings() TO hephaestus_reader;

DO $$
DECLARE
    -- The one home of the allowlist. Left out on purpose: every JSON column (inputs, captures, outputs, reports,
    -- checks, details, staged payloads, authorization stamps, call failures), every message or error text, every
    -- name, description and note, every model ID, cost and payer, every person and actor reference except who asked
    -- for a review, every URL and base URL, every credential, and every row of a person's private conversation.
    allowed CONSTANT jsonb := $allowed$ {
        "agent_run": ["id", "workspace_id", "kind", "band", "concurrency_key", "state", "attempt", "lease_epoch",
            "leased_until", "available_at", "deadline", "stop_reason", "hold_reason", "start_within_seconds",
            "deferred_until", "created_at", "started_at", "ended_at"],
        "review_job": ["id", "review_id", "workspace_id", "run_id", "attempt", "handed_off_run_id", "trace_id", "status",
            "processing_status", "cancellation_reason", "exit_code", "admission_attempt", "call_pool_id",
            "feedback_producer", "feedback_producer_reason", "submitted_at", "admitted_at", "started_at",
            "execution_started_at", "completed_at", "scan_call_until"],
        "review_job_script_run": ["job_id", "attempt", "practice_id", "workspace_id", "practice_version_id", "status",
            "script_kind", "stop_reason", "started_at", "finished_at", "duration_ms"],
        "review": ["id", "workspace_id", "item_id", "kind", "version_kind", "item_version", "base_version", "origin",
            "event_id", "batch_id", "setup_id", "lineage_setup_id", "requested_by_id", "request_key", "audience",
            "audience_team_id", "status", "stop_reason", "cancel_requested", "feedback_producer", "rollout_revision",
            "ordered_at", "created_at", "admitted_at", "completed_at", "sealed_at"],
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
            "catalog_slug", "created_at", "updated_at"],
        "result": ["id", "workspace_id", "practice_id", "outcome", "recorded_at"],
        "practice_version": ["id", "workspace_id", "practice_id", "number", "review_digest", "meaning_key", "tried",
            "source_commit", "identity_key", "comparability_class", "created_at"],
        "item_event": ["id", "workspace_id", "item_id", "name", "item_version", "found_by", "requested_by_id",
            "stop_reason", "occurred_at", "pin_due_at"],
        "item": ["id", "workspace_id", "kind", "parent_id", "source_id", "created_at", "removed_at"],
        "issue": ["id", "issue_type", "repository_id", "state", "is_draft", "is_merged", "head_ref_oid", "closed_at",
            "merged_at", "deleted_at", "last_sync_at"],
        "workspace": ["id", "kind", "status", "practices_enabled", "practice_review_event_enabled",
            "practice_review_request_enabled"],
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
        "llm_call_pool": ["id", "slug", "dedicated", "max_concurrent_calls", "requests_per_minute",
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
          -- has_sequence_privilege refuses any other relation, and a WHERE clause has no order of evaluation.
          AND CASE WHEN c.relkind = 'S' THEN has_sequence_privilege(reader, c.oid, 'USAGE, SELECT, UPDATE') END
        UNION ALL
        SELECT format('EXECUTE on %s, which runs as its owner', p.oid::regprocedure)
        FROM pg_proc p
        JOIN pg_namespace n ON n.oid = p.pronamespace
        WHERE p.prosecdef
          AND p.prorettype NOT IN ('trigger'::regtype, 'event_trigger'::regtype)
          AND p.oid NOT IN ('diagnosis.review_job_runner_timing(timestamptz)'::regprocedure,
                            'diagnosis.review_job_limits(timestamptz)'::regprocedure,
                            'diagnosis.review_job_script_run_calls(timestamptz)'::regprocedure,
                            'diagnosis.review_job_llm_calls(timestamptz)'::regprocedure,
                            'diagnosis.review_occasions()'::regprocedure,
                            'diagnosis.review_composition_times()'::regprocedure,
                            'diagnosis.review_composition_basis_sizes()'::regprocedure,
                            'diagnosis.model_connection_hosts()'::regprocedure,
                            'diagnosis.feedback_sending()'::regprocedure, 'diagnosis.review_settings()'::regprocedure)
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
