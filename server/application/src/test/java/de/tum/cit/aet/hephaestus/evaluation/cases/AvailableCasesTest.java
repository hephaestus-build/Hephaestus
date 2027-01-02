package de.tum.cit.aet.hephaestus.evaluation.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AvailableCasesTest extends BaseUnitTest {
    @Test
    void shouldWithholdASiblingReferenceAndRecheckAccessOnEachList() {
        var access = mock(CaseRepositoryAccess.class);
        var cases = new AvailableCases(mock(), mock(), access);
        var original = reference(22);
        var sibling = reference(23);
        when(access.items(7, List.of(42L)))
                .thenReturn(Map.of(42L, original))
                .thenReturn(Map.of(42L, sibling))
                .thenReturn(Map.of());
        var page = List.of(saved(), saved());
        assertThat(cases.shown(7, page))
                .extracting(SavedCaseDTO::reference)
                .containsOnly(original.reference().reference());
        assertThat(cases.shown(7, page))
                .extracting(SavedCaseDTO::reference)
                .containsOnly(ProviderReference.UNAVAILABLE);
        assertThat(cases.shown(7, page))
                .extracting(SavedCaseDTO::reference)
                .containsOnly(ProviderReference.UNAVAILABLE);
    }

    private static ProductReferenceQuery.ReferencedItem reference(long connection) {
        var kind = DocumentEvents.DOCUMENT;
        var item = new ItemRef(7, 42, kind, connection);
        var origin = new ProviderReference.Origin(Long.toString(connection), "OUTLINE", "Outline", null);
        var source = new ProviderReference.Visible(
                "AVAILABLE",
                "101",
                kind.value(),
                origin,
                new ProviderReference.Noun("document", "documents"),
                null,
                "Private document",
                null,
                null,
                null,
                null,
                null,
                null);
        return new ProductReferenceQuery.ReferencedItem(item, new ItemRefDTO("42", kind.value(), null, null, source));
    }

    private static CaseRows.Listed saved() {
        var deps = new CaseAccess.Dependencies(
                1,
                DocumentEvents.DOCUMENT.value(),
                22L,
                List.of(),
                Set.of(),
                List.of(),
                List.of(),
                List.of(),
                Set.of(),
                Set.of(),
                List.of());
        var saved = new CaseAccess.SavedCase(
                UUID.randomUUID(), 7, 9, 42, "version", Instant.EPOCH, Instant.EPOCH.plusSeconds(60), deps);
        return new CaseRows.Listed(saved.id(), saved.capturedAt(), new SavedCaseRepository.Details(null, null), saved);
    }
}
