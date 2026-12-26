package de.tum.cit.aet.hephaestus.practices.version;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.modulith.NamedInterface;

/**
 * Which versions of some practices ask for the same review. Two versions have the same key when they belong to one
 * practice and have the same review digest. A key is a version ID, so another module can compare keys in its own SQL
 * without a read of {@code practice_version}.
 *
 * @param keyOfVersion the key of each version of the practices that were asked for
 */
@NamedInterface(name = "version", propagate = false)
public record PracticeReviewKeys(Map<Long, Long> keyOfVersion) {
    public PracticeReviewKeys {
        keyOfVersion = Map.copyOf(keyOfVersion);
    }

    /** The given versions and each version that asks for the same review as one of them. */
    public Set<Long> alike(Collection<Long> versionIds) {
        var keys = new HashSet<Long>();
        for (var id : versionIds) keys.add(keyOf(id));
        var alike = new HashSet<>(versionIds);
        keyOfVersion.forEach((version, key) -> {
            if (keys.contains(key)) alike.add(version);
        });
        return Set.copyOf(alike);
    }

    /** The key of a version. A version of a practice that was not asked for is its own key. */
    public long keyOf(long versionId) {
        return keyOfVersion.getOrDefault(versionId, versionId);
    }
}
