package de.tum.cit.aet.hephaestus.practices.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository.ReviewDigestRow;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class PracticeContractAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final String DIGEST = "v6:" + "a".repeat(64);
    private static final String EDITED = "v6:" + "b".repeat(64);

    @Mock
    private PracticeRepository practices;

    @Mock
    private PracticeVersionRepository versions;

    @Mock
    private PracticeGroupRepository groups;

    @Mock
    private PracticeVersionService service;

    @Mock
    private ReviewPracticeFilterRepository filters;

    @InjectMocks
    private PracticeContractAdapter contract;

    @Test
    void shouldGroupVersionsThatAskForTheSameReviewWithinOnePractice() {
        when(versions.findReviewDigests(WORKSPACE, Set.of(7L, 8L)))
                .thenReturn(List.of(
                        new ReviewDigestRow(11L, 7L, DIGEST),
                        new ReviewDigestRow(12L, 7L, DIGEST),
                        new ReviewDigestRow(13L, 7L, EDITED),
                        new ReviewDigestRow(21L, 8L, DIGEST),
                        new ReviewDigestRow(22L, 8L, null),
                        new ReviewDigestRow(23L, 8L, null)));

        var keys = contract.reviewKeys(WORKSPACE, Set.of(7L, 8L));

        assertThat(keys.alike(Set.of(12L)))
                .as("a version whose text changed but whose review did not")
                .containsExactlyInAnyOrder(11L, 12L);
        assertThat(keys.alike(Set.of(13L))).as("a changed question").containsExactly(13L);
        assertThat(keys.keyOf(21L)).as("another practice with the same digest").isNotEqualTo(keys.keyOf(11L));
        assertThat(keys.alike(Set.of(22L))).as("a version without a digest").containsExactly(22L);
        assertThat(keys.alike(Set.of(99L)))
                .as("a version of a practice not asked for")
                .containsExactly(99L);
    }

    @Test
    void shouldReadNothingWhenNoIdIsAsked() {
        assertThat(contract.reviewKeys(WORKSPACE, Set.of()).keyOfVersion()).isEmpty();
        assertThat(contract.slugs(WORKSPACE, Set.of())).isEmpty();
        assertThat(contract.scannedKinds(WORKSPACE, Set.of())).isEmpty();
        assertThat(contract.withCurrentDigest(WORKSPACE, Set.of())).isEmpty();
        assertThat(contract.matching(WORKSPACE, null, null)).isEmpty();
        verifyNoInteractions(practices, versions, groups, service, filters);
    }
}
