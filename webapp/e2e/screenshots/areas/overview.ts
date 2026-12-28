import { HttpResponse, http } from "msw";

import type { WorkspaceMembership, WorkspaceOverview } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

const overview = {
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
	commentDeliveryFailed: false,
	silentMode: false,
	practicesChosen: true,
	firstReviewAvailable: true,
	pendingPracticeUpdates: 1,
};

export function handlers(
	role: WorkspaceMembership["role"],
	instanceAdmin: boolean,
	story: { workspaceSlug: string; checkedAt: Date; slackRefusedSince: string },
) {
	const canAdminister = instanceAdmin || role === "ADMIN" || role === "OWNER";
	const base = `*/workspaces/${story.workspaceSlug}/overview`;
	const snapshot = {
		...overview,
		checkedAt: story.checkedAt.toISOString(),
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
	} satisfies Wire<WorkspaceOverview>;
	return [
		http.get(base, () =>
			canAdminister ? HttpResponse.json(snapshot) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${base}/attention`, () =>
			canAdminister ? HttpResponse.json(true) : new HttpResponse(null, { status: 403 }),
		),
	];
}
