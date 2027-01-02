package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems.Opening;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.OpenEvidence.Snapshot;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one place that decides who reads a stored check and its quotes ({@link CheckRule}). It asks the tools before
 * and after each read, so its caller holds no transaction. The reader is the person who asks: no method takes a person
 * whose checks the reader wants.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "check", propagate = false)
@Transactional(propagation = Propagation.NEVER)
public class CheckReaders {
    private final CheckReaderRepository checks;
    private final OpenableItems work;
    private final ProductItemQuery items;
    private final RegisteredItemLabels labels;
    private final Snapshot snapshot;

    /**
     * One check for one member.
     *
     * @param read runs in a read snapshot and can run more than once
     * @throws EntityNotFoundException also when the reader has no access, or when the access is unknown
     */
    public <T> T read(long workspaceId, long reader, UUID checkId, BiFunction<ReviewCheck, QuoteAccess, T> read) {
        return withQuotes(
                        workspaceId,
                        reader,
                        access -> checks.find(workspaceId, checkId, reader)
                                .filter(check -> CheckRule.shows(check, reader, access))
                                .map(check -> read.apply(check, access)))
                .orElseThrow(() -> new EntityNotFoundException("ReviewCheck", checkId.toString()));
    }

    /**
     * For a list of work: of each item, the checks of its newest complete review that this member may read. An item
     * without one is absent.
     */
    public Map<Long, List<ReviewCheck>> onItems(long workspaceId, long reader, Collection<Long> itemIds) {
        if (itemIds.isEmpty()) return Map.of();
        return withQuotes(
                workspaceId,
                reader,
                access -> checks.findNewestOnItems(workspaceId, itemIds, reader).stream()
                        .filter(check -> CheckRule.shows(check, reader, access))
                        .collect(Collectors.groupingBy(ReviewCheck::getItemId)));
    }

    /** Whether the check is about how the reader worked. Such a check is for them, whatever their tool access is. */
    public static boolean isAbout(ReviewCheck check, long reader) {
        return CheckRule.isAbout(check, reader);
    }

    /**
     * The quotes of checks that another rule already lets the reader see, such as the checks of Practice reviews for an
     * admin.
     *
     * @param read runs in a read snapshot and can run more than once
     */
    public <T> T withQuotes(long workspaceId, long reader, Function<QuoteAccess, T> read) {
        // A pass names the items that its answer needs. An answer that needs none asks no tool.
        var known = new HashSet<Long>();
        var open = new HashSet<Long>();
        var openings = new ArrayList<Opening>();
        while (true) {
            var access = new Access(workspaceId, Set.copyOf(open));
            var answer = snapshot.read(() -> read.apply(access));
            var opening = work.open(
                    workspaceId,
                    reader,
                    access.asked.stream().filter(known::add).toList());
            if (open.addAll(opening.items())) {
                openings.add(opening);
                continue;
            }
            var still = openings.stream()
                    .flatMap(earlier -> earlier.recheck().stream())
                    .collect(Collectors.toSet());
            return still.containsAll(open) ? answer : snapshot.read(() -> read.apply(new Access(workspaceId, still)));
        }
    }

    /** Answers from the items that are open, and keeps each item it was asked about. */
    @RequiredArgsConstructor
    private final class Access implements QuoteAccess {
        private final long workspaceId;
        private final Set<Long> open;
        private final Set<Long> asked = new HashSet<>();
        private final Map<Long, Optional<String>> links = new HashMap<>();

        @Override
        public boolean mayOpen(@Nullable Long itemId) {
            if (itemId == null) return false;
            asked.add(itemId);
            return open.contains(itemId);
        }

        @Override
        public @Nullable String link(@Nullable Long itemId) {
            if (itemId == null) return null;
            return links.computeIfAbsent(
                            itemId,
                            id -> CheckReaders.this
                                    .items
                                    .find(workspaceId, id)
                                    .flatMap(ref -> Optional.ofNullable(labels.labels(workspaceId, List.of(ref))
                                            .get(id)))
                                    .flatMap(label -> Optional.ofNullable(label.url())))
                    .orElse(null);
        }
    }
}
