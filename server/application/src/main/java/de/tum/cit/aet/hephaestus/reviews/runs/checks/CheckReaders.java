package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems.Opening;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opens the work and quotes that a reader may see. Each pass reads one snapshot.
 * The tools check access outside the transaction and confirm it before the caller gets the result.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "check", propagate = false)
@Transactional(propagation = Propagation.NEVER)
public class CheckReaders {
    private final OpenableItems work;
    private final ProductItemQuery items;
    private final RegisteredItemLabels labels;
    private final Snapshot snapshot;

    @Service
    @ConditionalOnServerRole
    static class Snapshot {
        @Transactional(
                readOnly = true,
                isolation = Isolation.REPEATABLE_READ,
                timeout = PageReadSnapshot.TIMEOUT_SECONDS)
        public <T> T read(Supplier<T> read) {
            return read.get();
        }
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
