package de.tum.cit.aet.hephaestus.context.entities.items.docs.item;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;

public final class DocumentContentSource {
    private DocumentContentSource() {}

    public static final SourceKind SOURCE = new SourceKind("docs.document.core");
    public static final SourceKind COMMENTS = new SourceKind("docs.document.comments");
    public static final SourceKind REVISIONS = new SourceKind("docs.document.revisions");
    public static final SourceKind ATTACHMENTS = new SourceKind("docs.document.attachments");
}
