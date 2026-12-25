package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.util.Set;

/**
 * The workspaces where Hephaestus could have read a channel message of a person. The retention deletes a message before the
 * answers that used it, and then no row says who wrote there.
 */
public interface PersonChannelWorkspaces {
    /** Each workspace that ever read a channel of a team of the person, also after that team was disconnected. */
    Set<Long> find(PersonScope person);
}
