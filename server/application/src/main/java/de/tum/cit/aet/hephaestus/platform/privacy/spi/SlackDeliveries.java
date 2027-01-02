package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.time.Duration;
import java.util.List;

/** Direct replies for the erasure of their recipient, workspace or organization. */
public interface SlackDeliveries {
    Duration SEND_LIMIT = Duration.ofHours(24);

    record Status(boolean sending, List<ExternalDelivery> replies) {}

    Status forAccount(long accountId);

    boolean sendingInWorkspace(long workspaceId);

    /** The caller has bound the organization that it is erasing. */
    boolean sendingInOrganization();
}
