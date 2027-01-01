package de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.UserInfoDTO;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * The commits of a pull request or merge request at its current head.
 *
 * @param total the commit count: counted in the Git mirror when {@code commits} was read there, otherwise the count
 *     that the tool reported; null when neither is known
 * @param commits oldest first, read from the Git mirror; empty when the mirror could not be read
 * @param partial whether {@code commits} holds fewer commits than the work has
 */
public record WorkCommitsDTO(
        @Nullable Integer total,
        @NonNull List<WorkCommitDTO> commits,
        @NonNull Boolean partial) {
    /**
     * @param title the first line of the message
     * @param author the account that the tool names as the author; null when it names none
     */
    public record WorkCommitDTO(
            @NonNull String sha,
            @NonNull String title,
            @NonNull Instant authoredAt,
            @Nullable UserInfoDTO author,
            @Nullable String url) {}
}
