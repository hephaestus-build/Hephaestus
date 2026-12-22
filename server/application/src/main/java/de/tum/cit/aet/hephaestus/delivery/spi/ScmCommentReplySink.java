package de.tum.cit.aet.hephaestus.delivery.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import org.jspecify.annotations.Nullable;

/** Reads and writes command answers on one source-control provider. */
@SourceControlContract
public interface ScmCommentReplySink {
    IntegrationKind kind();

    /** Read every page. An incomplete read must throw, because returning absence permits another write. */
    Target read(long workspaceId, String address, String command, String marker);

    /** The immutable provider destination and, if already posted, the id of our answer. */
    record Target(
            String subject,
            @Nullable String thread,
            boolean commandPresent,
            @Nullable String receipt) {}

    /** Post to the target that was read and return the provider's id. A missing receipt is an unknown outcome. */
    String reply(long workspaceId, long itemId, Target target, String text, String marker);
}
