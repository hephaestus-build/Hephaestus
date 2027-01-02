package de.tum.cit.aet.hephaestus.plans.steps;

import de.tum.cit.aet.hephaestus.plans.goals.GoalRemovals;
import de.tum.cit.aet.hephaestus.plans.goals.Goals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** What a person changed for themself goes with the account, and no preview for an admin counts it. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@ErasesColumns("plan_step.account_id")
class PlansDataOwner implements DataOwner {
    private final OwnedStores local;
    private final Goals goals;
    private final GoalRemovals removedGoals;
    private final PlanStepExport steps;
    private final PlanStepRepository changes;
    private final OwnerScope owners;
    private final ObjectMapper mapper;

    PlansDataOwner(
            PersonDataRows operations,
            PlansPersonDataCatalog catalog,
            Goals goals,
            GoalRemovals removedGoals,
            PlanStepExport steps,
            PlanStepRepository changes,
            OwnerScope owners,
            ObjectMapper mapper) {
        this.local = OwnedStores.of(operations, catalog);
        this.goals = goals;
        this.removedGoals = removedGoals;
        this.steps = steps;
        this.changes = changes;
        this.owners = owners;
        this.mapper = mapper;
    }

    @Override
    public Owner owner() {
        return Owner.PLANS;
    }

    @Override
    public Map<String, Step> stores() {
        return local.steps();
    }

    @Override
    public void eraseReferences(long accountId) {
        removedGoals.eraseAccount(accountId);
        owners.ofJob(accountId);
        changes.deleteAllOf(accountId);
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Selected selected) return local.records(selected);
        long account = ((Current) request).accountId();
        return List.of(
                new Section(PortableField.GOALS, mapper.valueToTree(goals.ofAccount(account))),
                new Section(PortableField.PLAN_STEPS, mapper.valueToTree(steps.steps(account))));
    }
}
