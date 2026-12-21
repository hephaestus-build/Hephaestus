package de.tum.cit.aet.hephaestus.mentor.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.delivery.review.dto.DeliveredFeedbackPracticeDTO;
import de.tum.cit.aet.hephaestus.delivery.review.dto.DeliveredWorkFeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.delivery.review.dto.DeliveredWorkFeedbackItemDTO;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DeliveredWorkFeedbackServiceTest extends BaseUnitTest {
    final ProductItemQuery items = mock(ProductItemQuery.class);
    final ProductReferenceQuery references = mock(ProductReferenceQuery.class);
    final DeliveredWorkFeedbackRepository ledger = mock(DeliveredWorkFeedbackRepository.class);
    final CurrentDeveloperLookup developer = mock(CurrentDeveloperLookup.class);
    final ResultFactsQuery results = mock(ResultFactsQuery.class);
    final ResultVisibilityPolicy visibility = mock(ResultVisibilityPolicy.class);
    final DeliveredWorkFeedbackService service =
            new DeliveredWorkFeedbackService(items, references, ledger, developer, results, visibility);

    @Test
    void missingItemReturnsNullItemAndEmptyMetadata() {
        when(items.atUrl(1, "https://example.test/item")).thenReturn(Optional.empty());
        var dto = service.get(1, "https://example.test/item");
        assertThat(dto.item()).isNull();
        assertThat(dto.feedback()).isEmpty();
        verifyNoInteractions(ledger);
    }

    @Test
    void missingCurrentAccountReturnsItemWithoutSomeoneElsesFeedback() {
        var ref = new ItemRef(1, 7, new ItemKind("scm.pull_request"), 7L, null, null);
        when(items.atUrl(1, "https://example.test/item")).thenReturn(Optional.of(ref));
        when(references.items(1, List.of(7L))).thenReturn(Map.of(7L, item()));
        when(developer.currentDeveloperId()).thenReturn(Optional.empty());
        assertThat(service.get(1, "https://example.test/item").feedback()).isEmpty();
        verifyNoInteractions(ledger);
    }

    @Test
    void inaccessibleEvidenceOmitsPracticeMetadataButKeepsConfirmedCopy() {
        var ref = new ItemRef(1, 7, new ItemKind("scm.pull_request"), 7L, null, null);
        var id = UUID.randomUUID();
        var result = UUID.randomUUID();
        var copy = new DeliveredWorkFeedbackCopyDTO(
                UUID.randomUUID(),
                FeedbackCopyKind.SUMMARY,
                "copy",
                "https://example.test/comment",
                null,
                null,
                null,
                null,
                Instant.EPOCH);
        when(items.atUrl(1, "https://example.test/item")).thenReturn(Optional.of(ref));
        when(references.items(1, List.of(7L))).thenReturn(Map.of(7L, item()));
        when(developer.currentDeveloperId()).thenReturn(Optional.of(3L));
        when(ledger.findDelivered(1, 3, 7))
                .thenReturn(List.of(new DeliveredWorkFeedbackItemDTO(
                        id,
                        Instant.EPOCH,
                        List.of(new DeliveredFeedbackPracticeDTO("practice", "Practice")),
                        List.of(copy))));
        when(ledger.basis(1, id)).thenReturn(List.of(result));
        when(results.facts(1, List.of(result))).thenReturn(List.of());
        when(visibility.permitsHistory(eq(1L), any(), any())).thenReturn(Set.of());
        var dto = service.get(1, "https://example.test/item");
        assertThat(dto.feedback()).singleElement().satisfies(f -> {
            assertThat(f.practices()).isEmpty();
            assertThat(f.copies()).containsExactly(copy);
        });
    }

    @Test
    void permittedBasisShowsPracticesAfterOneFactsReadPerPiece() {
        var ref = new ItemRef(1, 7, new ItemKind("scm.pull_request"), 7L, null, null);
        var shown = UUID.randomUUID();
        var withheld = UUID.randomUUID();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var other = UUID.randomUUID();
        var practices = List.of(new DeliveredFeedbackPracticeDTO("practice", "Practice"));
        when(items.atUrl(1, "https://example.test/item")).thenReturn(Optional.of(ref));
        when(references.items(1, List.of(7L))).thenReturn(Map.of(7L, item()));
        when(developer.currentDeveloperId()).thenReturn(Optional.of(3L));
        when(ledger.findDelivered(1, 3, 7))
                .thenReturn(List.of(
                        new DeliveredWorkFeedbackItemDTO(shown, Instant.EPOCH, practices, List.of()),
                        new DeliveredWorkFeedbackItemDTO(withheld, Instant.EPOCH, practices, List.of())));
        when(ledger.basis(1, shown)).thenReturn(List.of(first, second));
        when(ledger.basis(1, withheld)).thenReturn(List.of(first, other));
        var firstFacts = facts(first);
        var secondFacts = facts(second);
        var otherFacts = facts(other);
        when(results.facts(1, List.of(first, second))).thenReturn(List.of(firstFacts, secondFacts));
        when(results.facts(1, List.of(first, other))).thenReturn(List.of(firstFacts, otherFacts));
        when(visibility.permitsHistory(
                        1, List.of(firstFacts, secondFacts), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of(first, second));
        when(visibility.permitsHistory(1, List.of(firstFacts, otherFacts), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of(first));

        var dto = service.get(1, "https://example.test/item");

        assertThat(dto.feedback()).hasSize(2);
        assertThat(dto.feedback().getFirst().practices()).isEqualTo(practices);
        assertThat(dto.feedback().getLast().practices()).isEmpty();
        verify(results).facts(1, List.of(first, second));
        verify(results).facts(1, List.of(first, other));
    }

    static ResultFacts facts(UUID id) {
        return new ResultFacts(
                id,
                1,
                UUID.randomUUID(),
                5,
                null,
                7,
                null,
                3L,
                ResultOutcome.NOT_MET,
                null,
                null,
                false,
                Instant.EPOCH,
                null,
                null,
                false,
                false,
                false,
                null);
    }

    ItemRefDTO item() {
        return new ItemRefDTO("7", "scm.pull_request", null, null, "Item", null, null, null, null, null);
    }
}
