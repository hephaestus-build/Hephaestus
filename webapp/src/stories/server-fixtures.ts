import { daysAgo, NOW, story } from "#screenshot-story";
import type {
	AdminWorkspaceDetails,
	AdminWorkspaceHealth,
	AdminWorkspaceView,
	ConfigAuditEntryView,
	InstanceOverview,
	SilentMode,
} from "@/api/types.gen";

export const openServer: InstanceOverview = {
	checkedAt: NOW,
	release: {
		history: [],
		running: { channel: "RELEASE", environment: "production", roles: ["SERVER"], version: "1.0.0" },
		status: "CURRENT",
	},
	configuration: [
		{
			id: "auth.login-provider",
			requirement: "REQUIRED",
			status: "SATISFIED",
			subject: "Sign-in providers",
			explanation: "One sign-in provider is active.",
			roles: ["SERVER"],
			documentationUrl: "/admin/settings/sign-in",
		},
	],
	email: { configured: true, waitingForRetry: 0 },
	workspaceCount: 3,
	activeWorkspaces: 3,
	visibleMemberships: 7,
	membershipsWithheld: true,
	refusedWorkspaces: 0,
	workspacesWithoutBudget: 0,
	installationsAwaitingApproval: 0,
	catalogUpdates: 0,
	feedbackToRetry: 0,
	feedbackToCleanUp: 0,
	models: { configured: 1, refused: [], confirmedCostUsd: 38.2, costUnavailable: false },
	recentActivity: [
		{
			id: 4,
			eventType: "LOGIN",
			result: "SUCCESS",
			occurredAt: new Date(NOW.getTime() - 12 * 60_000),
			accountId: story.people.ines.id,
			account: { id: story.people.ines.id, displayName: story.people.ines.name },
		},
		{
			id: 3,
			eventType: "LOGIN_FAILED",
			result: "FAILURE",
			occurredAt: new Date(NOW.getTime() - 24 * 60_000),
		},
	],
};

export const pilotServer: InstanceOverview = {
	...openServer,
	refusedWorkspaces: 1,
	workspacesWithoutBudget: 1,
	catalogUpdates: 1,
};

export const pilotWorkspaces: AdminWorkspaceView[] = Object.values(story.workspaces).map(
	(workspace, index) => ({
		id: index + 1,
		workspaceSlug: workspace.slug,
		displayName: workspace.name,
		status: "ACTIVE",
		accountLogin: workspace.slug,
		providerType: "GITHUB",
		ownerLogin: index === 0 ? story.people.theo.name : undefined,
		hasOwner: index === 0,
		memberCount: index === 0 ? 7 : undefined,
		createdAt: new Date(daysAgo(60)),
	}),
);

const [orbit] = pilotWorkspaces;
if (orbit === undefined) {
	throw new Error("The scenario needs Orbit Labs.");
}

export const courseModel = { id: 21, name: "Course model" };

export const orbitDetails: AdminWorkspaceDetails = {
	workspace: orbit,
	month: "2026-10",
	usage: {
		workspaceSlug: orbit.workspaceSlug,
		displayName: orbit.displayName,
		instanceMonthlyBudgetUsd: 50,
		instanceBudgetChoice: "LIMIT",
		instanceTotalCostUsd: 38.2,
		instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
		instanceBudgetVerdict: "WITHIN",
		instancePaused: false,
		ownProviderBudgetChoice: "NOT_CHOSEN",
		ownProviderTotalCostUsd: 0,
		ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
		ownProviderBudgetVerdict: "WITHIN",
		ownProviderPaused: false,
		ownProviderInUse: false,
		events: 18,
	},
	sharedModels: [courseModel],
	integrations: [
		{ kind: "GITHUB", state: "ACTIVE", problems: [], refused: false },
		{ kind: "SLACK", state: "ACTIVE", problems: ["CREDENTIAL_REFUSED"], refused: true },
	],
};

export const orbitAudit: ConfigAuditEntryView = {
	id: 1,
	elevatedViaInstanceAdmin: false,
	occurredAt: new Date(daysAgo(3)),
	action: "UPDATED",
	entityType: "WORKSPACE_INSTANCE_LLM_BUDGET",
	entityId: String(orbit.id),
	actorKind: "USER",
	actorAccountId: story.people.ines.id,
	actor: { id: story.people.ines.id, displayName: story.people.ines.name },
	workspaceId: orbit.id,
	changedKeys: ["monthlyBudgetUsd"],
	oldValue: JSON.stringify({ monthlyBudgetUsd: 40, choice: "LIMIT" }),
	newValue: JSON.stringify({ monthlyBudgetUsd: 50, choice: "LIMIT" }),
};

export const serverHealth: AdminWorkspaceHealth = {
	refusedWorkspaceIds: [orbit.id],
	unchosenBudgetWorkspaceIds: [2],
};
export const silentModeOff: SilentMode = { engaged: false, etag: '"1"' };
