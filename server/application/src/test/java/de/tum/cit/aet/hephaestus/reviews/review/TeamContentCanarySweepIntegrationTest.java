package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HostSessions;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAttemptGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepStatus;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceOwner;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.lang.reflect.AnnotatedElement;
import java.sql.Timestamp;
import java.time.Instant;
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
import java.util.TreeMap;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The canary sweep of ADR 0167 decision 3 (R3-1c-b2): only a reader whom the content audience guard admits reads a team
 * review's content, on any route. One team review carries a marker in every text column it owns, and a person's review,
 * its twin, carries another. Every GET route of the API is probed as five readers, or listed with the reason it is not.
 *
 * <ul>
 *   <li>Workspace members and administrators outside the team cannot read its marker.
 *   <li>Current team members, including an administrator, can read its marker on the routes that serve team content.
 *   <li>The twin's marker shows that a route serves review content at all.
 *   <li>No administrator reads the twin's observations or problems, by text or by ID (ADR 0125, item 5 of the 6 December
 *       amendment). They still read the feedback on the work that rests on them.
 *   <li>What the team's review addressed to the removed member, and the version they wrote, carry a third marker. Their
 *       own export holds it (ADR 0167 decision 3's one exception), and no route serves them the team's marker.
 * </ul>
 *
 * A new GET route is either probed or listed here: the inventory test fails on one that is neither. A probed route
 * needs a control (an admitted reader gets a marker back), or a reason in {@code NO_REVIEW_CONTENT}, unless only
 * administrators may call it.
 */
@Tag("integration")
class TeamContentCanarySweepIntegrationTest extends BaseIntegrationTest {
    /** Lower-case, because the path of a step carries it. */
    private static final String TEAM = "teamcanary7q2x";

    private static final String TWIN = "TWINCANARY4K9W";
    /** What the twin's observations and problems say. It holds {@link #TWIN}; the feedback's own words hold only that. */
    private static final String PERSONAL = TWIN + "OBSERVATION";
    /** What the team's review addressed to the removed member, or what they wrote: theirs to export (ADR 0167). */
    private static final String OWN = "OWNCANARY8R3V";

    /** Every text of a board that a member captured for a private review, and of that review. */
    private static final String PRIVATE = "PRIVATECANARY5M1D";

    /** What an administrator typed as the note on a saved case: their own words, not the team's. */
    private static final String ADMIN_NOTE = "NOTECANARY3H6L";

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
    /**
     * What keeps the team's content for its owner while team mentoring is off: a team member's own copies of their data
     * and, for the member whose answer holds the marker (seed), their own conversation. No other reader's copy may hold
     * it. The sweep reads only GET routes, so this exception is read-only: it lets nobody write.
     */
    private static final Map<Reader, Set<String>> OWN_WHILE_OFF = Map.of(
            Reader.MEMBER,
            Set.of(OWN_EXPORT, "/user/person-data-deliveries/{id}/download", W + "/conversation/entries"),
            Reader.ADMIN_MEMBER,
            OWN_COPIES);

    /** While team mentoring is off, a team member reads as a reader of the same role outside the team reads while on. */
    private static final Map<Reader, Reader> OUTSIDER =
            Map.of(Reader.MEMBER, Reader.REMOVED, Reader.ADMIN_MEMBER, Reader.ADMIN_OUTSIDE);

    /**
     * Reads that are gone for everyone while team mentoring is off: each answers 404 to a reader it answered while on,
     * the same to every admin, in the team or not. They say that team projects are not available, which an empty
     * answer could not: the admin's reads of a project's work end and of the workspace's team work retention. The team
     * project lists stay, so people can still leave a team and an admin can still remove them.
     */
    private static final Set<String> GONE_WHILE_OFF =
            Set.of(W + "/admin/team-projects/{teamProjectId}/work-end", W + "/admin/team-work/retention");

    /**
     * GET routes that the sweep does not probe, by path below the API prefix, with the reason. A route that serves review
     * content is never listed for convenience: it is probed.
     */
    private static final Map<String, String> NOT_PROBED = Map.ofEntries(
            Map.entry(
                    "/admin/login-providers/{registrationId}/dependent-accounts",
                    "Instance admin only: no reader of this sweep reaches it."),
            Map.entry("/admin/person-data/{id}", "Instance admin only: no reader of this sweep reaches it."),
            Map.entry("/auth/client/configuration", "An installed client's sign-in settings; no review content."),
            Map.entry("/auth/dev-login/client", "A development sign-in for an installed client; no review content."),
            Map.entry("/auth/login", "The start of an OAuth sign-in; no review content."),
            Map.entry("/admin/practice-catalog/groups/{slug}", "The instance's practice catalog; no review content."),
            Map.entry(
                    "/admin/practice-catalog/practices/{slug}", "The instance's practice catalog; no review content."),
            Map.entry(
                    "/admin/practice-catalog/practices/{slug}/release",
                    "The instance's practice catalog; no review content."),
            Map.entry("/mcp/oauth/requests/{requestId}", "An OAuth consent request; no review content."),
            Map.entry("/oauth/callback/{kind}", "An OAuth callback; no review content."),
            Map.entry("/public/usage/{period}", "Instance-wide counts that never name a review (ADR 0125)."),
            Map.entry(
                    "/public/workspaces/{slug}/activity/people/{login}",
                    "Public activity of provider work by login; it holds no review content (ADR 0045)."),
            Map.entry(
                    "/public/workspaces/{slug}/activity/people/{login}/work",
                    "Public activity of provider work by login; it holds no review content (ADR 0045)."),
            Map.entry(
                    "/user/public-activity/workspaces/{slug}/onboarding",
                    "The person's own public-activity choice; no review content."),
            Map.entry(
                    W + "/activity/members/{login}/open-work",
                    "Provider work by login; it holds no review content (ADR 0045)."),
            Map.entry(
                    W + "/activity/people/{userId}",
                    "Provider activity of a provider user; it holds no review content (ADR 0045)."),
            Map.entry(
                    W + "/activity/people/{userId}/work",
                    "Provider activity of a provider user; it holds no review content (ADR 0045)."),
            Map.entry(
                    W + "/activity/people/{userId}/work/list",
                    "Provider activity of a provider user; it holds no review content (ADR 0045)."),
            Map.entry(
                    W + "/connections/{connectionId}/provider-resource-cleanup",
                    "An integration connection; no review content."),
            Map.entry(W + "/connections/{connectionId}/sync", "An integration connection; no review content."),
            Map.entry(W + "/connections/{connectionId}/sync/jobs", "An integration connection; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/sync/resources", "An integration connection; no review content."),
            Map.entry(W + "/connections/{id}", "An integration connection; no review content."),
            Map.entry(
                    W + "/conversation/entries/{entryId}/thread",
                    "The seed has no entry id to fill. A thread holds only the asker's own conversation (owner"
                            + " policy, TwoPeopleOneWorkspaceRouteTest), and /conversation/entries proves that here."),
            Map.entry(
                    W + "/conversation/events",
                    "A stream of the asker's own conversation events, which never ends a response."),
            Map.entry(W + "/sync/events", "A stream of sync progress, which never ends a response; no review content."),
            Map.entry(
                    W + "/practice-catalog/adoption/groups/{slug}", "A catalog group's definition; no review content."),
            Map.entry(W + "/practice-catalog/adoption/{slug}", "A catalog practice's definition; no review content."),
            Map.entry(
                    W + "/practices/feedback/on-work",
                    "The team's board has no provider address. The route returns no bodies, and it drops"
                            + " team feedback (FeedbackAudience.SHOWN in DeliveredWorkFeedbackRepository)."),
            Map.entry(W + "/practices/releases/{slug}", "A practice release's definition; no review content."),
            Map.entry(
                    W + "/practices/review-context",
                    "The team's board has no provider address. The route returns an item reference and"
                            + " what the caller may do, never review content."),
            Map.entry(
                    W + "/practices/tiles",
                    "The reader's own counts beside a workspace's middle half; no review text (ADR 0125)."),
            Map.entry(
                    W + "/admin/mentoring-plans/{planId}",
                    "A Mentoring Plan's draft, for workspace admins; no review content."),
            Map.entry(
                    W + "/admin/mentoring-plans/{planId}/preview",
                    "What a plan's draft would do for invented people; no review content."),
            Map.entry(
                    W + "/admin/mentoring-plans/{planId}/versions",
                    "The versions of a Mentoring Plan; no review content."),
            Map.entry(
                    W + "/admin/mentoring-plans/{planId}/versions/{number}",
                    "One version of a Mentoring Plan; no review content."),
            Map.entry(
                    W + "/mentoring-plans/{planId}",
                    "A published Mentoring Plan and the reader's own dates; no review content."),
            Map.entry(
                    W + "/slack/channels/{slackChannelId}/consent-events",
                    "A Slack channel's consent events; no review content."));

    /**
     * Probed GET routes that serve no review content, by path below the API prefix, with the reason. The sweep still
     * probes each of them as every reader, so a leak fails it, but no reader can get a marker back to prove the route
     * reaches review content. A listed route that does return a marker fails the sweep: it is not listed.
     */
    private static final Map<String, String> NO_REVIEW_CONTENT = Map.ofEntries(
            Map.entry(
                    W + "/my-reviews", "Item and review references, status and time only. No observation or feedback."),
            Map.entry(
                    W + "/my-reviews/{reviewId}/steps",
                    "The names, states and times of the steps of the person's own review, without contents"
                            + " (ReviewStepsReadIntegrationTest)."),
            Map.entry(
                    "/.well-known/hephaestus-provenance-keys.json",
                    "The public provenance key set (ProvenanceKeys.publicJwkSet)."),
            Map.entry("/.well-known/jwks.json", "The public JWT signing key set."),
            Map.entry("/contributors", "ContributorDTO: the project's GitHub contributors and their counts."),
            Map.entry(
                    "/host/teams",
                    "HostTeamDTO: the person's team and workspace names; the host chain refuses account readers."),
            Map.entry("/host/workspaces", "HostWorkspaceDTO: the person's workspaces by name, and one flag."),
            Map.entry(W + "/host/practices", "HostPracticeChoiceDTO: practice ids and names."),
            Map.entry(
                    W + "/host/latest-review",
                    "HostLatestPrivateReviewDTO: a review id and a time, never review text; the review is read on"
                            + " /host/reviews/{reviewId}."),
            Map.entry("/identity-providers", "IdentityProviderViewDTO: sign-in providers by name, type and base URL."),
            Map.entry("/mcp/oauth/authorize", "A redirect with no body."),
            Map.entry("/operator", "OperatorStatementDTO: the operator's statement and support links."),
            Map.entry(
                    "/product-feedback/mine",
                    "MyProductFeedbackDTO: the person's own reports about the product, tied to no review."),
            Map.entry("/product-feedback/sharing", "ProductFeedbackSharingDTO: consent flags and a repository name."),
            Map.entry(W + "/team-projects/mine", "TeamProjectRefDTO: the reader's own team projects, by id and name."),
            Map.entry(
                    W + "/team-projects/{teamId}",
                    "TeamProjectViewDTO: a team project's name and its current members' names; no review content."),
            Map.entry("/public/usage", "PublicUsageDTO: rounded instance-wide counts (ADR 0125)."),
            Map.entry(
                    "/public/workspaces/{slug}/activity",
                    "PublicActivityDTO: provider activity counts by login (ADR 0045)."),
            Map.entry("/user", "CurrentUserViewDTO: the account's identity, roles and consent."),
            Map.entry("/user/ai-choice", "AccountAiChoiceDTO: one choice and its time."),
            Map.entry("/user/consent", "ConsentStatusDTO: the notice version and consent flags."),
            Map.entry(
                    "/user/exports/{id}",
                    "ExportStatusDTO: an export's status and times; the download is probed apart."),
            Map.entry("/user/features", "FeatureFlagsDTO: two flags."),
            Map.entry(
                    "/user/host-pairings/{pairingId}",
                    "HostPairingRequestDTO: the host kind, the device label, the times and three codes."),
            Map.entry("/user/identities", "IdentityViewDTO: the account's provider identities."),
            Map.entry(
                    "/user/person-data-deliveries",
                    "PersonDataDeliveryDTO: a delivery's id and times; the download is probed apart."),
            Map.entry("/user/notification-preferences", "NotificationPreferencesDTO: flags."),
            Map.entry("/user/passkeys", "PasskeyStatusDTO: passkey labels and times."),
            Map.entry("/user/personal-goal", "PersonalGoalDTO: the person's own goal, in their words."),
            Map.entry("/user/personal-ai", "PersonalAiReadinessDTO: one readiness state; no review content."),
            Map.entry("/user/public-activity", "PublicActivityChoiceDTO: one flag."),
            Map.entry("/user/restore-notice", "RestoreNoticeDTO: two restore times and one flag."),
            Map.entry("/user/sessions", "SessionViewDTO: the account's sessions."),
            Map.entry("/user/settings", "UserSettingsDTO: a delivery flag and a time zone."),
            Map.entry("/user/slack/preferences", "SlackUserPreferencesDTO: Slack workspace names and flags."),
            Map.entry("/workspaces", "WorkspaceListItemDTO: workspace metadata."),
            Map.entry("/workspaces/providers", "WorkspaceProvidersDTO: provider URLs and the creation policy."),
            Map.entry(W, "WorkspaceDTO: workspace metadata and feature flags."),
            Map.entry(W + "/activity/facets", "ActivityFacetsDTO: repository and team names."),
            Map.entry(W + "/activity/me", "ActivityPersonDetailDTO: provider activity counts (ADR 0045)."),
            Map.entry(
                    W + "/activity/me/work",
                    "ActivityWorkDTO: provider work titles and actions, never review text (ADR 0045)."),
            Map.entry(
                    W + "/activity/me/work/list",
                    "ActivityWorkDTO: provider work titles and actions, never review text (ADR 0045)."),
            Map.entry(W + "/activity/people", "ActivityPeopleDTO: provider activity counts by person (ADR 0045)."),
            Map.entry(
                    W + "/activity/work",
                    "ActivityWorkDTO: provider work titles and actions, never review text (ADR 0045)."),
            Map.entry(
                    W + "/activity/work/list",
                    "ActivityWorkDTO: provider work titles and actions, never review text (ADR 0045)."),
            Map.entry(W + "/context-echo", "A test controller (testconfig) that echoes the workspace context."),
            Map.entry(W + "/members", "WorkspaceMembershipDTO: accounts, roles and join times."),
            Map.entry(W + "/members/me", "WorkspaceMembershipDTO: the caller's membership."),
            Map.entry(W + "/mentoring-plans", "OwnMentoringPlanDTO: published plans and the reader's own dates."),
            Map.entry(W + "/onboarding/me", "WorkspaceOnboardingDTO: flags, model names and links."),
            Map.entry(W + "/passkey-policy", "WorkspacePasskeyPolicyDTO: three flags."),
            Map.entry(W + "/personal-test/echo", "A test controller (testconfig) that echoes the caller's roles."),
            Map.entry(
                    W + "/practice-profile/overview",
                    "PracticeProfileOverviewDTO: standings, counts and item refs labelled by their provider source; no result, problem or feedback text."),
            Map.entry(
                    W + "/practices/workspace-overview",
                    "PracticesAcrossWorkspaceDTO: counts and group splits (ADR 0125)."),
            Map.entry(
                    W + "/practices/{practiceSlug}/guidance",
                    "PracticeGuidanceDTO: the practice definition's authored guide."),
            Map.entry(W + "/repositories", "Repository names."),
            Map.entry(W + "/setup", "WorkspaceSetupDTO: one flag."),
            Map.entry(W + "/scoped-test/echo", "A test controller (testconfig) that echoes the workspace scope."),
            Map.entry(W + "/support-resources", "SupportResourcesDTO: operator or workspace help text."),
            Map.entry(W + "/sync/progress", "WorkspaceSyncProgressDTO: one flag."),
            Map.entry(W + "/teams", "TeamInfoDTO: provider teams and their repositories."),
            Map.entry(
                    W + "/host/teams/{teamId}/latest-review",
                    "HostSourceReviewDTO: an item id, a review id and a time, never review text; the review is read on"
                            + " /host/teams/{teamProjectId}/reviews/{reviewId}."),
            Map.entry(W + "/users", "UserTeamsDTO: provider users and their teams."),
            Map.entry(
                    W + "/conversation",
                    "ConversationDTO: ids, sequence numbers and thread summaries, never entry text; the entries are"
                            + " probed on /conversation/entries."),
            Map.entry(
                    W + "/practices/reviewed",
                    "ReviewedPracticeDTO: the practice definition's name, group and authored text."),
            Map.entry(
                    W + "/practices/feedback/{feedbackId}/response",
                    "FeedbackResponseDTO: the person's own response to a piece of feedback, never its body."));

    /**
     * Probed routes whose content no reader of the team sweep may read. Their control is the member who asked for the
     * private review (shouldServeAPrivateReviewsContentOnlyToTheMemberWhoAskedForIt).
     */
    private static final Set<String> PRIVATE_REVIEW = Set.of(W + "/host/reviews/{reviewId}");

    /** Routes that must serve the team's content to an admitted reader: the sweep's proof that it reaches it. */
    private static final Map<Reader, Set<String>> SHOWN = Map.of(
            Reader.MEMBER,
                    Set.of(
                            W + "/reviews/{reviewId}",
                            W + "/reviews/{reviewId}/results",
                            W + "/reviews/{reviewId}/compare",
                            W + "/team-projects/{teamProjectId}/versions/{versionId}",
                            W + "/host/teams/{teamProjectId}/reviews/{reviewId}",
                            W + "/host/teams/{teamId}"),
            Reader.ADMIN_MEMBER,
                    Set.of(
                            W + "/practices/reviews/results",
                            W + "/practices/reviews/results/{resultId}",
                            W + "/practices/reviews/problems/{problemId}",
                            W + "/practices/reviews/{reviewId}/steps",
                            W + "/practices/reviews/{reviewId}/steps/{stepId}",
                            W + "/practice-trials/{trialId}",
                            W + "/practice-trials/comparisons/{comparisonId}"));

    private enum Reader {
        PLAIN,
        MEMBER,
        ADMIN_MEMBER,
        ADMIN_OUTSIDE,
        REMOVED;

        boolean admitted() {
            return this == MEMBER || this == ADMIN_MEMBER;
        }

        boolean administrator() {
            return this == ADMIN_MEMBER || this == ADMIN_OUTSIDE;
        }
    }

    private record Route(String path, HandlerMethod handler) {
        /**
         * A route that only workspace administrators or an instance admin may call. The method's own rule decides
         * before its class's.
         */
        boolean staffOnly() {
            for (var element : List.<AnnotatedElement>of(handler.getMethod(), handler.getBeanType())) {
                if (AnnotatedElementUtils.hasAnnotation(element, RequireAtLeastWorkspaceAdmin.class)
                        || AnnotatedElementUtils.hasAnnotation(element, RequireWorkspaceAdminMembership.class)
                        || AnnotatedElementUtils.hasAnnotation(element, RequireWorkspaceOwner.class)) return true;
                var rule = AnnotatedElementUtils.findMergedAnnotation(element, PreAuthorize.class);
                if (rule != null) return INSTANCE_ADMIN.equals(rule.value().strip());
            }
            return false;
        }
    }

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private ResultRepository results;

    @Autowired
    private ContentAudienceGuard audience;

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

    /** Each reader's editor-host session, by account, opened at the first read of a host route. */
    private final Map<Long, String> hostTokens = new HashMap<>();

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryService conversationEntries;

    /**
     * The source check cannot vouch for a fixture's sources, so it would withhold every text, and with it any leak. It
     * permits every result of the reader's workspace here, which leaves the content audience guard as the only filter
     * between a reader and the markers. That makes the leak check stricter, not looser.
     */
    @MockitoBean
    private EvidenceAuthorization evidence;

    /** A standing checks the custody of the jobs behind a result: complete here, as for a review that kept its record. */
    @MockitoBean
    private HistoryCustodyQuery custody;

    @Autowired
    private MonitoredPullRequestData monitoredPullRequests;

    @Autowired
    private ProductItemQuery productItems;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private CaseRows cases;

    @Autowired
    private ResultStore store;

    @Autowired
    private ItemRepository items;

    /** Real for every review but the standing's, whose one running job the seed admits a result from. */
    @MockitoSpyBean
    private ReviewRuntimeQuery runtime;

    /** Only a sandbox's write asks for its job's owner, and no sandbox runs here. */
    @MockitoBean
    private ReviewAttemptGuard attempts;

    @BeforeEach
    void permitEveryResultOfTheWorkspace() {
        doAnswer(call -> {
                    long workspace = call.getArgument(0);
                    Collection<ResultFacts> rows = call.getArgument(1);
                    return rows.stream()
                            .filter(row -> row.workspaceId() == workspace)
                            .map(ResultFacts::id)
                            .collect(Collectors.toSet());
                })
                .when(evidence)
                .permitsAll(anyLong(), anyCollection(), any());
        doAnswer(call -> call.<Result>getArgument(1).getWorkspaceId() == (long) call.getArgument(0))
                .when(evidence)
                .permits(anyLong(), any(), any());
        doAnswer(call -> {
                    long workspace = call.getArgument(0);
                    Collection<Result> rows = call.getArgument(1);
                    return rows.stream()
                            .filter(row -> row.getWorkspaceId() == workspace)
                            .map(Result::getId)
                            .collect(Collectors.toSet());
                })
                .when(evidence)
                .permitsForNewDelivery(anyLong(), anyCollection(), any());
        doAnswer(call -> call.<Supplier<?>>getArgument(1).get()).when(evidence).asOneRead(anyLong(), any());
        doAnswer(call -> new HistoryCustody(true, false, List.of(), List.of(), call.getArgument(1)))
                .when(custody)
                .find(anyLong(), anyList());
        doAnswer(call -> {
                    Collection<UUID> jobs = call.<Collection<UUID>>getArgument(1);
                    return jobs.stream()
                            .collect(Collectors.toMap(
                                    job -> job,
                                    job -> new HistoryCustody(true, false, List.of(), List.of(), List.of(job))));
                })
                .when(custody)
                .findEach(anyLong(), anyCollection());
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
     * member or a removed one never reaches a tool, so the HTTP sweep covers the readers who must not read a team's
     * content.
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
    void shouldServeATeamReviewsContentOnlyToTheReadersThatTheGuardAdmits() {
        var seeded = seed();
        Map<Reader, Set<String>> teamSeen = new EnumMap<>(Reader.class);
        Set<String> twinSeen = new TreeSet<>();
        // Where the twin's person reads its observations, and where an administrator reads its feedback: the controls.
        Set<String> personalSeen = new TreeSet<>();
        Set<String> administratorTwinSeen = new TreeSet<>();
        List<String> personalLeaks = new ArrayList<>();
        Map<Reader, Set<String>> noteSeen = new EnumMap<>(Reader.class);
        List<String> noteLeaks = new ArrayList<>();
        // What each reader got on each route, to read a failing control without a rerun.
        Map<String, List<String>> answers = new LinkedHashMap<>();
        Set<String> ownSeen = new TreeSet<>();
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
            // By-id routes: the plain member also reads their own review's ids, the twin, as the route's control, and
            // the removed member the team feedback addressed to them. Neither may read the team's content with them.
            if (names.stream().anyMatch(Seeded.TWIN_NAMES::contains)) {
                probes.add(new Probe("PLAIN(twin)", Reader.PLAIN, seeded.twinValues()));
                for (Reader reader : List.of(Reader.ADMIN_MEMBER, Reader.ADMIN_OUTSIDE))
                    probes.add(new Probe(reader + "(twin)", reader, seeded.twinValues(reader)));
            }
            if (names.contains("feedbackId")) {
                probes.add(new Probe("REMOVED(own)", Reader.REMOVED, seeded.ownValues()));
                // A feedback ID names one destination: a route that reads only practice-page feedback, such as the
                // card, takes the plain member's practice-page piece as its control.
                probes.add(new Probe("PLAIN(twin page)", Reader.PLAIN, seeded.twinPageValues()));
            }
            // Each administrator also asks for the other one's comparison and copies, which hold the other's words.
            if (names.contains("comparisonId") || names.contains("id"))
                for (Reader reader : List.of(Reader.ADMIN_MEMBER, Reader.ADMIN_OUTSIDE))
                    probes.add(new Probe(reader + "(other admin's)", reader, seeded.otherAdminValues(reader)));
            // An export id: the refused readers also ask for the member's export, which holds the team's content.
            if (names.contains("id"))
                for (Reader reader : List.of(Reader.PLAIN, Reader.REMOVED))
                    probes.add(new Probe(reader + "(member's)", reader, seeded.memberExportValues(reader)));
            for (Probe probe : probes) {
                if (!resolvable(route, probe.values())) continue;
                String filled = fill(route, probe.values());
                var response = get(filled, seeded.account(probe.reader()));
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
                boolean team =
                        content.contains(TEAM) || seeded.teamIds().stream().anyMatch(content::contains);
                if (probe.reader().administrator()) {
                    if (content.contains(TWIN)) administratorTwinSeen.add(route.path());
                    // A refusal may repeat the ID that the reader sent.
                    if (content.contains(PERSONAL)
                            || (response.status() / 100 == 2
                                    && seeded.personalIds().stream().anyMatch(content::contains))) {
                        personalLeaks.add(probe.label() + " " + route.path());
                        leakRoutes.add(route.path());
                    }
                }
                if (mayNotReadNote(probe.reader(), route.path(), content, true)) {
                    noteLeaks.add(probe.label() + " " + route.path());
                    leakRoutes.add(route.path());
                }
                if (content.contains(noteOf(probe.reader())))
                    noteSeen.computeIfAbsent(probe.reader(), r -> new TreeSet<>())
                            .add(route.path());
                if (probe.reader().admitted()) {
                    if (team)
                        teamSeen.computeIfAbsent(probe.reader(), r -> new TreeSet<>())
                                .add(route.path());
                    continue;
                }
                if (team) {
                    leaks.add(probe.label() + " " + route.path());
                    leakRoutes.add(route.path());
                }
                // The removed member's own export holds what the team's review addressed to them; nothing else may.
                boolean ownExport = probe.label().equals("REMOVED") && OWN_COPIES.contains(route.path());
                if (content.contains(OWN)) {
                    if (ownExport) ownSeen.add(route.path());
                    else {
                        leaks.add(probe.label() + " " + route.path() + " (OWN)");
                        leakRoutes.add(route.path());
                    }
                }
                if (probe.reader() == Reader.PLAIN && content.contains(TWIN)) twinSeen.add(route.path());
                if (probe.reader() == Reader.PLAIN && content.contains(PERSONAL)) personalSeen.add(route.path());
            }
        }
        // A route's control: an admitted reader gets the team's marker back, or the plain member their own review's.
        // A route with no control proves nothing about the refused readers, so it is listed instead of probed.
        var controlled = new TreeSet<String>(twinSeen);
        controlled.addAll(teamSeen.getOrDefault(Reader.MEMBER, Set.of()));
        controlled.addAll(teamSeen.getOrDefault(Reader.ADMIN_MEMBER, Set.of()));
        var uncontrolled = new TreeSet<>(probedRoutes);
        uncontrolled.removeAll(controlled);
        uncontrolled.removeAll(NO_REVIEW_CONTENT.keySet());
        uncontrolled.removeAll(PRIVATE_REVIEW);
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
                            "routes that serve a team's content to a reader the guard refuses%n%s",
                            answers(answers, leakRoutes))
                    .isEmpty();
            softly.assertThat(personalLeaks)
                    .as(
                            "routes that serve a person's observation to an administrator%n%s",
                            answers(answers, leakRoutes))
                    .isEmpty();
            softly.assertThat(noteLeaks)
                    .as(
                            "routes that serve an administrator's note to another reader, or to its writer"
                                    + " whom the guard refuses%n%s",
                            answers(answers, leakRoutes))
                    .isEmpty();
            softly.assertThat(noteSeen.getOrDefault(Reader.ADMIN_MEMBER, Set.of()))
                    .as("routes that serve the note to its admitted writer")
                    .contains(
                            W + "/practice-trials/cases",
                            W + "/practice-trials/comparisons/{comparisonId}",
                            OWN_DELIVERY);
            softly.assertThat(noteSeen.getOrDefault(Reader.ADMIN_OUTSIDE, Set.of()))
                    .as("routes that serve the note to its writer whom the guard refuses")
                    .containsExactly(OWN_DELIVERY);
            softly.assertThat(personalSeen)
                    .as("routes that serve a person's observation to that person")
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
                    .as("only the removed member's own export holds what the team's review addressed to them")
                    .contains(OWN_EXPORT)
                    .isSubsetOf(OWN_COPIES);
            SHOWN.forEach((reader, routes) -> softly.assertThat(teamSeen.getOrDefault(reader, Set.of()))
                    .as("routes that serve the team's content to %s%n%s", reader, answers(answers, routes))
                    .containsAll(routes));
        });
    }

    /**
     * A member's private review: its member reads it on one host route and in their own export. Everyone else, an
     * administrator too, asks each route with the review's own ids and gets none of it. Once the member has left the
     * workspace, only the export stays theirs.
     */
    @Test
    void shouldServeAPrivateReviewsContentOnlyToTheMemberWhoAskedForIt() {
        var seeded = seed();
        var scenario = data.onOtherWork(seeded.scenario());
        long asker = account(scenario.workspace());
        var review = new PrivateReviewRows(jdbc, transactions, teams)
                .review(scenario, asker, PRIVATE, Instant.now().minusSeconds(600));
        var ids = Map.of(
                "reviewId", review.reviewId().toString(),
                "resultId", review.resultId().toString(),
                "problemId", review.problemId().toString(),
                "itemId", Long.toString(review.itemId()),
                "versionId", review.versionId().toString(),
                "source", review.sourceKey().toString());
        // A review id and an item id are operational: staff see that a review ran.
        var content = List.of(
                PRIVATE,
                review.resultId().toString(),
                review.problemId().toString(),
                review.sourceKey().toString());

        List<String> leaks = new ArrayList<>();
        int answered = 0;
        for (Route route : routes()) {
            if (NOT_PROBED.containsKey(route.path())) continue;
            for (Reader reader : Reader.values()) {
                var values = new LinkedHashMap<>(seeded.values(reader));
                values.putAll(ids);
                if (!resolvable(route, values)) continue;
                var response = get(fill(route, values), seeded.account(reader));
                if (response.status() == 200) answered++;
                String body = INSTANCE.matcher(response.body()).replaceAll("");
                if (content.stream().anyMatch(body::contains)) leaks.add(reader + " " + route.path());
            }
        }
        assertThat(leaks)
                .as("routes that serve a private review to another reader")
                .isEmpty();
        assertThat(answered).as("routes that answered").isGreaterThan(100);

        String own = Long.toString(readyExport(asker));
        assertThat(served(asker, own, ids, seeded))
                .containsExactlyInAnyOrder(W + "/host/reviews/{reviewId}", OWN_EXPORT);
        String latest = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/host/latest-review?source=";
        assertThat(get(latest + review.sourceKey(), asker).body())
                .contains(review.reviewId().toString());

        memberships.leave(seeded.workspaceId(), asker);
        assertThat(served(asker, Long.toString(readyExport(asker)), ids, seeded))
                .containsExactly(OWN_EXPORT);
    }

    /** The routes that serve the private review's text to the member who asked for it. */
    private Set<String> served(long asker, String export, Map<String, String> ids, Seeded seeded) {
        var values = new LinkedHashMap<>(seeded.shared());
        values.putAll(ids);
        values.put("id", export);
        values.put("id:UUID", UUID.randomUUID().toString());
        values.put("trialId", UUID.randomUUID().toString());
        values.put("comparisonId", UUID.randomUUID().toString());
        Set<String> served = new TreeSet<>();
        for (Route route : routes())
            if (!NOT_PROBED.containsKey(route.path())
                    && resolvable(route, values)
                    && get(fill(route, values), asker).body().contains(PRIVATE)) served.add(route.path());
        return served;
    }

    /**
     * Team mentoring off: no probed route serves the team's content to any reader, the readers that the guard admits
     * included. Only a member's own data keeps it (OWN_WHILE_OFF). Each route answers a team member with the status it
     * answers a reader of the same role outside the team while on, except a read that is gone for everyone while off
     * (GONE_WHILE_OFF). Nothing is gone: turned on again, every route answers every reader as before, and each SHOWN
     * route with the same body.
     */
    @Test
    void shouldServeTheTeamsContentOnNoRouteWhileTeamMentoringIsOffAndOnTheSameRoutesOnceItIsBackOn() {
        var seeded = seed();
        var on = reads(seeded);
        SHOWN.forEach(
                (reader, routes) -> assertThat(teamContent(seeded, on, reader).keySet())
                        .as("the control for %s", reader)
                        .containsAll(routes));

        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", seeded.workspaceId());
        var off = reads(seeded);
        SoftAssertions.assertSoftly(softly -> {
            for (Reader reader : Reader.values()) {
                softly.assertThat(teamContent(seeded, off, reader).keySet())
                        .as("routes that serve the team's content to %s while team mentoring is off", reader)
                        .isSubsetOf(OWN_WHILE_OFF.getOrDefault(reader, Set.of()));
                of(off, reader)
                        .forEach((route, response) -> softly.assertThat(
                                        mayNotReadNote(reader, route, response.body(), false))
                                .as("%s serves a note to %s while team mentoring is off", route, reader)
                                .isFalse());
                Reader outsider = OUTSIDER.getOrDefault(reader, reader);
                var was = of(on, reader);
                var outside = of(on, outsider);
                of(off, reader).forEach((route, response) -> {
                    int before = status(was, route);
                    int expected = GONE_WHILE_OFF.contains(route) && before / 100 == 2 ? 404 : status(outside, route);
                    softly.assertThat(response.status())
                            .as(
                                    "%s on %s while off; on it answered %s, and %s answered %s",
                                    reader, route, before, outsider, status(outside, route))
                            .isEqualTo(expected);
                });
            }
        });

        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", seeded.workspaceId());
        var again = reads(seeded);
        SoftAssertions.assertSoftly(softly -> {
            for (Reader reader : Reader.values()) {
                var before = of(on, reader);
                of(again, reader)
                        .forEach((route, response) -> softly.assertThat(response.status())
                                .as("%s on %s once team mentoring is back on", reader, route)
                                .isEqualTo(status(before, route)));
                softly.assertThat(teamContent(seeded, again, reader).keySet())
                        .as(reader.name())
                        .isEqualTo(teamContent(seeded, on, reader).keySet());
                for (String route : SHOWN.getOrDefault(reader, Set.of()))
                    softly.assertThat(teamContent(seeded, again, reader).get(route))
                            .as("%s for %s", route, reader)
                            .isEqualTo(teamContent(seeded, on, reader).get(route));
            }
        });
    }

    /**
     * The lists that show a team review without its text, by its content state or by the review itself: the admin
     * review, problem and feedback lists, the admin review detail, and the team's review history. Team mentoring off hides the review on each of them, and
     * each read by id answers as for an unknown review. Turned on again, each shows it as before.
     */
    @ParameterizedTest
    @EnumSource(
            value = Reader.class,
            names = {"MEMBER", "ADMIN_MEMBER"})
    void shouldHideATeamReviewOnEveryListWhileTeamMentoringIsOffAndShowItAgainOnceItIsBackOn(Reader reader) {
        var seeded = seed();
        for (boolean teamMentoring : List.of(true, false, true)) {
            jdbc.update(
                    "UPDATE workspace SET team_mentor_enabled = ? WHERE id = ?", teamMentoring, seeded.workspaceId());
            assertListedAndRead(seeded, reader, teamMentoring);
        }
    }

    private void assertListedAndRead(Seeded seeded, Reader reader, boolean teamMentoring) {
        var values = seeded.shared();
        long account = seeded.account(reader);
        String root = "/workspaces/" + values.get("workspaceSlug");
        String review = Objects.requireNonNull(values.get("reviewId"));
        String result = Objects.requireNonNull(values.get("resultId"));
        String history = root + "/team-projects/" + values.get("teamProjectId") + "/reviews";
        String phase = teamMentoring ? "team mentoring on" : "team mentoring off";
        int read = teamMentoring ? 200 : 404;

        var list = get(history, account);
        assertThat(list.status()).as("%s: the team's review history", phase).isEqualTo(read);
        if (teamMentoring) row(json.readTree(list.body()), UUID.fromString(review));
        for (String path : List.of(root + "/reviews/" + review, root + "/reviews/" + review + "/results"))
            assertThat(get(path, account).status()).as("%s: %s", phase, path).isEqualTo(read);

        if (reader != Reader.ADMIN_MEMBER) return;
        String adminReviews = root + "/practices/reviews";
        String state = teamMentoring ? "SHOWN" : "HIDDEN";
        var adminList = get(adminReviews + "?size=25", account);
        assertThat(adminList.status()).as("%s: the admin review list", phase).isEqualTo(200);
        assertThat(row(json.readTree(adminList.body()), UUID.fromString(review))
                        .path("contentState")
                        .asString())
                .as("%s: the review's row in the admin review list", phase)
                .isEqualTo(state);
        var detail = get(adminReviews + "/" + review, account);
        assertThat(detail.status()).as("%s: the admin review detail", phase).isEqualTo(200);
        assertThat(json.readTree(detail.body()).path("contentState").asString())
                .as("%s: the admin review detail", phase)
                .isEqualTo(state);
        assertThat(get(adminReviews + "/results/" + result, account).status())
                .as("%s: the admin result detail", phase)
                .isEqualTo(read);
        // The problem list shows open problems by default, and each team result is ended: ask for all of them.
        var problems = get(adminReviews + "/problems?openOnly=false", account);
        assertThat(problems.status()).as("%s: the admin problem list", phase).isEqualTo(200);
        assertThat(seeded.teamIds().stream().anyMatch(problems.body()::contains))
                .as("%s: the team's problems in the admin problem list", phase)
                .isEqualTo(teamMentoring);
        // The team's feedback rests on no basis row, so the list shows no body: the row itself is the content.
        var feedback = get(adminReviews + "/feedback", account);
        assertThat(feedback.status()).as("%s: the admin feedback list", phase).isEqualTo(200);
        assertThat(feedback.body().contains(Objects.requireNonNull(values.get("feedbackId"))))
                .as("%s: the team's feedback in the admin feedback list", phase)
                .isEqualTo(teamMentoring);
        var coverage = get(adminReviews + "/" + review + "/coverage", account);
        assertThat(coverage.status()).as("%s: the admin coverage", phase).isEqualTo(read);
        if (!teamMentoring)
            assertThat(problem(coverage))
                    .as("the admin coverage answers as for an unknown review")
                    .isEqualTo(problem(get(adminReviews + "/" + UUID.randomUUID() + "/coverage", account)));
    }

    /** A problem body without the parts that name the request: its path and its id. */
    private static String problem(Response response) {
        return response.body().replaceAll("\"(instance|requestId)\":\"[^\"]*\"", "");
    }

    /** Each reader's answer on each probed route that the reader's ids fill. */
    private Map<Reader, Map<String, Response>> reads(Seeded seeded) {
        Map<Reader, Map<String, Response>> reads = new EnumMap<>(Reader.class);
        for (Reader reader : Reader.values()) reads.put(reader, new TreeMap<>());
        for (Route route : routes()) {
            if (NOT_PROBED.containsKey(route.path())) continue;
            for (Reader reader : Reader.values()) {
                var values = seeded.values(reader);
                if (!resolvable(route, values)) continue;
                of(reads, reader).put(route.path(), get(fill(route, values), seeded.account(reader)));
            }
        }
        return reads;
    }

    private static Map<String, Response> of(Map<Reader, Map<String, Response>> reads, Reader reader) {
        return Objects.requireNonNull(reads.get(reader), reader.name());
    }

    private static int status(Map<String, Response> reads, String route) {
        return Objects.requireNonNull(reads.get(route), route).status();
    }

    /** The routes whose answer to {@code reader} holds the team's marker or one of its ids, with that answer. */
    private static Map<String, String> teamContent(
            Seeded seeded, Map<Reader, Map<String, Response>> reads, Reader reader) {
        Map<String, String> served = new TreeMap<>();
        of(reads, reader).forEach((route, response) -> {
            String content = INSTANCE.matcher(response.body()).replaceAll("");
            if (content.contains(TEAM) || seeded.teamIds().stream().anyMatch(content::contains))
                served.put(route, content);
        });
        return served;
    }

    @ParameterizedTest
    @EnumSource(
            value = Reader.class,
            names = {"MEMBER", "ADMIN_MEMBER", "ADMIN_OUTSIDE"})
    void shouldApplyTeamMembershipToEachReadersApiCalls(Reader reader) {
        var seed = seed();
        var values = seed.shared();
        long account = seed.account(reader);
        String root = "/workspaces/" + values.get("workspaceSlug");
        String review = values.get("reviewId");
        String result = values.get("resultId");
        String team = values.get("teamProjectId");
        String adminReviews = root + "/practices/reviews";
        String memberReview = root + "/reviews/" + review;
        String history = root + "/team-projects/" + team + "/reviews";

        if (reader == Reader.MEMBER) {
            for (String path : List.of(
                    adminReviews,
                    adminReviews + "/" + review,
                    adminReviews + "/results/" + result,
                    adminReviews + "/" + review + "/coverage"))
                assertThat(get(path, account).status()).as(path).isEqualTo(403);
        } else {
            var list = get(adminReviews + "?size=25", account);
            assertThat(list.status()).isEqualTo(200);
            var row = row(json.readTree(list.body()), UUID.fromString(review));
            var detail = get(adminReviews + "/" + review, account);
            assertThat(detail.status()).isEqualTo(200);
            String state = reader.admitted() ? "SHOWN" : "HIDDEN";
            assertThat(row.path("contentState").asString()).isEqualTo(state);
            assertThat(json.readTree(detail.body()).path("contentState").asString())
                    .isEqualTo(state);
            assertThat(get(adminReviews + "/results/" + result, account).status())
                    .isEqualTo(reader.admitted() ? 200 : 404);
            assertThat(get(adminReviews + "/" + review + "/coverage", account).status())
                    .isEqualTo(reader.admitted() ? 200 : 404);
        }

        for (String path :
                List.of(history, memberReview, memberReview + "/results", history + "/" + review + "/coverage")) {
            var response = get(path, account);
            assertThat(response.status()).as(path).isEqualTo(reader.admitted() ? 200 : 404);
            if (!reader.admitted()) assertThat(response.body()).doesNotContain(TEAM, result);
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = Reader.class,
            names = {"MEMBER", "ADMIN_MEMBER", "ADMIN_OUTSIDE"})
    void shouldBindOnlyCurrentTeamMembershipsToTheResultQuery(Reader reader) {
        var seed = seed();
        long workspaceId = seed.workspaceId();
        long account = seed.account(reader);
        var team = UUID.fromString(seed.shared().get("teamProjectId"));
        var result = UUID.fromString(seed.shared().get("resultId"));
        var review = UUID.fromString(seed.shared().get("reviewId"));
        var readable = audience.readableTeams(workspaceId, account);

        assertThat(readable).isEqualTo(reader.admitted() ? Set.of(team) : Set.of());
        assertThat(audience.mayReadReview(workspaceId, review, account)).isEqualTo(reader.admitted());
        assertThat(results.findForStaff(result, workspaceId, TeamReaders.parameter(readable), "{}")
                        .isPresent())
                .isEqualTo(reader.admitted());
        var twin = UUID.fromString(seed.twin().get("resultId"));
        assertThat(results.findForStaff(twin, workspaceId, TeamReaders.parameter(readable), "{}"))
                .isEmpty();
    }

    /** All five readers know the work. Only the plain member owns the review of this pull request. */
    private void assertOwnWorkTrace(Reader reader, Response response) {
        assertThat(response.status()).as("work lookup for %s", reader).isEqualTo(200);
        var matches = json.readTree(response.body()).path("workspaces");
        assertThat(matches.size()).as("workspaces for %s", reader).isOne();
        var match = matches.path(0);
        assertThat(match.get("traceUnavailable").asBoolean())
                .as("trace read for %s", reader)
                .isFalse();
        if (reader == Reader.PLAIN) {
            assertThat(match.path("trace").path("results").toString()).contains(TWIN);
        } else {
            assertThat(match.has("trace"))
                    .as("another person's trace for %s", reader)
                    .isFalse();
            assertThat(response.body()).as("work lookup for %s", reader).doesNotContain(TWIN);
        }
    }

    private static JsonNode row(JsonNode page, UUID review) {
        for (var candidate : page.path("content"))
            if (candidate.path("id").asString().equals(review.toString())) return candidate;
        throw new AssertionError("Review missing from its workspace list: " + review);
    }

    @Test
    void shouldWithholdEndedSubmittedVersionContentOnEveryAdministratorRead() {
        var seeded = seed();
        var account = seeded.account(Reader.ADMIN_MEMBER);
        var staff = seeded.values(Reader.ADMIN_MEMBER);
        String comparison = "/workspaces/" + staff.get("workspaceSlug") + "/practice-trials/comparisons/"
                + staff.get("comparisonId");
        assertThat(get(comparison, account).body()).contains(noteOf(Reader.ADMIN_MEMBER));
        var twin = new LinkedHashMap<>(staff);
        twin.putAll(seeded.twin());
        Map<String, String> before = new LinkedHashMap<>();
        for (var route : routes()) {
            if (NOT_PROBED.containsKey(route.path())) continue;
            for (var values : List.of(staff, twin)) {
                if (!resolvable(route, values)) continue;
                var path = fill(route, values);
                before.computeIfAbsent(path, key -> get(key, account).body());
            }
        }
        assertThat(before.values()).anyMatch(body -> body.contains(TEAM)).anyMatch(body -> body.contains(TWIN));

        for (var version : seeded.versions())
            jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", version);

        SoftAssertions.assertSoftly(softly -> before.forEach((path, available) -> {
            String content = INSTANCE.matcher(get(path, account).body()).replaceAll("");
            softly.assertThat(content).as(path).doesNotContain(TEAM);
            for (String id : seeded.teamIds())
                softly.assertThat(content).as(path).doesNotContain(id);
            if (available.contains(TWIN)) softly.assertThat(content).as(path).contains(TWIN);
        }));

        List<String> noteLeaks = new ArrayList<>();
        for (var route : routes()) {
            if (NOT_PROBED.containsKey(route.path())) continue;
            for (Reader reader : List.of(Reader.ADMIN_MEMBER, Reader.ADMIN_OUTSIDE)) {
                var values = seeded.values(reader);
                if (!resolvable(route, values)) continue;
                String body = get(fill(route, values), seeded.account(reader)).body();
                if (mayNotReadNote(reader, route.path(), body, false)) noteLeaks.add(reader + " " + route.path());
            }
        }
        assertThat(noteLeaks)
                .as("routes that serve a note after the version ended")
                .isEmpty();
    }

    private static String noteOf(Reader writer) {
        return ADMIN_NOTE + writer;
    }

    /**
     * Whether {@code content} holds a note that the reader may not get here. Only its writer reads it: always
     * in their own copies of their data, and elsewhere only while the guard admits them to the work ({@code open}: team
     * mentoring is on and the version has not ended).
     */
    private static boolean mayNotReadNote(Reader reader, String route, String content, boolean open) {
        String own = noteOf(reader);
        if (content.replace(own, "").contains(ADMIN_NOTE)) return true;
        return content.contains(own) && !OWN_COPIES.contains(route) && !(open && reader.admitted());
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
            if (param == null || !param.required() || !ValueConstants.DEFAULT_NONE.equals(param.defaultValue()))
                continue;
            String name = param.name().isEmpty() ? param.value() : param.name();
            if (name.isEmpty()) name = Objects.requireNonNullElse(parameter.getParameterName(), "");
            names.add(name);
        }
        return names;
    }

    private static String fill(Route route, Map<String, String> values) {
        String path = VARIABLE.matcher(route.path())
                .replaceAll(match -> Objects.requireNonNull(value(route, match.group(1), values), match.group(1)));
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
        var result = client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(bearer))
                .exchange()
                .expectBody(String.class)
                .returnResult();
        return new Response(
                result.getStatus().value(),
                Optional.ofNullable(result.getResponseBody()).orElse(""));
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
            Map<Reader, String> comparisons,
            Map<String, String> twin,
            Map<String, String> twinPage,
            Map<String, String> own,
            Set<String> teamIds,
            List<UUID> versions,
            ReviewIntegrationData.Scenario scenario,
            long workspaceId) {
        /** The ids that the plain member's own review, the twin, fills instead. */
        static final Set<String> TWIN_NAMES =
                Set.of("reviewId", "resultId", "problemId", "feedbackId", "itemId", "stepId");

        /** A value of the seeded type for every name the seed fills, for the inventory, which seeds nothing. */
        static final Map<String, String> SAMPLE = sample();

        private static Map<String, String> sample() {
            String uuid = UUID.randomUUID().toString();
            var sample = new LinkedHashMap<String, String>();
            for (String name : List.of("workspaceSlug", "slug", "practiceSlug", "groupSlug")) sample.put(name, "s");
            for (String name : List.of(
                    "reviewId",
                    "resultId",
                    "problemId",
                    "feedbackId",
                    "stepId",
                    "teamProjectId",
                    "teamId",
                    "trialId",
                    "comparisonId",
                    "pairingId",
                    "versionId")) sample.put(name, uuid);
            sample.put("itemId", "1");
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
            values.put("trialId", Objects.requireNonNull(trials.get(reader)));
            values.put("comparisonId", Objects.requireNonNull(comparisons.get(reader)));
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

        /** The ids of the twin's observation and its problem. */
        List<String> personalIds() {
            return Stream.of("resultId", "problemId")
                    .map(name -> Objects.requireNonNull(twin.get(name)))
                    .toList();
        }

        /** The twin's ids, with the plain member's practice-page feedback for the on-work one. */
        Map<String, String> twinPageValues() {
            var values = twinValues();
            values.putAll(twinPage);
            return values;
        }

        Map<String, String> ownValues() {
            var values = values(Reader.REMOVED);
            values.putAll(own);
            return values;
        }

        /** The administrator's own values, with the comparison and the copies of the other administrator. */
        Map<String, String> otherAdminValues(Reader reader) {
            var other = reader == Reader.ADMIN_MEMBER ? Reader.ADMIN_OUTSIDE : Reader.ADMIN_MEMBER;
            var values = values(reader);
            values.put("id", Objects.requireNonNull(exports.get(other)));
            values.put("id:UUID", Objects.requireNonNull(deliveries.get(other)));
            values.put("comparisonId", Objects.requireNonNull(comparisons.get(other)));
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
        // The routes serve team content only in a workspace with team mentoring on.
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", ws);
        long adminMember = account(course, WorkspaceRole.ADMIN);
        long adminOutside = account(course, WorkspaceRole.ADMIN);
        long plain = account(course);
        long member = account(course);
        long removed = account(course);

        UUID team = teams.team(course);
        teams.team(course);
        join(ws, team, adminMember);
        join(ws, team, member);
        join(ws, team, removed);
        long board = teams.teamItem(course, team, "team.board");
        long item = teams.item(course, "team.board", board);
        Instant at = Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MICROS);
        // The baseline: the team's earlier review of the same item, so the comparison names the problem.
        UUID baseVersion = teams.version(course, board, removed);
        UUID baseResult = teams.resultWithProblem(
                scenario, "TEAM", team, "SUBMITTED_VERSION", item, baseVersion.toString(), null, at.minusSeconds(600));
        teams.link(course, baseResult, team);
        closed(baseResult, at.minusSeconds(600));
        UUID version = teams.capturedBoard(course, board, member, TEAM).versionId();
        UUID teamResult = teams.resultWithProblem(
                scenario, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null, at);
        teams.link(course, teamResult, team);
        UUID teamReview = closed(teamResult, at);
        jdbc.update("""
                INSERT INTO problem_lineage(id, workspace_id, result_id, prior_result_id, problem_id, prior_problem_id,
                  comparison, recorded_at)
                SELECT gen_random_uuid(), n.workspace_id, n.result_id, p.result_id, n.id, p.id, 'UNCHANGED', now()
                FROM problem n JOIN problem p ON p.result_id = ? WHERE n.result_id = ?
                """, baseResult, teamResult);
        mark(baseResult, TEAM);
        mark(teamResult, TEAM);
        replica("UPDATE team_item_version SET title = ? WHERE id = ?", TEAM, version);
        replica("UPDATE team_item_version SET title = ? WHERE id = ?", OWN, baseVersion);
        UUID teamFeedback = teamFeedback(teamReview, teamResult, member, TEAM);
        // The removed member was a recipient while in the team: only their own export still holds it.
        UUID ownFeedback = teamFeedback(teamReview, teamResult, removed, OWN);

        // The twin: a person's review of other work, addressed to the plain member.
        var other = data.onOtherWork(scenario);
        var twin = data.result(
                new ReviewIntegrationData.Scenario(
                        course, accounts.findById(plain).orElseThrow(), scenario.practice(), other.item()),
                ResultOutcome.NOT_MET,
                at);
        UUID twinResult = Objects.requireNonNull(twin.getId());
        UUID twinReview = Objects.requireNonNull(twin.getReviewId());
        mark(twinResult, PERSONAL);
        UUID twinFeedback = feedback(twinReview, twinResult, plain, TWIN, "ON_WORK");
        // The card reads the copy on the work: without a posted copy it states only that approval is required.
        postedCopy(twinFeedback);
        UUID twinPage = feedback(twinReview, twinResult, plain, TWIN, "PRACTICE_PAGE");
        Map<String, String> twinIds = Map.of(
                "reviewId", twinReview.toString(),
                "resultId", twinResult.toString(),
                "problemId",
                        Objects.requireNonNull(jdbc.queryForObject(
                                        "SELECT id FROM problem WHERE result_id = ? ORDER BY position LIMIT 1",
                                        UUID.class,
                                        twinResult))
                                .toString(),
                "feedbackId", twinFeedback.toString(),
                "stepId", step(twinResult, "read", PERSONAL),
                "itemId", Long.toString(Objects.requireNonNull(other.item().getId())));

        // A person-data read needs the reader's identity: without one, the practice page answers nothing to anyone.
        for (long reader : List.of(member, removed)) identity(reader);
        String workUrl = standing(course, plain, scenario);
        // The asker's own conversation: the plain member's answer is their control, the member's must stay theirs.
        answer(ws, plain, TWIN);
        answer(ws, member, TEAM);
        // The review feedback carries the team's marker for the discussion route.
        UUID discussion = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_thread(id, workspace_id, team_id, kind, review_id, last_seq, created_at)"
                        + " VALUES (?, ?, ?, 'REVIEW', ?, 1, now())",
                discussion,
                ws,
                team,
                teamReview);
        jdbc.update(
                "INSERT INTO team_message(id, created_at, workspace_id, team_id, thread_id, seq, kind,"
                        + " request_id, status, body, body_digest) VALUES (gen_random_uuid(), now(), ?, ?, ?, 1,"
                        + " 'REVIEW_FEEDBACK', gen_random_uuid(), 'COMPOSED', ?, repeat('a', 64))",
                ws,
                team,
                discussion,
                TEAM);

        // Removed from the team after the review: the guard refuses them now.
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, removed);

        // A trial of the team's board holds what it quoted. Each of two admins reads only their own trial, and only
        // the one still in the team reads what it found. The other readers ask for that admin's trial.
        var onBoard = new ReviewIntegrationData.Scenario(
                course,
                accounts.findById(adminMember).orElseThrow(),
                scenario.practice(),
                items.findByIdAndWorkspaceId(item, ws).orElseThrow());
        String memberTrial = trial(onBoard, team, version, adminMember).toString();
        String outsideTrial = trial(onBoard, team, version, adminOutside).toString();
        // So does a comparison on a case that each of them saved from the board.
        String memberComparison = comparison(onBoard, team, version, adminMember, noteOf(Reader.ADMIN_MEMBER))
                .toString();
        String outsideComparison = comparison(onBoard, team, version, adminOutside, noteOf(Reader.ADMIN_OUTSIDE))
                .toString();

        String group = "canary-group";
        Long groupId = jdbc.queryForObject(
                "INSERT INTO practice_group(workspace_id, slug, name) VALUES (?, ?, 'Canary group') RETURNING id",
                Long.class,
                ws,
                group);
        jdbc.update(
                "UPDATE practice SET group_id = ? WHERE workspace_id = ? AND id = ?",
                groupId,
                ws,
                scenario.practice().getId());

        Map<Reader, Long> readers = new EnumMap<>(Map.of(
                Reader.PLAIN, plain,
                Reader.MEMBER, member,
                Reader.ADMIN_MEMBER, adminMember,
                Reader.ADMIN_OUTSIDE, adminOutside,
                Reader.REMOVED, removed));
        Map<Reader, String> trials = new EnumMap<>(Reader.class);
        Map<Reader, String> compared = new EnumMap<>(Reader.class);
        for (Reader reader : Reader.values()) {
            trials.put(reader, reader == Reader.ADMIN_OUTSIDE ? outsideTrial : memberTrial);
            compared.put(reader, reader == Reader.ADMIN_OUTSIDE ? outsideComparison : memberComparison);
        }
        Map<Reader, String> readyExports = new EnumMap<>(Reader.class);
        readers.forEach((reader, account) -> readyExports.put(reader, Long.toString(readyExport(account))));
        Map<Reader, String> deliveries = new EnumMap<>(Reader.class);
        long admin = instanceAdmin();
        readers.forEach((reader, account) ->
                deliveries.put(reader, delivery(admin, account).toString()));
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
        shared.put("slug", course.getWorkspaceSlug());
        shared.put("reviewId", teamReview.toString());
        shared.put("resultId", teamResult.toString());
        shared.put("problemId", teams.problemOf(teamResult).toString());
        shared.put("feedbackId", teamFeedback.toString());
        // The path carries the marker too, so the list has a control. It holds no contents.
        shared.put("stepId", step(teamResult, "read-" + TEAM, TEAM));
        shared.put("itemId", Long.toString(item));
        shared.put("url", workUrl);
        shared.put("teamProjectId", team.toString());
        shared.put("teamId", team.toString());
        shared.put("versionId", version.toString());
        shared.put("practiceSlug", scenario.practice().getSlug());
        shared.put("groupSlug", group);
        shared.put("kind", "REVIEW");
        // A source key that no capture carried: every reader gets the empty answer or the refusal of the team.
        shared.put("source", UUID.randomUUID().toString());
        // The team's result and problem ids carry no text, so a reader of its metadata, such as coverage, shows them.
        Set<String> teamIds = new TreeSet<>();
        for (UUID result : List.of(teamResult, baseResult)) {
            teamIds.add(result.toString());
            teamIds.add(teams.problemOf(result).toString());
        }
        return new Seeded(
                readers,
                shared,
                readyExports,
                deliveries,
                trials,
                compared,
                twinIds,
                Map.of("feedbackId", twinPage.toString()),
                Map.of("feedbackId", ownFeedback.toString()),
                teamIds,
                List.of(version, baseVersion),
                scenario,
                ws);
    }

    /** A finished trial of the team's {@code version} that {@code requester} started, its report marked for the team. */
    private UUID trial(ReviewIntegrationData.Scenario board, UUID team, UUID version, long requester) {
        UUID review = admissions
                .pending(
                        board,
                        version.toString(),
                        ReviewOrigin.TRIAL,
                        ReviewVersionKind.SUBMITTED_VERSION,
                        ReviewAudience.TEAM,
                        team)
                .review()
                .getId();
        var candidate = new ResultCandidate(
                Objects.requireNonNull(board.practice().getId()),
                Objects.requireNonNull(board.practice().getCurrentVersion().getId()),
                Objects.requireNonNull(board.item().getId()),
                version.toString(),
                null,
                ResultOutcome.MET,
                TEAM,
                TEAM,
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                new HostCoverage(true, null, 1, 0, 0, List.of()),
                List.of());
        jdbc.update("UPDATE review_item SET state = 'TRIED' WHERE review_id = ?", review);
        replica(
                "UPDATE review SET requested_by_id = ?, status = 'COMPLETE', completed_at = now(),"
                        + " report = CAST(? AS jsonb) WHERE id = ?",
                requester,
                json.writeValueAsString(new TrialReport(TrialReport.VERSION, List.of(candidate), null)),
                review);
        return review;
    }

    /**
     * A comparison with one finished trial, on a case that {@code requester} saved from the team's {@code version}. The
     * trial's report is marked for the team. The note is what {@code requester} typed.
     */
    private UUID comparison(
            ReviewIntegrationData.Scenario board, UUID team, UUID version, long requester, String note) {
        long ws = Objects.requireNonNull(board.workspace().getId());
        var item = productItems.require(ws, Objects.requireNonNull(board.item().getId()));
        var pinned = productItems.pin(item, new ItemVersion(version.toString(), null));
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var capture = new CaseAccess.Capture(
                UUID.randomUUID(),
                ws,
                requester,
                item.itemId(),
                version.toString(),
                now,
                now.plus(1, ChronoUnit.HOURS),
                "1".repeat(64),
                new CaseAccess.Dependencies(
                        Objects.requireNonNull(board.practice().getId()),
                        item.kind().value(),
                        CaseAccess.connection(pinned),
                        team,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        Set.of(),
                        Set.of(),
                        List.of()));
        transactions.executeWithoutResult(status -> {
            ownerScope.ofJob(requester);
            cases.insert(capture, note);
        });
        var comparison = UUID.randomUUID();
        replica(
                "UPDATE review SET saved_case_id = ?, request_key = ?, request_digest = ?, checks = checks || '{\"savedTrial\": true}'"
                        + " WHERE id = ?",
                capture.id(),
                TrialComparisonsService.trialKey(comparison, 1),
                "2".repeat(64),
                trial(board, team, version, requester));
        return comparison;
    }

    /** A finished step of the result's review that gave {@code marker} back. */
    private String step(UUID result, String path, String marker) {
        var basis = results.findById(result).orElseThrow();
        return ReviewStepFixtures.store(
                        basis.getWorkspaceId(),
                        data.job(basis),
                        path,
                        ReviewStepStatus.SUCCEEDED,
                        "{\"key\":\"%s\",\"output\":\"%s\"}".formatted(marker, marker))
                .toString();
    }

    /** Puts {@code marker} in every text column of the result and its problem. */
    private void mark(UUID result, String marker) {
        replica(
                "UPDATE result SET summary = ?, explanation = ?,"
                        + " evidence = CASE WHEN evidence IS NULL THEN NULL ELSE replace(evidence::text, 'changed();', ?)::jsonb END"
                        + " WHERE id = ?",
                marker,
                marker,
                marker,
                result);
        replica(
                "UPDATE problem SET summary = ?, explanation = ?, next_step = ?,"
                        + " citations = CASE WHEN citations IS NULL THEN NULL ELSE replace(citations::text, 'changed();', ?)::jsonb END"
                        + " WHERE result_id = ?",
                marker,
                marker,
                marker,
                marker,
                result);
    }

    /**
     * Delivered feedback of a team review to {@code person}, with {@code marker} as its body. A basis row must name the
     * result's person, and a team result names none, so the piece has no basis row.
     */
    private UUID teamFeedback(UUID review, UUID result, long person, String marker) {
        var basis = results.findById(result).orElseThrow();
        UUID id = UUID.randomUUID();
        var at = Timestamp.from(basis.getRecordedAt());
        jdbc.update(
                "INSERT INTO feedback(id, workspace_id, review_id, item_id,item_kind, person_account_id, destination, state, body,"
                        + " checks, created_at, delivered_at)"
                        + " VALUES (?, ?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), ?, 'ON_WORK', 'DELIVERED', ?, '{}'::jsonb, ?, ?)",
                id,
                basis.getWorkspaceId(),
                review,
                basis.getItemId(),
                basis.getItemId(),
                basis.getWorkspaceId(),
                person,
                marker,
                at,
                at);
        return id;
    }

    /** Delivered feedback at {@code destination}, resting on {@code result}, to its person, with {@code marker}. */
    private UUID feedback(UUID review, UUID result, long person, String marker, String destination) {
        var basis = results.findById(result).orElseThrow();
        UUID id = UUID.randomUUID();
        var at = Timestamp.from(basis.getRecordedAt());
        jdbc.update(
                "INSERT INTO feedback(id, workspace_id, review_id, item_id,item_kind, person_account_id, destination, state, body,"
                        + " checks, created_at, delivered_at)"
                        + " VALUES (?, ?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), ?, ?, 'DELIVERED', ?, '{}'::jsonb, ?, ?)",
                id,
                basis.getWorkspaceId(),
                review,
                basis.getItemId(),
                basis.getItemId(),
                basis.getWorkspaceId(),
                person,
                destination,
                marker,
                at,
                at);
        jdbc.update(
                "INSERT INTO text_source(id, workspace_id, feedback_id, result_id, person_account_id, ordinal)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?, 0)",
                basis.getWorkspaceId(),
                id,
                result,
                person);
        return id;
    }

    /**
     * The summary of {@code feedback} as posted on the work. The practice-page card of its review states the problems
     * the feedback rests on, which carry the twin's marker.
     */
    private void postedCopy(UUID feedback) {
        long workspace = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM feedback WHERE id = ?", Long.class, feedback));
        UUID id = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc().update("""
                WITH sample (id,workspace_id,feedback_id,kind,position,state,external_ref,write_started_at,posted_at,write_key) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,'POSTED',?,now(),now(),?)
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                 SELECT id,workspace_id,feedback_id,kind,position FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,external_ref,write_started_at,posted_at,write_key)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,external_ref,write_started_at,posted_at,write_key FROM sample JOIN stored USING(id)
                """, id, workspace, feedback, "canary:" + id, id.toString());
    }

    /** An update that the table's guard trigger refuses: written as a fixture, with the triggers off for it alone. */
    private void replica(String sql, Object... args) {
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update(sql, args);
        });
    }

    /** The result's review, closed at {@code at}, with the result as the observation of its one pair. */
    private UUID closed(UUID result, Instant at) {
        UUID review = Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, result));
        jdbc.update(
                "UPDATE review SET sealed_at = ?, completed_at = ?, status = 'COMPLETE' WHERE id = ?",
                Timestamp.from(at),
                Timestamp.from(at.plusSeconds(60)),
                review);
        assertThat(jdbc.update(
                        "UPDATE review_item SET result_id = ?, state = 'JUDGED' WHERE review_id = ?", result, review))
                .isOne();
        return review;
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
     * quotes a result. It also links their identity, which the practice page needs. The work lookup uses the
     * same pull request's provider URL.
     */
    private String standing(Workspace course, long plain, ReviewIntegrationData.Scenario base) {
        long ws = Objects.requireNonNull(course.getId());
        var work = monitoredPullRequests.of(new ReviewIntegrationData.Scenario(
                course, accounts.findById(plain).orElseThrow(), base.practice(), base.item()));
        var snapshot = productItems.pin(
                productItems.require(ws, Objects.requireNonNull(work.item().getId())), null);
        // A standing quotes only an admitted result, so it goes through admission as a sandbox's would.
        var pending = admissions.pending(
                work, Instant.now(), plain, snapshot.version().value());
        admissions.running(pending, 0);
        UUID review = pending.review().getId();
        doReturn(Optional.of(new ReviewRuntimeSnapshot(List.of(new ReviewJobSnapshot(
                        pending.jobId(),
                        ReviewJobStatus.RUNNING,
                        0,
                        ProcessingStatus.PENDING,
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        null,
                        "canary-standing")))))
                .when(runtime)
                .runtime(ws, review);
        var receipt = store.admit(
                ws, review, pending.jobId(), 0, List.of(admissions.candidate(pending, ResultOutcome.NOT_MET)));
        UUID id = receipt.resultIds().getFirst();
        mark(id, PERSONAL);
        feedback(review, id, plain, TWIN, "ON_WORK");
        return Objects.requireNonNull(snapshot.label().url());
    }

    private void identity(long account) {
        int rows = jdbc.update(
                "INSERT INTO identity(account_id, provider_id, provider_user_key, linked_via)"
                        + " SELECT ?, id, ?, 'MANUAL' FROM identity_provider WHERE type = 'GITHUB' ORDER BY id LIMIT 1",
                account,
                // A provider identity's key is the provider's numeric user id.
                Long.toString(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)));
        assertThat(rows).as("the identity of account %d", account).isOne();
    }

    /** An answer with {@code marker} in the account's main conversation, written as its owner. */
    private void answer(long ws, long account, String marker) {
        transactions.executeWithoutResult(status -> {
            ownerScope.ofJob(account);
            var conversation = conversations.findOrCreateMain(ws, account);
            conversationEntries.append(ws, conversation.getId(), ConversationLedgerFixtures.hephaestus(marker));
        });
    }

    private void join(long ws, UUID team, long account) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?)",
                ws,
                team,
                account,
                Timestamp.from(Instant.now().minusSeconds(86_400)));
    }

    private long instanceAdmin() {
        var admin = new Account("Delivering admin");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        return Objects.requireNonNull(accounts.save(admin).getId());
    }

    /** The account's records, previewed and delivered by an instance admin, so each reader probes their own. */
    private UUID delivery(long admin, long account) {
        var preview = Objects.requireNonNull(client.post()
                .uri("/admin/person-data/preview")
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin))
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
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin))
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
