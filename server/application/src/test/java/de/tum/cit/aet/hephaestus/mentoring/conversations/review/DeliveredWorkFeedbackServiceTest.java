package de.tum.cit.aet.hephaestus.mentoring.conversations.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.DeliveredFeedback;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DeliveredWorkFeedbackServiceTest extends BaseUnitTest {
    final ProductItemQuery items = mock(ProductItemQuery.class);
    final ProductReferenceQuery references = mock(ProductReferenceQuery.class);
    final DeliveredFeedback ledger = mock(DeliveredFeedback.class);
    final Practices practices = mock(Practices.class);
    final CurrentDeveloperLookup developer = mock(CurrentDeveloperLookup.class);
    final DeliveredWorkFeedbackService service =
            new DeliveredWorkFeedbackService(items, references, ledger, practices, developer);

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
        var ref = new ItemRef(1, 7, new ItemKind("github.pull_request"), null);
        when(items.atUrl(1, "https://example.test/item")).thenReturn(Optional.of(ref));
        when(references.items(1, List.of(7L))).thenReturn(Map.of(7L, item()));
        when(developer.currentDeveloperId()).thenReturn(Optional.empty());
        var dto = service.get(1, "https://example.test/item");
        assertThat(dto.feedback()).isEmpty();
        assertThat(dto.item())
                .as("the answer for work that the person may not open is the answer for unknown work")
                .isNull();
        verify(items).requireToolAnswers(1, "https://example.test/item");
        verifyNoInteractions(ledger);
    }

    ItemRefDTO item() {
        return new ItemRefDTO("7", "github.pull_request", null, null, ProviderReference.UNAVAILABLE);
    }
}
