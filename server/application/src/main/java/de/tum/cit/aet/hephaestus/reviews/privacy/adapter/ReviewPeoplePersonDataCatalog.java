package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.ReviewStores;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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
@ErasesColumns({
    "review_target.person_account_id",
    "evidence.writer_keys",
    "evidence.writer_account_ids",
    "reviews.check_person.provider_user_id",
    "reviews.evidence_person.provider_user_id"
})
public class ReviewPeoplePersonDataCatalog implements ReviewStores {
    /** The account of the person, or an identity of the person from a time without an account. */
    private static final String PERSON = """
            t.account_id=:account OR t.provider_user_id IN (
                SELECT u.id FROM public.provider_user_view u
                JOIN jsonb_to_recordset(CAST(:identities AS jsonb)) AS i("serverId" bigint, subject text, "teamId" text)
                  ON i."serverId"=u.server_id AND i.subject=u.provider_user_key
                    AND coalesce(i."teamId",'')=u.provider_team_id)
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final OwnerScope owners;
    private final Workspaces workspaces;
    private final PlatformTransactionManager transactions;
    private final ItemIndexService items;
    private final CriterionChecks answers;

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
    public List<PersonDataCatalog.Store> contributors() {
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
                quotes(),
                checks(),
                words(),
                new WorkspaceStore(
                        "dispute_created_actor",
                        "reviews.dispute",
                        "t.created_by_id=:account",
                        "id,workspace_id,check_id,finding_version_id,about,reason,created_at",
                        "id,workspace_id",
                        "reason=NULL,created_by_id=NULL"),
                new WorkspaceStore(
                        "dispute_decided_actor",
                        "reviews.dispute",
                        "t.decided_by_id=:account",
                        "id,workspace_id,check_id,finding_version_id,decision,decision_reason,decided_at",
                        "id,workspace_id",
                        "decision_reason='[erased]',decided_by_id=NULL"),
                new WorkspaceStore(
                        "evaluator_output_actor",
                        "reviews.evaluator_output",
                        "t.account_id=:account",
                        "workspace_id,check_id,position,status,option_key,value,total",
                        "workspace_id,check_id,position",
                        "account_id=NULL"),
                boards());
    }

    /**
     * Each answer and each Finding about a board that the person asked for. They name nobody, and they can quote the
     * board. The same rule deletes them when the version of the board ends.
     */
    private PersonDataCatalog.Store boards() {
        return new WorkspaceStore(
                "board_answer",
                "reviews.review_coverage",
                """
                EXISTS (SELECT FROM public.review r WHERE r.id=t.review_id AND r.workspace_id=t.workspace_id
                    AND r.version_kind='SUBMITTED_VERSION' AND r.requested_by_id=:account)
                """,
                "workspace_id,review_id,criterion_id,item_id,item_version",
                "workspace_id,review_id,criterion_id,item_id",
                "") {
            @Override
            long eraseHere(PersonDataSelection keys, PersonScope scope) {
                var rows = exportMatchingScope(keys, scope);
                rows.stream()
                        .map(row -> new AnsweredVersion(
                                row.path("workspace_id").asLong(),
                                row.path("item_id").asLong(),
                                UUID.fromString(row.path("review_id").asString()),
                                row.path("item_version").asString()))
                        .distinct()
                        .sorted(Comparator.comparingLong(AnsweredVersion::item))
                        .forEach(answered -> {
                            items.lock(answered.workspace(), answered.item());
                            answers.eraseVersion(
                                    answered.workspace(), answered.item(), answered.review(), answered.version());
                        });
                return rows.size();
            }
        };
    }

    private record AnsweredVersion(long workspace, long item, UUID review, String version) {}

    /** The answer stays as an answer about the work. Only the person it names goes. */
    private PersonDataCatalog.Store checks() {
        return new WorkspaceStore(
                "check_person", "reviews.check_person", PERSON, "workspace_id,check_id", "workspace_id,check_id", "") {
            @Override
            List<JsonNode> exportHere(PersonDataSelection keys, PersonScope scope) {
                return querySelected("""
                        jsonb_build_object('workspace_id',c.workspace_id,'check_id',c.id,'item_id',c.item_id,
                            'part_type',c.part_type,'part_key',c.part_key,'question',v.question,'status',c.status,
                            'answer',o.label,'value',c.value,'total',c.total,'explanation',c.explanation,
                            'occurred_at',c.occurred_at,'ended_at',c.ended_at)
                        """, """
                        (SELECT DISTINCT workspace_id,check_id FROM reviews.check_person) t
                        JOIN reviews.review_check c ON c.id=t.check_id AND c.workspace_id=t.workspace_id
                        JOIN reviews.criterion_version v
                          ON v.id=c.criterion_version_id AND v.workspace_id=c.workspace_id
                        LEFT JOIN reviews.answer_option o ON o.criterion_version_id=c.criterion_version_id
                          AND o.key=c.option_key AND o.workspace_id=c.workspace_id
                        """, keys);
            }
        };
    }

    /** A quote goes with each person who wrote a part of it. Its place and its digest stay. */
    private PersonDataCatalog.Store words() {
        return new WorkspaceStore(
                "evidence_person",
                "reviews.evidence_person",
                PERSON,
                "workspace_id,evidence_id",
                "workspace_id,evidence_id",
                "") {
            @Override
            public List<String> dependentTables() {
                return List.of("reviews.evidence");
            }

            @Override
            List<JsonNode> exportHere(PersonDataSelection keys, PersonScope scope) {
                return querySelected("""
                        jsonb_build_object('workspace_id',e.workspace_id,'evidence_id',e.id,'item_id',e.item_id,
                            'part_type',e.part_type,'part_key',e.part_key,'quote',e.quote)
                        """, """
                        (SELECT DISTINCT workspace_id,evidence_id FROM reviews.evidence_person) t
                        JOIN reviews.evidence e ON e.id=t.evidence_id AND e.workspace_id=t.workspace_id
                        """, keys);
            }

            @Override
            protected String eraseStatement(String where) {
                return "WITH mine AS (SELECT t.workspace_id,t.evidence_id FROM reviews.evidence_person t WHERE " + where
                        + """
                    ),
                    quotes AS (UPDATE reviews.evidence e SET quote=NULL,quote_before=NULL,quote_after=NULL,note=NULL
                        FROM mine WHERE e.id=mine.evidence_id AND e.workspace_id=mine.workspace_id)
                    """ + super.eraseStatement(where);
            }
        };
    }

    /**
     * The text of a quote goes with each person who wrote a part of it, also in a check about somebody else. The row
     * and its digests stay. The person's key finds a quote from before they had an account, and after they unlinked it.
     */
    private PersonDataCatalog.Store quotes() {
        return new WorkspaceStore(
                "evidence_author",
                "evidence",
                "t.writer_account_ids @> ARRAY[:account] OR t.writer_keys && :writers",
                "id,workspace_id,check_id,item_id,revision,source,path,quote",
                "id,workspace_id",
                "quote=NULL,writer_keys=NULL,writer_account_ids=NULL") {
            private Map<String, Object> bindings(PersonScope scope) {
                var bindings = new HashMap<>(parameters(scope, mapper));
                bindings.put(
                        "writers",
                        new SqlArrayValue(
                                "text",
                                scope.identities().stream()
                                        .map(SourceDependencies::writer)
                                        .toArray()));
                return bindings;
            }

            @Override
            PersonDataSelection selectHere(PersonScope scope) {
                return selectUsing(bindings(scope));
            }

            @Override
            List<JsonNode> exportHere(PersonDataSelection keys, PersonScope scope) {
                return exportMatchingScope(keys, bindings(scope));
            }

            @Override
            long eraseHere(PersonDataSelection keys, PersonScope scope) {
                return eraseSelected(keys, scope);
            }
        };
    }

    private PersonDataCatalog.Store targets() {
        return new WorkspaceStore(
                "review_target",
                "review_target",
                "t.workspace_id=public.current_owner_workspace() AND t.person_account_id=:account",
                "workspace_id,id,review_id,run_id,practice_version_id,item_id,person_account_id,role,check_id,reason,closed_at",
                "workspace_id,review_id,run_id,id",
                "") {
            @Override
            public List<String> dependentTables() {
                return List.of("run_event");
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

    /** The rows of the person in tables that open for one workspace at a time. */
    private class WorkspaceStore extends JdbcPersonDataStore {
        WorkspaceStore(String store, String table, String predicate, String columns, String keys, String redaction) {
            super(jdbc, mapper, store, table, predicate, columns, keys, redaction);
        }

        private boolean authorized(PersonScope scope) {
            var account = scope.accountId();
            if (account == null) return !scope.identities().isEmpty();
            if (!account.equals(
                    jdbc.getJdbcOperations().queryForObject("SELECT public.current_owner_account()", Long.class)))
                throw new SecurityException();
            return true;
        }

        @Override
        public final PersonDataSelection select(PersonScope scope) {
            var rows = new ArrayList<PersonDataSelection.RowKey>();
            if (authorized(scope)) {
                // An absorbed account and a former member need not have a current membership.
                for (long ws : workspaces.allIds())
                    rows.addAll(inWorkspace(ws, () -> selectHere(scope).rows()));
            }
            return new PersonDataSelection(rows);
        }

        private static List<Long> workspaces(PersonDataSelection keys) {
            return keys.rows().stream()
                    .map(k -> Long.parseLong(Objects.requireNonNull(k.columns().get("workspace_id"))))
                    .distinct()
                    .sorted()
                    .toList();
        }

        PersonDataSelection selectHere(PersonScope scope) {
            return super.select(scope);
        }

        List<JsonNode> exportHere(PersonDataSelection keys, PersonScope scope) {
            return exportMatchingScope(keys, scope);
        }

        final long eraseSelected(PersonDataSelection keys, PersonScope scope) {
            return super.erase(keys, scope);
        }

        long eraseHere(PersonDataSelection keys, PersonScope scope) {
            return eraseSelectedStillMatching(keys, scope);
        }

        @Override
        public final List<JsonNode> export(PersonDataSelection keys, PersonScope scope) {
            var rows = new ArrayList<JsonNode>();
            if (authorized(scope)) {
                for (long ws : workspaces(keys)) rows.addAll(inWorkspace(ws, () -> exportHere(keys, scope)));
            }
            return rows;
        }

        @Override
        public final long erase(PersonDataSelection keys, PersonScope scope) {
            long count = 0;
            if (authorized(scope)) {
                for (long ws : workspaces(keys)) count += inWorkspace(ws, () -> eraseHere(keys, scope));
            }
            return count;
        }

        @Override
        public boolean reapplyOnRetry() {
            // A workspace transaction can commit before the outer account transaction records its receipt.
            return true;
        }
    }
}
