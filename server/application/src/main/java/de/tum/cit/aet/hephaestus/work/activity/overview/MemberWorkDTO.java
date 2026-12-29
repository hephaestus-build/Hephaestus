package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.work.activity.overview.dto.DirectoryWorkDTO;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Open work for a team roster, keyed by the same provider user id as the team. */
public record MemberWorkDTO(
        @NonNull Long userId,
        @NonNull String name,
        @NonNull String accountId,
        @Nullable DirectoryWorkDTO work) {}
