package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record FigmaConfig(
        @Nullable UUID oauthAppId,
        String providerAccountId,
        boolean folders,
        @Nullable TokenMetadata tokenMetadata) implements ConnectionConfig {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public Optional<PersonSourceNamespace> sourceNamespace(IntegrationKind kind) {
        return Optional.of(
                new PersonSourceNamespace(IdentityProviderType.valueOf(kind.name()), FigmaApi.ORIGIN.toASCIIString()));
    }

    @Override
    public Set<String> linkHosts() {
        return Set.of("www.figma.com");
    }

    @Override
    public CredentialUse credentialUse() {
        return CredentialUse.ISSUED;
    }

    @Override
    public Optional<AccountLink> accountLink() {
        return Optional.of(new AccountLink(ServerAddress.of(FigmaApi.ORIGIN.toASCIIString()), null, null));
    }

    @Override
    public boolean holdsHooks() {
        return true;
    }

    @Override
    public ConnectionConfig reconnected(ConnectionConfig confirmed) {
        return confirmed;
    }

    @Override
    public boolean renewsToken() {
        return true;
    }

    @Override
    public ConnectionConfig withTokenMetadata(@Nullable TokenMetadata metadata) {
        return new FigmaConfig(oauthAppId, providerAccountId, folders, metadata);
    }

    @Override
    public ConnectionConfig withNewToken() {
        return withTokenMetadata(null);
    }
}
