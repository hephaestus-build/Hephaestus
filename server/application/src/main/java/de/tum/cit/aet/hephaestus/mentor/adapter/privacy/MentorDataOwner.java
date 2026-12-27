package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Done;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.EraseReferences;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.memory.PersonalGoalErasureAdapter;
import de.tum.cit.aet.hephaestus.mentor.slack.adapter.SlackPersonalContextErasureAdapter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class MentorDataOwner implements DataOwner {
    private final OwnedStores local;
    private final PersonalGoalErasureAdapter goal;
    private final SlackPersonalContextErasureAdapter slack;
    private final MentorExport mentor;

    MentorDataOwner(
            PersonDataCatalog.MentorStores[] catalogs,
            MentorExport mentor,
            PersonalGoalErasureAdapter goal,
            SlackPersonalContextErasureAdapter slack) {
        local = OwnedStores.of(catalogs);
        this.mentor = mentor;
        this.goal = goal;
        this.slack = slack;
    }

    @Override
    public Map<String, Policy> stores() {
        return local.policies();
    }

    @Override
    public Found find(Search search) {
        return local.find(search);
    }

    @Override
    public Result erase(Removal removal) {
        if (!(removal instanceof EraseReferences account)) return local.erase(removal);
        goal.eraseAccount(account.accountId());
        slack.eraseAccount(account.accountId());
        return new Done(0);
    }

    @Override
    public Owner owner() {
        return Owner.MENTOR;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return local.records((Frozen) request);
        return mentor.sections(current.accountId());
    }
}
