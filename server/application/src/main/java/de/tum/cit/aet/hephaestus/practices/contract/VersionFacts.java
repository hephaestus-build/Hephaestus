package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * One saved version of a practice.
 *
 * @param title null only in a version from before each version needed a name
 * @param meaningKey names what the version expects: versions of a practice with the same key expect the same
 * @param currentMeaningKey the key of the practice's current version when read, if it has one
 * @param readable whether this release can read the stored definition
 * @param scannedKind the item kind named in the stored scan definition, if any
 * @param about the role of the person that a result is about, by its name; null when it is about nobody
 * @param questions the text of each question that the version asks, by the key of the question
 */
public record VersionFacts(
        long id,
        long practiceId,
        String practiceSlug,
        int number,
        @Nullable String title,
        long meaningKey,
        @Nullable Long currentMeaningKey,
        boolean reviewedByHephaestus,
        boolean readable,
        @Nullable String scannedKind,
        @Nullable String about,
        @Nullable String whyItMatters,
        @Nullable String whatGoodLooksLike,
        Map<String, String> questions) {
    public VersionFacts {
        questions = Map.copyOf(questions);
    }
}
