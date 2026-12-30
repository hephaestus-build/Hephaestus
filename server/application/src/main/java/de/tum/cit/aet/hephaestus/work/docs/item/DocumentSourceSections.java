package de.tum.cit.aet.hephaestus.work.docs.item;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceSections;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class DocumentSourceSections implements SourceSections {
    @Override
    public Map<SourceKind, String> sections() {
        return Map.of(DocumentContentSource.SOURCE, "document");
    }
}
