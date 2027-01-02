package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit;

import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitAddressRules;
import org.springframework.stereotype.Component;

@Component
public class GitLabCommitAddressRules implements CommitAddressRules {
    @Override
    public boolean isWebCommitter(String address) {
        return address.equals("noreply@gitlab.com");
    }

    /** A GitLab bot is a user of its own type, so its commits are linked to that user and need no address here. */
    @Override
    public boolean isTool(String address) {
        return false;
    }
}
