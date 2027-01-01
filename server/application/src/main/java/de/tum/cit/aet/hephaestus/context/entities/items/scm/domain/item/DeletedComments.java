package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.PostedComments;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class DeletedComments {
    private final ScmItemRows items;
    private final PostedComments comments;

    @Transactional(readOnly = true)
    public List<String> present(long workspaceId, long parent) {
        return items.commented(workspaceId, parent).stream()
                .flatMap(item -> comments.present(workspaceId, item.getId()).stream())
                .toList();
    }

    public void mark(long workspaceId, long parent, List<String> refs) {
        for (var item : items.commented(workspaceId, parent)) {
            comments.removed(workspaceId, item.getId(), refs);
        }
    }
}
