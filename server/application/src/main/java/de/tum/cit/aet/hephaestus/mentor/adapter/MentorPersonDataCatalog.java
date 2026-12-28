package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemoval;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorErasureRemovals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * The mentor's intake, control and effect rows of a person (ADR 0158): references and metadata, never message text. The
 * rows answer to the owner that the person-data job binds. A list holds every
 * column but a row's account and board, an attempt's lease token and its readers' native IDs, and an effect's route
 * fingerprint. An ordering row keeps its account. An effect's route names the person who asked, or the notice's
 * person, so its export names no one else: the schema holds its linked account to the row's account, and the writer
 * routes to that person.
 * A board's sealed review, its request, the request's attempt and what that attempt read name no person, so they stay
 * with the review and the board.
 *
 * <p>The stores are live: a row admitted between the preview and the erasure goes too. Each erasure step locks the
 * account's sources, requests, events, effects and messages, each by id, in the order of every mentor eraser
 * (transactions.mdx § 6). An attempt's basis edges go
 * before its basis and the basis before the attempt. Effects, events and attempts go before their requests, and
 * requests before their sources. Before the steps, the effects store writes a retract for each of the person's Slack
 * posts; its step deletes each post's effect together with its retract, in one statement.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({
    "mentor_effect",
    "mentor_event",
    "mentor_attempt_basis_edge",
    "mentor_attempt_basis",
    "mentor_attempt",
    "mentor_request",
    "reply_coverage",
    "mentor_source",
    "mentor_owner"
})
// Each store deletes the rows by their account, under the binding.
// A request's native actor is its own asker, and an effect's route names that asker and their linked account.
@ErasesColumns({
    "mentor_effect.account_id",
    "mentor_effect.route_linked_account_id",
    "mentor_effect.route_native_asker_id",
    "mentor_effect.scope_native_actor_id",
    "mentor_event.account_id",
    "mentor_attempt_basis_edge.account_id",
    "mentor_attempt_basis.account_id",
    "mentor_attempt.account_id",
    "mentor_request.account_id",
    "mentor_request.scope_native_actor_id",
    "mentor_source.account_id",
    "mentor_owner.account_id"
})
public class MentorPersonDataCatalog implements PersonDataCatalog.MentorStores {
    private static final List<String> LOCK_ORDER =
            List.of("mentor_source", "mentor_request", "mentor_event", "mentor_effect", "mentor_message");
    private static final String PERSONAL = "t.owner_kind = 'PERSONAL' AND t.account_id = :account";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final MentorErasureRemovals removals;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                // The route fingerprint adds no information to the route columns that the list holds.
                new MentorStore(
                        "mentor_effect",
                        PERSONAL,
                        "id,owner_kind,workspace_id,request_id,request_version,effect_key,kind,"
                                + "audience_transport,audience_connection_id,audience_container_id,audience_thread_root,"
                                + "transport,route_team_id,route_channel_id,route_outbound_parent,route_source_ts,"
                                + "route_connection_id,route_linked_account_id,route_native_asker_id,"
                                + "scope_account_generation,scope_reader_epoch,scope_consent_epoch,scope_authority,"
                                + "scope_workspace_id,scope_workspace_generation,scope_binding_id,"
                                + "scope_binding_generation,scope_native_actor_id,basis_id,deadline,action_id,"
                                + "delivery_generation,outcome,outcome_provider_ref,outcome_reason,settled_at,created_at,"
                                + "retracts_effect_id,retract_reason",
                        "id",
                        389),
                new MentorStore(
                        "mentor_event",
                        PERSONAL,
                        "id,owner_kind,workspace_id,kind,binding_id,native_event_id,"
                                + "source_id,request_id,review_id,disposition,reason,occurred_at,received_at,"
                                + "source_ref,job_id,admission_digest,work_place_id",
                        "id",
                        390),
                new MentorStore(
                        "mentor_attempt_basis_edge",
                        PERSONAL,
                        "attempt_id,ordinal,owner_kind,workspace_id,kind,ref_id,ref_revision,ref_at",
                        "attempt_id,ordinal",
                        391),
                new MentorStore(
                        "mentor_attempt_basis",
                        PERSONAL,
                        "attempt_id,owner_kind,workspace_id,oldest_edge_at,recorded_at",
                        "attempt_id",
                        392),
                new MentorStore(
                        "mentor_attempt",
                        PERSONAL,
                        "id,owner_kind,workspace_id,request_id,request_version,work_class,"
                                + "state,end_reason,claims,due_at,deadline,created_at,ended_at,route_payer,"
                                + "route_model_id,lease_epoch,leased_until,basis_id,route_workspace_id,"
                                + "route_connection_id,observed_epoch,observed_at,observed_reader_epoch,route_tier,"
                                + "route_price_id,route_context_window_tokens,route_max_output_tokens,work_place_id,"
                                + "route_model_catalog,run_id",
                        "id",
                        393),
                new MentorStore(
                        "mentor_request",
                        PERSONAL,
                        "id,owner_kind,workspace_id,kind,source_id,event_id,review_id,"
                                + "version,state,audience_transport,audience_container_id,audience_thread_root,"
                                + "scope_authority,scope_native_actor_id,opened_at,deadline,admitted_revision,"
                                + "delivery_fence,end_reason,settled_at,work_outcome,advice_outcome,"
                                + "contact_outcome,post_outcome,work_refusal,audience_connection_id,"
                                + "scope_account_generation,scope_reader_epoch,scope_consent_epoch,"
                                + "scope_workspace_id,scope_workspace_generation,scope_binding_id,"
                                + "scope_binding_generation,admitted_source_ref,delivery_generation,work_place_id",
                        "id",
                        394),
                new MentorStore(
                        "mentor_source",
                        PERSONAL,
                        "id,owner_kind,workspace_id,binding_id,container_id,"
                                + "native_message_id,producer,revision,state",
                        "id",
                        395),
                // Request erasure cascades to coverage. This store also exports its source and delivery
                // references.
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "reply_coverage",
                        "reply_coverage",
                        "t.account_id = :account",
                        "workspace_id,source_key,request_id,delivery_key",
                        "workspace_id,source_key",
                        "",
                        397),
                // A person's ordering row. A board's is mentor_board_owner, which names no person.
                new MentorStore("mentor_owner", "t.account_id = :account", "account_id,created_at", "account_id", 396));
    }

    /** One table: the person's rows under the binding. */
    private final class MentorStore extends LiveJdbcPersonDataStore implements ExternalRemovals {
        MentorStore(String table, String predicate, String columns, String keys, int order) {
            super(jdbc, mapper, table, table, predicate, columns, keys, "", order);
        }

        /**
         * Before any store step, the mentor asks Slack to remove the person's posts: phase 1 writes a retract for each
         * one, in its own transactions. The effects store then erases each original together with its retract.
         */
        @Override
        public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
            throw new IllegalStateException("A mentor store prepares through prepareRemovals, which records each"
                    + " removal with its retract");
        }

        @Override
        public void prepareRemovals(
                PersonDataSelection selection, PersonScope frozenScope, Consumer<List<ExternalRemoval>> record) {
            Long account = frozenScope.accountId();
            if (account != null && store().equals("mentor_effect")) removals.retractPersonal(account, record);
        }

        /**
         * The person's own Slack posts that phase 1 asked Slack to remove: the erasure waits at this step while one is
         * pending, and lists each one whose removal ended without removing it.
         */
        @Override
        public List<ExternalRemoval> externalRemovals(PersonDataSelection selection, PersonScope frozenScope) {
            Long account = frozenScope.accountId();
            return account != null && store().equals("mentor_effect") ? removals.personal(account) : List.of();
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            Long account = frozenScope.accountId();
            if (account != null) {
                for (String table : LOCK_ORDER) {
                    jdbc.queryForList(
                            "SELECT id FROM " + table + " WHERE account_id = :account ORDER BY id FOR UPDATE",
                            Map.of("account", account),
                            UUID.class);
                }
            }
            return super.erase(selection, frozenScope);
        }
    }
}
