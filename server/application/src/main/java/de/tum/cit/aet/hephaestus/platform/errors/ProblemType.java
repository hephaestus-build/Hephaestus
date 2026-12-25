package de.tum.cit.aet.hephaestus.platform.errors;

import de.tum.cit.aet.hephaestus.platform.web.DocsSite;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import java.net.URI;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.web.server.ResponseStatusException;

/**
 * Every RFC 9457 problem {@code type} that a client can branch on. The slug is the machine-readable
 * code for handling the problem. A label carries a display code. A problem without a distinct kind
 * keeps {@code about:blank}, so its status is its kind. Renaming a slug breaks clients.
 */
public enum ProblemType {
    ACCOUNT_CHANGED,
    ACCOUNT_NOT_ACTIVE,
    ATTEMPT_LIMIT,
    BUDGET_CHOICE_REQUIRED,
    CAPTURE_STORAGE_FULL,
    MODEL_ASSIGNMENT_SLOT_MISMATCH,
    AGENT_JOB_STATE_CONFLICT,
    CONCURRENT_MODIFICATION,
    CSRF_TOKEN_REJECTED,
    DOCUMENT_REFUSED,
    FEEDBACK_WITHHELD,
    GRANT_INVALID,
    INVALID_INPUT,
    JOURNAL_PENDING,
    LLM_CONNECTION_IN_USE,
    LLM_CONNECTION_SLUG_CONFLICT,
    LLM_MODEL_IN_USE,
    LLM_MODEL_SLUG_CONFLICT,
    LLM_MODEL_UPSTREAM_ID_CONFLICT,
    CONVERSATION_LEASE_LOST,
    CONVERSATION_TURN_STOPPED,
    CONVERSATION_REFUSED,
    CONVERSATION_REJECTED,
    CHANGED_SINCE_SHOWN,
    TURNED_OFF,
    NO_AI_CHOICE,
    NO_MODEL,
    CHECK_IN_REJECTED,
    NOTICE_REQUIRED,
    CARD_COMMAND_REJECTED,
    OAUTH_CALLBACK_FAILED,
    OUTLINE_RATE_LIMITED,
    OUTLINE_UNREACHABLE,
    OWN_AI_CHOICE,
    PAIRING_UNAVAILABLE,
    PASSKEY_REQUIRED,
    PERSONAL_MODEL_UNUSABLE,
    PRACTICE_HAS_REVIEW_HISTORY,
    PRACTICE_NOT_A_DRAFT,
    PRACTICE_SLUG_CONFLICT,
    PRACTICE_VERSION_CHANGED,
    PRIVATE_REVIEWS_OFF,
    PUBLIC_ADDRESS_NOT_CONFIRMED,
    REQUEST_KEY_REUSED,
    RESEARCH_TOO_FEW_PARTICIPANTS,
    RESEARCH_WINDOW_OVERLAP,
    RETENTION_ENDED,
    RETENTION_SHORTENS,
    SESSION_REFUSED,
    SHARED_WORK_AI_OFF,
    REVIEW_BATCH_CONFLICT,
    REVIEW_REFUSED,
    REVIEW_SCHEDULE_CONFLICT,
    STEP_UP_REQUIRED,
    SUBMISSION_BUSY,
    SYNC_NOT_SUPPORTED,
    TRIAL_REFUSED,
    UNKNOWN_OUTLINE_COLLECTION,
    UNKNOWN_ITEM,
    UNKNOWN_TEAM,
    UNKNOWN_WORKSPACE,
    UNSUPPORTED_KIND,
    WORK_UNREADABLE,
    WORKSPACE_BUDGET_EXCEEDED,
    WORKSPACE_OWNER_REQUIRED;

    /**
     * The contributor guide lists each slug under this address. A type is an identifier that clients branch on
     * (RFC 9457 §3.1.1, ADR 0103 rule 5), so it names the release docs in every build and never follows the
     * build's docs site as other links do.
     */
    private static final String BASE = DocsSite.ROOT + "contributor/api-error-handling#";

    private final URI uri = URI.create(BASE + slug());

    /** The lowercase, hyphenated code that ends the type URI. */
    public String slug() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public URI uri() {
        return uri;
    }

    /** A 409 refusal of this type, for a service that has no exception of its own for it. */
    public ResponseStatusException conflict(String reason, @Nullable Throwable cause) {
        var refused = new ResponseStatusException(HttpStatus.CONFLICT, reason, cause);
        refused.getBody().setType(uri);
        return refused;
    }

    /** A problem with an open reason code and a fallback for clients that only read detail. */
    public ProblemDetail labelledProblem(HttpStatusCode status, String title, LabelDTO label) {
        var problem = problem(status, title, label.text());
        problem.setProperty("label", label);
        return problem;
    }

    /** A problem of this type with the given status, title and detail. */
    public ProblemDetail problem(HttpStatusCode status, String title, @Nullable String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(uri);
        problem.setTitle(title);
        return problem;
    }
}
