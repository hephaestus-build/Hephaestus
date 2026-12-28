import { HttpResponse, http } from "msw";

import { daysAgo, minutesAgo, NOW, WORKSPACE, story } from "#screenshot-story";
import type {
	OffsetPageDtoReviewFeedback,
	OffsetPageDtoReviewSummary,
	ReviewFeedback,
	ReviewFeedbackCounts,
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

const currentMinutesAgo = [120, 1440, 3 * 1440, 6 * 1440, 11 * 1440, 17 * 1440, 24 * 1440];
const pastDaysAgo = [32, 35, 38, 42, 48, 52, 57, 59];
const pastWork = pastDaysAgo.map((days, index) => {
	const item = work[index % work.length] ?? story.work.retries;
	return {
		item,
		minutes: days * 1440,
		status: index === 5 ? "PARTIAL" : "COMPLETE",
		delivered: index % 3 === 0 ? 2 : 1,
	};
});

const queuedWork = [
	{ item: story.work.retries, minutes: 8, status: "RUNNING", delivered: 0 },
	{ item: story.work.paging, minutes: 6, status: "QUEUED", delivered: 0 },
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

function deliveries(delivered: number): ReviewFeedbackCounts {
	return { delivered, failed: 0, ready: 0, rejected: 0, replaced: 0, unconfirmed: 0, withheld: 0 };
}

const reviews: Wire<ReviewSummary>[] = [
	...queuedWork.toReversed(),
	...work.map((item, index) => ({
		item,
		minutes: currentMinutesAgo[index] ?? 1440,
		status: "COMPLETE",
		delivered: index < 5 ? 2 : 1,
	})),
	...pastWork,
].map(({ item, minutes, status, delivered }, index) => {
	const createdAt = minutesAgo(minutes).toISOString();
	const active = status === "RUNNING" || status === "QUEUED";
	return {
		activeJobCount: active ? 1 : 0,
		audience: { kind: "OPERATIONAL", teamProjectId: null },
		batchId: null,
		change: null,
		completedAt: active ? null : minutesAgo(minutes - 6).toISOString(),
		contentState: "SHOWN",
		coverage: [],
		createdAt,
		feedback: deliveries(delivered),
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
		sealedAt: active ? null : createdAt,
		setup: null,
		startedBy: null,
		status,
		stopReason: null,
		versionKind: "ITEM_REVISION",
	};
});

const results: Wire<ReviewResult>[] = reviews
	.filter(({ completedAt }) => completedAt !== null)
	.flatMap((review, index) =>
		practices.map(({ practice, headline }, practiceIndex): Wire<ReviewResult> => {
			const failed = (index + practiceIndex) % 3 === 1;
			const suffix = String(index * practices.length + practiceIndex).padStart(12, "0");
			const problems = failed
				? [
						{
							id: `30000000-0000-4000-8000-${suffix}`,
							severity: "MINOR" as const,
							summary: headline,
						},
					]
				: [];
			return {
				acceptedAt: null,
				anchors: [],
				capturedAt: review.createdAt,
				currentness: "CURRENT",
				feedback: deliveries(practiceIndex < review.feedback.delivered ? 1 : 0),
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
	finishedLastDay: 1,
	finishedLastHour: 0,
	finishedPerHourLastDay: 1 / 24,
	head: reviews
		.filter(({ status }) => status === "RUNNING" || status === "QUEUED")
		.map(({ id, status, item, createdAt }) => ({
			reviewId: id,
			jobId: id.replace(/^1/u, "5"),
			status: status === "RUNNING" ? "RUNNING" : "QUEUED",
			item,
			since: createdAt,
			progress: null,
			heldForBudget: false,
		})),
	heldForBudget: 0,
	oldestWaitingSince: minutesAgo(6).toISOString(),
	running: 1,
	waiting: 1,
} satisfies Wire<ReviewQueue>;

const reviewDevelopers = ["alex", "alex", "alex", "alex", "mina", "jonas", "priya"] as const;

const feedback = results.flatMap((result, index) => {
	if (result.feedback.delivered === 0) {
		return [];
	}
	const onWork = index % practices.length === 0;
	const developer = story.people[reviewDevelopers[Math.floor(index / practices.length)] ?? "alex"];
	return [
		{
			resultId: result.id,
			row: {
				id: `40000000-0000-4000-8000-${String(index).padStart(12, "0")}`,
				bodyPreview:
					result.summary ??
					(onWork
						? "The description gives reviewers a way to verify the change."
						: "The tests exercise the main behavior of the change."),
				bodyTruncated: false,
				copyCounts: {
					failed: 0,
					planned: 0,
					posted: onWork ? 1 : 0,
					retracted: 0,
					withheld: 0,
					writeStarted: 0,
				},
				createdAt: result.recordedAt,
				deliveredAt: result.recordedAt,
				destination: onWork ? "ON_WORK" : "PRACTICE_PAGE",
				item: result.item,
				location: onWork ? "GITHUB" : "PRACTICE_PAGES",
				person: onWork
					? {
							accountId: String(developer.id),
							avatarUrl: null,
							displayName: developer.name,
							providerLogin: developer.login,
						}
					: null,
				replacesId: null,
				resultCount: 1,
				reviewId: result.reviewId,
				state: "DELIVERED",
				stopReason: null,
				textHidden: false,
				unverifiedHistory: false,
				withdrawn: false,
			} satisfies Wire<ReviewFeedback>,
		},
	];
});

function reviewList(query: URLSearchParams) {
	const sorted = query.get("sort") === "OLDEST" ? reviews.toReversed() : reviews;
	const queueState = query.get("queueState");
	return sorted.filter((review) => {
		const from = query.get("from");
		const to = query.get("to");
		const reviewId = query.get("reviewId");
		const statuses = query.getAll("status");
		return (
			(from == null || review.createdAt >= from) &&
			(to == null || review.createdAt < to) &&
			(reviewId == null || review.id === reviewId) &&
			(queueState === null ||
				(queueState === "RUNNING" && review.status === "RUNNING") ||
				(queueState === "WAITING" && review.status === "QUEUED")) &&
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

function feedbackList(query: URLSearchParams) {
	const resultIds = new Set(reviewScope(query).results.map(({ id }) => id));
	const selectedResult = query.get("resultId");
	const states = query.getAll("state");
	const destinations = query.getAll("destination");
	const location = query.get("location");
	const matching = feedback
		.filter(
			({ resultId, row }) =>
				resultIds.has(resultId) &&
				(selectedResult === null || selectedResult === resultId) &&
				(states.length === 0 || states.includes(row.state)) &&
				(destinations.length === 0 || destinations.includes(row.destination)) &&
				(location === null || location === row.location) &&
				query.get("partlyDelivered") !== "true" &&
				query.get("withdrawn") !== "true" &&
				!query.has("stopReason"),
		)
		.map(({ row }) => row);
	return query.get("sort") === "OLDEST" ? matching.reverse() : matching;
}

const DAY_MS = 24 * 60 * 60 * 1000;

function reviewBuckets(from: string, to: string, rows: readonly Wire<ReviewSummary>[]) {
	const firstDay = new Date(`${from.slice(0, 10)}T00:00:00Z`).getTime();
	const dayCount = Math.max(0, Math.ceil((new Date(to).getTime() - firstDay) / DAY_MS));
	return Array.from({ length: dayCount }, (_, index) => {
		const start = new Date(firstDay + index * DAY_MS).toISOString();
		const day = start.slice(0, 10);
		const started = rows.filter(({ createdAt }) => createdAt.startsWith(day));
		return {
			start,
			reviews: started.length,
			results: results.filter(
				({ recordedAt, reviewId }) =>
					recordedAt.startsWith(day) && rows.some(({ id }) => id === reviewId),
			).length,
			feedback: feedback.filter(
				({ row }) => row.deliveredAt.startsWith(day) && rows.some(({ id }) => id === row.reviewId),
			).length,
		};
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
	reviewActivity: {
		total: reviews.filter(({ createdAt }) => createdAt >= daysAgo(30)).length,
		latest: reviews[0]?.createdAt,
	},
	feedbackSent: feedback.filter(({ row }) => row.deliveredAt >= daysAgo(30)).length,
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
				feedback: feedbackList(query).length,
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
		http.get(`${list}/feedback`, ({ request }) => {
			const query = new URL(request.url).searchParams;
			return canAdminister
				? HttpResponse.json(
						pageOf(feedbackList(query), query) satisfies Wire<OffsetPageDtoReviewFeedback>,
					)
				: new HttpResponse(null, { status: 403 });
		}),
		http.get(`${list}/feedback/locations`, ({ request }) => {
			if (!canAdminister) {
				return new HttpResponse(null, { status: 403 });
			}
			const rows = feedbackList(new URL(request.url).searchParams);
			return HttpResponse.json(
				[
					{
						reason: "GITHUB",
						description: "GitHub",
						count: rows.filter(({ location }) => location === "GITHUB").length,
					},
					{
						reason: "PRACTICE_PAGES",
						description: "Practice pages",
						count: rows.filter(({ location }) => location === "PRACTICE_PAGES").length,
					},
				].filter(({ count }) => count > 0),
			);
		}),
		http.get(`${list}/feedback/reasons`, () =>
			canAdminister ? HttpResponse.json([]) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${list}/overview`, ({ request }) => {
			if (!canAdminister) {
				return new HttpResponse(null, { status: 403 });
			}
			const query = new URL(request.url).searchParams;
			const from = query.get("from") ?? daysAgo(59);
			const to = query.get("to") ?? NOW.toISOString();
			const rows = reviewList(query);
			const scoped = reviewScope(query);
			const sent = feedbackList(query).length;
			const statusCount = (status: string) => rows.filter((row) => row.status === status).length;
			return HttpResponse.json({
				bucket: "DAY",
				buckets: reviewBuckets(from, to, rows),
				feedback: deliveries(sent),
				from,
				to,
				practices:
					rows.length === 0
						? []
						: practices.map(({ practice, group }) => ({
								practiceName: practice.name,
								practiceSlug: practice.slug,
								group,
								feedback: deliveries(
									feedback.filter(({ resultId }) =>
										scoped.results.some(
											(result) => result.id === resultId && result.practiceSlug === practice.slug,
										),
									).length,
								),
								results: outcomes(
									scoped.results.filter(({ practiceSlug }) => practiceSlug === practice.slug),
								),
								resultsMarkedIncorrect: 0,
							})),
				results: outcomes(scoped.results),
				resultsMarkedIncorrect: null,
				reviews: {
					cancelled: 0,
					complete: statusCount("COMPLETE"),
					failed: 0,
					partial: statusCount("PARTIAL"),
					queued: statusCount("QUEUED"),
					running: statusCount("RUNNING"),
				},
			} satisfies Wire<ReviewOverview>);
		}),
		http.get(`${list}/timing`, ({ request }) => {
			if (!canAdminister) {
				return new HttpResponse(null, { status: 403 });
			}
			const query = new URL(request.url).searchParams;
			const count = reviewList(query).filter(({ completedAt }) => completedAt !== null).length;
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
