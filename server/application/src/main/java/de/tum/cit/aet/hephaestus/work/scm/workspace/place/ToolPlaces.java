package de.tum.cit.aet.hephaestus.work.scm.workspace.place;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.MembershipOrigin;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The organizations, groups and teams of one tool and the people in them, from the tool's own tables. A key is one of
 * {@link de.tum.cit.aet.hephaestus.work.spi.PlaceReader#key}, and only the tool reads the id in it.
 */
public interface ToolPlaces {
    IntegrationKind tool();

    /**
     * What stands in the organizations or groups that the workspace connected, once for each connection that reaches it.
     * What the tool keeps secret from this reader is left out, also for an admin. What an admin hid is left out with
     * everything inside it, unless {@code hiddenToo}.
     */
    List<Group> groups(long workspaceId, long accountId, boolean hiddenToo);

    /** Who is in these groups now, once for each person and group. A key outside the workspace has nobody. */
    List<Membership> members(long workspaceId, Set<String> keys);

    /**
     * Who wrote stored work in these repositories, or stands on their open work: the authors of issues, changes, comments
     * and submitted reviews, and the assignees and requested reviewers of what is open.
     */
    List<? extends StoredAccount> actors(long workspaceId, Long[] issues, Long[] changes);

    /**
     * @param kind the code of the tool's {@link de.tum.cit.aet.hephaestus.work.spi.PlaceKind}
     * @param path the path that a repository in it starts with, if the tool has such paths
     * @param address the page of it on the server
     * @param parentKey what contains it directly, also if the reader may not see that
     * @param mine whether an account of the reader is in it
     */
    record Group(
            String key,
            String kind,
            String referenceKind,
            String referenceId,
            @Nullable String name,
            String path,
            String address,
            @Nullable String avatarUrl,
            @Nullable String parentKey,
            long providerId,
            long connectionId,
            boolean mine) {}

    /**
     * @param role the tool's own word; null if it did not say one
     * @param origin null if the tool did not say it
     * @param grantedBy the key of the group that gives the membership, also if the reader may not see that; null if it is
     *     not known
     */
    record Membership(
            String placeKey,
            StoredAccount account,
            @Nullable String role,
            @Nullable MembershipOrigin origin,
            @Nullable String grantedBy,
            @Nullable Instant expiresAt) {}
}
