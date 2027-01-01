package de.tum.cit.aet.hephaestus.context.evidence.pin.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.context.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.pin.ArtifactRecords;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TellsReaders;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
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
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Sessions can outlive their read traces. Record when a person's work first became available in each workspace
 * before erasure removes that evidence. The runtime can then withdraw affected answers, also on a retry.
 */
@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores(SessionLooksPersonDataCatalog.STORE)
public class SessionLooksPersonDataCatalog implements PersonDataCatalog.WorkStores {
    static final String STORE = "session_look";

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
        var other = records.firstWork(
                workspace,
                scope.accountId(),
                scope.userIds(),
                itemIds,
                scope.identities().stream().map(SourceDependencies::writer).toArray(String[]::new));
        return Stream.concat(other.stream(), scm.firstStored(workspace, scope).stream())
                .min(Comparator.naturalOrder());
    }
}
