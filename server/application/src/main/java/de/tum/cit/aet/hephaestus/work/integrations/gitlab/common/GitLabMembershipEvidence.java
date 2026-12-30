package de.tum.cit.aet.hephaestus.work.integrations.gitlab.common;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.graphql.client.HttpGraphQlClient;

/** A combined GitLab listing gives the effective role but does not name the relation that supplied it. */
public record GitLabMembershipEvidence(Map<String, Map<Long, Grant>> relations) {
    private static final Logger log = LoggerFactory.getLogger(GitLabMembershipEvidence.class);

    public record Grant(
            GitLabUserLookup user,
            String role,
            int level,
            @Nullable Long groupId,
            @Nullable Instant expiresAt) {}

    /** What supplied a role. GitLab does not name the group to a token that cannot read it. */
    public record Source(
            String origin, @Nullable Long groupId, @Nullable Instant expiresAt) {}

    /** A tie between two grants does not identify a unique source for the role. */
    public @Nullable Source source(long userId, @Nullable String role, boolean effective) {
        Source found = null;
        for (String relation :
                effective ? GitLabGroupMemberResponse.EFFECTIVE_RELATIONS : GitLabGroupMemberResponse.TEAM_RELATIONS) {
            var grant = relations.getOrDefault(relation, Map.of()).get(userId);
            if (grant == null || !grant.role().equals(role)) continue;
            if (found != null) return null;
            found = new Source(
                    relation.equals("SHARED_FROM_GROUPS") ? "INVITED" : relation, grant.groupId(), grant.expiresAt());
        }
        return found;
    }

    public Map<Long, Grant> inherited() {
        return relations.getOrDefault("INHERITED", Map.of());
    }

    /** Evidence reads run outside the grant transaction. Failure cannot add or revoke workspace access. */
    public static Optional<GitLabMembershipEvidence> read(
            HttpGraphQlClient client,
            GitLabGraphQlClientProvider clients,
            GitLabGraphQlResponseHandler handler,
            long workspaceId,
            String path,
            long groupId) {
        var relations = new HashMap<String, Map<Long, Grant>>();
        try {
            for (String relation : GitLabGroupMemberResponse.EFFECTIVE_RELATIONS) {
                var grants = new HashMap<Long, Grant>();
                if (!readRelation(client, clients, handler, workspaceId, path, groupId, relation, grants)) {
                    log.warn("Incomplete GitLab membership evidence: groupId={}, relation={}", groupId, relation);
                    return Optional.empty();
                }
                relations.put(relation, grants);
            }
            return Optional.of(new GitLabMembershipEvidence(relations));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (SyncRunLostException | ConnectionEndedException lost) {
            throw lost;
        } catch (RuntimeException failed) {
            log.warn(
                    "Skipped GitLab membership evidence: groupId={}, error={}",
                    groupId,
                    failed.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static boolean readRelation(
            HttpGraphQlClient client,
            GitLabGraphQlClientProvider clients,
            GitLabGraphQlResponseHandler handler,
            long workspaceId,
            String path,
            long groupId,
            String relation,
            Map<Long, Grant> grants)
            throws InterruptedException {
        var cursors = new HashSet<String>();
        String cursor = null;
        for (int page = 0; page < GitLabSyncConstants.MAX_PAGINATION_PAGES; page++) {
            clients.waitIfRateLimitLow(workspaceId);
            var response = ScmGraphQlRead.execute(client.documentName("GetGroupMembers")
                    .variable("fullPath", path)
                    .variable("relations", List.of(relation))
                    .variable("projectPath", "")
                    .variable("withProject", false)
                    .variable(
                            "first",
                            GitLabSyncConstants.adaptPageSize(
                                    GitLabSyncConstants.DEFAULT_PAGE_SIZE, clients.getRateLimitRemaining(workspaceId)))
                    .variable("after", cursor));
            if (response == null
                    || !response.getErrors().isEmpty()
                    || !GitLabGraphQlResponseHandler.isGroup(response, groupId)
                    || !handler.isWholePage(response, "group.groupMembers")) return false;
            var members = response.field("group.groupMembers.nodes").toEntityList(GitLabGroupMemberResponse.class);
            for (var member : members) {
                if (member == null) return false;
                if (member.isPendingInvitation()) continue;
                var user = member.user();
                var access = member.accessLevel();
                if (user == null
                        || user.id() == null
                        || !user.id().startsWith("gid://gitlab/User/")
                        || user.username() == null
                        || user.username().isBlank()
                        || access == null
                        || access.stringValue() == null
                        || access.stringValue().isBlank()
                        || access.integerValue() == null) return false;
                long id = GitLabSyncConstants.extractNumericId(user.id());
                if (id <= 0 || !user.id().equals("gid://gitlab/User/" + id)) return false;
                var lookup = GitLabUserLookup.of(
                        user.id(), user.username(), user.name(), user.avatarUrl(), user.webUrl(), user.bot());
                grants.merge(
                        id,
                        new Grant(
                                lookup,
                                access.stringValue(),
                                access.integerValue(),
                                groupId(member),
                                BaseGitLabProcessor.parseGitLabTimestamp(member.expiresAt())),
                        (a, b) -> a.level() >= b.level() ? a : b);
            }
            var info = response.field("group.groupMembers.pageInfo").toEntity(GitLabPageInfo.class);
            if (info == null) return false;
            if (!info.hasNextPage()) return true;
            cursor = info.endCursor();
            if (members.isEmpty() || cursor == null || cursor.isBlank() || !cursors.add(cursor)) return false;
        }
        return false;
    }

    private static @Nullable Long groupId(GitLabGroupMemberResponse member) {
        var group = member.group();
        return group == null || group.id() == null ? null : GitLabSyncConstants.extractNumericId(group.id());
    }
}
