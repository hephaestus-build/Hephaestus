package de.tum.cit.aet.hephaestus.ai.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.StillMatchingJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.ai.contract.PersonalConversations;
import de.tum.cit.aet.hephaestus.ai.contract.PersonalReviews;
import de.tum.cit.aet.hephaestus.ai.contract.ReportDrafts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"llm_usage_event", "instance_llm_settings"})
public class AgentPersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PersonalReviews reviews;
    private final PersonalConversations conversations;
    private final ReportDrafts reports;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new LedgerStore(
                        "llm_usage_event",
                        "llm_usage_event",
                        // Only the payer's call-id path reaches a personal call. Drafts supply their own
                        // keys, including sources with no call yet. The calls of the person's sessions are selected by
                        // their account.
                        """
                        t.source_type <> 'PERSONAL_CONVERSATION' AND (
                            t.review_id = ANY(:reviews)
                            OR (t.source_type='PRODUCT_FEEDBACK_DRAFT' AND t.workspace_id IS NULL
                                AND t.source_id = ANY(:drafts)))
                        """,
                        "id,workspace_id,job_type,source_type,source_id,source_attempt,review_id,lease_epoch,action_id,settle_after,call_state,model_kind,practice_id,review_step_id,payer_account_id,session_account_id,model,input_tokens,output_tokens,cache_read_tokens,cache_write_tokens,reasoning_tokens,search_units,total_calls,unreported_calls,cost_usd,pricing_state,funding_source,applied_price_id,applied_workspace_model_id,applied_per_1m_input_usd,applied_per_1m_output_usd,applied_per_1m_cache_read_usd,applied_per_1m_cache_write_usd,started_at,ended_at,occurred_at,usage_provenance",
                        "source_id,workspace_id",
                        "review_id=NULL, review_step_id=NULL, payer_account_id=NULL, session_account_id=NULL"),
                // Another admin can change the settings while the erasure runs, and then they name that admin.
                new StillMatchingJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "instance_llm_settings",
                        "instance_llm_settings",
                        "t.updated_by_account_id=:account",
                        "id,allowed_egress_hosts,allow_workspace_connections,updated_at,updated_by_account_id",
                        "id",
                        "updated_by_account_id=NULL",
                        true));
    }

    /**
     * The ledger rows of the person's reviews, turns, report drafts and personal conversations, selected by their
     * source: a review's run or a turn, each with its own workspace, or a draft or a personal attempt with none. The person's turns are
     * selected also before they have a row, because a call of a turn that runs may open after the preview. A personal
     * call opens only under the person-data write fence, so an erasure that holds it sees every one. The erasure
     * detaches every row of each selected source from it: all of them take one new source id together and lose their
     * review and payer, so the calls of one attempt still count as one run and the purse that paid keeps their cost.
     * Each row keeps its tokens, cost and date.
     */
    private final class LedgerStore extends JdbcPersonDataStore {
        /** The key of a selected personal call: the row's id, because its source names the person's attempt. */
        private static final String PERSONAL_CALL = "personal_call_id";
        /**
         * The key of the calls of the person's sessions in one workspace. It holds the account and no call, so the erasure
         * also reaches a call that opened after the selection.
         */
        private static final String SESSION_ACCOUNT = "session_account_id";
        /**
         * The open calls that settle at their bound with the detach. The call of a review's run may not stay open
         * without its review, and its run finds it no more. A turn's call ends on its own.
         */
        private static final String SETTLES =
                "e.call_state='OPEN'" + " AND (e.source_type='PRODUCT_FEEDBACK_DRAFT' OR e.job_type='RUNTIME_REVIEW')";

        private static final String SESSION_CALLS = " FROM llm_usage_event t"
                + " JOIN jsonb_to_recordset(CAST(:keys AS jsonb)) AS s(session_account_id bigint, workspace_id bigint)"
                + " ON s.session_account_id = t.session_account_id AND s.workspace_id = t.workspace_id";

        private final String predicate;
        /**
         * The exported fields of a call. A source can be another developer's review that copied the person's data, so
         * no call names its payer.
         */
        private final String call;

        LedgerStore(String store, String table, String predicate, String columns, String keys, String redaction) {
            super(jdbc, mapper, store, table, predicate, columns, keys, redaction);
            this.predicate = predicate;
            this.call = Arrays.stream(columns.split(","))
                    .filter(column ->
                            !Set.of("payer_account_id", SESSION_ACCOUNT).contains(column))
                    .map(column -> "'" + column + "',t." + column)
                    .collect(Collectors.joining(",", "jsonb_build_object(", ")"));
        }

        @Override
        public PersonDataSelection select(PersonScope scope) {
            Long account = scope.accountId();
            var drafts = account == null ? Set.<UUID>of() : reports.draftIds(account);
            var reviewIds = new HashSet<>(reviews.reviewIds(
                    scope.accountId(), scope.scmArtifactIds(), scope.conversationIds(), scope.outlineDocumentIds()));
            if (account != null) reviewIds.addAll(conversations.reviewIds(account));
            var parameters = new HashMap<String, Object>();
            parameters.put("reviews", new SqlArrayValue("uuid", reviewIds.toArray()));
            parameters.put("drafts", new SqlArrayValue("uuid", drafts.toArray()));
            var sources = new PersonDataSelection(jdbc.query(
                    "SELECT s.source_id::text, s.workspace_id::text FROM ("
                            + "SELECT t.source_id, t.workspace_id FROM llm_usage_event t WHERE " + predicate
                            + " UNION SELECT unnest(:drafts), NULL::bigint) s ORDER BY 1, 2",
                    parameters,
                    (rs, row) -> {
                        String source = Objects.requireNonNull(rs.getString("source_id"));
                        String workspace = rs.getString("workspace_id");
                        return new PersonDataSelection.RowKey(
                                workspace == null
                                        ? Map.of("source_id", source)
                                        : Map.of("source_id", source, "workspace_id", workspace));
                    }));
            if (account == null) return sources;
            // A personal call is selected on its own, by its id: its source is the attempt, which only this row names.
            // The source-keyed export and erasure skip personal rows, so a report that shares an attempt's
            // UUID never reaches another payer's call.
            List<PersonDataSelection.RowKey> rows = new ArrayList<>(sources.rows());
            rows.addAll(jdbc.query(
                    "SELECT t.id::text FROM llm_usage_event t WHERE t.source_type = 'PERSONAL_CONVERSATION'"
                            + " AND t.payer_account_id = :account ORDER BY t.id",
                    Map.of("account", account),
                    (rs, row) -> new PersonDataSelection.RowKey(
                            Map.of(PERSONAL_CALL, Objects.requireNonNull(rs.getString(1))))));
            rows.addAll(jdbc.query(
                    "SELECT DISTINCT t.workspace_id FROM llm_usage_event t WHERE t.session_account_id = :account"
                            + " ORDER BY t.workspace_id",
                    Map.of("account", account),
                    (rs, row) -> new PersonDataSelection.RowKey(
                            Map.of(SESSION_ACCOUNT, account.toString(), "workspace_id", rs.getString(1)))));
            return new PersonDataSelection(rows);
        }

        /**
         * One entry for each selected source, with the rows of its calls, also when it has none yet, and one entry for
         * each personal call with its month, model, cost and state only: no id links it to the attempt. The calls of the
         * person's sessions have one entry for each workspace.
         */
        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            List<JsonNode> exported = new ArrayList<>(exportSources(selection));
            List<UUID> calls = personalCalls(selection);
            if (!calls.isEmpty()) {
                exported.addAll(jdbc.query(
                        """
                        SELECT jsonb_build_object('month', to_char(t.occurred_at AT TIME ZONE 'UTC', 'YYYY-MM'),
                            'model', t.model, 'cost_usd', t.cost_usd, 'cost_bound_usd', t.cost_bound_usd,
                            'call_state', t.call_state, 'pricing_state', t.pricing_state)::text
                        FROM llm_usage_event t
                        WHERE t.id = ANY(:calls) AND t.source_type = 'PERSONAL_CONVERSATION'
                        ORDER BY t.occurred_at, t.id
                        """,
                        Map.of("calls", new SqlArrayValue("uuid", calls.toArray())),
                        (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1)))));
            }
            var sessions = sessionKeys(selection);
            if (!sessions.isEmpty()) {
                exported.addAll(jdbc.query(
                        "SELECT jsonb_build_object('workspace_id', t.workspace_id, 'session_calls', jsonb_agg(" + call
                                + " || jsonb_build_object('session', t.runtime_attempt->>'role') ORDER BY t.started_at, t.id))::text"
                                + SESSION_CALLS + " GROUP BY t.workspace_id ORDER BY t.workspace_id",
                        Map.of("keys", mapper.writeValueAsString(sessions)),
                        (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1)))));
            }
            return exported;
        }

        private List<JsonNode> exportSources(PersonDataSelection selection) {
            if (sourceKeys(selection).isEmpty()) return List.of();
            return jdbc.query(
                    "SELECT jsonb_build_object('source_id', s.source_id, 'workspace_id', s.workspace_id, 'calls',"
                            + " COALESCE((SELECT jsonb_agg(" + call
                            + " ORDER BY t.started_at, t.id) FROM llm_usage_event t"
                            + " WHERE t.workspace_id IS NOT DISTINCT FROM s.workspace_id AND t.source_id = s.source_id"
                            + " AND t.source_type <> 'PERSONAL_CONVERSATION'), '[]'::jsonb))::text"
                            + " FROM jsonb_to_recordset(CAST(:keys AS jsonb)) AS s(source_id uuid, workspace_id bigint)"
                            + " ORDER BY s.source_id",
                    Map.of("keys", keys(selection)),
                    (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))));
        }

        private List<PersonDataSelection.RowKey> sourceKeys(PersonDataSelection selection) {
            return selection.rows().stream()
                    .filter(row -> row.columns().containsKey("source_id"))
                    .toList();
        }

        private static List<Map<String, String>> sessionKeys(PersonDataSelection selection) {
            return selection.rows().stream()
                    .map(PersonDataSelection.RowKey::columns)
                    .filter(columns -> columns.containsKey(SESSION_ACCOUNT))
                    .toList();
        }

        private static List<UUID> personalCalls(PersonDataSelection selection) {
            return selection.rows().stream()
                    .map(row -> row.columns().get(PERSONAL_CALL))
                    .filter(Objects::nonNull)
                    .map(UUID::fromString)
                    .toList();
        }

        private String keys(PersonDataSelection selection) {
            return mapper.writeValueAsString(sourceKeys(selection).stream()
                    .map(PersonDataSelection.RowKey::columns)
                    .toList());
        }

        /**
         * The unit is the selected source or personal call, so the receipt counts what the preview counted. A personal
         * call loses its payer and its source, and an open one settles at its bound, so the purse keeps counting it. A
         * call of a session loses its person, what started its turn and its source: the source is a digest that names the
         * session to a reader who knows the account. Its attempts keep one new source together.
         */
        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            if (selection.rows().isEmpty()) return 0;
            List<UUID> calls = personalCalls(selection);
            if (!sourceKeys(selection).isEmpty()) {
                // A draft settlement takes the installation budget. Recovery can hold a personal call while it
                // waits for that budget to settle a probe. Take the personal call locks before settling any draft.
                if (!calls.isEmpty()) {
                    jdbc.queryForObject("""
                            SELECT count(*) FROM (
                                SELECT id FROM llm_usage_event WHERE id = ANY(:calls)
                                    AND source_type = 'PERSONAL_CONVERSATION' ORDER BY id FOR UPDATE
                            ) held
                            """, Map.of("calls", new SqlArrayValue("uuid", calls.toArray())), Long.class);
                }
                jdbc.update("""
                        WITH detached AS (
                            SELECT s.workspace_id, s.source_id, gen_random_uuid() AS detached
                            FROM jsonb_to_recordset(CAST(:keys AS jsonb)) AS s(source_id uuid, workspace_id bigint))
                        UPDATE llm_usage_event e SET source_id = d.detached, review_id = NULL, review_step_id = NULL,
                            call_state = CASE WHEN %1$s
                                              THEN 'SETTLED' ELSE e.call_state END,
                            measurement_verification = CASE WHEN %1$s
                                                            THEN 'UNVERIFIABLE' ELSE e.measurement_verification END,
                            pricing_state = CASE WHEN %1$s
                                                 THEN 'UNPRICED' ELSE e.pricing_state END,
                            cost_usd = CASE WHEN %1$s
                                            THEN NULL ELSE e.cost_usd END,
                            unreported_calls = CASE WHEN %1$s
                                                    THEN 1 ELSE e.unreported_calls END
                        FROM detached d
                        WHERE e.workspace_id IS NOT DISTINCT FROM d.workspace_id AND e.source_id = d.source_id
                            AND e.source_type <> 'PERSONAL_CONVERSATION'
                        """.formatted(SETTLES), Map.of("keys", keys(selection)));
            }
            if (!calls.isEmpty()) {
                jdbc.update("""
                        UPDATE llm_usage_event e SET source_id = NULL, payer_account_id = NULL,
                            call_state = CASE WHEN e.call_state='OPEN' THEN 'SETTLED' ELSE e.call_state END,
                            measurement_verification = CASE WHEN e.call_state='OPEN'
                                                            THEN 'UNVERIFIABLE' ELSE e.measurement_verification END,
                            pricing_state = CASE WHEN e.call_state='OPEN' THEN 'UNPRICED' ELSE e.pricing_state END,
                            cost_usd = CASE WHEN e.call_state='OPEN' THEN NULL ELSE e.cost_usd END,
                            unreported_calls = CASE WHEN e.call_state='OPEN' THEN 1 ELSE e.unreported_calls END
                        WHERE e.id = ANY(:calls) AND e.source_type = 'PERSONAL_CONVERSATION'
                        """, Map.of("calls", new SqlArrayValue("uuid", calls.toArray())));
            }
            var sessions = sessionKeys(selection);
            if (!sessions.isEmpty()) {
                jdbc.update("""
                        WITH held AS MATERIALIZED (
                            SELECT t.id, t.workspace_id, t.source_id%s ORDER BY t.id FOR UPDATE OF t
                        ), detached AS MATERIALIZED (
                            SELECT workspace_id, source_id, gen_random_uuid() AS detached FROM held GROUP BY 1, 2)
                        UPDATE llm_usage_event e SET source_id = d.detached, session_account_id = NULL,
                            runtime_attempt = e.runtime_attempt - 'cause',
                            call_state = CASE WHEN e.call_state='OPEN' THEN 'SETTLED' ELSE e.call_state END,
                            measurement_verification = CASE WHEN e.call_state='OPEN'
                                                            THEN 'UNVERIFIABLE' ELSE e.measurement_verification END,
                            pricing_state = CASE WHEN e.call_state='OPEN' THEN 'UNPRICED' ELSE e.pricing_state END,
                            cost_usd = CASE WHEN e.call_state='OPEN' THEN NULL ELSE e.cost_usd END,
                            unreported_calls = CASE WHEN e.call_state='OPEN' THEN 1 ELSE e.unreported_calls END
                        FROM held h JOIN detached d USING (workspace_id, source_id)
                        WHERE e.id = h.id
                        """.formatted(SESSION_CALLS), Map.of("keys", mapper.writeValueAsString(sessions)));
            }
            return selection.rows().size();
        }
    }
}
