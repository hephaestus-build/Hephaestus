package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface WorkspaceMirrorSources extends Repository<Item, Long> {
    /** The stored repositories whose item is live in the workspace. A null connection selects all of them. */
    @Query(value = "SELECT DISTINCT place.id " + ScmItemQueryRepository.ROOTS + """
              WHERE root.workspace_id=:workspaceId AND (CAST(:connectionId AS bigint) IS NULL OR c.connection_id=:connectionId)
            """, nativeQuery = true)
    List<Long> repositoryIds(long workspaceId, @Nullable Long connectionId);
}
