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
        var known = new HashSet<Request>();
        var open = new HashSet<Request>();
        var openings = new ArrayList<Batch>();
        while (true) {
            var access = new Access(workspaceId, Set.copyOf(open));
            var answer = snapshot.read(() -> read.apply(access));
            var needed = access.asked.stream()
                    .filter(known::add)
                    .collect(Collectors.groupingBy(
                            Request::scope, Collectors.mapping(Request::item, Collectors.toList())));
            int before = open.size();
            needed.forEach((scope, ids) -> {
                var opening = scope.quote()
                        ? work.through(workspaceId, reader, scope.connection(), ids)
                        : work.open(workspaceId, reader, ids);
                if (opening.items().isEmpty()) return;
                openings.add(new Batch(scope, opening));
                opening.items().forEach(id -> open.add(new Request(scope, id)));
            });
            if (open.size() > before) continue;
            var still = new HashSet<Request>();
            for (var batch : openings) {
                for (var id : batch.opening().recheck()) still.add(new Request(batch.scope(), id));
            }
            return still.containsAll(open) ? answer : snapshot.read(() -> read.apply(new Access(workspaceId, still)));
        }
    }

    private record Scope(boolean quote, @Nullable Long connection) {
        static final Scope WORK = new Scope(false, null);
    }

    private record Request(Scope scope, long item) {}

    private record Batch(Scope scope, Opening opening) {}

    /** Answers from the items that are open, and keeps each item it was asked about. */
    @RequiredArgsConstructor
    private final class Access implements QuoteAccess {
        private final long workspaceId;
        private final Set<Request> open;
        private final Set<Request> asked = new HashSet<>();

        @Override
        public boolean mayOpen(@Nullable Long itemId) {
            if (itemId == null) return false;
            return asks(new Request(Scope.WORK, itemId));
        }

        @Override
        public boolean mayQuote(@Nullable Long itemId, @Nullable Long connectionId) {
            return itemId != null && asks(new Request(new Scope(true, connectionId), itemId));
        }

        private boolean asks(Request request) {
            asked.add(request);
            return open.contains(request);
        }

        @Override
        public Map<Long, String> links(Collection<Long> items) {
            var found = CheckReaders.this.items.findAll(workspaceId, items);
            var links = new HashMap<Long, String>();
            labels.labels(workspaceId, found.values()).forEach((id, label) -> {
                if (label.url() != null) links.put(id, label.url());
            });
            return links;
        }
    }
}
