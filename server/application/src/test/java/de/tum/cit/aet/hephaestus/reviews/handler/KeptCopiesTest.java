package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CopyContents;
import de.tum.cit.aet.hephaestus.reviews.context.KeptCopy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStartCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessDecision;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReport;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceReadinessCheck;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;

/** When a new attempt goes on with the copy of an earlier one: each check alone sends it to a new capture. */
class KeptCopiesTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-10-14T10:00:00Z");
    private static final int WORK_SECONDS = 600;
    private static final UUID COPY_ID = UUID.randomUUID();
    private static final Instant LAST_USE = NOW.plusSeconds(WORK_SECONDS).plus(SandboxLayout.GATEWAY_GRACE);
    private static final PersonCopyIdentity WRITER =
            new PersonCopyIdentity("GITLAB", "https://gitlab.example", "42", null);

    private final EvidenceReceipts receipts = mock(EvidenceReceipts.class);
    private final AttemptInputs inputs = mock(AttemptInputs.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final PersonAiChoices choices = mock(PersonAiChoices.class);
    private final ReviewStepQuery journal = mock(ReviewStepQuery.class);
    private final KeptCopies kept = new KeptCopies(
            receipts,
            inputs,
            assignments,
            choices,
            RuntimeReviewTestData.models(WORK_SECONDS),
            journal,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private final ReviewJob job = RuntimeReviewTestData.job();
    private final ReviewAssignmentSnapshot open = RuntimeReviewTestData.assignment(5L, null);
    private final CapturedInputs captured = captured(open.practiceSlug());

    @BeforeEach
    void aUsableCopy() {
        copy(LAST_USE.plusSeconds(1), Set.of(open.practice().practiceId()));
        when(inputs.captured(job)).thenReturn(Optional.of(captured));
        when(assignments.startCurrentness(any(), anyString())).thenReturn(PracticeStartCheck.current());
    }

    @Test
    void shouldGoOnWithTheCopyWhenEveryOpenPracticeMayStillBeCheckedOnIt() {
        assertThat(kept.usable(job, List.of(open)))
                .hasValueSatisfying(found -> assertThat(found.inputs()).isEqualTo(captured));
    }

    @Test
    void keepsTheSavedAnswersCopyWhenTheSourceHasSinceMoved() {
        when(assignments.hasSavedResults(job)).thenReturn(true);
        when(assignments.startCurrentness(job, open.practiceSlug()))
                .thenThrow(new AssertionError("This result belongs to the captured version"));

        assertThat(kept.usable(job, List.of(open)))
                .hasValueSatisfying(found -> assertThat(found.inputs()).isEqualTo(captured));
    }

    @Test
    void recapturesWhenTheCopyHasNoInputs() {
        when(inputs.captured(job)).thenReturn(Optional.empty());

        assertCapturedAgain();
    }

    @Test
    void shouldKeepTheJournalAnswersCopyBeforeAnyPracticeHasSaved() {
        ReflectionTestUtils.setField(job, "evidenceCopyId", COPY_ID);
        when(journal.hasKeptAnswer(job.getWorkspaceId(), job.getId(), COPY_ID)).thenReturn(true);

        assertThat(kept.usable(job, List.of(open))).isPresent();

        verify(assignments, never()).syncSources(any(), anyString());
    }

    /** The recorded files go at the expiry, and until its last gateway request the attempt can need them on another server. */
    @Test
    void shouldCaptureAgainWhenTheCopyExpiresBeforeTheAttemptMustHaveReturnedItsResult() {
        copy(LAST_USE.minusSeconds(1), Set.of(open.practice().practiceId()));

        assertCapturedAgain();
    }

    @Test
    void shouldCaptureAgainWhenAnOpenPracticeWasNotCheckedOnTheCopy() {
        copy(LAST_USE.plusSeconds(1), Set.of());

        assertCapturedAgain();
    }

    @Test
    void shouldCaptureAgainWhenTheReceiptNoLongerVouches() {
        when(receipts.currentCopy(job)).thenReturn(Optional.empty());

        assertCapturedAgain();
    }

    @Test
    void shouldCaptureAgainWhenTheRecordedFilesAreNotTheCompleteCopy() {
        when(inputs.captured(job))
                .thenThrow(new CheckoutUnverifiedException(
                        CheckoutUnverifiedException.Reason.MISMATCH, "The recorded files are not the complete copy"));

        assertCapturedAgain();
    }

    @Test
    void shouldCaptureAgainWhenTheCopyDoesNotSayWhetherAnOpenPracticeRuns() {
        when(inputs.captured(job)).thenReturn(Optional.of(captured("another-practice")));

        assertCapturedAgain();
    }

    @Test
    void shouldCaptureAgainWhenAWriterInTheCopyRefusesAi() {
        when(choices.anyRefusesAi(List.of(WRITER))).thenReturn(true);

        assertCapturedAgain();
    }

    @Test
    void shouldCaptureAgainWhenTheSourcesCannotBeCompared() {
        doThrow(new ResourceAccessException("no answer")).when(assignments).syncSources(job, open.practiceSlug());

        assertCapturedAgain();
    }

    @ParameterizedTest
    @EnumSource(value = Currentness.class, names = "CURRENT", mode = EnumSource.Mode.EXCLUDE)
    void shouldCaptureAgainWhenAnUnansweredCopyIsNotCurrent(Currentness currentness) {
        ReflectionTestUtils.setField(job, "evidenceCopyId", COPY_ID);
        when(journal.hasKeptAnswer(job.getWorkspaceId(), job.getId(), COPY_ID)).thenReturn(false);
        when(assignments.startCurrentness(job, open.practiceSlug()))
                .thenReturn(new PracticeStartCheck(currentness, "unread"));

        assertCapturedAgain();
    }

    /** The folder holds the sources of the ended practice too, and the open one would get them. */
    @ParameterizedTest
    @EnumSource(value = Currentness.class, names = "CURRENT", mode = EnumSource.Mode.EXCLUDE)
    void shouldCaptureAgainWhenASourceThatOnlyAnEndedPracticeReadIsNotCurrent(Currentness currentness) {
        when(inputs.captured(job)).thenReturn(Optional.of(captured(open.practiceSlug(), "ended-practice")));
        assertThat(kept.usable(job, List.of(open))).isPresent();

        when(assignments.startCurrentness(job, "ended-practice"))
                .thenReturn(new PracticeStartCheck(currentness, "unread"));

        assertCapturedAgain();
    }

    /** The attempt waits: a new capture would read the same tool. */
    @Test
    void shouldNotCaptureAgainWhileTheProviderPausesTheTool() {
        when(assignments.startCurrentness(job, open.practiceSlug()))
                .thenThrow(new CheckoutUnverifiedException(
                        CheckoutUnverifiedException.Reason.UNAVAILABLE, "The provider paused access to the tool"));

        assertThatThrownBy(() -> kept.usable(job, List.of(open))).isInstanceOf(CheckoutUnverifiedException.class);
    }

    private void assertCapturedAgain() {
        assertThat(kept.usable(job, List.of(open))).isEmpty();
    }

    private void copy(Instant expiresAt, Set<Long> practices) {
        when(receipts.currentCopy(job))
                .thenReturn(Optional.of(new KeptCopy(
                        COPY_ID,
                        new CopyContents("c".repeat(64), Set.of(), expiresAt, List.of(), Map.of(), Map.of()),
                        List.of(WRITER),
                        practices)));
    }

    static CapturedInputs captured(String... practiceSlugs) {
        return new CapturedInputs(
                null,
                Map.of(),
                NOW,
                new AutomatedReviewReadinessReport(
                        new SourceContractVersion("3.4.0"),
                        "a".repeat(64),
                        "docs.document",
                        NOW,
                        NOW,
                        Stream.of(practiceSlugs)
                                .map(practiceSlug -> new AutomatedReviewReadinessDecision(
                                        practiceSlug,
                                        NOW,
                                        true,
                                        List.of(),
                                        List.of(new SourceReadinessCheck(
                                                new SourceKind("docs.document.core"),
                                                new SourceContractVersion("3.4.0"),
                                                NOW,
                                                NOW,
                                                true,
                                                List.of()))))
                                .toList(),
                        Map.of()),
                null);
    }
}
