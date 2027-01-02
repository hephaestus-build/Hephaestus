package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants.MAX_PAGINATION_PAGES;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants.adaptPageSize;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants.extractNumericId;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabGroupMemberResponse.GitLabAccessLevel;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabGroupMemberResponse.GitLabMemberUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabOrganizationLinkService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/** Asks GitLab about one group or one member. Only {@link #refreshGroupPath} stores what it reads. */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class GroupReads {

    private static final Logger log = LoggerFactory.getLogger(GroupReads.class);
    private static final String GROUP_GLOBAL_ID_PREFIX = "gid://gitlab/Group/";
    private static final String USER_GLOBAL_ID_PREFIX = "gid://gitlab/User/";
    private static final int MEMBER_PAGE_SIZE = 100;

    /** The levels that let nobody read the group. */
    private static final Set<String> WITHOUT_ACCESS = Set.of("NO_ACCESS", "MINIMAL_ACCESS");

    /** Where the answer about one member holds each way into the group. */
    private static final Map<String, MemberOrigin> MEMBER_FIELDS =
            Map.of("direct", MemberOrigin.DIRECT, "inherited", MemberOrigin.INHERITED, "invited", MemberOrigin.INVITED);

    private final GitLabGraphQlClientProvider clients;
    private final GitLabGraphQlResponseHandler responses;
    private final GitLabOrganizationLinkService links;
    private final GitLabSyncProperties properties;

    /** One way that GitLab says a person has into a group. */
    public record ReportedGrant(
            MemberOrigin origin,
            String accessLevel,
            @Nullable Long fromGroupNativeId,
            @Nullable Instant expiresAt) {}

    /**
     * The people whom the group at {@code groupFullPath} gives access itself, directly or through a group that is
     * invited to it, each once, read with the scope's own credential. Empty unless GitLab listed the group completely
     * and every entry readably.
     *
     * <p>The ID of this group is not known here. GitLab answers for the project below it in the same request, so the
     * ID of the project shows that the group on this path is the one above it.
     *
     * @param projectPath the path of a project below the group
     * @param projectNativeId the ID that GitLab must give for that project on each page
     */
    public Optional<List<GitLabUserLookup>> listOwnGroupMembers(
            Long scopeId, String groupFullPath, String projectPath, long projectNativeId) {
        List<GitLabGroupMemberResponse> members = new ArrayList<>();
        if (!listMembers(scopeId, groupFullPath, projectPath, "gid://gitlab/Project/" + projectNativeId, members)) {
            return Optional.empty();
        }
        Map<Long, GitLabUserLookup> listed = new LinkedHashMap<>();
        for (GitLabGroupMemberResponse member : members) {
            if (member != null && member.isPendingInvitation()) continue;
            GitLabMemberUser user = member == null ? null : member.user();
            GitLabAccessLevel access = member == null ? null : member.accessLevel();
            String level = access == null ? null : access.stringValue();
            Long nativeId = user == null ? null : userId(user);
            if (user == null || nativeId == null || level == null) {
                log.warn("Skipped group members: reason=unreadableMember, groupPath={}", groupFullPath);
                return Optional.empty();
            }
            if (WITHOUT_ACCESS.contains(level)) continue;
            listed.putIfAbsent(
                    nativeId,
                    GitLabUserLookup.of(
                            user.id(), user.username(), user.name(), user.avatarUrl(), user.webUrl(), user.bot()));
        }
        return Optional.of(List.copyOf(listed.values()));
    }

    private static @Nullable Long userId(GitLabMemberUser user) {
        if (user.id() == null || user.username() == null) return null;
        try {
            return extractNumericId(user.id());
        } catch (IllegalArgumentException notAnId) {
            return null;
        }
    }

    /** Whether GitLab listed all members of the group above the project. */
    private boolean listMembers(
            Long scopeId,
            String groupFullPath,
            String projectPath,
            String projectGlobalId,
            List<GitLabGroupMemberResponse> members) {
        HttpGraphQlClient client = clients.forScope(scopeId, properties.graphqlTimeout());
        String context = "members for " + groupFullPath;
        String cursor = null;
        for (int page = 1; page < MAX_PAGINATION_PAGES; page++) {
            try {
                if (page > 1) Thread.sleep(properties.paginationThrottle().toMillis());
                clients.waitIfRateLimitLow(scopeId);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName("GetGroupMembers")
                    .variable("fullPath", groupFullPath)
                    .variable("relations", GitLabGroupMemberResponse.OWN_RELATIONS)
                    .variable("projectPath", projectPath)
                    .variable("withProject", true)
                    .variable("first", adaptPageSize(MEMBER_PAGE_SIZE, clients.getRateLimitRemaining(scopeId)))
                    .variable("after", cursor));
            if (responses.handle(response, context, log).action()
                    == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) return false;
            // A page with field errors, such as a member whose access level is missing, does not say who has access.
            if (!Objects.requireNonNull(response).getErrors().isEmpty()
                    || !projectGlobalId.equals(response.field("project.id").getValue())
                    || !responses.isWholePage(response, "group.groupMembers")) {
                log.warn("Stopped group member read: reason=pageNotReadable, groupPath={}", groupFullPath);
                return false;
            }
            members.addAll(response.field("group.groupMembers.nodes").toEntityList(GitLabGroupMemberResponse.class));
            GitLabPageInfo pageInfo = Objects.requireNonNull(
                    response.field("group.groupMembers.pageInfo").toEntity(GitLabPageInfo.class));
            if (!pageInfo.hasNextPage()) return true;
            String next = pageInfo.endCursor();
            if (next == null || responses.isPaginationLoop(next, cursor, context, log)) {
                log.warn("Stopped group member read: reason=noNextPage, groupPath={}", groupFullPath);
                return false;
            }
            cursor = next;
        }
        log.warn("Stopped group member read: reason=tooManyPages, groupPath={}", groupFullPath);
        return false;
    }

    /**
     * The group GitLab reports under {@code groupNativeId} to the workspace's own credential, whatever path it has now;
     * empty when GitLab reports none. A response GitLab could not give throws, so a caller can retry.
     */
    public Optional<GitLabDescendantGroupResponse> fetchGroup(Long scopeId, long groupNativeId) {
        String globalId = GROUP_GLOBAL_ID_PREFIX + groupNativeId;
        ClientGraphQlResponse response =
                query(scopeId, "GetGroupsByIds", Map.of("ids", List.of(globalId)), "group " + groupNativeId);
        if (response.field("groups.nodes").getValue() == null) {
            throw new GitLabSyncException("GitLab did not list group " + groupNativeId);
        }
        List<GitLabDescendantGroupResponse> groups =
                response.field("groups.nodes").toEntityList(GitLabDescendantGroupResponse.class);
        return groups.stream().filter(group -> globalId.equals(group.id())).findFirst();
    }

    /**
     * Reads the connected group by its ID and stores the path that it has now, which every other read of the group
     * names. When GitLab does not list the group, the stored path stays. It also stays while GitLab refuses the token:
     * then each read only repeats the refusal, and the next sync after the token works again reads the path.
     *
     * @return whether another path was stored before
     */
    public boolean refreshGroupPath(long scopeId) {
        ActiveConnection source = links.connectedGroup(scopeId).orElse(null);
        if (source == null || source.has(ConnectionProblemType.CREDENTIAL_REFUSED)) return false;
        return GroupFacts.groupOf(source)
                .flatMap(groupId -> fetchGroup(scopeId, groupId))
                .map(GitLabDescendantGroupResponse::fullPath)
                .map(path -> links.storeGroupPath(scopeId, source.fencingToken(), path))
                .orElse(false);
    }

    /**
     * Every way that GitLab says {@code userNativeId} has into the group at {@code groupFullPath}, which must still be
     * the group {@code groupNativeId}; none when the user is not a member. Empty when GitLab reports no such group,
     * which proves nothing about the membership. A response GitLab could not give, or an entry without a level, throws,
     * so a caller can retry.
     */
    public Optional<List<ReportedGrant>> fetchMembership(
            Long scopeId, String groupFullPath, long groupNativeId, long userNativeId) {
        String userGlobalId = USER_GLOBAL_ID_PREFIX + userNativeId;
        ClientGraphQlResponse response = query(
                scopeId,
                "GetGroupMember",
                Map.of("fullPath", groupFullPath, "userIds", List.of(userGlobalId)),
                "membership in group " + groupNativeId);
        if (!(GROUP_GLOBAL_ID_PREFIX + groupNativeId)
                .equals(response.field("group.id").getValue())) {
            return Optional.empty();
        }
        var grants = new ArrayList<ReportedGrant>();
        for (var field : MEMBER_FIELDS.entrySet()) {
            String nodes = "group." + field.getKey() + ".nodes";
            if (response.field(nodes).getValue() == null) {
                throw new GitLabSyncException("GitLab did not list members for " + groupFullPath);
            }
            for (GitLabGroupMemberResponse member :
                    response.field(nodes).toEntityList(GitLabGroupMemberResponse.class)) {
                // Only an empty list proves no membership; an entry that cannot be read may be this user's.
                GitLabMemberUser user = member.user();
                GitLabAccessLevel level = member.accessLevel();
                if (user == null
                        || user.id() == null
                        || level == null
                        || level.stringValue() == null
                        || level.integerValue() == null) {
                    throw new GitLabSyncException("GitLab listed an unreadable member for " + groupFullPath);
                }
                if (!userGlobalId.equals(user.id())) continue;
                MemberOrigin origin = field.getValue();
                grants.add(new ReportedGrant(
                        origin,
                        level.stringValue(),
                        origin == MemberOrigin.DIRECT ? null : member.grantingGroupId(),
                        BaseGitLabProcessor.parseGitLabTimestamp(member.expiresAt())));
            }
        }
        return Optional.of(grants);
    }

    private ClientGraphQlResponse query(Long scopeId, String document, Map<String, Object> variables, String context) {
        var request = clients.forScope(scopeId, properties.graphqlTimeout()).documentName(document);
        variables.forEach(request::variable);
        ClientGraphQlResponse response = ScmGraphQlRead.execute(request);
        // An errored field cannot prove a group or member absent.
        if (responses.handle(response, context, log).action()
                        != GitLabGraphQlResponseHandler.HandleResult.Action.CONTINUE
                || !Objects.requireNonNull(response).getErrors().isEmpty()) {
            GitLabSyncException failure =
                    GitLabSyncException.unanswered("GitLab did not answer for " + context, response);
            throw failure;
        }
        return Objects.requireNonNull(response);
    }
}
