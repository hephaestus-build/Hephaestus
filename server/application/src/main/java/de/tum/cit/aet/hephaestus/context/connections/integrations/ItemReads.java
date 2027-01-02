package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Reader;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Request;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.springframework.modulith.NamedInterface;

/** Work issues the access condition to a native query. A live answer can only narrow it. */
@NamedInterface(name = "integrations", propagate = false)
public final class ItemReads<T, E, P extends AccessParameters> {
    @NamedInterface(name = "spi", propagate = false)
    public interface Grants {
        Reader check(Request request);

        Optional<Set<String>> liveRestriction(Reader reader, Request request);
    }

    @NamedInterface(name = "spi", propagate = false)
    public interface Source<T, E, P extends AccessParameters> {
        List<T> list(ItemAccess<P> access, int offset, int limit);

        long count(ItemAccess<P> access);

        Optional<T> get(ItemAccess<P> access, String id);

        Optional<E> evidence(ItemAccess<P> access, Snapshot snapshot);
    }

    @NamedInterface(name = "integrations", propagate = false)
    public static final class ItemAccess<P extends AccessParameters> {
        private final P condition;
        private final Optional<Set<String>> permitted;
        private final Thread owner = Thread.currentThread();
        private boolean open = true;

        private ItemAccess(P condition, Optional<Set<String>> permitted) {
            this.condition = condition;
            this.permitted = permitted;
        }

        public P parameters() {
            if (!open || owner != Thread.currentThread()) throw new IllegalStateException("The read has ended");
            return condition;
        }

        public Optional<Set<String>> permitted() {
            parameters();
            return permitted;
        }
    }

    private final Grants grants;
    private final AccessRule<P> rule;
    private final Source<T, E, P> source;

    public ItemReads(Grants grants, AccessRule<P> rule, Source<T, E, P> source) {
        this.grants = grants;
        this.rule = Objects.requireNonNull(rule, "An integration must supply its access rule");
        this.source = source;
    }

    private ItemAccess<P> authorize(Reader reader, Request request) {
        var live = grants.liveRestriction(reader, request).map(Set::copyOf);
        if (!reader.equals(grants.check(request))) throw new SecurityException("Access changed");
        var condition = rule.decide(reader, request);
        if (condition.workspaceId() != reader.workspaceId() || condition.connectionId() != reader.connectionId())
            throw new SecurityException("Wrong workspace or connection");
        return new ItemAccess<>(condition, live);
    }

    static <A extends AccessParameters, R> R together(
            List<ItemReads<ItemContent, ItemContent, A>> readers,
            Request request,
            Function<List<ItemAccess<A>>, R> query) {
        var access = new ArrayList<ItemAccess<A>>();
        try {
            for (var reader : readers) access.add(reader.authorize(reader.grants.check(request), request));
            var answer = query.apply(List.copyOf(access));
            // Each PartReads grant compares with the binding that created it.
            for (var reader : readers) reader.grants.check(request);
            return answer;
        } finally {
            access.forEach(item -> item.open = false);
        }
    }

    <R> R read(Request request, Function<ItemAccess<P>, R> query) {
        var reader = grants.check(request);
        var access = authorize(reader, request);
        try {
            var result = query.apply(access);
            if (!reader.equals(grants.check(request))) throw new SecurityException("Access changed");
            return result;
        } finally {
            access.open = false;
        }
    }

    public List<T> list(Request request, int offset, int limit) {
        return read(request, access -> source.list(access, offset, limit));
    }

    public long count(Request request) {
        return read(request, source::count);
    }

    public Optional<T> get(Request request, String id) {
        return read(request, access -> source.get(access, id));
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Snapshot(String item, String evidenceVersion, Optional<String> eventId) {}

    public Optional<E> evidence(Request request, Snapshot snapshot) {
        return read(request, access -> source.evidence(access, snapshot));
    }
}
