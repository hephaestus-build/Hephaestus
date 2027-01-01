package de.tum.cit.aet.hephaestus.context.evidence.pin.adapter;

import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.context.evidence.ShownWork;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TellsReaders;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Gatherers;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Sessions can outlive their read traces. Record which items show a person's work, and since when, before erasure
 * removes that evidence. The runtime can then withdraw the answers that rest on a look at them, also on a retry.
 */
@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores(SessionLooksPersonDataCatalog.STORE)
public class SessionLooksPersonDataCatalog implements PersonDataCatalog.WorkStores {
    static final String STORE = "session_look";

    private final ShownWork shown;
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
            shown.of(scope)
                    .forEach((workspace, work) -> work.looked().stream()
                            .sorted()
                            .forEach(looked -> rows.add(new PersonDataSelection.RowKey(Map.of(
                                    "workspace_id",
                                    Long.toString(workspace),
                                    "since",
                                    work.since().toString(),
                                    "looked",
                                    looked)))));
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
                            .put("workspace_id", workspace(row))
                            .put("since", column(row, "since"))
                            .put("looked", column(row, "looked")))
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

        /**
         * The pages hold the names, so a session can hear of one again when the rows of the work are gone. A selection that
         * was made again can name a place twice, with a later time after the first steps.
         */
        private void announce(PersonDataSelection selection) {
            var first = new HashMap<Long, Instant>();
            var looked = new HashMap<Long, SortedSet<String>>();
            for (var row : selection.rows()) {
                first.merge(
                        workspace(row),
                        Instant.parse(column(row, "since")),
                        (one, other) -> one.isBefore(other) ? one : other);
                looked.computeIfAbsent(workspace(row), _ -> new TreeSet<>()).add(column(row, "looked"));
            }
            looked.forEach((workspace, names) -> names.stream()
                    .gather(Gatherers.windowFixed(PersonWorkErased.PAGE))
                    .forEach(page -> events.publishEvent(new PersonWorkErased(
                            UUID.randomUUID(),
                            workspace,
                            Objects.requireNonNull(first.get(workspace)),
                            Set.copyOf(page)))));
        }
    }

    private static long workspace(PersonDataSelection.RowKey row) {
        return Long.parseLong(column(row, "workspace_id"));
    }

    private static String column(PersonDataSelection.RowKey row, String name) {
        return Objects.requireNonNull(row.columns().get(name));
    }
}
