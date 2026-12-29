package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.ReviewSourceNotReadyException;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.work.context.EvidenceCollectionException;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * A preparation operation and a cause classified by type, without sensitive exception text. A capture failure keeps its
 * code and the code location that threw it: the message can hold a private path, so it never leaves the exception.
 */
record PreparationFailure(
        Stage stage,
        Kind kind,
        JobPreparationException.Reason reason,
        List<String> exceptionTypes,
        @Nullable ItemCaptureCode captureCode,
        @Nullable String capturedAt) {

    /** The owned operations before execution, in the order the executor runs them. */
    enum Stage {
        RUN_SETUP("while initializing review preparation"),
        INPUTS("while preparing the review inputs"),
        CREDENTIAL("while issuing the run credential"),
        SPEC("while building the sandbox specification"),
        PROVENANCE("while recording the input provenance"),
        EXECUTION_FENCE("while marking execution as started"),
        /** The review driver downloads and extracts the captured workspace. */
        WORKSPACE("while preparing the sandbox's workspace");

        private final String phrase;

        Stage(String phrase) {
            this.phrase = phrase;
        }

        String tag() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    enum Kind {
        SOURCE_NOT_READY("the reviewed source was not ready"),
        INPUT_PREPARATION("the review inputs could not be prepared"),
        SOURCE_CAPTURE("the reviewed source could not be captured"),
        IO("a file or network operation failed"),
        REPOSITORY("a repository operation failed"),
        DATABASE("a database operation failed"),
        UNKNOWN("the cause is not classified");

        private final String phrase;

        Kind(String phrase) {
            this.phrase = phrase;
        }

        String tag() {
            return name().toLowerCase(Locale.ROOT);
        }

        String phrase() {
            return phrase;
        }
    }

    /** The bounded facts that the job row keeps for operators: never the exception's message. */
    String diagnosis(int attempt) {
        var diagnosis = JsonNodeFactory.instance
                .objectNode()
                .put("attempt", attempt)
                .put("stage", stage().name())
                .put("kind", kind().name())
                .put("reason", reason().name());
        if (captureCode != null) diagnosis.put("captureCode", captureCode.name());
        return diagnosis.toString();
    }

    /**
     * The failure as a log line or a span names it. A consent that is not in place is private (ADR 0125 decision 1), so
     * it reads as work that this server may not read. The place and the types of the exception would tell the two apart,
     * so neither names them.
     */
    PreparationFailure shownToStaff() {
        if ((captureCode == null || captureCode.shownToStaff() != ItemCaptureCode.ITEM_NOT_VISIBLE)
                && reason != JobPreparationException.Reason.CONSENT_WITHHELD) return this;
        return new PreparationFailure(
                stage,
                Kind.SOURCE_CAPTURE,
                JobPreparationException.Reason.SOURCE_AUTHORITY_UNAVAILABLE,
                List.of(ItemCaptureException.class.getName()),
                ItemCaptureCode.ITEM_NOT_VISIBLE,
                null);
    }

    static PreparationFailure of(Stage stage, Throwable failure) {
        Kind kind = failure instanceof JobPreparationException ? Kind.INPUT_PREPARATION : Kind.UNKNOWN;
        var reason = JobPreparationException.Reason.UNCLASSIFIED;
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = failure;
        while (visited.add(current)) {
            if (current instanceof JobPreparationException preparation
                    && reason == JobPreparationException.Reason.UNCLASSIFIED) reason = preparation.reason();
            if (current instanceof ItemCaptureException capture) {
                kind = Kind.SOURCE_CAPTURE;
                if (capture instanceof CheckoutUnverifiedException checkout
                        && checkout.reason() == CheckoutUnverifiedException.Reason.COPY_EXPIRED)
                    reason = JobPreparationException.Reason.COPY_EXPIRED;
                else if (reason == JobPreparationException.Reason.UNCLASSIFIED)
                    reason = switch (capture.code()) {
                        case ITEM_REMOVED -> JobPreparationException.Reason.REVIEWED_WORK_UNAVAILABLE;
                        case ITEM_NOT_VISIBLE -> JobPreparationException.Reason.SOURCE_AUTHORITY_UNAVAILABLE;
                        case CONSENT_WITHHELD -> JobPreparationException.Reason.CONSENT_WITHHELD;
                        case VERSION_UNAVAILABLE -> JobPreparationException.Reason.REVIEW_RANGE_UNAVAILABLE;
                        case SOURCE_TOO_LARGE -> JobPreparationException.Reason.REQUIRED_SOURCE_TOO_LARGE;
                        // The capture code that the diagnosis keeps tells a lasting cause from one that can pass.
                        case SOURCE_NOT_READY,
                                CAPTURE_FAILED,
                                CHECKOUT_UNVERIFIED,
                                OCCASION_EVIDENCE_UNAVAILABLE,
                                UNREADABLE_FILE_KIND,
                                STORED_RECORD_INVALID ->
                            JobPreparationException.Reason.REQUIRED_SOURCE_COLLECTION_FAILED;
                    };
            }
            if (current instanceof ReviewSourceNotReadyException) {
                kind = Kind.SOURCE_NOT_READY;
                break;
            }
            // JGit wraps the file or network error of a checkout or fetch in its own types.
            if (current instanceof GitAPIException || current instanceof JGitInternalException) {
                kind = Kind.REPOSITORY;
                break;
            }
            if (current instanceof IOException || current instanceof UncheckedIOException) {
                kind = Kind.IO;
                break;
            }
            if (current instanceof DataAccessException || current instanceof TransactionException) {
                kind = Kind.DATABASE;
                break;
            }
            // Only preparation owners vouch for their wrapped cause; arbitrary and suppressed causes stay unknown.
            if (!(current instanceof JobPreparationException
                    || current instanceof EvidenceCollectionException
                    || current instanceof ItemCaptureException)) break;
            Throwable cause = current.getCause();
            if (cause == null) break;
            current = cause;
        }
        ItemCaptureException capture = captureOf(failure);
        return new PreparationFailure(
                stage,
                kind,
                reason,
                exceptionTypes(failure),
                capture != null ? capture.code() : null,
                capture != null ? thrownAt(capture) : null);
    }

    /** The first capture failure in the chain, which says whether another attempt can capture the source. */
    static @Nullable ItemCaptureException captureOf(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (@Nullable Throwable current = failure;
                current != null && visited.add(current);
                current = current.getCause()) if (current instanceof ItemCaptureException capture) return capture;
        return null;
    }

    private static @Nullable String thrownAt(Throwable failure) {
        StackTraceElement[] frames = failure.getStackTrace();
        if (frames.length == 0) return null;
        String type = frames[0].getClassName();
        return type.substring(type.lastIndexOf('.') + 1) + "." + frames[0].getMethodName() + ":"
                + frames[0].getLineNumber();
    }

    private static List<String> exceptionTypes(Throwable failure) {
        var types = new ArrayList<String>();
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (@Nullable Throwable current = failure;
                current != null && visited.add(current);
                current = current.getCause()) types.add(current.getClass().getName());
        return List.copyOf(types);
    }

    String reasonTag() {
        return reason.name().toLowerCase(Locale.ROOT);
    }

    /** What the job row records as its error message. */
    String message() {
        if (reason == JobPreparationException.Reason.COPY_EXPIRED)
            return "The recorded copy of the review inputs expired.";
        return "The job failed before execution " + stage.phrase + ": " + kind.phrase + ".";
    }

    /**
     * The reason for a practice that a stop before measurement leaves open, when its capture code gives one: a version
     * that can no longer be read never ran it, a source over its capture limit is more than a sandbox holds, and a kind
     * of file that Hephaestus cannot read leaves a required source unread, so the practice is not ready. Each is carried,
     * so the next readiness edge selects the practice again. Null for any other cause, such as an invalid stored record:
     * the preparation failed.
     */
    static @Nullable ReviewStopReason carriedReason(@Nullable ItemCaptureCode code) {
        if (code == ItemCaptureCode.VERSION_UNAVAILABLE) return ReviewStopReason.NOT_RUN;
        if (code == ItemCaptureCode.SOURCE_TOO_LARGE) return ReviewStopReason.EVIDENCE_TOO_LARGE;
        if (code == ItemCaptureCode.UNREADABLE_FILE_KIND) return ReviewStopReason.READINESS_REFUSED;
        return null;
    }

    /** {@link #carriedReason(ItemCaptureCode)} for the capture code that a job's recorded diagnosis names, if any. */
    static @Nullable ReviewStopReason carriedReason(@Nullable JsonNode capture) {
        if (capture == null) return null;
        String code = capture.path("preparationFailure").path("captureCode").asString("");
        for (ItemCaptureCode candidate : ItemCaptureCode.values())
            if (candidate.name().equals(code)) return carriedReason(candidate);
        return null;
    }
}
