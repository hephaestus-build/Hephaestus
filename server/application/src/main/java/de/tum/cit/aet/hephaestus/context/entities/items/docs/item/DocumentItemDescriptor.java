package de.tum.cit.aet.hephaestus.context.entities.items.docs.item;

import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class DocumentItemDescriptor implements ItemDescriptor {
    @Override
    public ItemKind kind() {
        return DocumentEvents.DOCUMENT;
    }

    @Override
    public Set<CopyCapability> copyCapabilities() {
        return Set.of(CopyCapability.PRACTICE_PAGE, CopyCapability.CONVERSATION);
    }

    @Override
    public boolean reviewable() {
        return true;
    }

    @Override
    public ItemEvidence evidence() {
        // The document record holds its body.
        return ItemEvidence.record("contracts/items/docs.document.schema.json", DocumentContentSource.SOURCE);
    }

    @Override
    public List<ReviewPart> reviewParts() {
        return List.of(
                new ReviewPart(DocumentContentSource.SOURCE, "text", "Document under review", false),
                new ReviewPart(DocumentContentSource.COMMENTS, "comment", "Document comments", true),
                new ReviewPart(DocumentContentSource.REVISIONS, ReviewPart.VERSIONS, "Saved revisions", true),
                new ReviewPart(DocumentContentSource.ATTACHMENTS, "attachment", "Images and files", true));
    }
}
