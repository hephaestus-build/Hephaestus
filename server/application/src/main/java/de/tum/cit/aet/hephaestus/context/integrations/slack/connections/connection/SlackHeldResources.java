package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The bot user of a connection, in its team, and the token of that bot user, whose parent is {@code team/bot user}. An
 * older installation did not record its bot user: {@code *} stands for each bot user of the team, so its removal guards
 * the team until an admin confirms it.
 */
@Component
public class SlackHeldResources implements HeldResources {
    private static final String ORIGIN = "https://slack.com";
    private static final String ANY_BOT = "*";

    /** Names a token without telling it. Stored rows hold this value, so its input never changes. */
    public static String tokenFingerprint(String token) {
        return ProviderResource.fingerprint("hephaestus/slack-bot-token/v1" + token);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public List<ProviderResource> of(ConnectionConfig config, @Nullable CredentialBundle credential) {
        var slack = (SlackConfig) config;
        if (slack.teamId() == null) return List.of();
        String bot = slack.botUserId() == null ? ANY_BOT : slack.botUserId();
        List<ProviderResource> held = new ArrayList<>();
        held.add(botUser(ORIGIN, slack.teamId(), bot));
        String fingerprint = credential instanceof BearerToken bearer
                ? tokenFingerprint(bearer.token())
                : slack.botTokenFingerprint();
        if (fingerprint != null) held.add(token(ORIGIN, slack.teamId(), bot, fingerprint));
        return List.copyOf(held);
    }

    @Override
    public List<ProviderResource> lessExact(ProviderResource resource) {
        if (resource.type() == ResourceType.BOT_USER && !ANY_BOT.equals(resource.resourceId()))
            return List.of(botUser(resource.origin(), resource.parentId(), ANY_BOT));
        int slash = resource.parentId().indexOf('/');
        if (resource.type() == ResourceType.BOT_TOKEN && slash >= 0)
            return List.of(
                    token(resource.origin(), resource.parentId().substring(0, slash), ANY_BOT, resource.resourceId()));
        return List.of();
    }

    @Override
    public boolean overlaps(ProviderResource owned, ProviderResource target) {
        if (!owned.origin().equals(target.origin())) return false;
        if (owned.type() == ResourceType.BOT_TOKEN)
            return target.type() == ResourceType.BOT_TOKEN && owned.resourceId().equals(target.resourceId());
        if (owned.type() != ResourceType.BOT_USER) return false;
        String team = owned.parentId();
        String bot = owned.resourceId();
        return switch (target.type()) {
            case BOT_USER ->
                team.equals(target.parentId()) && (ANY_BOT.equals(bot) || ANY_BOT.equals(target.resourceId()));
            case BOT_TOKEN ->
                target.parentId().startsWith(team + "/")
                        && (ANY_BOT.equals(bot)
                                || target.parentId().endsWith("/" + ANY_BOT)
                                || target.parentId().equals(team + "/" + bot));
            default -> false;
        };
    }

    /** A token ends only itself. Nothing that Hephaestus stores removes a bot user. */
    @Override
    public Optional<CredentialBundle> removalCredential(
            ProviderResource target, ConnectionConfig config, Supplier<Optional<CredentialBundle>> stored) {
        if (target.type() != ResourceType.BOT_TOKEN) return Optional.empty();
        String recorded = ((SlackConfig) config).botTokenFingerprint();
        if (recorded != null && !recorded.equals(target.resourceId())) return Optional.empty();
        return stored.get()
                .filter(credential -> credential instanceof BearerToken bearer
                        && tokenFingerprint(bearer.token()).equals(target.resourceId()));
    }

    private static ProviderResource botUser(String origin, String team, String bot) {
        return new ProviderResource(IntegrationKind.SLACK, origin, ResourceType.BOT_USER, team, bot, null);
    }

    private static ProviderResource token(String origin, String team, String bot, String fingerprint) {
        return new ProviderResource(
                IntegrationKind.SLACK, origin, ResourceType.BOT_TOKEN, team + "/" + bot, fingerprint, null);
    }
}
