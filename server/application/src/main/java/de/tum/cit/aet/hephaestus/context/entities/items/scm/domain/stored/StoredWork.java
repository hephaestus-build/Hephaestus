package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What an issue and a change have in common. It names people by their row, and has no link to other work.
 *
 * @param nativeId null while only another object told of the work
 * @param title null while only another object told of the work: no review reads it then
 * @param state null when the tool did not say it yet
 * @param authoredTextErased whether an erasure took the author and their words off the work
 */
public record StoredWork(
        long id,
        @Nullable Long nativeId,
        StoredRepository repository,
        int number,
        @Nullable String url,
        @Nullable String title,
        @Nullable String body,
        @Nullable State state,
        @Nullable ProviderUser author,
        List<ProviderUser> assignees,
        List<String> labels,
        @Nullable String milestone,
        boolean authoredTextErased,
        @Nullable Instant createdAt,
        @Nullable Instant updatedAt,
        @Nullable Instant closedAt,
        @Nullable Instant deletedAt,
        @Nullable Instant syncedAt) {
    /** The words that records and practices use for every tool. An issue is never {@code MERGED}. */
    @Schema(name = "IssueState")
    public enum State {
        OPEN,
        CLOSED,
        MERGED
    }

    public StoredWork {
        assignees = List.copyOf(assignees);
        labels = List.copyOf(labels);
    }
}
