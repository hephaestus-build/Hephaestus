package de.tum.cit.aet.hephaestus.work.scm.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Optional;

/**
 * Per-kind credential source for SCM API calls made from outside the vendor adapter (e.g. agent
 * context preparation that needs to {@code git fetch} from the same remote the runtime is bound
 * to).
 *
 * <p>One impl per {@link IntegrationKind#family()} {@code == SCM} kind. Returning {@link
 * Optional#empty()} means "no token available for this scope on this kind" — either the workspace
 * has no active connection of this kind, or its credential blob is unset.
 *
 * <p>It gives external (agent/) code a bearer token, never an App JWT or the identity from which the adapter mints a
 * token.
 */
public interface ScmTokenSource {
    IntegrationKind kind();

    /**
     * Returns a bearer access token for the given workspace scope, if its connection is on the server of
     * {@code cloneUrl}. One read of the connection gives the token and the server, so a connection that
     * moves to another server after the caller built the URL gives no token.
     *
     * <p>The token semantics depend on the kind:
     *
     * <ul>
     *   <li>GitHub App: a minted installation token (short-lived, cached)
     *   <li>GitHub PAT / GitLab PAT: the stored personal access token
     * </ul>
     *
     * @throws ScmTokenUnavailableException if the provider gives no token now, although it did not end the access
     */
    Optional<String> accessToken(long scopeId, String cloneUrl);

    /**
     * Returns the resolved server URL the token authenticates against (e.g. {@code
     * https://gitlab.com} or {@code https://github.com}). Empty when no active connection of this
     * kind exists for the scope.
     */
    Optional<String> serverUrl(long scopeId);

    /**
     * Provider-owned remote ref that exposes the immutable review head through the target
     * repository, including for contributions submitted from forks.
     */
    Optional<String> reviewHeadRef(long pullRequestNumber);
}
