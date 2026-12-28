import { HttpResponse, http } from "msw";

import { daysAgo, minutesAgo, NOW, WORKSPACE, story } from "#screenshot-story";
import type {
	OffsetPageDtoReviewSummary,
	ReviewOverview,
	ReviewQueue,
	ReviewSummary,
	ReviewTiming,
	WorkspaceMembership,
	WorkspaceOverview,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

const work = [
	story.work.retries,
	story.work.paging,
	story.work.metrics,
	story.work.cache,
	...[
		["#232", "Set the client timeout together with the retry policy"],
		["#233", "Report failed dashboard requests"],
		["#238", "Set a limit for the ingest queue"],
	].map(([label, title]) => {
		const number = label?.slice(1) ?? "";
		return {
			...story.work.retries,
			id: `pr-${number}`,
			label: label ?? "",
			title: title ?? "",
			url: `https://github.com/orbit-labs/telemetry-service/pull/${number}`,
		};
	}),
];

const reviews: Wire<ReviewSummary>[] = work.map((item, index) => {
	const createdAt = minutesAgo(120 + index * 36).toISOString();
	return {
		activeJobCount: 0,
		audience: { kind: "OPERATIONAL", teamProjectId: null },
		batchId: null,
		change: null,
		completedAt: minutesAgo(114 + index * 36).toISOString(),
		contentState: "SHOWN",
		coverage: [],
		createdAt,
		feedback: {
			delivered: index < 5 ? 2 : 1,
			failed: 0,
			ready: 0,
			rejected: 0,
			replaced: 0,
			unconfirmed: 0,
			withheld: 0,
		},
		feedbackAfterReview: null,
		id: `10000000-0000-4000-8000-${String(index).padStart(12, "0")}`,
		item,
		itemVersion: null,
		jobCount: 1,
		kind: "ITEM",
		model: "GPT-4o mini",
		orderedAt: createdAt,
		origin: index % 2 === 0 ? "EVENT" : "REQUEST",
		practices: [],
		progress: null,
		results: null,
		reviewedVersion: null,
		sealedAt: createdAt,
		setup: null,
		startedBy: null,
		status: "COMPLETE",
		stopReason: null,
		versionKind: "ITEM_REVISION",
	};
});

const queue = {
	asOf: NOW.toISOString(),
	finishedLastDay: reviews.length,
	finishedLastHour: 0,
	finishedPerHourLastDay: reviews.length / 24,
	head: [],
	heldForBudget: 0,
	oldestWaitingSince: null,
	running: 0,
	waiting: 0,
} satisfies Wire<ReviewQueue>;

const feedbackSent = reviews.reduce((total, review) => total + review.feedback.delivered, 0);

function reviewList(query: URLSearchParams) {
	const sorted = query.get("sort") === "OLDEST" ? reviews.toReversed() : reviews;
	return sorted.filter((review) => {
		const from = query.get("from");
		const to = query.get("to");
		const reviewId = query.get("reviewId");
		const statuses = query.getAll("status");
		return (
			(from == null || review.createdAt >= from) &&
			(to == null || review.createdAt < to) &&
			(reviewId == null || review.id === reviewId) &&
			(statuses.length === 0 || statuses.includes(review.status))
		);
	});
}

const overview = {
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
		reviewModel: "GPT-4o mini",
		budget: { spentUsd: 41, budgetUsd: 100 },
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
	practiceUpdates: { total: 1, name: story.waitingUpdate.name },
	reviewActivity: { total: reviews.length, latest: reviews[0]?.createdAt },
	feedbackSent,
} satisfies Wire<WorkspaceOverview>;

export function handlers(role: WorkspaceMembership["role"], instanceAdmin = false) {
	const canAdminister = instanceAdmin || role === "ADMIN" || role === "OWNER";
	const workspace = `*/workspaces/${WORKSPACE}`;
	const base = `${workspace}/overview`;
	const list = `${workspace}/practices/reviews`;
	return [
		http.get(base, () =>
			canAdminister ? HttpResponse.json(overview) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${base}/attention`, () =>
			canAdminister ? HttpResponse.json(true) : new HttpResponse(null, { status: 403 }),
		),
		http.get(list, ({ request }) => {
			if (!canAdminister) {
				return new HttpResponse(null, { status: 403 });
			}
			const query = new URL(request.url).searchParams;
			const filtered = reviewList(query);
			const page = Number(query.get("page") ?? 0);
			const size = Number(query.get("size") ?? 20);
			return HttpResponse.json({
				content: filtered.slice(page * size, (page + 1) * size),
				page,
				size,
				totalElements: filtered.length,
				totalPages: Math.ceil(filtered.length / size),
			} satisfies Wire<OffsetPageDtoReviewSummary>);
		}),
		http.get(`${list}/queue`, () =>
			canAdminister ? HttpResponse.json(queue) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${list}/tab-counts`, ({ request }) =>
			canAdminister
				? HttpResponse.json({
						reviews: reviewList(new URL(request.url).searchParams).length,
						results: 0,
						problems: 0,
						feedback: 0,
					})
				: new HttpResponse(null, { status: 403 }),
		),
		http.get(`${list}/overview`, ({ request }) => {
			if (!canAdminister) {
				return new HttpResponse(null, { status: 403 });
			}
			const query = new URL(request.url).searchParams;
			const from = query.get("from") ?? daysAgo(30);
			const to = query.get("to") ?? NOW.toISOString();
			const rows = reviewList(query);
			const start = `${NOW.toISOString().slice(0, 10)}T00:00:00Z`;
			return HttpResponse.json({
				bucket: "DAY",
				buckets: [{ start, reviews: rows.length, results: 0, feedback: null }],
				feedback: null,
				from,
				to,
				practices: [],
				results: null,
				resultsMarkedIncorrect: null,
				reviews: {
					cancelled: 0,
					complete: rows.length,
					failed: 0,
					partial: 0,
					queued: 0,
					running: 0,
				},
			} satisfies Wire<ReviewOverview>);
		}),
		http.get(`${list}/timing`, ({ request }) => {
			if (!canAdminister) {
				return new HttpResponse(null, { status: 403 });
			}
			const query = new URL(request.url).searchParams;
			const stage = { count: reviewList(query).length, medianSeconds: 360, p90Seconds: 360 };
			const unmeasured = { count: 0, medianSeconds: null, p90Seconds: null };
			return HttpResponse.json({
				asked: unmeasured,
				feedbackWithheldAsMerged: 0,
				finished: stage,
				finishedAfterMerge: 0,
				finishedAfterMergeStartedByMerge: 0,
				finishedShares: null,
				finishedSharesUnavailable: "NO_MEASURED_TIME",
				from: query.get("from") ?? daysAgo(30),
				model: unmeasured,
				posted: unmeasured,
				preparation: unmeasured,
				queue: unmeasured,
				read: unmeasured,
				to: query.get("to") ?? NOW.toISOString(),
				total: stage,
				totalShares: null,
				totalSharesUnavailable: "NO_MEASURED_TIME",
				waitingLong: 0,
			} satisfies Wire<ReviewTiming>);
		}),
	];
}
