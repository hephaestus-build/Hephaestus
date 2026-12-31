package de.tum.cit.aet.hephaestus.work.scm.context;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Asks the tool of each server for the developer's own work there. */
@Component
public class OwnWork {
    private final Map<IntegrationKind, ToolOwnWork> tools = new HashMap<>();

    public OwnWork(List<ToolOwnWork> answers) {
        for (ToolOwnWork tool : answers)
            for (IntegrationKind kind : tool.tools())
                if (tools.put(kind, tool) != null) throw new IllegalStateException("Two beans answer for " + kind);
    }

    ToolOwnWork of(Reader reader) {
        ToolOwnWork tool = tools.get(reader.kind());
        if (tool == null) throw new IllegalStateException("No tool answers for " + reader.kind());
        return tool;
    }

    /** The newest rows of all servers under one limit. {@code load} gives the newest rows of one server. */
    public <T> List<T> recent(
            List<Reader> readers,
            int limit,
            BiFunction<ToolOwnWork, Reader, List<T>> load,
            Function<T, @Nullable Instant> time) {
        return newest(
                readers.stream()
                        .filter(reader -> !reader.userIds().isEmpty())
                        .map(reader -> load.apply(of(reader), reader))
                        .toList(),
                limit,
                time);
    }

    static <T> List<T> newest(Collection<List<T>> rows, int limit, Function<T, @Nullable Instant> time) {
        return rows.stream()
                .flatMap(List::stream)
                .sorted(Comparator.comparing(time, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(limit)
                .toList();
    }
}
