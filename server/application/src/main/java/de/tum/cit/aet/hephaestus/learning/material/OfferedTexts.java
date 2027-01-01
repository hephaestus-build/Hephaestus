package de.tum.cit.aet.hephaestus.learning.material;

import de.tum.cit.aet.hephaestus.learning.material.dto.LearningContentDTO;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The words that the catalog of the instance offers now. */
public interface OfferedTexts {
    /** By key. An entry that the catalog does not offer is absent. */
    Map<String, LearningContentDTO> words();

    /** The catalog offers other words than those that the workspace last took or declined. */
    static boolean changed(@Nullable LearningContentDTO offered, LearningContentDTO decided) {
        return offered != null && !offered.equals(decided);
    }
}
