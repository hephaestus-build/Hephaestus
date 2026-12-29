package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalog;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCatalogTestRegistries;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Clock;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Which source contract a saved definition pins. */
class SourceContractPinsTest extends BaseUnitTest {
    private static final PracticeReads READS = reads("scm.pull-request.core");
    private static final PracticeReads OTHER_READS = reads("scm.pull-request.diff");
    private static final PracticeDefinition NEW = practice(READS);
    private static final PracticeDefinition OLD = DefinitionTestFixtures.onPredecessorContract(NEW);

    private final SourceContractPins pins =
            pins(new ClasspathSourceCatalogRegistry(JsonMapper.builder().build(), Clock.systemUTC()));

    @Test
    void shouldKeepThePinOfTheCurrentVersionWhenTheSourcesStayTheSame() {
        var renamedOnNew = DefinitionTestFixtures.rename(NEW, "New name");
        var renamedOnOld = DefinitionTestFixtures.rename(OLD, "New name");

        // The editor always sends the current contract, and a catalog or a folder can still send the predecessor.
        assertThat(pins.forEdit(OLD, renamedOnNew)).isEqualTo(renamedOnOld);
        assertThat(pins.forEdit(OLD, renamedOnOld)).isEqualTo(renamedOnOld);
        assertThat(pins.forEdit(NEW, renamedOnOld)).isEqualTo(renamedOnNew);
        assertThat(pins.forCatalog(OLD, renamedOnNew)).isEqualTo(renamedOnOld);
        assertThat(pins.forCatalog(NEW, renamedOnOld)).isEqualTo(renamedOnNew);
    }

    @Test
    void shouldMoveThePinWhenAnEditChangesTheSources() {
        var saved = pins.forEdit(OLD, DefinitionTestFixtures.onPredecessorContract(practice(OTHER_READS)));

        assertThat(saved.reads()).isEqualTo(OTHER_READS);
    }

    @Test
    void shouldMoveThePinWhenOnlyTheNeedOfASourceChanged() {
        var optional = new PracticeReads(
                "3.0.0", List.of(new PracticeReadSource(new SourceKind("scm.pull-request.core"), ReadNeed.OPTIONAL)));

        assertThat(pins.forEdit(OLD, practice(optional)).reads().contract()).isEqualTo("3.3.0");
    }

    @Test
    void shouldKeepTheCatalogPinWhenAResetRestoresOtherSources() {
        var catalog = DefinitionTestFixtures.onPredecessorContract(practice(OTHER_READS));

        assertThat(pins.forCatalog(OLD, catalog)).isEqualTo(catalog);
    }

    @Test
    void shouldMoveThePredecessorPinWhenASourceItReadsChangedInTheCurrentContract() {
        var changed = pins(SourceCatalogTestRegistries.withChangedSource("scm.pull-request.core"));

        var saved = changed.forEdit(OLD, DefinitionTestFixtures.rename(OLD, "New name"));

        assertThat(saved.reads()).isEqualTo(NEW.reads());
        assertThat(changed.changes(OLD, OLD, NEW))
                .extracting(PracticeDefinitionMerge.FieldChange::field)
                .containsExactly(PracticeDefinitionField.READS);
    }

    @Test
    void shouldLeaveAnUnknownContractForTheValidatorToRefuse() {
        var unknown = new PracticeReads("9.9.9", READS.sources());

        assertThat(pins.forEdit(OLD, practice(unknown)).reads()).isEqualTo(unknown);
    }

    @Test
    void shouldReportNoChangeForAnAcceptedPinOfTheSameSources() {
        assertThat(pins.changes(OLD, NEW, OLD)).isEmpty();
        assertThat(pins.changes(OLD, OLD, practice(OTHER_READS)))
                .extracting(PracticeDefinitionMerge.FieldChange::field)
                .containsExactly(PracticeDefinitionField.READS);
    }

    @Test
    void shouldGiveEachFormOfADefinitionWithAnAcceptedPin() {
        assertThat(pins.acceptedForms(NEW)).contains(OLD, NEW).allMatch(form -> pins.same(form, NEW));
        assertThat(pins.acceptedForms(NEW))
                .extracting(form -> form.reads().contract())
                .containsExactlyInAnyOrder("3.0.0", "3.1.0", "3.2.0", "3.3.0");

        var changed = pins(SourceCatalogTestRegistries.withChangedSource("scm.pull-request.core"));
        assertThat(changed.acceptedForms(NEW))
                .hasSize(1)
                .allMatch(form -> form.reads().equals(NEW.reads()));
        assertThat(changed.acceptedForms(OLD)).allMatch(form -> form.reads().equals(OLD.reads()));
    }

    /** A save reads the pins once to choose between a version and a proposal, and once more under the lock. */
    @Test
    void shouldGiveTheSameResultAgainWhenABundledDefinitionKeepsItsPin() {
        var bundledDefinition = DefinitionTestFixtures.onPredecessorContract(practice(OTHER_READS));
        var withBundled = pins(
                new ClasspathSourceCatalogRegistry(JsonMapper.builder().build(), Clock.systemUTC()), bundledDefinition);

        var once = withBundled.forEdit(NEW, bundledDefinition);

        assertThat(once.reads()).isEqualTo(bundledDefinition.reads());
        assertThat(withBundled.forEdit(NEW, once)).isEqualTo(once);
    }

    private static SourceContractPins pins(
            ClasspathSourceCatalogRegistry sources, PracticeDefinition... bundledDefinitions) {
        var bundled = mock(BundledPracticeCatalogLoader.class);
        // Not every test reads the bundled catalog.
        lenient()
                .when(bundled.catalog())
                .thenReturn(new BundledPracticeCatalog(
                        List.of(),
                        Stream.of(bundledDefinitions)
                                .map(definition -> new BundledPracticeCatalog.BundledEntry<>(
                                        "bundled",
                                        new CatalogPracticeDocument(new ItemKind("scm.pull_request"), null, definition),
                                        0))
                                .toList()));
        return new SourceContractPins(bundled, mock(PracticeDefinitionValidator.class), sources);
    }

    private static PracticeReads reads(String source) {
        return new PracticeReads("3.3.0", List.of(new PracticeReadSource(new SourceKind(source), ReadNeed.REQUIRED)));
    }

    private static PracticeDefinition practice(PracticeReads reads) {
        var original = DefinitionTestFixtures.definition();
        return new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                reads,
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.lineNotes(),
                original.guidance());
    }
}
