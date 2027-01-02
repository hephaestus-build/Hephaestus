package de.tum.cit.aet.hephaestus.context.integrations.git.sync;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitAccess;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitCredential;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitCredentialSource;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The credential and the review ref for a fetch, from the provider that the clone URL belongs to. */
@Component
@RequiredArgsConstructor
public class GitCredentials {
    private final List<GitCredentialSource> sources;

    /**
     * Empty also for a provider that this server has switched off. The rest is {@link GitCredentialSource#find}.
     *
     * @throws RepositoryFetchException if the provider gives no token now
     */
    public Optional<GitCredential> find(long workspaceId, long connectionId, IntegrationKind kind, String cloneUrl) {
        var source = source(kind).orElse(null);
        if (source == null) return Optional.empty();
        return credential(source.find(workspaceId, connectionId, cloneUrl));
    }

    public Optional<GitCredential> findForSync(
            long workspaceId, long connectionId, IntegrationKind kind, String cloneUrl) {
        return source(kind).flatMap(source -> credential(source.findForSync(workspaceId, connectionId, cloneUrl)));
    }

    private static Optional<GitCredential> credential(GitAccess access) {
        return switch (access) {
            case GitAccess.Granted granted -> Optional.of(granted.credential());
            case GitAccess.None _ -> Optional.empty();
            case GitAccess.Unavailable unavailable ->
                throw new RepositoryFetchException("The provider gave no access token now", unavailable.cause());
        };
    }

    /** {@link GitCredentialSource#reviewHead}. Empty for work without a review number. */
    public Optional<String> reviewHead(IntegrationKind kind, long number) {
        return number <= 0 ? Optional.empty() : source(kind).map(source -> source.reviewHead(number));
    }

    private Optional<GitCredentialSource> source(IntegrationKind kind) {
        return sources.stream().filter(source -> source.kind().equals(kind)).findFirst();
    }
}
