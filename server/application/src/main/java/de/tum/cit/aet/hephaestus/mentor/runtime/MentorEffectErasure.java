package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.RetractState;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectOutcomes;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEffectRetractions;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractOutcome.Code;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractRef;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
public class MentorEffectErasure implements MentorEffectRetractions, EffectOutcomes {
    private final MentorEffects effects;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;

    MentorEffectErasure(MentorEffects effects, OwnerScope owners, PlatformTransactionManager transactions) {
        this.effects = effects;
        this.owners = owners;
        this.transactions = new TransactionTemplate(transactions);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public List<RetractRef> retractForErasure(long accountId) {
        var teams = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(accountId);
            return effects.memberTeams(accountId);
        }));
        var pairs = new ArrayList<RetractRef>(Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(accountId);
            return effects.retractPersonal(accountId);
        })));
        for (var team : teams) {
            pairs.addAll(Objects.requireNonNull(transactions.execute(status -> {
                owners.ofTeamJob(team.getWorkspace(), team.getTeam());
                return effects.retractTeam(accountId, team.getTeam(), team.getWorkspace());
            })));
        }
        return List.copyOf(pairs);
    }

    /** An original that is gone or was never posted needs no removal. */
    @Override
    public Map<EffectRef, RetractOutcome> of(Collection<EffectRef> originals) {
        var found = new HashMap<EffectRef, RetractOutcome>();
        Instant now = Instant.now();
        for (RetractState state : effects.retractStates(originals)) {
            found.put(new EffectRef(state.getOriginalId()), outcome(state, now));
        }
        var outcomes = new HashMap<EffectRef, RetractOutcome>();
        for (EffectRef original : originals) {
            outcomes.put(original, found.getOrDefault(original, new RetractOutcome(Code.ABSENT, null)));
        }
        return Map.copyOf(outcomes);
    }

    @Override
    public Map<EffectRef, String> slackLocators(Collection<EffectRef> originals) {
        var locators = new HashMap<EffectRef, String>();
        for (RetractState state : effects.retractStates(originals)) {
            String channel = "slack:" + state.getRouteTeam() + "/" + state.getRouteChannel();
            @Nullable String posted = state.getProviderRef();
            @Nullable String thread = state.getRouteOutboundParent();
            locators.put(
                    new EffectRef(state.getOriginalId()),
                    posted != null
                            ? channel + "/" + posted
                            : channel + "?after=" + state.getRouteSourceTs()
                                    + (thread == null ? "" : "&thread=" + thread));
        }
        return Map.copyOf(locators);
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
