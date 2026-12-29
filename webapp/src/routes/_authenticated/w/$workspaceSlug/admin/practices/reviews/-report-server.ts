import { HttpResponse, http, type JsonBodyType } from "msw";
import type {
	CursorPageDtoScanReportItem,
	ReviewDetail,
	ScanCounts,
	ScanReport,
	ScanReportProblem,
} from "@/api/types.gen";
import {
	COMPLETE_COUNTS,
	ITEM_ENTRIES,
	problemEntry,
	repositoryReview,
	type RepositoryReview,
	reviewReport,
	RUNNING_COUNTS as SHARED_RUNNING_COUNTS,
} from "@/areas/reviews/admin/practice-reviews/report/fixtures";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { OVERVIEW_FIXTURE } from "@/stories/practice-profile-story-mock-data";
import { toWire } from "@/test/to-wire";

const RUNNING_COUNTS: ScanCounts = {
	...SHARED_RUNNING_COUNTS,
	reviewed: 1,
	notMet: 0,
	problems: 0,
	openProblems: 0,
};
const COUNTS: ScanCounts = { ...COMPLETE_COUNTS, openProblems: 3 };

/** A repository review in the given state, as both of its reads describe it. */
export function reviewIn(
	status: ReviewDetail["status"],
	overrides: Partial<RepositoryReview> = {},
): RepositoryReview {
	const active = status === "QUEUED" || status === "RUNNING";
	return repositoryReview({
		status,
		counts: active ? RUNNING_COUNTS : COUNTS,
		createdAt: new Date("2026-10-14T09:00:00Z"),
		completedAt: active ? null : new Date("2026-10-14T09:20:00Z"),
		...overrides,
	});
}
export const REVIEW_ID = repositoryReview().id;

export function wireReport(
	review: RepositoryReview,
	overrides: Partial<Wire<ScanReport>> = {},
): Wire<ScanReport> {
	return {
		...toWire(
			reviewReport(review, {
				practices: [],
				withheldReasons: [],
				notReviewedReasons: [],
				problemChanges: { new: 1, unchanged: 1, updated: 0, absent: 2 },
			}),
		),
		...overrides,
	};
}
type WireItemsPage = Wire<CursorPageDtoScanReportItem>;
export type WireProblem = Wire<ScanReportProblem>;

export const ITEMS_PAGE: WireItemsPage = {
	content: toWire(ITEM_ENTRIES).map((item) =>
		item.status === "NOT_REVIEWED" ? { ...item, reason: "SOMETHING_THE_PAGE_DOES_NOT_KNOW" } : item,
	),
};

function wireProblem(
	id: string,
	summary: string,
	baselineState: WireProblem["baselineState"],
	absentReason: "REPAIRED" | null = null,
): WireProblem {
	return toWire(problemEntry(id, summary, baselineState, { absentReason }));
}

export const PROBLEMS: WireProblem[] = [
	wireProblem("p-1", "A failed upload is logged and then ignored.", "NEW"),
	wireProblem("p-2", "The retry swallows the timeout.", "UNCHANGED"),
	wireProblem("p-4", "The parser returns null on bad input.", "ABSENT"),
	wireProblem("p-5", "The upload ignores the server refusal.", "ABSENT", "REPAIRED"),
];

/** Install base handlers first so each test can prepend its own overrides. */
export function adminHandlers() {
	return [
		http.get("*/api/user/home/activity", () => HttpResponse.json({ hasNew: false })),
		http.get("*/workspaces/:workspaceSlug/practice-profile/overview", () =>
			HttpResponse.json(OVERVIEW_FIXTURE),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
		),
	];
}

export function failingUntilRecovered(body: JsonBodyType) {
	let failing = true;
	return {
		recover: () => {
			failing = false;
		},
		respond: () =>
			failing
				? HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 })
				: HttpResponse.json(body),
	};
}
