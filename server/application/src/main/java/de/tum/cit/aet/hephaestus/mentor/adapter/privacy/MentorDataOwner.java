package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Done;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.EraseReferences;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.export.MentorAccountErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class MentorDataOwner implements DataOwner {
    private final OwnedStores local;
    private final List<MentorAccountErasure> references;
    private final MentorExport mentor;

    MentorDataOwner(
            PersonDataCatalog.MentorStores[] catalogs, MentorExport mentor, List<MentorAccountErasure> references) {
        local = OwnedStores.of(catalogs);
        this.mentor = mentor;
        this.references = List.copyOf(references);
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
        references.forEach(reference -> reference.eraseAccount(account.accountId()));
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
