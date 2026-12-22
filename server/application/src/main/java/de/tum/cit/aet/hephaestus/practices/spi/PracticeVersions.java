package de.tum.cit.aet.hephaestus.practices.spi;

import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import java.util.Optional;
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
}
