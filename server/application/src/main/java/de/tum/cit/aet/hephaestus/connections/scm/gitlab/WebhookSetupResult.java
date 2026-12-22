package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Result of a GitLab webhook auto-registration attempt.
 *
 * @param status        the outcome status (SUCCESS, SKIPPED, or FAILED)
 * @param webhookId     the GitLab group hook ID (non-null when a group hook was registered)
 * @param groupId       the GitLab group numeric ID (non-null when successful)
 * @param reason fixed diagnostic code, safe to log
 * @param httpStatus GitLab's response status, when a request failed
 */
@NamedInterface(name = "api", propagate = false)
public record WebhookSetupResult(
        Status status,
        @Nullable Long webhookId,
        @Nullable Long groupId,
        Reason reason,
        @Nullable Integer httpStatus) {
    @NamedInterface(name = "api", propagate = false)
    public enum Status {
        SUCCESS,
        SKIPPED,
        FAILED,
    }

    @NamedInterface(name = "api", propagate = false)
    public enum Reason {
        REGISTERED,
        /** Every monitored project has its hook, because the group offers no group hooks. */
        PROJECT_HOOKS_REGISTERED,
        NOT_GITLAB,
        ROUTING_SECRET_MISSING,
        CLIENT_UNAVAILABLE,
        GROUP_PATH_MISSING,
        CONNECTION_NOT_CONFIGURED,
        ROUTING_KEY_UNKNOWN,
        /** A stored hook posts to another public address, so another installation can be using it, and no move was confirmed. */
        OTHER_PUBLIC_ADDRESS,
        /** Changes at providers are stopped until an instance admin confirms this server's public address. */
        PUBLIC_ADDRESS_NOT_CONFIRMED,
        SUPERSEDED,
        /** Another reconcile of the same connection's hooks is running; it does the work. */
        IN_PROGRESS,
        PERMISSION_DENIED,
        /** GitLab refused group hooks and the hook of every monitored project. */
        HOOKS_REFUSED,
        /** Some monitored projects have no hook, because GitLab refused theirs. */
        PROJECT_HOOKS_INCOMPLETE,
        API_ERROR,
    }

    /** Convenience: returns {@code true} when the webhook was successfully registered or already existed. */
    public boolean registered() {
        return status == Status.SUCCESS;
    }

    public static WebhookSetupResult success(long webhookId, long groupId) {
        return new WebhookSetupResult(Status.SUCCESS, webhookId, groupId, Reason.REGISTERED, null);
    }

    public static WebhookSetupResult projectHooks(long groupId) {
        return new WebhookSetupResult(Status.SUCCESS, null, groupId, Reason.PROJECT_HOOKS_REGISTERED, null);
    }

    public static WebhookSetupResult failed(Reason reason, int httpStatus) {
        return new WebhookSetupResult(Status.FAILED, null, null, reason, httpStatus);
    }

    public static WebhookSetupResult skipped(Reason reason) {
        return new WebhookSetupResult(Status.SKIPPED, null, null, reason, null);
    }
}
