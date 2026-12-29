package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.ReviewSourceNotReadyException;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.work.context.EvidenceCollectionException;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.stream.Stream;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.api.errors.TransportException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.transaction.CannotCreateTransactionException;

@Tag("unit")
class PreparationFailureTest {
    @Test
    void shouldIdentifyAnExpiredCopyWithoutDisclosingItsContents() {
        var failure = PreparationFailure.of(
                PreparationFailure.Stage.INPUTS,
                new CheckoutUnverifiedException(CheckoutUnverifiedException.Reason.COPY_EXPIRED, "private"));
        assertThat(failure.diagnosis(1))
                .contains("COPY_EXPIRED", "CHECKOUT_UNVERIFIED")
                .doesNotContain("private");
        assertThat(failure.message()).contains("expired").doesNotContain("private");
    }

    static Stream<Arguments> failures() {
        return Stream.of(
                Arguments.of(new ReviewSourceNotReadyException("pending"), PreparationFailure.Kind.SOURCE_NOT_READY),
                Arguments.of(new IOException("file"), PreparationFailure.Kind.IO),
                Arguments.of(
                        new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "private"),
                        PreparationFailure.Kind.SOURCE_CAPTURE),
                Arguments.of(new UncheckedIOException(new IOException("file")), PreparationFailure.Kind.IO),
                Arguments.of(new DataIntegrityViolationException("constraint"), PreparationFailure.Kind.DATABASE),
                Arguments.of(new CannotCreateTransactionException("database"), PreparationFailure.Kind.DATABASE),
                Arguments.of(new JobPreparationException("metadata"), PreparationFailure.Kind.INPUT_PREPARATION),
                Arguments.of(new IllegalStateException("unknown"), PreparationFailure.Kind.UNKNOWN),
                Arguments.of(
                        new JGitInternalException("lock", new IOException("config.lock")),
                        PreparationFailure.Kind.REPOSITORY),
                Arguments.of(
                        new JobPreparationException("checkout", new TransportException("fetch")),
                        PreparationFailure.Kind.REPOSITORY),
                Arguments.of(
                        new JobPreparationException("folder", new UncheckedIOException(new IOException("file"))),
                        PreparationFailure.Kind.IO),
                Arguments.of(
                        new JobPreparationException(
                                "required",
                                new EvidenceCollectionException(
                                        "collection", new DataIntegrityViolationException("constraint"))),
                        PreparationFailure.Kind.DATABASE),
                Arguments.of(
                        new JobPreparationException("wrapper", new ReviewSourceNotReadyException("pending")),
                        PreparationFailure.Kind.SOURCE_NOT_READY),
                Arguments.of(
                        new JobPreparationException(
                                "wrapper", new RuntimeException("unclassified", new IOException("buried"))),
                        PreparationFailure.Kind.INPUT_PREPARATION),
                Arguments.of(
                        new RuntimeException("unclassified", new IOException("buried")),
                        PreparationFailure.Kind.UNKNOWN),
                Arguments.of(new EvidenceCollectionException("unknown", null), PreparationFailure.Kind.UNKNOWN));
    }

    /** ADR 0125 decision 1: a log line that names a review never tells that a consent is not in place. */
    @Test
    void shouldShowAWithheldConsentAsWorkThatThisServerMayNotRead() {
        var consent = PreparationFailure.of(
                PreparationFailure.Stage.INPUTS,
                new JobPreparationException(
                        JobPreparationException.Reason.CONSENT_WITHHELD,
                        "consent",
                        new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "consent")));
        var notVisible = PreparationFailure.of(
                PreparationFailure.Stage.INPUTS,
                new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "connection"));

        assertThat(consent.shownToStaff()).isEqualTo(notVisible.shownToStaff());
        assertThat(consent.shownToStaff().toString()).doesNotContainIgnoringCase("consent");
        assertThat(consent.captureCode()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD);
    }

    @Test
    void shouldShowEveryOtherFailureAsItIs() {
        var failure = PreparationFailure.of(
                PreparationFailure.Stage.INPUTS, new ItemCaptureException(ItemCaptureCode.SOURCE_TOO_LARGE, "large"));

        assertThat(failure.shownToStaff()).isSameAs(failure);
    }

    @ParameterizedTest
    @MethodSource("failures")
    void shouldPreserveKnownTypesOnlyThroughPreparationWrappers(Throwable failure, PreparationFailure.Kind kind) {
        var diagnosis = PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure);
        assertThat(diagnosis.stage()).isEqualTo(PreparationFailure.Stage.INPUTS);
        assertThat(diagnosis.kind()).isEqualTo(kind);
    }

    @Test
    void shouldStopWhenKnownWrappersHaveACycle() {
        var first = new JobPreparationException("first");
        var second = new JobPreparationException("second", first);
        first.initCause(second);
        assertThat(PreparationFailure.of(PreparationFailure.Stage.INPUTS, first).kind())
                .isEqualTo(PreparationFailure.Kind.INPUT_PREPARATION);
        assertThat(PreparationFailure.of(PreparationFailure.Stage.INPUTS, first).exceptionTypes())
                .containsExactly(JobPreparationException.class.getName(), JobPreparationException.class.getName());
    }

    @Test
    void shouldClassifyAnUnavailablePinnedRangeWithoutReadingTheMessage() {
        var failure = PreparationFailure.of(
                PreparationFailure.Stage.INPUTS,
                new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "secret"));
        assertThat(failure.kind()).isEqualTo(PreparationFailure.Kind.SOURCE_CAPTURE);
        assertThat(failure.reason()).isEqualTo(JobPreparationException.Reason.REVIEW_RANGE_UNAVAILABLE);
        assertThat(failure.exceptionTypes()).containsExactly(ItemCaptureException.class.getName());
    }

    @Test
    void shouldNameAConsentRefusalAsConsentAndNotAsAuthorityThatIsUnavailable() {
        var refusal = new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "private");

        var direct = PreparationFailure.of(PreparationFailure.Stage.INPUTS, refusal);
        var wrapped =
                PreparationFailure.of(PreparationFailure.Stage.INPUTS, new JobPreparationException("wrapped", refusal));

        assertThat(direct.kind()).isEqualTo(PreparationFailure.Kind.SOURCE_CAPTURE);
        assertThat(direct.reason()).isEqualTo(JobPreparationException.Reason.CONSENT_WITHHELD);
        assertThat(wrapped.reason()).isEqualTo(JobPreparationException.Reason.CONSENT_WITHHELD);
    }

    @Test
    void shouldStopASourceOverItsCaptureLimitWithoutAnotherAttempt() {
        var tooLarge = new ItemCaptureException(ItemCaptureCode.SOURCE_TOO_LARGE, "private path");
        var failed = new ItemCaptureException(ItemCaptureCode.CAPTURE_FAILED, "private path");

        var failure = PreparationFailure.of(PreparationFailure.Stage.INPUTS, tooLarge);

        assertThat(failure.kind()).isEqualTo(PreparationFailure.Kind.SOURCE_CAPTURE);
        assertThat(failure.reason()).isEqualTo(JobPreparationException.Reason.REQUIRED_SOURCE_TOO_LARGE);
        assertThat(failure.captureCode()).isEqualTo(ItemCaptureCode.SOURCE_TOO_LARGE);
        assertThat(ReviewAttemptResults.isRetryablePreparation(tooLarge))
                .as("the same commits have the same size on every attempt")
                .isFalse();
        assertThat(ReviewAttemptResults.isRetryablePreparation(failed)).isTrue();
    }

    @Test
    void shouldIgnoreSuppressedCleanupCauses() {
        var failure = new JobPreparationException("primary");
        failure.addSuppressed(new IOException("cleanup"));
        assertThat(PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure)
                        .kind())
                .isEqualTo(PreparationFailure.Kind.INPUT_PREPARATION);
    }

    @Test
    void shouldKeepTheSourceOwnedReasonAlongsideAFileOrDatabaseCause() {
        String privateText = "token=private path=/private/student/repository";
        var io = new JobPreparationException(
                JobPreparationException.Reason.WORKSPACE_RENDERING_FAILED,
                privateText,
                new UncheckedIOException(new IOException(privateText)));
        var database = new JobPreparationException(
                JobPreparationException.Reason.REQUIRED_SOURCE_COLLECTION_FAILED,
                privateText,
                new EvidenceCollectionException(privateText, new DataIntegrityViolationException(privateText)));

        var ioFailure = PreparationFailure.of(PreparationFailure.Stage.INPUTS, io);
        var databaseFailure = PreparationFailure.of(PreparationFailure.Stage.INPUTS, database);

        assertThat(ioFailure.kind()).isEqualTo(PreparationFailure.Kind.IO);
        assertThat(ioFailure.reason()).isEqualTo(JobPreparationException.Reason.WORKSPACE_RENDERING_FAILED);
        assertThat(databaseFailure.kind()).isEqualTo(PreparationFailure.Kind.DATABASE);
        assertThat(databaseFailure.reason())
                .isEqualTo(JobPreparationException.Reason.REQUIRED_SOURCE_COLLECTION_FAILED);
        assertThat(io.getCause()).isInstanceOf(UncheckedIOException.class);
        assertThat(database.getCause()).isInstanceOf(EvidenceCollectionException.class);
        assertThat(ioFailure.message()).doesNotContain(privateText);
        assertThat(databaseFailure.message()).doesNotContain(privateText);
        assertThat(ReviewAttemptResults.isRetryable(io)).isFalse();
        assertThat(ReviewAttemptResults.isRetryable(database)).isFalse();
    }

    @Test
    void shouldRequeueAnAttemptThatWaitedTooLongForALockBeforeOrAfterExecutionStarted() {
        var lockTimeout = new CannotAcquireLockException("canceling statement due to lock timeout");

        assertThat(ReviewAttemptResults.isRetryablePreparation(lockTimeout)).isTrue();
        assertThat(ReviewAttemptResults.isRetryable(lockTimeout)).isTrue();
        assertThat(PreparationFailure.of(PreparationFailure.Stage.INPUTS, lockTimeout)
                        .kind())
                .isEqualTo(PreparationFailure.Kind.DATABASE);
    }

    @Test
    void shouldRetryOnlyDatabaseFailuresThatAnotherPreparationCanOutlast() {
        for (RuntimeException failure : List.of(
                new TransientDataAccessResourceException("connection unavailable"),
                new RecoverableDataAccessException("connection lost"),
                new DataAccessResourceFailureException("database down"),
                new CannotCreateTransactionException("cannot start transaction"))) {
            assertThat(ReviewAttemptResults.isRetryablePreparation(failure)).isTrue();
            assertThat(ReviewAttemptResults.isRetryable(failure)).isFalse();
        }
        assertThat(ReviewAttemptResults.isRetryablePreparation(new DataIntegrityViolationException("invalid data")))
                .isFalse();
        assertThat(ReviewAttemptResults.isRetryablePreparation(
                        new IllegalStateException("The attempt no longer runs its job")))
                .isFalse();
    }

    @Test
    void shouldKeepAnExplicitPreparationReasonWhenTheCauseIsAnItemCaptureFailure() {
        var failure = new JobPreparationException(
                JobPreparationException.Reason.WORKSPACE_RENDERING_FAILED,
                "private",
                new ItemCaptureException(ItemCaptureCode.CAPTURE_FAILED, "private"));
        assertThat(PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure)
                        .reason())
                .isEqualTo(JobPreparationException.Reason.WORKSPACE_RENDERING_FAILED);
    }

    @Test
    void shouldNotInferAReasonFromTextOrAnArbitraryCause() {
        var coded = new JobPreparationException(JobPreparationException.Reason.REVIEW_RANGE_UNAVAILABLE, "private");
        var failure = new RuntimeException("REVIEW_RANGE_UNAVAILABLE", coded);
        assertThat(PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure)
                        .reason())
                .isEqualTo(JobPreparationException.Reason.UNCLASSIFIED);
        assertThat(PreparationFailure.of(
                                PreparationFailure.Stage.INPUTS,
                                new JobPreparationException("REVIEW_RANGE_UNAVAILABLE"))
                        .reason())
                .isEqualTo(JobPreparationException.Reason.UNCLASSIFIED);
    }

    @ParameterizedTest(name = "{0} retries: {1}")
    @MethodSource("captureCodes")
    void shouldRetryACaptureThatCanSucceedOnAnotherAttemptAndKeepItsMessageOut(ItemCaptureCode code, boolean retried) {
        var failure = new JobPreparationException(
                JobPreparationException.Reason.REQUIRED_SOURCE_COLLECTION_FAILED,
                "private",
                new ItemCaptureException(code, "token=private path=/private/student/repository"));

        var prepared = PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure);

        assertThat(ReviewAttemptResults.isRetryable(failure)).isEqualTo(retried);
        assertThat(prepared.captureCode()).isEqualTo(code);
        assertThat(prepared.capturedAt()).startsWith("PreparationFailureTest.").doesNotContain("private");
        assertThat(prepared.message()).doesNotContain("private");
    }

    static Stream<Arguments> captureCodes() {
        return Stream.of(
                Arguments.of(ItemCaptureCode.CAPTURE_FAILED, true),
                Arguments.of(ItemCaptureCode.SOURCE_NOT_READY, true),
                Arguments.of(ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE, false),
                Arguments.of(ItemCaptureCode.ITEM_REMOVED, false),
                Arguments.of(ItemCaptureCode.ITEM_NOT_VISIBLE, false),
                Arguments.of(ItemCaptureCode.CONSENT_WITHHELD, false),
                Arguments.of(ItemCaptureCode.VERSION_UNAVAILABLE, false),
                Arguments.of(ItemCaptureCode.UNREADABLE_FILE_KIND, false),
                Arguments.of(ItemCaptureCode.STORED_RECORD_INVALID, false));
    }

    /**
     * A kind of file that Hephaestus cannot read, or an invalid stored record, reads the same on every attempt. The
     * diagnosis keeps the capture code, which tells it from a collection that another attempt can pass.
     */
    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {"UNREADABLE_FILE_KIND", "STORED_RECORD_INVALID"})
    void shouldStopACaptureThatCannotPassAgainWithoutAnotherAttempt(ItemCaptureCode code) {
        var lasting = new ItemCaptureException(code, "private path");

        var failure = PreparationFailure.of(PreparationFailure.Stage.INPUTS, lasting);

        assertThat(failure.kind()).isEqualTo(PreparationFailure.Kind.SOURCE_CAPTURE);
        assertThat(failure.reason()).isEqualTo(JobPreparationException.Reason.REQUIRED_SOURCE_COLLECTION_FAILED);
        assertThat(failure.captureCode()).isEqualTo(code);
        assertThat(ReviewAttemptResults.isRetryablePreparation(lasting)).isFalse();
    }

    /** A file that Hephaestus cannot read leaves the practice not ready; an invalid stored record is a failure. */
    @Test
    void shouldGiveAnUnreadableFileKindNotReadyAndAnInvalidStoredRecordNoCarriedReason() {
        assertThat(PreparationFailure.carriedReason(ItemCaptureCode.UNREADABLE_FILE_KIND))
                .isEqualTo(ReviewStopReason.READINESS_REFUSED);
        assertThat(PreparationFailure.carriedReason(ItemCaptureCode.STORED_RECORD_INVALID))
                .isNull();
    }
}
