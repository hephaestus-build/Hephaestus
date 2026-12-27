package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.PostedComments;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

// Shared mirrors need an unbound transaction to reach every workspace. A failure rolls back the
// deletion, so the inbox or the next check can try it again.
@Component
@ConditionalOnServerRole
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
