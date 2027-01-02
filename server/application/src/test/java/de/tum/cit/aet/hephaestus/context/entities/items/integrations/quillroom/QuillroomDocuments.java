package de.tum.cit.aet.hephaestus.context.entities.items.integrations.quillroom;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.RoleHolder;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

public class QuillroomDocuments implements WorkPins, ItemSourceAccess, EventHandler {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final QuillroomStore store;

    public QuillroomDocuments(QuillroomStore store) {
        this.store = store;
    }

    /** The delivery proof names the bound item. The untrusted body cannot choose its destination. */
    public record Delivery(ItemRef item) implements Event.Connection {}

    @Override
    public String tool() {
        return QuillroomWork.KIND.path();
    }

    @Override
    public String eventName() {
        return "document";
    }

    @Override
    public Answer handle(Event event, EventSteps steps) {
        if (!tool().equals(event.tool())
                || !eventName().equals(event.name())
                || !(event.connection() instanceof Delivery delivery)
                || !Objects.equals(delivery.item().workspaceId(), event.workspaceId())
                || !store.selected(delivery.item())) return new Answer.Skipped();
        try {
            var json = mapper.readTree(event.content());
            if (json == null
                    || !json.path("title").isString()
                    || !json.path("body").isString()
                    || json.path("title").asString().isBlank()) return new Answer.Unreadable("Document");
            if (steps.claimEvent())
                store.store(
                        delivery.item(),
                        new QuillroomStore.Document(
                                json.path("title").asString(), json.path("body").asString()));
            return new Answer.Done();
        } catch (JacksonException invalid) {
            return new Answer.Unreadable("Document");
        }
    }

    @Override
    public Set<ItemKind> kinds() {
        return Set.of(QuillroomWork.DOCUMENT);
    }

    @Override
    public boolean supports(ItemRef item) {
        return QuillroomStore.owns(item);
    }

    @Override
    public boolean permits(ItemRef item, SourceUsePurpose purpose) {
        return store.read(item).isPresent();
    }

    private static ItemLabel label(ItemRef item, QuillroomStore.Document doc) {
        return new ItemLabel(item.itemId(), doc.title(), doc.title(), "document", null, null, null, QuillroomWork.KIND);
    }

    @Override
    public Map<Long, ItemLabel> labels(long workspaceId, Collection<ItemRef> items) {
        var labels = new HashMap<Long, ItemLabel>();
        for (var item : items) {
            if (item.workspaceId() == workspaceId)
                store.read(item).ifPresent(doc -> labels.put(item.itemId(), label(item, doc)));
        }
        return Map.copyOf(labels);
    }

    private QuillroomStore.Document require(ItemRef item, @Nullable ItemVersion requested) {
        var doc = store.read(item)
                .orElseThrow(
                        () -> new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Document not available"));
        if (requested != null && !doc.version().equals(requested))
            throw new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "Document changed");
        return doc;
    }

    private static WorkspaceConnectionRef connection(ItemRef item) {
        return new WorkspaceConnectionRef(
                QuillroomWork.KIND, item.workspaceId(), null, Objects.requireNonNull(item.connectionId()));
    }

    private List<RoleHolder> roles(ItemRef item) {
        return List.of(new RoleHolder(AboutRole.AUTHOR, store.author(item).orElseThrow(), true, false));
    }

    @Override
    public ItemSnapshot pin(ItemRef item, @Nullable ItemVersion requested) {
        var doc = require(item, requested);
        return new ItemSnapshot(
                item, doc.version(), connection(item), Map.of("state", "ACTIVE"), roles(item), label(item, doc));
    }
}
