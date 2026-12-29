import type { WorkspaceOverview } from "./records";

export const healthy = {
	checkedAt: new Date("2026-10-20T09:30:00Z"),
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
		reviewModel: "Spruce",
		budget: { spentUsd: 41, budgetUsd: 100 },
	},
	integrations: { connected: ["GITHUB", "GITLAB", "OUTLINE", "SLACK"], faults: [] },
	silentMode: false,
	commentDelivery: { failed: false, unconfirmed: false },
	practicesChosen: true,
	hasRuns: true,
	firstReviewAvailable: true,
	practiceUpdates: { total: 0 },
} satisfies WorkspaceOverview;
