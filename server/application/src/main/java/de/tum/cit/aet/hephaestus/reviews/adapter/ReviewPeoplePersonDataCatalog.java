package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.context.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The reviews that are about a person, with the person's role in the reviewed work, and what checks quote from the
 * person. An erasure deletes the rows about the person, and the text of the quotes.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
@PersonDataStores(
        value = {"review_person", "review_target", "evidence_author"},
        dependents = @PersonDataStores.Dependent(table = "run_event", store = "review_target"))
@ErasesColumns({"review_target.person_account_id", "evidence.writer_keys", "evidence.writer_account_ids"})
public class ReviewPeoplePersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final OwnerScope owners;
    private final Workspaces workspaces;
    private final PlatformTransactionManager transactions;

    private <T> T inWorkspace(long workspace, Supplier<T> work) {
        if (workspace <= 0) throw new SecurityException();
        var tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return Objects.requireNonNull(tx.execute(ignored -> {
            owners.ofWorkspaceJob(workspace);
            return work.get();
        }));
    }

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "review_person",
                        "review_person",
                        "t.account_id=:account",
                        "workspace_id,review_id,account_id,role",
                        "workspace_id,review_id,account_id,role",
                        ""),
                targets(),
                quotes());
    }

    /**
     * The text of a quote goes with each person who wrote a part of it, also in a check about somebody else. The row
     * and its digests stay. The person's key finds a quote from before they had an account, and after they unlinked it.
     */
    private PersonDataContributor quotes() {
        return new JdbcPersonDataStore(
                jdbc,
                mapper,
                "evidence_author",
                "evidence",
                "t.writer_account_ids @> ARRAY[:account] OR t.writer_keys && :writers",
                "id,workspace_id,check_id,item_id,revision,source,path,quote",
                "id,workspace_id",
                "quote=NULL,writer_keys=NULL,writer_account_ids=NULL") {
            @Override
            public PersonDataSelection select(PersonScope scope) {
                var bindings = new HashMap<>(parameters(scope, mapper));
                bindings.put(
                        "writers",
                        new SqlArrayValue(
                                "text",
                                scope.identities().stream()
                                        .map(SourceDependencies::writer)
                                        .toArray()));
                return selectUsing(bindings);
            }
        };
    }

    private PersonDataContributor targets() {
        return new JdbcPersonDataStore(
                jdbc,
                mapper,
                "review_target",
                "review_target",
                "t.workspace_id=public.current_owner_workspace() AND t.person_account_id=:account",
                "workspace_id,id,review_id,run_id,practice_version_id,item_id,person_account_id,role,check_id,reason,closed_at",
                "workspace_id,review_id,run_id,id",
                "") {
            private boolean authorized(PersonScope scope) {
                if (scope.accountId() == null) return false;
                if (!scope.accountId()
                        .equals(jdbc.getJdbcOperations()
                                .queryForObject("SELECT public.current_owner_account()", Long.class)))
                    throw new SecurityException();
                return true;
            }

            @Override
            public PersonDataSelection select(PersonScope scope) {
                var rows = new ArrayList<PersonDataSelection.RowKey>();
                if (authorized(scope)) {
                    // An absorbed account and a former member need not have a current membership.
                    for (long ws : workspaces.allIds())
                        rows.addAll(inWorkspace(ws, () -> super.select(scope).rows()));
                }
                return new PersonDataSelection(rows);
            }

            private List<Long> workspaces(PersonDataSelection keys) {
                return keys.rows().stream()
                        .map(k -> Long.parseLong(
                                Objects.requireNonNull(k.columns().get("workspace_id"))))
                        .distinct()
                        .sorted()
                        .toList();
            }

            @Override
            public List<JsonNode> export(PersonDataSelection keys, PersonScope scope) {
                var rows = new ArrayList<JsonNode>();
                if (authorized(scope)) {
                    for (long ws : workspaces(keys))
                        rows.addAll(inWorkspace(ws, () -> exportMatchingScope(keys, scope)));
                }
                return rows;
            }

            @Override
            public long erase(PersonDataSelection keys, PersonScope scope) {
                long count = 0;
                if (authorized(scope)) {
                    for (long ws : workspaces(keys))
                        count += inWorkspace(ws, () -> eraseSelectedStillMatching(keys, scope));
                }
                return count;
            }

            @Override
            public boolean reapplyOnRetry() {
                // A workspace transaction can commit before the outer account transaction records its receipt.
                return true;
            }

            @Override
            protected String eraseStatement(String where) {
                // A journal can contain the words of several people. Keep each peer's own check and status.
                return "WITH selected AS (SELECT workspace_id,run_id,id FROM review_target t WHERE " + where + """
                     ),
                    events AS (DELETE FROM run_event e USING selected d
                        WHERE e.workspace_id=d.workspace_id AND e.run_id=d.run_id),
                    copies AS (UPDATE review_target t SET closure=NULL,closure_digest=NULL
                        FROM selected d WHERE t.workspace_id=d.workspace_id AND t.run_id=d.run_id
                        AND NOT EXISTS (SELECT FROM selected x WHERE x.id=t.id AND x.workspace_id=t.workspace_id))
                    DELETE FROM review_target t USING selected d WHERE t.workspace_id=d.workspace_id AND t.id=d.id AND t.person_account_id=:account
                    """;
            }
        };
    }
}
