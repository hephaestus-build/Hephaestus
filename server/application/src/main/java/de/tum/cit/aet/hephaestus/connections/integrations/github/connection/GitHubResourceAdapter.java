package de.tum.cit.aet.hephaestus.connections.integrations.github.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import org.springframework.core.codec.CodecException;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientException;

@Component
@ConditionalOnServerRole
public class GitHubResourceAdapter implements ProviderResourceAdapter {
    private final GitHubAppTokenService app;

    public GitHubResourceAdapter(GitHubAppTokenService app) {
        this.app = app;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Removal remove(
            ProviderResource resource, List<WorkspaceConnectionRef> owners, BooleanSupplier beforeDispatch) {
        if (!"https://github.com".equals(resource.origin())
                || !app.isAppConfigured()
                || !resource.parentId().equals(Long.toString(app.appId()))) return Removal.NEEDS_AUTHORIZATION;
        // App JWT scopes this lookup to this App. The dispatcher uses dispatch history to decide whether absence
        // resolves the removal or an earlier uncertain attempt still needs confirmation.
        try {
            app.installation(Long.parseLong(resource.resourceId()));
        } catch (InstallationNotFoundException absentFromApp) {
            return Removal.VERIFIED_ABSENT;
        } catch (UncheckedIOException failure) {
            return unconfirmed(failure);
        }
        if (!beforeDispatch.getAsBoolean()) return Removal.CANCELLED;
        try {
            app.deleteInstallation(Long.parseLong(resource.resourceId()));
        } catch (UncheckedIOException failure) {
            return unconfirmed(failure);
        }
        // GitHub returns 202. It has accepted work, not supplied a terminal removal receipt.
        return Removal.AWAITING_CONFIRMATION;
    }

    /**
     * The token service wraps every failure in the same exception, also its own, such as a key that cannot sign. A
     * request that ended at its time limit may have arrived.
     */
    private static Removal unconfirmed(UncheckedIOException failure) {
        Throwable cause = Objects.requireNonNull(failure.getCause()).getCause();
        // GitHub refuses a limited request, and the client holds back what would follow it.
        if (cause instanceof ProviderReply.ThrottleException) return Removal.LIMITED;
        if (cause instanceof WebClientException
                || cause instanceof CodecException
                || ProviderReply.causeOf(failure, TimeoutException.class) != null) {
            return Removal.AWAITING_CONFIRMATION;
        }
        throw failure;
    }
}
