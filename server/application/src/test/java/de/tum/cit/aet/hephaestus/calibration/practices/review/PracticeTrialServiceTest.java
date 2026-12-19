package de.tum.cit.aet.hephaestus.calibration.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.calibration.practices.review.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.core.web.LabelDTO;
import de.tum.cit.aet.hephaestus.core.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.practices.PracticeDrafts;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewService;
import de.tum.cit.aet.hephaestus.work.integration.core.itemevent.ItemCaptureProblemAdvice;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

/** A pin that refuses the item after the trial's target check (ADR 0118, amendment of 2026-12-09). */
@Tag("unit")
class PracticeTrialServiceTest {
    private static final long WORKSPACE = 1;
    private static final long ITEM = 42;
    private static final ItemCaptureProblemAdvice ADVICE = new ItemCaptureProblemAdvice(new SimpleMeterRegistry());

    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final PracticeDrafts drafts = mock(PracticeDrafts.class);
    private final ReviewService reviews = mock(ReviewService.class);
    private final TrialTargets targets = mock(TrialTargets.class);
    private final PracticeTrialService service = new PracticeTrialService(
            items,
            drafts,
            mock(PracticeVersionRepository.class),
            reviews,
            mock(ReviewRepository.class),
            mock(ReviewPracticeRepository.class),
            mock(ReviewItemRepository.class),
            mock(WorkspaceAdminAssurance.class),
            targets,
            mock(MemberAiPreferences.class),
            mock(PersonProcessingSuppression.class),
            mock(JsonMapper.class));

    @BeforeEach
    void setUp() {
        var practice = new Practice();
        practice.setId(7L);
        when(drafts.find(WORKSPACE, "cup-return")).thenReturn(Optional.of(practice));
        when(items.require(WORKSPACE, ITEM))
                .thenReturn(new ItemRef(WORKSPACE, ITEM, new ItemKind("team.board"), 9L, null, null));
    }

    /** The team item source refuses every pin with ITEM_REMOVED, so a version that ended in between reads as ended. */
    @Test
    void shouldAnswerASubmittedVersionThatEndedBeforeItsPinAsAnEndedVersion() {
        when(targets.target(eq(WORKSPACE), eq(3L), any(), isNull(), any())).thenReturn(true);
        var ended = new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "The version is no longer available");
        when(reviews.request(any())).thenThrow(ended);

        assertThatThrownBy(() -> service.start(WORKSPACE, request(), 3))
                .isInstanceOfSatisfying(ReviewRequestRejected.class, rejected -> {
                    assertThat(rejected.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
                    assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(rejected.getBody().getDetail())
                            .isEqualTo("This version was withdrawn or has expired, so it cannot be reviewed.");
                    assertThat(rejected.getBody().getType()).isEqualTo(ProblemType.REVIEW_REFUSED.uri());
                    assertThat(rejected.getBody().getProperties())
                            .containsEntry("label", ReviewRefusal.VERSION_ENDED.label());
                })
                .hasCause(ended);
    }

    @Test
    void shouldPassOnTheCaptureFailureOfWorkThatPinsNoSubmittedVersion() {
        when(targets.target(eq(WORKSPACE), eq(3L), any(), isNull(), any())).thenReturn(false);
        var removed = new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "The pull request was deleted");
        when(reviews.request(any())).thenThrow(removed);

        assertThatThrownBy(() -> service.start(WORKSPACE, request(), 3)).isSameAs(removed);
        assertWorkUnreadable(removed, "work-unreadable.item-removed");
    }

    @Test
    void shouldPassOnAnyOtherCaptureFailureOfASubmittedVersion() {
        when(targets.target(eq(WORKSPACE), eq(3L), any(), isNull(), any())).thenReturn(true);
        var unavailable = new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "The pin failed");
        when(reviews.request(any())).thenThrow(unavailable);

        assertThatThrownBy(() -> service.start(WORKSPACE, request(), 3)).isSameAs(unavailable);
        assertWorkUnreadable(unavailable, "work-unreadable.version-unavailable");
    }

    /** The client reads a capture failure that the service passes on as work that Hephaestus cannot read. */
    private static void assertWorkUnreadable(ItemCaptureException capture, String code) {
        var answer = ADVICE.handle(capture);
        var body = Objects.requireNonNull(answer.getBody());
        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(body.getType()).isEqualTo(ProblemType.WORK_UNREADABLE.uri());
        assertThat(body.getProperties()).containsEntry("label", new LabelDTO(code, null, MentoringCopy.text(code)));
    }

    private static StartTrialRequestDTO request() {
        return new StartTrialRequestDTO("cup-return", Long.toString(ITEM), null, null, null);
    }
}
