package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class MentorDataOwner implements DataOwner {
    private final OwnedStores local;
    private final MentorExport mentor;

    MentorDataOwner(PersonDataCatalog.MentorStores[] catalogs, MentorExport mentor) {
        local = OwnedStores.of(catalogs);
        this.mentor = mentor;
    }

    @Override
    public Set<String> stores() {
        return local.names();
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
