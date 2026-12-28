import { HttpResponse, http, type JsonBodyType } from "msw";
import { NOW, WORKSPACE, daysAgo, minutesAgo, orbitCourse, story } from "#screenshot-story";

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
	OperatorStatement,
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
	WorkspaceLlmSettings,
	WorkspaceLlmUsageReport,
	WorkspaceMembership,
	WorkspaceNotice,
	WorkspaceOnboardingSettings,
	WorkspacePasskeyPolicy,
	WorkspaceProviders,
} from "@/api/types.gen";
import { dayOfMonth, eurRate, usageReport } from "@/areas/ai-models/admin/usage/fixtures";
import { servedAlone } from "@/areas/ai-models/admin/workspace-llm/fixtures";
import type { Wire } from "@/lib/dates";

const ws = `*/workspaces/${WORKSPACE}`;
const githubSyncedAt = minutesAgo(4).toISOString();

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
		credentialsStored: false,
		managedAtProvider: false,
		nextAction: "CONNECT",
	},
];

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
];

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
		provider: "SLACK",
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
			pricingMode: "UNPRICED",
		}) satisfies AvailableLlmModel,
);
const modelAssignments = modelNames.map(
	([purpose, name]) =>
		({
			purpose,
			workspaceModelId: availableModels.find((model) => model.displayName === name)?.id,
			dataHandlingTier: "CLOUD",
			enabled: true,
			ready: true,
			servedTiers: servedAlone(purpose, "CLOUD"),
		}) satisfies ModelAssignment,
);

function usage(month: string): WorkspaceLlmUsageReport {
	const reviewDays = new Map<string, { cents: number; events: number }>();
	for (const { completedAt, costCents } of orbitCourse.reviews) {
		if (completedAt === null || !completedAt.startsWith(month) || costCents <= 0) {
			continue;
		}
		const day = completedAt.slice(0, 10);
		const entry = reviewDays.get(day) ?? { cents: 0, events: 0 };
		entry.cents += costCents;
		entry.events += 1;
		reviewDays.set(day, entry);
	}
	const totalCents = [...reviewDays.values()].reduce((sum, { cents }) => sum + cents, 0);
	const events = [...reviewDays.values()].reduce((sum, entry) => sum + entry.events, 0);
	return {
		...usageReport(month),
		instanceMonthlyBudgetUsd: orbitCourse.models.sharedCapUsd,
		instanceTotalCostUsd: totalCents / 100,
		fx: { ...eurRate, rateDate: dayOfMonth(month, 6) },
		byDay: Array.from(reviewDays, ([day, entry]) => ({
			day: new Date(`${day}T00:00:00Z`),
			events: entry.events,
			instanceTotalCostUsd: entry.cents / 100,
			ownProviderTotalCostUsd: 0,
			unpricedEventCount: 0,
		})).toSorted((left, right) => left.day.getTime() - right.day.getTime()),
		byJobType:
			events === 0
				? []
				: [
						{
							jobType: "PRACTICE_REVIEW",
							instanceTotalCostUsd: totalCents / 100,
							ownProviderTotalCostUsd: 0,
							unpricedEventCount: 0,
							events,
							totalCalls: events,
							inputTokens: 0,
							outputTokens: 0,
							cacheReadTokens: 0,
							cacheWriteTokens: 0,
						},
					],
	};
}

export function handlers(role: WorkspaceMembership["role"], instanceAdmin = false) {
	const canAdminister = role !== "MEMBER" || instanceAdmin;
	const reply = (value: JsonBodyType) =>
		canAdminister ? HttpResponse.json(value) : HttpResponse.json(null, { status: 403 });
	return [
		...accountSettings,
		http.get("*/admin/settings/public-activity", () =>
			instanceAdmin
				? HttpResponse.json({ allowed: true, etag: '"1"' } satisfies PublicActivityPolicy)
				: HttpResponse.json(null, { status: 403 }),
		),
		http.get(`${ws}/connections/catalog`, () => reply(integrations)),
		http.get(`${ws}/connections`, () => reply(connections)),
		http.get(`${ws}/connections/1`, () => reply(githubConnection)),
		http.get(`${ws}/connections/1/sync`, () => reply(githubSync)),
		http.get(`${ws}/connections/2/sync`, () => reply(slackSync)),
		http.get(`${ws}/connections/1/sync/resources`, () => reply(resources)),
		http.get(`${ws}/connections/2/sync/resources`, () => reply(channelResources)),
		http.get(`${ws}/connections/1/sync/jobs`, () =>
			reply({ ...emptyJobs, content: recentJobs, totalElements: recentJobs.length, totalPages: 1 }),
		),
		http.get(`${ws}/connections/:id/sync/jobs`, () => reply(emptyJobs)),
		http.get(`${ws}/connections/2/provider-resource-cleanup`, () => reply(emptyJobs)),
		http.get(`${ws}/notices`, () => reply(notices)),
		http.get(`${ws}/failed-events`, ({ request }) => {
			const provider = new URL(request.url).searchParams.get("provider");
			const content = failedEvents.filter(
				(event) => provider === null || event.provider === provider,
			);
			return reply({
				...emptyJobs,
				content,
				totalElements: content.length,
				totalPages: content.length,
			});
		}),
		http.get(`${ws}/repositories`, () => reply([...story.repositories])),
		http.get(`${ws}/slack/scopes`, () => reply({ missingScopes: [] } satisfies SlackScopes)),
		http.get(`${ws}/slack/channels`, () => reply(channels)),
		http.get(`${ws}/slack/channels/candidates`, () => reply([])),
		http.get(`${ws}/outline/collections`, () => reply([])),
		http.get(`${ws}/connections/outline/api-key`, () => HttpResponse.json(null, { status: 404 })),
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
			reply({ ownProviderAllowed: false } satisfies WorkspaceLlmSettings),
		),
		http.get(`${ws}/model-assignments`, () => reply(modelAssignments)),
		http.get(`${ws}/llm/available-models`, () => reply(availableModels)),
		http.get(`${ws}/llm/connections`, () => reply([])),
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
		http.get(`${ws}/onboarding/settings/links`, () => reply([])),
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
