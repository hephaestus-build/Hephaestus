package de.tum.cit.aet.hephaestus.mentoring.conversations.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.mentoring.conversations.metrics.ConversationMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.Audience;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.Transport;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Locale;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Captures the app's account and workspace authority under the guards used by revocation. */
@Slf4j
@Component
@ConditionalOnServerRole
@Transactional(propagation = Propagation.MANDATORY)
class LocalConversationAuthorization implements ConversationAuthorization {
    /** Reads of one guard before it answers busy. */
    static final int READS = 3;
    /** The pause before the second read; each later pause is one step longer. */
    static final Duration PAUSE = Duration.ofMillis(25);

    private static final String RECOVERED = "recovered";
    private static final String BUSY = "busy";
    private static final String RETRIED = "retried";

    private final AccountGenerations accounts;
    private final AuthorityGenerations workspaces;
    private final Members members;
    private final MeterRegistry meters;

    LocalConversationAuthorization(
            AccountGenerations accounts, AuthorityGenerations workspaces, Members members, MeterRegistry meters) {
        this.accounts = accounts;
        this.workspaces = workspaces;
        this.members = members;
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

    @Override
    public Recheck recheck(ScopeStamp stamp, Audience audience, OnBusy onBusy) {
        if (stamp.readerEpoch() != ScopeStamp.NO_READER_POLICY) return Recheck.STALE;
        boolean app = isApp(audience) && stamp.consentEpoch() == ScopeStamp.NO_GRANT;
        return switch (stamp.authority()) {
            case AuthorityScope.Personal() -> app ? currentAccount(stamp, onBusy) : Recheck.STALE;
            case AuthorityScope.Workspace(long workspace, long _) ->
                app
                        ? then(currentAccount(stamp, onBusy), () -> currentMember(stamp, workspace, onBusy))
                        : Recheck.STALE;
        };
    }

    @Override
    public Recheck holdMember(long accountId, long workspaceId, OnBusy onBusy) {
        return then(
                held(hold(Guard.ACCOUNT, onBusy, () -> accounts.holdActive(accountId))),
                () -> held(hold(Guard.MEMBERSHIP, onBusy, () -> membership(workspaceId, accountId))));
    }

    private Hold<Boolean> membership(long workspaceId, long accountId) {
        return switch (members.tryHold(workspaceId, accountId)) {
            case ACTIVE -> new Hold.Held<>(true);
            case INACTIVE -> Hold.missing();
            case BUSY -> new Hold.Busy<>();
        };
    }

    private static Recheck held(Hold<?> hold) {
        return switch (hold) {
            case Hold.Held<?> _ -> Recheck.CURRENT;
            case Hold.Missing<?> _ -> Recheck.STALE;
            case Hold.Busy<?> _ -> Recheck.BUSY;
        };
    }

    /** The account guard comes first, as in every capture, so two rechecks never wait on each other. */
    private Recheck currentAccount(ScopeStamp stamp, OnBusy onBusy) {
        return matches(
                hold(Guard.ACCOUNT, onBusy, () -> accounts.holdActive(stamp.accountId())), stamp.accountGeneration());
    }

    private Recheck currentMember(ScopeStamp stamp, long workspace, OnBusy onBusy) {
        return held(hold(Guard.WORKSPACE, onBusy, () -> workspaces.holdMember(workspace, stamp.accountId())));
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
                        .addKeyValue("event.name", "conversation.authority.busy")
                        .addKeyValue("conversation.authority.guard", guard.label())
                        .addKeyValue("conversation.authority.reads", reads)
                        .log("A writer held a conversation authority guard through every read; the caller runs the work"
                                + " again later");
                return hold;
            }
        }
    }

    /** Whether the pause ran to its end; an interrupted pause keeps the interrupt and stops the reads. */
    private static boolean pause(Guard guard, OnBusy onBusy, int reads) {
        // A caller that tries again within its own short limit expects held rows; its re-reads are no warning.
        (onBusy == OnBusy.RETRY ? log.atDebug() : log.atWarn())
                .addKeyValue("event.name", "conversation.authority.retry")
                .addKeyValue("conversation.authority.guard", guard.label())
                .addKeyValue("conversation.authority.reads", reads)
                .log("A writer held a conversation authority guard; reading it again");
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

    private static Counter counter(MeterRegistry meters, Guard guard, String outcome) {
        return Counter.builder(ConversationMetrics.AUTHORITY_BUSY)
                .description("Conversation authority guards that a writer held, by guard and outcome")
                .tag("guard", guard.label())
                .tag("outcome", outcome)
                .register(meters);
    }

    /** The authority rows, in the order every capture and recheck reads them. */
    private enum Guard {
        ACCOUNT,
        WORKSPACE,
        MEMBERSHIP;

        String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
