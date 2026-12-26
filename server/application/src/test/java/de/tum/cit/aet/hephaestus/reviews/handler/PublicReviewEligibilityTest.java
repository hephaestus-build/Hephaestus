package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AnsweredProblems;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PublicReviewEligibilityTest {
    private static final UUID REVIEW_ID = UUID.randomUUID();
    private static final ItemRef ITEM = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 3L, null, null);

    private final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    private final ItemDescriptorRegistry catalog = mock(ItemDescriptorRegistry.class);
    private final ItemDescriptor descriptor = mock(ItemDescriptor.class);
    private final FeedbackModeQuery modes = mock(FeedbackModeQuery.class);
    private final StoppedPractices stoppedPractices = mock(StoppedPractices.class);
    private final PublicReviewEligibility eligibility =
            new PublicReviewEligibility(reviews, catalog, modes, stoppedPractices, mock(AnsweredProblems.class));

    @Test
    void shouldPublishOnlyPinnedAuthorResultsWithProviderCopySupport() {
        review(pinned(10, 4, AboutRole.AUTHOR), pinned(11, 5, AboutRole.REVIEWER));
        when(modes.effectivePlaces(anyLong(), any()))
                .thenReturn(Map.of(
                        10L,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC),
                        11L,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC)));
        var author = admitted(10, 4, 2, 6L);
        var reviewer = admitted(11, 5, 2, 7L);
        var unpinned = admitted(10, 99, 2, 6L);
        var wrongItem = admitted(10, 4, 99, 6L);
        var nobody = admitted(10, 4, 2, null);
        assertThat(eligibility.publicResultIds(job(), List.of(author, reviewer, unpinned, wrongItem, nobody)))
                .containsExactly(author.id());
        when(descriptor.copyCapabilities()).thenReturn(Set.of());
        assertThat(eligibility.publicResultIds(job(), List.of(author, reviewer)))
                .isEmpty();
    }

    /**
     * A result that every other rule lets reach the work, but that names no linked author, is the one the work place
     * withholds for its missing author. A result that another rule keeps private, such as an Off practice or a work
     * copy turned off, is not.
     */
    @Test
    void shouldNameTheResultsThatOnlyTheirMissingLinkedAuthorKeepsPrivate() {
        review(pinned(10, 4, AboutRole.AUTHOR), pinned(11, 5, AboutRole.AUTHOR), pinned(12, 6, AboutRole.AUTHOR));
        when(modes.effectivePlaces(anyLong(), any()))
                .thenReturn(Map.of(
                        10L,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC),
                        11L,
                        FeedbackPlaces.of(FeedbackMode.OFF),
                        12L,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC, false)));
        var linked = admitted(10, 4, 2, 6L);
        var unlinked = admitted(10, 4, 2, null);
        var unlinkedOff = admitted(11, 5, 2, null);
        var unlinkedWorkCopyOff = admitted(12, 6, 2, null);
        var unlinkedOtherItem = admitted(10, 4, 99, null);

        var results = List.of(linked, unlinked, unlinkedOff, unlinkedWorkCopyOff, unlinkedOtherItem);
        assertThat(eligibility.unlinkedAuthorResultIds(job(), results)).containsExactly(unlinked.id());
        assertThat(eligibility.publicResultIds(job(), results)).containsExactly(linked.id());
    }

    // OFF stops public feedback only; the result itself stays admitted for private destinations.
    @Test
    void shouldKeepResultsOfAnOffPracticeOutOfPublicFeedback() {
        review(
                pinned(10, 4, AboutRole.AUTHOR),
                pinned(11, 5, AboutRole.AUTHOR),
                pinned(12, 6, AboutRole.AUTHOR),
                pinned(13, 7, AboutRole.AUTHOR));
        var onRequest = admitted(10, 4, 2, 6L);
        var automatic = admitted(11, 5, 2, 6L);
        var off = admitted(12, 6, 2, 6L);
        var unresolved = admitted(13, 7, 2, 6L);
        when(modes.effectivePlaces(1, List.of(10L, 11L, 12L, 13L)))
                .thenReturn(Map.of(
                        10L,
                        FeedbackPlaces.of(FeedbackMode.ON_REQUEST),
                        11L,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC),
                        12L,
                        FeedbackPlaces.of(FeedbackMode.OFF)));

        assertThat(eligibility.publicResultIds(job(), List.of(onRequest, automatic, off, unresolved)))
                .containsExactly(automatic.id());
    }

    // A work copy turned off for the scope keeps the result recorded and in private feedback, never on the work.
    @Test
    void shouldKeepResultsOfAPracticeWithTheWorkCopyOffOutOfPublicFeedback() {
        review(pinned(10, 4, AboutRole.AUTHOR), pinned(11, 5, AboutRole.AUTHOR));
        var workCopyOff = admitted(10, 4, 2, 6L);
        var workCopyOn = admitted(11, 5, 2, 6L);
        when(modes.effectivePlaces(1, List.of(10L, 11L)))
                .thenReturn(Map.of(
                        10L,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC, false),
                        11L,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC, true)));

        assertThat(eligibility.publicResultIds(job(), List.of(workCopyOff, workCopyOn)))
                .containsExactly(workCopyOn.id());
    }

    /** The feedback gate refuses a piece that rests on such a practice, so its result must not join another's piece. */
    @Test
    void shouldKeepResultsOfAPracticeThatWasStoppedAndResumedSinceTheRequestOutOfPublicFeedback() {
        review(pinned(10, 4, AboutRole.AUTHOR), pinned(11, 5, AboutRole.AUTHOR));
        var stopped = admitted(10, 4, 2, 6L);
        var active = admitted(11, 5, 2, 6L);
        when(modes.effectivePlaces(1, List.of(10L, 11L)))
                .thenReturn(Map.of(
                        10L,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC),
                        11L,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC)));
        when(stoppedPractices.ofReview(1, REVIEW_ID)).thenReturn(Set.of(10L));

        assertThat(eligibility.publicResultIds(job(), List.of(stopped, active))).containsExactly(active.id());
        assertThat(eligibility.placeWithheldResultIds(job(), List.of(stopped, active)))
                .containsExactly(stopped.id());
    }

    private void review(PinnedPractice... practices) {
        when(reviews.find(1, REVIEW_ID))
                .thenReturn(Optional.of(new ReviewSnapshot(
                        REVIEW_ID,
                        1,
                        ITEM,
                        ReviewKind.ITEM,
                        new ItemVersion("v", null),
                        ReviewOrigin.EVENT,
                        0,
                        List.of(practices))));
        when(catalog.descriptorFor(ITEM.kind())).thenReturn(Optional.of(descriptor));
        when(descriptor.copyCapabilities()).thenReturn(Set.of(CopyCapability.SUMMARY));
    }

    private static PinnedPractice pinned(long practiceId, long versionId, AboutRole about) {
        var definition = mock(PracticeDefinition.class);
        when(definition.about()).thenReturn(about);
        return new PinnedPractice(
                practiceId,
                versionId,
                definition,
                "practice-" + practiceId,
                mock(ReviewMethod.class),
                PracticeLevel.ITEM);
    }

    private static ReviewJob job() {
        var job = TestEntities.reviewJob();
        job.setReviewId(REVIEW_ID);
        job.setWorkspaceId(1L);
        return job;
    }

    private static AdmittedResultSnapshot admitted(
            long practiceId, long versionId, long itemId, @Nullable Long developerId) {
        var candidate = mock(ResultCandidate.class);
        when(candidate.practiceId()).thenReturn(practiceId);
        when(candidate.practiceVersionId()).thenReturn(versionId);
        when(candidate.itemId()).thenReturn(itemId);
        when(candidate.developerId()).thenReturn(developerId);
        return new AdmittedResultSnapshot(UUID.randomUUID(), candidate, List.of());
    }
}
