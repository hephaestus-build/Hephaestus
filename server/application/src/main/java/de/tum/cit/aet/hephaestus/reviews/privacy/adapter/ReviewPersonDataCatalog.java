package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.ReviewStores;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Who asked for a review, started or confirmed a batch of them, or set up a schedule. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewPersonDataCatalog implements ReviewStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ActorPlaces places;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(
                ActorStore.inWorkspaces(places, reviews()),
                ActorStore.inOrganizations(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "review_batch",
                                "review_batch",
                                "t.requested_by_account_id=:account OR t.confirmed_by_account_id=:account",
                                "id,workspace_id,kind,origin,status,requested_by_account_id,confirmed_by_account_id,created_at,started_at,finished_at",
                                "id,workspace_id",
                                "version=version+1,requested_by_account_id=CASE WHEN requested_by_account_id=:account"
                                        + " THEN NULL ELSE requested_by_account_id END,confirmed_by_account_id=CASE WHEN"
                                        + " confirmed_by_account_id=:account THEN NULL ELSE confirmed_by_account_id END")),
                ActorStore.inOrganizations(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "review_schedule",
                                "review_schedule",
                                "t.created_by_account_id=:account",
                                "id,workspace_id,kind,cadence,enabled,created_by_account_id,created_at,last_run_at,moment_id",
                                "id,workspace_id",
                                "created_by_account_id=NULL")));
    }

    private JdbcPersonDataStore reviews() {
        return new JdbcPersonDataStore(
                jdbc,
                mapper,
                "review",
                "review",
                // A session writes its question about the work of these people.
                "t.requested_by_id=:account OR (t.cause_source='SESSION' AND t.question IS NOT NULL"
                        + " AND EXISTS(SELECT 1 FROM review_person rp WHERE rp.workspace_id=t.workspace_id"
                        + " AND rp.review_id=t.id AND rp.account_id=:account))",
                "id,workspace_id,kind,origin,requested_by_id,question,created_at,ordered_at,completed_at",
                "id,workspace_id",
                "requested_by_id=NULL,saved_case_id=NULL,question=NULL,question_sources=NULL") {
            @Override
            public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                var rows = exportMatchingScope(selection, frozenScope);
                var account = frozenScope.accountId();
                if (account == null || rows.isEmpty()) return rows;
                // The requester keeps the outcome. A report can quote work they can no longer open.
                var results = querySelected("""
                        jsonb_build_object('id', t.id, 'requester', t.requested_by_id,
                            'outcome', CASE WHEN t.origin='TRIAL' THEN t.report #>> '{candidates,0,outcome}' END)
                        """, "review t", selection);
                var outcomes = new HashMap<String, String>();
                for (var result : results) {
                    if (result.path("requester").asLong(-1) != account.longValue()) continue;
                    var outcome = result.path("outcome").asString("");
                    if (Set.of("MET", "NOT_MET", "DOES_NOT_APPLY", "COULD_NOT_DETERMINE")
                            .contains(outcome)) outcomes.put(result.path("id").asString(), outcome);
                }
                for (var row : rows) {
                    var outcome = outcomes.get(row.path("id").asString());
                    if (outcome != null && row instanceof ObjectNode review) review.put("outcome", outcome);
                }
                return rows;
            }
        };
    }
}
