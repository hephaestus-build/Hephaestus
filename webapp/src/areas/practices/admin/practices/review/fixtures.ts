import type {
	AccountRef,
	ItemRef,
	FeedbackSettings,
	ReviewSettings,
	PracticeSettings,
	ReviewBatch,
	ReviewSchedule,
} from "@/api/types.gen";
import { ITEM_KIND } from "@/lib/item-kinds";
import type { WorkOption } from "@/lib/work-options";
import { exampleReference } from "@/stories/integrations/test-data";

export const documentOption = {
	key: "outline.document",
	statuses: [],
	provider: "OUTLINE",
	kind: ITEM_KIND.document,
	group: "Documents",
	name: { one: "document", many: "documents" },
	part: { one: "section", many: "sections" },
	roles: ["AUTHOR"],
	events: [{ key: "docs.document.published", label: "Published", versionScheme: "CONTENT_DIGEST" }],
	peopleRoles: [],
	onWork: [],
} satisfies WorkOption;

export const boardOption = {
	key: "figma.board",
	statuses: [],
	provider: "FIGMA",
	kind: ITEM_KIND.board,
	group: "Boards",
	name: { one: "board", many: "boards" },
	part: { one: "section", many: "sections" },
	roles: [],
	events: [],
	peopleRoles: [],
	onWork: [],
} satisfies WorkOption;

export function repository(id: string, path: string, provider: string, host?: string) {
	return {
		id,
		kind: ITEM_KIND.repository,
		reference: exampleReference({ id, path, provider, host, kind: ITEM_KIND.repository }),
	} satisfies ItemRef;
}

export function reviewSettings(overrides: Partial<ReviewSettings> = {}): ReviewSettings {
	return {
		etag: '"0"',
		generatedPaths: {},
		reviewScope: {
			people: "ALL",
			repositories: "ALL",
			accountIds: [],
			selectedRepositories: [],
		},
		scopeSummary: {
			monitoredRepositories: 3,
			selectedRepositories: 3,
			eligiblePeople: 8,
			selectedPeople: 8,
			recentReviewVolume: 42,
			estimateWindowDays: 30,
		},
		...overrides,
	};
}

export function practiceSettings(overrides: Partial<PracticeSettings> = {}): PracticeSettings {
	return {
		etag: '"0"',
		defaultFeedbackMode: "AUTOMATIC",
		defaultFeedbackModeOverride: null,
		workCopyEnabled: false,
		...overrides,
	};
}

export function feedbackSettings(overrides: Partial<FeedbackSettings> = {}): FeedbackSettings {
	return { etag: '"0"', deliveryStatus: "ACTIVE", ...overrides };
}

export const adaAccount: AccountRef = {
	id: "7",
	status: "ACTIVE",
	displayName: "Ada Lovelace",
	identities: [
		{
			reference: exampleReference({
				provider: "GITHUB",
				kind: "identity",
				id: "7",
				nativeLabel: "ada",
				title: "Ada Lovelace",
			}),
		},
	],
};

// Prop fixtures bypass response transformation and therefore supply Dates directly.
export function reviewSchedule(overrides: Partial<ReviewSchedule> = {}): ReviewSchedule {
	return {
		id: "22222222-2222-2222-2222-222222222222",
		itemKind: "scm.pull_request",
		cadence: "DAILY",
		lookbackDays: 2,
		budgetUsd: null,
		enabled: true,
		nextRunAt: new Date("2026-08-10T02:17:00Z"),
		lastRunAt: new Date("2026-08-09T02:17:00Z"),
		createdBy: adaAccount,
		createdAt: new Date("2026-08-01T09:00:00Z"),
		updatedAt: new Date("2026-08-01T09:00:00Z"),
		version: "0",
		...overrides,
	};
}

export function reviewBatch(overrides: Partial<ReviewBatch> = {}): ReviewBatch {
	return {
		id: "11111111-1111-1111-1111-111111111111",
		origin: "BACKFILL",
		itemKind: "scm.pull_request",
		from: new Date("2026-07-08T00:00:00Z"),
		to: new Date("2026-08-07T00:00:00Z"),
		status: "AWAITING_CONFIRMATION",
		pauseReason: null,
		estimatedItems: 128,
		estimatedCostUsd: "15.36",
		budgetUsd: null,
		submittedCount: 0,
		skippedCount: 0,
		skipReasonCounts: [],
		failedCount: 0,
		requestedBy: adaAccount,
		confirmedBy: null,
		scheduleId: null,
		reviewIds: [],
		targetItemIds: "",
		createdAt: new Date("2026-08-07T09:00:00Z"),
		startedAt: null,
		finishedAt: null,
		etag: '"0"',
		version: "0",
		...overrides,
	};
}
