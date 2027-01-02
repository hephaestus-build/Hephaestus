package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CaptureRefusedException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.BoardReviewGate;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedContents;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionFacts;
import de.tum.cit.aet.hephaestus.context.evidence.submission.document.NumberedElement;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.adapter.FigmaSelectionIndexer;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

@Tag("unit")
class FigmaReviewReaderTest {
    private final CapturedVersionFacts versions = mock();
    private final CapturedContents contents = mock();
    private final BoardReviewGate gate = mock();
    private final FigmaReviewReader reader = new FigmaReviewReader(versions, contents, gate);
    private final UUID id = UUID.randomUUID();
    private final String revision = id.toString();
    private final ItemKind kind = new ItemKind(ItemKind.CAPTURED_BOARD);
    private final ItemRef item = new ItemRef(1, 2, kind, null);
    private final Access review = new Access(1, 4, "review", "r", 1, "BOARD");
    private final CapturedVersionFacts.Fact fact = new CapturedVersionFacts.Fact(3, kind.value(), 4, id, 1, true);
    private final ItemSnapshot pinned = new ItemSnapshot(
            item,
            new ItemVersion(revision, null),
            null,
            Map.of(),
            List.of(),
            new ItemLabel(2, "Board", "Board", "board", null, null, null, null));

    @Test
    void shouldRequireTheVerifiedBoardReviewBeforeLookingUpTheVersion() {
        for (var access : List.of(
                new Access(2, 4, "review", "r", 1, "BOARD"),
                new Access(1, 0, "review", "r", 1, "BOARD"),
                new Access(1, 4, "review", "r", 1, "PERSONAL"),
                new Access(1, 4, "case", "r", 1, "BOARD"))) {
            assertThat(reader.authorize(access, item, revision)).isEmpty();
            assertThat(reader.read(access, pinned)).isEmpty();
        }
        var imported = new ItemRef(1, 2, new ItemKind("figma.file"), 7L);
        assertThat(reader.authorize(review, imported, revision)).isEmpty();
        assertThat(reader.authorize(review, item, "1-1-1-1-1")).isEmpty();
        assertThat(reader.authorize(review, item, "missing")).isEmpty();
        verifyNoInteractions(versions, contents, gate);
    }

    @Test
    void shouldWithholdAnotherSendersVersionAndExpiredWork() {
        when(versions.boardId(item)).thenReturn(Optional.of(3L));
        when(versions.ofVersions(1, List.of(id), CapturedVersionFacts.Lock.NONE))
                .thenReturn(List.of(new CapturedVersionFacts.Fact(3, kind.value(), 5, id, 1, true)))
                .thenReturn(List.of(new CapturedVersionFacts.Fact(6, kind.value(), 4, id, 1, true)))
                .thenReturn(List.of(new CapturedVersionFacts.Fact(3, kind.value(), 4, id, 1, false)))
                .thenReturn(List.of(fact));
        assertThat(reader.authorize(review, item, revision)).isEmpty();
        assertThat(reader.read(review, pinned)).isEmpty();
        assertThat(reader.authorize(review, item, revision)).isEmpty();
        verifyNoInteractions(gate, contents);
    }

    @Test
    void shouldWithholdAfterWithdrawalAndRecoverOnANewGrant() {
        when(versions.boardId(item)).thenReturn(Optional.of(3L));
        when(versions.ofVersions(1, List.of(id), CapturedVersionFacts.Lock.NONE))
                .thenReturn(List.of(fact));
        doThrow(new CaptureRefusedException(CaptureRefusedException.Reason.OWN_AI_CHOICE))
                .doNothing()
                .when(gate)
                .require(1, 4);
        assertThat(reader.read(review, pinned)).isEmpty();
        verifyNoInteractions(contents);
        when(contents.expiry(1, fact)).thenReturn(Optional.of(Instant.parse("2030-01-01T00:00:00Z")));
        assertThat(reader.authorize(new Access(1, 4, "review", "r", 2, "BOARD"), item, revision))
                .isPresent();
    }

    @Test
    void shouldBindTheProofToItsReviewGenerationAndRecheckExpiry() {
        when(versions.boardId(item)).thenReturn(Optional.of(3L));
        when(versions.ofVersions(1, List.of(id), CapturedVersionFacts.Lock.NONE))
                .thenReturn(List.of(fact));
        var expiry = Instant.parse("2030-01-01T00:00:00Z");
        when(contents.expiry(1, fact))
                .thenReturn(Optional.of(expiry))
                .thenReturn(Optional.of(expiry))
                .thenReturn(Optional.empty());
        var proof = reader.authorize(review, item, revision).orElseThrow();
        assertThat(proof.accounts()).containsExactly(4L);
        assertThat(proof.expiresAt()).isEqualTo(expiry);
        var retry = new Access(1, 4, "review", "r", 2, "BOARD");
        assertThat(reader.authorize(retry, item, revision).orElseThrow().dependencies())
                .isNotEqualTo(proof.dependencies());
        assertThat(reader.authorize(review, item, revision)).isEmpty();
    }

    @Test
    void shouldKeepTheOriginalCitationLinesAndReportPartialCoverageWithoutAnAuthor() throws IOException {
        var index = new FigmaSelectionIndexer()
                .index(new ClassPathResource("board-review/figma-v1.json").getContentAsByteArray());
        var content = new CapturedContents.Content(
                NumberedElement.of(index.elements()),
                index.limitations(),
                CapturedExtent.PART_OF_PAGE,
                Optional.empty(),
                Instant.EPOCH);
        when(versions.boardId(item)).thenReturn(Optional.of(3L));
        when(versions.ofVersions(1, List.of(id), CapturedVersionFacts.Lock.NONE))
                .thenReturn(List.of(fact));
        when(contents.read(1, fact)).thenReturn(Optional.of(content)).thenReturn(Optional.empty());
        assertThat(reader.read(new Access(1, 4, "run", "run", 1, "BOARD"), pinned))
                .isEmpty();
        var result = reader.read(review, pinned).getFirst();
        assertThat(result.scope()).isEqualTo("record");
        assertThat(result.entries().getFirst().kind().value()).isEqualTo("design.work.elements");
        assertThat(result.status()).isEqualTo("partial");
        assertThat(result.omissions()).containsExactly("PART_OF_PAGE", "HIDDEN", "NOT_CAPTURED");
        var entry = result.entries().getFirst();
        assertThat(entry.revision()).isEqualTo(revision);
        assertThat(entry.path()).isEqualTo("context/snapshot/main.txt");
        assertThat(entry.author()).isNull();
        assertThat(entry.writers()).isEmpty();
        assertThat(entry.side()).isNull();
        assertThat(result.entries())
                .extracting(row -> row.source())
                .containsExactlyElementsOf(
                        index.elements().stream().map(element -> element.id()).toList());
        assertThat(result.entries().stream().flatMap(row -> row.text().lines()).toList())
                .containsExactlyElementsOf(index.elements().stream()
                        .flatMap(element -> element.text().stream())
                        .toList());
        assertThat(reader.read(review, pinned)).isEmpty();
    }
}
