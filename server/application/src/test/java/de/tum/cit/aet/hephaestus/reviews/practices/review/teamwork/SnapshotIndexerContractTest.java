package de.tum.cit.aet.hephaestus.reviews.practices.review.teamwork;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.agent.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SnapshotRefusedException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SnapshotIndexerContractTest extends BaseUnitTest {

    static Stream<Captures.Capture> captures() {
        return Stream.of(Captures.board(), Captures.model(), Captures.figma(), Captures.apollon());
    }

    @Test
    void shouldRefuseThePairOfApollonAnchorsWhenOneQuoteIsWrong(@TempDir Path directory) throws IOException {
        var capture = Captures.apollon();
        var index = capture.indexer().index(capture.version1().getBytes(StandardCharsets.UTF_8));
        var text = directory.resolve("main.txt");
        Files.write(
                text,
                index.elements().stream()
                        .flatMap(element -> element.text().stream())
                        .toList());
        var relationship = capture.cited().getFirst();
        var order = capture.cited().getLast();

        assertThat(quotesMatch(index, text, List.of(relationship, order))).isTrue();
        assertThat(quotesMatch(
                        index, text, List.of(relationship, new Captures.Cited(order.elementId(), "Class \"Line\""))))
                .isFalse();
    }

    private static boolean quotesMatch(SnapshotIndex index, Path text, List<Captures.Cited> citations)
            throws IOException {
        for (var citation : citations) {
            int first = 1;
            boolean matched = false;
            for (var element : index.elements()) {
                int last = first + element.text().size() - 1;
                if (element.id().equals(citation.elementId())) {
                    matched = EvidenceFileReads.verifyUtf8AtLines(text, citation.quote(), first, last)
                            .matches();
                    break;
                }
                first = last + 1;
            }
            if (!matched) return false;
        }
        return true;
    }

    @ParameterizedTest
    @MethodSource("captures")
    void shouldLetEachCitedLineNameExactlyOneElementOfItsVersion(Captures.Capture capture) {
        byte[] submitted = capture.version1().getBytes(StandardCharsets.UTF_8);

        var index = capture.indexer().index(submitted);

        assertThat(capture.cited()).hasSize(2);
        for (var cited : capture.cited()) {
            assertThat(index.elements().stream().filter(e -> e.text().contains(cited.quote())))
                    .extracting(SnapshotIndex.Element::id)
                    .containsExactly(cited.elementId());
        }
        assertThat(capture.indexer().index(submitted)).isEqualTo(index);
    }

    @ParameterizedTest
    @MethodSource("captures")
    void shouldRefuseAnotherToolsDocumentWithACodeAlone(Captures.Capture capture) {
        var foreign = "{\"format\":\"someone-else\",\"secret\":\"CONTENT\"}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> capture.indexer().index(foreign))
                .isInstanceOfSatisfying(
                        SnapshotRefusedException.class,
                        refused -> assertThat(refused.refusal()).isEqualTo(SnapshotRefusal.UNSUPPORTED_VERSION))
                .hasMessage("UNSUPPORTED_VERSION");
    }

    @Test
    void shouldRefuseAnIndexWhoseLinesOrIdsCannotBeCited() {
        var cell = new SnapshotIndex.Element("a", "board.cell", "A", null, List.of("one"));
        var orphan = new SnapshotIndex.Element("b", "board.cell", "B", "gone", List.of("two"));

        assertThatThrownBy(() -> new SnapshotIndex(List.of(cell, cell), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SnapshotIndex(List.of(cell, orphan), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SnapshotIndex.Element("c", "board.cell", "C", null, List.of("two\nlines")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SnapshotIndex.Element("d", "board.cell", "D", null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
