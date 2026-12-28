package de.tum.cit.aet.hephaestus.reviews.context;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class JobEvidenceFilesCheckoutDigestTest extends BaseUnitTest {

    /**
     * The digest that {@code pi-verified-search.spec.ts} pins for the same checkout. The two sides must agree on it,
     * or admission refuses every search.
     */
    private static final String PINNED = "bda91db5849fd6d92795d99bb6646b48c8e92d78ee215d2e661222554b8e73f5";

    private static final SourceKind TREE = new SourceKind("scm.repository.tree");
    private static final String ROOT = "repos/reviewed/";

    private final JsonMapper mapper = new JsonMapper();

    @TempDir
    Path root;

    /** The pinned checkout of the spec, as the server stages it: a capture holds no link. */
    private Path checkout() throws IOException {
        Path checkout = Files.createDirectories(root.resolve("checkout"));
        write(checkout, "a/x.txt", "one\n");
        write(checkout, "a.b", "dot\n");
        write(checkout, "b.txt", "two\n");
        write(checkout, "nested/ü.txt", "umlaut\n");
        write(checkout, ".git/HEAD", "ref: refs/heads/main\n");
        write(checkout, "nested/.git/config", "[core]\n");
        Files.createDirectories(checkout.resolve("empty"));
        return checkout;
    }

    private static void write(Path checkout, String path, String text) throws IOException {
        Path file = checkout.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    @Test
    void shouldRecordTheDigestThatTheLoopNamesForTheSameCheckout() throws Exception {
        assertThat(JobEvidenceFiles.checkoutDigests(List.of(new EvidenceDirectory(ROOT, checkout()))))
                .containsExactly(Map.entry(ROOT, PINNED));
    }

    @Test
    void shouldRecordAnotherDigestWhenAFileDiffers() throws Exception {
        Path checkout = checkout();
        write(checkout, "b.txt", "TWO\n");
        assertThat(JobEvidenceFiles.checkoutDigest(checkout, Long.MAX_VALUE))
                .isPresent()
                .get()
                .isNotEqualTo(PINNED);
    }

    @Test
    void shouldRecordNoDigestForACheckoutPastTheBoundOfASearchProof() throws Exception {
        // The checkout holds 4 + 4 + 4 + 7 bytes outside .git; the proof stops as the total passes its bound.
        assertThat(JobEvidenceFiles.checkoutDigest(checkout(), 18)).isEmpty();
        assertThat(JobEvidenceFiles.checkoutDigest(checkout(), 19)).contains(PINNED);
    }
}
