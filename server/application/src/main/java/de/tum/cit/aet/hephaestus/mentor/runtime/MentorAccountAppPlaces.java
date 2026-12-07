package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The app places that belong to the account mount. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorAccountAppPlaces {
    private final MentorPlaceRepository places;
    private final WorkspaceSummaryQuery workspaces;

    UUID[] visible(long account) {
        return places.findAppPlaces(account).stream()
                .filter(place -> includes(place.workspaceId()))
                .map(MentorPlaceRepository.AppPlace::id)
                .toArray(UUID[]::new);
    }

    boolean includes(@Nullable Long workspace) {
        return workspace == null
                || workspaces
                        .findState(workspace)
                        .filter(state -> state.status().equals("PURGED"))
                        .isPresent();
    }
}
