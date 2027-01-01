package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubInstallationAction;
import de.tum.cit.aet.hephaestus.context.sync.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The receiver checked the signature. A replay must still match the installation control route. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubInstallationProof implements ProviderEventProof {
    private static final String PREFIX = "github.?.?.";
    private static final Set<String> SUBJECTS =
            Set.of(PREFIX + "installation", PREFIX + "installation_target", PREFIX + "installation_repositories");
    private final ObjectMapper mapper;

    private record Reference(String content, JsonNode payload, GitHubInstallationAction action)
            implements GitHubInstallationAction.Delivery {
        @Override
        public String toString() {
            return "GitHub installation delivery";
        }
    }

    @Override
    public boolean owns(String subject) {
        return SUBJECTS.contains(subject);
    }

    @Override
    public GitHubInstallationAction.@Nullable Delivery prove(@Nullable Long workspaceId, ProviderEvent event) {
        if (workspaceId == null
                || event.details().connectionId() == null
                || !owns(event.subject())
                || event.details().sender() != null
                || !PersonSourceNamespace.GITHUB_DEFAULT_URL.equals(
                        event.details().sourceServerUrl())) return null;
        String content = event.contentAsText();
        try {
            var payload = mapper.readTree(content);
            var action = GitHubSubjectKeyDeriver.installationAction(
                    payload, event.subject().substring(PREFIX.length()));
            return action == null ? null : new Reference(content, payload, action);
        } catch (JacksonException | IllegalArgumentException malformed) {
            throw new PayloadParsingException("Invalid GitHub installation event", malformed);
        }
    }
}
