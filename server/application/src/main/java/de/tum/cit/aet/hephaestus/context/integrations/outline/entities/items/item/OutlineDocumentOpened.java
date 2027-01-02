package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

/** Somebody with access opened a document whose lists are not whole. */
public record OutlineDocumentOpened(long workspaceId, long connectionId, long id) {}
