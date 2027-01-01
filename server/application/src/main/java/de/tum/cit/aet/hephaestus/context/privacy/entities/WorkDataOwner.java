package de.tum.cit.aet.hephaestus.context.privacy.entities;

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
    public Map<String, Policy> stores() {
        return local.policies();
    }

    @Override
    public Found find(Search search) {
        if (!(search instanceof Sources(var person))) return local.find(search);
        return new Person(person.withSources(
                sources(PersonSourceScope.CONVERSATIONS, person),
                sources(PersonSourceScope.DOCUMENTS, person),
                sources(PersonSourceScope.SCM_SOURCES, person)));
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
    public Result erase(Removal removal) {
        return local.erase(removal);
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
