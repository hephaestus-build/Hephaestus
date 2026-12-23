package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Proves which repositories a new workspace selected, with the credential it is being created with, before the
 * workspace exists. The identities come from the provider, never from the client's list.
 */
public interface SelectedRepositoryVerifier {
    IntegrationKind kind();

    /** The account or group that has this name now, read with the supplied credential before its workspace exists. */
    Account account(String token, @Nullable String serverUrl, String accountLogin);

    /** The account or group with this ID, under the name that it has now. The ID stays when the name goes to another one. */
    Account account(String token, @Nullable String serverUrl, long accountId);

    /** An account or group by the ID and the name that the provider reports. */
    record Account(long id, String login) {}

    /** A repository by the ID and the full path that the provider reports. */
    record SelectedRepository(long nativeId, String fullPath) {}

    /**
     * The provider's identity of every repository in {@code nativeIds}, in the given order. Each must be readable with
     * {@code token} and lie inside {@code accountLogin}. External lookups only, with no local write. One refused
     * repository refuses the whole selection with a 4xx; a provider that cannot answer refuses it with 502.
     */
    List<SelectedRepository> verify(
            String token, @Nullable String serverUrl, String accountLogin, Collection<Long> nativeIds);
}
