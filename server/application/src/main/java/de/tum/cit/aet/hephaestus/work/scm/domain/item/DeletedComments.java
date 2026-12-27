package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.spi.PostedComments;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

// The GitHub event handler opens the unbound transaction for the deletion. GitLab reconciliation
// opens one for all confirmed notes of a parent before it binds the mirror write to one workspace.
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class DeletedComments {
    private final ScmItemSourceQuery sources;
    private final PostedComments comments;

    public void mark(
            long repository, IdentityProviderType provider, long parent, boolean nativeParent, List<String> refs) {
        for (var item : sources.commentItems(repository, provider.name(), parent, nativeParent)) {
            comments.removed(item.getWorkspaceId(), item.getItemId(), refs);
        }
    }
}
