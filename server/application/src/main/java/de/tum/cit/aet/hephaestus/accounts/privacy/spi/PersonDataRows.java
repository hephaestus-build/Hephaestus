package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** A person's stores include workspaces the person left. The stores themselves are not Spring beans. */
@Component
@ConditionalOnServerRole
public class PersonDataRows {
    @WorkspaceAgnostic("An access request selects the verified person's rows in every workspace")
    public PersonDataSelection select(PersonDataContributor store, PersonScope person) {
        return store.select(person);
    }

    @WorkspaceAgnostic("An erasure checks every workspace for remaining rows of this person")
    PersonDataSelection left(PersonDataContributor store, PersonScope person) {
        return store.left(person);
    }

    @WorkspaceAgnostic("Check the frozen selection against this person's current rows across workspaces before erasure")
    void prepare(PersonDataContributor store, PersonDataSelection selection, PersonScope person) {
        store.prepareErasure(selection, person);
    }

    @WorkspaceAgnostic("The approved export names this person's selected rows across workspaces")
    public List<JsonNode> export(PersonDataCatalog.Store store, PersonDataSelection selection, PersonScope person) {
        return store.export(selection, person);
    }

    @WorkspaceAgnostic("The erasure selection and frozen person scope cover all of the person's workspaces")
    long erase(PersonDataContributor store, PersonDataSelection selection, PersonScope person) {
        // A step that re-applies its redaction redacts only the rows that still name the person, on its first pass
        // too: a row that a sync gave another author by now is no longer theirs.
        if (store instanceof StillMatchingErasure matching && matching.reapplyOnRetry())
            return matching.eraseStillMatching(selection, person);
        return store.erase(selection, person);
    }

    @WorkspaceAgnostic("A repair removes what a write stored again for an erased person in any workspace")
    public long eraseStillMatching(StillMatchingErasure store, PersonDataSelection selection, PersonScope person) {
        return store.eraseStillMatching(selection, person);
    }
}
