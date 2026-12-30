package de.tum.cit.aet.hephaestus.work.integrations.quillroom;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public class QuillroomDocuments implements ItemSource, ItemSourceAccess, EventHandler {
    private final QuillroomStore store;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final DocumentContentSource content = new DocumentContentSource(mapper, Clock.systemUTC());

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
        return Set.of(DocumentEvents.DOCUMENT);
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

    @Override
    public CaptureContribution capture(ItemSnapshot pinned, CaptureRequest request) {
        var item = pinned.item();
        var doc = require(item, pinned.version());
        if (!connection(item).equals(pinned.integration()) || !roles(item).equals(pinned.roles()))
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Wrong connection");
        var metadata = mapper.createObjectNode();
        metadata.put("id", Long.toString(item.itemId()));
        metadata.put("sourceId", Objects.requireNonNull(item.sourceId()).toString());
        metadata.put("title", doc.title());
        metadata.put("archived", false);
        for (var field : List.of(
                "collection",
                "collectionSlug",
                "slug",
                "createdBy",
                "createdByAccountId",
                "updatedBy",
                "updatedByAccountId")) metadata.putNull(field);
        return content.capture(
                request,
                pinned.version(),
                doc.body(),
                mapper.writeValueAsBytes(metadata),
                null,
                SourceAbsenceReason.NOT_FOUND);
    }

    @Override
    public JsonNode record(ItemSnapshot pinned, Map<String, byte[]> capturedFiles) {
        var item = pinned.item();
        var bytes = capturedFiles.get(DocumentContentSource.METADATA_KEY);
        if (!supports(item) || !connection(item).equals(pinned.integration()) || bytes == null)
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Wrong document source");
        var record = mapper.readTree(bytes);
        if (record == null
                || !Long.toString(item.itemId()).equals(record.path("id").asString())
                || !Objects.requireNonNull(item.sourceId())
                        .toString()
                        .equals(record.path("sourceId").asString()))
            throw new ItemCaptureException(ItemCaptureCode.STORED_RECORD_INVALID, "Wrong document record");
        return record;
    }
}
