package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** What a review pins. Most kinds pin the version of their tool, and two pin more than that. */
public record ItemVersion(String value, @Nullable String baseVersion) {
    private static final String CHANGE = "change:";
    /** A pull request pins its base and a digest of its text beside its head. */
    private static final Pattern CHANGE_VERSION =
            Pattern.compile("change:v1:([0-9a-f]{40}|[0-9a-f]{64}):([0-9a-f]{40}|[0-9a-f]{64}):[0-9a-f]{64}");
    /** A document pins a digest of its title, text, author and location beside its revision. */
    private static final Pattern DOCUMENT_VERSION = Pattern.compile("outline:([0-9]+):[0-9a-f]{64}");

    public ItemVersion {

        if (value.isBlank()
                || value.length() > 1024
                || (baseVersion != null && (baseVersion.isBlank() || baseVersion.length() > 1024)))
            throw new IllegalArgumentException("Invalid item version");
    }

    /** The version by which the tool addresses the item and the parts that share its version. */
    public ProviderVersion provider() {
        if (value.startsWith(CHANGE)) {
            var change = CHANGE_VERSION.matcher(value);
            if (!change.matches()
                    || !Objects.requireNonNullElse(baseVersion, change.group(1)).equals(change.group(1)))
                throw new SecurityException("Invalid version of a pull request");
            return new ProviderVersion(change.group(2));
        }
        var document = DOCUMENT_VERSION.matcher(value);
        return new ProviderVersion(document.matches() ? document.group(1) : value);
    }
}
