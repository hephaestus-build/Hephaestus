import type {
	FeedbackCheck,
	ItemEvent,
	ItemRef,
	ItemTrace,
	OwnItemReview,
	PracticeTraceEntry,
	CheckList,
	ReviewRef,
} from "@/api/types.gen";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import { exampleReference } from "@/stories/integrations/test-data";

/**
 * Typed as the generated views rather than as `Wire<…>` of them, with real `Date`s: these fixtures
 * are handed straight to props. Route tests still serve them through MSW, and `HttpResponse.json`
 * stringifies a `Date` back into the ISO string the wire carries — the same value the client's
 * transformer revives on the way in.
 */

const EVENT_LABELS: Record<string, string> = {
	"github.pull_request.opened": "Opened",
	"github.pull_request.ready": "Marked ready for review",
	"github.pull_request.synchronized": "New commits pushed",
	"github.pull_request.edited": "Edited",
	"github.issue.opened": "Opened",
};

export function eventLabel(name: string): string {
	return EVENT_LABELS[name] ?? name;
}

const NO_CHECKS = { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 };

export function itemRef({
	parentId,
	removedAt,
	...work
}: Parameters<typeof exampleReference>[0] & Pick<ItemRef, "parentId" | "removedAt">) {
	return {
		id: work.id,
		kind: work.kind,
		parentId,
		removedAt,
		reference: exampleReference(work),
	} satisfies ItemRef;
}

// Every list row and every detail header draws its glyph from the provider and its words from the
// kind, so a fixture on a single provider would let a wrong mark or a missing label ship.

export const reviewItem = itemRef({
	id: "42",
	kind: ITEM_KIND.pullRequest,
	provider: "GITHUB",
	nativeLabel: "#1423",
	title: "Cache the workspace member lookup on the review path",
	place: exampleReference({
		provider: "GITHUB",
		kind: "github.repository",
		id: "hephaestus-build/Hephaestus",
		path: "hephaestus-build/Hephaestus",
	}),
	url: "https://github.com/hephaestus-build/Hephaestus/pull/1423",
});

export const gitlabMergeRequest = itemRef({
	id: "43",
	kind: ITEM_KIND.mergeRequest,
	provider: "GITLAB",
	nativeLabel: "!88",
	title: "Move invoice numbering behind the billing boundary",
	place: exampleReference({
		provider: "GITLAB",
		kind: "gitlab.project",
		id: "platform/billing-service",
		path: "platform/billing-service",
	}),
	url: "https://gitlab.example.com/platform/billing-service/-/merge_requests/88",
});

export const slackConversation = itemRef({
	id: "81",
	kind: ITEM_KIND.thread,
	provider: "SLACK",
	nativeLabel: "#engineering",
	title: "How should we roll back the pricing migration?",
	url: "https://example.slack.com/archives/C01/p1721400000",
});

export const outlineDocument = itemRef({
	id: "96",
	kind: ITEM_KIND.document,
	provider: "OUTLINE",
	nativeLabel: "Runbook: restoring a workspace from backup",
	url: "https://docs.example.com/doc/runbook-restore",
});

export const trackerIssue = itemRef({
	id: "204",
	kind: ITEM_KIND.issue,
	provider: "GITHUB",
	nativeLabel: "#204",
	title: "Reviews of documents do not record which version they read",
	place: exampleReference({
		provider: "GITHUB",
		kind: "github.repository",
		id: "hephaestus-build/Hephaestus",
		path: "hephaestus-build/Hephaestus",
	}),
	url: "https://github.com/hephaestus-build/Hephaestus/issues/204",
});

const PULL_REQUEST_1423 = itemRef({
	id: "1423",
	kind: "github.pull_request",
	provider: "GITHUB",
	nativeLabel: "#1423",
	title: "Member-facing review activity: say why a practice stayed quiet",
	url: "https://github.com/hephaestus-build/Hephaestus/pull/1423",
	place: exampleReference({
		provider: "GITHUB",
		kind: "github.repository",
		id: "hephaestus-build/Hephaestus",
		path: "hephaestus-build/Hephaestus",
	}),
});

const ISSUE_1430 = itemRef({
	id: "1430",
	kind: "github.issue",
	provider: "GITHUB",
	nativeLabel: "#1430",
	title: "Define the practice-binding contract",
	url: "https://github.com/hephaestus-build/Hephaestus/issues/1430",
	place: exampleReference({
		provider: "GITHUB",
		kind: "github.repository",
		id: "hephaestus-build/Hephaestus",
		path: "hephaestus-build/Hephaestus",
	}),
});

export const tracedItems: ItemRef[] = [
	PULL_REQUEST_1423,
	itemRef({
		id: "1418",
		kind: "github.pull_request",
		provider: "GITHUB",
		nativeLabel: "#1418",
		title: "Scope review to the branches and repositories a workspace picks",
		url: "https://github.com/hephaestus-build/Hephaestus/pull/1418",
		place: exampleReference({
			provider: "GITHUB",
			kind: "github.repository",
			id: "hephaestus-build/Hephaestus",
			path: "hephaestus-build/Hephaestus",
		}),
	}),
	ISSUE_1430,
	itemRef({
		id: "88",
		kind: "slack.thread",
		provider: "SLACK",
		availability: "REMOVED",
		nativeLabel: "Conversation",
		removedAt: new Date("2026-08-05T08:30:00Z"),
	}),
	itemRef({
		id: "512",
		kind: "outline.document",
		provider: "OUTLINE",
		nativeLabel: "Onboarding: your first week",
		place: exampleReference({
			provider: "OUTLINE",
			kind: "docs.collection",
			id: "Engineering handbook",
			path: "Engineering handbook",
		}),
		url: "https://outline.example.com/doc/onboarding-your-first-week",
	}),
];

const READY_REVIEW = "11111111-1111-1111-1111-111111111111";
const PUSH_REVIEW = "22222222-2222-2222-2222-222222222222";

const readyReview: ReviewRef = {
	id: READY_REVIEW,
	kind: "ITEM",
	item: PULL_REQUEST_1423,
	itemVersion: "27f4e88c",
	origin: "EVENT",
	status: "COMPLETE",
	createdAt: new Date("2026-08-06T10:15:00Z"),
	completedAt: new Date("2026-08-06T10:21:00Z"),
};

const pushReview: ReviewRef = {
	id: PUSH_REVIEW,
	kind: "ITEM",
	item: PULL_REQUEST_1423,
	itemVersion: "b71d0a52",
	origin: "EVENT",
	status: "RUNNING",
	createdAt: new Date("2026-08-07T08:30:00Z"),
};

export const traceReviews: ReviewRef[] = [readyReview, pushReview];

export const itemEvents: ItemEvent[] = [
	{
		id: "event-opened",
		itemId: "1423",
		name: "github.pull_request.opened",
		itemVersion: "27f4e88c",
		occurredAt: new Date("2026-08-05T08:02:00Z"),
		foundBy: "WEBHOOK",
		state: "WITHHELD",
		reason: "GATE_WITHHELD",
		decidedAt: new Date("2026-08-05T08:02:00Z"),
		reviewId: null,
	},
	{
		id: "event-ready",
		itemId: "1423",
		name: "github.pull_request.ready",
		itemVersion: "27f4e88c",
		occurredAt: new Date("2026-08-06T10:15:00Z"),
		foundBy: "WEBHOOK",
		state: "STARTED",
		reason: null,
		decidedAt: new Date("2026-08-06T10:15:00Z"),
		reviewId: READY_REVIEW,
	},
	{
		id: "event-sync-9ab3c410",
		itemId: "1423",
		name: "github.pull_request.synchronized",
		itemVersion: "9ab3c410",
		occurredAt: new Date("2026-08-06T14:48:00Z"),
		foundBy: "SYNC",
		state: "WITHHELD",
		reason: "COOLDOWN_ACTIVE",
		decidedAt: new Date("2026-08-06T14:48:00Z"),
		reviewId: null,
	},
	{
		id: "event-sync-b71d0a52",
		itemId: "1423",
		name: "github.pull_request.synchronized",
		itemVersion: "b71d0a52",
		occurredAt: new Date("2026-08-07T08:30:00Z"),
		foundBy: "WEBHOOK",
		state: "STARTED",
		reason: null,
		decidedAt: new Date("2026-08-07T08:30:00Z"),
		reviewId: PUSH_REVIEW,
	},
	{
		id: "event-edited",
		itemId: "1423",
		name: "github.pull_request.edited",
		itemVersion: "b71d0a52",
		occurredAt: new Date("2026-08-07T09:12:00Z"),
		foundBy: "BACKFILL",
		state: "EXPIRED",
		reason: "PENDING_DEADLINE_EXCEEDED",
		decidedAt: new Date("2026-08-07T10:12:00Z"),
		reviewId: null,
	},
];

const practiceTraceEntries: PracticeTraceEntry[] = [
	{
		practiceSlug: "thin-controllers",
		feedbackMode: "AUTOMATIC",
		reviewOn: {
			events: ["github.pull_request.ready", "github.pull_request.synchronized"],
			state: {},
		},
		about: "AUTHOR",
		review: readyReview,
		checks: { ...NO_CHECKS, notMet: 1, met: 2 },
		withheldReasons: [
			{
				reason: "REPEATS_DELIVERED_NOTE",
				description: "It repeated a point already made on this work.",
				count: 2,
			},
		],
	},
	{
		practiceSlug: "product-language",
		feedbackMode: "AUTOMATIC",
		reviewOn: { events: ["github.pull_request.ready"], state: {} },
		about: "AUTHOR",
		review: readyReview,
		checks: { ...NO_CHECKS, notMet: 2 },
		withheldReasons: [
			{
				reason: "PRACTICE_REQUIRES_APPROVAL",
				description: "This practice waits for an admin to approve its feedback.",
				count: 2,
			},
		],
	},
	{
		practiceSlug: "meaningful-commits",
		feedbackMode: "AUTOMATIC",
		reviewOn: { events: ["github.pull_request.synchronized"], state: {} },
		about: "AUTHOR",
		review: pushReview,
		checks: NO_CHECKS,
		withheldReasons: [],
	},
	{
		practiceSlug: "descriptive-pull-requests",
		feedbackMode: "OFF",
		reviewOn: { events: ["github.pull_request.ready"], state: {} },
		about: null,
		review: readyReview,
		checks: { ...NO_CHECKS, met: 1 },
		withheldReasons: [],
	},
	{
		practiceSlug: "timely-review-response",
		feedbackMode: "AUTOMATIC",
		reviewOn: { events: ["github.pull_request_review.submitted"], state: {} },
		about: "REVIEWER",
		review: null,
		checks: NO_CHECKS,
		withheldReasons: [],
	},
	{
		practiceSlug: "discussion-hygiene",
		feedbackMode: "AUTOMATIC",
		reviewOn: { events: ["settled"], state: {} },
		about: "AUTHOR",
		review: null,
		checks: NO_CHECKS,
		withheldReasons: [],
	},
];

export const deniedFeedbackCheck: FeedbackCheck = {
	stage: "EGRESS",
	allowed: false,
	reason: "REVIEWED_VERSION_CHANGED",
	checkedAt: new Date("2026-08-06T10:20:30Z"),
	facts: {
		inScope: true,
		modelAllowed: true,
		deliveryEnabled: true,
		evidenceAllowed: true,
		incorrectBasis: false,
		currentVersion: false,
		approvalCurrent: true,
		writeStarted: false,
	},
};

export const itemTrace: ItemTrace = {
	item: PULL_REQUEST_1423,
	events: itemEvents,
	reviews: traceReviews,
	practices: practiceTraceEntries,
};

export const untouchedItemTrace: ItemTrace = {
	item: ISSUE_1430,
	events: [
		{
			id: "event-issue-opened",
			itemId: "1430",
			name: "github.issue.opened",
			itemVersion: "1",
			occurredAt: new Date("2026-08-05T11:02:00Z"),
			foundBy: "SYNC",
			state: "WITHHELD",
			reason: "NO_ACTIVE_PRACTICE",
			decidedAt: new Date("2026-08-05T11:02:00Z"),
			reviewId: null,
		},
	],
	reviews: [],
	practices: [
		{
			practiceSlug: "issue-hygiene",
			feedbackMode: "OFF",
			reviewOn: { events: ["github.issue.opened"], state: {} },
			about: "AUTHOR",
			review: null,
			checks: NO_CHECKS,
			withheldReasons: [],
		},
	],
};

const ownCheck = (
	fields: Pick<CheckList, "id" | "practiceSlug" | "practiceName" | "outcome"> & Partial<CheckList>,
): CheckList => ({
	reviewId: READY_REVIEW,
	item: PULL_REQUEST_1423,
	origin: "EVENT",
	recordedAt: new Date("2026-08-06T10:19:00Z"),
	currentness: "CURRENT",
	problems: [],
	...fields,
});

export const notMetOwnCheck = ownCheck({
	id: "00000000-0000-0000-0000-0000000001a1",
	practiceSlug: "thin-controllers",
	practiceName: "Thin controllers",
	outcome: "NOT_MET",
	severity: "MAJOR",
	summary: "Two controllers query the database directly",
	problems: [
		{
			id: "00000000-0000-0000-0000-0000000002a1",
			severity: "MAJOR",
			summary: "OrderController builds its own SQL",
		},
		{
			id: "00000000-0000-0000-0000-0000000002a2",
			severity: "MINOR",
			summary: "InvoiceController reads the repository inline",
		},
	],
});

export const metOwnCheck = ownCheck({
	id: "00000000-0000-0000-0000-0000000001a2",
	practiceSlug: "descriptive-pull-requests",
	practiceName: "Descriptive pull requests",
	outcome: "MET",
});

export const inapplicableOwnCheck = ownCheck({
	id: "00000000-0000-0000-0000-0000000001a3",
	practiceSlug: "product-language",
	practiceName: "Product language",
	outcome: "DOES_NOT_APPLY",
	summary: "The change touches no copy",
});

export const ownChecks: CheckList[] = [notMetOwnCheck, metOwnCheck, inapplicableOwnCheck];

export const ownItemTrace: OwnItemReview = {
	item: PULL_REQUEST_1423,
	review: readyReview,
	events: [
		{
			name: "github.pull_request.opened",
			displayName: "Opened",
			occurredAt: new Date("2026-08-05T08:02:00Z"),
		},
		{
			name: "github.pull_request.ready",
			displayName: "Marked ready for review",
			occurredAt: new Date("2026-08-06T10:15:00Z"),
		},
	],
	checks: ownChecks,
};

export function tracedItem(itemId: string) {
	const match = tracedItems.find((candidate) => candidate.id === itemId);
	if (!match) {
		throw new Error(`No traced-item fixture with id ${itemId}`);
	}
	return match;
}
