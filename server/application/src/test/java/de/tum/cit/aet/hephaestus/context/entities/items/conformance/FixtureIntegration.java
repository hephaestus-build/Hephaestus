package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersionScheme;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OccasionKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkType;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class FixtureIntegration {
    static final IntegrationKind KIND = new IntegrationKind("WIDGETS", IntegrationFamily.DOCUMENTATION, "Widgets");

    static final ItemKind WIDGET = new ItemKind("fixture.widget");

    static final ItemEventName WIDGET_ASSEMBLED = new ItemEventName("fixture.widget.assembled");
    static final ItemEventName WIDGET_SHIPPED = new ItemEventName("fixture.widget.shipped");

    static final EventTypeKey ASSEMBLY_EVENT = new EventTypeKey(KIND, "fixture.assembly");
    static final EventTypeKey SHIPMENT_EVENT = new EventTypeKey(KIND, "fixture.shipment");

    private FixtureIntegration() {}

    static PracticeReadSource need() {
        return new PracticeReadSource(new SourceKind("fixture.widget.parts"), ReadNeed.REQUIRED);
    }

    // Different event version schemes exercise the ledger's distinction between content changes and terminal events.
    static ItemDescriptor descriptor() {
        return descriptor(true, Set.of(AboutRole.AUTHOR), Set.of(CopyCapability.SUMMARY));
    }

    static ItemDescriptor descriptor(boolean reviewable, Set<AboutRole> roles, Set<CopyCapability> lanes) {
        return descriptor(
                List.of(
                        new ItemEventDefinition(
                                WIDGET_ASSEMBLED,
                                "Widget assembled",
                                ItemEventDefinition.Trigger.PROVIDER,
                                ItemVersionScheme.CONTENT_DIGEST,
                                false,
                                true,
                                OccasionKind.CONTINUING,
                                ItemEventDefinition.Signal.VERSION,
                                true),
                        new ItemEventDefinition(
                                WIDGET_SHIPPED,
                                "Widget shipped",
                                ItemEventDefinition.Trigger.PROVIDER,
                                ItemVersionScheme.TERMINAL_STATE,
                                false,
                                true,
                                OccasionKind.IMMEDIATE,
                                ItemEventDefinition.Signal.OTHER,
                                true)),
                reviewable,
                roles,
                lanes);
    }

    static ItemDescriptor descriptor(
            List<ItemEventDefinition> events, boolean reviewable, Set<AboutRole> roles, Set<CopyCapability> lanes) {
        return new ItemDescriptor() {
            @Override
            public ItemKind kind() {
                return WIDGET;
            }

            @Override
            public WorkWords words() {
                return new WorkWords("Widget", new Words("widget", "widgets"), new Words("section", "sections"));
            }

            @Override
            public List<ItemEventDefinition> events() {
                return events;
            }

            @Override
            public Set<AboutRole> roles() {
                return roles;
            }

            @Override
            public Set<CopyCapability> copyCapabilities() {
                return lanes;
            }

            @Override
            public ItemEvidence evidence() {
                return ItemEvidence.record("fixture/widget.schema.json", new SourceKind("fixture.widget.parts"));
            }

            @Override
            public boolean reviewable() {
                return reviewable;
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
        return manifest(
                KIND,
                new IntegrationManifest.ReviewContribution(
                        Set.of(WIDGET),
                        Set.of(WIDGET_ASSEMBLED, WIDGET_SHIPPED),
                        Map.of(WIDGET, Set.of(CopyCapability.SUMMARY))));
    }

    static IntegrationManifest manifest(
            IntegrationKind integrationKind, IntegrationManifest.ReviewContribution contribution) {
        return new IntegrationManifest() {
            @Override
            public IntegrationKind kind() {
                return integrationKind;
            }

            @Override
            public ReviewContribution reviewContribution() {
                return contribution;
            }

            @Override
            public List<WorkType> workTypes() {
                return List.of(new WorkType("widget", WIDGET));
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

    static ItemDescriptorRegistry itemCatalog() {
        return new ItemDescriptorRegistry(List.of(descriptor()));
    }
}
