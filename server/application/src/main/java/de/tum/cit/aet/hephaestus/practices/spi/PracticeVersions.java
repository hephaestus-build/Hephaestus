package de.tum.cit.aet.hephaestus.practices.spi;

import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** The practices and versions that an admin can try, drafts included. */
public interface PracticeVersions {
    /** @param current whether the practice points at this version now */
    record VersionFacts(
            long id,
            int number,
            String practiceSlug,
            PracticeState practiceState,
            boolean current,
            JsonNode definition) {
        public VersionFacts {
            definition = definition.deepCopy();
        }

        @Override
        public JsonNode definition() {
            return definition.deepCopy();
        }
    }

    Optional<Long> practiceId(long workspaceId, String slug);

    Optional<VersionFacts> find(long workspaceId, long versionId);

    /**
     * For each version, the versions of its practice that ask the model the same question, proposed ones and itself
     * included. Two accepted pins of the same sources ask the same. A version that the workspace lacks is absent.
     */
    Map<Long, Set<Long>> sameQuestion(long workspaceId, Set<Long> versionIds);
}
