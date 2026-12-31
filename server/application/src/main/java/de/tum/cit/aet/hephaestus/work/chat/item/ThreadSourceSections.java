package de.tum.cit.aet.hephaestus.work.chat.item;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceSections;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class ThreadSourceSections implements SourceSections {
    @Override
    public Map<SourceKind, String> sections() {
        return Map.of(ThreadItemDescriptor.RECORD_SOURCE, "discussion");
    }
}
