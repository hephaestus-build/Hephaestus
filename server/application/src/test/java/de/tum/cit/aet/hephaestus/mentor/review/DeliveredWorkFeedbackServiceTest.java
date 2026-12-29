package de.tum.cit.aet.hephaestus.mentor.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.DeliveredFeedbackPracticeDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.DeliveredWorkFeedbackItemDTO;
import de.tum.cit.aet.hephaestus.mentor.review.DeliveredWorkFeedbackRepository.BasisRow;
import de.tum.cit.aet.hephaestus.mentor.review.DeliveredWorkFeedbackRepository.DeliveredRow;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.practices.version.PracticeContractFixtures;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DeliveredWorkFeedbackServiceTest extends BaseUnitTest {
    final ProductItemQuery items = mock(ProductItemQuery.class);
    final ProductReferenceQuery references = mock(ProductReferenceQuery.class);
    final DeliveredWorkFeedbackRepository ledger = mock(DeliveredWorkFeedbackRepository.class);
    final Practices practices = mock(Practices.class);
    final CurrentDeveloperLookup developer = mock(CurrentDeveloperLookup.class);
    final ResultFactsQuery results = mock(ResultFactsQuery.class);
    final ResultVisibilityPolicy visibility = mock(ResultVisibilityPolicy.class);
    final DeliveredWorkFeedbackService service =
            new DeliveredWorkFeedbackService(items, references, ledger, practices, developer, results, visibility);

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
    void shouldNameThePracticesOfAPieceOnlyWhenEveryResultBehindItMayBeShown() {
        var ref = new ItemRef(1, 7, new ItemKind("scm.pull_request"), 7L, null, null);
        var shown = mock(DeliveredRow.class);
        var withheld = mock(DeliveredRow.class);
        var shownId = UUID.randomUUID();
        var withheldId = UUID.randomUUID();
        when(shown.getId()).thenReturn(shownId);
        when(withheld.getId()).thenReturn(withheldId);
        when(shown.getDeliveredAt()).thenReturn(Instant.EPOCH);
        when(withheld.getDeliveredAt()).thenReturn(Instant.EPOCH);
        var pieces = List.of(shown, withheld);
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var other = UUID.randomUUID();
        // Rows as the database can give them: not in the order of the slugs, and one version behind two results.
        var basis = List.of(
                basis(shownId, first, 12L),
                basis(shownId, second, 11L),
                basis(withheldId, first, 12L),
                basis(withheldId, other, 13L));
        var tests = PracticeContractFixtures.version(11L, 1, "Focused tests", null);
        var title = PracticeContractFixtures.version(12L, 1, "Clear title", null);
        var hidden = PracticeContractFixtures.version(13L, 1, "Small change", null);
        var bySlug = new LinkedHashMap<Long, VersionFacts>();
        for (var version : List.of(tests, title, hidden)) bySlug.put(version.id(), version);
        when(items.atUrl(1, "https://example.test/item")).thenReturn(Optional.of(ref));
        when(references.items(1, List.of(7L))).thenReturn(Map.of(7L, item()));
        when(developer.currentDeveloperId()).thenReturn(Optional.of(3L));
        when(ledger.delivered(1, 3, 7)).thenReturn(pieces);
        when(ledger.basis(1, List.of(shownId, withheldId))).thenReturn(basis);
        var facts = List.of(facts(first), facts(second), facts(other));
        when(results.facts(1, List.of(first, second, other))).thenReturn(facts);
        when(visibility.permitsHistory(1, facts, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of(first, second));
        when(practices.versions(1, Set.of(11L, 12L, 13L))).thenReturn(bySlug);

        assertThat(service.get(1, "https://example.test/item").feedback())
                .containsExactly(
                        new DeliveredWorkFeedbackItemDTO(
                                shownId, Instant.EPOCH, List.of(named(tests), named(title)), List.of()),
                        new DeliveredWorkFeedbackItemDTO(withheldId, Instant.EPOCH, List.of(), List.of()));
    }

    private static DeliveredFeedbackPracticeDTO named(VersionFacts version) {
        return new DeliveredFeedbackPracticeDTO(version.practiceSlug(), Objects.requireNonNull(version.title()));
    }

    private static BasisRow basis(UUID feedback, UUID result, long version) {
        var row = mock(BasisRow.class);
        when(row.getFeedbackId()).thenReturn(feedback);
        when(row.getResultId()).thenReturn(result);
        when(row.getVersionId()).thenReturn(version);
        return row;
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
                null);
    }

    ItemRefDTO item() {
        return new ItemRefDTO("7", "scm.pull_request", null, null, ProviderReference.UNAVAILABLE);
    }
}
