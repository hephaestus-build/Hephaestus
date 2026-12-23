package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.authority.AuthorizationStamp;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.BindingGenerations;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.PersonalContextGrants;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The local authority of a mentor admission: the account generation, then the workspace generation for a workspace or
 * Slack scope, then the binding generation for a Slack scope, then the person's personal context grant in a Slack DM,
 * each read under the row lock that its narrowing writers take. Capture and recheck take the same guards in that order
 * and lock nothing else. Only a missing or a stale proof refuses.
 *
 * <p>A guard read never waits: it skips a row that a writer holds, with no error. Any write of the account, the
 * workspace or the connection row holds it, also an unrelated edit such as a profile change, and so does the receipt of
 * a Slack event on the connection. A skipped guard is thus read again after a short pause, at most {@link #READS}
 * times. A guard that stays held answers busy. The reads run in the caller's transaction and keep its locks while they
 * pause, so the pauses stay short. {@link MentorMetrics#AUTHORITY_BUSY} counts a held guard that a later read found
 * free ({@code recovered}), and one that stayed held: {@code busy} when that fails the caller's work, {@code retried}
 * when the caller tries again within its own short limit ({@link OnBusy#RETRY}).
 *
 * <p>No audience has a local reader policy yet: a stamp with another reader epoch is refused. A Slack actor's exact
 * link is checked at capture; a later unlink raises the account generation, so the recheck needs only the generation.
 * A hidden member is a member: hiding is a display setting, not an authority change.
 *
 * <p>The grant is optional (ADR 0161). Capture takes it last, and only in a one-to-one DM: an active grant puts its
 * generation in the stamp's consent epoch, and none admits with {@link ScopeStamp#NO_GRANT}. A recheck of a stamp that
 * names a grant holds it again after every other guard; a grant that no longer holds at that generation ends the grant,
 * not the request ({@link Recheck#GRANT_ENDED}). An app stamp never names a grant.
 *
 * <p>A recheck refuses one person without touching the others of the workspace. It compares that person's account
 * generation, which their unlink and every narrowing of their membership raise, and it requires a current membership in
 * an active workspace under the workspace guard. An app stamp also carries the workspace generation. A higher one ends
 * the request only when the workspace left active since, or when the person's own membership narrowed ({@link
 * AuthorityGenerations#holds}). A Slack stamp carries no workspace generation. The binding generation covers the whole connection, and the workspace
 * leaving active advances it, so a resume revives no Slack stamp.
 */
@Slf4j
@Component
@ConditionalOnServerRole
@Transactional(propagation = Propagation.MANDATORY)
class LocalMentorAuthorization implements MentorAuthorization {
    private static final String SLACK = "SLACK";
    /** Reads of one guard before it answers busy. */
    static final int READS = 3;
    /** The pause before the second read; each later pause is one step longer. */
    static final Duration PAUSE = Duration.ofMillis(25);

    private static final String RECOVERED = "recovered";
    private static final String BUSY = "busy";
    private static final String RETRIED = "retried";

    private final AccountGenerations accounts;
    private final AuthorityGenerations workspaces;
    private final BindingGenerations bindings;
    private final PersonalContextGrants grants;
    private final GitProviderRegistry providers;
    private final MeterRegistry meters;

    LocalMentorAuthorization(
            AccountGenerations accounts,
            AuthorityGenerations workspaces,
            BindingGenerations bindings,
            PersonalContextGrants grants,
            GitProviderRegistry providers,
            MeterRegistry meters) {
        this.accounts = accounts;
        this.workspaces = workspaces;
        this.bindings = bindings;
        this.grants = grants;
        this.providers = providers;
        this.meters = meters;
        for (Guard guard : Guard.values()) {
            counter(meters, guard, RECOVERED);
            counter(meters, guard, BUSY);
            counter(meters, guard, RETRIED);
        }
    }

    @Override
    public Capture captureApp(
            long verifiedAccountId, Audience audience, @Nullable Long workWorkspaceId, OnBusy onBusy) {
        if (!isApp(audience)) return new Capture.Refused();
        Hold<Long> account = hold(Guard.ACCOUNT, onBusy, () -> accounts.holdActive(verifiedAccountId));
        if (!(account instanceof Hold.Held<Long>(Long accountGeneration))) return refused(account);
        if (workWorkspaceId == null) {
            return stamped(verifiedAccountId, accountGeneration, new AuthorityScope.Personal());
        }
        long workspaceId = workWorkspaceId;
        Hold<Long> workspace =
                hold(Guard.WORKSPACE, onBusy, () -> workspaces.holdMember(workspaceId, verifiedAccountId));
        if (!(workspace instanceof Hold.Held<Long>(Long workspaceGeneration))) return refused(workspace);
        return stamped(
                verifiedAccountId, accountGeneration, new AuthorityScope.Workspace(workspaceId, workspaceGeneration));
    }

    /** The link is read for the binding's exact team, as the transport resolved the actor. */
    @Override
    public Capture captureSlack(VerifiedActor actor, Binding binding, Audience audience) {
        @Nullable Long linked = actor.linkedAccountId();
        if (linked == null
                || actor.nativeActorId().isBlank()
                || binding.teamId().isBlank()
                || !isSlack(audience, binding.connectionId())) return new Capture.Refused();
        Optional<Long> provider = providers.findProviderId(SLACK, PersonSourceNamespace.SLACK_URL);
        if (provider.isEmpty()) return new Capture.Refused();
        long asker = linked;
        long providerId = provider.get();
        Hold<Long> account = hold(
                Guard.ACCOUNT,
                OnBusy.FAIL_WORK,
                () -> accounts.holdLinked(asker, providerId, actor.nativeActorId(), binding.teamId()));
        if (!(account instanceof Hold.Held<Long>(Long accountGeneration))) return refused(account);
        Hold<Long> workspace =
                hold(Guard.WORKSPACE, OnBusy.FAIL_WORK, () -> workspaces.holdMember(binding.workspaceId(), asker));
        if (!(workspace instanceof Hold.Held<Long>)) return refused(workspace);
        Hold<BindingGenerations.ActiveBinding> guard = hold(
                Guard.BINDING,
                OnBusy.FAIL_WORK,
                () -> bindings.holdActive(binding.workspaceId(), binding.connectionId()));
        if (!(guard instanceof Hold.Held<BindingGenerations.ActiveBinding>(var held))) return refused(guard);
        if (!held.teamId().equals(binding.teamId())) return new Capture.Refused();
        long consentEpoch = ScopeStamp.NO_GRANT;
        if (isDirectMessage(audience)) {
            Hold<Long> grant = hold(
                    Guard.GRANT,
                    OnBusy.FAIL_WORK,
                    () -> grants.holdActive(
                            asker,
                            binding.workspaceId(),
                            binding.connectionId(),
                            binding.teamId(),
                            actor.nativeActorId()));
            if (grant instanceof Hold.Busy<Long>) return new Capture.Busy();
            if (grant instanceof Hold.Held<Long>(Long generation)) consentEpoch = generation;
        }
        return new Capture.Stamped(new ScopeStamp(
                asker,
                accountGeneration,
                ScopeStamp.NO_READER_POLICY,
                consentEpoch,
                new AuthorityScope.Slack(
                        binding.workspaceId(), binding.connectionId(), held.generation(), actor.nativeActorId())));
    }

    @Override
    public Recheck recheck(ScopeStamp stamp, Audience audience, OnBusy onBusy) {
        if (stamp.readerEpoch() != ScopeStamp.NO_READER_POLICY) return Recheck.STALE;
        boolean app = isApp(audience) && stamp.consentEpoch() == ScopeStamp.NO_GRANT;
        return switch (stamp.authority()) {
            case AuthorityScope.Personal() -> app ? currentAccount(stamp, onBusy) : Recheck.STALE;
            case AuthorityScope.Workspace(long workspace, long generation) ->
                app
                        ? then(
                                currentAccount(stamp, onBusy),
                                () -> then(
                                        present(hold(
                                                Guard.WORKSPACE,
                                                onBusy,
                                                () -> workspaces.holdMember(workspace, stamp.accountId()))),
                                        () -> currentWorkspace(stamp, workspace, generation)))
                        : Recheck.STALE;
            case AuthorityScope.Slack slack ->
                isSlack(audience, slack.bindingId())
                        ? then(
                                currentAccount(stamp, onBusy),
                                () -> then(
                                        present(hold(
                                                Guard.WORKSPACE,
                                                onBusy,
                                                () -> workspaces.holdMember(slack.workspaceId(), stamp.accountId()))),
                                        () -> currentSlack(stamp, slack, audience, onBusy)))
                        : Recheck.STALE;
        };
    }

    /** The account guard comes first, as in every capture, so two rechecks never wait on each other. */
    private Recheck currentAccount(ScopeStamp stamp, OnBusy onBusy) {
        return matches(
                hold(Guard.ACCOUNT, onBusy, () -> accounts.holdActive(stamp.accountId())), stamp.accountGeneration());
    }

    /** Read under the workspace guard, which every narrowing in the workspace writes: none commits before the caller. */
    private Recheck currentWorkspace(ScopeStamp stamp, long workspace, long generation) {
        return workspaces.holds(
                        new AuthorizationStamp(generation), workspace, () -> Optional.of(Set.of(stamp.accountId())))
                ? Recheck.CURRENT
                : Recheck.STALE;
    }

    /** The binding guard, then the grant that the stamp names, if any: the grant is the last authority row. */
    private Recheck currentSlack(ScopeStamp stamp, AuthorityScope.Slack slack, Audience audience, OnBusy onBusy) {
        Hold<BindingGenerations.ActiveBinding> guard =
                hold(Guard.BINDING, onBusy, () -> bindings.holdActive(slack.workspaceId(), slack.bindingId()));
        if (!(guard instanceof Hold.Held<BindingGenerations.ActiveBinding>(var held))) {
            return guard instanceof Hold.Busy<?> ? Recheck.BUSY : Recheck.STALE;
        }
        if (held.generation() != slack.bindingGeneration()) return Recheck.STALE;
        if (stamp.consentEpoch() == ScopeStamp.NO_GRANT) return Recheck.CURRENT;
        if (!isDirectMessage(audience)) return Recheck.GRANT_ENDED;
        Hold<Long> grant = hold(
                Guard.GRANT,
                onBusy,
                () -> grants.holdActive(
                        stamp.accountId(),
                        slack.workspaceId(),
                        slack.bindingId(),
                        held.teamId(),
                        slack.nativeActorId()));
        return switch (grant) {
            case Hold.Held<Long>(Long current) ->
                current == stamp.consentEpoch() ? Recheck.CURRENT : Recheck.GRANT_ENDED;
            case Hold.Missing<Long> _ -> Recheck.GRANT_ENDED;
            case Hold.Busy<Long> _ -> Recheck.BUSY;
        };
    }

    /**
     * Reads one guard until a writer no longer holds it, at most {@link #READS} times. The skipped read raised no error,
     * so the caller's transaction is still usable for the next read. A guard that stays held counts as busy only
     * when it fails the caller's work; a caller that retries within its own short limit counts it as retried.
     */
    private <T> Hold<T> hold(Guard guard, OnBusy onBusy, Supplier<Hold<T>> read) {
        for (int reads = 1; ; reads++) {
            Hold<T> hold = read.get();
            if (!(hold instanceof Hold.Busy<T>)) {
                if (reads > 1) counter(meters, guard, RECOVERED).increment();
                return hold;
            }
            if (reads == READS || !pause(guard, onBusy, reads)) {
                if (onBusy == OnBusy.RETRY) {
                    counter(meters, guard, RETRIED).increment();
                    return hold;
                }
                counter(meters, guard, BUSY).increment();
                log.atWarn()
                        .addKeyValue("event.name", "mentor.authority.busy")
                        .addKeyValue("mentor.authority.guard", guard.label())
                        .addKeyValue("mentor.authority.reads", reads)
                        .log("A writer held a mentor authority guard through every read; the caller runs the work"
                                + " again later");
                return hold;
            }
        }
    }

    /** Whether the pause ran to its end; an interrupted pause keeps the interrupt and stops the reads. */
    private static boolean pause(Guard guard, OnBusy onBusy, int reads) {
        // A caller that tries again within its own short limit expects held rows; its re-reads are no warning.
        (onBusy == OnBusy.RETRY ? log.atDebug() : log.atWarn())
                .addKeyValue("event.name", "mentor.authority.retry")
                .addKeyValue("mentor.authority.guard", guard.label())
                .addKeyValue("mentor.authority.reads", reads)
                .log("A writer held a mentor authority guard; reading it again");
        try {
            Thread.sleep(PAUSE.multipliedBy(reads));
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static Recheck matches(Hold<Long> hold, long stamped) {
        return switch (hold) {
            case Hold.Held<Long>(Long current) -> current == stamped ? Recheck.CURRENT : Recheck.STALE;
            case Hold.Missing<Long> _ -> Recheck.STALE;
            case Hold.Busy<Long> _ -> Recheck.BUSY;
        };
    }

    private static Recheck present(Hold<Long> hold) {
        return switch (hold) {
            case Hold.Held<Long> _ -> Recheck.CURRENT;
            case Hold.Missing<Long> _ -> Recheck.STALE;
            case Hold.Busy<Long> _ -> Recheck.BUSY;
        };
    }

    /** The next guard is read only while every earlier one holds, so the guards keep their order. */
    private static Recheck then(Recheck first, Supplier<Recheck> next) {
        return first == Recheck.CURRENT ? next.get() : first;
    }

    private static Capture refused(Hold<?> hold) {
        return hold instanceof Hold.Busy<?> ? new Capture.Busy() : new Capture.Refused();
    }

    private static Capture stamped(long account, long accountGeneration, AuthorityScope authority) {
        return new Capture.Stamped(new ScopeStamp(
                account, accountGeneration, ScopeStamp.NO_READER_POLICY, ScopeStamp.NO_GRANT, authority));
    }

    private static boolean isApp(Audience audience) {
        return audience.transport() == Transport.APP && audience.connectionId() == null;
    }

    private static boolean isSlack(Audience audience, long connectionId) {
        return audience.transport() == Transport.SLACK && Objects.equals(audience.connectionId(), connectionId);
    }

    /**
     * Whether the Slack audience is a one-to-one DM, the only place a personal grant applies (ADR 0161 decision 7).
     * Slack names a direct message channel with a leading {@code D}; a group DM or a channel never gets one.
     */
    private static boolean isDirectMessage(Audience audience) {
        return audience.containerId().startsWith("D");
    }

    private static Counter counter(MeterRegistry meters, Guard guard, String outcome) {
        return Counter.builder(MentorMetrics.AUTHORITY_BUSY)
                .description("Mentor authority guards that a writer held, by guard and outcome")
                .tag("guard", guard.label())
                .tag("outcome", outcome)
                .register(meters);
    }

    /** The authority rows, in the order every capture and recheck reads them. */
    private enum Guard {
        ACCOUNT,
        WORKSPACE,
        BINDING,
        GRANT;

        String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
