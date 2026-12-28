import { HttpResponse, http } from "msw";

import { daysAgo, NOW, orbitCourse, WORKSPACE, story } from "#screenshot-story";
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

function outcomes(results: readonly Pick<ReviewResult, "outcome">[]): ReviewResultCounts {
	return {
		met: results.filter(({ outcome }) => outcome === "MET").length,
		notMet: results.filter(({ outcome }) => outcome === "NOT_MET").length,
		doesNotApply: results.filter(({ outcome }) => outcome === "DOES_NOT_APPLY").length,
		couldNotDetermine: results.filter(({ outcome }) => outcome === "COULD_NOT_DETERMINE").length,
	};
}

function deliveries(pieces: readonly { state: string }[]): ReviewFeedbackCounts {
	return {
		delivered: pieces.filter(({ state }) => state === "DELIVERED").length,
		failed: pieces.filter(({ state }) => state === "FAILED").length,
		ready: pieces.filter(({ state }) => state === "READY").length,
		rejected: pieces.filter(({ state }) => state === "REJECTED").length,
		replaced: pieces.filter(({ state }) => state === "REPLACED").length,
		unconfirmed: pieces.filter(({ state }) => state === "UNCONFIRMED").length,
		withheld: pieces.filter(({ state }) => state === "WITHHELD").length,
	};
}

const courseReviews = new Map(orbitCourse.reviews.map((review) => [review.id, review]));
const { practices } = orbitCourse;
const reviews: Wire<ReviewSummary>[] = orbitCourse.reviews.map((review) => {
	const { id, item, status, createdAt, completedAt, origin } = review;
	const active = status === "RUNNING" || status === "QUEUED";
	return {
		activeJobCount: active ? 1 : 0,
		audience: { kind: "OPERATIONAL", teamProjectId: null },
		batchId: null,
		change: null,
		completedAt,
		contentState: "SHOWN",
		coverage: [],
		createdAt,
		feedback: deliveries(orbitCourse.feedback.filter(({ reviewId }) => reviewId === id)),
		feedbackAfterReview: null,
		id,
		item,
		itemVersion: null,
		jobCount: 1,
		kind: "ITEM",
		model: orbitCourse.models.review,
		orderedAt: createdAt,
		origin,
		practices: [],
		progress: null,
		results: null,
		reviewedVersion: null,
		sealedAt: completedAt,
		setup: null,
		startedBy: null,
		status,
		stopReason: null,
		versionKind: "ITEM_REVISION",
	};
});

const results: Wire<ReviewResult>[] = orbitCourse.observations.flatMap((result) => {
	const review = courseReviews.get(result.reviewId);
	if (review === undefined) {
		return [];
	}
	const problems =
		result.problem === null ? [] : [{ ...result.problem, severity: "MINOR" as const }];
	return [
		{
			acceptedAt: null,
			anchors: [],
			capturedAt: review.createdAt,
			currentness: "CURRENT",
			feedback: deliveries(orbitCourse.feedback.filter(({ resultId }) => resultId === result.id)),
			id: result.id,
			item: review.item,
			markedIncorrectAt: result.markedIncorrectAt,
			notRead: null,
			origin: review.origin,
			outcome: result.outcome,
			practiceName: result.practice.name,
			practiceSlug: result.practice.slug,
			problemCount: problems.length,
			problems,
			recordedAt: result.recordedAt,
			reviewId: result.reviewId,
			severity: problems[0]?.severity ?? null,
			summary: result.problem?.summary ?? null,
			unverifiableReason: null,
			withheld: false,
		},
	];
});

const problems: Wire<ReviewProblem>[] = results.flatMap((result) =>
	result.problems.map(({ id, severity, summary }): Wire<ReviewProblem> => ({
		acceptedAt: null,
		capturedAt: result.capturedAt,
		currentness: result.currentness,
		endLine: null,
		evidenceHidden: false,
		group: practices.find(({ slug }) => slug === result.practiceSlug)?.group ?? null,
		id,
		item: result.item,
		markedIncorrectAt: result.markedIncorrectAt,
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

const pending = reviews.filter(({ status }) => status === "QUEUED");
const finishedOn = (since: string) =>
	reviews.filter(({ completedAt }) => completedAt !== null && completedAt >= since).length;
const finishedLastDay = finishedOn(daysAgo(1));
const queue = {
	asOf: NOW.toISOString(),
	finishedLastDay,
	finishedLastHour: finishedOn(new Date(NOW.getTime() - 3_600_000).toISOString()),
	finishedPerHourLastDay: finishedLastDay / 24,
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
	oldestWaitingSince: pending.at(-1)?.createdAt ?? null,
	running: reviews.filter(({ status }) => status === "RUNNING").length,
	waiting: pending.length,
} satisfies Wire<ReviewQueue>;

const feedback = orbitCourse.feedback.flatMap((piece) => {
	const review = courseReviews.get(piece.reviewId);
	if (review === undefined) {
		return [];
	}
	const { item, person } = review;
	const onWork = piece.destination === "ON_WORK";
	const location = {
		ON_WORK: "GITHUB",
		PRACTICE_PAGE: "PRACTICE_PAGES",
		CONVERSATION: "CONVERSATION",
	} as const;
	return [
		{
			resultId: piece.resultId,
			row: {
				id: piece.id,
				bodyPreview: piece.body,
				bodyTruncated: false,
				copyCounts: {
					failed: Number(onWork && piece.state === "FAILED"),
					planned: 0,
					posted: Number(onWork && piece.state === "DELIVERED"),
					retracted: 0,
					withheld: Number(onWork && piece.state === "WITHHELD"),
					writeStarted: 0,
				},
				createdAt: piece.createdAt,
				deliveredAt: piece.deliveredAt,
				destination: piece.destination,
				item,
				location: location[piece.destination],
				person: onWork
					? {
							accountId: String(person.id),
							avatarUrl: null,
							displayName: person.name,
							providerLogin: person.login,
						}
					: null,
				replacesId: null,
				resultCount: 1,
				reviewId: piece.reviewId,
				state: piece.state,
				stopReason: piece.stopReason,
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
	const reviewQuery = new URLSearchParams(query);
	reviewQuery.delete("from");
	reviewQuery.delete("to");
	const reviewIds = new Set(reviewList(reviewQuery).map(({ id }) => id));
	const from = query.get("from");
	const to = query.get("to");
	const marked = query.get("markedIncorrect") === "true";
	const practiceSlugs = query.getAll("practiceSlug");
	const groupSlugs = query.getAll("groupSlug");
	const groupPracticeSlugs = new Set<string>(
		practices.filter(({ group }) => groupSlugs.includes(group.slug)).map(({ slug }) => slug),
	);
	const includes = (row: {
		reviewId: string;
		practiceSlug: string;
		recordedAt: string;
		markedIncorrectAt: string | null;
	}) =>
		reviewIds.has(row.reviewId) &&
		(from === null || row.recordedAt >= from) &&
		(to === null || row.recordedAt < to) &&
		(!marked || row.markedIncorrectAt !== null) &&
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
				({ row }) =>
					row.deliveredAt?.startsWith(day) === true && rows.some(({ id }) => id === row.reviewId),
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
	feedbackSent: feedback.filter(
		({ row }) => row.deliveredAt !== null && row.deliveredAt >= daysAgo(30),
	).length,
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
			const pieces = feedbackList(query);
			const statusCount = (status: string) => rows.filter((row) => row.status === status).length;
			return HttpResponse.json({
				bucket: "DAY",
				buckets: reviewBuckets(from, to, rows),
				feedback: deliveries(pieces),
				from,
				to,
				practices: practices.flatMap(({ slug, name, group }) => {
					const practiceResults = scoped.results.filter(
						({ practiceSlug }) => practiceSlug === slug,
					);
					if (practiceResults.length === 0) {
						return [];
					}
					const ids = new Set(practiceResults.map(({ id }) => id));
					return [
						{
							practiceName: name,
							practiceSlug: slug,
							group,
							feedback: deliveries(
								feedback.filter(({ resultId }) => ids.has(resultId)).map(({ row }) => row),
							),
							results: outcomes(practiceResults),
							resultsMarkedIncorrect: practiceResults.filter(
								({ markedIncorrectAt }) => markedIncorrectAt !== null,
							).length,
						},
					];
				}),
				results: outcomes(scoped.results),
				resultsMarkedIncorrect: scoped.results.filter(
					({ markedIncorrectAt }) => markedIncorrectAt !== null,
				).length,
				reviews: {
					cancelled: statusCount("CANCELLED"),
					complete: statusCount("COMPLETE"),
					failed: statusCount("FAILED"),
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
