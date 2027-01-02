package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.CapturedTextProbe.Presence;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class PinnedTextProbeTest {
    private static final SourceKind DIFF = new SourceKind("scm.pull-request.diff");
    private static final String MAIN = "src/Main.java";
    private static final String OTHER = "src/Other.java";
    private static final String TEXT = "class Main {\n    call(1);\n    call(2);\n}\n";

    @ParameterizedTest
    @CsvSource({
        "call(1);, 2, 2, PRESENT",
        "+    call(1);, 2, 2, PRESENT",
        "'+call(1);\n+  call(2);', 2, 3, PRESENT",
        "call(3);, 2, 2, GONE",
        "'+    call(1);\n+    call(3);', 2, 3, GONE",
        "'-    call(0);\n+    call(3);', 2, 2, UNKNOWN",
        "-    call(0);, 0, 0, UNKNOWN",
        "'call(0);\n@@ -9 +4 @@\ncall(3);', 2, 4, UNKNOWN",
        "+, 2, 2, UNKNOWN"
    })
    void shouldTellWhetherTheNewFileStillHoldsTheQuote(String quote, int from, int to, Presence expected) {
        var probe = new PinnedTextProbe(change("complete", List.of(patch(MAIN, CitationSide.NEW)), file(MAIN, TEXT)));

        assertThat(probe.presence(quoted(MAIN, CitationSide.NEW, quote, from, to)))
                .isEqualTo(expected);
    }

    @Test
    void shouldFindCodeThatMovedToAnotherChangedFile() {
        var patches = List.of(patch(MAIN, CitationSide.OLD), patch(OTHER, CitationSide.NEW));

        assertThat(new PinnedTextProbe(change("complete", patches, file(OTHER, TEXT))).presence(quoted("call(1);")))
                .isEqualTo(Presence.PRESENT);
        assertThat(new PinnedTextProbe(change("complete", patches, file(OTHER, "class Other {}")))
                        .presence(quoted("call(1);")))
                .as("the change deletes the cited file")
                .isEqualTo(Presence.GONE);
    }

    @Test
    void shouldNotKnowWhenThePinCannotProveThatTheCodeIsGone() {
        var quote = quoted("call(3);");
        var main = List.of(patch(MAIN, CitationSide.NEW));

        assertThat(new PinnedTextProbe(List.of()).presence(quote))
                .as("no change in the pin")
                .isEqualTo(Presence.UNKNOWN);
        assertThat(new PinnedTextProbe(change("partial", main, file(MAIN, TEXT))).presence(quote))
                .as("a part of the change is missing")
                .isEqualTo(Presence.UNKNOWN);
        assertThat(new PinnedTextProbe(change("complete", List.of(patch(OTHER, CitationSide.NEW)), file(OTHER, TEXT)))
                        .presence(quote))
                .as("the change no longer touches the file")
                .isEqualTo(Presence.UNKNOWN);
        assertThat(new PinnedTextProbe(change(
                                "complete",
                                List.of(patch(MAIN, CitationSide.NEW), patch(OTHER, CitationSide.NEW)),
                                file(MAIN, TEXT)))
                        .presence(quote))
                .as("the text of another changed file is missing")
                .isEqualTo(Presence.UNKNOWN);
        var probe = new PinnedTextProbe(change("complete", main, file(MAIN, TEXT)));
        assertThat(probe.presence(quoted(MAIN, CitationSide.OLD, "call(3);", 2, 2)))
                .as("a line that the change removes")
                .isEqualTo(Presence.UNKNOWN);
        assertThat(probe.presence(quoted(MAIN, null, "call(3);", 2, 2)))
                .as("a text that is no change")
                .isEqualTo(Presence.UNKNOWN);
    }

    private static List<Section> change(String status, List<Entry> patches, Entry file) {
        return List.of(
                new Section("change", status, patches, List.of()),
                new Section("repository", "partial", List.of(file), List.of("Files that the change does not touch")));
    }

    private static Entry patch(String path, CitationSide side) {
        boolean deleted = side == CitationSide.OLD;
        return entry(
                "patch of " + path,
                path,
                "diff --git a/" + path + " b/" + path + "\n"
                        + (deleted ? "deleted file mode 100644\n" : "")
                        + "index 1111111.." + (deleted ? "0000000" : "2222222 100644") + "\n"
                        + "--- a/" + path + "\n"
                        + "+++ " + (deleted ? "/dev/null" : "b/" + path) + "\n"
                        + (deleted ? "@@ -1 +0,0 @@\n-old\n" : "@@ -1 +1 @@\n-old\n+new\n"),
                side);
    }

    private static Entry file(String path, String text) {
        return entry("file " + path, path, text, CitationSide.NEW);
    }

    private static Entry entry(String source, String path, String text, CitationSide side) {
        return new Entry(source, "r2", path, text, null, "base", null, List.of(), DIFF, side, List.of());
    }

    private static EvidenceCitation quoted(String quote) {
        return quoted(MAIN, CitationSide.NEW, quote, 2, 2);
    }

    private static EvidenceCitation quoted(String path, @Nullable CitationSide side, String quote, int from, int to) {
        return new EvidenceCitation(
                DIFF, path, path, side, "r1", from, to, quote, null, null, null, null, null, null, null);
    }
}
