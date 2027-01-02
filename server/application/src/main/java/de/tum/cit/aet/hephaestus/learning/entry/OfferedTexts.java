package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository.Entry;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The words that the catalog of the instance offers now. */
public interface OfferedTexts {
    /** The catalog can give the key of a deleted entry to another type, and that is another entry. */
    record Ref(LearningType type, String key) {}

    /** An entry that the catalog does not offer is absent. */
    Map<Ref, LearningContentDTO> words();

    /** What the catalog offers for an entry of a workspace, or null. */
    static @Nullable LearningContentDTO of(Entry entry, Map<Ref, LearningContentDTO> words) {
        var key = entry.catalogKey();
        return key == null ? null : words.get(new Ref(entry.type(), key));
    }

    /** The catalog offers other words than those that the workspace last took or declined. */
    static boolean changed(@Nullable LearningContentDTO offered, LearningContentDTO decided) {
        return offered != null && !offered.equals(decided);
    }
}
