package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class OpenEvidenceTest {
    private final CurrentDeveloperLookup developer = mock();
    private final StandingWorkspaceAccess access = mock();
    private final ResultRepository results = mock();
    private final Result result = mock();
    private final EvidenceAuthorization authorization = mock();
    private final ProductItemQuery items = mock();
    private final EvidenceReader.Local adapter = mock();
    private final ResultComment feedback = mock();
    private final JsonMapper json = new JsonMapper();
    private final OpenEvidence evidence = new OpenEvidence(
            developer,
            access,
            results,
            mock(),
            authorization,
            items,
            mock(),
            List.of(adapter),
            json,
            feedback,
            new OpenEvidence.Snapshot());
    private final UUID id = UUID.randomUUID();

    OpenEvidenceTest() {
        when(developer.currentDeveloperIdElseThrow()).thenReturn(7L);
        when(results.findShown(id, 1)).thenReturn(Optional.of(result));
        when(result.getWorkspaceId()).thenReturn(1L);
        when(result.getReviewId()).thenReturn(UUID.randomUUID());
        when(result.getDeveloperId()).thenReturn(7L);
        when(result.getItemId()).thenReturn(3L);
        when(result.getItemKind()).thenReturn("test.work");
        when(result.getItemVersion()).thenReturn("version");
    }

    @Test
    void shouldRefuseOtherTenantsOtherReadersAndHistoryBeforeOpeningTheSource() {
        assertThat(evidence.own(2, id, OpenEvidence.Piece.HEADER, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        when(result.getDeveloperId()).thenReturn(8L);
        assertThat(evidence.own(1, id, OpenEvidence.Piece.HEADER, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        when(result.getDeveloperId()).thenReturn(7L);
        when(result.isMigratedHistory()).thenReturn(true);
        assertThat(evidence.own(1, id, OpenEvidence.Piece.COMMENT, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(authorization, items, adapter, feedback);
    }

    @Test
    void shouldRefuseWithheldSourcesAndAnItemFromAnotherWorkspace() {
        assertThat(evidence.own(1, id, OpenEvidence.Piece.COMMENT, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(items);
        when(authorization.permits(1, result, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(true);
        when(items.find(1, 3)).thenReturn(Optional.of(new ItemRef(2, 3, new ItemKind("test.work"), 4L, null, null)));
        assertThat(evidence.own(1, id, OpenEvidence.Piece.COMMENT, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(adapter, feedback);
    }

    @Test
    void shouldRecheckMembershipResultAndVersionAfterAnIndependentReaderCheck() {
        var item = new ItemRef(1, 3, new ItemKind("test.work"), 4L, null, null);
        EvidenceReader.Checked checked = mock();
        Supplier<EvidencePiece> body = mock();
        var guarded = new OpenEvidence(
                developer,
                access,
                results,
                mock(),
                authorization,
                items,
                mock(),
                List.of(checked),
                json,
                feedback,
                new OpenEvidence.Snapshot());
        when(items.find(1, 3)).thenReturn(Optional.of(item));
        when(checked.supports(item.kind())).thenReturn(true);
        var stored = json.createObjectNode();
        stored.putArray("citations")
                .addObject()
                .put("sourceKind", "test.source")
                .put("sourcePath", "file")
                .put("path", "file")
                .put("startLine", 1)
                .put("endLine", 1)
                .put("quote", "Text")
                .putObject("verification")
                .put("status", "VERIFIED")
                .put("quoteSha256", CanonicalDigest.sha256Hex("Text"))
                .put("itemSha256", "a".repeat(64));
        when(result.getEvidence()).thenReturn(stored);
        var shown = json.convertValue(stored.path("citations").path(0), EvidenceCitationDTO.class);
        var member = new AtomicBoolean(true);
        when(access.isMember(1, 7)).thenAnswer(call -> member.get());
        when(checked.authorize(any()))
                .thenAnswer(call -> {
                    member.set(false);
                    return Optional.of(body);
                })
                .thenReturn(Optional.of(body));
        when(authorization.permits(1, result, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(true);
        assertThat(guarded.own(1, id, OpenEvidence.Piece.CITATION, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(body);

        member.set(true);
        when(authorization.permits(1, result, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(true, false, true);
        assertThat(guarded.own(1, id, OpenEvidence.Piece.CITATION, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        when(result.getItemVersion()).thenReturn("version", "changed");
        assertThat(guarded.own(1, id, OpenEvidence.Piece.CITATION, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(body);
        var quote = new EvidencePiece.Quote("QUOTE", "Text", List.of());
        var other = new EvidenceCitationDTO(
                shown.sourceKind(),
                shown.sourcePath(),
                shown.path(),
                shown.side(),
                shown.commit(),
                shown.startLine(),
                shown.endLine(),
                "Different text",
                shown.verification(),
                null);
        assertThat(guarded.inline(1, id, OpenEvidence.Piece.CITATION, 0, null, other))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(body);
        when(body.get()).thenReturn(quote);
        assertThat(guarded.inline(1, id, OpenEvidence.Piece.CITATION, 0, null, shown))
                .isEqualTo(quote);
        assertThat(guarded.own(1, id, OpenEvidence.Piece.CITATION, 0, null, false))
                .isEqualTo(quote);
    }

    @Test
    void shouldRejectMissingOversizeAndTamperedCitationsBeforeOpeningAnyContext() {
        var item = new ItemRef(1, 3, new ItemKind("test.work"), 4L, null, null);
        when(authorization.permits(1, result, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(true);
        when(items.find(1, 3)).thenReturn(Optional.of(item));
        when(adapter.supports(item.kind())).thenReturn(true);
        var stored = json.createObjectNode();
        var entry = stored.putArray("citations")
                .addObject()
                .put("sourceKind", "test.source")
                .put("sourcePath", "file")
                .put("path", "file")
                .put("startLine", 1)
                .put("endLine", 1)
                .put("quote", "Text");
        when(result.getEvidence()).thenReturn(stored);
        when(adapter.read(any())).thenAnswer(call -> {
            EvidenceReader.Request request = call.getArgument(0);
            return Objects.requireNonNull(request.citation()).quoteOnly();
        });
        assertThat(evidence.own(1, id, OpenEvidence.Piece.CITATION, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        entry.putObject("verification")
                .put("status", "VERIFIED")
                .put("quoteSha256", CanonicalDigest.sha256Hex("Text"))
                .put("itemSha256", "a".repeat(64));
        entry.put("quote", "Wrong text");
        assertThat(evidence.own(1, id, OpenEvidence.Piece.CITATION, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        entry.put("quote", "Text").put("path", "p".repeat(1025));
        assertThat(evidence.own(1, id, OpenEvidence.Piece.CITATION, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        entry.put("path", "file");
        assertThat(evidence.own(1, id, OpenEvidence.Piece.CITATION, 0, null, false))
                .isInstanceOf(EvidencePiece.Quote.class);
        assertThat(evidence.own(1, id, OpenEvidence.Piece.CITATION, 1, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
    }
}
