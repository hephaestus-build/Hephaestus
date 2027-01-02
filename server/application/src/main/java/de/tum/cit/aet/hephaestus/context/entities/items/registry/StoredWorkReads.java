package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PartlyWrittenItems;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmissionPins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/** Select the connection reader even when access is paused. The pins check the exact workspace and copy. */
@Component
@RequiredArgsConstructor
@NamedInterface(name = "registry", propagate = false)
public class StoredWorkReads {
    private final ItemReaders connections;
    private final ObjectProvider<SubmissionPins> submissions;
    private final SyncConnections pauses;

    public Optional<WorkRead<?>> reader(ItemKind kind) {
        var tool = kind.sourceTool();
        if (tool == null) return Optional.empty();
        var read = connections.installed().get(tool.toLowerCase(Locale.ROOT));
        return read instanceof WorkRead<?> work ? Optional.of(work) : Optional.empty();
    }

    public Optional<WorkRead<?>> reader(ItemRef item) {
        return reader(item.kind()).filter(read -> read.pins().supports(item));
    }

    /** Whether work on the item waits: its connection is paused, for every tool, or the tool holds the item itself. */
    public boolean paused(ItemRef item) {
        Long connection = item.connectionId();
        return (connection != null && pauses.paused(item.workspaceId(), connection))
                || reader(item).filter(read -> read.paused(item)).isPresent();
    }

    public Optional<WorkPins> pins(ItemRef item) {
        if (item.kind().isCapturedWork())
            return Optional.<WorkPins>ofNullable(submissions.getIfAvailable()).filter(board -> board.supports(item));
        return reader(item).map(WorkRead::pins);
    }

    public WorkPins require(ItemRef item) {
        return pins(item)
                .orElseThrow(
                        () -> new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "No reader for this work"));
    }

    public Optional<ItemSourceAccess> permissions(ItemRef item) {
        if (item.kind().isCapturedWork())
            return Optional.<ItemSourceAccess>ofNullable(submissions.getIfAvailable())
                    .filter(board -> ItemSourceAccess.owns(board, item));
        return reader(item).map(WorkRead::permissions).filter(access -> ItemSourceAccess.owns(access, item));
    }

    public Set<PartlyWrittenItems> contributors() {
        return connections.installed().values().stream()
                .filter(read -> read instanceof WorkRead<?>)
                .map(read -> ((WorkRead<?>) read).permissions())
                .filter(PartlyWrittenItems.class::isInstance)
                .map(PartlyWrittenItems.class::cast)
                .collect(Collectors.toUnmodifiableSet());
    }
}
