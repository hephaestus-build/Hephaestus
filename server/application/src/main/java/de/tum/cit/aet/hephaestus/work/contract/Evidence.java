package de.tum.cit.aet.hephaestus.work.contract;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** What Work knows about the item that a finding is about. */
public interface Evidence {
    /**
     * The place of the item at its provider, as Work knows it now, with the commits of {@code version}. Ask again before
     * each write: a repository can get a new path, and a workspace can stop monitoring it.
     *
     * <p>Empty when the item is not a stored issue, pull request or review of this workspace, when the work was deleted,
     * and when the workspace does not monitor its repository.
     */
    Optional<Place> place(ItemRef item, ItemVersion version);

    /** The work that holds copies of feedback on the item. Empty in the same cases as {@link #place}. */
    Optional<Work> work(long workspaceId, long itemId);

    /**
     * @param serverUrl the address of the provider instance that owns the work
     * @param subject {@code path#number} for a pull request and {@code path/issues/number} for an issue on GitHub,
     *     {@code path!number} for a merge request and {@code path#number} for an issue on GitLab
     * @param nativeId the provider's own ID of the work, which proves that the number still names it
     * @param base the commit that the version is compared with; null when the version has none
     * @param head the commit that was reviewed; null when the version names none
     */
    record Place(
            IntegrationKind provider,
            String serverUrl,
            String subject,
            long nativeId,
            @Nullable String base,
            @Nullable String head) {}

    /**
     * A review shares the work and the author of its pull request.
     *
     * @param target the identity that a new repository path does not change: {@code github:<repository id>#<number>},
     *     {@code gitlab:<project id>!<iid>} for a merge request, or {@code gitlab:<project id>#<iid>} for an issue
     * @param serverUrl the address of the provider instance that owns the work
     * @param path the path of the repository now
     */
    record Work(
            String target,
            String serverUrl,
            String path,
            long itemId,
            @Nullable Long authorActorId,
            @Nullable Instant createdAt) {}
}
