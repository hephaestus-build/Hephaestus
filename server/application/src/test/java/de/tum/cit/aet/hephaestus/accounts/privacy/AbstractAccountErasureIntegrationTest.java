package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDraft;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessage;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The people, work and conversations that the tests of a person's erasure build. */
abstract class AbstractAccountErasureIntegrationTest extends BaseIntegrationTest {

    @Autowired
    PracticeModelTestFixtures modelFixtures;

    @Autowired
    PracticeVersionService practiceVersions;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AccountRepository accounts;

    @Autowired
    IdentityProviderRepository providers;

    @Autowired
    IdentityRepository links;

    @Autowired
    WorkspaceRepository workspaces;

    @Autowired
    MembershipRepository memberships;

    @Autowired
    ConnectionRepository connections;

    @Autowired
    SlackMessageRepository slackMessages;

    @Autowired
    ConversationService conversations;

    @Autowired
    ConversationEntryService conversationEntries;

    @Autowired
    ReviewJobRepository agentJobRepository;

    @Autowired
    FeedbackCopyRepository feedbackCopyRepository;

    /** A GitLab server of the running test alone, so its people have the IDs that the test gives them. */
    IdentityProvider ownGitLab(String name) {
        return IdentityProviderFixtures.provider(
                providers, IdentityProviderType.GITLAB, "https://" + Unique.name(name) + ".example.test");
    }

    /** A workspace installed on a provider account with this login, and its GitHub connection. */
    long installation(String slug, String login, AccountType type) {
        var workspace = WorkspaceTestFixtures.activeWorkspace(slug);
        workspace.setAccountLogin(login);
        workspace.setAccountType(type);
        workspace = workspaces.saveAndFlush(workspace);
        var connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(Unique.id(), null));
        connection.setDisplayName(login);
        return Objects.requireNonNull(connections.saveAndFlush(connection).getId());
    }

    long authoredVersion(Workspace workspace, String slug, long accountId) {
        var kind = new ItemKind("scm.pull_request");
        var definition = DefinitionTestFixtures.withLineNotes(
                DefinitionTestFixtures.withReviewOn(
                        DefinitionTestFixtures.definition(kind, slug, "Check the authored practice.", null),
                        new ReviewOn(List.of(), Map.of())),
                false);
        var practice = practiceVersions.create(
                new PracticeVersionService.NewPractice(workspace.getId(), slug, kind, definition, null, 0, accountId));
        return Objects.requireNonNull(practice.getCurrentVersion().getId());
    }

    void keepCompositionInputs(DerivedConversation derived) {
        jdbc.update("""
            INSERT INTO review_composition_basis(job_id,workspace_id,admission_attempt,admission_digest,
                basis_version,basis_digest,copy_id,expires_at,copies,tools,payload)
            VALUES (?,?,0,?,1,?,?,CURRENT_TIMESTAMP + INTERVAL '1 hour',
                '[{"copyId":"00000000-0000-0000-0000-00000000c0b1","attempt":0,"note":"BASIS-COPIES-CANARY"}]'::jsonb,'[{"arguments":{"summary":"BASIS-TOOLS-CANARY"}}]'::jsonb,
                '{"files":{"record":"ORIGINAL-BASIS-CANARY"}}'::jsonb)
            """, derived.jobId(), derived.workspaceId(), "a".repeat(64), "b".repeat(64), UUID.randomUUID());
    }

    void keepWorkPlaceHandoff(DerivedConversation derived) {
        jdbc.update("""
            INSERT INTO work_place_handoff(id,workspace_id,review_id,job_id,item_id,producer,payload,payload_digest,
                expires_at,created_at)
            SELECT ?,j.workspace_id,j.review_id,j.id,r.item_id,'LEGACY',
                '{"files":{"record":"WORK-PLACE-HANDOFF-CANARY"}}'::jsonb,?,
                CURRENT_TIMESTAMP + INTERVAL '1 hour',CURRENT_TIMESTAMP
            FROM review_job j JOIN review r ON (r.id,r.workspace_id)=(j.review_id,j.workspace_id)
            WHERE j.id=? AND j.workspace_id=?
            """, UUID.randomUUID(), "c".repeat(64), derived.jobId(), derived.workspaceId());
    }

    void link(Account account, IdentityProvider provider, String subject, @Nullable String team) {
        Identity link = new Identity();
        link.setAccount(account);
        link.setProviderId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey(subject);
        link.setProviderTeamId(Objects.requireNonNullElse(team, ""));
        links.saveAndFlush(link);
    }

    Account accountFor(User user) {
        var existing = links.findActiveByProviderSubject(
                user.getProviderId(), user.getNativeId().toString(), null);
        if (existing.isPresent()) return existing.get().getAccount();
        var account = accounts.saveAndFlush(new Account(user.getLogin()));
        link(
                account,
                providers.findById(user.getProviderId()).orElseThrow(),
                user.getNativeId().toString(),
                null);
        return account;
    }

    void membership(Workspace workspace, User user) {
        Membership membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), accountFor(user).getId()));
        memberships.saveAndFlush(membership);
    }

    void message(
            Workspace workspace,
            String team,
            String root,
            String timestamp,
            String nativeUser,
            User member,
            String text) {
        SlackMessage message = new SlackMessage();
        message.setWorkspaceId(workspace.getId());
        message.setSlackTeamId(team);
        message.setSlackChannelId("C1");
        message.setSlackThreadTs(root);
        message.setSlackTs(timestamp);
        message.setAuthorSlackUserId(nativeUser);
        message.setAuthorAccountId(accountFor(member).getId());
        message.setText(text);
        slackMessages.saveAndFlush(message);
    }

    record DerivedConversation(
            List<UUID> practiceResultIds,
            UUID preparedId,
            UUID deliveredId,
            UUID messageId,
            UUID toolResultId,
            UUID jobId,
            long workspaceId) {}

    static ConversationEntryDraft entry(ConversationEntry.Kind kind, String text, @Nullable JsonNode payload) {
        return new ConversationEntryDraft(kind, ConversationEntry.Surface.APP, text, payload, null, null, null);
    }

    /** Hephaestus's answer as the end of its turn stores it, with a tool call whose arguments hold a credential. */
    JsonNode piAnswer(String text) {
        return ConversationLedgerFixtures.toolCall(
                ConversationLedgerFixtures.piId(),
                "context-call",
                "fetch_context",
                mapper.createObjectNode().put("authorization", "credential-canary " + text));
    }

    Conversation conversationOf(Workspace workspace, User owner) {
        return conversations.findOrCreateMain(
                workspace.getId(), Objects.requireNonNull(accountFor(owner).getId()));
    }

    /** A tool result in the owner's conversation that read data without recording whose. */
    UUID seedToolResult(Workspace workspace, User owner) {
        return seedToolResult(workspace, owner, "fetch_context");
    }

    UUID seedToolResult(Workspace workspace, User owner, String tool) {
        return conversationEntries
                .append(
                        workspace.getId(),
                        conversationOf(workspace, owner).getId(),
                        entry(
                                ConversationEntry.Kind.TOOL_RESULT,
                                "runtime-credential-canary unrelated-profile-canary",
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "context-call",
                                        tool,
                                        "runtime-credential-canary unrelated-profile-canary",
                                        false)))
                .getId();
    }

    DerivedConversation seedDerivedConversation(Workspace workspace, long threadId, User owner) {
        return seedDerivedConversation(workspace, threadId, owner, false);
    }

    DerivedConversation seedDerivedConversation(Workspace workspace, long threadId, User owner, boolean withProblem) {
        UUID toolResult = seedToolResult(workspace, owner);
        ConversationEntry message = conversationEntries.append(
                workspace.getId(),
                conversationOf(workspace, owner).getId(),
                entry(ConversationEntry.Kind.ANSWER, "Delivered guidance", piAnswer("Delivered guidance")));

        var work = modelFixtures.work(
                workspace, "conv-practice-" + workspace.getId() + "-" + owner.getId(), "chat.thread", threadId);
        var job = work.job();
        job.setCapture(mapper.valueToTree(Map.of(
                "sourcePath",
                "context/conversation.json",
                "author",
                owner.getNativeId().toString(),
                "privateCredential",
                "credential-canary",
                "sourceText",
                "unrelated-profile-canary")));
        job.keepReport(mapper.valueToTree(Map.of("sourceText", "unrelated-profile-canary")));
        agentJobRepository.save(job);
        var first = withProblem
                ? modelFixtures.resultWithProblem(
                        work,
                        Objects.requireNonNull(accountFor(owner).getId()),
                        "Result title",
                        PersonErasureAllStoresFixture.CANARY)
                : modelFixtures.result(
                        work, Objects.requireNonNull(accountFor(owner).getId()), "Result title");
        var second = modelFixtures.result(
                work, Objects.requireNonNull(accountFor(owner).getId()), "Result title");
        List<UUID> practiceResultIds = List.of(first.getId(), second.getId());
        var prepared = modelFixtures.feedback(
                first,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                "Practice guidance for developer " + owner.getId());
        var delivered = modelFixtures.feedback(
                second,
                FeedbackDestination.CONVERSATION,
                FeedbackState.DELIVERED,
                "Practice guidance for developer " + owner.getId());
        UUID copyId = FeedbackIds.copy(delivered.getId(), FeedbackCopyKind.CHAT_TURN, 0);
        feedbackCopyRepository.save(FeedbackCopy.builder()
                .id(copyId)
                .writeKey(copyId.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(copyId))
                .workspaceId(workspace.getId())
                .feedbackId(delivered.getId())
                .kind(FeedbackCopyKind.CHAT_TURN)
                .state(FeedbackCopyState.POSTED)
                .writeStartedAt(Instant.now())
                .conversationEntryId(message.getId())
                .postedAt(Instant.now())
                .createdAt(Instant.now())
                .build());
        return new DerivedConversation(
                practiceResultIds,
                prepared.getId(),
                delivered.getId(),
                message.getId(),
                toolResult,
                job.getId(),
                workspace.getId());
    }
}
