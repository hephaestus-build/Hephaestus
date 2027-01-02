package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Current;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Selected;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection.RowKey;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Assembles the person's whole file in the transaction that publishes the saved export. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ExportRunner {
    static final List<Owner> ORDER = List.of(
            Owner.MENTORING,
            Owner.PLANS,
            Owner.REVIEWS,
            Owner.LEARNING,
            Owner.WORK,
            Owner.DELIVERY,
            Owner.NOTIFICATIONS,
            Owner.AI,
            Owner.CONNECTIONS,
            Owner.WORKSPACES,
            Owner.EVALUATION,
            Owner.ACCOUNTS);

    // File order is independent of the order in which the modules read the data.
    private static final List<String> PORTABLE =
            Arrays.stream(PortableField.values()).map(PortableField::key).toList();

    /** The person reads this in the file (GDPR Art. 15(4)). */
    static final String LEFT_OUT = "We left out what other people wrote. If a record is about other people too, it can"
            + " hold only its IDs. We also left out records that we are deleting for another person. Feedback and"
            + " answers to you can still quote other people.";

    private final PersonDataRegistry registry;
    private final PersonDataScopeResolver scopes;
    private final Removals removals;
    private final ObjectMapper mapper;
    private final Clock clock;

    /** What the account gets: the named fields, and then every record that a store holds about the person. */
    public JsonNode render(long accountId) {
        return render(accountId, List.of());
    }

    /** The same file for these identities. Only an account has the named fields. */
    public JsonNode render(@Nullable Long accountId, List<PersonIdentity> identities) {
        var file = mapper.createObjectNode();
        file.put("schemaVersion", "4.0");
        file.put("generatedAt", clock.instant().toString());
        file.put("leftOut", LEFT_OUT);
        if (accountId != null) file.setAll(assemble(PORTABLE, module -> module.export(new Current(accountId))));
        file.set("stores", records(scopes.resolve(accountId, identities)));
        return file;
    }

    /**
     * The records of each store about the person, who can be without an account. The caller's transaction binds the
     * person. An open erasure holds the rows that it still deletes, also those that are about this person but repeat
     * another person's work, so they stay out.
     */
    public ObjectNode records(PersonScope person) {
        var held = removals.heldRows();
        var names =
                registry.stores().stream().map(PersonDataRegistry.Store::store).toList();
        return assemble(names, module -> {
            Map<String, PersonDataSelection> selections = new HashMap<>();
            module.stores().forEach((name, store) -> {
                var selected = store.select(person);
                var out = held.getOrDefault(name, Set.<RowKey>of());
                selections.put(
                        name,
                        out.isEmpty()
                                ? selected
                                : new PersonDataSelection(selected.rows().stream()
                                        .filter(row -> !out.contains(Removals.rowItself(row)))
                                        .toList()));
            });
            return module.export(new Selected(person, selections));
        });
    }

    private ObjectNode assemble(List<String> order, Function<DataOwner, List<Section>> read) {
        Map<String, JsonNode> answers = new HashMap<>();
        for (var id : ORDER) {
            for (var section : read.apply(registry.owner(id))) {
                if (answers.put(section.name(), section.value()) != null)
                    throw new IllegalStateException("Duplicate export section " + section.name());
            }
        }
        if (!answers.keySet().equals(Set.copyOf(order))) throw new IllegalStateException("Incomplete export");
        var body = mapper.createObjectNode();
        for (var name : order) {
            var value = Objects.requireNonNull(answers.get(name));
            if (!value.isNull()) body.set(name, value);
        }
        return body;
    }
}
