package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class OpenEvidenceTest {
    private final CurrentDeveloperLookup developer = mock();
    private final ResultRepository results = mock();
    private final Result result = mock();
    private final EvidenceAuthorization authorization = mock();
    private final ProductItemQuery items = mock();
    private final EvidenceReader adapter = mock();
    private final ResultComment feedback = mock();
    private final JsonMapper json = new JsonMapper();
    private final OpenEvidence evidence = new OpenEvidence(
            developer, results, mock(), authorization, items, mock(), List.of(adapter), json, feedback);
    private final UUID id = UUID.randomUUID();

    OpenEvidenceTest() {
        when(developer.currentDeveloperIdElseThrow()).thenReturn(7L);
        when(results.findShown(id, 1)).thenReturn(Optional.of(result));
        when(result.getWorkspaceId()).thenReturn(1L);
        when(result.getDeveloperId()).thenReturn(7L);
        when(result.getItemId()).thenReturn(3L);
        when(result.getItemKind()).thenReturn("test.work");
        when(result.getItemVersion()).thenReturn("version");
    }

    @Test
    void shouldRefuseOtherTenantsOtherReadersAndHistoryBeforeOpeningTheSource() {
        assertThat(evidence.own(2, id, OpenEvidence.Piece.HEADER, 0, null, false))
                .isEqualTo(EvidencePieceDTO.UNAVAILABLE);
        when(result.getDeveloperId()).thenReturn(8L);
        assertThat(evidence.own(1, id, OpenEvidence.Piece.HEADER, 0, null, false))
                .isEqualTo(EvidencePieceDTO.UNAVAILABLE);
        when(result.getDeveloperId()).thenReturn(7L);
        when(result.isMigratedHistory()).thenReturn(true);
        assertThat(evidence.own(1, id, OpenEvidence.Piece.COMMENT, 0, null, false))
                .isEqualTo(EvidencePieceDTO.UNAVAILABLE);
        verifyNoInteractions(authorization, items, adapter, feedback);
    }

    @Test
    void shouldRefuseWithheldSourcesAndAnItemFromAnotherWorkspace() {
        assertThat(evidence.own(1, id, OpenEvidence.Piece.COMMENT, 0, null, false))
                .isEqualTo(EvidencePieceDTO.UNAVAILABLE);
        verifyNoInteractions(items);
        when(authorization.permits(1, result, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(true);
        when(items.find(1, 3)).thenReturn(Optional.of(new ItemRef(2, 3, new ItemKind("test.work"), 4L, null, null)));
        assertThat(evidence.own(1, id, OpenEvidence.Piece.COMMENT, 0, null, false))
                .isEqualTo(EvidencePieceDTO.UNAVAILABLE);
        verifyNoInteractions(adapter, feedback);
    }
}
