package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** What holds for the manifest of each tool. {@code RegisteredRolesIntegrationTest} asks for one subclass for each. */
abstract class IntegrationManifestContractTest extends BaseUnitTest {

    /** The manifest under test, constructed as production constructs it. */
    protected abstract IntegrationManifest manifest();

    /** Descriptors for every kind the manifest observes. Empty when it contributes nothing. */
    protected abstract List<ItemDescriptor> descriptors();

    @Test
    void shouldRaiseOnlyTheProviderEventsOfTheKindsThatItObserves() {
        var contribution = manifest().reviewContribution();
        assertThat(descriptors()).extracting(ItemDescriptor::kind).containsAll(contribution.observes());

        assertThat(descriptors().stream()
                        .filter(descriptor -> contribution.observes().contains(descriptor.kind()))
                        .flatMap(descriptor -> descriptor.events().stream())
                        .filter(event -> event.trigger() == ItemEventDefinition.Trigger.PROVIDER)
                        .map(ItemEventDefinition::name))
                .containsAll(contribution.raises());
    }

    @Test
    void shouldDeliverOnlyTheCopiesThatAnObservedKindTakes() {
        var contribution = manifest().reviewContribution();
        assertThat(contribution.observes()).containsAll(contribution.delivers().keySet());

        contribution
                .delivers()
                .forEach((kind, copies) -> assertThat(descriptors().stream()
                                .filter(descriptor -> descriptor.kind().equals(kind))
                                .flatMap(descriptor -> descriptor.copyCapabilities().stream()))
                        .as("copies on %s", kind)
                        .containsAll(copies));
        assertThat(contribution.delivers().values())
                .as("Hephaestus shows the practice page itself")
                .noneMatch(copies -> copies.contains(CopyCapability.PRACTICE_PAGE));
    }

    @Test
    void shouldObserveKindsWithTheirOwnEventsAndARecordSchema() {
        for (var descriptor : descriptors()) {
            assertThat(descriptor.evidence().recordSchemaResource()).isNotBlank();
            assertThat(descriptor.events())
                    .extracting(ItemEventDefinition::name)
                    .doesNotHaveDuplicates();
            assertThat(descriptor.events())
                    .allMatch(event ->
                            event.name().value().startsWith(descriptor.kind().value() + "."));
        }
    }

    /** A kind can stand within itself or an earlier kind, so no tool can declare a cycle. */
    @Test
    void shouldPutEachPlaceWithinAPlaceThatComesBeforeIt() {
        var places = new HashSet<String>();
        for (var place : manifest().placeKinds()) {
            assertThat(places.add(place.code()))
                    .as("one place %s", place.code())
                    .isTrue();
            assertThat(places).containsAll(place.within());
            assertThat(place.roles()).extracting(PlaceKind.Role::code).doesNotHaveDuplicates();
        }
    }

    @Test
    void shouldNameOneTypeForEachKindOfWorkThatTheToolHas() {
        var manifest = manifest();
        assertThat(manifest.workTypes())
                .extracting(WorkType::kind)
                .containsExactlyInAnyOrderElementsOf(Stream.concat(
                                manifest.reviewContribution().observes().stream(), manifest.submittedKinds().stream())
                        .collect(Collectors.toSet()));
        assertThat(manifest.workTypes()).extracting(WorkType::code).doesNotHaveDuplicates();
    }

    @Test
    void shouldNameEachActivityOnceAndOnWorkThatTheToolHas() {
        var manifest = manifest();
        var work = new HashSet<>(manifest.reviewContribution().observes());
        work.addAll(manifest.submittedKinds());

        assertThat(manifest.activityWords())
                .as("one word for a code on a kind")
                .flatMap(activity -> activity.on().stream()
                        .map(kind -> activity.code() + " " + kind.value())
                        .toList())
                .doesNotHaveDuplicates();
        // A line of a history finds its verb by the code alone, and a count its name by the measure and the kind.
        assertThat(manifest.activityWords().stream()
                        .collect(Collectors.groupingBy(
                                ActivityWord::code,
                                Collectors.mapping(word -> word.measure() + " " + word.did(), Collectors.toSet()))))
                .allSatisfy((code, verbs) -> assertThat(verbs).hasSize(1));
        assertThat(manifest.activityWords().stream()
                        .collect(Collectors.groupingBy(
                                word -> word.measure() + " " + word.on(),
                                Collectors.mapping(ActivityWord::counted, Collectors.toSet()))))
                .allSatisfy((count, names) -> assertThat(names).hasSize(1));
        assertThat(manifest.activityWords())
                .allSatisfy(activity -> assertThat(activity.on()).isNotEmpty().isSubsetOf(work));
    }
}
