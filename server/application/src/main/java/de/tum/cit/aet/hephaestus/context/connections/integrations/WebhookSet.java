package de.tum.cit.aet.hephaestus.context.connections.integrations;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * The webhooks that a connection holds at its provider, all from one registration. The registration has its identity
 * before its first webhook exists. A set has one group webhook, one webhook on each of its projects, or subscriptions on one route.
 * {@link #NONE} is a connection without webhooks.
 *
 * @param route the route that a subscription posts to
 */
public record WebhookSet(
        @Nullable UUID registration,
        @Nullable Target target,
        @Nullable String route,
        List<Hook> hooks) {

    public static final WebhookSet NONE = new WebhookSet(null, null, null, List.of());

    /** What the webhooks of a registration are attached to. */
    public enum Target {
        GROUP,
        PROJECT,
        SUBSCRIPTION
    }

    /**
     * One webhook.
     *
     * @param id            chosen before the webhook is created, so its credential can name it
     * @param projectId     the provider's id of the project that holds a project webhook
     * @param nativeId      the provider's id of the webhook
     * @param ownershipHash the fingerprint of the webhook's URL, or {@code null} while its ownership is not recorded
     */
    public record Hook(
            UUID id,
            @Nullable Long projectId,
            String nativeId,
            @Nullable String ownershipHash,
            @Nullable String subscription) {
        public Hook(UUID id, @Nullable Long projectId, String nativeId, @Nullable String ownershipHash) {
            this(id, projectId, nativeId, ownershipHash, null);
        }

        public Hook {
            if (subscription != null && (subscription.isBlank() || subscription.length() > 255 || projectId != null))
                throw new IllegalArgumentException("Invalid webhook subscription");
            if (nativeId.isBlank()) throw new IllegalArgumentException("A webhook has the provider's id");
            if (projectId != null && projectId <= 0) throw new IllegalArgumentException("A project has a positive id");
        }

        private long project() {
            return projectId == null ? 0 : projectId;
        }
    }

    public WebhookSet {
        hooks = hooks.stream()
                .sorted(Comparator.comparingLong(Hook::project)
                        .thenComparing(h -> Objects.toString(h.subscription(), "")))
                .toList();
        if (hooks.isEmpty() != (registration == null) || hooks.isEmpty() != (target == null)) {
            throw new IllegalArgumentException("Webhooks belong to a registration, and a registration has webhooks");
        }
        boolean projects = target == Target.PROJECT;
        boolean named = hooks.stream().anyMatch(hook -> hook.subscription() != null);
        if (hooks.stream().map(Hook::id).distinct().count() != hooks.size())
            throw new IllegalArgumentException("Duplicate webhook");
        if (named
                && (target != Target.SUBSCRIPTION
                        || route == null
                        || route.isBlank()
                        || hooks.stream().anyMatch(hook -> hook.subscription() == null)
                        || hooks.stream().map(Hook::subscription).distinct().count() != hooks.size()
                        || hooks.stream().map(Hook::nativeId).distinct().count() != hooks.size()))
            throw new IllegalArgumentException(
                    "Each subscription needs a distinct name and provider ID on the registration route");
        if (hooks.stream().anyMatch(hook -> (hook.projectId() != null) != projects)
                || (!named && hooks.stream().mapToLong(Hook::project).distinct().count() != hooks.size())) {
            throw new IllegalArgumentException(
                    "A registration has one webhook, or one webhook on each of its projects");
        }
        if (route != null && target != Target.SUBSCRIPTION) {
            throw new IllegalArgumentException("Only a subscription stores its route");
        }
    }

    public boolean admits(String nativeId, String receivedRoute) {
        return target == Target.SUBSCRIPTION
                && receivedRoute.equals(route)
                && hooks.stream().anyMatch(hook -> hook.nativeId().equals(nativeId));
    }

    /** The group webhook or the single unnamed subscription. */
    public Optional<Hook> single() {
        return target == Target.PROJECT
                ? Optional.empty()
                : hooks.stream().filter(h -> h.subscription() == null).findFirst();
    }

    /** The project webhooks. */
    public List<Hook> projectHooks() {
        return target == Target.PROJECT ? hooks : List.of();
    }

    /** This set with {@code hook} in place of the webhook on the same project. {@code registration} starts a set. */
    public WebhookSet withProjectHook(UUID registration, Hook hook) {
        if (target != null && (target != Target.PROJECT || !registration.equals(this.registration))) {
            throw new IllegalArgumentException("A project webhook joins the project webhooks of its own registration");
        }
        return new WebhookSet(
                registration,
                Target.PROJECT,
                null,
                Stream.concat(
                                hooks.stream().filter(held -> !Objects.equals(held.projectId(), hook.projectId())),
                                Stream.of(hook))
                        .toList());
    }

    /** This set with the ownership of a webhook that has none recorded. Another webhook is unchanged. */
    public WebhookSet withOwnership(UUID hook, String ownershipHash) {
        return new WebhookSet(
                registration,
                target,
                route,
                hooks.stream()
                        .map(held -> held.id().equals(hook) && held.ownershipHash() == null
                                ? new Hook(
                                        held.id(),
                                        held.projectId(),
                                        held.nativeId(),
                                        ownershipHash,
                                        held.subscription())
                                : held)
                        .toList());
    }

    /** This set without the webhooks that {@code dropped} accepts. */
    public WebhookSet without(Predicate<Hook> dropped) {
        var kept = hooks.stream().filter(dropped.negate()).toList();
        return kept.isEmpty() ? NONE : new WebhookSet(registration, target, route, kept);
    }
}
