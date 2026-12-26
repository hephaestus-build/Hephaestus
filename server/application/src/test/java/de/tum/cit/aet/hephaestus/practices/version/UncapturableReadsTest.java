package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCatalogTestRegistries;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class UncapturableReadsTest extends BaseUnitTest {

    private static final String PULL_REQUEST = "scm.pull_request";

    private final ClasspathSourceCatalogRegistry shipped =
            new ClasspathSourceCatalogRegistry(JsonMapper.builder().build(), Clock.systemUTC());

    @Test
    void shouldCaptureAPredecessorPinWhoseSourcesAreUnchanged() {
        assertThat(UncapturableReads.of(shipped, reads("3.0.0", "scm.pull-request.core"), PULL_REQUEST))
                .isNull();
        assertThat(UncapturableReads.of(shipped, reads("3.2.0", "scm.pull-request.core"), PULL_REQUEST))
                .isNull();
    }

    /** The review handler withholds such a practice as source_contract_unsupported, before any capture runs. */
    @Test
    void shouldWithholdAPredecessorPinOnASourceThatChanged() {
        var changed = SourceCatalogTestRegistries.withChangedSource("scm.pull-request.core");

        var uncapturable = UncapturableReads.of(changed, reads("3.0.0", "scm.pull-request.core"), PULL_REQUEST);

        assertThat(uncapturable).isNotNull();
        assertThat(uncapturable.contract()).isEqualTo("3.0.0");
        assertThat(uncapturable.currentContract()).isEqualTo("3.2.0");
        assertThat(UncapturableReads.of(changed, reads("3.2.0", "scm.pull-request.core"), PULL_REQUEST))
                .isNull();
    }

    @Test
    void shouldWithholdAnOlderPinThanThePredecessor() {
        assertThat(UncapturableReads.of(shipped, reads("2.0.0", "scm.pull-request.core"), PULL_REQUEST))
                .isNotNull();
    }

    private static PracticeReads reads(String contract, String source) {
        return new PracticeReads(contract, List.of(new PracticeReadSource(new SourceKind(source), ReadNeed.REQUIRED)));
    }
}
