package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.Part;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.Role;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.StoredWork;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The people of the issues and changes of all source-control tools: joins what each {@link ToolWorkPeople} answers. */
@Component
@RequiredArgsConstructor
public class WorkPeople {
    private final List<ToolWorkPeople> tools;

    public List<Role> roles(Collection<Long> itemIds, Set<Part> parts) {
        return of(itemIds, tool -> tool.roles(itemIds, parts)).toList();
    }

    /** The users that these parts of one issue or change name. */
    public Set<Long> usersOf(long itemId, Part... parts) {
        return roles(List.of(itemId), Set.copyOf(Arrays.asList(parts))).stream()
                .map(Role::userId)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** In id order. */
    public List<Long> itemsNaming(Collection<Long> userIds) {
        return of(userIds, tool -> tool.itemsNaming(userIds)).sorted().toList();
    }

    public Map<Long, StoredWork> stored(Collection<Long> itemIds) {
        return of(itemIds, tool -> tool.stored(itemIds)).collect(Collectors.toMap(StoredWork::id, Function.identity()));
    }

    public Map<Long, StoredReview> reviews(Collection<Long> reviewIds) {
        return of(reviewIds, tool -> tool.reviews(reviewIds))
                .collect(Collectors.toMap(StoredReview::id, Function.identity()));
    }

    public Set<Long> reviewsOf(Collection<Long> changeIds) {
        return ids(changeIds, tool -> tool.reviewsOf(changeIds));
    }

    public Set<Long> changesWrittenBy(Collection<Long> userIds) {
        return ids(userIds, tool -> tool.changesWrittenBy(userIds));
    }

    public Set<Long> changesWithErasedCommitAuthor(Collection<Long> changeIds) {
        return ids(changeIds, tool -> tool.changesWithErasedCommitAuthor(changeIds));
    }

    public Set<Long> changesWithUnlinkedCommitAuthor(Collection<Long> changeIds) {
        return ids(changeIds, tool -> tool.changesWithUnlinkedCommitAuthor(changeIds));
    }

    private Set<Long> ids(Collection<Long> asked, Function<ToolWorkPeople, List<Long>> read) {
        return of(asked, read).collect(Collectors.toUnmodifiableSet());
    }

    /** No question goes to the database for no ids. */
    private <T> Stream<T> of(Collection<Long> asked, Function<ToolWorkPeople, List<T>> read) {
        return asked.isEmpty() ? Stream.empty() : tools.stream().map(read).flatMap(List::stream);
    }
}
