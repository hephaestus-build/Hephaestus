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
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class OpenEvidenceTest {
    private static final CitationProof VERIFIED =
            new CitationProof(CitationVerificationStatus.VERIFIED, "a".repeat(64), CanonicalDigest.sha256Hex("Text"));

    private final CurrentDeveloperLookup developer = mock();
    private final StandingWorkspaceAccess access = mock();
    private final ResultReaderRepository results = mock();
    private final Result result = mock();
    private final ResultProofMapper proofs = mock();
    private final EvidenceAuthorization authorization = mock();
    private final ProductItemQuery items = mock();
    private final EvidenceReader.Local adapter = mock();
    private final ResultComment feedback = mock();
    private final JsonMapper json = new JsonMapper();
    private final OpenEvidence evidence = new OpenEvidence(
            developer,
            access,
            results,
            proofs,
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
        when(results.find(1, id, 7)).thenReturn(Optional.of(result));
        when(result.getId()).thenReturn(id);
        when(result.getWorkspaceId()).thenReturn(1L);
        when(result.getReviewId()).thenReturn(UUID.randomUUID());
        when(result.getAboutAccountId()).thenReturn(7L);
        when(result.getItemId()).thenReturn(3L);
        when(result.getItemKind()).thenReturn("test.work");
        when(result.getRevision()).thenReturn("version");
    }

    @Test
    void shouldRefuseOtherTenantsOtherReadersAndHistoryBeforeOpeningTheSource() {
        assertThat(evidence.own(2, id, OpenEvidence.Piece.HEADER, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        when(result.getAboutAccountId()).thenReturn(8L);
        assertThat(evidence.own(1, id, OpenEvidence.Piece.HEADER, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        when(result.getAboutAccountId()).thenReturn(7L);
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
        when(items.find(1, 3)).thenReturn(Optional.of(new ItemRef(2, 3, new ItemKind("test.work"), 4L, null)));
        assertThat(evidence.own(1, id, OpenEvidence.Piece.COMMENT, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(adapter, feedback);
    }

    @Test
    void shouldRecheckMembershipResultAndVersionAfterAnIndependentReaderCheck() {
        var item = new ItemRef(1, 3, new ItemKind("test.work"), 4L, null);
        EvidenceReader.Checked checked = mock();
        Supplier<EvidencePiece> body = mock();
        var guarded = new OpenEvidence(
                developer,
                access,
                results,
                proofs,
                authorization,
                items,
                mock(),
                List.of(checked),
                json,
                feedback,
                new OpenEvidence.Snapshot());
        when(items.find(1, 3)).thenReturn(Optional.of(item));
        when(checked.supports(item.kind())).thenReturn(true);
        var stored = quote("file", "Text", VERIFIED);
        cites(stored);
        var shown = json.convertValue(stored, EvidenceCitationDTO.class);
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
        when(result.getRevision()).thenReturn("version", "changed");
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
                null,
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
        var item = new ItemRef(1, 3, new ItemKind("test.work"), 4L, null);
        when(authorization.permits(1, result, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(true);
        when(items.find(1, 3)).thenReturn(Optional.of(item));
        when(adapter.supports(item.kind())).thenReturn(true);
        cites(quote("file", "Text", null));
        when(adapter.read(any())).thenAnswer(call -> {
            EvidenceReader.Request request = call.getArgument(0);
            return Objects.requireNonNull(request.citation()).quoteOnly();
        });
        assertThat(evidence.own(1, id, OpenEvidence.Piece.CITATION, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        cites(quote("file", "Wrong text", VERIFIED));
        assertThat(evidence.own(1, id, OpenEvidence.Piece.CITATION, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        cites(quote("p".repeat(1025), "Text", VERIFIED));
        assertThat(evidence.own(1, id, OpenEvidence.Piece.CITATION, 0, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
        cites(quote("file", "Text", VERIFIED));
        assertThat(evidence.own(1, id, OpenEvidence.Piece.CITATION, 0, null, false))
                .isInstanceOf(EvidencePiece.Quote.class);
        assertThat(evidence.own(1, id, OpenEvidence.Piece.CITATION, 1, null, false))
                .isEqualTo(EvidencePiece.UNAVAILABLE);
    }

    /** The stored quotes of the result are {@code quote} alone. */
    private void cites(EvidenceCitation quote) {
        when(proofs.quotes(1, List.of(result)))
                .thenReturn(Map.of(
                        id,
                        new ResultProofMapper.Quotes(
                                new ResultEvidence(List.of(quote), null, null, List.of()), null, Map.of(), true)));
    }

    private static EvidenceCitation quote(String path, String text, @Nullable CitationProof proof) {
        return new EvidenceCitation(
                new SourceKind("test.source"),
                "file",
                path,
                null,
                null,
                1,
                1,
                text,
                proof,
                null,
                null,
                null,
                null,
                3L,
                null);
    }
}
