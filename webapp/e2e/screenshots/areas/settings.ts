import { HttpResponse, http, type JsonBodyType } from "msw";
import { WORKSPACE, daysAgo, story } from "#screenshot-story";

import type {
	AccountAiChoice,
	ConfigAuditEntryView,
	ConnectionDetail,
	ConnectionSummary,
	ConnectionSyncStatus,
	CursorPageDtoConfigAuditEntryView,
	IdentityProviderView,
	IntegrationCatalogEntry,
	NotificationPreferences,
	OffsetPageDtoSyncJob,
	OperatorStatement,
	PasskeyStatus,
	ProductFeedbackSharing,
	PublicActivityChoice,
	PublicActivityPolicy,
	PublicActivityWorkspaceSettings,
	SlackScopes,
	SlackUserPreferences,
	SupportResources,
	SyncResourceState,
	UserSettings,
	WorkspaceLlmSettings,
	WorkspaceLlmUsageReport,
	WorkspaceMembership,
	WorkspaceOnboardingSettings,
	WorkspacePasskeyPolicy,
	WorkspaceProviders,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

const ws = `*/workspaces/${WORKSPACE}`;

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

const slackSync: Wire<ConnectionSyncStatus> = {
	connectionId: 2,
	connectionState: "ACTIVE",
	kind: "SLACK",
	health: "DEGRADED",
	resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
	backfillSupported: false,
	freshness: "STALE",
	lastSuccessfulSyncAt: daysAgo(1),
};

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

const resources: Wire<SyncResourceState>[] = story.repositories.map((name, offset) => ({
	id: offset + 1,
	externalId: name,
	type: "REPOSITORY",
	name,
	state: "SYNCED",
	freshness: "FRESH",
	lastSyncedAt: daysAgo(0),
	counts: [],
}));

const emptyJobs: OffsetPageDtoSyncJob = {
	content: [],
	page: 0,
	size: 20,
	totalElements: 0,
	totalPages: 0,
};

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
		HttpResponse.json({ workspaces: [] } satisfies SlackUserPreferences),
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

const unmeasured = { calls: 0, upperBoundUsd: 0 };

function usage(month: string): Wire<WorkspaceLlmUsageReport> {
	return {
		month,
		byDay: [],
		byJobType: [],
		instanceBudgetChoice: "NOT_CHOSEN",
		instanceBudgetVerdict: "WITHIN",
		instanceTotalCostUsd: 0,
		instancePaused: false,
		instanceUnmeasured: unmeasured,
		ownProviderBudgetChoice: "NOT_CHOSEN",
		ownProviderBudgetVerdict: "WITHIN",
		ownProviderTotalCostUsd: 0,
		ownProviderInUse: false,
		ownProviderPaused: false,
		ownProviderUnmeasured: unmeasured,
		unpricedEventCount: 0,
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
		http.get(`${ws}/connections/2/sync`, () => reply(slackSync)),
		http.get(`${ws}/connections/1/sync/resources`, () => reply(resources)),
		http.get(`${ws}/connections/2/sync/resources`, () => reply([])),
		http.get(`${ws}/connections/:id/sync/jobs`, () => reply(emptyJobs)),
		http.get(`${ws}/connections/2/provider-resource-cleanup`, () => reply(emptyJobs)),
		http.get(`${ws}/repositories`, () => reply([...story.repositories])),
		http.get(`${ws}/slack/scopes`, () => reply({ missingScopes: [] } satisfies SlackScopes)),
		http.get(`${ws}/slack/channels`, () => reply([])),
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
		http.get(`${ws}/llm/available-models`, () => reply([])),
		http.get(`${ws}/llm/connections`, () => reply([])),
		http.get(`${ws}/llm/usage`, ({ request }) =>
			reply(usage(new URL(request.url).searchParams.get("month") ?? "2026-10")),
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
