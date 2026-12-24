package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.errors.RefusalProblem;
import java.io.Serial;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * A refusal of {@link TeamSubmissions} or {@link MemberCaptures}, which stored nothing. Its problem type and its
 * {@code reason} member name the reason, and for a refused document the {@code refusal} member names the code of the
 * refusal. It carries no submitted content.
 */
public final class TeamSubmissionRefusedException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    public enum Reason {
        /**
         * The team mentor is off, the workspace or the account is not active, or the sender is not a current member of
         * the team. One answer for each, as for a team that does not exist.
         */
        UNAVAILABLE(RefusalProblem.UNKNOWN_TEAM),
        /**
         * For a capture, which names no team: the workspace or the account is not active, or the sender is no member.
         */
        WORKSPACE_UNAVAILABLE(RefusalProblem.UNKNOWN_WORKSPACE),
        /** The workspace permits no AI on shared work, so it takes no capture for a review either. */
        SHARED_WORK_AI_OFF(
                ProblemType.SHARED_WORK_AI_OFF,
                HttpStatus.CONFLICT,
                "This workspace does not let AI read shared work. A workspace admin can change this."),
        /** The workspace uses no practices or takes no requests for a review, so it takes no capture for one either. */
        PRIVATE_REVIEWS_OFF(
                ProblemType.PRIVATE_REVIEWS_OFF,
                HttpStatus.CONFLICT,
                "This workspace does not take private reviews now. A workspace admin can change this."),
        /** The member has not chosen yet which AI may work with them, so no review could read the capture. */
        NO_AI_CHOICE(
                ProblemType.NO_AI_CHOICE,
                HttpStatus.CONFLICT,
                "You have not chosen yet which AI may work with you, so Hephaestus does not store the board. Choose it"
                        + " under Your AI choice in User settings, then try again."),
        /** The member's own AI choice allows no ready review model, so no review could read the capture. */
        OWN_AI_CHOICE(
                ProblemType.OWN_AI_CHOICE,
                HttpStatus.CONFLICT,
                "Your AI choice allows no AI model that is ready for reviews in this workspace, so Hephaestus does not"
                        + " store the board."),
        /** The member holds as much captured content as one person may. */
        CAPTURE_STORAGE_FULL(
                ProblemType.CAPTURE_STORAGE_FULL,
                HttpStatus.CONFLICT,
                "Your stored boards take up all the space you have. Delete a board you no longer need, then try again."),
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

        @SuppressWarnings("ImmutableEnumChecker") // RefusalProblem is a record of two enums and two Strings
        private final RefusalProblem problem;

        Reason(RefusalProblem problem) {
            this.problem = problem;
        }

        Reason(ProblemType type, HttpStatus status, String detail) {
            this.problem = new RefusalProblem(type, status, detail, name());
        }

        public HttpStatus status() {
            return problem.status();
        }
    }

    private final Reason reason;
    private final @Nullable SnapshotRefusal refusal;

    public TeamSubmissionRefusedException(Reason reason) {
        this(reason, null, null);
    }

    /** @param detail what to change, in words that quote no submitted content */
    public TeamSubmissionRefusedException(Reason reason, String detail) {
        this(reason);
        setDetail(detail);
    }

    /** @param cause the failure this refusal settles; it stays out of the problem detail */
    public TeamSubmissionRefusedException(Reason reason, Throwable cause) {
        this(reason, null, cause);
    }

    /** A document that the submission's own limits refuse before or after the indexer reads it. */
    public TeamSubmissionRefusedException(SnapshotRefusal refusal) {
        this(Reason.DOCUMENT_REFUSED, refusal, null);
    }

    /** A document that the indexer refused. */
    public TeamSubmissionRefusedException(SnapshotRefusedException cause) {
        this(Reason.DOCUMENT_REFUSED, cause.refusal(), cause);
    }

    private TeamSubmissionRefusedException(
            Reason reason, @Nullable SnapshotRefusal refusal, @Nullable Throwable cause) {
        super(reason.status(), reason.problem.create(), cause);
        this.reason = reason;
        this.refusal = refusal;
        if (refusal != null) getBody().setProperty("refusal", refusal.name());
    }

    public Reason reason() {
        return reason;
    }

    /** Why the indexer refused the document, for {@link Reason#DOCUMENT_REFUSED}. */
    public @Nullable SnapshotRefusal refusal() {
        return refusal;
    }
}
