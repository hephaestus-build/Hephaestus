import { HttpResponse, http } from "msw";

import type {
	AdminWorkspaceDetails,
	AdminWorkspaceHealth,
	AdminWorkspaceView,
	InstanceOverview,
	SilentMode,
	WorkspaceMembership,
} from "@/api/types.gen";
import { usageReport } from "@/areas/ai-models/admin/usage/fixtures";

import { daysAgo, NOW, story } from "#screenshot-story";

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
	refusedWorkspaces: 0,
	workspacesWithoutBudget: 0,
	installationsAwaitingApproval: 0,
	catalogUpdates: 0,
	feedbackToRetry: 0,
	feedbackToCleanUp: 0,
	models: { configured: 1, refused: [], confirmedCostUsd: 38.2, costUnavailable: false },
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
if (orbit === undefined) throw new Error("The scenario needs Orbit Labs.");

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
	sharedModels: [{ id: 21, name: "Course model" }],
	integrations: [
		{ kind: "GITHUB", state: "ACTIVE", problems: [], refused: false },
		{ kind: "SLACK", state: "ACTIVE", problems: ["CREDENTIAL_REFUSED"], refused: true },
	],
};

export const serverHealth: AdminWorkspaceHealth = {
	refusedWorkspaceIds: [orbit.id],
	unchosenBudgetWorkspaceIds: [2],
};
export const silentModeOff: SilentMode = { engaged: false, etag: '"1"' };

export function handlers(_role: WorkspaceMembership["role"], instanceAdmin: boolean) {
	if (!instanceAdmin) return [];
	return [
		http.get("*/admin/overview", () => HttpResponse.json(pilotServer)),
		http.get("*/admin/workspaces/health", () => HttpResponse.json(serverHealth)),
		http.get("*/admin/workspaces", () => HttpResponse.json(pilotWorkspaces)),
		http.get("*/admin/workspaces/1", () => HttpResponse.json(orbitDetails)),
		http.get("*/admin/workspaces/1/usage", () => HttpResponse.json(usageReport("2026-10"))),
		http.get("*/admin/config-audit", () => HttpResponse.json({ content: [] })),
		http.get("*/admin/config-audit/count", () => HttpResponse.json({ total: 0 })),
		http.get("*/admin/settings/silent-mode", () => HttpResponse.json(silentModeOff)),
		http.get("*/admin/restore-barrier", () =>
			HttpResponse.json({
				state: "NONE",
				sends: { content: [] },
				counts: [],
				someNotListed: false,
			}),
		),
		http.get("*/admin/research-disclosures/availability", () => HttpResponse.json(false)),
		http.get("*/admin/github-installations", () => HttpResponse.json([])),
	];
}
