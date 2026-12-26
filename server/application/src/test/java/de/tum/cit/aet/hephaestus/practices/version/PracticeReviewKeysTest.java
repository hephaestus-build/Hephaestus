package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository.ReviewDigestRow;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Versions with the same review digest share a key within one practice, and only there. */
class PracticeReviewKeysTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final String DIGEST = "v6:" + "a".repeat(64);
    private static final String EDITED = "v6:" + "b".repeat(64);

    private final PracticeVersionRepository versions = mock(PracticeVersionRepository.class);
    private final PracticeReviewDigest digests =
            new PracticeReviewDigest(JsonMapper.builder().build(), versions);

    @Test
    void shouldGroupVersionsThatAskForTheSameReviewWithinOnePractice() {
        when(versions.findReviewDigests(WORKSPACE, List.of(7L, 8L)))
                .thenReturn(List.of(
                        new ReviewDigestRow(11L, 7L, DIGEST),
                        new ReviewDigestRow(12L, 7L, DIGEST),
                        new ReviewDigestRow(13L, 7L, EDITED),
                        new ReviewDigestRow(21L, 8L, DIGEST),
                        new ReviewDigestRow(22L, 8L, null),
                        new ReviewDigestRow(23L, 8L, null)));

        var keys = digests.keysOf(WORKSPACE, List.of(7L, 8L));

        assertThat(keys.alike(List.of(12L)))
                .as("a version whose text changed but whose review did not")
                .containsExactlyInAnyOrder(11L, 12L);
        assertThat(keys.alike(List.of(13L))).as("a changed question").containsExactly(13L);
        assertThat(keys.keyOf(21L)).as("another practice with the same digest").isNotEqualTo(keys.keyOf(11L));
        assertThat(keys.alike(List.of(22L))).as("a version without a digest").containsExactly(22L);
        assertThat(keys.alike(List.of(99L)))
                .as("a version of a practice not asked for")
                .containsExactly(99L);
    }

    @Test
    void shouldReadNothingForNoPractice() {
        assertThat(digests.keysOf(WORKSPACE, List.of()).keyOfVersion()).isEmpty();
    }
}
