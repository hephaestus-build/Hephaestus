import { HttpResponse, http } from "msw";
import { exampleWireReference, exampleReference } from "@/stories/integrations/test-data";

import type {
	AccountAiChoice,
	ActivityWork,
	ActivityWorkList,
	AdmittedWorkDetail,
	ConsentStatus,
	IdentityView,
	MentoringPlan,
	HostPairingRequest,
	NotificationPreferences,
	PasskeyStatus,
	ProductFeedbackSharing,
	SlackUserPreferences,
	ConnectionDetail,
	ConnectionSummary,
	ConnectionSyncStatus,
	OutlineCollection,
	SlackMonitoredChannel,
	TeamInfo,
	FeedbackModeRollup,
	GitHubInstallation,
	IntegrationCatalogEntry,
	ModelAssignment,
	PublicActivityWorkspaceSettings,
	Workspace,
	WorkspaceOnboardingLink,
	WorkspaceOnboardingSettings,
	LlmConnection,
	LlmModel,
	LoginProviderView,
	ProductFeedbackDestinations,
	ReleaseStatus,
	WorkspaceProviders,
} from "@/api/types.gen";
import { adminUsageReport, usageReport } from "@/areas/ai-models/admin/usage/fixtures";
import { mockAvailableModels, servedAlone } from "@/areas/ai-models/admin/workspace-llm/fixtures";
import {
	DRAFT_PLAN,
	PLAN_SUMMARIES,
	TIMELINES,
	VERSIONS,
} from "@/areas/mentor/admin/plans/fixtures";
import { OWN_PLAN } from "@/areas/mentor/plans/fixtures";
import { myReports } from "@/areas/operations/product-feedback/fixtures";
import {
	catalogGroup,
	catalogPractice,
	catalogPracticeDefinition,
} from "@/areas/practices/admin/catalog/fixtures";
import { mockDefinitionOptions } from "@/areas/practices/admin/practice-editor/fixtures";
import {
	feedbackSettings,
	practiceSettings,
	reviewBatch,
	reviewSchedule,
	reviewSettings,
} from "@/areas/practices/admin/practices/review/fixtures";
import {
	deliveredByLocationCounts,
	feedbackDecisions,
	feedbackDetail,
	idleReviewQueue,
	practiceGroups,
	practiceReviewOverview,
	practiceReviewTiming,
	reviewFeedback,
	reviewProblems,
	reviewResults,
	resultDetail,
	reviewDetail,
	reviews,
	scannedRepository,
	withheldByReasonCounts,
	workspacePractices,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import {
	COMPLETE_REPORT,
	COMPLETE_REVIEW,
	ITEM_ENTRIES,
	PROBLEM_ENTRIES,
} from "@/areas/reviews/admin/practice-reviews/report/fixtures";
import { mockMemberships, mockTeams } from "@/areas/workspaces/admin/members/fixtures";
import type { Wire } from "@/lib/dates";
import { activityFor } from "@/mocks/fixtures/activity";
import { currentUser, linkedIdentities } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import {
	ada,
	OPEN_WORK,
	PEOPLE,
	peopleOf,
	REPOSITORIES,
	TEAMS,
	WORK_LOG,
	WORKSPACE_WORK_LOG,
} from "@/stories/activity-story-data";
import { issue, pull } from "@/stories/integrations/examples";
import {
	groupStandings,
	OVERVIEW_FIXTURE,
	practiceStandings,
} from "@/stories/practice-profile-story-mock-data";
import {
	ACROSS_WORKSPACE,
	ACROSS_WORKSPACE_TILES,
} from "@/stories/practices-across-the-workspace-story-data";
import { openProfileReviewDetail, profileReviews } from "@/stories/profile-reviews-story-mock-data";
import { minutesAfter, minutesBefore } from "@/stories/story-clock";
import { ConversationFake } from "@/test/conversation-server";

/**
 * The reads of a populated instance and of the workspace `acme`, where the reader is an instance
 * admin and the workspace's admin. The confirm sweep (ADR 0170 § Confirmation) renders each signed-in
 * route against them, so each control that saves on a change is on the page. Each answer puts a known
 * write in the state that triggers it.
 */
export const WORKSPACE = "acme";

/**
 * A workspace that follows a GitLab group: only there the source control page has the choice of the
 * projects to follow. Its other reads are those of `acme`.
 */
export const GITLAB_WORKSPACE = "lrz";

/** A pending request of an MCP client to act for the reader in `acme`. */
export const MCP_REQUEST = "8a1f6c3e-2b47-4d55-9f0e-1c2d3e4f5a6b";
export const PAIRING_REQUEST = "4b8f0c1e-2b47-4d55-9f0e-1c2d3e4f5a6b";

export const WORK_ITEM_DETAIL = {
	history: [],
	item: { id: "901", kind: pull.kind, reference: pull },
	asOf: minutesBefore(1),
	relations: [{ kind: "CLOSES", item: { id: "902", kind: issue.kind, reference: issue } }],
} satisfies AdmittedWorkDetail;

export const MENTORING_PLAN_ID = DRAFT_PLAN.id;
/** One row of each kind: more of them would only repeat the same controls. */
const SWEPT_PLAN: MentoringPlan = {
	...DRAFT_PLAN,
	draft: {
		...DRAFT_PLAN.draft,
		milestones: DRAFT_PLAN.draft.milestones?.slice(0, 2),
		moments: DRAFT_PLAN.draft.moments?.filter(({ key }) => key !== "before-the-talk"),
	},
};

const CREATED = "2026-07-01T00:00:00Z";

function loginProvider(registrationId: string, displayName: string, enabled: boolean) {
	return {
		registrationId,
		displayName,
		type: "oidc",
		use: "SIGN_IN",
		baseUrl: `https://${registrationId}.example.test`,
		redirectUri: `https://app.example.test/login/oauth2/code/${registrationId}`,
		scopes: "openid profile",
		enabled,
		createdAt: CREATED,
		updatedAt: CREATED,
	} satisfies Wire<LoginProviderView>;
}

const connection = {
	id: 1,
	slug: "university-cluster",
	displayName: "University cluster",
	baseUrl: "https://llm.example.test/v1",
	apiProtocol: "openai-completions",
	authMode: "BEARER",
	enabled: true,
	hasApiKey: true,
	apiKeyLast4: "1234",

	createdAt: CREATED,
} satisfies Wire<LlmConnection>;

const model = {
	id: 7,
	slug: "review-model",
	displayName: "Review model",
	connectionDisplayName: connection.displayName,
	connectionId: connection.id,
	createdAt: CREATED,
	dataHandlingTier: "IN_HOUSE",
	limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
	enabled: true,
	readiness: "READY",
	grantedWorkspaceIds: [],
	upstreamModelId: "review-1",
	visibility: "PUBLIC",
} satisfies Wire<LlmModel>;

const release = {
	running: {
		version: "1.2.3",
		channel: "RELEASE",
		environment: "production",
		roles: ["SERVER"],
	},
	status: "NEVER_CHECKED",
	history: [],
} satisfies Wire<ReleaseStatus>;

const destinations = {
	publicRepository: "hephaestus-build/Hephaestus",
	dailyDraftLimit: 50,
	paused: false,
	noticeVersion: 3,
	publicCheck: "INSTALLED",
	privateCheck: "UNSET",
	draftsToday: 4,
	reportsToMove: 0,
	reportIdsToMove: [],
	needsAction: 0,
} satisfies Wire<ProductFeedbackDestinations>;

const installation = {
	installationId: 11,
	accountType: "ORGANIZATION",
	accountLogin: "acme",
	receivedAt: CREATED,
	status: "PENDING",
	waitsFor: "APPROVAL",
	joinsWorkspace: false,
} satisfies Wire<GitHubInstallation>;

/** Instance administration: every page under `/admin`. */
export const instanceHandlers = [
	http.get("*/admin/settings/silent-mode", () =>
		HttpResponse.json({ engaged: false, etag: '"1"' }),
	),
	http.get("*/admin/settings/public-activity", () =>
		HttpResponse.json({ allowed: true, etag: '"1"' }),
	),
	http.get("*/admin/settings/public-usage", () => HttpResponse.json({ allowed: true })),
	http.get("*/admin/release", () => HttpResponse.json(release)),
	http.get("*/admin/configuration-readiness", () => HttpResponse.json([])),
	http.get("*/admin/audit/count", () => HttpResponse.json({ total: 0 })),
	http.get("*/admin/audit", () => HttpResponse.json({ content: [] })),
	http.get("*/admin/config-audit/count", () => HttpResponse.json({ total: 0 })),
	http.get("*/admin/config-audit", () => HttpResponse.json({ content: [] })),
	http.get("*/admin/practice-catalog/definition-options", () =>
		HttpResponse.json(mockDefinitionOptions),
	),
	http.get("*/admin/practice-catalog", () =>
		HttpResponse.json({
			groups: [
				catalogGroup(),
				catalogGroup({
					slug: "retired",
					name: "Retired work",
					position: 1,
					offered: false,
					excluded: true,
				}),
			],
			practices: [
				catalogPractice({ groupSlug: "review-ready-work" }),
				catalogPractice({
					slug: "keep-changes-small",
					groupSlug: "review-ready-work",
					position: 1,
					definition: catalogPracticeDefinition({ name: "Keep changes small" }),
					offered: false,
					excluded: true,
				}),
			],
		}),
	),
	http.get("*/admin/email/status", () =>
		HttpResponse.json({ configured: true, waitingForRetry: 0 }),
	),
	http.get("*/admin/product-feedback/destinations", () => HttpResponse.json(destinations)),
	http.get("*/admin/product-feedback/needs-action", () =>
		HttpResponse.json({ items: [], cleanups: [] }),
	),
	http.get("*/admin/github-installations", () => HttpResponse.json([installation])),
	http.get("*/admin/login-providers/:registrationId/dependent-accounts", () =>
		HttpResponse.json({ count: 12 }),
	),
	http.get("*/admin/login-providers", () =>
		HttpResponse.json([
			loginProvider("github", "GitHub", true),
			loginProvider("keycloak", "University login", false),
		]),
	),
	http.get("*/admin/llm/connections", () =>
		HttpResponse.json([
			connection,
			{ ...connection, id: 2, slug: "spare", displayName: "Spare provider", enabled: false },
		]),
	),
	http.get("*/admin/llm/models", () => HttpResponse.json([model])),
	http.get("*/admin/llm/settings", () =>
		HttpResponse.json({ allowWorkspaceConnections: true, allowedEgressHosts: "" }),
	),
	http.get("*/admin/llm/new-workspace-budget", () =>
		HttpResponse.json({ choice: "LIMIT", monthlyBudgetUsd: 50 }),
	),
	http.get("*/admin/llm/personal", () => HttpResponse.json({ models: [], etag: '"1"' })),
	http.get("*/admin/llm/usage", ({ request }) =>
		HttpResponse.json(
			adminUsageReport(new URL(request.url).searchParams.get("month") ?? "2026-12", []),
		),
	),
	http.get("*/admin/person-data/providers", () => HttpResponse.json([])),
];

/**
 * The reader's account, workspace list and role, which every signed-in page reads. The reader owns
 * `acme`, has a passkey, a Slack identity and a product feedback report, and the instance runs research,
 * so every section of the settings shows its controls. A workspace can start with
 * GitHub, or with the GitLab server where the reader has a linked account.
 */
export const accountHandlers = [
	http.get("*/workspaces", () =>
		HttpResponse.json([
			workspaceListItem(WORKSPACE, {
				displayName: "Acme",
				practicesEnabled: true,
				activitySources: [exampleReference({ provider: "GITHUB", kind: "tool", id: "17" })],
			}),
			workspaceListItem(GITLAB_WORKSPACE, {
				id: 2,
				displayName: "LRZ",
				sites: [],
				workSources: [],
				activitySources: [],
				practicesEnabled: true,
			}),
		]),
	),
	// Before the page's own `*/workspaces/:workspaceSlug`, which matches this path too.
	http.get("*/workspaces/providers", () =>
		HttpResponse.json({
			creationPolicy: "SELF_SERVICE",
			available: [
				{ kind: "GITHUB", setupUrl: "https://github.com/apps/hephaestus/installations/new" },
				{ kind: "GITLAB", setupUrl: "https://gitlab.lrz.de" },
			],
		} satisfies WorkspaceProviders),
	),
	http.get("*/workspaces/:workspaceSlug/members/me", () =>
		HttpResponse.json(ownMembership("OWNER")),
	),
	http.get("*/user/ai-choice", () =>
		HttpResponse.json({
			choice: "IN_HOUSE_ONLY",
			updatedAt: CREATED,
		} satisfies Wire<AccountAiChoice>),
	),
	http.get("*/user/consent", () =>
		HttpResponse.json({
			...currentUser.consent,
			researchOrganization: "Technical University of Munich",
		} satisfies ConsentStatus),
	),
	http.get("*/user/notification-preferences", () =>
		HttpResponse.json({
			productFeedback: false,
			productFeedbackUpdates: true,
			workspaceAlerts: false,
			emailAvailable: true,
			deliveryConfigured: true,
			etag: '"0"',
		} satisfies NotificationPreferences),
	),
	http.get("*/product-feedback/sharing", () =>
		HttpResponse.json({
			filesToGitHub: true,
			publicRepository: "hephaestus-build/Hephaestus",
			githubLogin: "octocat",
			allowPublic: false,
			mention: false,
		} satisfies Wire<ProductFeedbackSharing>),
	),
	http.get("*/product-feedback/mine", () => HttpResponse.json(myReports)),
	http.get("*/user/passkeys", () =>
		HttpResponse.json({
			assuranceEnforced: true,
			protectionEnabled: false,
			recoveryRequired: false,
			instanceAdminRequired: false,
			workspaceAdminRequired: false,
			verified: true,
			credentials: [{ id: "laptop", label: "Laptop" }],
		} satisfies Wire<PasskeyStatus>),
	),
	http.get("*/user/identities", () =>
		HttpResponse.json([
			...linkedIdentities,
			{
				id: 3,
				providerType: "SLACK",
				use: "LINK_ONLY",
				reference: exampleWireReference({
					provider: "SLACK",
					kind: "person",
					id: "U0OCTO",
					title: "Octo in Slack",
				}),
				canDisconnect: true,
				subject: "U0OCTO",
				displayName: "Octo in Slack",
			},
		] satisfies Wire<IdentityView>[]),
	),
	http.get(`*/mcp/oauth/requests/${MCP_REQUEST}`, () =>
		HttpResponse.json({
			id: MCP_REQUEST,
			clientHost: "claude.ai",
			clientName: "Claude Code",
			redirectHost: "127.0.0.1",
			loopbackRedirect: true,
			workspaceSlug: WORKSPACE,
			workspaceName: "Acme",
			scopes: ["practices:read"],
			currentScopes: [],
			passkeyRequired: false,
		}),
	),
	http.get(`*/user/host-pairings/${PAIRING_REQUEST}`, () =>
		HttpResponse.json({
			pairingId: PAIRING_REQUEST,
			clientKind: "FIGMA_PLUGIN",
			deviceLabel: "Maple’s editor",
			createdAt: minutesBefore(1).toISOString(),
			expiresAt: minutesAfter(4).toISOString(),
			codeChoices: ["BCDFGHJK", "LMNPQRST", "VWXZBCDF"],
		} satisfies Wire<HostPairingRequest>),
	),
	http.get("*/user/slack/preferences", () =>
		HttpResponse.json({
			workspaces: [
				{
					workspaceSlug: WORKSPACE,
					workspaceName: "Acme",
					slackTeamId: "T0ACME",
					slackTeamName: "Acme Slack",
					// Off: turning it on writes at once, and turning it off asks first.
					channelMessagesAllowed: false,
					activeMonitoredChannelCount: 2,
					// A given grant, so that the page shows its switch.
					personalContext: { granted: true, termsVersion: 1 },
					removed: false,
					slackAccountConnected: true,
					bindingRevision: "revision-1",
				},
			],
		} satisfies SlackUserPreferences),
	),
];

/** One page of a list in the server's offset paging. */
function page<T>(content: readonly T[]) {
	return { content, page: 0, size: 25, totalElements: content.length, totalPages: 1 };
}

const workspace = {
	id: 1,
	workspaceSlug: WORKSPACE,
	workspaceAddress: `https://hephaestus.build/w/${WORKSPACE}`,
	displayName: "Acme",
	accountLogin: WORKSPACE,
	hasScmIdentity: true,
	ownActivitySources: [ada.reference.origin.sourceKey],
	hasRoster: true,
	createdAt: CREATED,
	updatedAt: CREATED,
	status: "ACTIVE",
	practicesEnabled: true,
	practiceReviewEventEnabled: true,
	practiceReviewRequestEnabled: true,
	boardReviewsEnabled: false,
	publicActivityEnabled: true,
} satisfies Wire<Workspace>;

const integrations = [
	{
		kind: "GITHUB",
		displayName: "GitHub",
		reference: exampleWireReference({ provider: "GITHUB", kind: "tool", title: "GitHub", id: "1" }),
		nextAction: "SYNC",
		managedAtProvider: true,
		credentialsStored: false,
		connectionId: 1,
		connectionState: "ACTIVE",
	},
	{
		kind: "SLACK",
		displayName: "Slack",
		reference: exampleWireReference({ provider: "SLACK", kind: "tool", title: "Slack", id: "2" }),
		nextAction: "SYNC",
		managedAtProvider: false,
		credentialsStored: true,
		connectionId: 2,
		connectionState: "ACTIVE",
	},
	{
		kind: "OUTLINE",
		displayName: "Outline",
		reference: exampleWireReference({
			provider: "OUTLINE",
			kind: "tool",
			title: "Outline",
			id: "3",
		}),
		nextAction: "SYNC",
		managedAtProvider: false,
		credentialsStored: true,
		connectionId: 3,
		connectionState: "ACTIVE",
	},
] satisfies Wire<IntegrationCatalogEntry>[];

const gitLabWorkspace = {
	...workspace,
	id: 2,
	workspaceSlug: GITLAB_WORKSPACE,
	workspaceAddress: `https://hephaestus.build/w/${GITLAB_WORKSPACE}`,
	displayName: "LRZ",
	accountLogin: GITLAB_WORKSPACE,
	providerType: "GITLAB",
	kind: "GITLAB",
	serverUrl: "https://gitlab.lrz.de",
} satisfies Wire<Workspace>;

const gitLabIntegrations = integrations.map((entry) =>
	entry.kind === "GITHUB"
		? {
				...entry,
				reference: exampleWireReference({
					provider: "GITLAB",
					kind: "tool",
					title: "GitLab",
					id: "1",
				}),
				kind: "GITLAB",
				displayName: "GitLab",
				managedAtProvider: false,
				credentialsStored: true,
			}
		: entry,
);

const INTEGRATION_FAMILY: Record<string, string> = {
	SLACK: "MESSAGING",
	OUTLINE: "DOCUMENTATION",
};

const connections = integrations.map(
	({ kind, displayName, connectionId, connectionState, reference }) =>
		({
			id: connectionId,
			reference,
			kind,
			family: INTEGRATION_FAMILY[kind] ?? "SCM",
			displayName,
			state: connectionState,
			createdAt: CREATED,
			updatedAt: CREATED,
			etag: '"1"',
		}) satisfies Wire<ConnectionSummary>,
);

const appRepository = {
	id: 300,
	reference: exampleWireReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "300",
		path: "acme/app",
		title: "app",
		url: "https://github.com/acme/app",
	}),
	name: "app",
	nameWithOwner: "acme/app",
	htmlUrl: "https://github.com/acme/app",
	hiddenFromContributions: false,
};
const bugLabel = {
	id: 9,
	reference: exampleWireReference({ provider: "GITHUB", kind: "scm.label", id: "9", title: "bug" }),
	name: "bug",
	color: "d73a4a",
	repository: appRepository,
};
const teams: TeamInfo[] = mockTeams.map((team, index) =>
	index === 0
		? { ...team, repositories: [{ ...appRepository, labels: [bugLabel] }], labels: [] }
		: team,
);

const slackChannels = [
	{
		id: "s1",
		slackChannelId: "C0DEV",
		slackTeamId: "T0ACME",
		reference: exampleWireReference({
			provider: "SLACK",
			kind: "chat.channel",
			id: "C0DEV",
			nativeLabel: "#dev",
			title: "dev",
		}),
		consentState: "ACTIVE",
		consentAnnouncedAt: CREATED,
		createdAt: CREATED,
	},
	{
		id: "s2",
		slackChannelId: "C0OPS",
		slackTeamId: "T0ACME",
		reference: exampleWireReference({
			provider: "SLACK",
			kind: "chat.channel",
			id: "C0OPS",
			nativeLabel: "#ops",
			title: "ops",
		}),
		consentState: "PAUSED",
		consentAnnouncedAt: CREATED,
		createdAt: CREATED,
	},
] satisfies Wire<SlackMonitoredChannel>[];

const outlineCollections = [
	{
		id: "o1",
		collectionId: "col-1",
		urlId: "handbook",
		reference: exampleWireReference({
			provider: "OUTLINE",
			kind: "docs.collection",
			id: "col-1",
			title: "Handbook",
		}),
		description: null,
		color: null,
		icon: null,
		documentCount: 12,
		documentsUpstream: 12,
		exportsSkippedForBudget: null,
		lastSyncError: null,
		lastSyncedAt: CREATED,
		state: "ENABLED",
		syncStatus: "COMPLETE",
		createdAt: CREATED,
	},
	{
		id: "o2",
		collectionId: "col-2",
		urlId: "archive",
		reference: exampleWireReference({
			provider: "OUTLINE",
			kind: "docs.collection",
			id: "col-2",
			title: "Archive",
		}),
		description: null,
		color: null,
		icon: null,
		documentCount: 3,
		documentsUpstream: 3,
		exportsSkippedForBudget: null,
		lastSyncError: null,
		lastSyncedAt: CREATED,
		state: "PAUSED",
		syncStatus: "COMPLETE",
		createdAt: CREATED,
	},
] satisfies Wire<OutlineCollection>[];

function assignment(purpose: ModelAssignment["purpose"], instanceModelId: number) {
	return {
		purpose,
		dataHandlingTier: "IN_HOUSE",
		instanceModelId,
		enabled: true,
		ready: true,
		timeoutSeconds: 600,
		servedTiers: servedAlone(purpose, "IN_HOUSE"),
	} satisfies ModelAssignment;
}

// `query` cuts its result at 100 entries, and the review settings page gives each practice a row of
// controls. The sweep leaves out errors-carry-context, whose row only repeats the group of
// thin-controllers and the mode of product-language, so that page fits and every kind of row stays.
const sweptPractices = workspacePractices.filter(
	(practice) => practice.slug !== "errors-carry-context",
);

const feedbackModes = {
	defaultMode: "AUTOMATIC",
	defaultModeChosen: true,
	defaultWorkCopyEnabled: false,
	automatic: 2,
	automaticWorkCopyOff: 0,
	onRequest: 1,
	off: 0,
} satisfies FeedbackModeRollup;

const onboarding = {
	enabled: true,
	requiredConnectionIds: [],
	revision: 1,
} satisfies WorkspaceOnboardingSettings;

const publicActivity = {
	enabled: true,
	allowSearchEngines: false,
	contributorsWithoutAccount: false,
} satisfies PublicActivityWorkspaceSettings;

const people = peopleOf(PEOPLE);

/** The answer that the text to copy is made from: opening the dialog reads it. */
function wholeRange(content: ActivityWork[]): ActivityWorkList {
	return { content, coverage: people.coverage, from: people.from, to: people.to, tooLong: false };
}

export const ownActivity = activityFor(ada, people.from, people.to);

/**
 * The workspace `acme`, its administration and the reader's own pages in it. The conversation has an
 * answer that the reader has not read, so opening the conversation records a read.
 */
export function workspaceHandlers() {
	const conversations = [WORKSPACE, GITLAB_WORKSPACE].map((slug) => {
		const conversation = new ConversationFake(slug);
		conversation.add({ kind: "USER", text: "How do I keep a pull request small?" });
		conversation.add({ kind: "ANSWER", text: "Split it by the reason each change is needed." });
		return conversation;
	});
	const gitLab = (slug: unknown) => slug === GITLAB_WORKSPACE;
	return [
		...conversations.flatMap((conversation) => conversation.handlers()),
		http.get("*/workspaces/:workspaceSlug", ({ params }) =>
			HttpResponse.json(gitLab(params.workspaceSlug) ? gitLabWorkspace : workspace),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", ({ params }) =>
			HttpResponse.json(gitLab(params.workspaceSlug) ? gitLabIntegrations : integrations),
		),
		// All projects: choosing only the listed ones saves at once, and widening asks first.
		http.get("*/workspaces/:workspaceSlug/repositories/selection", () =>
			HttpResponse.json({ repositorySelection: "ALL" }),
		),
		http.get("*/workspaces/:workspaceSlug/repositories/stopped", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId", ({ params }) =>
			HttpResponse.json({
				id: Number(params.connectionId),
				reference: exampleWireReference({
					provider: "GITLAB",
					kind: "tool",
					title: "GitLab",
					id: "1",
				}),
				kind: "GITLAB",
				family: "SCM",
				displayName: "GitLab",
				state: "ACTIVE",
				createdAt: CREATED,
				updatedAt: CREATED,
				etag: '"1"',
			} satisfies Wire<ConnectionDetail>),
		),
		http.get("*/workspaces/:workspaceSlug/connections", () => HttpResponse.json(connections)),
		http.get("*/workspaces/:workspaceSlug/repositories", () => HttpResponse.json(["acme/app"])),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/sync", ({ params }) =>
			HttpResponse.json({
				connectionId: Number(params.connectionId),
				connectionState: "ACTIVE",
				reference: integrations.find((entry) => entry.connectionId === Number(params.connectionId))
					?.reference ?? { availability: "UNAVAILABLE" },
				health: "HEALTHY",
				kind:
					integrations.find(({ connectionId }) => connectionId === Number(params.connectionId))
						?.kind ?? "GITHUB",
				backfillSupported: false,
				freshness: "NEVER",
				resourceCounts: { errored: 0, pending: 0, stale: 0, total: 2 },
			} satisfies Wire<ConnectionSyncStatus>),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/sync/resources", () =>
			HttpResponse.json([]),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/sync/jobs", () =>
			HttpResponse.json(page([])),
		),
		http.get("*/workspaces/:workspaceSlug/slack/scopes", () =>
			HttpResponse.json({ missingScopes: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/slack/channels", () => HttpResponse.json(slackChannels)),
		http.get("*/workspaces/:workspaceSlug/slack/channels/opt-outs", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/slack/channels/candidates", () =>
			HttpResponse.json([
				{
					slackChannelId: "C0NEW",
					reference: exampleWireReference({
						provider: "SLACK",
						kind: "chat.channel",
						id: "C0NEW",
						nativeLabel: "#design",
						title: "design",
					}),
					member: true,
				},
			]),
		),
		http.get("*/workspaces/:workspaceSlug/outline/collections", () =>
			HttpResponse.json(outlineCollections),
		),
		http.get("*/workspaces/:workspaceSlug/outline/collections/candidates", () =>
			HttpResponse.json([]),
		),
		http.get("*/workspaces/:workspaceSlug/connections/outline/api-key", () =>
			HttpResponse.json({ accepted: true, last4: "abcd", name: "Hephaestus" }),
		),
		http.get("*/workspaces/:workspaceSlug/practice-catalog/adoption", () =>
			HttpResponse.json([
				{
					slug: "keep-changes-small",
					name: "Keep changes small",
					kind: "scm.pull_request",
					groupSlug: "review-ready-work",
					groupName: "Packaging work for review",
					availability: "AVAILABLE",
				},
			]),
		),
		http.get("*/workspaces/:workspaceSlug/members/join-link", () =>
			HttpResponse.json({ available: false }),
		),
		http.get("*/workspaces/:workspaceSlug/members", () => HttpResponse.json(page(mockMemberships))),
		http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json(teams)),
		http.get("*/workspaces/:workspaceSlug/config-audit/count", () =>
			HttpResponse.json({ total: 0 }),
		),
		http.get("*/workspaces/:workspaceSlug/config-audit", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/:workspaceSlug/public-activity", () =>
			HttpResponse.json(publicActivity),
		),
		http.get("*/workspaces/:workspaceSlug/activity/hidden-contributors", () =>
			HttpResponse.json([]),
		),
		http.get("*/workspaces/:workspaceSlug/onboarding/settings", () =>
			HttpResponse.json(onboarding),
		),
		http.get("*/workspaces/:workspaceSlug/onboarding/settings/links", () =>
			HttpResponse.json([
				{
					connectionId: 1,
					displayName: "GitHub",
					reference: exampleReference({
						provider: "GITHUB",
						kind: "tool",
						title: "GitHub",
						id: "1",
					}),
					providerType: "GITHUB",
					available: true,
					linked: true,
					required: false,
				},
			] satisfies WorkspaceOnboardingLink[]),
		),
		http.get("*/workspaces/:workspaceSlug/model-assignments", () =>
			HttpResponse.json([assignment("PRACTICE_REVIEW", 20), assignment("CONVERSATION", 20)]),
		),
		http.get("*/workspaces/:workspaceSlug/llm/settings", () =>
			HttpResponse.json({ ownProviderAllowed: true }),
		),
		http.get("*/workspaces/:workspaceSlug/llm/available-models", () =>
			HttpResponse.json(mockAvailableModels),
		),
		http.get("*/workspaces/:workspaceSlug/llm/connections", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/llm/usage", () => HttpResponse.json(usageReport())),
		http.get("*/workspaces/:workspaceSlug/practice-drafts/proposals", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/practices", () => HttpResponse.json(sweptPractices)),
		http.get("*/workspaces/:workspaceSlug/practice-groups", () =>
			HttpResponse.json(practiceGroups),
		),
		http.get("*/workspaces/:workspaceSlug/practices/releases", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/practices/definition-options", () =>
			HttpResponse.json(mockDefinitionOptions),
		),
		http.get("*/workspaces/:workspaceSlug/practices/feedback-modes", () =>
			HttpResponse.json(feedbackModes),
		),
		http.get("*/workspaces/:workspaceSlug/admin/review-settings", () =>
			HttpResponse.json(reviewSettings()),
		),
		http.get("*/workspaces/:workspaceSlug/feedback-settings", () =>
			HttpResponse.json(feedbackSettings()),
		),
		http.get("*/workspaces/:workspaceSlug/practice-settings", () =>
			HttpResponse.json(practiceSettings()),
		),
		http.get("*/workspaces/:workspaceSlug/practices/review-schedules", () =>
			HttpResponse.json([reviewSchedule()]),
		),
		http.get("*/workspaces/:workspaceSlug/practices/review-batches", () =>
			HttpResponse.json(page([reviewBatch()])),
		),
		http.get("*/workspaces/:workspaceSlug/practices/items", () =>
			HttpResponse.json(page([scannedRepository])),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/locations", () =>
			HttpResponse.json(deliveredByLocationCounts),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/reasons", () =>
			HttpResponse.json(withheldByReasonCounts),
		),
		http.get(
			"*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId/decisions",
			({ params }) => HttpResponse.json(feedbackDecisions(String(params.feedbackId))),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId", ({ params }) =>
			HttpResponse.json(feedbackDetail(String(params.feedbackId))),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/results/:resultId", ({ params }) =>
			HttpResponse.json(resultDetail(String(params.resultId))),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback", () =>
			HttpResponse.json(page(reviewFeedback)),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/overview", () =>
			HttpResponse.json(practiceReviewOverview),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/timing", () =>
			HttpResponse.json(practiceReviewTiming),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/queue", () =>
			HttpResponse.json(idleReviewQueue),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/results", () =>
			HttpResponse.json(page(reviewResults)),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/problems", () =>
			HttpResponse.json(page(reviewProblems)),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/tab-counts", () =>
			HttpResponse.json({
				reviews: reviews.length,
				results: reviewResults.length,
				problems: reviewProblems.length,
				feedback: reviewFeedback.length,
			}),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews", () =>
			HttpResponse.json(page(reviews)),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId/report", () =>
			HttpResponse.json(COMPLETE_REPORT),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId/report/items", () =>
			HttpResponse.json({ content: ITEM_ENTRIES }),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId/report/problems", () =>
			HttpResponse.json({ content: PROBLEM_ENTRIES }),
		),
		http.get(`*/workspaces/:workspaceSlug/practices/reviews/${COMPLETE_REVIEW.id}`, () =>
			HttpResponse.json(COMPLETE_REVIEW),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId", ({ params }) =>
			HttpResponse.json(reviewDetail(String(params.reviewId))),
		),
		http.get("*/workspaces/:workspaceSlug/practices/items/:itemId/reviews", () =>
			HttpResponse.json(page(profileReviews)),
		),
		http.get(`*/workspaces/${WORKSPACE}/mentoring-plans`, () =>
			HttpResponse.json([{ ...OWN_PLAN, contactName: "Ada Lovelace", youAreContact: true }]),
		),
		http.get(`*/workspaces/${WORKSPACE}/admin/mentoring-plans`, () =>
			HttpResponse.json(PLAN_SUMMARIES),
		),
		http.get(`*/workspaces/${WORKSPACE}/admin/mentoring-plans/${MENTORING_PLAN_ID}`, () =>
			HttpResponse.json(SWEPT_PLAN),
		),
		http.get(`*/workspaces/${WORKSPACE}/admin/mentoring-plans/${MENTORING_PLAN_ID}/preview`, () =>
			HttpResponse.json({ revision: DRAFT_PLAN.revision, problems: [], timelines: TIMELINES }),
		),
		http.get(`*/workspaces/${WORKSPACE}/admin/mentoring-plans/${MENTORING_PLAN_ID}/versions`, () =>
			HttpResponse.json(VERSIONS),
		),
		http.get("*/workspaces/:workspaceSlug/activity/me/work", () =>
			HttpResponse.json({ content: WORK_LOG }),
		),
		http.get("*/workspaces/:workspaceSlug/activity/me/work/list", () =>
			HttpResponse.json(wholeRange(WORK_LOG)),
		),
		http.get("*/workspaces/:workspaceSlug/activity/me", () => HttpResponse.json(ownActivity)),
		http.get("*/workspaces/:workspaceSlug/activity/me/open-work", () =>
			HttpResponse.json(OPEN_WORK),
		),
		http.get("*/workspaces/:workspaceSlug/activity/people", () => HttpResponse.json(people)),
		http.get("*/workspaces/:workspaceSlug/work/items/101", () =>
			HttpResponse.json({ ...WORK_ITEM_DETAIL, item: { ...WORK_ITEM_DETAIL.item, id: "101" } }),
		),
		http.get(`*/workspaces/:workspaceSlug/work/items/${WORK_ITEM_DETAIL.item.id}`, () =>
			HttpResponse.json(WORK_ITEM_DETAIL),
		),
		http.get("*/workspaces/:workspaceSlug/activity/work", () =>
			HttpResponse.json({ content: WORKSPACE_WORK_LOG }),
		),
		http.get("*/workspaces/:workspaceSlug/activity/work/list", () =>
			HttpResponse.json(wholeRange(WORKSPACE_WORK_LOG)),
		),
		http.get("*/workspaces/:workspaceSlug/activity/facets", () =>
			HttpResponse.json({ repositories: REPOSITORIES, teams: TEAMS }),
		),
		http.get("*/workspaces/:workspaceSlug/practice-profile/overview", () =>
			HttpResponse.json(OVERVIEW_FIXTURE),
		),
		http.get("*/workspaces/:workspaceSlug/my-reviews", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/:workspaceSlug/practices/standings", () =>
			HttpResponse.json(practiceStandings),
		),
		http.get("*/workspaces/:workspaceSlug/practice-groups/standings", () =>
			HttpResponse.json(Object.values(groupStandings)),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviewed", () =>
			HttpResponse.json([
				{
					slug: "explain-the-change",
					name: "Explain the change",
					whyItMatters: "Readers need context.",
					whatGoodLooksLike: null,
					group: null,
				},
			]),
		),
		http.get("*/workspaces/:workspaceSlug/practices/explain-the-change/guidance", () =>
			HttpResponse.json({ practiceSlug: "explain-the-change", guide: null, visual: null }),
		),
		http.get("*/workspaces/:workspaceSlug/practice-profile/reviews/:reviewId", () =>
			HttpResponse.json(openProfileReviewDetail),
		),
		http.get("*/workspaces/:workspaceSlug/practices/results/:resultId/evidence/HEADER", () =>
			HttpResponse.json({ kind: "UNAVAILABLE" }),
		),
		http.get("*/workspaces/:workspaceSlug/activity/people/1/work/list", () =>
			HttpResponse.json(wholeRange(WORK_LOG)),
		),
		http.get("*/workspaces/:workspaceSlug/activity/people/1/work", () =>
			HttpResponse.json({ content: WORK_LOG }),
		),
		http.get("*/workspaces/:workspaceSlug/activity/people/1", () =>
			HttpResponse.json({
				person: ada,
				kind: "PERSON",
				counts: people.people[0]?.counts,
				from: people.from,
				to: people.to,
				actionSeries: { days: [], weeks: [] },
				weeks: [],
				repositories: [],
				breakdown: {
					pullRequestsClosed: 0,
					approvals: 2,
					changeRequests: 1,
					commentReviews: 0,
					discussionComments: 4,
					codeComments: 0,
					issuesClosed: 0,
				},
			}),
		),
		http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () =>
			HttpResponse.json([]),
		),
		http.get("*/workspaces/:workspaceSlug/practices/workspace-overview", () =>
			HttpResponse.json(ACROSS_WORKSPACE),
		),
		http.get("*/workspaces/:workspaceSlug/practices/tiles", () =>
			HttpResponse.json(ACROSS_WORKSPACE_TILES),
		),
		http.get("*/user/personal-goal", () =>
			HttpResponse.json({ revision: 1, words: "Keep my pull requests small" }),
		),
	];
}
