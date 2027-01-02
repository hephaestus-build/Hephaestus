package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog.File;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog.Listing;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
class FigmaIntegration implements Integration.Connect, Integration.Listen<FigmaEvent> {
    @Bean
    Integration<File, Listing, FigmaEvent, FigmaFileRepository.Access> figma(
            FigmaRead read, FigmaSync sync, FigmaFileRepository files) {
        return new Integration<>(
                this,
                read,
                sync,
                FigmaFileRepository.Access::new,
                this,
                FigmaActions.declarations(
                        (owner, item) -> files.shared(owner, item).map(FigmaFileRepository.Selected::key)));
    }

    @Override
    public String provider() {
        return "figma";
    }

    @Override
    public Integration.Server inspect(Requests.ConnectionClient client) {
        if (!client.principal().integration().equals(provider())) throw new SecurityException("Wrong connection");
        return new Integration.Server(
                FigmaApi.ORIGIN,
                Optional.empty(),
                client.principal().account(),
                Set.of(
                        "file_content:read",
                        "file_metadata:read",
                        "file_comments:read",
                        "file_comments:write",
                        "file_versions:read"),
                Set.of(Integration.Operation.COMMENT, Integration.Operation.REPLY, Integration.Operation.REACT));
    }

    @Override
    public Set<Requests.Read<?, ?>> reads() {
        return FigmaApi.READS;
    }

    @Override
    public Set<Observation.Kind> reports() {
        return Set.of(Observation.Kind.VERSION, Observation.Kind.MESSAGE_ADDED);
    }

    @Override
    public List<Observation> translate(FigmaEvent verified) {
        return verified.observations();
    }
}
