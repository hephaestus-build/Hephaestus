package de.tum.cit.aet.hephaestus.workspaces;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/** The account ids of one page of members, in the requested order. */
public interface MembershipSearch {
    enum Field {
        NAME,
        USERNAME,
        JOINED
    }

    record Order(Field field, Sort.Direction direction) {}

    /** A team filter applies only within the connected organization that owns the team. */
    record Filter(
            long workspaceId,
            @Nullable String query,
            @Nullable Long teamId,
            boolean activeOnly) {}

    Page<Long> findMembers(Filter filter, List<Order> order, Pageable page);
}
