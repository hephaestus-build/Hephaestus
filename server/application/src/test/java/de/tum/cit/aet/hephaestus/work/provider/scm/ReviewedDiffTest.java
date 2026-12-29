package de.tum.cit.aet.hephaestus.work.provider.scm;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import java.io.IOException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewedDiffTest {
    private static final String BEFORE = "first\nold\n" + "gap\n".repeat(12) + "last\n";
    private static final String AFTER = "first\nnew\n" + "gap\n".repeat(12) + "tail\n";

    private static EvidenceReader.Citation citation(String file, String quote, int line) {
        return new EvidenceReader.Citation(
                PullRequestContentSource.DIFF,
                "a",
                null,
                CitationSide.NEW,
                line,
                line,
                quote,
                CanonicalDigest.sha256Hex(file));
    }

    @Test
    void shouldRequireTheComparisonBaseForRemovedLines() {
        var old = new ReviewedDiff.Location("a", CitationSide.OLD, 2, 2, null, null, "original");
        assertThat(old.matches("original", "head")).isTrue();
        assertThat(old.matches("other", "head")).isFalse();
        assertThat(old.matches("other", "original")).isFalse();
        assertThat(new ReviewedDiff.Location("a", CitationSide.OLD, 2, 2, null, null, null).matches("original", "head"))
                .isFalse();
    }

    @Test
    void shouldReturnOnlyMatchingHunkWhenTwoHunksChange() throws IOException {
        var location = new ReviewedDiff.Location("a", CitationSide.NEW, 2, 2, null, null, null);
        var citation = citation(AFTER, "new", 2);
        assertThat(ReviewedDiff.hunk(BEFORE.getBytes(UTF_8), AFTER.getBytes(UTF_8), citation, location))
                .contains("@@", "-old", "+new")
                .doesNotContain("tail", "last");
        assertThat(ReviewedDiff.hunk(BEFORE.getBytes(UTF_8), (AFTER + "later").getBytes(UTF_8), citation, location))
                .isNull();
        assertThat(ReviewedDiff.hunk(null, AFTER.getBytes(UTF_8), citation, location))
                .isNull();
    }

    @Test
    void shouldRefuseWhenAmbiguousOffLineOrTooLong() throws IOException {
        assertThat(citation("aaa", "aa", 1).matches("aaa")).isFalse();
        assertThat(citation(AFTER, "new", 1).matches(AFTER)).isFalse();
        assertThat(citation(AFTER, "gap", 4).matches(AFTER)).isTrue();
        String big = "a\n".repeat(100);
        assertThat(ReviewedDiff.hunk(
                        new byte[0],
                        big.getBytes(UTF_8),
                        citation(big, "a", 1),
                        new ReviewedDiff.Location("a", CitationSide.NEW, 1, 1, null, null, null)))
                .isNull();
    }
}
