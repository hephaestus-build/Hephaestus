package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemoval;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.RetractState;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectOutcomes;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEffectRetractions;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorErasureRemovals;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractOutcome.Code;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A person's erasure removes the mentor's Slack posts first (MENTOR-RUNTIME-CONTRACT § Retract → Erasure ports). Phase 1
 * writes the retracts: the person's own effects under the person's binding, and the effects of each team question that
 * they asked under that team's binding, each in its own transaction. A team binding never holds an account, so the two
 * cannot share one. The erasure's later passes read how each removal ended by effect ids.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
public class MentorEffectErasure implements MentorEffectRetractions, EffectOutcomes, MentorErasureRemovals {
    /** A refusal that says no connection could run the removal, so the administrator checks the connection. */
    private static final Set<String> NO_CONNECTION = Set.of("NO_CONNECTION", "NOT_CONFIGURED", "CREDENTIAL_UNREADABLE");

    private final MentorEffects effects;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;
    private final TransactionTemplate reads;
    private final Clock clock;

    MentorEffectErasure(
            MentorEffects effects, OwnerScope owners, PlatformTransactionManager transactions, Clock clock) {
        this.effects = effects;
        this.clock = clock;
        this.owners = owners;
        this.transactions = new TransactionTemplate(transactions);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.reads = new TransactionTemplate(transactions);
        this.reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.reads.setReadOnly(true);
    }

    @Override
    public List<RetractRef> retractForErasure(long accountId) {
        var teams = memberTeams(accountId);
        var pairs = new ArrayList<RetractRef>(Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(accountId);
            return effects.retractPersonal(accountId);
        })));
        pairs.addAll(retractTeams(accountId, teams));
        return List.copyOf(pairs);
    }

    @Override
    public void retractPersonal(long accountId, Consumer<List<ExternalRemoval>> record) {
        var teams = memberTeams(accountId);
        transactions.executeWithoutResult(status -> {
            owners.ofJob(accountId);
            var _ = effects.retractPersonal(accountId);
            record.accept(removals(accountId));
        });
        var _ = retractTeams(accountId, teams);
    }

    private List<MentorEffectRepository.MemberTeam> memberTeams(long accountId) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(accountId);
            return effects.memberTeams(accountId);
        }));
    }

    private List<RetractRef> retractTeams(long accountId, List<MentorEffectRepository.MemberTeam> teams) {
        var pairs = new ArrayList<RetractRef>();
        for (var team : teams) {
            pairs.addAll(Objects.requireNonNull(transactions.execute(status -> {
                owners.ofTeamJob(team.getWorkspace(), team.getTeam());
                return effects.retractTeam(accountId, team.getTeam(), team.getWorkspace());
            })));
        }
        return pairs;
    }

    /**
     * The person's own erasure retracts, read under the person's binding in a transaction of its own: the erasure step
     * calls this while it holds its request, and the binding must not outlive the read. A retract's own deadline still
     * decides when {@link #of} ends a removal; the erasure's shorter wait bound counts from {@code enqueuedAt}.
     */
    @Override
    public List<ExternalRemoval> personal(long accountId) {
        return Objects.requireNonNull(reads.execute(status -> {
            owners.ofJob(accountId);
            return removals(accountId);
        }));
    }

    /** Runs in a transaction that holds the person's binding. */
    private List<ExternalRemoval> removals(long accountId) {
        var retracts = effects.personalErasureRetracts(accountId);
        if (retracts.isEmpty()) return List.of();
        // One read of the states decides each removal: an original that a disconnect deleted after the retract list was
        // read is left out, so the erasure's record lists it as gone from its rows, never as removed by Slack.
        var rows = effects.retractStates(retracts.stream()
                .map(retract -> new EffectRef(retract.getOriginalId()))
                .toList());
        var locators = new HashMap<UUID, String>();
        for (RetractState state : rows) locators.put(state.getOriginalId(), locator(state));
        var outcomes = outcomes(rows, clock.instant());
        var removals = new ArrayList<ExternalRemoval>();
        for (var retract : retracts) {
            @Nullable String locator = locators.get(retract.getOriginalId());
            @Nullable RetractOutcome outcome = outcomes.get(retract.getOriginalId());
            if (locator == null || outcome == null) continue;
            removals.add(new ExternalRemoval(
                    retract.getOriginalId(),
                    retract.getWorkspaceId(),
                    locator,
                    retract.getActionId(),
                    retract.getEnqueuedAt(),
                    state(outcome)));
        }
        return List.copyOf(removals);
    }

    /** A removal's state from how its retract ended. */
    static ExternalRemoval.State state(RetractOutcome outcome) {
        return switch (outcome.code()) {
            case PENDING -> ExternalRemoval.State.PENDING;
            case DELIVERED -> ExternalRemoval.State.DELETED;
            case ABSENT -> ExternalRemoval.State.ALREADY_GONE;
            case UNCONFIRMED -> ExternalRemoval.State.NOT_CONFIRMED_GONE;
            case REFUSED ->
                NO_CONNECTION.contains(Objects.requireNonNull(outcome.reason()))
                        ? ExternalRemoval.State.NOT_CONFIGURED
                        : ExternalRemoval.State.NOT_DELETABLE;
        };
    }

    /** An original that is gone or was never posted needs no removal. */
    @Override
    public Map<EffectRef, RetractOutcome> of(Collection<EffectRef> originals) {
        var found = outcomes(effects.retractStates(originals), clock.instant());
        var outcomes = new HashMap<EffectRef, RetractOutcome>();
        for (EffectRef original : originals) {
            outcomes.put(original, found.getOrDefault(original.effectId(), new RetractOutcome(Code.ABSENT, null)));
        }
        return Map.copyOf(outcomes);
    }

    /**
     * Each found original's outcome from its retract rows. The erasure's wait and {@link #of} both read it here, so one
     * rule decides an original that more than one retract removes.
     */
    private static Map<UUID, RetractOutcome> outcomes(List<RetractState> rows, Instant now) {
        var outcomes = new HashMap<UUID, RetractOutcome>();
        for (RetractState state : rows) outcomes.put(state.getOriginalId(), outcome(state, now));
        return outcomes;
    }

    @Override
    public Map<EffectRef, String> slackLocators(Collection<EffectRef> originals) {
        var locators = new HashMap<EffectRef, String>();
        for (RetractState state : effects.retractStates(originals)) {
            locators.put(new EffectRef(state.getOriginalId()), locator(state));
        }
        return Map.copyOf(locators);
    }

    /** The original's Slack locator, ids only: its own message once known, else the place it went after its source. */
    private static String locator(RetractState state) {
        String channel = "slack:" + state.getRouteTeam() + "/" + state.getRouteChannel();
        @Nullable String posted = state.getProviderRef();
        @Nullable String thread = state.getRouteOutboundParent();
        return posted != null
                ? channel + "/" + posted
                : channel + "?after=" + state.getRouteSourceTs() + (thread == null ? "" : "&thread=" + thread);
    }

    /**
     * The retract's own deadline decides the end: before it, an open or unconfirmed removal is pending; after it, the
     * removal stays unconfirmed. An expired retract never confirmed its removal either.
     */
    static RetractOutcome outcome(RetractState state, Instant now) {
        @Nullable Instant deadline = state.getRetractDeadline();
        if (deadline == null) {
            // No retract: a withdrawn, refused or expired original was never posted, except a retention notice, which
            // phase 1 always retracts. One that may have been posted waits for phase 1.
            @Nullable String original = state.getOriginalOutcome();
            boolean posted = original == null || original.equals("DELIVERED") || original.equals("UNCONFIRMED");
            return new RetractOutcome(posted ? Code.PENDING : Code.ABSENT, null);
        }
        boolean open = now.isBefore(deadline);
        @Nullable String retract = state.getRetractOutcome();
        if (retract == null || retract.equals("UNCONFIRMED")) {
            return new RetractOutcome(open ? Code.PENDING : Code.UNCONFIRMED, null);
        }
        return switch (retract) {
            case "DELIVERED" -> new RetractOutcome(Code.DELIVERED, null);
            case "REFUSED" -> {
                String reason = Objects.requireNonNull(state.getRetractRefusal());
                yield reason.equals("ABSENT")
                        ? new RetractOutcome(Code.ABSENT, null)
                        : new RetractOutcome(Code.REFUSED, reason);
            }
            default -> new RetractOutcome(Code.UNCONFIRMED, null);
        };
    }
}
