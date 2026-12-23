package de.tum.cit.aet.hephaestus.connections.provider.gitlab;

import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Result of a GitLab webhook auto-registration attempt.
 *
 * @param status        the outcome status (SUCCESS, SKIPPED, or FAILED)
 * @param webhookId     the GitLab group webhook ID (non-null when a group webhook was registered)
 * @param groupId       the GitLab group numeric ID (non-null when successful)
 * @param reason fixed diagnostic code, safe to log
 * @param httpStatus GitLab's response status, when a request failed
 * @param projectsWithoutHook the projects that have no webhook after {@link Reason#PROJECT_HOOKS_INCOMPLETE}. Empty when
 *     each project that GitLab refused keeps its earlier webhook
 */
public record GitLabWebhookRegistrationResult(
        Status status,
        @Nullable Long webhookId,
        @Nullable Long groupId,
        Reason reason,
        @Nullable Integer httpStatus,
        Set<Long> projectsWithoutHook) {
    public enum Status {
        SUCCESS,
        SKIPPED,
        FAILED,
    }

    public enum Reason {
        REGISTERED,
        /** Every monitored project has its webhook, because the group offers no group webhooks. */
        PROJECT_HOOKS_REGISTERED,
        NOT_GITLAB,
        ROUTING_SECRET_MISSING,
        CLIENT_UNAVAILABLE,
        GROUP_PATH_MISSING,
        CONNECTION_NOT_CONFIGURED,
        ROUTING_KEY_UNKNOWN,
        /** A stored webhook posts to another public address, so another instance can be using it, and no move was confirmed. */
        OTHER_PUBLIC_ADDRESS,
        /** Changes at providers are stopped until an instance admin confirms this server's public address. */
        PUBLIC_ADDRESS_NOT_CONFIRMED,
        SUPERSEDED,
        /** Another reconcile of the same connection's webhooks is running; it does the work. */
        IN_PROGRESS,
        PERMISSION_DENIED,
        /** GitLab refused group webhooks and the webhook of every monitored project. */
        HOOKS_REFUSED,
        /** GitLab refused the webhooks of some monitored projects. */
        PROJECT_HOOKS_INCOMPLETE,
        /**
         * GitLab hides or lost the stored group webhook and refused some monitored projects, so the group webhook stays. It
         * can serve every project or none, so nothing is known about a single project.
         */
        GROUP_HOOK_KEPT,
        API_ERROR,
    }

    /** Convenience: returns {@code true} when the webhook was successfully registered or already existed. */
    public boolean registered() {
        return status == Status.SUCCESS;
    }

    public static GitLabWebhookRegistrationResult success(long webhookId, long groupId) {
        return new GitLabWebhookRegistrationResult(
                Status.SUCCESS, webhookId, groupId, Reason.REGISTERED, null, Set.of());
    }

    public static GitLabWebhookRegistrationResult projectHooks(long groupId) {
        return new GitLabWebhookRegistrationResult(
                Status.SUCCESS, null, groupId, Reason.PROJECT_HOOKS_REGISTERED, null, Set.of());
    }

    public static GitLabWebhookRegistrationResult failed(Reason reason, int httpStatus) {
        return new GitLabWebhookRegistrationResult(Status.FAILED, null, null, reason, httpStatus, Set.of());
    }

    public static GitLabWebhookRegistrationResult incomplete(int httpStatus, Set<Long> projectsWithoutHook) {
        return new GitLabWebhookRegistrationResult(
                Status.FAILED,
                null,
                null,
                Reason.PROJECT_HOOKS_INCOMPLETE,
                httpStatus,
                Set.copyOf(projectsWithoutHook));
    }

    public static GitLabWebhookRegistrationResult skipped(Reason reason) {
        return new GitLabWebhookRegistrationResult(Status.SKIPPED, null, null, reason, null, Set.of());
    }
}
