package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecretOwner;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class ArtifactKeys implements SystemSecretOwner {
    private final ArtifactRepository rows;
    private final Workspaces workspaces;
    private final OwnerScope owners;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Rotate the object keys in each workspace under its own row policy")
    public int resealWithActiveKey(SystemSecrets secrets) {
        int[] changed = {0};
        for (long workspace : workspaces.allIds().stream().sorted().toList()) {
            owners.inWorkspaceJob(workspace, () -> {
                var cursor = new UUID(0, 0);
                while (true) {
                    var keys = rows.lockKeys(workspace, cursor);
                    if (keys.isEmpty()) return;
                    for (var row : keys) {
                        var sealed = row.getObjectKey();
                        if (secrets.isSealedWithActiveKey(sealed)) continue;
                        var key = ObjectKey.open(secrets, workspace, row.getId(), sealed);
                        changed[0] += rows.reseal(workspace, row.getId(), key.seal(secrets, workspace, row.getId()));
                    }
                    cursor = keys.getLast().getId();
                }
            });
        }
        return changed[0];
    }
}
