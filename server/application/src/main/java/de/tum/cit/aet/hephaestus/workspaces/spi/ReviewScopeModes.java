package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import java.util.Optional;

/** The two choices that the repository list and the member list apply to their selections. */
public interface ReviewScopeModes {
    Optional<Modes> modes(long workspaceId);

    record Modes(ReviewScopeMode repositories, ReviewScopeMode people) {
        public boolean allRepositories() {
            return repositories == ReviewScopeMode.ALL;
        }
    }
}
