package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LinkedLearningEntryDTO;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** What a list says of a published entry. Each part shows the fields of its kind. */
public record ListedEntry(
        String key,
        LearningType type,
        String name,
        String summary,
        @Nullable String icon,
        @Nullable String color,
        @Nullable String doneWhen,
        @Nullable Integer minutes,
        @Nullable LearningSource source,
        List<LinkedLearningEntryDTO> helpsWith,
        List<LinkedLearningEntryDTO> helpedBy) {}
