package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.MembershipOrigin;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The organizations, groups and teams of one tool and the people in them, from the tool's own tables. A key is one of
 * {@link de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader#key}, and only the tool reads the id in it.
 */
public interface ToolPlaces {
    IntegrationKind tool();

    /**
     * What stands in the organizations or groups that the workspace connected, once for each connection that reaches it.
     * What the tool keeps secret from this reader is left out, also for an admin. What an admin hid is left out with
     * everything inside it, unless {@code hiddenToo}.
     */
    List<Group> groups(long workspaceId, long accountId, boolean hiddenToo);

    /** The repositories that stand directly in these groups, or that these teams were given. */
    Set<Long> repositories(long workspaceId, Set<String> keys);

    /**
     * The stored users who are in one of these groups themselves. Who is only there because a group above lets them in is
     * left out: their work is not work of the group.
     */
    Set<Long> ownMembers(long workspaceId, Set<String> keys);

    /** Who is in these groups now, once for each person and group. A key outside the workspace has nobody. */
    List<Membership> members(long workspaceId, Set<String> keys);

    /**
     * Who wrote stored work in these repositories, or stands on their open work: the authors of issues, changes, comments
     * and submitted reviews, and the assignees and requested reviewers of what is open.
     */
    List<? extends StoredAccount> actors(long workspaceId, Long[] issues, Long[] changes);

    /**
     * The open work that asks a team of these stored users for a review and has no verdict of them, by the name of the
     * team. A hidden or secret team is in the answer too: it still asks its members. Whoever shows the name checks that
     * the reader may see it. Empty for a tool that asks only people.
     */
    List<TeamRequest> teamRequests(long workspaceId, Set<Long> users);

    /**
     * @param repositoryId the repository of the work. Two tools can give their work the same number, but not their
     *     repositories
     * @param connectionId the connection that reaches the team; null if none does now
     */
    record TeamRequest(
            long workId,
            long repositoryId,
            long teamId,
            String team,
            @Nullable Long connectionId) {}

    /**
     * @param id the number of it in the tables of the tool; another tool can use the same one
     * @param kind the code of the tool's {@link de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceKind}
     * @param path the path that a repository in it starts with, if the tool has such paths
     * @param address the page of it on the server
     * @param parentKey what contains it directly, also if the reader may not see that
     * @param filter the word of the tool that narrows work to it, such as {@code team}; null for an organization of teams
     * @param mine whether an account of the reader is in it
     */
    record Group(
            long id,
            String key,
            String kind,
            String referenceKind,
            String referenceId,
            @Nullable String name,
            String path,
            String address,
            @Nullable String avatarUrl,
            @Nullable String parentKey,
            long serverId,
            long connectionId,
            @Nullable String filter,
            boolean mine) {
        /** Whether a filter of this word names it by this number. */
        public boolean named(String word, String number) {
            return word.equals(filter) && number.equals(Long.toString(id));
        }

        /** These keys, and the key of every group inside one of them. */
        public static Set<String> withDescendants(Collection<Group> groups, Set<String> keys) {
            var found = new HashSet<String>();
            var pending = new ArrayDeque<>(keys);
            while (!pending.isEmpty()) {
                var next = pending.pop();
                if (found.add(next))
                    groups.stream()
                            .filter(group -> next.equals(group.parentKey()))
                            .map(Group::key)
                            .forEach(pending::add);
            }
            return Set.copyOf(found);
        }
    }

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
