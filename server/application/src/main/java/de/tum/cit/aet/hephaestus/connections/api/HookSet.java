package de.tum.cit.aet.hephaestus.connections.api;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * The hooks that a connection holds at its provider, all from one registration. The registration has its identity
 * before its first hook exists. A set has one group hook, one hook on each of its projects, or one subscription.
 * {@link #NONE} is a connection without hooks.
 *
 * @param route the route that a subscription posts to
 */
public record HookSet(
        @Nullable UUID registration,
        @Nullable Target target,
        @Nullable String route,
        List<Hook> hooks) {

    public static final HookSet NONE = new HookSet(null, null, null, List.of());

    /** What the hooks of a registration are attached to. */
    public enum Target {
        GROUP,
        PROJECT,
        SUBSCRIPTION
    }

    /**
     * One hook.
     *
     * @param id            chosen before the hook is created, so its credential can name it
     * @param projectId     the provider's id of the project that holds a project hook
     * @param nativeId      the provider's id of the hook
     * @param ownershipHash the fingerprint of the hook's URL, or {@code null} while its ownership is not recorded
     */
    public record Hook(
            UUID id,
            @Nullable Long projectId,
            String nativeId,
            @Nullable String ownershipHash) {
        public Hook {
            if (nativeId.isBlank()) throw new IllegalArgumentException("A hook has the provider's id");
            if (projectId != null && projectId <= 0) throw new IllegalArgumentException("A project has a positive id");
        }

        private long project() {
            return projectId == null ? 0 : projectId;
        }
    }

    public HookSet {
        hooks = hooks.stream().sorted(Comparator.comparingLong(Hook::project)).toList();
        if (hooks.isEmpty() != (registration == null) || hooks.isEmpty() != (target == null)) {
            throw new IllegalArgumentException("Hooks belong to a registration, and a registration has hooks");
        }
        boolean projects = target == Target.PROJECT;
        if (hooks.stream().anyMatch(hook -> (hook.projectId() != null) != projects)
                || hooks.stream().mapToLong(Hook::project).distinct().count() != hooks.size()) {
            throw new IllegalArgumentException("A registration has one hook, or one hook on each of its projects");
        }
        if (route != null && target != Target.SUBSCRIPTION) {
            throw new IllegalArgumentException("Only a subscription stores its route");
        }
    }

    public static HookSet group(UUID registration, Hook hook) {
        return new HookSet(registration, Target.GROUP, null, List.of(hook));
    }

    public static HookSet projects(UUID registration, List<Hook> hooks) {
        return new HookSet(registration, Target.PROJECT, null, hooks);
    }

    public static HookSet subscription(UUID registration, Hook hook, String route) {
        return new HookSet(registration, Target.SUBSCRIPTION, route, List.of(hook));
    }

    /** The group hook or the subscription. */
    public Optional<Hook> single() {
        return target == Target.PROJECT ? Optional.empty() : hooks.stream().findFirst();
    }

    /** The project hooks. */
    public List<Hook> projectHooks() {
        return target == Target.PROJECT ? hooks : List.of();
    }

    /** This set with {@code hook} in place of the hook on the same project. {@code registration} starts a set. */
    public HookSet withProjectHook(UUID registration, Hook hook) {
        if (target != null && (target != Target.PROJECT || !registration.equals(this.registration))) {
            throw new IllegalArgumentException("A project hook joins the project hooks of its own registration");
        }
        return projects(
                registration,
                Stream.concat(
                                hooks.stream().filter(held -> !Objects.equals(held.projectId(), hook.projectId())),
                                Stream.of(hook))
                        .toList());
    }

    /** This set with the ownership of a hook that has none recorded. Another hook is unchanged. */
    public HookSet withOwnership(UUID hook, String ownershipHash) {
        return new HookSet(
                registration,
                target,
                route,
                hooks.stream()
                        .map(held -> held.id().equals(hook) && held.ownershipHash() == null
                                ? new Hook(held.id(), held.projectId(), held.nativeId(), ownershipHash)
                                : held)
                        .toList());
    }

    /** This set without the hooks that {@code dropped} accepts. */
    public HookSet without(Predicate<Hook> dropped) {
        var kept = hooks.stream().filter(dropped.negate()).toList();
        return kept.isEmpty() ? NONE : new HookSet(registration, target, route, kept);
    }
}
