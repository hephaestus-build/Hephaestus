package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Live items of the index, without a database. */
public final class ScmItemRowFixtures {
    private ScmItemRowFixtures() {}

    private record Node(
            long getId,
            long getWorkspaceId,
            String getKind,
            long getRowId,
            String getTool,
            boolean getRemoved,
            Long getConnectionId,
            @Nullable Long getConnectedProviderId,
            @Nullable String getHolderKind,
            @Nullable Long getHolderRowId,
            boolean getHolderRemoved,
            long getRootId,
            long getRepositoryId,
            boolean getRootRemoved)
            implements ScmItemQueryRepository.Node {}

    public static ScmItemQueryRepository.Node repository(
            long workspaceId, long id, long sourceId, String tool, long connectionId) {
        return new Node(
                id,
                workspaceId,
                tool.equals("GITHUB") ? ItemKind.GITHUB_REPOSITORY : ItemKind.GITLAB_PROJECT,
                sourceId,
                tool,
                false,
                connectionId,
                null,
                null,
                null,
                true,
                id,
                sourceId,
                false);
    }

    /** An issue or a change below {@code repository}. */
    public static ScmItemQueryRepository.Node work(
            ScmItemQueryRepository.Node repository, long id, ItemKind kind, long sourceId) {
        var connection = Objects.requireNonNull(repository.getConnectionId());
        return new Node(
                id,
                repository.getWorkspaceId(),
                kind.value(),
                sourceId,
                Objects.requireNonNull(repository.getTool()),
                false,
                connection,
                null,
                null,
                null,
                true,
                repository.getId(),
                repository.getRowId(),
                false);
    }
}
