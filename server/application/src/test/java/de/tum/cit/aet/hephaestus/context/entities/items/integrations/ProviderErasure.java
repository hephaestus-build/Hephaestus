package de.tum.cit.aet.hephaestus.context.entities.items.integrations;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/** Select and erase via the same person boundary that an approved request uses. */
@NullMarked
public record ProviderErasure(OwnedStores stores, DataOwner.Frozen frozen) {
    public static ProviderErasure select(OwnedStores stores, long person) {
        var scope = new PersonScope(null, List.of(), List.of(person));
        var selected = new HashMap<String, PersonDataSelection>();
        for (String name : stores.stores().keySet()) {
            var rows = (DataOwner.Selected) stores.find(new DataOwner.Rows(name, scope));
            // Access listings use provider identities. This request names local users only.
            int expected = switch (name) {
                case "github.repository_access", "gitlab.project_access" -> 0;
                default -> 1;
            };
            assertThat(rows.selection().rows()).as(name).hasSize(expected);
            selected.put(name, rows.selection());
        }
        return new ProviderErasure(stores, new DataOwner.Frozen(scope, selected));
    }

    public long id(String store) {
        var key = Objects.requireNonNull(frozen.selections().get(store)).rows().getFirst();
        return Long.parseLong(Objects.requireNonNull(key.columns().get("id")));
    }

    public void erase(Map<String, String> words) {
        var expected = new HashMap<>(words);
        for (var section : stores.records(frozen)) {
            var selected = Objects.requireNonNull(frozen.selections().get(section.name()));
            assertThat(section.value().size())
                    .as(section.name())
                    .isEqualTo(selected.rows().size());
            var word = expected.remove(section.name());
            if (word != null)
                assertThat(section.value().toString()).as(section.name()).contains(word);
        }
        assertThat(expected).as("missing export sections").isEmpty();
        // Erasing a change first would also delete its checks, before their own erasure can count them.
        for (String name : frozen.selections().keySet().stream()
                .sorted(Comparator.comparingInt(TestDataOwner::position))
                .toList()) {
            var selected = Objects.requireNonNull(frozen.selections().get(name));
            if (selected.rows().isEmpty()) continue;
            var done = stores.erase(new DataOwner.EraseRows(name, selected, frozen.scope()));
            assertThat(done).as(name).isEqualTo(new DataOwner.Done(1));
        }
    }

    public void assertGone() {
        for (String name : stores.stores().keySet()) {
            var left = (DataOwner.Selected) stores.find(new DataOwner.Left(name, frozen.scope()));
            assertThat(left.selection().rows()).as(name).isEmpty();
        }
    }
}
