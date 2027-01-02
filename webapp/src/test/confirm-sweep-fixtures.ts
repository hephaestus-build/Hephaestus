import { HttpResponse, http } from "msw";
import { exampleWireReference, exampleReference } from "@/stories/integrations/test-data";

import type {
	AccountAiChoice,
	Person,
	AdmittedWorkDetail,
	ConsentStatus,
	IdentityView,
	MentoringPlan,
	Profile,
	HostPairingRequest,
	NotificationPreferences,
	PasskeyStatus,
	ProductFeedbackSharing,
	SlackUserPreferences,
	ConnectionDetail,
	ConnectionChannel,
	ConnectionSummary,
	ConnectionRepositoryList,
	ConnectionSyncStatus,
	ConnectionCollection,
	FeedbackModeRollup,
	IntegrationCatalogEntry,
	ModelAssignment,
	Workspace,
	WorkspaceOnboardingLink,
	WorkspaceOnboardingSettings,
	LlmConnection,
	LlmModel,
	LoginProviderView,
	ProductFeedbackDestinations,
	ReleaseStatus,
	RunEvent,
	RunSummary,
	InstanceTools,
	WorkCounts,
	WorkItemRow,
} from "@/api/types.gen";
import { mockAvailableModels, servedAlone } from "@/areas/ai/models/admin/workspace-llm/fixtures";
import {
	adminUsageReport,
	organizationUsageReport,
	usageReport,
} from "@/areas/ai/usage/admin/fixtures";
import {
	catalogGroup,
	catalogPractice,
	catalogPracticeDefinition,
} from "@/areas/learning/catalog/admin/fixtures";
import {
	feedbackSettings,
	practiceSettings,
	reviewBatch,
	reviewSchedule,
	reviewSettings,
} from "@/areas/learning/catalog/adoption/admin/review/fixtures";
import { mockDefinitionOptions } from "@/areas/learning/material/admin/fixtures";
import {
	catalogItems,
	entryByKey,
	entryVersions,
	entryVersionTexts,
	managedEntries,
	offeredPractice,
	practiceText,
	releases,
} from "@/areas/learning/material/manage/learning-fixtures";
import {
	DRAFT_PLAN,
	PLAN_SUMMARIES,
	TIMELINES,
	VERSIONS,
} from "@/areas/mentoring/plans/admin/fixtures";
import { OWN_PLAN } from "@/areas/mentoring/plans/fixtures";
import { myReports } from "@/areas/operations/productfeedback/fixtures";
import {
	mockMemberships,
	mockTeams,
} from "@/areas/organizations/membership/admin/members/fixtures";
import {
	deliveredByLocationCounts,
	feedbackDetail,
	idleReviewQueue,
	monitoredRepository,
	practiceGroups,
	practiceReviewOverview,
	practiceReviewTiming,
	reviewFeedback,
	reviewProblems,
	reviewChecks,
	checkDetail,
	reviewDetail,
	reviews,
	withheldByReasonCounts,
	workspacePractices,
} from "@/areas/reviews/runs/admin/fixtures";
import workflow from "@/areas/reviews/workflows/admin/closed-issue.fixture.json";
import type { Wire } from "@/lib/dates";
import { currentUser, linkedIdentities } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { ada, bob } from "@/stories/activity-story-data";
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
import { connectionsOf } from "@/test/connections";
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
export const LEARNING_ENTRY_KEY = "keep-each-commit-to-one-logical-change";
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

/** Instance administration: every page under `/admin`. */
export const instanceHandlers = [
	http.get("*/admin/installation-apps", () =>
		HttpResponse.json([
			{
				id: "f1653b3d-a2f4-4df2-af93-28bcfbd2b1ad",
				kind: "SLACK",
				serverUrl: "https://slack.com",
				clientId: "test-client",
				enabled: true,
				allowed: false,
			},
		]),
	),
	http.get("*/admin/integration-apps", () => HttpResponse.json({ apps: [], providers: [] })),
	http.get("*/admin/settings/silent-mode", () =>
		HttpResponse.json({ engaged: false, etag: '"1"' }),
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
			adminUsageReport(new URL(request.url).searchParams.get("month") ?? "2026-12"),
		),
	),
	http.get("*/admin/llm/organization-usage", ({ request }) =>
		HttpResponse.json(
			organizationUsageReport(new URL(request.url).searchParams.get("month") ?? "2026-12", []),
		),
	),
	http.get("*/admin/llm/organization-budget", () =>
		HttpResponse.json({
			confirmedCostUsd: 0,
			unmeasured: { calls: 0, upperBoundUsd: 0 },
			unknown: false,
			paused: false,
			resetsAt: "2027-01-01T00:00:00Z",
		}),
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
	http.get("*/api/tools", () =>
		HttpResponse.json({
			creationPolicy: "SELF_SERVICE",
			available: [
				{ kind: "GITHUB", setupUrl: "https://github.com/apps/hephaestus/installations/new" },
				{ kind: "GITLAB", setupUrl: "https://gitlab.lrz.de" },
			],
		} satisfies InstanceTools),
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
				serverId: 14,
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
					directMessagesAllowed: true,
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
} satisfies Wire<Workspace>;

const integrations = [
	{
		kind: "GITHUB",
		displayName: "GitHub",
		severalConnections: true,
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
		severalConnections: false,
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
		severalConnections: false,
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

const INTEGRATION_FAMILY: Record<string, ConnectionSummary["family"]> = {
	SLACK: "MESSAGING",
	OUTLINE: "DOCUMENTATION",
};

const connections = (gitLab: boolean) =>
	connectionsOf(gitLab ? gitLabIntegrations : integrations).map((source) => ({
		...source,
		family: INTEGRATION_FAMILY[source.kind] ?? "SCM",
	}));

const slackChannel = {
	nativeId: "C0DEV",
	channelId: "s1",
	name: "dev",
	reference: exampleWireReference({
		provider: "SLACK",
		kind: "chat.channel",
		id: "C0DEV",
		nativeLabel: "#dev",
		title: "dev",
	}),
	state: "reading",
	consent: "active",
	consentAnnouncedAt: CREATED,
	archived: false,
	readersNotice: "not_posted",
	can: ["pause", "post_readers_notice", "end"],
	version: "s1.1",
} satisfies Wire<ConnectionChannel>;

const slackChannels = [
	slackChannel,
	{
		...slackChannel,
		nativeId: "C0OPS",
		channelId: "s2",
		name: "ops",
		reference: exampleWireReference({
			provider: "SLACK",
			kind: "chat.channel",
			id: "C0OPS",
			nativeLabel: "#ops",
			title: "ops",
		}),
		state: "paused",
		consent: "paused",
		can: ["resume", "end"],
		version: "s2.1",
	},
] satisfies Wire<ConnectionChannel>[];

const outlineCollections = [
	{
		collectionId: "1",
		nativeId: "col-1",
		name: "Handbook",
		state: "reading",
		version: "1",
		can: ["pause", "end"],
		updatedAt: CREATED,
	},
	{
		collectionId: "2",
		nativeId: "col-2",
		name: "Archive",
		state: "paused",
		version: "1",
		can: ["resume", "end"],
		updatedAt: CREATED,
	},
] satisfies Wire<ConnectionCollection>[];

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

export const DIRECTORY_PERSON = {
	key: "person.ada",
	name: "Ada Lovelace",
	accounts: [{ key: "account.ada", automated: false, reference: ada.reference }],
} satisfies Person;

export const directoryHandlers = [
	http.get("*/workspaces/:workspaceSlug/tools", () => HttpResponse.json([])),
	http.get("*/workspaces/:workspaceSlug/people", () =>
		HttpResponse.json({ content: [DIRECTORY_PERSON] }),
	),
	http.get(`*/workspaces/:workspaceSlug/people/${DIRECTORY_PERSON.key}`, () =>
		HttpResponse.json(DIRECTORY_PERSON),
	),
];

/** Work of another person that waits for the reader. */
const WORK_OF_BOB = {
	id: "102",
	type: "github.pull_request",
	reference: { ...pull, title: "Show open work on the Activity page" },
	status: "review",
	people: [
		{ role: "author", person: { key: "member.2", name: "Bob Brenner", account: bob.reference } },
	],
	waitingSince: minutesBefore(90),
} satisfies WorkItemRow;

const NO_WORK_OVERVIEW = {
	asOf: minutesBefore(1),
	from: minutesBefore(60 * 24 * 30),
	to: minutesBefore(1),
	tools: [],
	query: "",
	items: { content: [] },
};

/** One group of the table of Work, which starts closed over its latest work. */
const WORK_COUNTS = {
	asOf: minutesBefore(1),
	groups: [
		{
			by: { type: WORK_OF_BOB.type },
			query: `type=${WORK_OF_BOB.type}`,
			count: 4,
			latest: [
				{
					id: "103",
					type: WORK_OF_BOB.type,
					reference: { ...pull, title: "Group the timeline by the work it happened on" },
					at: minutesBefore(30),
				},
			],
		},
	],
	moreGroups: false,
	incomplete: [],
} satisfies WorkCounts;

const RUN_REVIEW = reviewDetail();

/** The review with a workflow run, the run, and the workflow of the run. */
export const RUN_ADDRESS = {
	review: RUN_REVIEW.id,
	run: "9449e7ad-c954-4f34-8397-0ec7575a92bd",
	workflow: "default",
};

const runSummary = {
	run: RUN_ADDRESS.run,
	kind: "review",
	reviewId: RUN_ADDRESS.review,
	workflow: RUN_ADDRESS.workflow,
	version: "420",
	state: "finished",
	queuedAt: minutesBefore(12),
	startedAt: minutesBefore(12),
	lastProgressAt: minutesBefore(11),
	endedAt: minutesBefore(11),
	position: 2,
	attempts: 1,
	costUsd: 0.03,
} satisfies RunSummary;

const runEvents: RunEvent[] = [
	{
		position: 1,
		kind: "progress",
		operation: "read",
		node: "source",
		path: ["source", "0"],
		at: minutesBefore(11),
		state: "finished",
		attempts: [],
		ids: [],
		sourcePath: [],
		detailId: "read-one",
		attempt: 1,
	},
	{ position: 2, kind: "end", state: "finished", path: [], attempts: [], ids: [], sourcePath: [] },
];

const workflowView = {
	workflow: RUN_ADDRESS.workflow,
	state: "ready",
	active: "420",
	draft: "429",
	draftRevision: 1,
	version: "429",
	files: { "workflow.ts": workflow.source },
	practices: { "explain-the-change": "72" },
	versions: [
		{ id: "420", version: 7, runnable: true, createdAt: minutesBefore(600) },
		{ id: "429", version: 8, runnable: true, createdAt: minutesBefore(60) },
	],
	setting: {
		workflow: RUN_ADDRESS.workflow,
		mode: "manual",
		revision: 0,
		requireRepair: false,
		cases: [],
	},
	history: [],
	graph: workflow,
};

const savedCase = {
	caseRef: "5d0a3f0e-58c5-4a40-9c57-3f6a4d1f2c11",
	itemId: "101",
	itemVersion: "7",
	capturedAt: minutesBefore(90),
	expiresAt: minutesAfter(600),
	limitations: [],
	expected: null,
	reference: exampleWireReference({
		provider: "GITHUB",
		kind: "github.pull_request",
		id: "42",
		title: "Retry a timed out payment",
		path: "acme/app",
	}),
};

/** The reader's own reads of the review with a run. Another review has no run that the reader may see. */
const ownTrace = {
	review: RUN_REVIEW,
	item: RUN_REVIEW.item,
	live: RUN_REVIEW.live,
	events: [],
	checks: [],
	runs: [runSummary],
	outcomes: [],
};

const stepDetail = { state: "available", value: "Read README.md, lines 3–9." };

/** The workflow runs, the workflows and the mentor's activity of the workspace `acme`. */
function runtimeHandlers() {
	const ownRun = `*/workspaces/${WORKSPACE}/my-reviews/${RUN_ADDRESS.review}/runs/${RUN_ADDRESS.run}`;
	const run = `*/workspaces/${WORKSPACE}/runs/${RUN_ADDRESS.run}`;
	return [
		http.get(`*/workspaces/${WORKSPACE}/runs`, () =>
			HttpResponse.json({ page: 0, totalPages: 1, totalElements: 1, content: [runSummary] }),
		),
		http.get(`${run}/events`, () => HttpResponse.json({ content: runEvents })),
		http.get(`${run}/steps/:path`, () => HttpResponse.json(stepDetail)),
		http.get(`${run}/evidence/:id`, () => HttpResponse.json({ state: "unavailable" })),
		http.get(`*/workspaces/${WORKSPACE}/my-reviews/:reviewId`, ({ params }) =>
			params.reviewId === RUN_ADDRESS.review
				? HttpResponse.json(ownTrace)
				: new HttpResponse(null, { status: 404 }),
		),
		http.get(`${ownRun}/page`, () =>
			HttpResponse.json({
				canStop: false,
				availability: "available",
				graph: { name: workflow.name, sequence: workflow.sequence },
			}),
		),
		http.get(`${ownRun}/events`, () => HttpResponse.json({ content: runEvents })),
		http.get(`${ownRun}/steps/:path`, () => HttpResponse.json(stepDetail)),
		http.get(`*/workspaces/${WORKSPACE}/calibration/workflows`, () =>
			HttpResponse.json([
				{ key: RUN_ADDRESS.workflow, name: workflow.name, active: "420", draft: "429" },
			]),
		),
		// The read of a workflow version is a POST.
		http.post(`*/workspaces/${WORKSPACE}/calibration/workflow`, async ({ request }) => {
			const body: unknown = await request.json();
			const version =
				typeof body === "object" && body !== null && "version" in body ? body.version : undefined;
			return HttpResponse.json({ ...workflowView, version: version ?? workflowView.version });
		}),
		http.get(`*/workspaces/${WORKSPACE}/practice-trials/cases`, () =>
			HttpResponse.json({ content: [savedCase] }),
		),
		http.get(`*/workspaces/${WORKSPACE}/calibration/cases/:caseId/reports`, () =>
			HttpResponse.json([]),
		),
		http.get(`*/workspaces/${WORKSPACE}/calibration/test-cases`, () =>
			HttpResponse.json({
				content: [
					{
						id: savedCase.caseRef,
						itemId: savedCase.itemId,
						reference: savedCase.reference,
						itemVersion: savedCase.itemVersion,
						capturedAt: savedCase.capturedAt,
						expiresAt: savedCase.expiresAt,
						limitations: [],
						expectations: [],
					},
				],
			}),
		),
		http.get(`*/workspaces/${WORKSPACE}/calibration/tests`, () =>
			HttpResponse.json({
				workflow: RUN_ADDRESS.workflow,
				version: "429",
				active: "420",
				refused: [],
				rows: [],
			}),
		),
		http.get(`*/workspaces/${WORKSPACE}/activity`, () =>
			HttpResponse.json({
				content: [
					{
						position: 1,
						at: minutesBefore(30),
						source: "person",
						kind: "said",
						conversation: "main",
					},
				],
			}),
		),
		http.get(`*/workspaces/${WORKSPACE}/notes`, () =>
			HttpResponse.json([
				{ id: "n1", revision: 1, own: true, text: "I prefer short pull requests." },
			]),
		),
		http.get(`*/workspaces/${WORKSPACE}/conversations`, () =>
			HttpResponse.json([{ id: "ec480f4b-44fe-43b7-af14-e764be71976e", archived: false }]),
		),
		http.get(`*/workspaces/${WORKSPACE}/conversations/search`, () =>
			HttpResponse.json({ content: [] }),
		),
		http.get(`*/workspaces/${WORKSPACE}/practices/items/:itemId/own-trace`, () =>
			HttpResponse.json(ownTrace),
		),
	];
}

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
		...runtimeHandlers(),
		http.get("*/workspaces/:workspaceSlug", ({ params }) =>
			HttpResponse.json(gitLab(params.workspaceSlug) ? gitLabWorkspace : workspace),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", ({ params }) =>
			HttpResponse.json(gitLab(params.workspaceSlug) ? gitLabIntegrations : integrations),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/projects/available", () =>
			HttpResponse.json({ content: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/projects", () =>
			HttpResponse.json({ newProjects: false, projects: [] }),
		),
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
				nextAction: "SYNC",
				credentialsStored: true,
				managedAtProvider: false,
				state: "ACTIVE",
				createdAt: CREATED,
				updatedAt: CREATED,
				etag: '"1"',
			} satisfies Wire<ConnectionDetail>),
		),
		http.get("*/workspaces/:workspaceSlug/connections", ({ params }) =>
			HttpResponse.json(connections(gitLab(params.workspaceSlug))),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/sync", ({ params }) => {
			const selected = connections(gitLab(params.workspaceSlug)).find(
				({ id }) => id === Number(params.connectionId),
			);
			return HttpResponse.json({
				connectionId: Number(params.connectionId),
				connectionState: "ACTIVE",
				reference: selected?.reference ?? { availability: "UNAVAILABLE" },
				health: "HEALTHY",
				kind: selected?.kind ?? "GITHUB",
				backfillSupported: false,
				freshness: "NEVER",
				resourceCounts: { errored: 0, pending: 0, stale: 0, total: 2 },
			} satisfies Wire<ConnectionSyncStatus>);
		}),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/sync/jobs", () =>
			HttpResponse.json(page([])),
		),
		http.get("*/workspaces/:workspaceSlug/slack/scopes", () =>
			HttpResponse.json({ missingScopes: [] }),
		),
		http.get(
			"*/workspaces/:workspaceSlug/practices/reviews/connections/:connectionId/last-change",
			() => HttpResponse.json({}),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/reviews", () =>
			HttpResponse.json({ enabled: false }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/repositories", () =>
			HttpResponse.json({
				chosenInGitHub: false,
				repositories: [],
			} satisfies Wire<ConnectionRepositoryList>),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/channels", () =>
			HttpResponse.json({ channels: slackChannels }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/opt-outs", () =>
			HttpResponse.json([]),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/channels/available", () =>
			HttpResponse.json({
				channels: [{ nativeId: "C0NEW", name: "design", privateChannel: false }],
			}),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/channels/:nativeId", () =>
			HttpResponse.json({
				channel: slackChannel,
				ending: { removes: [], keeps: ["The messages stay in Slack."] },
			}),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/collections", () =>
			HttpResponse.json({ collections: outlineCollections }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/collections/available", () =>
			HttpResponse.json({ collections: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/collections/:nativeId", () =>
			HttpResponse.json({
				collection: outlineCollections[0],
				ending: { removes: [], keeps: ["The collection stays in Outline."] },
			}),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/check", () =>
			HttpResponse.json({ accepted: true, last4: "abcd", name: "Hephaestus" }),
		),
		http.get("*/workspaces/:workspaceSlug/practice-catalog/adoption", () =>
			HttpResponse.json([
				{
					slug: "keep-changes-small",
					name: "Keep changes small",
					kind: "change",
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
		http.get("*/workspaces/:workspaceSlug/work/github/teams", () => HttpResponse.json(mockTeams)),
		http.get("*/workspaces/:workspaceSlug/config-audit/count", () =>
			HttpResponse.json({ total: 0 }),
		),
		http.get("*/workspaces/:workspaceSlug/config-audit", () => HttpResponse.json({ content: [] })),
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
			HttpResponse.json(page([monitoredRepository])),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/locations", () =>
			HttpResponse.json(deliveredByLocationCounts),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/reasons", () =>
			HttpResponse.json(withheldByReasonCounts),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId", ({ params }) =>
			HttpResponse.json(feedbackDetail(String(params.feedbackId))),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/checks/:checkId", ({ params }) =>
			HttpResponse.json(checkDetail(String(params.checkId))),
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
		http.get("*/workspaces/:workspaceSlug/practices/reviews/checks", () =>
			HttpResponse.json(page(reviewChecks)),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/problems", () =>
			HttpResponse.json(page(reviewProblems)),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/tab-counts", () =>
			HttpResponse.json({
				reviews: reviews.length,
				checks: reviewChecks.length,
				problems: reviewProblems.length,
				feedback: reviewFeedback.length,
			}),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews", () =>
			HttpResponse.json(page(reviews)),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId", ({ params }) =>
			HttpResponse.json(
				params.reviewId === RUN_ADDRESS.review
					? { ...RUN_REVIEW, runs: [runSummary], outcomes: [] }
					: reviewDetail(String(params.reviewId)),
			),
		),
		http.get("*/workspaces/:workspaceSlug/practices/items/:itemId/reviews", () =>
			HttpResponse.json(page(profileReviews)),
		),
		http.get(`*/workspaces/${WORKSPACE}/mentoring-plans`, () =>
			HttpResponse.json([{ ...OWN_PLAN, contactName: "Ada Lovelace", youAreContact: true }]),
		),
		http.get(`*/workspaces/${WORKSPACE}/learning/entries`, () => HttpResponse.json(managedEntries)),
		http.get(`*/workspaces/${WORKSPACE}/learning/entries/${LEARNING_ENTRY_KEY}/draft`, () =>
			HttpResponse.json({ ...practiceText, ...entryByKey(LEARNING_ENTRY_KEY).draft }),
		),
		http.get(`*/workspaces/${WORKSPACE}/learning/entries/${LEARNING_ENTRY_KEY}/versions`, () =>
			HttpResponse.json(entryVersions),
		),
		http.get<{ number: string }>(
			`*/workspaces/${WORKSPACE}/learning/entries/${LEARNING_ENTRY_KEY}/versions/:number`,
			({ params: { number } }) =>
				HttpResponse.json(entryVersionTexts.find((version) => version.number === Number(number))),
		),
		http.get(`*/workspaces/${WORKSPACE}/learning/catalog`, () => HttpResponse.json(catalogItems)),
		http.get(`*/workspaces/${WORKSPACE}/learning/catalog/:key`, () =>
			HttpResponse.json(offeredPractice),
		),
		http.get(`*/workspaces/${WORKSPACE}/learning/releases`, () => HttpResponse.json(releases)),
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
		http.get("*/workspaces/:workspaceSlug/work/overview", () =>
			HttpResponse.json(NO_WORK_OVERVIEW),
		),
		http.get("*/workspaces/:workspaceSlug/work/items/101", () =>
			HttpResponse.json({ ...WORK_ITEM_DETAIL, item: { ...WORK_ITEM_DETAIL.item, id: "101" } }),
		),
		http.get(`*/workspaces/:workspaceSlug/work/items/${WORK_ITEM_DETAIL.item.id}`, () =>
			HttpResponse.json(WORK_ITEM_DETAIL),
		),
		http.get("*/workspaces/:workspaceSlug/work/items", () =>
			HttpResponse.json({ content: [WORK_OF_BOB] }),
		),
		http.get("*/workspaces/:workspaceSlug/work/counts", () => HttpResponse.json(WORK_COUNTS)),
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
		http.get("*/workspaces/:workspaceSlug/practices/checks/:checkId/evidence/HEADER", () =>
			HttpResponse.json({ kind: "UNAVAILABLE" }),
		),
		...directoryHandlers,
		http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () =>
			HttpResponse.json([]),
		),
		http.get("*/workspaces/:workspaceSlug/practices/workspace-overview", () =>
			HttpResponse.json(ACROSS_WORKSPACE),
		),
		http.get("*/workspaces/:workspaceSlug/practices/tiles", () =>
			HttpResponse.json(ACROSS_WORKSPACE_TILES),
		),
		http.get("*/user/profile", () =>
			HttpResponse.json({
				goals: [
					{
						id: "goal",
						revision: 1,
						words: "Keep my pull requests small",
						startedBy: "PERSON",
						state: "ACTIVE",
					},
				],
				preferences: [{ id: "preference", words: "Ask me a question first" }],
				note: { id: "note", revision: 1, text: "I am new to this language" },
			} satisfies Profile),
		),
	];
}
