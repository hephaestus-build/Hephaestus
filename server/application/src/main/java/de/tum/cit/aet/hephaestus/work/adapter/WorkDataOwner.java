package de.tum.cit.aet.hephaestus.work.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class WorkDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ObjectMapper mapper;
    private final CapturedVersions work;

    WorkDataOwner(ObjectMapper mapper, PersonDataCatalog.WorkStores[] catalogs, CapturedVersions work) {
        local = OwnedStores.of(catalogs);
        this.mapper = mapper;
        this.work = work;
    }

    @Override
    public Set<String> stores() {
        return local.names();
    }

    @Override
    public Owner owner() {
        return Owner.WORK;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return local.records((Frozen) request);
        return List.of(
                new Section(PortableField.CAPTURED_WORK, mapper.valueToTree(work.versions(current.accountId()))));
    }
}
