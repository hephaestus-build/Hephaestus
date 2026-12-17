package de.tum.cit.aet.hephaestus.integration.core.spi;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import java.io.Serial;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A refusal of {@link TeamSubmissions}, which stored nothing. Its problem type and its {@code reason} member name the
 * reason, and for a refused document the {@code refusal} member names the code of the refusal. It carries no submitted
 * content.
 */
public final class TeamSubmissionRefusedException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    public enum Reason {
        /**
         * The team mentor is off, the workspace or the account is not active, or the sender is not a current member of
         * the team. One answer for each, as for a team that does not exist.
         */
        UNAVAILABLE(ProblemType.UNKNOWN_TEAM, HttpStatus.NOT_FOUND, "This team project does not exist."),
        /** The team has no standing item with this id. */
        ITEM_UNAVAILABLE(ProblemType.UNKNOWN_ITEM, HttpStatus.NOT_FOUND, "This team item does not exist."),
        /** No indexer reads this normalizer for this item kind, or the item has another kind. */
        UNSUPPORTED_KIND(
                ProblemType.UNSUPPORTED_KIND,
                HttpStatus.UNPROCESSABLE_CONTENT,
                "Hephaestus cannot read this work for this kind of item."),
        /** The indexer refused the whole document; the refusal code says why. */
        DOCUMENT_REFUSED(
                ProblemType.DOCUMENT_REFUSED,
                HttpStatus.UNPROCESSABLE_CONTENT,
                "Hephaestus cannot read this document."),
        /** The title, the note or the live link is not one that can be stored, or the work holds nothing. */
        INVALID_INPUT(ProblemType.INVALID_INPUT, HttpStatus.BAD_REQUEST, "This submission is not valid."),
        /** The request key already made a version from another draft, or a version that has ended. */
        REQUEST_KEY_REUSED(
                ProblemType.REQUEST_KEY_REUSED, HttpStatus.CONFLICT, "This request already submitted other work."),
        /** The default project end passed more than its keep period ago, so the workspace keeps no new team work. */
        RETENTION_ENDED(
                ProblemType.RETENTION_ENDED, HttpStatus.CONFLICT, "This workspace no longer keeps new team work."),
        /** Another change held the team for too long; the same request can pass now. */
        BUSY(ProblemType.SUBMISSION_BUSY, HttpStatus.CONFLICT, "Another change is in progress. Try again.");

        private final ProblemType type;
        private final HttpStatus status;
        private final String detail;

        Reason(ProblemType type, HttpStatus status, String detail) {
            this.type = type;
            this.status = status;
            this.detail = detail;
        }

        public HttpStatus status() {
            return status;
        }
    }

    private final Reason reason;
    private final @Nullable SnapshotRefusal refusal;

    public TeamSubmissionRefusedException(Reason reason) {
        this(reason, reason.detail, null, null);
    }

    /** @param detail what to change, in words that quote no submitted content */
    public TeamSubmissionRefusedException(Reason reason, String detail) {
        this(reason, detail, null, null);
    }

    /** @param cause the failure this refusal settles; it stays out of the problem detail */
    public TeamSubmissionRefusedException(Reason reason, Throwable cause) {
        this(reason, reason.detail, null, cause);
    }

    /** A document that the submission's own limits refuse before or after the indexer reads it. */
    public TeamSubmissionRefusedException(SnapshotRefusal refusal) {
        this(Reason.DOCUMENT_REFUSED, Reason.DOCUMENT_REFUSED.detail, refusal, null);
    }

    /** A document that the indexer refused. */
    public TeamSubmissionRefusedException(SnapshotRefusedException cause) {
        this(Reason.DOCUMENT_REFUSED, Reason.DOCUMENT_REFUSED.detail, cause.refusal(), cause);
    }

    private TeamSubmissionRefusedException(
            Reason reason, String detail, @Nullable SnapshotRefusal refusal, @Nullable Throwable cause) {
        super(reason.status, problem(reason, detail, refusal), cause);
        this.reason = reason;
        this.refusal = refusal;
    }

    private static ProblemDetail problem(Reason reason, String detail, @Nullable SnapshotRefusal refusal) {
        var problem = reason.type.problem(reason.status, reason.status.getReasonPhrase(), detail);
        problem.setProperty("reason", reason.name());
        if (refusal != null) problem.setProperty("refusal", refusal.name());
        return problem;
    }

    public Reason reason() {
        return reason;
    }

    /** Why the indexer refused the document, for {@link Reason#DOCUMENT_REFUSED}. */
    public @Nullable SnapshotRefusal refusal() {
        return refusal;
    }
}
