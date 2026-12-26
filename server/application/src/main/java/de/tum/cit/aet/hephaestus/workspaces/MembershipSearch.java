package de.tum.cit.aet.hephaestus.workspaces;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/** The account ids of a page of members, in the order of the names and team profiles that the caller can see. */
public interface MembershipSearch {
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
            boolean activeOnly) {}

    Page<Long> findMembers(Filter filter, List<Order> order, Pageable page);
}
