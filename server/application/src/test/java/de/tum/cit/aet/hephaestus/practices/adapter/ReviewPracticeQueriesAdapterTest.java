package de.tum.cit.aet.hephaestus.practices.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.practices.PracticeDrafts;
import de.tum.cit.aet.hephaestus.practices.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import tools.jackson.databind.json.JsonMapper;

class ReviewPracticeQueriesAdapterTest extends BaseUnitTest {
    @Mock
    private PracticeRepository practices;

    @Mock
    private PracticeVersionRepository versions;

    @Mock
    private PracticeGroupRepository groups;

    @Mock
    private PracticeDrafts drafts;

    @Mock
    private ReviewPracticeFilterRepository filters;

    @InjectMocks
    private ReviewPracticeQueriesAdapter queries;

    @Test
    void shouldKeepTheRecordedDefinitionWhenACallerChangesItsCopy() {
        var definition = new JsonMapper().createObjectNode().putNull("about");
        var pin = new PracticeVersionFacts(1, 2, 3, "tests", 1, null, "digest", definition);
        definition.remove("about");
        var read = pin.definition();
        assertThat(read.path("about").isNull()).isTrue();
        assertThat(pin.definition()).isEqualTo(read).isNotSameAs(read);
    }

    @Test
    void shouldOmitAnotherPracticesPinAndAnAbsentVersionWhenReadingABatch() {
        var pin = new PracticeVersionFacts(1, 2, 3, "tests", 1, null, "digest", new JsonMapper().createObjectNode());
        var batch = Map.of(pin.id(), pin);
        assertThat(PracticeVersionFacts.pinned(batch, 3, 2L)).isSameAs(pin);
        assertThat(PracticeVersionFacts.pinned(batch, 4, 2L)).isNull();
        assertThat(PracticeVersionFacts.pinned(batch, 3, null)).isNull();
        assertThat(PracticeVersionFacts.pinned(batch, 3, 9L)).isNull();
    }

    @Test
    void shouldSkipStorageWhenNoKeysAreRequested() {
        assertThat(queries.assignedPractices(1, Set.of())).isEmpty();
        assertThat(queries.inUseById(1, Set.of())).isEmpty();
        assertThat(queries.idsInUse(1, Set.of())).isEmpty();
        assertThat(queries.versions(1, Set.of())).isEmpty();
        assertThat(queries.reviewDigestsAt(1, Set.of(), Instant.EPOCH)).isEmpty();
        assertThat(queries.matchingPracticeIds(1, null, null)).isEmpty();
        assertThat(queries.versionsWithCurrentDigest(1, Set.of())).isEmpty();
        verifyNoInteractions(practices, versions, groups, drafts, filters);
    }
}
