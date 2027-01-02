package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationAccountErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class MentoringDataOwner implements DataOwner {
    private final OwnedStores local;
    private final List<ConversationAccountErasure> references;
    private final ConversationExport personal;

    MentoringDataOwner(
            PersonDataRows operations,
            PersonDataCatalog.ConversationStores[] catalogs,
            ConversationExport personal,
            List<ConversationAccountErasure> references) {
        local = OwnedStores.of(operations, catalogs);
        this.personal = personal;
        this.references = List.copyOf(references);
    }

    @Override
    public Map<String, Step> stores() {
        return local.steps();
    }

    @Override
    public void eraseReferences(long accountId) {
        references.forEach(reference -> reference.eraseAccount(accountId));
    }

    @Override
    public Owner owner() {
        return Owner.MENTORING;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return local.records((Selected) request);
        return personal.sections(current.accountId());
    }
}
