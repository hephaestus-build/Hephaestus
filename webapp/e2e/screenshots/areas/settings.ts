import { HttpResponse, http, type JsonBodyType } from "msw";

import type {
	ConfigAuditEntryView,
	ConnectionSyncStatus,
	CursorPageDtoConfigAuditEntryView,
	IntegrationCatalogEntry,
	WorkspaceLlmSettings,
	WorkspaceLlmUsageReport,
	WorkspaceMembership,
	WorkspaceOnboardingSettings,
	WorkspacePasskeyPolicy,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

// oxlint-disable-next-line import/no-relative-parent-imports -- The area fixtures share the screenshot story in their parent directory.
import { WORKSPACE, daysAgo, story } from "../story";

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
		http.get(`${ws}/connections/catalog`, () => reply(integrations)),
		http.get(`${ws}/connections/2/sync`, () => reply(slackSync)),
		http.get(`${ws}/llm/settings`, () =>
			reply({ ownProviderAllowed: false } satisfies WorkspaceLlmSettings),
		),
		http.get(`${ws}/llm/available-models`, () => reply([])),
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
