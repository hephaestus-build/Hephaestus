import { HttpResponse, http } from "msw";
import { sourceTool } from "@/domain/items/item-kinds";

import type {
	ItemRef,
	ReviewAnswers,
	ReviewFeedback,
	ReviewQuestions,
	ReviewSummary,
} from "@/api/types.gen";
import { hasText } from "@/lib/text";
import { itemTrace } from "@/mocks/fixtures/review-items";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { reviewCallsHandler } from "@/mocks/handlers";
import { isPartialDelivery } from "@/modules/mentoring/conversations/own-delivery-state-defs";

import { practiceReviewTiming, practiceReviewOverview } from "@/mocks/fixtures/review-overview";
import {
	busyReviewQueue,
	feedbackDetail,
	feedbackIdsFrom,
	feedbackPracticeSlugs,
	itemTraceOf,
	destinationCounts,
	mergedPullRequestFacts,
	openIssueFacts,
	practiceNameOf,
	reasonCounts,
	reviewDetail,
	reviewDetailCompleted,
	reviewFeedback,
	reviews,
	reviewTraceOf,
	workspaceMembers,
	workspacePractices,
} from "@/mocks/fixtures/review-records";
import { exampleEntry } from "@/modules/learning/entry/learning-examples";

const PAGE_SIZE = 25;

/** One question that two reviews answered. */
const reviewedQuestions = {
	questions: [
		{
			id: 7,
			question: "Does a test fail without the change?",
			asked: true,
			status: "NEEDS_ATTENTION",
			outcomes: [],
			basedOn: ["ships-tests-with-the-change"],
			relevantTo: [],
			work: { met: 1, partlyMet: 0, notMet: 1, inconclusive: 0, notApplicable: 0 },
		},
	],
	entries: [],
	otherFindings: 0,
} satisfies ReviewQuestions;

// Match repeated and comma-separated values supported by the generated client.
function values(url: URL, name: string): string[] {
	return url.searchParams
		.getAll(name)
		.flatMap((value) => value.split(","))
		.filter(Boolean);
}

function single(url: URL, name: string): string | undefined {
	return url.searchParams.get(name) ?? undefined;
}

function matches(selected: string[], actual: string | null | undefined): boolean {
	return selected.length === 0 || (hasText(actual) && selected.includes(actual));
}

function matchesAny(selected: string[], actual: readonly (string | null)[]): boolean {
	return (
		selected.length === 0 || actual.some((value) => hasText(value) && selected.includes(value))
	);
}

function flag(url: URL, name: string, actual: boolean): boolean {
	const asked = single(url, name);
	return asked === undefined || asked === String(actual);
}

function equals(url: URL, name: string, actual: string | null | undefined): boolean {
	const asked = single(url, name);
	return !hasText(asked) || asked === actual;
}

function withinScope(url: URL, row: { reviewId: string; item: ItemRef | null }) {
	return (
		equals(url, "reviewId", row.reviewId) &&
		equals(url, "itemId", row.item?.id) &&
		equals(url, "itemKind", row.item?.kind)
	);
}

// Date filters include from and exclude to.
function withinDates(url: URL, at: Date) {
	const from = single(url, "from");
	const to = single(url, "to");
	if (hasText(from) && at < new Date(from)) {
		return false;
	}
	if (hasText(to) && at >= new Date(to)) {
		return false;
	}
	return true;
}

function pageOf<T>(rows: readonly T[], url: URL) {
	const number = Number(single(url, "page") ?? 0);
	const size = Number(single(url, "size") ?? PAGE_SIZE);
	return {
		content: rows.slice(number * size, number * size + size),
		page: number,
		size,
		totalElements: rows.length,
		totalPages: Math.max(1, Math.ceil(rows.length / size)),
	};
}

function offsetPage(rows: readonly unknown[], url: URL) {
	return HttpResponse.json(pageOf(rows, url));
}

function inPracticeScope(url: URL, practiceSlugs: readonly string[]) {
	return matchesAny(values(url, "practiceSlug"), practiceSlugs);
}

function filterFeedback(rows: readonly ReviewFeedback[], url: URL) {
	const checkId = single(url, "checkId");
	const fromResult = hasText(checkId) ? feedbackIdsFrom(checkId) : undefined;
	return rows.filter(
		(row) =>
			withinScope(url, row) &&
			(fromResult === undefined || fromResult.has(row.id)) &&
			withinDates(url, row.createdAt) &&
			inPracticeScope(url, feedbackPracticeSlugs(row.id)) &&
			matches(values(url, "destination"), row.destination) &&
			matches(values(url, "state"), row.state) &&
			equals(url, "tool", row.item === null ? undefined : sourceTool(row.item.kind)) &&
			matches(values(url, "stopReason"), row.stopReason) &&
			flag(url, "withdrawn", row.withdrawn) &&
			flag(url, "partlyDelivered", isPartialDelivery(row)),
	);
}

function filterReviews(rows: readonly ReviewSummary[], url: URL) {
	return rows.filter(
		(row) =>
			withinScope(url, { reviewId: row.id, item: row.item }) &&
			matches(values(url, "status"), row.status) &&
			equals(url, "kind", row.kind) &&
			inPracticeScope(
				url,
				row.workflows.map(({ key }) => key),
			) &&
			withinDates(url, row.createdAt),
	);
}

/** The fixtures come newest first, as the server sends them; `OLDEST` turns them round. */
function byTime<T>(rows: readonly T[], url: URL): readonly T[] {
	return single(url, "sort") === "OLDEST" ? [...rows].reverse() : rows;
}

function reviewedItems(): ItemRef[] {
	const byId = new Map<string, ItemRef>();
	for (const review of reviews) {
		byId.set(review.item.id, review.item);
	}
	return [...byId.values()];
}

function itemNamed(itemId: string): ItemRef {
	return reviewedItems().find((item) => item.id === itemId) ?? { ...itemTrace.item, id: itemId };
}

function reviewOfItem(itemId: string): ReviewSummary | undefined {
	return reviews.find((review) => review.item.id === itemId);
}

export interface ReviewMockOptions {
	feedback?: ReviewFeedback[];
	role?: Parameters<typeof ownMembership>[0];
}

/** Place overrides before these handlers; MSW uses the first match. */
export function reviewHandlers({ feedback, role = "ADMIN" }: ReviewMockOptions = {}) {
	const feedbackRows = feedback ?? reviewFeedback;
	return [
		// The parent gate reads the member list; both workspaces are used by these review fixtures.
		http.get("*/workspaces", () =>
			HttpResponse.json([
				workspaceListItem("acme", { practicesEnabled: true }),
				workspaceListItem("other", { id: 2, practicesEnabled: true }),
			]),
		),
		http.get("*/workspaces/:workspaceSlug/work/items/:itemId", ({ params }) =>
			HttpResponse.json({
				item: itemNamed(String(params.itemId)),
				asOf: new Date("2026-10-19T13:40:00Z"),
				history: [],
				relations: [],
				actions: [{ kind: "REQUEST_REVIEW", allowed: true }],
			}),
		),
		// One fixed range whatever `from` asked for: the overview's counts are the server's
		// arithmetic, and a story reads them rather than proving them.
		http.get("*/workspaces/:workspaceSlug/practices/reviews/overview", () =>
			HttpResponse.json(practiceReviewOverview),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/timing", () =>
			HttpResponse.json(practiceReviewTiming),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/queue", () =>
			HttpResponse.json(busyReviewQueue),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/tab-counts", ({ request }) => {
			const shared = new URL(request.url);
			const reviewsScope = new URL(shared);
			reviewsScope.searchParams.delete("itemKind");
			return HttpResponse.json({
				reviews: filterReviews(reviews, reviewsScope).length,
				checks: reviewedQuestions.questions.length,
				findings: 0,
				feedback: filterFeedback(feedbackRows, shared).length,
			});
		}),
		http.get("*/workspaces/:workspaceSlug/reviews/questions", () =>
			HttpResponse.json(reviewedQuestions),
		),
		http.get("*/workspaces/:workspaceSlug/reviews/findings", () =>
			HttpResponse.json({ content: [] }),
		),
		...feedbackHandlers(feedbackRows),
		...reviewDetailHandlers(),
		...itemHandlers(),
		...learningHandlers(),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership(role)),
		),
		http.get("*/workspaces/:workspaceSlug/members", ({ request }) =>
			HttpResponse.json(offsetPage(workspaceMembers, new URL(request.url))),
		),
	];
}

/**
 * The feedback list, its counts by destination and by reason, and one piece's detail. The counts come before the detail because their paths overlap.
 */
export function feedbackHandlers(rows: readonly ReviewFeedback[] = reviewFeedback) {
	return [
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback", ({ request }) => {
			const url = new URL(request.url);
			const filtered = filterFeedback(rows, url);
			// The fixture is newest first, as the endpoint's default order is.
			return offsetPage(byTime(filtered, url), url);
		}),
		...feedbackCountHandlers(rows),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId", ({ params }) =>
			HttpResponse.json(feedbackDetail(String(params.feedbackId))),
		),
	];
}

/**
 * The counts the feedback list's own filter selects, by destination and by reason. A test that answers
 * `feedback/:feedbackId` itself puts these before it, since that path would take them too.
 */
export function feedbackCountHandlers(rows: readonly ReviewFeedback[] = reviewFeedback) {
	return [
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/destinations", ({ request }) =>
			HttpResponse.json(destinationCounts(filterFeedback(rows, new URL(request.url)))),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/reasons", ({ request }) =>
			HttpResponse.json(reasonCounts(filterFeedback(rows, new URL(request.url)))),
		),
	];
}

function reviewDetailHandlers() {
	return [
		http.get("*/workspaces/:workspaceSlug/practices/reviews", ({ request }) => {
			const url = new URL(request.url);
			return offsetPage(byTime(filterReviews(reviews, url), url), url);
		}),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId", ({ params }) =>
			HttpResponse.json(reviewDetail(String(params.reviewId))),
		),
		reviewCallsHandler,
		http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId/answers", () =>
			HttpResponse.json({ criteria: [], findings: [] } satisfies ReviewAnswers),
		),
		// A test that serves a review of its own gets a trace without checks for it.
		http.get("*/workspaces/:workspaceSlug/evaluation/traces/reviews/:reviewId", ({ params }) => {
			const id = String(params.reviewId);
			const known = reviews.some((review) => review.id === id);
			return HttpResponse.json(
				reviewTraceOf(known ? reviewDetail(id) : { ...reviewDetailCompleted, id }),
			);
		}),
		http.post("*/workspaces/:workspaceSlug/practices/reviews/:reviewId/cancel", ({ params }) => {
			const review = reviewDetail(String(params.reviewId));
			const active = review.status === "QUEUED" || review.status === "RUNNING";
			return HttpResponse.json(
				{
					...review,
					status: active ? "CANCELLED" : review.status,
					stopReason: active ? "CANCELLED_BY_ADMIN" : review.stopReason,
					activeJobCount: 0,
				},
				{ status: active ? 202 : 200 },
			);
		}),
	];
}

function itemHandlers() {
	return [
		http.get("*/workspaces/:workspaceSlug/practices/items", ({ request }) => {
			const url = new URL(request.url);
			const kind = single(url, "itemKind");
			return offsetPage(
				reviewedItems().filter((item) => !hasText(kind) || item.kind === kind),
				url,
			);
		}),
		http.get("*/workspaces/:workspaceSlug/evaluation/traces/items/:itemId", ({ params }) => {
			const itemId = String(params.itemId);
			const review = reviewOfItem(itemId);
			return HttpResponse.json(
				review === undefined ? { ...itemTrace, item: itemNamed(itemId) } : itemTraceOf(review),
			);
		}),
		http.get("*/workspaces/:workspaceSlug/practices/items/:itemId/facts", ({ params }) => {
			const item = itemNamed(String(params.itemId));
			if (item.kind === "github.pull_request") {
				return HttpResponse.json({ ...mergedPullRequestFacts, item });
			}
			if (item.kind === "github.issue") {
				return HttpResponse.json({ ...openIssueFacts, item });
			}
			return HttpResponse.json({ item, facts: [] });
		}),
	];
}

/** What Learning says about each practice of the workspace. */
export const PRACTICE_GUIDE = exampleEntry("ships-tests-with-the-change");

function learningHandlers() {
	return [
		http.get("*/workspaces/:workspaceSlug/learning/entries", () =>
			HttpResponse.json(workspacePractices),
		),
		http.get<{ key: string }>("*/workspaces/:workspaceSlug/learning/entries/:key", ({ params }) =>
			HttpResponse.json({
				...PRACTICE_GUIDE,
				key: params.key,
				name: practiceNameOf(params.key),
			}),
		),
	];
}
