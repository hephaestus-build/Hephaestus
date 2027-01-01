package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedContents;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionFacts;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class BoardSectionsTest {
    private final UUID version = UUID.randomUUID();
    private final ProviderReference.Visible source =
            new ProviderReference.Origin("1", "tool", "Tool", null).tool("board", false);

    @Test
    void shouldKeepTheSelectionAndExcludeOtherSectionsAndTheirEdges() {
        var nodes = new ArrayList<SnapshotBoard.Node>();
        nodes.add(new SnapshotBoard.Section("a", null, "First"));
        nodes.add(new SnapshotBoard.Section("b", null, "Other"));
        nodes.add(new SnapshotBoard.Connector(
                "edge",
                "a",
                "connect",
                new SnapshotBoard.End(SnapshotBoard.EndKind.ELEMENT, "50"),
                new SnapshotBoard.End(SnapshotBoard.EndKind.ELEMENT, "b")));
        for (int i = 1; i <= 50; i++)
            nodes.add(new SnapshotBoard.Note(Integer.toString(i), "sticky", "a", "Note", null, List.of()));
        var board = new SnapshotBoard(nodes, List.of());
        assertThat(BoardSections.excerpt(board, source, version, "50", Instant.EPOCH))
                .isInstanceOfSatisfying(EvidencePiece.Section.class, s -> {
                    assertThat(s.nodes()).hasSize(40);
                    assertThat(s.observedAt()).isEqualTo(Instant.EPOCH);
                    assertThat(s.selectedId()).isEqualTo(version + "/50");
                    assertThat(s.nodes().get(1).fromId()).isEqualTo(s.selectedId());
                    assertThat(s.nodes().get(1).toId()).isNull();
                    assertThat(s.nodes()).extracting(EvidencePiece.Node::text).doesNotContain("Other");
                });
        assertThat(BoardSections.excerpt(board, source, version, "missing", Instant.EPOCH))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
    }

    @Test
    void shouldKeepTheCitedCellWhenAnOversizedSiblingCannotBeShown() {
        var board = new SnapshotBoard(
                List.of(
                        new SnapshotBoard.Section("1", null, "Refill"),
                        new SnapshotBoard.Note("2", "sticky", "1", "x".repeat(2049), null, List.of()),
                        new SnapshotBoard.Table("3", "1", 1, 1, false, false),
                        new SnapshotBoard.Cell("4", "3", 0, 0, "Return")),
                List.of());
        assertThat(BoardSections.excerpt(board, source, version, "4", Instant.EPOCH))
                .isInstanceOfSatisfying(EvidencePiece.Section.class, section -> {
                    assertThat(section.nodes())
                            .extracting(EvidencePiece.Node::text)
                            .containsExactly("Refill", "", "Return");
                    assertThat(section.nodes().getLast().parentId()).isEqualTo(version + "/3");
                    assertThat(section.omissions().getFirst()).contains("omitted");
                });
        assertThat(BoardSections.excerpt(board, source, version, "2", Instant.EPOCH))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
    }

    @Test
    void shouldRejectTheWrongBoardAndAnErasedSubmissionBeforeReadingTheBody() {
        CapturedVersionFacts versions = mock();
        CapturedContents contents = mock();
        var reader = new BoardSections(versions, contents, mock());
        when(versions.ofVersions(1, List.of(version), CapturedVersionFacts.Lock.NONE))
                .thenReturn(List.of(new CapturedVersionFacts.Fact(4, ItemKind.CAPTURED_BOARD, 9, version, 1, true)))
                .thenReturn(List.of(new CapturedVersionFacts.Fact(3, ItemKind.CAPTURED_BOARD, 9, version, 1, false)));
        assertThat(reader.section(1, 3, version, "a")).isEqualTo(EvidencePiece.UNAVAILABLE);
        assertThat(reader.section(1, 3, version, "a")).isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(contents);
    }
}
