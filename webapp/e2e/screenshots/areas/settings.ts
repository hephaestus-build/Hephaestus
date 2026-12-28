import { HttpResponse, http, type JsonBodyType } from "msw";
import {
	NOW,
	WORKSPACE,
	daysAgo,
	harbourCourse,
	minutesAgo,
	orbitCourse,
	seminarCourse,
	story,
} from "#screenshot-story";

import type {
	AccountAiChoice,
	AvailableLlmModel,
	ConfigAuditEntryView,
	ConnectionDetail,
	ConnectionSummary,
	ConnectionSyncStatus,
	CursorPageDtoConfigAuditEntryView,
	IdentityProviderView,
	IntegrationCatalogEntry,
	FailedEvent,
	ModelAssignment,
	NotificationPreferences,
	OffsetPageDtoSyncJob,
	OffsetPageDtoReviewSummary,
	OperatorStatement,
	OutlineCollection,
	OutlineApiKeyStatus,
	PasskeyStatus,
	PersonalAiReadiness,
	ProductFeedbackSharing,
	PublicActivityChoice,
	PublicActivityPolicy,
	PublicActivityWorkspaceSettings,
	SlackScopes,
	SlackMonitoredChannel,
	SlackUserPreferences,
	SupportResources,
	SyncJob,
	SyncResourceState,
	SyncResourceCount,
	UserSettings,
	Workspace,
	WorkspaceOverview,
	WorkspaceLlmSettings,
	WorkspaceLlmConnection,
	WorkspaceLlmUsageReport,
	WorkspaceMembership,
	WorkspaceNotice,
	WorkspaceOnboardingLink,
	WorkspaceOnboardingSettings,
	WorkspacePasskeyPolicy,
	WorkspaceProviders,
} from "@/api/types.gen";
import { dayOfMonth, eurRate, usageReport } from "@/areas/ai-models/admin/usage/fixtures";
import { servedAlone } from "@/areas/ai-models/admin/workspace-llm/fixtures";
import type { Wire } from "@/lib/dates";
import { definitionOf, mockPracticeOf } from "@/mocks/fixtures/practice";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";

const ws = `*/workspaces/${WORKSPACE}`;
const harbourSlug = harbourCourse.slug;
const harbourAddress = `*/workspaces/${harbourSlug}`;
const seminarAddress = `*/workspaces/${seminarCourse.slug}`;
const githubSyncedAt = minutesAgo(4).toISOString();
const outlineSyncedAt = minutesAgo(38).toISOString();
const outlineAccount = {
	providerType: "OUTLINE",
	registrationId: "outline",
	displayName: "Outline",
	baseUrl: "https://outline.example",
} satisfies IdentityProviderView;

function outlineOnboardingLink(connectionId: number, teamName: string): WorkspaceOnboardingLink {
	return {
		providerType: outlineAccount.providerType,
		registrationId: outlineAccount.registrationId,
		displayName: outlineAccount.displayName,
		teamName,
		connectionId,
		available: true,
		linked: false,
		required: false,
	};
}

const integrations: Wire<IntegrationCatalogEntry>[] = [
	{
		kind: "GITHUB",
		displayName: "GitHub",
		connectionId: 1,
		connectionState: "ACTIVE",
		credentialsStored: false,
		managedAtProvider: true,
		nextAction: "SYNC",
	},
	{
		kind: "SLACK",
		displayName: "Slack",
		connectionId: 2,
		connectionState: "ACTIVE",
		credentialsStored: true,
		managedAtProvider: false,
		nextAction: "RECONNECT",
		problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT", since: story.slackRefusedSince },
	},
	{
		kind: "OUTLINE",
		displayName: "Outline",
		connectionId: 3,
		connectionState: "ACTIVE",
		credentialsStored: true,
		managedAtProvider: false,
		nextAction: "SYNC",
	},
];
if (orbitCourse.work.some(({ item }) => item.provider === "FIGMA")) {
	integrations.push({
		kind: "FIGMA",
		displayName: "Figma",
		credentialsStored: false,
		managedAtProvider: false,
		nextAction: "NONE",
	});
}

const githubConnection: Wire<ConnectionDetail> = {
	id: 1,
	kind: "GITHUB",
	family: "SCM",
	state: "ACTIVE",
	etag: '"1"',
	createdAt: daysAgo(2),
	updatedAt: daysAgo(1),
};

const connections: Wire<ConnectionSummary>[] = [
	githubConnection,
	{
		id: 2,
		kind: "SLACK",
		family: "MESSAGING",
		state: "ACTIVE",
		etag: '"1"',
		createdAt: daysAgo(2),
		updatedAt: story.slackRefusedSince,
		problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT", since: story.slackRefusedSince },
	},
	{
		id: 3,
		kind: "OUTLINE",
		family: "DOCUMENTATION",
		displayName: "Orbit Labs Outline",
		state: "ACTIVE",
		etag: '"1"',
		createdAt: daysAgo(11),
		updatedAt: daysAgo(1),
	},
];

const harbourWorkspace = workspaceListItem(harbourSlug, {
	id: 3,
	accountLogin: "harbour-course",
	createdAt: new Date(daysAgo(60)),
	displayName: harbourCourse.name,
	practicesEnabled: true,
	workspaceAddress: `https://hephaestus.example/w/${harbourSlug}`,
});

const seminarWorkspace = workspaceListItem(seminarCourse.slug, {
	id: 2,
	accountLogin: "thesis-seminar",
	displayName: seminarCourse.name,
	providerType: undefined,
	createdAt: new Date(daysAgo(60)),
	practicesEnabled: true,
	workspaceAddress: `https://hephaestus.example/w/${seminarCourse.slug}`,
});

function outlineCollection(
	collection: { name: string; documentCount: number; urlId: string },
	index: number,
): Wire<OutlineCollection> {
	const memberId = String(index).padStart(12, "0");
	return {
		...collection,
		id: `00000000-0000-4000-8001-${memberId}`,
		collectionId: `00000000-0000-4000-8002-${memberId}`,
		createdAt: daysAgo(11),
		lastSyncedAt: outlineSyncedAt,
		description: null,
		color: null,
		icon: null,
		documentsUpstream: collection.documentCount,
		exportsSkippedForBudget: 0,
		lastSyncError: null,
		state: "ENABLED",
		syncStatus: "COMPLETE",
	};
}

const outlineCollections = [
	{ name: "Team handbook", documentCount: 14, urlId: "team-handbook" },
	{ name: "Design notes", documentCount: 8, urlId: "design-notes" },
].map(outlineCollection);

function outlineResource(
	collection: Wire<OutlineCollection>,
	index: number,
): Wire<SyncResourceState> {
	return {
		id: index + 1,
		externalId: collection.collectionId,
		type: "COLLECTION",
		name: collection.name ?? collection.collectionId,
		state: "ENABLED",
		freshness: "FRESH",
		lastSyncedAt: outlineSyncedAt,
		itemCount: collection.documentCount,
		counts: [
			{
				key: "documents",
				label: "Documents",
				count: collection.documentCount,
				lastSyncedAt: outlineSyncedAt,
				freshness: "FRESH",
			},
		],
	};
}

const outlineResources = outlineCollections.map(outlineResource);

const outlineSync: Wire<ConnectionSyncStatus> = {
	connectionId: 3,
	connectionState: "ACTIVE",
	kind: "OUTLINE",
	health: "HEALTHY",
	resourceCounts: { total: outlineResources.length, errored: 0, pending: 0, stale: 0 },
	backfillSupported: false,
	freshness: "FRESH",
	lastSuccessfulSyncAt: outlineSyncedAt,
};

const seminarConnection: Wire<ConnectionSummary> = {
	id: 21,
	kind: "OUTLINE",
	family: "DOCUMENTATION",
	displayName: "Thesis Seminar Outline",
	state: "ACTIVE",
	etag: '"1"',
	createdAt: daysAgo(42),
	updatedAt: outlineSyncedAt,
};

const seminarCollectionCounts = new Map<string, number>();
for (const { item } of seminarCourse.work) {
	if (item.container !== undefined) {
		seminarCollectionCounts.set(
			item.container,
			(seminarCollectionCounts.get(item.container) ?? 0) + 1,
		);
	}
}
const seminarCollections = Array.from(seminarCollectionCounts, ([name, documentCount], index) =>
	outlineCollection({ name, documentCount, urlId: name.toLowerCase() }, 21 + index),
);
const seminarResources = seminarCollections.map(outlineResource);
const seminarFinishedReviews = seminarCourse.reviews.filter(
	(review) => review.status === "COMPLETE" || review.status === "PARTIAL",
);

const seminarLatestReview: Wire<OffsetPageDtoReviewSummary> = {
	content: seminarFinishedReviews.slice(0, 1).map((review) => ({
		...review,
		activeJobCount: 0,
		audience: { kind: "OPERATIONAL", teamProjectId: null },
		batchId: null,
		change: null,
		contentState: "SHOWN",
		coverage: [],
		feedback: {
			delivered: 0,
			failed: 0,
			ready: 0,
			rejected: 0,
			replaced: 0,
			unconfirmed: 0,
			withheld: 0,
		},
		feedbackAfterReview: null,
		itemVersion: null,
		jobCount: 1,
		kind: "ITEM",
		model: orbitCourse.models.review,
		orderedAt: review.createdAt,
		practices: [],
		progress: null,
		results: null,
		reviewedVersion: null,
		sealedAt: review.completedAt,
		setup: null,
		startedBy: null,
		stopReason: null,
		versionKind: "ITEM_REVISION",
	})),
	page: 0,
	size: 1,
	totalElements: seminarFinishedReviews.length,
	totalPages: seminarFinishedReviews.length,
};

const repositoryColumns = [
	{ key: "issues", label: "Issues", count: 36 },
	{ key: "pullRequests", label: "Pull requests", count: 73 },
	{ key: "issueComments", label: "Issue comments", count: 95 },
	{ key: "reviews", label: "Reviews", count: 89 },
	{ key: "reviewComments", label: "Review comments", count: 154 },
	{ key: "commits", label: "Commits", count: 281 },
] satisfies Pick<SyncResourceCount, "key" | "label" | "count">[];

const resources: Wire<SyncResourceState>[] = story.repositories.map((name, offset) => {
	const counts = repositoryColumns.map((column) => {
		const stale = offset === 1 && column.key === "reviewComments";
		return {
			...column,
			count: Math.floor(column.count / (offset + 1)),
			lastSyncedAt: stale ? daysAgo(2) : githubSyncedAt,
			freshness: stale ? "STALE" : "FRESH",
		} satisfies Wire<SyncResourceCount>;
	});
	return {
		id: offset + 1,
		externalId: name,
		type: "REPOSITORY",
		name,
		state: "SYNCED",
		freshness: "FRESH",
		lastSyncedAt: githubSyncedAt,
		itemCount: counts.reduce((total, column) => total + column.count, 0),
		counts,
	};
});

const githubSync: Wire<ConnectionSyncStatus> = {
	connectionId: 1,
	connectionState: "ACTIVE",
	kind: "GITHUB",
	health: "HEALTHY",
	resourceCounts: { total: resources.length, errored: 0, pending: 0, stale: 0 },
	backfillSupported: true,
	freshness: "FRESH",
	lastSuccessfulSyncAt: githubSyncedAt,
	lastEventProcessedAt: minutesAgo(1).toISOString(),
};

const channels: Wire<SlackMonitoredChannel>[] = ["engineering", "help-with-reviews"].map(
	(channelName, index) => ({
		id: `channel-${index + 1}`,
		channelName,
		slackChannelId: `C1ORBIT${index + 1}`,
		slackTeamId: "T1ORBIT",
		consentState: "ACTIVE",
		createdAt: daysAgo(28),
		consentAnnouncedAt: daysAgo(28),
	}),
);

const channelResources: Wire<SyncResourceState>[] = channels.map((channel, index) => ({
	id: index + 1,
	externalId: channel.slackChannelId,
	type: "CHANNEL",
	name: `#${channel.channelName ?? channel.slackChannelId}`,
	state: "ACTIVE",
	freshness: "STALE",
	lastSyncedAt: daysAgo(1),
	itemCount: [214, 87][index],
	counts: [],
}));

const slackSync: Wire<ConnectionSyncStatus> = {
	connectionId: 2,
	connectionState: "ACTIVE",
	kind: "SLACK",
	health: "DEGRADED",
	resourceCounts: { total: channels.length, errored: 0, pending: 0, stale: channels.length },
	backfillSupported: false,
	freshness: "STALE",
	lastSuccessfulSyncAt: daysAgo(1),
};

const notices: Wire<WorkspaceNotice>[] = [
	{
		tool: "SLACK",
		cause: "CREDENTIAL_REFUSED",
		action: "RECONNECT",
		openedAt: story.slackRefusedSince,
	},
	{
		tool: "GITHUB",
		cause: "WEBHOOK_UNAVAILABLE",
		action: "GRANT_WEBHOOK_ACCESS",
		openedAt: daysAgo(5),
		closedAt: daysAgo(4),
	},
];

const failedEvents: Wire<FailedEvent>[] = [
	{
		id: 31,
		provider: "GITHUB",
		errorClass: "java.lang.IllegalStateException",
		receivedAt: daysAgo(1),
		failedAt: daysAgo(1),
	},
];

const emptyJobs: OffsetPageDtoSyncJob = {
	content: [],
	page: 0,
	size: 20,
	totalElements: 0,
	totalPages: 0,
};

const recentJobs: Wire<SyncJob>[] = [
	{
		id: 41,
		type: "RECONCILIATION",
		status: "SUCCEEDED",
		trigger: "SCHEDULED",
		createdAt: minutesAgo(7).toISOString(),
		startedAt: minutesAgo(7).toISOString(),
		finishedAt: githubSyncedAt,
		cancelRequested: false,
		itemsProcessed: resources.length,
		itemsTotal: resources.length,
	},
	{
		id: 38,
		type: "RECONCILIATION",
		status: "FAILED",
		trigger: "SCHEDULED",
		createdAt: daysAgo(2),
		startedAt: daysAgo(2),
		finishedAt: minutesAgo(2 * 1440 - 5).toISOString(),
		cancelRequested: false,
		errorSummary: "GitHub did not return review comments.",
	},
];

const accountSettings = [
	http.get("*/identity-providers", () =>
		HttpResponse.json([
			{
				registrationId: "github",
				providerType: "GITHUB",
				displayName: "GitHub",
				baseUrl: "https://github.com",
			},
			outlineAccount,
		] satisfies IdentityProviderView[]),
	),
	http.get("*/operator", () =>
		HttpResponse.json({
			name: story.people.ines.name,
			notEmployer: false,
		} satisfies OperatorStatement),
	),
	http.get("*/product-feedback/sharing", () =>
		HttpResponse.json({ filesToGitHub: false, mention: false } satisfies ProductFeedbackSharing),
	),
	http.get("*/user/ai-choice", () =>
		HttpResponse.json({
			choice: "IN_HOUSE_ONLY",
			updatedAt: daysAgo(2),
		} satisfies Wire<AccountAiChoice>),
	),
	http.get("*/user/personal-ai", () =>
		HttpResponse.json({ readiness: "CONFIRM_SCOPE" } satisfies PersonalAiReadiness),
	),
	http.get("*/user/settings", () =>
		HttpResponse.json({
			timeZone: null,
			practiceFeedbackDeliveryEnabled: true,
		} satisfies UserSettings),
	),
	http.get("*/user/notification-preferences", () =>
		HttpResponse.json({
			deliveryConfigured: true,
			emailAvailable: true,
			etag: '"1"',
			productFeedback: false,
			productFeedbackUpdates: true,
			workspaceAlerts: true,
		} satisfies NotificationPreferences),
	),
	http.get("*/user/passkeys", () =>
		HttpResponse.json({
			assuranceEnforced: true,
			credentials: [],
			instanceAdminRequired: false,
			protectionEnabled: false,
			recoveryRequired: false,
			verified: true,
			workspaceAdminRequired: false,
		} satisfies PasskeyStatus),
	),
	http.get("*/user/public-activity", () =>
		HttpResponse.json({ visible: false } satisfies PublicActivityChoice),
	),
	http.get("*/user/identities", () => HttpResponse.json([])),
	http.get("*/user/person-data-deliveries", () => HttpResponse.json([])),
	http.get("*/user/sessions", () => HttpResponse.json([])),
	http.get("*/user/slack/preferences", () =>
		HttpResponse.json({
			workspaces: [
				{
					workspaceSlug: WORKSPACE,
					workspaceName: story.workspaces.orbit.name,
					slackTeamId: "T1ORBIT",
					slackTeamName: story.workspaces.orbit.name,
					slackAccountConnected: true,
					removed: false,
					channelMessagesAllowed: true,
					activeMonitoredChannelCount: channels.length,
					bindingRevision: "1",
					personalContext: { granted: true, termsVersion: 1 },
				},
			],
		} satisfies SlackUserPreferences),
	),
	http.get("*/workspaces/providers", () =>
		HttpResponse.json({
			available: [
				{ kind: "GITHUB", setupUrl: "https://github.com/apps/hephaestus/installations/new" },
			],
		} satisfies WorkspaceProviders),
	),
];

const auditEntry: Wire<ConfigAuditEntryView> = {
	id: 1,
	actorAccountId: story.people.theo.id,
	actor: { id: story.people.theo.id, displayName: story.people.theo.name },
	actorKind: "USER",
	action: "UPDATED",
	entityType: "WORKSPACE_FEATURES",
	changedKeys: ["displayName"],
	newValue: JSON.stringify({ displayName: story.workspaces.orbit.name }),
	occurredAt: daysAgo(2),
	elevatedViaInstanceAdmin: false,
};

const currentMonth = NOW.toISOString().slice(0, 7);
const rates = {
	per1mInputUsd: 2,
	per1mOutputUsd: 8,
	per1mCacheReadUsd: 0.5,
	per1mCacheWriteUsd: 2.5,
};
const modelNames = [
	["PRACTICE_REVIEW", orbitCourse.models.review],
	["CONVERSATION", orbitCourse.models.chat],
] as const;
const availableModels = Array.from(
	new Set(modelNames.map(([, name]) => name)),
	(name, index) =>
		({
			id: index + 1,
			displayName: name,
			connectionDisplayName: "OpenAI",
			brand: "OPENAI",
			dataHandlingTier: "CLOUD",
			scope: "SHARED",
			purposes: modelNames.filter(([, assigned]) => assigned === name).map(([purpose]) => purpose),
			pricingMode: "PRICED",
			...rates,
		}) satisfies AvailableLlmModel,
);
const modelAssignments = modelNames.map(
	([purpose, name]) =>
		({
			purpose,
			instanceModelId: availableModels.find((model) => model.displayName === name)?.id,
			dataHandlingTier: "CLOUD",
			enabled: true,
			ready: true,
			servedTiers: servedAlone(purpose, "CLOUD"),
		}) satisfies ModelAssignment,
);

const workspaceProvider: Wire<WorkspaceLlmConnection> = {
	id: 10,
	slug: "orbit-ai",
	displayName: "Orbit AI provider",
	baseUrl: "https://models.orbit.example/v1",
	apiProtocol: "openai-completions",
	authMode: "BEARER",
	enabled: true,
	hasApiKey: true,
	createdAt: daysAgo(21),
	purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
};

const otherUses = [
	{ jobType: "CONVERSATION_TURN", date: daysAgo(1), cents: 84, events: 9, calls: 11 },
	{ jobType: "REPORT_DRAFT", date: daysAgo(2), cents: 38, events: 2, calls: 3 },
];

function tokenCounts(cents: number, events: number) {
	// These fixture rates charge seven cents per use for output and cache tokens.
	return {
		inputTokens: (cents - 7 * events) * 5000,
		outputTokens: 5000 * events,
		cacheReadTokens: 40_000 * events,
		cacheWriteTokens: 4000 * events,
	};
}

function usage(month: string, seminar = false): WorkspaceLlmUsageReport {
	const days = new Map<string, { sharedCents: number; ownCents: number; events: number }>();
	const add = (date: string, sharedCents: number, ownCents: number, events: number) => {
		const day = date.slice(0, 10);
		const entry = days.get(day) ?? { sharedCents: 0, ownCents: 0, events: 0 };
		entry.sharedCents += sharedCents;
		entry.ownCents += ownCents;
		entry.events += events;
		days.set(day, entry);
	};
	let totalCents = 0;
	let events = 0;
	const reviews = seminar ? seminarCourse.reviews : orbitCourse.reviews;
	for (const { completedAt, costCents } of reviews) {
		if (completedAt === null || !completedAt.startsWith(month) || costCents <= 0) {
			continue;
		}
		add(completedAt, costCents, 0, 1);
		totalCents += costCents;
		events += 1;
	}
	const providerUses = seminar ? [] : otherUses.filter(({ date }) => date.startsWith(month));
	for (const use of providerUses) {
		add(use.date, 0, use.cents, use.events);
	}
	const byJobType: WorkspaceLlmUsageReport["byJobType"] = providerUses.map((use) => ({
		jobType: use.jobType,
		instanceTotalCostUsd: 0,
		ownProviderTotalCostUsd: use.cents / 100,
		unpricedEventCount: 0,
		events: use.events,
		totalCalls: use.calls,
		...tokenCounts(use.cents, use.events),
	}));
	if (events > 0) {
		byJobType.unshift({
			jobType: "PRACTICE_REVIEW",
			instanceTotalCostUsd: totalCents / 100,
			ownProviderTotalCostUsd: 0,
			unpricedEventCount: 0,
			events,
			totalCalls: 4 * events,
			...tokenCounts(totalCents, events),
		});
	}
	return {
		...usageReport(month),
		instanceMonthlyBudgetUsd: orbitCourse.models.sharedCapUsd,
		instanceTotalCostUsd: totalCents / 100,
		ownProviderInUse: !seminar,
		ownProviderBudgetChoice: seminar ? "NO_LIMIT" : "LIMIT",
		ownProviderMonthlyBudgetUsd: seminar ? undefined : 30,
		ownProviderTotalCostUsd: providerUses.reduce((sum, use) => sum + use.cents, 0) / 100,
		fx: { ...eurRate, rateDate: dayOfMonth(month, 6) },
		byDay: Array.from(days, ([day, entry]) => ({
			day: new Date(`${day}T00:00:00Z`),
			events: entry.events,
			instanceTotalCostUsd: entry.sharedCents / 100,
			ownProviderTotalCostUsd: entry.ownCents / 100,
			unpricedEventCount: 0,
		})).toSorted((left, right) => left.day.getTime() - right.day.getTime()),
		byJobType,
	};
}

function seminarHandlers(reply: (value: JsonBodyType) => HttpResponse<JsonBodyType>) {
	const reviewUsage = usage(currentMonth, true);
	return [
		http.get(seminarAddress, () =>
			HttpResponse.json({
				...seminarWorkspace,
				practiceReviewEventEnabled: false,
				practiceReviewRequestEnabled: true,
				publicActivityEnabled: false,
				teamMentorEnabled: false,
				updatedAt: new Date(outlineSyncedAt),
			} satisfies Workspace),
		),
		http.get(`${seminarAddress}/connections/catalog`, () =>
			reply([
				{
					nextAction: "SYNC",
					managedAtProvider: false,
					credentialsStored: true,
					connectionId: seminarConnection.id,
					connectionState: "ACTIVE",
					displayName: "Outline",
					kind: "OUTLINE",
				},
			] satisfies Wire<IntegrationCatalogEntry>[]),
		),
		http.get(`${seminarAddress}/connections`, () => reply([seminarConnection])),
		http.get(`${seminarAddress}/connections/21/sync`, () =>
			reply({
				...outlineSync,
				connectionId: seminarConnection.id,
				resourceCounts: { ...outlineSync.resourceCounts, total: seminarResources.length },
			}),
		),
		http.get(`${seminarAddress}/connections/21/sync/resources`, () => reply(seminarResources)),
		http.get(`${seminarAddress}/connections/21/sync/jobs`, () => reply(emptyJobs)),
		http.get(`${seminarAddress}/connections/21/provider-resource-cleanup`, () => reply(emptyJobs)),
		http.get(`${seminarAddress}/outline/collections`, () => reply(seminarCollections)),
		http.get(`${seminarAddress}/outline/collections/candidates`, () => reply([])),
		http.get(`${seminarAddress}/connections/outline/api-key`, () =>
			reply({
				accepted: true,
				name: "Seminar reading key",
				lastActiveAt: outlineSyncedAt,
			} satisfies Wire<OutlineApiKeyStatus>),
		),
		http.get(`${seminarAddress}/notices`, () => reply([])),
		http.get(`${seminarAddress}/failed-events`, () => reply({ content: [] })),
		http.get(`${seminarAddress}/model-assignments`, () => reply(modelAssignments)),
		http.get(`${seminarAddress}/llm/available-models`, () => reply(availableModels)),
		http.get(`${seminarAddress}/llm/settings`, () =>
			reply({ ownProviderAllowed: false } satisfies WorkspaceLlmSettings),
		),
		http.get(`${seminarAddress}/llm/connections`, () => reply([])),
		http.get(`${seminarAddress}/llm/models`, () => reply([])),
		http.get(`${seminarAddress}/llm/usage`, ({ request }) =>
			reply(usage(new URL(request.url).searchParams.get("month") ?? currentMonth, true)),
		),
		http.get(`${seminarAddress}/config-audit`, () =>
			reply({ content: [] } satisfies Wire<CursorPageDtoConfigAuditEntryView>),
		),
		http.get(`${seminarAddress}/config-audit/count`, () => reply({ total: 0 })),
		http.get(`${seminarAddress}/support-resources`, () => reply({} satisfies SupportResources)),
		http.get(`${seminarAddress}/onboarding/settings`, () =>
			reply({
				enabled: false,
				requiredConnectionIds: [],
				revision: 1,
			} satisfies WorkspaceOnboardingSettings),
		),
		http.get(`${seminarAddress}/onboarding/settings/links`, () =>
			reply([outlineOnboardingLink(seminarConnection.id, seminarCourse.name)]),
		),
		http.get(`${seminarAddress}/activity/hidden-contributors`, () => reply([])),
		http.get(`${seminarAddress}/public-activity`, () =>
			reply({
				enabled: false,
				allowSearchEngines: false,
				contributorsWithoutAccount: false,
			} satisfies PublicActivityWorkspaceSettings),
		),
		http.get(`${seminarAddress}/passkey-policy`, () =>
			reply({
				required: false,
				assuranceEnforced: true,
				instanceRequired: false,
			} satisfies WorkspacePasskeyPolicy),
		),
		http.get(`${seminarAddress}/mcp-grants`, () => reply([])),
		http.get(`${seminarAddress}/practices`, () =>
			reply(
				seminarCourse.practices.map((practice, index) =>
					mockPracticeOf({
						id: String(3000 + index),
						slug: practice.slug,
						kind: practice.itemKind,
						groupSlug: practice.group.slug,
						definition: definitionOf({ name: practice.name }),
					}),
				),
			),
		),
		http.get(`${seminarAddress}/practices/reviews`, ({ request }) =>
			new URL(request.url).searchParams.get("size") === "1"
				? reply(seminarLatestReview)
				: undefined,
		),
		http.get(`${seminarAddress}/overview`, () =>
			reply({
				checkedAt: NOW,
				reviews: { automatic: false, onRequest: true, sourceReady: true, faults: [] },
				integrations: { connected: ["OUTLINE"], faults: [] },
				practicesChosen: seminarCourse.practices.length > 0,
				firstReviewAvailable: seminarFinishedReviews.length > 0,
				reviewActivity: {
					total: seminarCourse.reviews.filter(({ createdAt }) => createdAt >= daysAgo(30)).length,
					latest: new Date(seminarCourse.reviews[0]?.createdAt ?? NOW),
				},
				models: {
					reviewReady: true,
					chatReady: true,
					reviewNeedsBudget: false,
					budgetReached: false,
					unpricedUsage: false,
					reviewUnavailable: false,
					chatUnavailable: false,
					reviewModel: orbitCourse.models.review,
					budget: {
						spentUsd: reviewUsage.instanceTotalCostUsd,
						budgetUsd: reviewUsage.instanceMonthlyBudgetUsd,
					},
				},
			} satisfies WorkspaceOverview),
		),
	];
}

export function handlers(role: WorkspaceMembership["role"], instanceAdmin = false) {
	const canAdminister = role !== "MEMBER" || instanceAdmin;
	const reply = (value: JsonBodyType) =>
		canAdminister ? HttpResponse.json(value) : HttpResponse.json(null, { status: 403 });
	return [
		...accountSettings,
		...seminarHandlers(reply),
		http.get(harbourAddress, () =>
			reply({
				...harbourWorkspace,
				updatedAt: new Date(daysAgo(1)),
				practiceReviewEventEnabled: false,
				practiceReviewRequestEnabled: true,
				publicActivityEnabled: false,
				teamMentorEnabled: false,
			} satisfies Workspace),
		),
		http.get(`${harbourAddress}/members/me`, () => HttpResponse.json(ownMembership(role))),
		http.get(`${harbourAddress}/connections`, () => reply([])),
		http.get(`${harbourAddress}/connections/catalog`, () =>
			reply([
				{
					kind: "OUTLINE",
					displayName: "Outline",
					credentialsStored: false,
					managedAtProvider: false,
					nextAction: "CONNECT",
				},
			] satisfies Wire<IntegrationCatalogEntry>[]),
		),
		http.get(`${harbourAddress}/failed-events`, () => reply({ content: [] })),
		http.get("*/admin/settings/public-activity", () =>
			instanceAdmin
				? HttpResponse.json({ allowed: true, etag: '"1"' } satisfies PublicActivityPolicy)
				: HttpResponse.json(null, { status: 403 }),
		),
		http.get(`${ws}/connections/catalog`, () => reply(integrations)),
		http.get(`${ws}/connections`, () => reply(connections)),
		http.get(`${ws}/connections/1`, () => reply(githubConnection)),
		http.get(`${ws}/connections/1/sync`, () => reply({ ...githubSync, lastJob: recentJobs[0] })),
		http.get(`${ws}/connections/2/sync`, () => reply(slackSync)),
		http.get(`${ws}/connections/3/sync`, () => reply(outlineSync)),
		http.get(`${ws}/connections/1/sync/resources`, () => reply(resources)),
		http.get(`${ws}/connections/2/sync/resources`, () => reply(channelResources)),
		http.get(`${ws}/connections/3/sync/resources`, () => reply(outlineResources)),
		http.get(`${ws}/connections/1/sync/jobs`, () =>
			reply({ ...emptyJobs, content: recentJobs, totalElements: recentJobs.length, totalPages: 1 }),
		),
		http.get(`${ws}/connections/:id/sync/jobs`, () => reply(emptyJobs)),
		http.get(`${ws}/connections/:id/provider-resource-cleanup`, () => reply(emptyJobs)),
		http.get(`${ws}/notices`, () => reply(notices)),
		http.get(`${ws}/failed-events`, ({ request }) => {
			const provider = new URL(request.url).searchParams.get("provider");
			const content = failedEvents.filter(
				(event) => provider === null || event.provider === provider,
			);
			return reply({ content });
		}),
		http.get(`${ws}/repositories`, () => reply([...story.repositories])),
		http.get(`${ws}/slack/scopes`, () => reply({ missingScopes: [] } satisfies SlackScopes)),
		http.get(`${ws}/slack/channels`, () => reply(channels)),
		http.get(`${ws}/slack/channels/candidates`, () => reply([])),
		http.get(`${ws}/outline/collections`, () => reply(outlineCollections)),
		http.get(`${ws}/outline/collections/candidates`, () => reply([])),
		http.get(`${ws}/connections/outline/api-key`, () =>
			reply({ accepted: true, name: "Orbit reading key", lastActiveAt: outlineSyncedAt }),
		),
		http.get(`${ws}/activity/hidden-contributors`, () => reply([])),
		http.get(`${ws}/public-activity`, () =>
			reply({
				enabled: false,
				allowSearchEngines: false,
				contributorsWithoutAccount: false,
			} satisfies PublicActivityWorkspaceSettings),
		),
		http.get(`${ws}/support-resources`, () => reply({} satisfies SupportResources)),
		http.get(`${ws}/llm/settings`, () =>
			reply({ ownProviderAllowed: true } satisfies WorkspaceLlmSettings),
		),
		http.get(`${ws}/model-assignments`, () => reply(modelAssignments)),
		http.get(`${ws}/llm/available-models`, () => reply(availableModels)),
		http.get(`${ws}/llm/connections`, () => reply([workspaceProvider])),
		http.get(`${ws}/llm/models`, () => reply([])),
		http.get(`${ws}/llm/usage`, ({ request }) =>
			reply(usage(new URL(request.url).searchParams.get("month") ?? currentMonth)),
		),
		http.get(`${ws}/config-audit`, () =>
			reply({ content: [auditEntry] } satisfies Wire<CursorPageDtoConfigAuditEntryView>),
		),
		http.get(`${ws}/config-audit/count`, () => reply({ total: 1 })),
		http.get(`${ws}/config-audit/:id`, ({ params }) =>
			params.id === "1" ? reply(auditEntry) : HttpResponse.json(null, { status: 404 }),
		),
		http.get(`${ws}/onboarding/settings`, () =>
			reply({
				enabled: false,
				requiredConnectionIds: [],
				revision: 1,
			} satisfies WorkspaceOnboardingSettings),
		),
		http.get(`${ws}/onboarding/settings/links`, () =>
			reply([
				{
					connectionId: 2,
					displayName: "Slack",
					providerType: "SLACK",
					teamName: orbitCourse.name,
					available: false,
					linked: false,
					required: false,
				} satisfies WorkspaceOnboardingLink,
				outlineOnboardingLink(3, orbitCourse.name),
			]),
		),
		http.get(`${ws}/passkey-policy`, () =>
			reply({
				required: false,
				assuranceEnforced: true,
				instanceRequired: false,
			} satisfies WorkspacePasskeyPolicy),
		),
		http.get(`${ws}/mcp-grants`, () => reply([])),
	];
}
