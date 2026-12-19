package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The account's own words in the review discussions of project teams, in every workspace, also of a team that it left or
 * that was removed (GDPR Art. 15(1)). Other members' messages and Hephaestus's messages stay out, and so do erased
 * messages.
 */
public interface AccountTeamMessageExport {
    List<Message> messages(long accountId);

    /** @param reviewId the team review whose discussion holds the message */
    record Message(String workspace, UUID reviewId, String text, Instant writtenAt) {}
}
