import { HttpResponse, http } from "msw";

import type { WorkspaceMembership, WorkspaceOverview } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

import { NOW, WORKSPACE, story } from "../story";

const orbitOverview = {
	checkedAt: NOW.toISOString(),
	reviews: { automatic: true, onRequest: true, sourceReady: true, faults: [] },
	feedback: { paused: false, automatic: true, onRequest: false, workCopyEnabled: true },
	models: {
		reviewReady: true,
		chatReady: true,
		reviewNeedsBudget: false,
		budgetReached: false,
		unpricedUsage: false,
		reviewUnavailable: false,
		chatUnavailable: false,
	},
	integrations: {
		connected: ["GITHUB", "SLACK"],
		faults: [
			{
				tool: "SLACK",
				cause: "CREDENTIAL_REFUSED",
				action: "RECONNECT",
				openedAt: story.slackRefusedSince,
			},
		],
	},
	commentDeliveryFailed: false,
	silentMode: false,
	practicesChosen: true,
	firstReviewAvailable: true,
	pendingPracticeUpdates: 1,
} satisfies Wire<WorkspaceOverview>;

export function handlers(role: WorkspaceMembership["role"], instanceAdmin = false) {
	const canAdminister = instanceAdmin || role === "ADMIN" || role === "OWNER";
	const base = `*/workspaces/${WORKSPACE}/overview`;
	return [
		http.get(base, () =>
			canAdminister ? HttpResponse.json(orbitOverview) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${base}/attention`, () =>
			canAdminister ? HttpResponse.json(true) : new HttpResponse(null, { status: 403 }),
		),
	];
}
