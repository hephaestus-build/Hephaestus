package de.tum.cit.aet.hephaestus.work.evidence.pin.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.TellsReaders;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.pin.ArtifactRecords;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The workspaces where the sessions of other people can repeat this person's work. A session keeps its words in the
 * runtime, and it does not record whose work it looked at. So the store holds no rows: its selection names each
 * workspace with the time of the first work there that is the person's or names them. Its step tells the sessions to
 * end what they wrote after a look since then. The selection keeps that time, because the other steps erase what shows
 * it.
 */
@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores(SessionLooksPersonDataCatalog.STORE)
public class SessionLooksPersonDataCatalog implements PersonDataCatalog.WorkStores {
    static final String STORE = "session_look";

    /** What {@link RecordedScmWork} does not know. No look at a document was before Hephaestus stored it. */
    private static final String FIRST_WORK = """
            SELECT min(first) FROM (
                SELECT min(i.created_at) AS first FROM item i
                WHERE i.workspace_id=:workspace AND i.kind='outline.document' AND i.id=ANY(:documents)
                UNION ALL SELECT min(e.occurred_at) FROM item_event e
                WHERE e.workspace_id=:workspace AND e.actor_user_id=ANY(:users)
                UNION ALL SELECT min(v.captured_at) FROM captured_version v
                WHERE v.workspace_id=:workspace AND v.account_id=:account
                UNION ALL SELECT min(a.created_at) FROM artifact a
                WHERE a.workspace_id=:workspace AND EXISTS (SELECT 1 FROM artifact_dependency d
                    WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id
                      AND (d.account_id=:account OR d.source_key=ANY(:writers)))
            ) work
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ArtifactRecords records;
    private final Workspaces spaces;
    private final RecordedScmWork scm;
    private final SourceItems.DocumentImports documents;
    private final ApplicationEventPublisher events;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new Looks());
    }

    private final class Looks implements PersonDataCatalog.Store, TellsReaders {
        @Override
        public String store() {
            return STORE;
        }

        /** New work of the person does not invalidate a preview, and each pass tells the sessions again. */
        @Override
        public boolean selectionMustStayUnchanged() {
            return false;
        }

        @Override
        public PersonDataSelection select(PersonScope scope) {
            var rows = new ArrayList<PersonDataSelection.RowKey>();
            var itemIds = documents.itemIds(scope.outlineDocumentIds());
            for (long workspace : spaces.allIds())
                records.inWorkspace(workspace, () -> firstWork(workspace, scope, itemIds))
                        .ifPresent(since -> rows.add(new PersonDataSelection.RowKey(
                                Map.of("workspace_id", Long.toString(workspace), "since", since.toString()))));
            return new PersonDataSelection(rows);
        }

        /** The work has stores of its own that say what is left. */
        @Override
        public PersonDataSelection left(PersonScope scope) {
            return new PersonDataSelection(List.of());
        }

        /** The words are in the conversations of other people, so the export has only what the selection names. */
        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            return selection.rows().stream()
                    .<JsonNode>map(row -> JsonNodeFactory.instance
                            .objectNode()
                            .put(
                                    "workspace_id",
                                    Long.parseLong(
                                            Objects.requireNonNull(row.columns().get("workspace_id"))))
                            .put("since", row.columns().get("since")))
                    .toList();
        }

        @Override
        public void admitErasure(PersonDataSelection selection, PersonScope frozenScope) {
            announce(selection);
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            announce(selection);
            return 0;
        }

        /** A selection that was made again can name a workspace twice, with a later time after the first steps. */
        private void announce(PersonDataSelection selection) {
            var first = new HashMap<Long, Instant>();
            for (var row : selection.rows())
                first.merge(
                        Long.valueOf(Objects.requireNonNull(row.columns().get("workspace_id"))),
                        Instant.parse(Objects.requireNonNull(row.columns().get("since"))),
                        (one, other) -> one.isBefore(other) ? one : other);
            first.forEach((workspace, since) ->
                    events.publishEvent(new PersonWorkErased(UUID.randomUUID(), workspace, since)));
        }
    }

    private Optional<Instant> firstWork(long workspace, PersonScope scope, List<Long> itemIds) {
        var other = Optional.ofNullable(jdbc.queryForObject(
                        FIRST_WORK,
                        new MapSqlParameterSource()
                                .addValue("workspace", workspace)
                                .addValue("account", scope.accountId(), Types.BIGINT)
                                .addValue("users", bigints(scope.userIds()))
                                .addValue("documents", bigints(itemIds))
                                .addValue(
                                        "writers",
                                        new SqlArrayValue(
                                                "text",
                                                scope.identities().stream()
                                                        .map(SourceDependencies::writer)
                                                        .toArray())),
                        OffsetDateTime.class))
                .map(OffsetDateTime::toInstant);
        return Stream.concat(other.stream(), scm.firstStored(workspace, scope).stream())
                .min(Comparator.naturalOrder());
    }

    private static SqlArrayValue bigints(List<Long> ids) {
        return new SqlArrayValue("bigint", ids.toArray());
    }
}
