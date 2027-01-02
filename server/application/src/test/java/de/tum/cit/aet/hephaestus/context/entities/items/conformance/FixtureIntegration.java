package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Declared;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Help;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class FixtureIntegration {
    static final IntegrationKind KIND = new IntegrationKind("WIDGETS", IntegrationFamily.DOCUMENTATION, "Widgets");

    static final ItemKind WIDGET = new ItemKind("fixture.widget");

    private FixtureIntegration() {}

    static ItemDescriptor descriptor() {
        return new ItemDescriptor() {
            @Override
            public ItemKind kind() {
                return WIDGET;
            }

            @Override
            public Set<CopyCapability> copyCapabilities() {
                return Set.of(CopyCapability.SUMMARY);
            }

            @Override
            public ItemEvidence evidence() {
                return ItemEvidence.record("fixture/widget.schema.json", new SourceKind("fixture.widget.parts"));
            }

            @Override
            public boolean reviewable() {
                return true;
            }

            @Override
            public ReviewCapabilities reviewCapabilities() {
                return new ReviewCapabilities(
                        List.of(new ReviewLimitation(
                                "FIXTURE_OBSERVES_NOTHING", "A fixture widget has no real work behind it.")),
                        List.of(),
                        Set.of(),
                        Set.of());
            }
        };
    }

    static IntegrationManifest manifest() {
        return new IntegrationManifest() {
            @Override
            public IntegrationKind kind() {
                return KIND;
            }

            @Override
            public ReviewContribution reviewContribution() {
                return new ReviewContribution(Set.of(WIDGET), Map.of(WIDGET, Set.of(CopyCapability.SUMMARY)));
            }

            @Override
            public Map<String, Kind> kinds() {
                return Map.of(
                        WIDGET.value(),
                        new Kind(
                                "widget",
                                new Words("widget", "widgets"),
                                new Help("Read the sections.", "Find by name."),
                                Map.of(PartType.TEXT, Declared.text("The sections.")),
                                Map.of()));
            }

            @Override
            public List<ItemKind> listed() {
                return List.of(WIDGET);
            }
        };
    }

    static EventHandler handler(EventTypeKey key) {
        return new EventHandler() {
            @Override
            public String tool() {
                return key.kind().path();
            }

            @Override
            public String eventName() {
                return key.eventType();
            }

            @Override
            public Answer handle(Event delivery, EventSteps attempt) {
                return new Answer.Done();
            }
        };
    }
}
