package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Which versions of some practices expect the same. Two versions with the same key belong to one practice. A key is a
 * number, so another module can compare keys in its own SQL without a read of {@code practice_version}.
 *
 * @param keyOfVersion the key of each version of the practices that were asked for
 */
public record MeaningKeys(Map<Long, Long> keyOfVersion) {
    public MeaningKeys {
        keyOfVersion = Map.copyOf(keyOfVersion);
    }

    /** The given versions and each version that expects the same as one of them. */
    public Set<Long> alike(Set<Long> versionIds) {
        var keys = new HashSet<Long>();
        for (var id : versionIds) {
            var key = keyOfVersion.get(id);
            if (key != null) keys.add(key);
        }
        var alike = new HashSet<>(versionIds);
        keyOfVersion.forEach((version, key) -> {
            if (keys.contains(key)) alike.add(version);
        });
        return Set.copyOf(alike);
    }
}
