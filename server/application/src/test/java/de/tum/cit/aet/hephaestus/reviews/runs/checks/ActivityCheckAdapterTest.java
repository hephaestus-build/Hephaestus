package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkCheckDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders.Snapshot;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPersonDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.RunCheckCustody;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.ActivityAnswerRepository.Answer;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.ActivityAnswerRepository.Source;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ActivityCheckAdapterTest extends BaseUnitTest {
    private final CurrentDeveloperLookup developer = mock(CurrentDeveloperLookup.class);
    private final StandingWorkspaceAccess access = mock(StandingWorkspaceAccess.class);
    private final ActivityAnswerRepository checks = mock(ActivityAnswerRepository.class);
    private final OpenableItems work = mock(OpenableItems.class);
    private final RunCheckCustody custody = mock(RunCheckCustody.class);
    private final CheckSourceAuthorization sources = mock(CheckSourceAuthorization.class);
    private final WorkspaceAccessService roles = mock(WorkspaceAccessService.class);
    private final WorkspaceAdminAssurance assurance = mock(WorkspaceAdminAssurance.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final WorkReadAccess history = mock(WorkReadAccess.class);
    private final ProductReferenceQuery references = mock(ProductReferenceQuery.class);
    private final ActivityCheckAdapter query = new ActivityCheckAdapter(
            developer,
            access,
            checks,
            new CheckReaders(work, mock(ProductItemQuery.class), mock(RegisteredItemLabels.class), new Snapshot()),
            custody,
            sources,
            roles,
            assurance,
            reviews,
            history,
            references);

    private final UUID run = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();
    private final Review review = Review.builder()
            .workspaceId(1)
            .id(id)
            .itemId(5)
            .kind(ReviewKind.ITEM)
            .status(ReviewStatus.COMPLETE)
            .audience(ReviewAudience.OPERATIONAL)
            .build();
    private final Set<Long> stillOpen = new HashSet<>(Set.of(5L));
    private final Set<Long> throughSupplier = new HashSet<>(Set.of(5L, 6L));
    private final Map<UUID, List<Long>> receipts = Map.of(run, List.of(2L));
    private final WorkCheckDTO decision = new WorkCheckDTO(
            UUID.randomUUID(), "How clear?", "ANSWERED", null, "Some detail", "PARTLY_MET", null, null, null, "Reason");
    private final WorkCheckDTO measurement = new WorkCheckDTO(
            UUID.randomUUID(),
            "How many?",
            "ANSWERED",
            null,
            null,
            null,
            BigDecimal.ONE,
            BigDecimal.TEN,
            "tests",
            null);

    @Test
    void shouldReadNothingForAnotherReaderOrAfterMembershipEnds() {
        when(developer.currentDeveloperId()).thenReturn(Optional.of(2L));
        assertThat(query.forReader(1, 3, List.of(5L))).isEmpty();
        assertThat(query.forItem(1, 3, 5)).isEmpty();
        verifyNoInteractions(access);
        assertThat(query.forReader(1, 2, List.of(5L))).isEmpty();
        verifyNoInteractions(checks, work, custody, sources);
    }

    @Test
    void shouldOmitTheWholeReviewWhenOneResultIsWithheld() {
        var rows = List.of(answer(false, Set.of(), measurement), answer(false, Set.of(2L), decision));
        read(2, false, rows);
        when(sources.permitsAnswers(1, rows, receipts))
                .thenReturn(Set.of(measurement.checkId(), decision.checkId()))
                .thenReturn(Set.of(measurement.checkId()));
        var shown = query.forReader(1, 2, List.of(5L));
        assertThat(shown).containsOnlyKeys(5L);
        assertThat(shown.get(5L)).satisfies(outcome -> {
            assertThat(outcome.reviewId()).isEqualTo(id);
            assertThat(outcome.recordedAt()).isEqualTo(rows.getLast().recordedAt());
            assertThat(outcome.checkIds()).containsExactly(measurement.checkId(), decision.checkId());
            assertThat(outcome.aboutYou()).containsExactly(decision.checkId());
            assertThat(outcome.counts()).containsEntry("PARTLY_MET", 1).containsEntry("ANSWERED", 1);
        });
        assertThat(query.forReader(1, 2, List.of(5L))).isEmpty();
    }

    @Test
    void shouldWithholdTheOutcomeAndItsExplanationsTogetherWhenAccessChanges() {
        var rows = List.of(answer(false, Set.of(), measurement), answer(false, Set.of(2L), decision));
        read(2, false, rows);
        var detail = query.forItem(1, 2, 5).orElseThrow();
        assertThat(detail.outcome().checkIds()).containsExactly(measurement.checkId(), decision.checkId());
        assertThat(detail.checks()).containsExactly(measurement, decision);
        throughSupplier.remove(6L);
        assertThat(query.forItem(1, 2, 5)).isEmpty();
        throughSupplier.add(6L);
        throughSupplier.remove(5L);
        assertThat(query.forReader(1, 2, List.of(5L))).isEmpty();
        throughSupplier.add(5L);
        when(custody.answerAccounts(1, 2, Map.of(run, review))).thenReturn(Map.of());
        assertThat(query.forItem(1, 2, 5)).isEmpty();
    }

    @Test
    void shouldLeaveTheResultsOfColleaguesAndOfClosedWorkOutOfAList() {
        var rows = List.of(answer(false, Set.of(3L), decision));
        read(2, false, rows);
        assertThat(query.forReader(1, 2, List.of(5L))).isEmpty();
        stillOpen.remove(5L);
        read(2, false, List.of(answer(false, Set.of(), measurement)));
        assertThat(query.forReader(1, 2, List.of(5L))).isEmpty();
    }

    @Test
    void shouldRequireTheCurrentAdminGrantAndTheSameReviewAndEvidenceAsReviews() {
        var rows = List.of(answer(true, Set.of(2L), decision));
        read(3, true, rows);
        when(references.developers(1, Set.of(2L)))
                .thenReturn(Map.of(2L, new ReviewPersonDTO("2", "Sam Rivera", null, List.of())));
        var detail = query.forItem(1, 3, 5).orElseThrow();
        assertThat(detail.outcome().reviewId()).isEqualTo(id);
        assertThat(detail.outcome().checkIds()).isEmpty();
        assertThat(detail.outcome().aboutYou()).isEmpty();
        assertThat(detail.outcome().counts()).containsOnlyKeys("PARTLY_MET");
        assertThat(detail.checks()).isEmpty();
        assertThat(query.forReader(1, 3, List.of(5L))).containsEntry(5L, detail.outcome());
        when(history.permitsInHistory(review, 3)).thenReturn(false);
        assertThat(query.forItem(1, 3, 5)).isEmpty();
        when(history.permitsInHistory(review, 3)).thenReturn(true);
        when(sources.permitsAnswers(1, rows, receipts)).thenReturn(Set.of());
        assertThat(query.forReader(1, 3, List.of(5L))).isEmpty();
        when(sources.permitsAnswers(1, rows, receipts)).thenReturn(Set.of(decision.checkId()));
        when(access.mayAdminister(1, 3)).thenReturn(false);
        assertThat(query.forItem(1, 3, 5)).isEmpty();
        assertThat(query.forReader(1, 3, List.of(5L))).isEmpty();
    }

    private Answer answer(boolean staff, Set<Long> people, WorkCheckDTO check) {
        return new Answer(
                1,
                5,
                id,
                run,
                Instant.ofEpochSecond(decision.equals(check) ? 2 : 1),
                staff,
                people,
                decision.equals(check) ? Set.of(new Source(5, 11L), new Source(6, 11L)) : Set.of(new Source(5, 11L)),
                true,
                check);
    }

    private void read(long reader, boolean admin, List<Answer> rows) {
        when(developer.currentDeveloperId()).thenReturn(Optional.of(reader));
        when(access.isMember(1, reader)).thenReturn(true);
        when(roles.isAdminWithoutElevation()).thenReturn(admin);
        when(access.mayAdminister(1, reader)).thenReturn(admin);
        when(checks.latest(1, reader, Set.of(5L), admin)).thenReturn(rows);
        when(work.open(eq(1L), eq(reader), anyCollection()))
                .thenAnswer(call -> opening(call.getArgument(2), stillOpen));
        when(work.through(eq(1L), eq(reader), eq(11L), anyCollection()))
                .thenAnswer(call -> opening(call.getArgument(3), throughSupplier));
        when(reviews.findByWorkspaceIdAndIdIn(1, Set.of(id))).thenReturn(List.of(review));
        when(history.permitsInHistory(review, reader)).thenReturn(true);
        when(custody.answerAccounts(1, reader, Map.of(run, review))).thenReturn(receipts);
        when(sources.permitsAnswers(1, rows, receipts))
                .thenReturn(rows.stream().map(row -> row.check().checkId()).collect(Collectors.toSet()));
    }

    private static OpenableItems.Opening opening(Collection<Long> asked, Set<Long> allowed) {
        var opening = mock(OpenableItems.Opening.class);
        var items = Set.copyOf(asked);
        when(opening.items()).thenReturn(items);
        when(opening.recheck())
                .thenReturn(items.stream().filter(allowed::contains).collect(Collectors.toSet()));
        return opening;
    }
}
