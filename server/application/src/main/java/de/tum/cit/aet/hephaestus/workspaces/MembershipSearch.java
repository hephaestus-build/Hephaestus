package de.tum.cit.aet.hephaestus.workspaces;

import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/** The account ids of one page of members, in the requested order. */
public interface MembershipSearch {
    enum MemberFilter {
        NOT_SIGNED_IN,
        NO_AI,
        IN_HOUSE_ONLY,
        CLOUD,
        UNANSWERED,
        OUTSIDE_REVIEW_SCOPE
    }

    enum Field {
        NAME,
        USERNAME,
        JOINED
    }

    record Order(Field field, Sort.Direction direction) {}

    /** A team filter applies only within the organization of the workspace. */
    record Filter(
            long workspaceId,
            @Nullable Long providerId,
            @Nullable Long organizationId,
            @Nullable String query,
            @Nullable Long teamId,
            boolean activeOnly,
            boolean hiddenOnly,
            boolean formerOnly,
            boolean visibleCurrentOnly,
            boolean withoutTeam,
            Collection<Long> excludedTeams,
            boolean includeHiddenTeamMembers,
            boolean notSignedIn,
            @Nullable Long accountId,
            @Nullable Collection<Long> matchingIds) {}

    Page<Long> findMembers(Filter filter, List<Order> order, Pageable page);
}
