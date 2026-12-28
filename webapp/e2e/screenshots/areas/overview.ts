import { HttpResponse, http } from "msw";

import { daysAgo, minutesAgo, NOW, WORKSPACE, story } from "#screenshot-story";
import type {
	OffsetPageDtoReviewSummary,
	ReviewOverview,
	ReviewProblem,
	ReviewQueue,
	ReviewResult,
	ReviewResultCounts,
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

const practices = [
	{
		...story.feedback.verify,
		practice: {
			...story.feedback.verify.practice,
			slug: "review-ready-work-state-how-to-verify-the-change",
		},
		group: {
			slug: "review-ready-work",
			name: "Packaging work for review",
			color: "blue",
			icon: "PackageCheck",
		},
	},
	{
		...story.feedback.tests,
		practice: {
			...story.feedback.tests.practice,
			slug: "testing-discipline-include-tests-with-the-change",
		},
		group: {
			slug: "testing-discipline",
			name: "Testing your changes",
			color: "amber",
			icon: "TestTube",
		},
	},
] as const;

function outcomes(results: readonly Pick<ReviewResult, "outcome">[]): ReviewResultCounts {
	return {
		met: results.filter(({ outcome }) => outcome === "MET").length,
		notMet: results.filter(({ outcome }) => outcome === "NOT_MET").length,
		doesNotApply: 0,
		couldNotDetermine: 0,
	};
}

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

const results: Wire<ReviewResult>[] = reviews.flatMap((review, index) =>
	practices.map(({ practice, headline }, practiceIndex): Wire<ReviewResult> => {
		const failed = (index + practiceIndex) % 3 === 1;
		const suffix = String(index * practices.length + practiceIndex).padStart(12, "0");
		const problems = failed
			? [{ id: `30000000-0000-4000-8000-${suffix}`, severity: "MINOR" as const, summary: headline }]
			: [];
		return {
			acceptedAt: null,
			anchors: [],
			capturedAt: review.createdAt,
			currentness: "CURRENT",
			feedback: review.feedback,
			id: `20000000-0000-4000-8000-${suffix}`,
			item: review.item,
			markedIncorrectAt: null,
			notRead: null,
			origin: review.origin,
			outcome: failed ? "NOT_MET" : "MET",
			practiceName: practice.name,
			practiceSlug: practice.slug,
			problemCount: problems.length,
			problems,
			recordedAt: review.completedAt ?? review.createdAt,
			reviewId: review.id,
			severity: failed ? "MINOR" : null,
			summary: failed ? headline : null,
			unverifiableReason: null,
			withheld: false,
		};
	}),
);

const problems: Wire<ReviewProblem>[] = results.flatMap((result) =>
	result.problems.map(({ id, severity, summary }): Wire<ReviewProblem> => ({
		acceptedAt: null,
		capturedAt: result.capturedAt,
		currentness: result.currentness,
		endLine: null,
		evidenceHidden: false,
		group: practices.find(({ practice }) => practice.slug === result.practiceSlug)?.group ?? null,
		id,
		item: result.item,
		markedIncorrectAt: null,
		path: null,
		practiceName: result.practiceName,
		practiceSlug: result.practiceSlug,
		recordedAt: result.recordedAt,
		resultId: result.id,
		reviewId: result.reviewId,
		severity,
		side: null,
		sourceKind: null,
		startLine: null,
		summary,
		unverifiableReason: null,
	})),
);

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

function reviewScope(query: URLSearchParams) {
	const reviewIds = new Set(reviewList(query).map(({ id }) => id));
	const practiceSlugs = query.getAll("practiceSlug");
	const groupSlugs = query.getAll("groupSlug");
	const groupPracticeSlugs = new Set<string>(
		practices
			.filter(({ group }) => groupSlugs.includes(group.slug))
			.map(({ practice }) => practice.slug),
	);
	const includes = (row: { reviewId: string; practiceSlug: string }) =>
		reviewIds.has(row.reviewId) &&
		(practiceSlugs.length === 0 || practiceSlugs.includes(row.practiceSlug)) &&
		(groupSlugs.length === 0 || groupPracticeSlugs.has(row.practiceSlug));
	return { results: results.filter(includes), problems: problems.filter(includes) };
}

function pageOf<T>(rows: readonly T[], query: URLSearchParams) {
	const page = Number(query.get("page") ?? 0);
	const size = Number(query.get("size") ?? 20);
	return {
		content: rows.slice(page * size, (page + 1) * size),
		page,
		size,
		totalElements: rows.length,
		totalPages: Math.ceil(rows.length / size),
	};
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
			return HttpResponse.json(
				pageOf(
					reviewList(query).map((review) => ({
						...review,
						results: outcomes(results.filter(({ reviewId }) => reviewId === review.id)),
					})),
					query,
				) satisfies Wire<OffsetPageDtoReviewSummary>,
			);
		}),
		http.get(`${list}/queue`, () =>
			canAdminister ? HttpResponse.json(queue) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${list}/tab-counts`, ({ request }) => {
			if (!canAdminister) {
				return new HttpResponse(null, { status: 403 });
			}
			const query = new URL(request.url).searchParams;
			const scoped = reviewScope(query);
			return HttpResponse.json({
				reviews: reviewList(query).length,
				results: scoped.results.length,
				problems: scoped.problems.length,
				feedback: 0,
			});
		}),
		http.get(`${list}/results`, ({ request }) => {
			const query = new URL(request.url).searchParams;
			const selectedOutcomes = query.getAll("outcome");
			return canAdminister
				? HttpResponse.json(
						pageOf(
							reviewScope(query).results.filter(
								({ outcome }) =>
									selectedOutcomes.length === 0 || selectedOutcomes.includes(outcome),
							),
							query,
						),
					)
				: new HttpResponse(null, { status: 403 });
		}),
		http.get(`${list}/problems`, ({ request }) => {
			const query = new URL(request.url).searchParams;
			const severities = query.getAll("severity");
			return canAdminister
				? HttpResponse.json(
						pageOf(
							reviewScope(query).problems.filter(
								({ severity }) => severities.length === 0 || severities.includes(severity),
							),
							query,
						),
					)
				: new HttpResponse(null, { status: 403 });
		}),
		http.get(`${list}/overview`, ({ request }) => {
			if (!canAdminister) {
				return new HttpResponse(null, { status: 403 });
			}
			const query = new URL(request.url).searchParams;
			const from = query.get("from") ?? daysAgo(30);
			const to = query.get("to") ?? NOW.toISOString();
			const rows = reviewList(query);
			const scoped = reviewScope(query);
			const start = `${NOW.toISOString().slice(0, 10)}T00:00:00Z`;
			return HttpResponse.json({
				bucket: "DAY",
				buckets: [{ start, reviews: rows.length, results: scoped.results.length, feedback: null }],
				feedback: null,
				from,
				to,
				practices:
					rows.length === 0
						? []
						: practices.map(({ practice, group }) => ({
								practiceName: practice.name,
								practiceSlug: practice.slug,
								group,
								feedback: null,
								results: outcomes(
									scoped.results.filter(({ practiceSlug }) => practiceSlug === practice.slug),
								),
								resultsMarkedIncorrect: 0,
							})),
				results: outcomes(scoped.results),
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
			const count = reviewList(query).length;
			const unmeasured = { count: 0, medianSeconds: null, p90Seconds: null };
			const stage = (seconds: number) =>
				count === 0 ? unmeasured : { count, medianSeconds: seconds, p90Seconds: seconds };
			const shares = {
				asked: 0,
				queue: 35 / 360,
				preparation: 42 / 360,
				model: 283 / 360,
				runUnsplit: 0,
				posted: null,
			};
			return HttpResponse.json({
				asked: unmeasured,
				feedbackWithheldAsMerged: 0,
				finished: stage(360),
				finishedAfterMerge: 0,
				finishedAfterMergeStartedByMerge: 0,
				finishedShares: count > 0 ? shares : null,
				finishedSharesUnavailable: count > 0 ? null : "NO_MEASURED_TIME",
				from: query.get("from") ?? daysAgo(30),
				model: stage(283),
				posted: stage(20),
				preparation: stage(42),
				queue: stage(35),
				read: unmeasured,
				to: query.get("to") ?? NOW.toISOString(),
				total: stage(380),
				totalShares:
					count > 0
						? {
								...shares,
								queue: 35 / 380,
								preparation: 42 / 380,
								model: 283 / 380,
								posted: 20 / 380,
							}
						: null,
				totalSharesUnavailable: count > 0 ? null : "NO_MEASURED_TIME",
				waitingLong: 0,
			} satisfies Wire<ReviewTiming>);
		}),
	];
}
