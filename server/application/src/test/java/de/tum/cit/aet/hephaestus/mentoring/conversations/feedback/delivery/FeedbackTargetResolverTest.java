package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackNotSentException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.DeliveryTarget;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.MissingNode;

class FeedbackTargetResolverTest extends BaseUnitTest {
    private final WorkItems work = mock(WorkItems.class);
    private final FeedbackReviews reviews = mock(FeedbackReviews.class);
    private final WorkPins source = mock(WorkPins.class);
    private final StoredWorkReads stored = mock();
    private final Evidence evidence = mock(Evidence.class);
    private final FeedbackTargetResolver resolver = new FeedbackTargetResolver(work, reviews, stored, evidence);
    private final UUID reviewId = UUID.randomUUID();
    private final Feedback feedback = Feedback.builder()
            .id(UUID.randomUUID())
            .workspaceId(1)
            .developerId(5)
            .itemId(2L)
            .reviewId(reviewId)
            .body("Add a focused test.")
            .build();

    @BeforeEach
    void setUp() {
        stored(new WorkItems.Stored(2, "github.pull_request", null, null, null, null));
        when(reviews.target(1L, reviewId))
                .thenReturn(Optional.of(new DeliveryTarget(
                        2L, "v1", null, ReviewOrigin.EVENT, ReviewKind.ITEM, MissingNode.getInstance())));
        when(stored.require(any())).thenReturn(source);
    }

    @Test
    void shouldStopForWorkThatIsRemovedOrUnknownInTheWorkspace() {
        stored(new WorkItems.Stored(2, "github.pull_request", Instant.EPOCH, null, null, null));
        assertReason(() -> resolver.resolve(feedback), FeedbackStopReason.ITEM_GONE);

        stored();
        assertReason(() -> resolver.resolve(feedback), FeedbackStopReason.ITEM_GONE);
    }

    @ParameterizedTest
    @CsvSource({
        "ITEM_REMOVED,ITEM_GONE",
        "ITEM_NOT_VISIBLE,ITEM_NOT_VISIBLE",
        "CONSENT_WITHHELD,CONSENT_WITHHELD",
        "VERSION_UNAVAILABLE,REVIEWED_VERSION_CHANGED"
    })
    void shouldStopWithTheReasonTheSourceGaveNotAsGoneWork(ItemCaptureCode code, FeedbackStopReason reason) {
        when(source.pin(any(), any())).thenThrow(new ItemCaptureException(code, "Unavailable"));
        assertReason(() -> resolver.resolve(feedback), reason);
    }

    @Test
    void shouldKeepTheCommandOnTheReviewedWork() {
        command(2L, "GITHUB");
        assertThat(resolver.resolve(feedback).commandCommentId()).isEqualTo(87L);
    }

    @ParameterizedTest
    @CsvSource({"3,GITHUB", "2,GITLAB"})
    void shouldStopWhenTheCommandBelongsToAnotherItemOrProvider(long itemId, String kind) {
        command(itemId, kind);
        assertReason(() -> resolver.resolve(feedback), FeedbackStopReason.RECIPIENT_UNAVAILABLE);
    }

    @Test
    void shouldStopForAFailedPinBeforeItReadsAnInvalidCommand() {
        var answer = JsonNodeFactory.instance.objectNode().put("kind", "GITHUB").put("commentId", -1L);
        when(reviews.target(1L, reviewId))
                .thenReturn(
                        Optional.of(new DeliveryTarget(2L, "v1", null, ReviewOrigin.REQUEST, ReviewKind.ITEM, answer)));
        when(source.pin(any(), any())).thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "Unavailable"));

        assertReason(() -> resolver.resolve(feedback), FeedbackStopReason.ITEM_GONE);

        pinned(IntegrationKind.GITHUB);
        assertThatThrownBy(() -> resolver.resolve(feedback))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid review command");
    }

    @Test
    void shouldGiveThePlaceThatWorkKnowsNowInTheReviewedVersion() {
        pinned(IntegrationKind.GITLAB);
        placedAt("group/project!42", IntegrationKind.GITLAB);

        var target = resolver.resolve(feedback);
        assertThat(target.reachable())
                .isEqualTo(new CommentTarget.Place("https://gitlab.com", "group/project!42", 42L, "base", "head"));

        placedAt("group/renamed!42", IntegrationKind.GITLAB);
        assertThat(resolver.current(target).reachable().subject()).isEqualTo("group/renamed!42");
        assertThat(target.reachable().subject()).isEqualTo("group/project!42");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldHaveNoPlaceWhenTheWorkCannotBeReachedOrIsAtAnotherProvider(boolean otherProvider) {
        pinned(IntegrationKind.GITLAB);
        placedAt("group/project!42", IntegrationKind.GITLAB);
        var target = resolver.resolve(feedback);

        if (otherProvider) placedAt("group/project#42", IntegrationKind.GITHUB);
        else when(evidence.place(1, 2, "v1", null)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.current(target).reachable()).isInstanceOf(FeedbackNotSentException.class);
    }

    @Test
    void shouldRefuseAPlaceFromAnotherConnectionOnTheSameHost() {
        pinned(IntegrationKind.GITLAB);
        placedAt("group/project!42", IntegrationKind.GITLAB);
        var target = resolver.resolve(feedback);
        when(evidence.place(1, 2, "v1", null))
                .thenReturn(Optional.of(new Evidence.Place(
                        2L, "GITLAB", "https://gitlab.com", "group/project!42", 42L, "base", "head")));

        assertThatThrownBy(() -> resolver.current(target).reachable()).isInstanceOf(FeedbackNotSentException.class);
    }

    private void stored(WorkItems.Stored... rows) {
        when(work.items(1L, Set.of(2L))).thenReturn(List.of(rows));
    }

    private void placedAt(String subject, IntegrationKind provider) {
        when(evidence.place(1, 2, "v1", null))
                .thenReturn(Optional.of(
                        new Evidence.Place(1L, provider.name(), "https://gitlab.com", subject, 42L, "base", "head")));
    }

    private void command(long itemId, String kind) {
        var answer = JsonNodeFactory.instance.objectNode().put("kind", kind).put("commentId", 87L);
        when(reviews.target(1L, reviewId))
                .thenReturn(Optional.of(
                        new DeliveryTarget(itemId, "v1", null, ReviewOrigin.REQUEST, ReviewKind.ITEM, answer)));
        pinned(IntegrationKind.GITHUB);
    }

    private void pinned(IntegrationKind kind) {
        var snapshot = mock(ItemSnapshot.class);
        when(snapshot.integration()).thenReturn(new WorkspaceConnectionRef(kind, 1L, null, 1L));
        // The stub can replace one that throws, which a when() call would run.
        doReturn(snapshot).when(source).pin(any(), any());
    }

    private static void assertReason(Runnable resolve, FeedbackStopReason reason) {
        assertThatThrownBy(resolve::run)
                .isInstanceOfSatisfying(
                        FeedbackTargetResolver.TargetUnavailable.class,
                        refusal -> assertThat(refusal.reason()).isEqualTo(reason));
    }
}
