package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.CitedTeamVersions;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CitedTeamVersionsAdapter implements CitedTeamVersions {
    private final SubmittedVersions versions;

    @Override
    public boolean holdAvailable(long workspaceId, Ref version) {
        return versions.hold(workspaceId, new SubmittedVersions.Ref(version.teamItemId(), version.versionId()))
                == SubmittedVersions.State.AVAILABLE;
    }

    @Override
    public Map<UUID, Long> itemsOf(long workspaceId, Collection<UUID> versionIds) {
        return versions.itemsOf(workspaceId, versionIds);
    }
}
