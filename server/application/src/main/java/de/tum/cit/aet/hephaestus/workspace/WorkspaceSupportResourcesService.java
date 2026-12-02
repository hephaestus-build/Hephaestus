package de.tum.cit.aet.hephaestus.workspace;

import de.tum.cit.aet.hephaestus.core.settings.spi.OperatorStatementQuery;
import de.tum.cit.aet.hephaestus.workspace.dto.SupportResourcesDTO;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSupportResources;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WorkspaceSupportResourcesService implements WorkspaceSupportResources {
    private final WorkspaceRepository workspaces;
    private final OperatorStatementQuery operator;

    @Transactional(readOnly = true)
    public SupportResourcesDTO effective(long workspaceId) {
        return resolve(workspaceId);
    }

    @Override
    @Transactional(readOnly = true)
    public @Nullable String effectiveText(long workspaceId) {
        return resolve(workspaceId).text();
    }

    private SupportResourcesDTO resolve(long workspaceId) {
        var own = workspaces.findSupportResources(workspaceId);
        if (own.isPresent()) {
            return new SupportResourcesDTO(own.get(), SupportResourcesDTO.Source.WORKSPACE);
        }
        String instance = operator.operatorStatement().supportResources();
        return new SupportResourcesDTO(instance, instance == null ? null : SupportResourcesDTO.Source.INSTANCE);
    }
}
