package de.tum.cit.aet.hephaestus.context.commands.action;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The kinds that this build carries out: one for each {@link ActionAdapter}. It is the only list of kinds, and no code
 * writes it.
 *
 * <p>It reads the adapters at its first use, not at its construction, because an adapter can need the outbox to write
 * a follow-up action, and the outbox needs this to read a stored name.
 */
@Component
public class ActionKinds {
    private final Supplier<? extends Collection<? extends ActionAdapter>> source;
    private volatile @Nullable Map<String, ActionAdapter> adapters;

    @Autowired
    ActionKinds(ObjectProvider<ActionAdapter> single, ObjectProvider<ActionAdapters> groups) {
        this.source = () -> {
            List<ActionAdapter> all = new ArrayList<>(single.stream().toList());
            groups.stream().forEach(group -> all.addAll(group.adapters()));
            return all;
        };
    }

    private ActionKinds(Collection<? extends ActionAdapter> adapters) {
        this.source = () -> adapters;
        byName();
    }

    /** The kinds of exactly these adapters. */
    public static ActionKinds of(Collection<? extends ActionAdapter> adapters) {
        return new ActionKinds(List.copyOf(adapters));
    }

    private Map<String, ActionAdapter> byName() {
        Map<String, ActionAdapter> known = adapters;
        if (known != null) return known;
        synchronized (this) {
            known = adapters;
            if (known != null) return known;
            Map<String, ActionAdapter> read = new LinkedHashMap<>();
            for (ActionAdapter adapter : source.get())
                if (read.put(adapter.kind().name(), adapter) != null)
                    throw new IllegalStateException("Two adapters carry out " + adapter.kind());
            known = Map.copyOf(read);
            adapters = known;
            return known;
        }
    }

    /** The kind of a stored name. A name that no adapter of this build carries is readable and runs nothing. */
    public ActionKind of(String name) {
        ActionAdapter adapter = byName().get(name);
        return adapter == null ? ActionKind.unknown(name) : adapter.kind();
    }

    /** The action of a stored row. */
    ActionRef ref(AgentActionRepository.RefRow row) {
        return new ActionRef(row.getId(), row.getWorkspaceId(), of(row.getKind()), row.getIdempotencyKey());
    }

    /** Whether an adapter of this build carries out the name. */
    public boolean carries(String name) {
        return byName().containsKey(name);
    }

    /** The adapter of each kind. */
    public Collection<ActionAdapter> adapters() {
        return byName().values();
    }

    /** The names of the kinds that this build can claim, check, reap and count. */
    public List<String> names() {
        return byName().keySet().stream().sorted().toList();
    }

    /** The names of the kinds that the restore barrier treats in this way. */
    List<String> names(RestoreTreatment treatment) {
        return byName().values().stream()
                .map(ActionAdapter::kind)
                .filter(kind -> kind.restoreTreatment() == treatment)
                .map(ActionKind::name)
                .sorted()
                .toList();
    }

    /** The names of the kinds whose started write is never taken again. */
    List<String> atMostOnce() {
        return names(RestoreTreatment.SUPPRESS);
    }
}
