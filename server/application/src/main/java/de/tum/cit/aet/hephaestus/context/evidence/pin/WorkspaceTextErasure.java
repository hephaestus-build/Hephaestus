package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("An admitted erasure searches each workspace with only the words written there")
@RequiredArgsConstructor
class WorkspaceTextErasure implements TextErasure {
    private final Workspaces workspaces;
    private final List<Store> stores;

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public void erase(UUID requestId, PersonScope person) {
        for (long workspace : workspaces.allIds()) {
            var request = new Request(requestId, workspace, person);
            var matcher = new ErasedText(person.names());
            for (var store : stores) store.collect(request, matcher::collect);
            if (!matcher.participated()) continue;
            for (var store : stores) store.replace(request, matcher);
        }
        for (var store : stores) store.clear(person);
    }
}
