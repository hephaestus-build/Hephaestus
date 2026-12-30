package de.tum.cit.aet.hephaestus.connections.integrations.github.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.PersonInDelivery;
import org.springframework.stereotype.Component;

/** A GitHub delivery names a person by a user object with their ID. */
@Component
class GitHubPersonInDelivery implements PersonInDelivery {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public String condition() {
        return PersonInDelivery.numericId("$.** ? (@.id == $id && (exists(@.login) || exists(@.username)))");
    }
}
