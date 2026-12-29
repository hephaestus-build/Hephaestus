package de.tum.cit.aet.hephaestus.work.provider.figma;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedContents;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedVersionFacts;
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
                .isInstanceOfSatisfying(EvidencePieceDTO.Section.class, s -> {
                    assertThat(s.nodes()).hasSize(40);
                    assertThat(s.observedAt()).isEqualTo(Instant.EPOCH);
                    assertThat(s.selectedId()).isEqualTo(version + "/50");
                    assertThat(s.nodes().get(1).fromId()).isEqualTo(s.selectedId());
                    assertThat(s.nodes().get(1).toId()).isNull();
                    assertThat(s.nodes())
                            .extracting(EvidencePieceDTO.Node::text)
                            .doesNotContain("Other");
                });
        assertThat(BoardSections.excerpt(board, source, version, "missing", Instant.EPOCH))
                .isEqualTo(EvidencePieceDTO.UNAVAILABLE);
    }

    @Test
    void shouldRejectTheWrongBoardAndAnErasedSubmissionBeforeReadingTheBody() {
        CapturedVersionFacts versions = mock();
        CapturedContents contents = mock();
        var reader = new BoardSections(versions, contents, mock());
        when(versions.ofVersions(1, List.of(version), CapturedVersionFacts.Lock.NONE))
                .thenReturn(List.of(new CapturedVersionFacts.Fact(4, ItemKind.CAPTURED_BOARD, 9, version, 1, true)))
                .thenReturn(List.of(new CapturedVersionFacts.Fact(3, ItemKind.CAPTURED_BOARD, 9, version, 1, false)));
        assertThat(reader.section(1, 3, version, "a")).isEqualTo(EvidencePieceDTO.UNAVAILABLE);
        assertThat(reader.section(1, 3, version, "a")).isEqualTo(EvidencePieceDTO.UNAVAILABLE);
        verifyNoInteractions(contents);
    }
}
