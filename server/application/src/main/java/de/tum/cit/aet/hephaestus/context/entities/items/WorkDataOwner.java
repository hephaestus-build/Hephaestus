package de.tum.cit.aet.hephaestus.context.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.adapter.CapturedVersions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class WorkDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ObjectMapper mapper;
    private final List<SourcePeople> people;
    private final CapturedVersions work;

    WorkDataOwner(
            PersonDataRows operations,
            ObjectMapper mapper,
            PersonDataCatalog.WorkStores[] catalogs,
            List<SourcePeople> people,
            CapturedVersions work) {
        local = OwnedStores.of(operations, catalogs);
        this.mapper = mapper;
        this.people = List.copyOf(people);
        this.work = work;
    }

    @Override
    public Map<String, Step> stores() {
        return local.steps();
    }

    @Override
    public PersonScope withSources(PersonScope person) {
        return person.withSources(
                sources(PersonSourceScope.CONVERSATIONS, person),
                sources(PersonSourceScope.DOCUMENTS, person),
                sources(PersonSourceScope.SCM_SOURCES, person));
    }

    /** The store of captured work finds it by account, so the scope needs no ids of that work. */
    private List<Long> sources(PersonSourceScope scope, PersonScope person) {
        return people.stream()
                .filter(holder -> holder.scope() == scope)
                .flatMap(holder -> holder.sourceIds(person).stream())
                .distinct()
                .sorted()
                .toList();
    }

    @Override
    public Owner owner() {
        return Owner.WORK;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return local.records((Selected) request);
        return List.of(
                new Section(PortableField.CAPTURED_WORK, mapper.valueToTree(work.versions(current.accountId()))));
    }
}
