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
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Which contract pin a saved definition has, for the reads of the item and for the reads of its scan. */
class SourceContractPinsTest extends BaseUnitTest {
    private static final PracticeReads READS = reads("scm.pull-request.core");
    private static final PracticeReads OTHER_READS = reads("scm.pull-request.diff");
    private static final PracticeReads SCAN_READS = reads("scm.repository.tree");
    private static final PracticeDefinition NEW = practice(READS, SCAN_READS);
    private static final PracticeDefinition OLD = DefinitionTestFixtures.onPredecessorContract(NEW);

    private final SourceContractPins pins =
            pins(new ClasspathSourceCatalogRegistry(JsonMapper.builder().build(), Clock.systemUTC()));

    @Test
    void shouldKeepBothPinsOfTheCurrentVersionWhenTheSourcesStayTheSame() {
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
    void shouldMoveOnlyThePinWhoseSourcesChangedWhenAPracticeIsEdited() {
        var saved = pins.forEdit(OLD, DefinitionTestFixtures.onPredecessorContract(practice(OTHER_READS, SCAN_READS)));

        assertThat(saved.reads()).isEqualTo(OTHER_READS);
        assertThat(saved.scan()).isEqualTo(OLD.scan());

        var scanChanged = pins.forEdit(OLD, DefinitionTestFixtures.onPredecessorContract(practice(READS, OTHER_READS)));

        assertThat(scanChanged.reads()).isEqualTo(OLD.reads());
        assertThat(scanChanged.scan()).isEqualTo(practice(READS, OTHER_READS).scan());
    }

    @Test
    void shouldMoveThePinWhenOnlyTheNeedOfASourceChanged() {
        var optional = new PracticeReads(
                "3.0.0", List.of(new PracticeReadSource(new SourceKind("scm.pull-request.core"), ReadNeed.OPTIONAL)));

        assertThat(pins.forEdit(OLD, practice(optional, SCAN_READS)).reads().contract())
                .isEqualTo("3.2.0");
    }

    @Test
    void shouldKeepTheCatalogPinWhenAResetRestoresOtherSources() {
        var catalog = DefinitionTestFixtures.onPredecessorContract(practice(OTHER_READS, SCAN_READS));

        assertThat(pins.forCatalog(OLD, catalog)).isEqualTo(catalog);
    }

    @Test
    void shouldMoveThePredecessorPinWhenASourceItReadsChangedInTheCurrentContract() {
        var changed = pins(SourceCatalogTestRegistries.withChangedSource("scm.pull-request.core"));

        var saved = changed.forEdit(OLD, DefinitionTestFixtures.rename(OLD, "New name"));

        assertThat(saved.reads()).isEqualTo(NEW.reads());
        assertThat(saved.scan()).isEqualTo(OLD.scan());
        assertThat(changed.changes(OLD, OLD, NEW))
                .extracting(PracticeDefinitionMerge.FieldChange::field)
                .containsExactly(PracticeDefinitionField.READS);
    }

    @Test
    void shouldLeaveAnUnknownContractForTheValidatorToRefuse() {
        var unknown = new PracticeReads("9.9.9", READS.sources());

        assertThat(pins.forEdit(OLD, practice(unknown, SCAN_READS)).reads()).isEqualTo(unknown);
    }

    @Test
    void shouldReportNoChangeForAnAcceptedPinOfTheSameSources() {
        assertThat(pins.changes(OLD, NEW, OLD)).isEmpty();
        assertThat(pins.changes(OLD, OLD, practice(OTHER_READS, SCAN_READS)))
                .extracting(PracticeDefinitionMerge.FieldChange::field)
                .containsExactly(PracticeDefinitionField.READS);
        assertThat(pins.changes(OLD, OLD, practice(READS, OTHER_READS)))
                .extracting(PracticeDefinitionMerge.FieldChange::field)
                .containsExactly(PracticeDefinitionField.SCAN);
    }

    @Test
    void shouldTakeReadsAtTwoContractsAsTheSameOnlyWhenBothContractsAreAccepted() {
        assertThat(pins.sameReads(OLD.reads(), NEW.reads())).isTrue();
        assertThat(pins.sameReads(OLD.reads(), OTHER_READS)).isFalse();

        var changed = pins(SourceCatalogTestRegistries.withChangedSource("scm.pull-request.core"));
        assertThat(changed.sameReads(OLD.reads(), NEW.reads())).isFalse();
        assertThat(changed.sameReads(OLD.reads(), OLD.reads())).isTrue();
    }

    @Test
    void shouldGiveEachFormOfADefinitionWithAnAcceptedPin() {
        var mixed = pins.forEdit(OLD, practice(READS, OTHER_READS));
        assertThat(pins.acceptedForms(NEW)).contains(OLD, NEW).allMatch(form -> pins.same(form, NEW));
        // Each accepted contract for the item with each accepted contract for the scan.
        var contracts = List.of("3.0.0", "3.1.0", "3.2.0");
        assertThat(pins.acceptedForms(NEW))
                .extracting(form -> form.reads().contract() + " "
                        + Objects.requireNonNull(form.scan()).reads().contract())
                .containsExactlyInAnyOrderElementsOf(contracts.stream()
                        .flatMap(item -> contracts.stream().map(scan -> item + " " + scan))
                        .toList());
        assertThat(pins.acceptedForms(mixed)).contains(mixed);

        var changed = pins(SourceCatalogTestRegistries.withChangedSource("scm.pull-request.core"));
        assertThat(changed.acceptedForms(NEW))
                .hasSize(3)
                .allMatch(form -> form.reads().equals(NEW.reads()));
        assertThat(changed.acceptedForms(OLD)).allMatch(form -> form.reads().equals(OLD.reads()));
    }

    /** A save reads the pins once to choose between a version and a proposal, and once more under the lock. */
    @Test
    void shouldGiveTheSameResultAgainWhenABundledDefinitionKeepsOnePin() {
        var bundledDefinition = DefinitionTestFixtures.onPredecessorContract(practice(OTHER_READS, SCAN_READS));
        var withBundled = pins(
                new ClasspathSourceCatalogRegistry(JsonMapper.builder().build(), Clock.systemUTC()), bundledDefinition);

        var once = withBundled.forEdit(NEW, bundledDefinition);

        assertThat(once.reads()).isEqualTo(bundledDefinition.reads());
        assertThat(once.scan()).isEqualTo(NEW.scan());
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
        return new PracticeReads("3.2.0", List.of(new PracticeReadSource(new SourceKind(source), ReadNeed.REQUIRED)));
    }

    private static PracticeDefinition practice(PracticeReads reads, PracticeReads scanReads) {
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
                new ScanDefinition(
                        new ItemKind("scm.file"), List.of("src/**"), List.of(), List.of("src/**"), scanReads),
                original.lineNotes(),
                original.guidance(),
                original.questions());
    }
}
