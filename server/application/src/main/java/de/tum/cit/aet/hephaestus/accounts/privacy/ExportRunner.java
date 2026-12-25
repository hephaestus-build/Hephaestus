package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Current;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.ExportRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Frozen;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Assembles a whole file in the transaction that admits the download or publishes the saved export. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ExportRunner {
    static final List<Owner> ORDER = List.of(
            Owner.MENTOR,
            Owner.REVIEWS,
            Owner.PRACTICES,
            Owner.WORK,
            Owner.DELIVERY,
            Owner.AI,
            Owner.CONNECTIONS,
            Owner.WORKSPACES,
            Owner.INSTANCE,
            Owner.ACCOUNTS);

    // File order is independent of the order in which the modules read the data.
    private static final List<String> PORTABLE = List.of(
            "account",
            "identities",
            "workspaceMemberships",
            "featureFlags",
            "preferences",
            "authEvents",
            "aiChoice",
            "notificationPreferences",
            "passkeys",
            "conversationMessages",
            "teamMessages",
            "feedbackReceived",
            "feedbackResponses",
            "personalGoal",
            "personalGoalWorkspace",
            "slackPersonalContext",
            "capturedWork",
            "privateReviewObservations",
            "mentoringPlanMilestones");

    private final List<DataOwner> owners;
    private final PersonDataRegistry registry;
    private final ObjectMapper mapper;
    private final Clock clock;

    public JsonNode render(ExportRequest request, @Nullable Instant deliveredAt) {
        var names = registry.stores().stream().map(PersonDataContributor::store).toList();
        var modules = new EnumMap<Owner, DataOwner>(Owner.class);
        Set<String> stores = new HashSet<>();
        for (var module : owners) {
            if (modules.put(module.owner(), module) != null) throw new IllegalStateException("Duplicate data owner");
            for (var store : module.stores()) {
                if (!stores.add(store)) throw new IllegalStateException("Duplicate owner of " + store);
            }
        }
        if (!modules.keySet().equals(Set.copyOf(ORDER)) || !stores.equals(Set.copyOf(names)))
            throw new IllegalStateException("Incomplete data owner inventory");
        if (request instanceof Frozen frozen
                && !stores.containsAll(frozen.selections().keySet()))
            throw new IllegalStateException("Unknown store in the data request");

        var file = mapper.createObjectNode();
        file.put("schemaVersion", request instanceof Current ? "2.7" : "1.0");
        file.put("generatedAt", clock.instant().toString());
        var body = file;
        if (request instanceof Frozen frozen) {
            if (deliveredAt != null) file.put("deliveredAt", deliveredAt.toString());
            file.set("scope", mapper.valueToTree(frozen.scope()));
            body = file.putObject("stores");
        }

        Map<String, JsonNode> answers = new HashMap<>();
        for (var id : ORDER) {
            var module = modules.get(id);
            var part = request instanceof Frozen frozen ? select(frozen, module.stores()) : request;
            for (var section : module.export(part)) {
                if (part instanceof Frozen && !module.stores().contains(section.name()))
                    throw new IllegalStateException("Unexpected store from " + id);
                if (answers.put(section.name(), section.value()) != null)
                    throw new IllegalStateException("Duplicate export section " + section.name());
            }
        }
        var order = request instanceof Current ? PORTABLE : names;
        if (!answers.keySet().equals(Set.copyOf(order))) throw new IllegalStateException("Incomplete export");
        for (var name : order) {
            var value = answers.get(name);
            if (!value.isNull()) body.set(name, value);
        }
        return file;
    }

    private static Frozen select(Frozen frozen, Set<String> stores) {
        Map<String, PersonDataSelection> selections = new HashMap<>();
        for (var name : stores) {
            // A preview from an earlier release contains no keys for a newly added store.
            selections.put(name, frozen.selections().getOrDefault(name, new PersonDataSelection(List.of())));
        }
        return new Frozen(frozen.scope(), selections);
    }
}
