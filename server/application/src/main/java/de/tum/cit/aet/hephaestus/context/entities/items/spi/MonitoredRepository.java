package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * A stored repository that a monitor of the workspace covers now, with what its tool says about its readers.
 *
 * @param id the id of the stored repository, which every workspace shares
 * @param nativeId the tool's own ID
 * @param publicOnProvider whether the tool last said that everyone reads it
 * @param privateOnProvider whether the tool last said that only its members read it
 * @param collaboratorsListedAt when the tool last listed all collaborators
 * @param levels what each reader may open, for a tool that gives access to issues, changes and files apart
 */
public record MonitoredRepository(
        long monitorId,
        long connectionId,
        long id,
        long nativeId,
        long serverId,
        String path,
        @Nullable String defaultBranch,
        boolean publicOnProvider,
        boolean privateOnProvider,
        @Nullable Instant collaboratorsListedAt,
        FeatureLevels levels) {
    /**
     * @param everyone the features for everyone who reads the repository
     * @param members the features for its members only
     * @param readAt when the tool said so, or null if it never did
     */
    public record FeatureLevels(
            Set<Feature> everyone,
            Set<Feature> members,
            @Nullable Instant readAt) {
        public FeatureLevels {
            everyone = Set.copyOf(everyone);
            members = Set.copyOf(members);
        }
    }
}
