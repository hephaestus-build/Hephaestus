package de.tum.cit.aet.hephaestus.work.people;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRootDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.DirectoryAccountDTO;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record WorkspaceDirectoryDTO(
        @NonNull List<DirectoryAccountDTO> accounts,
        @NonNull List<TeamRootDTO> roots,
        @NonNull List<TeamInfoDTO> teams,
        @NonNull List<DirectoryWorkDTO> work,
        @Nullable Long rosterConnectionId) {

    public record DirectoryWorkDTO(
            @NonNull String accountId,
            @NonNull ProviderReference item,
            @Nullable ReviewDecision reviewDecision,
            @Nullable CheckState checks) {}
}
