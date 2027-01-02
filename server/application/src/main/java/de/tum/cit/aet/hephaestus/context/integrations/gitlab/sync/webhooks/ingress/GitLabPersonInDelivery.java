package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PersonInDelivery;
import org.springframework.stereotype.Component;

/** A GitLab delivery names a person by a user object, or by an ID as the sender or a participant of an item. */
@Component
class GitLabPersonInDelivery implements PersonInDelivery {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public String condition() {
        return PersonInDelivery.numericId(
                "$.** ? (@.id == $id && (exists(@.login) || exists(@.username)))",
                "$.** ? (@.user_id == $id || @.author_id == $id || @.assignee_id == $id"
                        + " || @.merge_user_id == $id || @.updated_by_id == $id || @.last_edited_by_id == $id"
                        + " || exists(@.assignee_ids ? (@ == $id)))");
    }
}
