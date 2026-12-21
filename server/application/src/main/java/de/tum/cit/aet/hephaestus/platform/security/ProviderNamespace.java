package de.tum.cit.aet.hephaestus.platform.security;

import java.net.URI;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The comparison by which two {@code identity_provider} rows of one type are one subject namespace. For a Git provider, Slack
 * or Outline it is the {@link ScmOrigin}, so two spellings of one instance match. An OIDC subject is unique only
 * within its issuer, and issuers compare as exact strings (OpenID Connect Core § 5.7, Discovery § 4.3), as the
 * identity key does: the key is the stored issuer.
 */
public final class ProviderNamespace {

    private ProviderNamespace() {}

    /** A GitLab server must be at the root of its host. Older provider rows can still have paths. */
    public static Optional<String> sourceOrigin(String providerType, @Nullable String serverUrl) {
        return "GITLAB".equals(providerType) ? ScmOrigin.serverUrl(serverUrl) : ScmOrigin.of(serverUrl);
    }

    /** The origin or issuer of a provider row, or empty when its URL has no valid origin. */
    public static Optional<String> of(String providerType, @Nullable String serverUrl) {
        Optional<String> origin = ScmOrigin.of(serverUrl);
        if (!"OIDC".equals(providerType) || serverUrl == null) return origin;
        return origin.map(ignored -> serverUrl.trim());
    }

    /** Whether two rows of {@code providerType} are one namespace. A row without a valid key matches none. */
    public static boolean same(String providerType, @Nullable String serverUrl, @Nullable String otherServerUrl) {
        Optional<String> key = of(providerType, serverUrl);
        if (key.isEmpty() || !key.equals(of(providerType, otherServerUrl))) return false;
        // Login registration used the bare origin even when a connection stored a path. Preserve that
        // alias for erasure, but never treat two different non-empty paths as the same instance.
        String path = path(serverUrl);
        String otherPath = path(otherServerUrl);
        return path.isEmpty() || otherPath.isEmpty() || path.equals(otherPath);
    }

    private static String path(@Nullable String serverUrl) {
        if (serverUrl == null) return "";
        String path = URI.create(serverUrl.trim()).getRawPath();
        if (path == null) return "";
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '/') end--;
        return path.substring(0, end);
    }
}
