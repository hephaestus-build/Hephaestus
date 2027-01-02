package de.tum.cit.aet.hephaestus.context.entities.items.docs.item;

import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewStateDimension;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewStateValue;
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
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(
                List.of(
                        new ReviewLimitation(
                                "DESCRIBED_SYSTEM_NOT_OBSERVED",
                                "Document evidence does not establish whether the system it describes behaves as written."),
                        new ReviewLimitation(
                                "READERSHIP_NOT_OBSERVED",
                                "The mirrored document does not establish whether anyone read it or relied on it.")),
                List.of(new ReviewStateDimension(
                        "state",
                        "State",
                        List.of(new ReviewStateValue("ACTIVE", "Active"), new ReviewStateValue("ARCHIVED", "Archived")),
                        Set.of("ACTIVE", "ARCHIVED"))),
                Set.of(),
                Set.of());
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
