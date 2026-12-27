package de.tum.cit.aet.hephaestus.reviews.step;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReviewStepPathTest extends BaseUnitTest {
    private static final String KEY = "src/main.ts";
    private static final String DIGEST = CanonicalDigest.sha256Hex(KEY).substring(0, 32);

    @Test
    void shouldReadTheParentTheNameAndTheRoundOfAPath() {
        var path = ReviewStepPath.parse("check-files/judge[" + DIGEST + "]~2").orElseThrow();

        assertThat(path.parent()).isEqualTo("check-files");
        assertThat(path.name()).isEqualTo("judge");
        assertThat(path.isRoundOf(KEY)).isTrue();
        assertThat(path.isRoundOf("src/other.ts")).isFalse();
        assertThat(path.isRoundOf(null)).isFalse();
        var first = ReviewStepPath.parse("check-files").orElseThrow();
        assertThat(first.parent()).isNull();
        assertThat(first.isRoundOf(null)).isTrue();
        assertThat(first.isRoundOf(KEY)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "/read",
                "read/",
                "read//judge",
                "Read",
                "read file",
                "-read",
                "read-",
                "read~0",
                "read~",
                "read[src/main.ts]",
                "read\nx",
                "read\0",
                "lësen"
            })
    void shouldRefuseAPathThatTheClientNeverBuilds(String value) {
        assertThat(ReviewStepPath.parse(value)).isEmpty();
    }

    @Test
    void shouldBoundTheNameAndThePath() {
        assertThat(ReviewStepPath.parse("a".repeat(64))).isPresent();
        assertThat(ReviewStepPath.parse("a".repeat(65))).isEmpty();
        assertThat(ReviewStepPath.parse("a/".repeat(255) + "ab")).isPresent();
        assertThat(ReviewStepPath.parse("a/".repeat(256) + "a")).isEmpty();
    }
}
