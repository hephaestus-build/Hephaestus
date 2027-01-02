package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.principal.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.HostSessions;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Place;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence.Proof;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.workflows.Criteria;
import de.tum.cit.aet.hephaestus.reviews.workflows.ShippedWorkflows;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.EmptyConversationHistory;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.RunCallFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.lang.reflect.AnnotatedElement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The canary sweep of ADR 0167 decision 3: a board review's content is on the host routes of its board only, to a
 * current member who holds the key that the editor keeps on the board. One board review carries a marker in every text
 * column it owns, and a person's review, its twin, carries another. Every GET route of the API is probed as four
 * readers, or listed with the reason it is not.
 *
 * <ul>
 *   <li>No route outside the host routes of the board serves its marker, to any reader, the key holder included.
 *   <li>A member without the key, an administrator without it, and a former member who holds it cannot read the marker.
 *   <li>The twin's marker shows that a route serves review content at all.
 *   <li>No administrator reads the twin's checks or problems, by text or by ID (ADR 0125, item 5 of the 6 December
 *       amendment). They still read the feedback on the work that rests on them.
 *   <li>The version that the former member sent carries a third marker. Their own export holds it, and no other route
 *       serves it.
 *   <li>Each review has a run that pins a workflow with the review's marker as its name. Only the person of a review
 *       opens the page of its run and the signal that the run changed.
 * </ul>
 *
 * A new GET route is either probed or listed here: the inventory test fails on one that is neither. A probed route
 * needs a control (an admitted reader gets a marker back), or a reason in {@code NO_REVIEW_CONTENT}, unless only
 * administrators may call it.
 */
@Tag("integration")
class BoardContentCanarySweepIntegrationTest extends BaseIntegrationTest implements EmptyConversationHistory {
    private static final String BOARD = "BOARDCANARY7Q2X";
    private static final String SELECTION = "SELECTIONCANARY4Q8G";
    private static final String SUBMISSION = "SUBMISSIONCANARY6Z5C";
    private static final String TWIN = "TWINCANARY4K9W";
    /** What the twin's checks and problems say. It holds {@link #TWIN}; the feedback's own words hold only that. */
    private static final String PERSONAL = TWIN + "CHECK";
    /** The version that the former member sent: theirs to export. */
    private static final String OWN = "OWNCANARY8R3V";

    private static final String OWN_EXPORT = "/user/exports/{id}/download";
    private static final String OWN_DELIVERY = "/user/person-data-deliveries/{id}/download";
    /** The person's own copies of their data: their export and an access request's delivery (ADR 0164). */
    private static final Set<String> OWN_COPIES = Set.of(OWN_EXPORT, OWN_DELIVERY);

    private static final Pattern VARIABLE = Pattern.compile("\\{\\*?(\\w+)}");
    private static final String INSTANCE_ADMIN = "hasAuthority('app_admin')";
    /**
     * The paths of the host API, which take an editor host's session and refuse an app sign-in
     * (HostApiSecurityConfiguration HOST_PATHS, ADR 0175). The sweep reads them with each reader's own host session.
     */
    private static final Pattern HOST_PATH = Pattern.compile("/(workspaces/[^/]+/)?host/.*");

    /** A problem body repeats the requested path, which may hold an id the reader sent. */
    private static final Pattern INSTANCE = Pattern.compile("\"instance\":\"[^\"]*\"");

    /** The workspace prefix of a route, as the mappings spell it below the API prefix. */
    private static final String W = "/workspaces/{workspaceSlug}";

    private static final String BOARD_PAGE = W + "/work/figma/boards/{itemId}";
    /** The routes that show the sender what the board itself holds. */
    private static final Set<String> CONTENT_ROUTES = Set.of(W + "/work/items/{itemId}", BOARD_PAGE);

    private static final Set<String> WORK_ROUTES = Set.of(
            W + "/work/items",
            W + "/work/items/{itemId}",
            W + "/work/counts",
            W + "/work/overview",
            W + "/work/figma/boards",
            BOARD_PAGE);
    /** These reads refuse a request without a question. Lists and counts ask for boards; a duration has no board type. */
    private static final Map<String, String> QUESTIONS = Map.of(
            W + "/work/items",
            "type=figma.board",
            W + "/work/counts",
            "type=figma.board&by=type&of=activity&from="
                    + LocalDate.now(ZoneOffset.UTC).minusDays(300)
                    + "&to="
                    + LocalDate.now(ZoneOffset.UTC).plusDays(2),
            W + "/work/overview",
            "from="
                    + LocalDate.now(ZoneOffset.UTC).minusDays(300)
                    + "&to="
                    + LocalDate.now(ZoneOffset.UTC).plusDays(2),
            W + "/work/durations",
            "measure=merge");

    /**
     * The reads of a person's own Personal session. A stand-in for the runtime answers each session with other words: the
     * sender's session holds the board's marker, so a route that asks another person's session leaks it.
     */
    private static final Set<String> OWN_SESSION = Set.of(
            W + "/conversation",
            W + "/conversation/entries",
            W + "/conversation/entries/{entryId}/thread",
            W + "/conversation/events",
            W + "/conversations",
            W + "/conversations/search",
            W + "/activity",
            W + "/notes");

    private static final String OWN_EVIDENCE = W + "/practices/checks/{checkId}/evidence/{piece}";
    /**
     * GET routes that the sweep does not probe, by path below the API prefix, with the reason. A route that serves review
     * content is never listed for convenience: it is probed.
     */
    private static final Map<String, String> NOT_PROBED = Map.ofEntries(
            Map.entry(
                    "/admin/organizations/first-admin/lookup",
                    "Only an instance administrator can look up an account on the sign-in server."),
            Map.entry(
                    W + "/connections/{connectionId}/figma/check",
                    "Checks a file selection with Figma before the workspace imports the file."),
            Map.entry(
                    "/admin/login-providers/{registrationId}/dependent-accounts",
                    "Instance admin only: no reader of this sweep reaches it."),
            Map.entry("/admin/person-data/{id}", "Organization admin only: no reader of this sweep reaches it."),
            Map.entry("/auth/client/configuration", "An installed client's sign-in settings; no review content."),
            Map.entry("/auth/dev-login/client", "A development sign-in for an installed client; no review content."),
            Map.entry("/auth/login", "The start of an OAuth sign-in; no review content."),
            Map.entry("/admin/learning-catalog/entries/{key}", "The instance's Learning catalog; no review content."),
            Map.entry(W + "/learning/catalog/{key}", "A Learning text that the catalog offers; no review content."),
            Map.entry(W + "/learning/entries/{key}", "An outcome, an activity or a resource; no review content."),
            Map.entry(W + "/learning/entries/{key}/draft", "The draft of a Learning text; no review content."),
            Map.entry(W + "/learning/entries/{key}/versions", "The versions of a Learning text; no review content."),
            Map.entry(
                    W + "/learning/entries/{key}/versions/{number}",
                    "One version of a Learning text; no review content."),
            Map.entry("/mcp/oauth/requests/{requestId}", "An OAuth consent request; no review content."),
            Map.entry("/oauth/callback/{kind}", "An OAuth callback; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/provider-resource-cleanup",
                    "An integration connection; no review content."),
            Map.entry(W + "/connections/{connectionId}/sync", "An integration connection; no review content."),
            Map.entry(W + "/connections/{connectionId}/sync/jobs", "An integration connection; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/sync/resources", "An integration connection; no review content."),
            Map.entry(W + "/connections/{connectionId}/actions", "The allowed kinds of action; no review content."),
            Map.entry(W + "/connections/{connectionId}/check", "An integration connection; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/unconfirmed-actions",
                    "The ids, kinds and times of actions; no review content."),
            Map.entry(W + "/connections/{id}", "An integration connection; no review content."),
            Map.entry(
                    W + "/practices/feedback/on-work",
                    "A board has no provider address, and the database refuses feedback of a board review. The route"
                            + " returns no bodies."),
            Map.entry(
                    W + "/practices/review-context",
                    "A board has no provider address. The route returns an item reference and what the caller may"
                            + " do, never review content."),
            Map.entry(
                    W + "/admin/plans/programs/{programId}",
                    "A program's draft, for workspace admins; no review content."),
            Map.entry(
                    W + "/admin/plans/programs/{programId}/preview",
                    "What a program's draft would do for invented people; no review content."),
            Map.entry(
                    W + "/admin/plans/programs/{programId}/versions", "The versions of a program; no review content."),
            Map.entry(
                    W + "/admin/plans/programs/{programId}/versions/{number}",
                    "One version of a program; no review content."),
            Map.entry(
                    W + "/plans/programs/{programId}",
                    "A published program and the reader's own dates; no review content."),
            Map.entry(W + "/connections/{connectionId}/channels", "Channel names and states; no review content."),
            Map.entry(W + "/connections/{connectionId}/channels/available", "Channel names; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/channels/readers-notice",
                    "The fixed words of a notice; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/channels/{nativeId}",
                    "The name and state of a channel; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/channels/{nativeId}/consent-events",
                    "A Slack channel's consent events; no review content."),
            Map.entry(W + "/connections/{connectionId}/opt-outs", "Senders who opted out; no review content."),
            Map.entry(W + "/connections/{connectionId}/projects", "Project paths and states; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/projects/available",
                    "Projects that GitLab shows; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/projects/{nativeId}",
                    "The path and state of a project; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/repositories", "Repository names and states; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/repositories/available", "A repository name; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/repositories/{nativeId}",
                    "The name and state of a repository; no review content."),
            Map.entry(
                    W + "/work/slack/channels/{channelId}/members",
                    "SlackChannelMembersDTO: people of the workspace; no review content."),
            Map.entry(
                    W + "/work/slack/threads/{itemId}/messages",
                    "Slack messages. It refuses the items of every other tool, as the probed route of the thread does."));

    /**
     * Probed GET routes that serve no review content, by path below the API prefix, with the reason. The sweep still
     * probes each of them as every reader, so a leak fails it, but no reader can get a marker back to prove the route
     * reaches review content. A listed route that does return a marker fails the sweep: it is not listed.
     */
    private static final Map<String, String> NO_REVIEW_CONTENT = Map.ofEntries(
            Map.entry(W + "/my-reviews", "Item and review references, status and time only. No check or feedback."),
            Map.entry(
                    W + "/my-reviews/{review}/runs/{run}/events",
                    "These reviews predate the runtime. None has a pin for an event read. ReviewRuntimeIntegrationTest covers the owner read."),
            Map.entry(
                    W + "/my-reviews/{review}/runs/{run}/steps/{path}",
                    "No review here has a retained runtime step. ReviewRuntimeIntegrationTest opens a retained step as its owner."),
            Map.entry(
                    "/.well-known/hephaestus-provenance-keys.json",
                    "The public provenance key set (ProvenanceKeys.publicJwkSet)."),
            Map.entry("/.well-known/jwks.json", "The public JWT signing key set."),
            Map.entry("/contributors", "ContributorDTO: the project's GitHub contributors and their counts."),
            Map.entry("/host/workspaces", "HostWorkspaceDTO: the person's workspaces by name, and one flag."),
            Map.entry(W + "/host/workflows", "HostWorkflowChoiceDTO: the keys and names of Workflows."),
            Map.entry("/identity-providers", "IdentityProviderViewDTO: sign-in providers by name, type and base URL."),
            Map.entry("/mcp/oauth/authorize", "A redirect with no body."),
            Map.entry("/operator", "OperatorStatementDTO: the operator's statement and support links."),
            Map.entry("/public/usage", "PublicUsageDTO: instance-wide counts."),
            Map.entry("/user", "CurrentUserViewDTO: the account's identity, roles and consent."),
            Map.entry("/user/ai-choice", "AccountAiChoiceDTO: one choice and its time."),
            Map.entry("/user/consent", "ConsentStatusDTO: the notice version and consent flags."),
            Map.entry(
                    "/user/exports/{id}",
                    "ExportStatusDTO: an export's status and times; the download is probed apart."),
            Map.entry(
                    "/user/host-pairings/{pairingId}",
                    "HostPairingRequestDTO: the host kind, the device label, the times and three codes."),
            Map.entry("/user/identities", "IdentityViewDTO: the account's provider identities."),
            Map.entry(
                    "/user/person-data-deliveries",
                    "PersonDataDeliveryDTO: a delivery's id and times; the download is probed apart."),
            Map.entry("/user/notification-preferences", "NotificationPreferencesDTO: flags."),
            Map.entry("/user/passkeys", "PasskeyStatusDTO: passkey labels and times."),
            Map.entry("/user/profile", "The account holder writes their preferences and note."),
            Map.entry("/user/plans/goals", "GoalDTO: the reader's own words, and the name of an outcome."),
            Map.entry("/tools", "InstanceToolsDTO: the addresses of the code hosts and the creation policy."),
            Map.entry("/user/personal-ai", "PersonalAiReadinessDTO: one readiness state; no review content."),
            Map.entry("/user/restore-notice", "RestoreNoticeDTO: two restore times and one flag."),
            Map.entry("/user/sessions", "SessionViewDTO: the account's sessions."),
            Map.entry("/user/settings", "UserSettingsDTO: a delivery flag and a time zone."),
            Map.entry("/user/slack/preferences", "SlackUserPreferencesDTO: Slack workspace names and flags."),
            Map.entry("/workspaces", "WorkspaceListItemDTO: workspace metadata."),
            Map.entry(W, "WorkspaceDTO: workspace metadata and feature flags."),
            Map.entry(
                    W + "/conversation",
                    "The caller's own Personal session, addressed by their account. No session runs here."),
            Map.entry(
                    W + "/conversation/entries",
                    "The caller's own Personal session, addressed by their account. No session runs here."),
            Map.entry(
                    W + "/conversation/events",
                    "The caller's own Personal session, addressed by their account. No session runs here."),
            Map.entry(
                    W + "/conversations",
                    "The caller's own Personal session, addressed by their account. No session runs here."),
            Map.entry(
                    W + "/activity",
                    "The caller's own Personal session, addressed by their account. No session runs here."),
            Map.entry(
                    W + "/notes",
                    "The caller's own Personal session, addressed by their account. No session runs here."),
            Map.entry(W + "/work/durations", "WorkDurationsDTO: numbers and times of repository work."),
            Map.entry(
                    W + "/work/items/{itemId}/history",
                    "Source events. For a board, each event gives the sender and the submission time."),
            Map.entry(W + "/work/links/resolve", "The item and place of a link that the reader can open."),
            Map.entry(
                    W + "/work/figma/files", "References to files from Figma. A board submission is a separate item."),
            Map.entry(
                    W + "/work/figma/files/{itemId}",
                    "Opens only a figma.file item. A submission is a figma.board item."),
            Map.entry(W + "/work/outline/collections/{id}/members", "People who can open an Outline collection."),
            Map.entry(W + "/work/outline/groups", "Groups that give access to a collection the reader can open."),
            Map.entry(W + "/work/outline/groups/{id}/members", "People in an Outline group."),
            Map.entry(W + "/work/outline/memberships", "The Outline collections and groups of the requested people."),
            Map.entry(
                    W + "/work/figma/insights",
                    "FigJamInsightsDTO: how many boards the member submitted on which days."),
            Map.entry(W + "/work/outline/documents", "Outline documents that the member may list; no board is one."),
            Map.entry(W + "/work/outline/collections", "Names of Outline collections that the member may read."),
            Map.entry(W + "/work/outline/insights", "Counts of Outline documents."),
            Map.entry(
                    W + "/work/outline/documents/{itemId}",
                    "Refuses the items of every other tool; the shared item route is probed."),
            Map.entry(
                    W + "/work/outline/documents/{itemId}/comparison",
                    "Two Outline revisions require an admitted document."),
            Map.entry(W + "/work/slack/channels", "SlackChannelDTO: names and sync state of Slack channels."),
            Map.entry(W + "/work/slack/threads", "Slack threads that the member may list; no board is one."),
            Map.entry(
                    W + "/work/slack/threads/{itemId}",
                    "Refuses the items of every other tool; the shared item route is probed."),
            Map.entry(
                    W + "/work/slack/insights",
                    "SlackInsightsDTO: counts, times, channel ids and the caller's own filter."),
            Map.entry(
                    W + "/work/slack/memberships",
                    "SlackMembershipsDTO: keys of people and accounts, and channel ids."),
            Map.entry(
                    W + "/practices/items/{itemId}/feedback-deliveries",
                    "Refuses a board: a plan is for work that takes comments. FeedbackDeliveriesTest covers who reads one."),
            Map.entry(W + "/context-echo", "A test controller (testconfig) that echoes the workspace context."),
            Map.entry(W + "/members", "WorkspaceMembershipDTO: accounts, roles and join times."),
            Map.entry(W + "/people", "Workspace members and linked accounts."),
            Map.entry(W + "/people/me", "The reader’s own accounts."),
            Map.entry(W + "/people/{personKey}", "One person’s accounts."),
            Map.entry(W + "/tools", "ToolDTO: the names that each connected tool uses."),
            Map.entry(W + "/members/me", "WorkspaceMembershipDTO: the caller's membership."),
            Map.entry(W + "/plans/goals", "GoalDTO: the reader's own words, and the name of an outcome."),
            Map.entry(W + "/plans/programs", "OwnProgramDTO: published programs and the reader's own dates."),
            Map.entry(W + "/onboarding/me", "WorkspaceOnboardingDTO: flags, model names and links."),
            Map.entry(W + "/passkey-policy", "WorkspacePasskeyPolicyDTO: three flags."),
            Map.entry(W + "/work/github/memberships", "Organizations and teams of people, as the reader sees them."),
            Map.entry(W + "/work/github/organizations", "Organizations that the reader sees."),
            Map.entry(W + "/work/github/organizations/{id}/members", "People in one organization, with their roles."),
            Map.entry(W + "/work/github/repositories", "Repositories that the reader can open."),
            Map.entry(
                    W + "/work/github/repositories/{id}/access",
                    "People who can open one repository, with their roles."),
            Map.entry(W + "/work/github/pull-requests", "Pull requests that the reader can open; no board is one."),
            Map.entry(
                    W + "/work/github/pull-requests/{itemId}",
                    "One pull request that the reader can open; no board is one."),
            Map.entry(W + "/work/github/issues", "Issues that the reader can open; no board is one."),
            Map.entry(W + "/work/github/issues/{itemId}", "One issue that the reader can open; no board is one."),
            Map.entry(W + "/work/github/insights", "Counts and times of pull requests and issues."),
            Map.entry(W + "/work/github/teams", "Teams that the reader sees."),
            Map.entry(W + "/work/github/teams/{id}/members", "People in one team, with their roles."),
            Map.entry(W + "/work/gitlab/groups", "Groups that the reader sees."),
            Map.entry(W + "/work/gitlab/groups/{id}/members", "People in one group, with their roles."),
            Map.entry(W + "/work/gitlab/memberships", "Groups of people, as the reader sees them."),
            Map.entry(W + "/work/gitlab/projects/{id}/members", "People in one project, with their roles."),
            Map.entry(W + "/work/gitlab/merge-requests", "Merge requests that the reader can open; no board is one."),
            Map.entry(
                    W + "/work/gitlab/merge-requests/{itemId}",
                    "One merge request that the reader can open; no board is one."),
            Map.entry(W + "/work/gitlab/issues", "Issues that the reader can open; no board is one."),
            Map.entry(W + "/work/gitlab/issues/{itemId}", "One issue that the reader can open; no board is one."),
            Map.entry(W + "/work/gitlab/insights", "Counts and times of merge requests and issues."),
            Map.entry(W + "/work/gitlab/projects", "Projects that the reader can open."),
            Map.entry(W + "/personal-test/echo", "A test controller (testconfig) that echoes the caller's roles."),
            Map.entry(W + "/setup", "WorkspaceSetupDTO: setup status and readiness by source."),
            Map.entry(W + "/scoped-test/echo", "A test controller (testconfig) that echoes the workspace scope."),
            Map.entry(W + "/support-resources", "SupportResourcesDTO: operator or workspace help text."),
            Map.entry(
                    W + "/practices/feedback/{feedbackId}/response",
                    "FeedbackResponseDTO: the person's own response to a piece of feedback, never its body."));

    /** The routes that show a board review: they, and the sender's own copies, hold its marker. */
    private static final String HOST_EVIDENCE =
            W + "/host/boards/{boardKey}/reviews/{reviewId}/checks/{checkId}/evidence/{index}";

    private static final Set<String> BOARD_ROUTES = Set.of(
            W + "/host/boards/{boardKey}/reviews", W + "/host/boards/{boardKey}/reviews/{reviewId}", HOST_EVIDENCE);

    /**
     * The page of a run of a person's own review, and the signal that the run changed. The signal carries no text, so
     * the answer itself is its control.
     */
    private static final Set<String> OWN_RUN_ROUTES =
            Set.of(W + "/my-reviews/{review}/runs/{run}/live", W + "/my-reviews/{review}/runs/{run}/page");

    private static final String STANDING_RUN = "(standing run)";

    private enum Reader {
        PLAIN,
        MEMBER,
        ADMIN,
        REMOVED
    }

    private record Route(String path, HandlerMethod handler) {
        /**
         * A route that only workspace, organization or instance administrators may call. The method's own rule decides
         * before its class's.
         */
        boolean staffOnly() {
            for (var element : List.<AnnotatedElement>of(handler.getMethod(), handler.getBeanType())) {
                if (AnnotatedElementUtils.hasAnnotation(element, RequireOrganizationAdmin.class)
                        || AnnotatedElementUtils.hasAnnotation(element, RequireAtLeastWorkspaceAdmin.class)
                        || AnnotatedElementUtils.hasAnnotation(element, RequireWorkspaceAdminMembership.class)
                        || AnnotatedElementUtils.hasAnnotation(element, RequireWorkspaceOwner.class)) return true;
                var rule = AnnotatedElementUtils.findMergedAnnotation(element, PreAuthorize.class);
                if (rule != null) return INSTANCE_ADMIN.equals(rule.value().strip());
            }
            return false;
        }

        /** A stream never ends its response, so the sweep reads only its first event. */
        boolean stream() {
            return SseEmitter.class.isAssignableFrom(handler.getMethod().getReturnType());
        }
    }

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Autowired
    private WebTestClient client;

    @Autowired
    private OpenWork openWork;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private CheckRepository checks;

    @Autowired
    private JsonMapper json;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private AccountExportRepository exports;

    @Autowired
    private ExportGenerationWorker exportWorker;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectProvider<McpTool> mcpTools;

    @Autowired
    private HostSessions hostSessions;

    @Autowired
    private Criteria criteria;

    @Autowired
    private ReviewAdmission admission;

    @Autowired
    private ItemIndexService items;

    /** Each reader's editor-host session, by account, opened at the first read of a host route. */
    private final Map<Long, String> hostTokens = new HashMap<>();

    /**
     * The source check cannot vouch for a fixture's sources, so it would withhold every text, and with it any leak. It
     * permits every check of the reader's workspace here, which leaves the audience rules as the only filter between a
     * reader and the markers. That makes the leak check stricter, not looser.
     */
    @MockitoBean
    private EvidenceAuthorization evidenceAuthorization;

    @Autowired
    private MonitoredPullRequestData monitoredPullRequests;

    @Autowired
    private RuntimeClient runtime;

    @Autowired
    private ProductItemQuery productItems;

    @Autowired
    private ReviewAdmissionData admissions;

    /** No tool answers here. With every item open, a route that misses another check shows its content. */
    @BeforeEach
    void letEveryToolOpenItsWork() {
        doReturn(true)
                .when(AopTestUtils.<OpenWork>getUltimateTargetObject(openWork))
                .opens(anyLong(), any(), anyLong());
    }

    /** Only a sandbox's write asks for its job's owner, and no sandbox runs here. */
    @BeforeEach
    void permitEveryResultOfTheWorkspace() {
        doAnswer(call -> {
                    long workspace = call.getArgument(0);
                    Collection<CheckFacts> rows = call.getArgument(1);
                    return rows.stream()
                            .filter(row -> row.workspaceId() == workspace)
                            .map(CheckFacts::id)
                            .collect(Collectors.toSet());
                })
                .when(evidenceAuthorization)
                .permitsAll(anyLong(), anyCollection(), any());
        doAnswer(call -> call.<ReviewCheck>getArgument(1).getWorkspaceId() == (long) call.getArgument(0))
                .when(evidenceAuthorization)
                .permits(anyLong(), any(), any());
        doAnswer(call -> {
                    long workspace = call.getArgument(0);
                    Collection<ReviewCheck> rows = call.getArgument(1);
                    return rows.stream()
                            .filter(row -> row.getWorkspaceId() == workspace)
                            .map(ReviewCheck::getId)
                            .collect(Collectors.toSet());
                })
                .when(evidenceAuthorization)
                .permitsForNewDelivery(anyLong(), anyCollection(), any());
        doAnswer(call -> call.<Supplier<?>>getArgument(1).get())
                .when(evidenceAuthorization)
                .asOneRead(anyLong(), any());
    }

    /** The settings tell people that no admin can open their notes in the app. */
    @Test
    void shouldGiveNotesOnlyToTheirPersonAndToNoAdmin() {
        Workspace course = data.scenario().workspace();
        long ws = Objects.requireNonNull(course.getId());
        long person = account(course);
        long workspaceAdmin = account(course, WorkspaceRole.ADMIN);
        long instanceAdminAsMember = instanceAdmin();
        memberships.createMembership(course, instanceAdminAsMember, WorkspaceRole.MEMBER);
        long elevated = instanceAdmin();
        assertThat(PostgreSQLTestContainer.ownerJdbc().update("""
                        INSERT INTO emergency_access(workspace_id, instance_admin_id, reason, started_at, expires_at)
                        VALUES (?, ?, 'Restore access', now(), now() + interval '1 hour')
                        """, ws, elevated))
                .isOne();
        sessions(
                ws,
                Map.of(
                        person, "The person's note",
                        workspaceAdmin, "The workspace admin's note",
                        instanceAdminAsMember, "The instance admin's note"));
        String notes = "/workspaces/" + course.getWorkspaceSlug() + "/notes";

        assertNotes(read(notes, appToken(person)), "The person's note");
        assertNotes(read(notes, appToken(workspaceAdmin)), "The workspace admin's note");
        assertNotes(read(notes, "mock-jwt-admin-" + instanceAdminAsMember), "The instance admin's note");

        String bearer = "mock-jwt-verified-admin-" + elevated;
        // Emergency access has an address of its own. Under the name of the workspace each route answers 404.
        String emergency = "/workspaces/~" + ws;
        assertThat(read(emergency + "/context-echo", bearer).status())
                .as("emergency access opens other routes of the workspace")
                .isEqualTo(200);
        assertThat(read(emergency + "/notes", bearer).status()).isEqualTo(404);
    }

    private void assertNotes(Response response, String only) {
        assertThat(response.status()).isEqualTo(200);
        assertThat(json.readTree(response.body())
                        .valueStream()
                        .map(note -> note.required("text").asString()))
                .containsExactly(only);
    }

    /** Every GET route is probed or listed, and every listed route still exists. */
    @Test
    void shouldProbeOrListEveryGetRoute() {
        var all = routes().stream().map(Route::path).collect(Collectors.toCollection(TreeSet::new));
        var unresolved = routes().stream()
                .filter(route -> !NOT_PROBED.containsKey(route.path()))
                .filter(route -> !resolvable(route, Map.of()))
                .map(Route::path)
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(unresolved)
                .as("GET routes with a variable or a required parameter that the sweep cannot fill: probe or list them")
                .isEmpty();
        assertThat(NOT_PROBED.keySet())
                .as("listed routes that no longer exist")
                .allSatisfy(path -> assertThat(all).contains(path));
        assertThat(all.size() - NOT_PROBED.size()).as("probed routes").isGreaterThan(100);
    }

    /**
     * Every MCP tool, including the review readers, requires a workspace administrator. A plain
     * member or a removed one never reaches a tool, so the HTTP sweep covers the readers who must not read a board.
     */
    @Test
    void shouldServeEveryMcpToolOnlyToWorkspaceStaff() {
        var tools = mcpTools.orderedStream().toList();
        assertThat(tools).as("MCP tools").isNotEmpty();
        for (McpTool tool : tools) {
            Class<?> type = AopUtils.getTargetClass(tool);
            var call = Objects.requireNonNull(ReflectionUtils.findMethod(type, "call", Map.class), type + ".call");
            assertThat(AnnotatedElementUtils.hasAnnotation(call, RequireAtLeastWorkspaceAdmin.class)
                            || AnnotatedElementUtils.hasAnnotation(call, RequireWorkspaceAdminMembership.class))
                    .as("%s answers only workspace staff", type.getSimpleName())
                    .isTrue();
        }
    }

    @Test
    void shouldServeABoardReviewsContentOnlyOnTheHostRoutesOfItsBoardToAKeyHolder() {
        var seeded = seed();
        Set<String> boardSeen = new TreeSet<>();
        Set<String> selectionSeen = new TreeSet<>();
        Set<String> twinSeen = new TreeSet<>();
        // Where the twin's person reads its checks, and where an administrator reads its feedback: the controls.
        Set<String> personalSeen = new TreeSet<>();
        Set<String> administratorTwinSeen = new TreeSet<>();
        List<String> personalLeaks = new ArrayList<>();
        // What each reader got on each route, to read a failing control without a rerun.
        Map<String, List<String>> answers = new LinkedHashMap<>();
        Set<String> ownSeen = new TreeSet<>();
        Set<String> signalSeen = new TreeSet<>();
        Set<String> submissionSeen = new TreeSet<>();
        Set<String> staffOnly = new TreeSet<>();
        Set<String> probedRoutes = new TreeSet<>();
        List<String> leaks = new ArrayList<>();
        // Host routes that answer a reader's app sign-in, which is no host session, with anything but 401.
        List<String> unsessioned = new ArrayList<>();
        int hostProbes = 0;
        Set<String> leakRoutes = new TreeSet<>();
        int probed = 0;
        for (Route route : routes()) {
            if (NOT_PROBED.containsKey(route.path())) continue;
            probedRoutes.add(route.path());
            if (route.staffOnly()) staffOnly.add(route.path());
            var names = VARIABLE.matcher(route.path())
                    .results()
                    .map(match -> match.group(1))
                    .toList();
            List<Probe> probes = new ArrayList<>();
            for (Reader reader : Reader.values()) probes.add(new Probe(reader.name(), reader, seeded.values(reader)));
            // By-id routes: the plain member also reads their own review's ids, the twin, as the route's control.
            if (names.stream().anyMatch(Seeded.TWIN_NAMES::contains)) {
                probes.add(new Probe("PLAIN(twin)", Reader.PLAIN, seeded.twinValues()));
                probes.add(new Probe("ADMIN(twin)", Reader.ADMIN, seeded.twinValues(Reader.ADMIN)));
            }
            if (requiredParameters(route).contains("work")) {
                for (Probe probe : List.copyOf(probes)) {
                    var mine = new LinkedHashMap<>(probe.values());
                    mine.put("work", "MINE");
                    probes.add(new Probe(probe.label() + "(mine)", probe.reader(), mine));
                }
            }
            // A run route: every reader also asks for the run of the plain member's standing, whose work that member
            // can read.
            if (names.contains("run"))
                for (Reader reader : Reader.values())
                    probes.add(new Probe(reader + STANDING_RUN, reader, seeded.standingRunValues(reader)));
            if (route.path().equals(OWN_EVIDENCE)) {
                var standing = seeded.values(Reader.PLAIN);
                standing.put("checkId", seeded.standingCheck().toString());
                probes.add(new Probe("PLAIN(standing)", Reader.PLAIN, standing));
            }
            // A feedback ID names one destination: a route that reads only practice-page feedback, such as the card,
            // takes the plain member's practice-page piece as its control.
            if (names.contains("feedbackId"))
                probes.add(new Probe("PLAIN(twin page)", Reader.PLAIN, seeded.twinPageValues()));
            // An export id: the refused readers also ask for the member's export, which holds the board's content.
            if (names.contains("id"))
                for (Reader reader : List.of(Reader.PLAIN, Reader.ADMIN, Reader.REMOVED))
                    probes.add(new Probe(reader + "(member's)", reader, seeded.memberExportValues(reader)));
            for (Probe probe : probes) {
                if (!resolvable(route, probe.values())) continue;
                String filled = fill(route, probe.values());
                long account = seeded.account(probe.reader());
                var response = route.stream() ? firstEvent(filled, appToken(account)) : get(filled, account);
                if (route.path().equals("/user/work")) assertOwnWorkTrace(probe.reader(), response);
                if (HOST_PATH.matcher(filled).matches()) {
                    hostProbes++;
                    var appOnly = read(filled, appToken(seeded.account(probe.reader())));
                    if (appOnly.status() != 401)
                        unsessioned.add(probe.label() + " " + route.path() + " " + appOnly.status());
                }
                String body = response.body();
                answers.computeIfAbsent(route.path(), path -> new ArrayList<>())
                        .add(probe.label() + " " + response.status() + " "
                                + body.substring(0, Math.min(200, body.length()))
                                        .replace('\n', ' '));
                probed++;
                String content = INSTANCE.matcher(body).replaceAll("");
                // A refusal may repeat the ID that the reader sent.
                if (probe.reader() == Reader.PLAIN
                        && requiredParameters(route).contains("work")
                        && (!names.contains("questionId")
                                || Objects.equals(
                                        probe.values().get("questionId"),
                                        seeded.twin().get("questionId")))) {
                    assertThat(content).as("work control on %s", filled).contains(TWIN);
                }
                // With no previous review, the comparison shows just the keys of the workflows.
                boolean comparison = route.path().equals(W + "/practices/reviews/{reviewId}/comparison");
                boolean board = content.contains(BOARD)
                        || (comparison
                                && content.contains("canary-" + seeded.shared().get("run")))
                        || (route.path().equals(HOST_EVIDENCE) && content.contains(SELECTION))
                        || (response.status() / 100 == 2
                                && seeded.boardIds().stream().anyMatch(content::contains));
                if (probe.reader() == Reader.ADMIN) {
                    if (content.contains(TWIN)) administratorTwinSeen.add(route.path());
                    if (content.contains(PERSONAL)
                            || (response.status() / 100 == 2
                                    && seeded.personalIds().stream().anyMatch(content::contains))) {
                        personalLeaks.add(probe.label() + " " + route.path());
                        leakRoutes.add(route.path());
                    }
                }
                // The export id of the member decides whose copy a probe reads, not only the reader.
                boolean ownCopy = probe.label().equals(probe.reader().name()) && OWN_COPIES.contains(route.path());
                if (board) {
                    if (probe.reader() == Reader.MEMBER
                            && (BOARD_ROUTES.contains(route.path()) || OWN_SESSION.contains(route.path()) || ownCopy))
                        boardSeen.add(route.path());
                    else {
                        leaks.add(probe.label() + " " + route.path());
                        leakRoutes.add(route.path());
                    }
                }
                if (route.path().equals(HOST_EVIDENCE)
                        && probe.reader() == Reader.MEMBER
                        && probe.label().equals("MEMBER")) {
                    assertThat(content).contains(SELECTION);
                }
                if (content.contains(SELECTION)) {
                    if (probe.reader() == Reader.MEMBER && CONTENT_ROUTES.contains(route.path())) {
                        selectionSeen.add(route.path());
                    } else if (probe.reader() != Reader.MEMBER || !(ownCopy || BOARD_ROUTES.contains(route.path()))) {
                        leaks.add(probe.label() + " " + route.path() + " (selection contents)");
                        leakRoutes.add(route.path());
                    }
                }
                if (content.contains(SUBMISSION)) {
                    if (probe.reader() == Reader.MEMBER && WORK_ROUTES.contains(route.path())) {
                        submissionSeen.add(route.path());
                    } else if (probe.reader() != Reader.MEMBER || !(ownCopy || BOARD_ROUTES.contains(route.path()))) {
                        leaks.add(probe.label() + " " + route.path() + " (submission title)");
                        leakRoutes.add(route.path());
                    }
                }
                // The former member's own export holds the version they sent; nothing else may.
                if (content.contains(OWN)) {
                    if (probe.reader() == Reader.REMOVED && ownCopy) ownSeen.add(route.path());
                    else {
                        leaks.add(probe.label() + " " + route.path() + " (OWN)");
                        leakRoutes.add(route.path());
                    }
                }
                if (OWN_RUN_ROUTES.contains(route.path()) && response.status() / 100 == 2) {
                    // The plain member's own reviews are the twin and the standing. Their bare probe asks for the
                    // board's.
                    if (probe.reader() != Reader.PLAIN || probe.label().equals(Reader.PLAIN.name())) {
                        leaks.add(probe.label() + " " + route.path() + " (the run of another person's review)");
                        leakRoutes.add(route.path());
                    } else if (route.stream() && content.equals("refresh")) signalSeen.add(route.path());
                }
                if (route.path().equals(W + "/reviews/readiness") && probe.reader() == Reader.PLAIN) {
                    assertThat(response.status()).isEqualTo(200);
                    var readiness = json.readTree(body);
                    assertThat(readiness.size()).isEqualTo(2);
                    assertThat(readiness.has("blocker")).isTrue();
                    assertThat(readiness.path("events").toString()).contains("\"change.opened\"");
                    signalSeen.add(route.path());
                }
                if (probe.label().equals("PLAIN(standing)")) {
                    var opened = json.readTree(body);
                    assertThat(opened.path("kind").asString()).isEqualTo("HEADER");
                    assertThat(opened.path("source").path("title").asString()).isEqualTo("Standing work");
                    twinSeen.add(route.path());
                }
                if (probe.reader() == Reader.PLAIN
                        && (content.contains(TWIN)
                                || (comparison
                                        && content.contains(
                                                "canary-" + seeded.twin().get("run"))))) twinSeen.add(route.path());
                if (probe.reader() == Reader.PLAIN && content.contains(PERSONAL)) personalSeen.add(route.path());
            }
        }
        // A route's control: the key holder gets the board's marker back, or the plain member their own review's.
        // A route with no control proves nothing about the refused readers, so it is listed instead of probed.
        var controlled = new TreeSet<String>(twinSeen);
        controlled.addAll(boardSeen);
        controlled.addAll(submissionSeen);
        controlled.addAll(signalSeen);
        var uncontrolled = new TreeSet<>(probedRoutes);
        uncontrolled.removeAll(controlled);
        uncontrolled.removeAll(NO_REVIEW_CONTENT.keySet());
        uncontrolled.removeAll(staffOnly);
        var mislisted = new TreeSet<>(NO_REVIEW_CONTENT.keySet());
        mislisted.retainAll(controlled);
        var unprobedListed = new TreeSet<>(NO_REVIEW_CONTENT.keySet());
        unprobedListed.removeAll(probedRoutes);

        int probes = probed;
        int hostRouteProbes = hostProbes;
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(leaks)
                    .as(
                            "routes that serve a board's content outside its host routes or to a refused reader%n%s",
                            answers(answers, leakRoutes))
                    .isEmpty();
            softly.assertThat(personalLeaks)
                    .as("routes that serve a person's check to an administrator%n%s", answers(answers, leakRoutes))
                    .isEmpty();
            softly.assertThat(personalSeen)
                    .as("routes that serve a person's check to that person")
                    .isNotEmpty();
            softly.assertThat(administratorTwinSeen)
                    .as("routes that serve the feedback on the work of a personal review to an administrator")
                    .isNotEmpty();
            softly.assertThat(uncontrolled)
                    .as(
                            "probed routes where no admitted reader gets a marker back: list them NO_REVIEW_CONTENT%n%s",
                            answers(answers, uncontrolled))
                    .isEmpty();
            softly.assertThat(mislisted)
                    .as("routes listed NO_REVIEW_CONTENT that return a marker: they serve review content")
                    .isEmpty();
            softly.assertThat(unprobedListed)
                    .as("routes listed NO_REVIEW_CONTENT that the sweep does not probe")
                    .isEmpty();

            softly.assertThat(probes).as("probes").isGreaterThan(100);
            softly.assertThat(hostRouteProbes).as("probes of host routes").isPositive();
            softly.assertThat(unsessioned)
                    .as("host routes that answer a reader without a host session with anything but 401")
                    .isEmpty();
            softly.assertThat(ownSeen)
                    .as("only the former member's own export holds the version they sent")
                    .contains(OWN_EXPORT)
                    .isSubsetOf(OWN_COPIES);
            softly.assertThat(selectionSeen).containsExactlyInAnyOrderElementsOf(CONTENT_ROUTES);
            softly.assertThat(submissionSeen).containsExactlyInAnyOrderElementsOf(WORK_ROUTES);
            softly.assertThat(boardSeen)
                    .as("routes that serve the board's content to a key holder%n%s", answers(answers, BOARD_ROUTES))
                    .containsAll(BOARD_ROUTES)
                    .contains(OWN_EXPORT);
            softly.assertThat(boardSeen)
                    .as("reads that serve the sender the words of their own session%n%s", answers(answers, OWN_SESSION))
                    .containsAll(OWN_SESSION);
            softly.assertThat(twinSeen)
                    .as("reads that serve the plain member the words of their own session")
                    .containsAll(OWN_SESSION);
        });
    }

    private void assertOwnWorkTrace(Reader reader, Response response) {
        assertThat(response.status()).as("work lookup for %s", reader).isEqualTo(200);
        if (reader == Reader.REMOVED) {
            assertThat(response.body()).as("work lookup for %s", reader).doesNotContain(TWIN);
            return;
        }
        var matches = json.readTree(response.body()).path("workspaces");
        assertThat(matches.size()).as("workspaces for %s", reader).isOne();
        var match = matches.path(0);
        assertThat(match.get("traceUnavailable").asBoolean())
                .as("trace read for %s", reader)
                .isFalse();
        if (reader == Reader.PLAIN) {
            assertThat(match.path("trace").path("checks").toString()).contains(TWIN);
        } else {
            assertThat(match.has("trace"))
                    .as("another person's trace for %s", reader)
                    .isFalse();
            assertThat(response.body()).as("work lookup for %s", reader).doesNotContain(TWIN);
        }
    }

    // --- Routes -------------------------------------------------------------------------------------------------

    /** Every GET route of the API, by its path below the API prefix. */
    private List<Route> routes() {
        Map<String, Route> routes = new LinkedHashMap<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            var methods = info.getMethodsCondition().getMethods();
            if (!methods.isEmpty() && !methods.contains(RequestMethod.GET)) return;
            for (String pattern : info.getPatternValues()) {
                if (!pattern.startsWith(ApiPath.PREFIX + "/")) continue;
                routes.putIfAbsent(
                        pattern.substring(ApiPath.PREFIX.length()),
                        new Route(pattern.substring(ApiPath.PREFIX.length()), handler));
            }
        });
        return List.copyOf(routes.values());
    }

    /** Whether {@code values} fill every path variable and every required parameter of the route. */
    private static boolean resolvable(Route route, Map<String, String> values) {
        // With no values, a route is resolvable when the seed fills every name with a value of the right type.
        var known = values.isEmpty() ? Seeded.SAMPLE : values;
        return VARIABLE.matcher(route.path()).results().allMatch(match -> value(route, match.group(1), known) != null)
                && known.keySet().containsAll(requiredParameters(route));
    }

    /**
     * The value for a path variable: the one seeded under its name and the type its handler binds, else the one under
     * its name alone when it converts to that type. An id of another type is not a value for it: the route is then
     * listed or seeded, never probed with a placeholder that the server refuses before any guard runs.
     */
    private static @Nullable String value(Route route, String name, Map<String, String> values) {
        Class<?> type = variableType(route, name);
        String typed = values.get(name + ":" + type.getSimpleName());
        if (typed != null) return typed;
        String plain = values.get(name);
        return plain != null && converts(plain, type) ? plain : null;
    }

    private static Class<?> variableType(Route route, String name) {
        for (var parameter : route.handler().getMethodParameters()) {
            var variable = parameter.getParameterAnnotation(PathVariable.class);
            if (variable == null) continue;
            String bound = !variable.name().isEmpty() ? variable.name() : variable.value();
            if (bound.isEmpty()) bound = Objects.requireNonNullElse(parameter.getParameterName(), "");
            if (bound.equals(name)) return parameter.getParameterType();
        }
        return String.class;
    }

    private static boolean converts(String value, Class<?> type) {
        try {
            if (type == UUID.class) UUID.fromString(value);
            else if (type == Long.class || type == long.class) Long.parseLong(value);
            else if (type == Integer.class || type == int.class) Integer.parseInt(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static List<String> requiredParameters(Route route) {
        List<String> names = new ArrayList<>();
        for (var parameter : route.handler().getMethodParameters()) {
            var param = parameter.getParameterAnnotation(RequestParam.class);
            // Spring also reads a parameter whose type is nullable as optional.
            if (param == null
                    || parameter.isOptional()
                    || !param.required()
                    || !ValueConstants.DEFAULT_NONE.equals(param.defaultValue())) continue;
            String name = param.name().isEmpty() ? param.value() : param.name();
            // A map without a name takes every parameter of the request. With a name it is one required parameter.
            if (name.isEmpty() && Map.class.isAssignableFrom(parameter.getParameterType())) continue;
            if (name.isEmpty()) name = Objects.requireNonNullElse(parameter.getParameterName(), "");
            names.add(name);
        }
        return names;
    }

    private static String fill(Route route, Map<String, String> values) {
        String path = VARIABLE.matcher(route.path())
                .replaceAll(match -> Objects.requireNonNull(value(route, match.group(1), values), match.group(1)));
        var question = QUESTIONS.get(route.path());
        if (question != null) return path + "?" + question;
        var required = requiredParameters(route);
        if (required.isEmpty()) return path;
        return path + "?"
                + required.stream()
                        .map(name -> name + "=" + Objects.requireNonNull(values.get(name), name))
                        .collect(Collectors.joining("&"));
    }

    private record Response(int status, String body) {}

    /** One reader's read of every route, with the ids that fill it. */
    private record Probe(String label, Reader reader, Map<String, String> values) {}

    /** The reader's read: with their own host session on a host route, else with their app sign-in. */
    private Response get(String path, long account) {
        return read(path, HOST_PATH.matcher(path).matches() ? hostToken(account) : appToken(account));
    }

    private static String appToken(long account) {
        return "mock-jwt-member-" + account;
    }

    private Response read(String path, String bearer) {
        var check = client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(bearer))
                .exchange()
                .expectBody(String.class)
                .returnResult();
        return new Response(
                check.getStatus().value(),
                Optional.ofNullable(check.getResponseBody()).orElse(""));
    }

    /** The data of a stream's first event, or the whole body of a refusal. The read of the first event ends the stream. */
    private Response firstEvent(String path, String bearer) {
        var check = client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(bearer))
                .exchange()
                .returnResult(String.class);
        var body = check.getResponseBody();
        var wait = Duration.ofSeconds(30);
        boolean stream = MediaType.TEXT_EVENT_STREAM.isCompatibleWith(
                check.getResponseHeaders().getContentType());
        var text = stream
                ? Optional.ofNullable(body.blockFirst(wait))
                : body.collectList().blockOptional(wait).map(lines -> String.join("", lines));
        return new Response(check.getStatus().value(), text.orElse(""));
    }

    private String hostToken(long account) {
        return hostTokens.computeIfAbsent(
                account,
                reader -> hostSessions
                        .open(reader, InstalledClientKind.FIGMA_PLUGIN, "Figma", null)
                        .orElseThrow()
                        .accessToken());
    }

    /** Each reader's status and the start of the body on {@code routes}, for an assertion's message. */
    private static String answers(Map<String, List<String>> answers, Set<String> routes) {
        return routes.stream()
                .map(route -> route + "\n    " + String.join("\n    ", answers.getOrDefault(route, List.of())))
                .collect(Collectors.joining("\n"));
    }

    // --- Seed ---------------------------------------------------------------------------------------------------

    /** The ids that fill a route for each reader, and the reader's account. */
    private record Seeded(
            Map<Reader, Long> accounts,
            Map<String, String> shared,
            Map<Reader, String> exports,
            Map<Reader, String> deliveries,
            Map<Reader, String> trials,
            Map<String, String> twin,
            Map<String, String> twinPage,
            UUID standingCheck,
            Map<String, String> standingRun,
            Set<String> boardIds,
            String boardKey) {
        /** The ids that the plain member's own review, the twin, fills instead. */
        static final Set<String> TWIN_NAMES = Set.of(
                "questionId", "reviewId", "review", "run", "checkId", "problemId", "feedbackId", "itemId", "callId");

        /** A value of the seeded type for every name the seed fills, for the inventory, which seeds nothing. */
        static final Map<String, String> SAMPLE = sample();

        private static Map<String, String> sample() {
            String uuid = UUID.randomUUID().toString();
            var sample = new LinkedHashMap<String, String>();
            for (String name : List.of("workspaceSlug", "slug", "practiceSlug")) sample.put(name, "s");
            for (String name : List.of(
                    "reviewId",
                    "checkId",
                    "problemId",
                    "feedbackId",
                    "callId",
                    "boardKey",
                    "testId",
                    "pairingId",
                    "versionId",
                    "comparisonId",
                    "entryId",
                    "caseId",
                    "version",
                    "practiceVersion")) sample.put(name, uuid);
            sample.put("workflow", "s");
            sample.put("query", "words");
            sample.put("itemId", "1");
            sample.put("questionId", "1");
            sample.put("work", "EVERYONE");
            sample.put("review", uuid);
            sample.put("run", uuid);
            sample.put("path", "a".repeat(64));
            sample.put("accountId", "1");
            sample.put("workspaceId", "1");
            sample.put("organizationId", "1");
            sample.put("personKey", "member.1");
            sample.put("person", "member.1");
            sample.put("from", uuid);
            sample.put("to", UUID.randomUUID().toString());
            sample.put("connectionId", "1");
            sample.put("piece", "HEADER");
            sample.put("index", "0");
            sample.put("url", "https://github.com/owner/standing/pull/1");
            sample.put("id", "1");
            sample.put("id:UUID", uuid);
            sample.put("kind", "REVIEW");
            sample.put("source", uuid);
            return Map.copyOf(sample);
        }

        long account(Reader reader) {
            return Objects.requireNonNull(accounts.get(reader));
        }

        Map<String, String> values(Reader reader) {
            var values = new LinkedHashMap<>(shared);
            values.put("id", Objects.requireNonNull(exports.get(reader)));
            values.put("id:UUID", Objects.requireNonNull(deliveries.get(reader)));
            values.put("testId", Objects.requireNonNull(trials.get(reader)));
            // The key is on the board: who did not open it does not have it.
            values.put(
                    "boardKey",
                    reader == Reader.MEMBER || reader == Reader.REMOVED
                            ? boardKey
                            : UUID.randomUUID().toString());
            return values;
        }

        Map<String, String> twinValues() {
            return twinValues(Reader.PLAIN);
        }

        /** The reader's own values, with the twin's ids. */
        Map<String, String> twinValues(Reader reader) {
            var values = values(reader);
            values.putAll(twin);
            return values;
        }

        /** The reader's own values, with the plain member's standing and its run. */
        Map<String, String> standingRunValues(Reader reader) {
            var values = values(reader);
            values.putAll(standingRun);
            return values;
        }

        /** The ids of the twin's check and its problem. */
        List<String> personalIds() {
            return Stream.of("checkId", "problemId")
                    .map(name -> Objects.requireNonNull(twin.get(name)))
                    .toList();
        }

        /** The twin's ids, with the plain member's practice-page feedback for the on-work one. */
        Map<String, String> twinPageValues() {
            var values = twinValues();
            values.putAll(twinPage);
            return values;
        }

        Map<String, String> memberExportValues(Reader reader) {
            var values = values(reader);
            values.put("id", Objects.requireNonNull(exports.get(Reader.MEMBER)));
            values.put("id:UUID", Objects.requireNonNull(deliveries.get(Reader.MEMBER)));
            return values;
        }
    }

    private Seeded seed() {
        var scenario = data.scenario();
        Workspace course = scenario.workspace();
        long ws = Objects.requireNonNull(course.getId());
        published.use(
                ws,
                PublishedCriteria.InUse.builder()
                        .workflow("opening-a-change")
                        .item("pull_request")
                        .role("author")
                        .events(List.of("opened"))
                        .build());
        boards.takesBoardReviews(course, true);
        long admin = account(course, WorkspaceRole.ADMIN);
        long plain = account(course);
        long member = account(course);
        long removed = account(course);
        // A board counts as a tool of its sender only after their choice of AI, which a board review needs.
        jdbc.update("UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?", member);

        Instant at = Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MICROS);
        var review = boards.review(
                new ReviewIntegrationData.Scenario(course, scenario.account(), scenario.practice(), scenario.item()),
                member,
                BOARD,
                at,
                SUBMISSION,
                """
                {"normalizer":"figma-selection/1","elements":[
                  {"id":"1:1","kind":"section","parent":null,"name":"%s"},
                  {"id":"%s","kind":"sticky","parent":"1:1","text":"%s"}],"limitations":[]}
                """.formatted(SELECTION, BoardStorageData.ELEMENT, SELECTION));
        // The former member sent an earlier version of the same board.
        boards.version(course, review.boardId(), removed, OWN);
        UUID boardFeedback = new BoardReviewRows(JdbcClient.create(jdbc))
                .boardFeedback(
                        ws,
                        review.boardId(),
                        review.reviewId(),
                        BOARD,
                        BoardAnswerRows.findingVersionOf(review.reviewId()));

        // The twin: a person's review of other work, addressed to the plain member.
        var other = data.onOtherWork(scenario);
        var twin = data.check(
                new ReviewIntegrationData.Scenario(
                        course, accounts.findById(plain).orElseThrow(), scenario.practice(), other.item()),
                CheckOutcome.NOT_MET,
                at);
        UUID twinCheck = Objects.requireNonNull(twin.getId());
        UUID twinReview = Objects.requireNonNull(twin.getReviewId());
        mark(twinCheck, PERSONAL);
        // The comment on the work about the problem of the twin. Its Finding names it on each route.
        UUID twinFeedback = data.commentAt(twin, at);
        var twinRun = runOf(twinCheck, plain, TWIN);
        var boardRun = runOf(review.checkId(), member, BOARD);
        Map<String, String> twinIds = Map.of(
                "questionId", Long.toString(twinRun.question()),
                "reviewId", twinReview.toString(),
                "review", twinReview.toString(),
                "run", twinRun.id().toString(),
                "checkId", twinCheck.toString(),
                "problemId",
                        Objects.requireNonNull(jdbc.queryForObject(
                                        "SELECT problem_id FROM finding WHERE check_id = ? ORDER BY position LIMIT 1",
                                        UUID.class,
                                        twinCheck))
                                .toString(),
                "feedbackId", twinFeedback.toString(),
                "callId", RunCallFixtures.answered(ws, twinReview, PERSONAL).toString(),
                "itemId", Long.toString(Objects.requireNonNull(other.item().getId())));

        // A person-data read needs the reader's identity: without one, the practice page answers nothing to anyone.
        for (long reader : List.of(member, removed)) identity(reader);
        var standing = OrganizationJobs.workspace(ws).call(() -> standing(course, plain, scenario));
        sessions(ws, Map.of(member, BOARD, plain, TWIN));
        memberships.leave(ws, removed);

        Map<Reader, Long> readers = new EnumMap<>(Map.of(
                Reader.PLAIN, plain,
                Reader.MEMBER, member,
                Reader.ADMIN, admin,
                Reader.REMOVED, removed));
        Map<Reader, String> trials = new EnumMap<>(Reader.class);
        // No trial reads a board, so every reader asks for one that does not exist.
        for (Reader reader : Reader.values())
            trials.put(reader, UUID.randomUUID().toString());
        Map<Reader, String> readyExports = new EnumMap<>(Reader.class);
        readers.forEach((reader, account) -> readyExports.put(reader, Long.toString(readyExport(account))));
        Map<Reader, String> deliveries = new EnumMap<>(Reader.class);
        long operator = Objects.requireNonNull(accounts.save(AccountFixtures.organizationAdmin("Delivering admin"))
                .getId());
        readers.forEach((reader, account) ->
                deliveries.put(reader, delivery(operator, account).toString()));
        // A pending pairing request, so every reader probes the request read with an id that exists.
        UUID pairing = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO host_pairing(id, code_hash, code_choices, code_challenge, client_kind, device_label, status, created_at,"
                        + " expires_at) VALUES (?, ?, 'BCDFGHJK,LMNPQRST,VWXZBCDF', 'challenge', 'FIGMA_PLUGIN', 'Figma', 'PENDING',"
                        + " now(), now() + interval '5 minutes')",
                pairing,
                (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""));
        Map<String, String> shared = new LinkedHashMap<>();
        shared.put("pairingId", pairing.toString());
        shared.put("workspaceSlug", course.getWorkspaceSlug());
        shared.put("accountId", Long.toString(member));
        shared.put("workspaceId", Long.toString(ws));
        shared.put("organizationId", Long.toString(course.getOrganizationId()));
        shared.put("personKey", "member." + member);
        shared.put("person", "member." + member);
        shared.put("slug", course.getWorkspaceSlug());
        shared.put("reviewId", review.reviewId().toString());
        shared.put("review", review.reviewId().toString());
        shared.put("path", "a".repeat(64));
        shared.put("run", boardRun.id().toString());
        shared.put("questionId", Long.toString(boardRun.question()));
        shared.put("work", "EVERYONE");
        shared.put("checkId", review.checkId().toString());
        shared.put("problemId", review.problemId().toString());
        shared.put("feedbackId", boardFeedback.toString());
        shared.put("itemId", Long.toString(review.itemId()));
        shared.put(
                "callId", RunCallFixtures.answered(ws, review.reviewId(), BOARD).toString());
        shared.put("comparisonId", UUID.randomUUID().toString());
        shared.put("entryId", UUID.randomUUID().toString());
        shared.put("query", "words");
        shared.put("caseId", UUID.randomUUID().toString());
        shared.put("version", review.versionId().toString());
        shared.put("practiceVersion", review.versionId().toString());
        shared.put("workflow", scenario.practice().key());
        shared.put("from", UUID.randomUUID().toString());
        shared.put("to", UUID.randomUUID().toString());
        shared.put("url", standing.url());
        shared.put("connectionId", Long.toString(standing.connectionId()));
        shared.put("piece", "HEADER");
        shared.put("index", "0");
        shared.put("versionId", review.versionId().toString());
        shared.put("practiceSlug", scenario.practice().key());
        shared.put("kind", "REVIEW");
        shared.put("source", review.sourceKey().toString());
        // The check and problem ids carry no text, and still no reader of a shared page gets them.
        return new Seeded(
                readers,
                shared,
                readyExports,
                deliveries,
                trials,
                twinIds,
                Map.of("feedbackId", twinFeedback.toString()),
                standing.checkId(),
                standing.run(),
                Set.of(review.checkId().toString(), review.problemId().toString()),
                review.sourceKey().toString());
    }

    /**
     * An ended run of the review of {@code check}, which closed its one target with that check for {@code person}. It
     * pins a published workflow with {@code marker} as its name: the run page shows the workflow of its run.
     */
    private AnsweredRun runOf(UUID check, long person, String marker) {
        var basis = checks.findById(check).orElseThrow();
        long workspace = basis.getWorkspaceId();
        UUID run = UUID.randomUUID();
        String workflow = "canary-" + run;
        String digest = CanonicalDigest.sha256Hex(workflow);
        // The files of a shipped workflow: a reader of every package of the workspace finds a complete one.
        var files = new LinkedHashMap<String, String>();
        var shipped = ShippedWorkflows.ASKING.values().iterator().next();
        shipped.required("files")
                .properties()
                .forEach(file -> files.put(file.getKey(), file.getValue().asString()));
        files.put("criteria.json", """
            {"name":"Clarity","reads":[{"partType":"comment","required":true}],"criteria":[
              {"key":"clarity","question":"Is %s clear?","expectation":"Say what to change.",
               "instructions":"Judge the comment.","subject":"comment","responsible":{"scope":"SUBJECT","role":"author"},
               "form":"RUBRIC","options":[
                 {"key":"unclear","label":"Unclear","description":"It is not clear.","interpretation":"NOT_MET"},
                 {"key":"clear","label":"Clear","description":"It is clear.","interpretation":"MET"}]}]}
            """.formatted(marker));
        return Objects.requireNonNull(transactions.execute(status -> {
            ownerScope.ofWorkspaceJob(workspace);
            long version = Objects.requireNonNull(jdbc.queryForObject(
                    """
                    INSERT INTO workflow_version(workspace_id,workflow_key,version,digest,files,runtime_package,created_at)
                    VALUES (?,?,1,?,?::jsonb,jsonb_build_object('source',?::text,
                        'graph',jsonb_build_object('name',?::text,'sequence','[]'::jsonb)),now())
                    RETURNING id
                    """, Long.class, workspace, workflow, digest, json.writeValueAsString(files), workflow, marker));
            jdbc.update("""
                    INSERT INTO review_assignment(workspace_id,review_id,run_id,workflow_version,dependencies,
                        queued_at,ended_at,last_position)
                    VALUES (?,?,?,jsonb_build_object('id',?::text,'workflow',?::text,'digest',?::text),'[]',now(),now(),0)
                    """, workspace, basis.getReviewId(), run, Long.toString(version), workflow, digest);
            jdbc.update("""
                    INSERT INTO review_target(id,workspace_id,review_id,run_id,practice_version_id,practice_id,
                        item_id,person_account_id,role,closed_at,check_id)
                    SELECT gen_random_uuid(),c.workspace_id,c.review_id,?,p.practice_version_id,p.practice_id,c.item_id,?,'AUTHOR',now(),c.id
                    FROM review_check c JOIN review_practice p ON p.workspace_id=c.workspace_id AND p.review_id=c.review_id WHERE c.workspace_id=? AND c.id=?
                    """, run, person, workspace, check);
            criteria.publish(workspace, workflow, version);
            var question = criteria.of(workspace, version).orElseThrow().all().getFirst();
            items.lock(workspace, basis.getItemId());
            var by = new CriterionChecks.By(
                    workspace,
                    basis.getReviewId(),
                    run,
                    workflow,
                    version,
                    basis.getItemId(),
                    Objects.requireNonNull(basis.getRevision()),
                    basis.getRecordedAt(),
                    Set.of());
            answer(by, question, person, marker);
            return new AnsweredRun(run, question.id());
        }));
    }

    private record AnsweredRun(UUID id, long question) {}

    /** A check and its finding for both scopes of the question lists, on the same review as the run page. */
    private void answer(CriterionChecks.By by, Criteria.Criterion question, long person, String marker) {
        var place = new Place("comment", "1");
        String digest = CanonicalDigest.sha256Hex(marker);
        var proof = new Proof(
                "LOCATION",
                false,
                by.item(),
                null,
                by.version(),
                "comment",
                "1",
                null,
                1,
                1,
                marker,
                null,
                null,
                digest,
                null,
                null,
                null,
                List.of());
        var coverage = new RunAnswers.Coverage(question.id(), question.versionId(), true, List.of(place), List.of());
        var output = new RunAnswers.Output(
                "MODEL", "judge", null, "call", "ANSWERED", "unclear", null, null, 0.9, 0.8, List.of(0.8, 0.2));
        var answer = new RunAnswers.Answer(
                UUID.randomUUID(),
                question.id(),
                question.versionId(),
                "RUBRIC",
                place,
                null,
                "ANSWERED",
                null,
                "unclear",
                null,
                null,
                marker,
                by.orderedAt(),
                List.of(),
                List.of(output),
                List.of(proof),
                List.of(1));
        var finding = new RunAnswers.Claim(
                1,
                null,
                "NEGATIVE",
                "ACTIVE",
                marker,
                "MINOR",
                marker,
                List.of(),
                List.of(),
                List.of(proof.asSubject()));
        admission.admit(
                by,
                new RunAnswers(
                        List.of(coverage),
                        List.of(answer),
                        List.of(finding),
                        Map.of(new Spot(by.item(), "comment", "1"), digest)),
                by.orderedAt());
        jdbc.update(
                "INSERT INTO reviews.check_person(workspace_id,check_id,account_id) VALUES (?,?,?)",
                by.workspace(),
                answer.id(),
                person);
    }

    /** Puts {@code marker} in every text column of the check, its quotes and what it says about its problem. */
    private void mark(UUID check, String marker) {
        replica("UPDATE review_check SET summary = ?, explanation = ? WHERE id = ?", marker, marker, check);
        replica(
                "UPDATE finding SET statement = ?, explanation = ?, next_step = ? WHERE check_id = ?",
                marker,
                marker,
                marker,
                check);
        replica(
                "UPDATE evidence SET quote = ?, digest = encode(sha256(convert_to(?, 'UTF8')), 'hex') WHERE check_id = ?",
                marker,
                marker,
                check);
    }

    /** An update that the table's guard trigger refuses: written as a fixture, with the triggers off for it alone. */
    private void replica(String sql, Object... args) {
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update(sql, args);
        });
    }

    private long account(Workspace workspace) {
        return account(workspace, WorkspaceRole.MEMBER);
    }

    private long account(Workspace workspace, WorkspaceRole role) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(workspace, id, role);
        return id;
    }

    /**
     * The plain member's standing: their review of a monitored pull request, whose sources a standing checks before it
     * quotes a check. It also links their identity, which the practice page needs. The work lookup uses the
     * same pull request's provider URL.
     */
    private Standing standing(Workspace course, long plain, ReviewIntegrationData.Scenario base) {
        long ws = Objects.requireNonNull(course.getId());
        var work = monitoredPullRequests.of(new ReviewIntegrationData.Scenario(
                course, accounts.findById(plain).orElseThrow(), base.practice(), base.item()));
        long connectionId = Objects.requireNonNull(work.item().getActingConnectionId());
        jdbc.update(
                "UPDATE github.connected_repository SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                        + WorkspaceTestFixtures.WITH_CURRENT_ACCESS + " WHERE workspace_id=? AND connection_id=?",
                ws,
                connectionId);
        var snapshot = productItems.pin(
                productItems.require(ws, Objects.requireNonNull(work.item().getId())), null);
        // A standing quotes only an admitted check, so it goes through admission as the check of a run does.
        var pending = admissions.pending(
                work, Instant.now(), plain, snapshot.version().value());
        admissions.running(pending);
        UUID review = pending.review().getId();
        UUID id = admissions
                .admit(pending, admissions.candidate(pending, CheckOutcome.NOT_MET))
                .getFirst();
        mark(id, PERSONAL);
        data.commentAt(checks.findById(id).orElseThrow(), Instant.now());
        var run = Map.of(
                "review", review.toString(), "run", runOf(id, plain, TWIN).id().toString());
        return new Standing(Objects.requireNonNull(snapshot.label().url()), id, connectionId, run);
    }

    private record Standing(String url, UUID checkId, long connectionId, Map<String, String> run) {}

    private void identity(long account) {
        int rows = jdbc.update(
                "INSERT INTO identity(account_id, server_id, provider_user_key, linked_via)"
                        + " SELECT ?, id, ?, 'MANUAL' FROM integration_server WHERE type = 'GITHUB' ORDER BY id LIMIT 1",
                account,
                // A provider identity's key is the provider's numeric user id.
                Long.toString(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)));
        assertThat(rows).as("the identity of account %d", account).isOne();
    }

    /**
     * The runtime answers a read from the session that the request names as its owner. The session of each account in
     * {@code words} holds that text wherever the runtime can return text, and every other session holds other words.
     */
    private void sessions(long ws, Map<Long, String> words) {
        doAnswer(call -> {
                    String owner = call.getArgument(2);
                    JsonNode body = call.getArgument(5);
                    assertThat("session:" + body.at("/owner/address").asString())
                            .isEqualTo(owner);
                    String text = words.entrySet().stream()
                            .filter(own -> owner.equals("session:personal:" + ws + "/" + own.getKey()))
                            .map(Map.Entry::getValue)
                            .findFirst()
                            .orElse("Other words");
                    var query = body.required("query");
                    String answer = switch (query.path("section")
                            .asString(query.path("op").asString())) {
                        case "snapshot" -> """
                                    {"position":1,"scopeEpoch":1,"latestSeq":1,"threads":[],"activeTurns":[%s]}
                                    """.formatted(TURN);
                        case "changes" -> "{\"position\":1}";
                        case "page" -> """
                                    {"position":1,"scopeEpoch":1,"content":[%s]}
                                    """.formatted(ENTRY);
                        case "thread" -> """
                                    {"position":1,"scopeEpoch":1,"parent":%s,"replies":{"content":[]}}
                                    """.formatted(ENTRY);
                        case "conversations" -> """
                                    [{"id":"WORDS","state":"open"}]
                                    """;
                        case "search" -> """
                                    {"omitted":[],"matches":[{"conversation":"WORDS","at":"2026-01-01T00:00:00Z",
                                     "entryId":"26ca21eb-34b3-4668-9816-edc4de0b0dde"}]}
                                    """;
                        case "activity" -> """
                                    [{"position":1,"at":"2026-01-01T00:00:00Z","source":"person",
                                      "conversation":"main","kind":"reply","reason":"WORDS"}]
                                    """;
                        case "notes" -> """
                                    [{"id":"note","revision":1,"text":"WORDS","by":"session"}]
                                    """;
                        default -> throw new AssertionError("No answer for " + query);
                    };
                    return json.createObjectNode()
                            .put("ok", true)
                            .set(
                                    "value",
                                    json.createObjectNode()
                                            .set(
                                                    "page",
                                                    json.createObjectNode()
                                                            .set(
                                                                    "value",
                                                                    json.readTree(answer.replace("WORDS", text)))));
                })
                .when(runtime)
                .post(eq("inspect"), anyLong(), anyString(), anyString(), anyString(), any());
    }

    private static final String TURN = """
            {"id":"19b87ac0-b202-4091-8123-a777fc5eb0ed","conversationId":"d5404395-f9e2-40fa-be68-2d318e14ce53",
             "createdAt":"2026-01-01T00:00:00Z","requestId":"request","attempt":1,"maxAttempts":1,"scopeEpoch":1,
             "position":1,"status":"RUNNING","phase":"WORKING","surface":"APP",
             "partial":{"activity":"WRITING","text":"WORDS","stage":"Writing"}}
            """;

    private static final String ENTRY = """
            {"id":"26ca21eb-34b3-4668-9816-edc4de0b0dde","conversationId":"d5404395-f9e2-40fa-be68-2d318e14ce53",
             "scopeEpoch":1,"position":1,"room":"main","nativeId":"n","seq":1,"kind":"ANSWER","surface":"APP",
             "text":"WORDS","createdAt":"2026-01-01T00:00:00Z","deleted":false,"links":[]}
            """;

    private long instanceAdmin() {
        var admin = new Account("Instance admin");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        return Objects.requireNonNull(accounts.save(admin).getId());
    }

    /** The account's records, previewed and delivered by an organization admin, so each reader probes their own. */
    private UUID delivery(long admin, long account) {
        var preview = Objects.requireNonNull(client.post()
                .uri("/admin/person-data/preview")
                .headers(headers -> headers.setBearerAuth("mock-jwt-organization-admin-" + admin))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("accountId", account, "identities", List.of()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        UUID request = UUID.fromString(preview.path("id").asString());
        client.post()
                .uri("/admin/person-data/{id}/delivery", request)
                .headers(headers -> headers.setBearerAuth("mock-jwt-organization-admin-" + admin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        return request;
    }

    /** A ready data export of the account, so each reader probes the download of their own. */
    private long readyExport(long account) {
        long exportId = Objects.requireNonNull(transactions.execute(status -> {
            ownerScope.ofJob(account);
            return exports.save(new AccountExport(account)).getId();
        }));
        exportWorker.generate(exportId, account);
        return exportId;
    }
}
