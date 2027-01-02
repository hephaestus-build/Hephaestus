package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkEvents;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.ReviewStores;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class ReviewOccasionPersonDataCatalog implements ReviewStores {
    private final WorkEvents work;
    private final OwnerScope owners;
    private final ActorPlaces places;
    private final PlatformTransactionManager transactions;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(new Store() {
            @Override
            public String store() {
                return "review_occasion";
            }

            @Override
            public PersonDataSelection select(PersonScope person) {
                return new PersonDataSelection(attributed(person).stream()
                        .map(key -> new PersonDataSelection.RowKey(Map.of(
                                "id",
                                key.id().toString(),
                                "workspace_id",
                                Long.toString(key.workspaceId()),
                                "actor",
                                Boolean.toString(key.actor()))))
                        .toList());
            }

            @Override
            public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                return decisions(selection);
            }

            @Override
            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                // Work counts both links when its stores erase the actor and requester.
                // Reviews stores neither identity, so its receipt counts zero.
                return 0;
            }
        });
    }

    private List<WorkEvents.Attribution> attributed(PersonScope person) {
        var keys = new ArrayList<WorkEvents.Attribution>();
        var accountId = Objects.requireNonNullElse(person.accountId(), -1L);
        var users = person.userIds().toArray(Long[]::new);
        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> places.inOwnWorkspaces(
                        workspace -> keys.addAll(work.attributedEvents(workspace, accountId, users))));
        return keys;
    }

    private List<JsonNode> decisions(PersonDataSelection selection) {
        var groups = selection.rows().stream()
                .map(PersonDataSelection.RowKey::columns)
                .collect(Collectors.groupingBy(
                        key -> Long.parseLong(key.get("workspace_id")), TreeMap::new, Collectors.toList()));
        // The export already has an account owner. A workspace read needs a separate transaction.
        var read = new TransactionTemplate(transactions);
        read.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        read.setReadOnly(true);
        var result = new ArrayList<JsonNode>();
        groups.forEach((workspace, keys) -> read.executeWithoutResult(ignored -> {
            owners.ofWorkspaceJob(workspace);
            result.addAll(jdbc.query(
                    """
                SELECT (jsonb_build_object('id',q.id,'state',q.state) ||
                    CASE WHEN k.actor THEN jsonb_build_object('reason',q.reason,'decided_at',q.decided_at,
                        'last_attempted_at',q.last_attempted_at,'retry_at',q.retry_at) ELSE '{}'::jsonb END)::text
                FROM review_occasion q JOIN jsonb_to_recordset(CAST(? AS jsonb)) k(id uuid, actor boolean) ON k.id=q.id
                WHERE q.workspace_id=? AND q.event_id IS NOT NULL ORDER BY q.id
                """,
                    (rs, index) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))),
                    mapper.writeValueAsString(keys),
                    workspace));
        }));
        return result;
    }
}
