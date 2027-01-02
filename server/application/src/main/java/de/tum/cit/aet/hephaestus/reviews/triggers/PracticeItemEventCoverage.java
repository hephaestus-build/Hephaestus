package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventCoverage;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.reviews.requests.DormantBinding;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class PracticeItemEventCoverage {

    private static final Logger log = LoggerFactory.getLogger(PracticeItemEventCoverage.class);

    private final ItemEventCoverage coverage;
    private final ItemDescriptorRegistry eventOptions;
    private final ReviewPracticeQueries practices;
    private final JsonMapper json;

    public PracticeItemEventCoverage(
            ItemEventCoverage coverage,
            ItemDescriptorRegistry eventOptions,
            ReviewPracticeQueries practices,
            JsonMapper json) {
        this.coverage = coverage;
        this.eventOptions = eventOptions;
        this.practices = practices;
        this.json = json;
    }

    void validateAuthoringVocabulary() {
        List<String> violations = new ArrayList<>();
        Set<ItemEventName> compiled = coverage.compiledCoverage();
        int offered = 0;
        for (ItemEventName event : offeredEvents()) {
            offered++;
            if (!compiled.contains(event) && raisedByAnIngestedEvent(event)) {
                violations.add(event
                        + " can be bound to but no integration declares it raises it — the option would never fire");
            }
        }
        if (!violations.isEmpty()) {
            throw new IllegalStateException("Practice event vocabulary is not covered by any integration:\n  - "
                    + String.join("\n  - ", violations));
        }
        log.info("Practice event vocabulary covered: {} event(s)", offered);
    }

    @Transactional(readOnly = true)
    public List<DormantBinding> dormantBindings(long workspaceId) {
        Set<ItemEventName> connected = coverage.connectedCoverage(workspaceId);
        List<DormantBinding> dormant = new ArrayList<>();
        for (PracticeFacts practice : practices.inUse(workspaceId)) {
            if (practice.stopped()) continue;
            Set<ItemEventName> bound = eventsOf(practice);
            if (bound.isEmpty() || bound.stream().anyMatch(event -> !raisedByAnIngestedEvent(event))) {
                continue;
            }
            if (bound.stream().anyMatch(connected::contains)) {
                continue;
            }
            Set<IntegrationKind> couldRaise = new LinkedHashSet<>();
            bound.forEach(event -> couldRaise.addAll(coverage.raisedBy(event)));
            dormant.add(new DormantBinding(practice.id(), bound, couldRaise));
        }
        return List.copyOf(dormant);
    }

    public Set<ItemEventName> eventsOf(PracticeFacts practice) {
        var selected = json.convertValue(practice.current().definition(), PracticeDefinition.class)
                .reviewOn()
                .events();
        Set<ItemEventName> events = new LinkedHashSet<>();
        for (var descriptor : practice.kind().descriptors(eventOptions.all())) {
            descriptor.events().stream()
                    .map(ItemEventDefinition::name)
                    .filter(name -> selected.contains(name.common()))
                    .forEach(events::add);
        }
        return events;
    }

    private Set<ItemEventName> offeredEvents() {
        Set<ItemEventName> offered = new LinkedHashSet<>();
        for (var descriptor : eventOptions.all()) {
            descriptor.events().stream()
                    .filter(e -> e.bindableForAuthoring())
                    .map(e -> e.name())
                    .forEach(offered::add);
        }
        return offered;
    }

    private boolean raisedByAnIngestedEvent(ItemEventName event) {
        return eventOptions.all().stream()
                .flatMap(d -> d.events().stream())
                .anyMatch(e -> e.name().equals(event) && e.trigger() == ItemEventDefinition.Trigger.PROVIDER);
    }
}
