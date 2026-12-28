import { HttpResponse, http } from "msw";

import { daysAgo, minutesAgo, NOW, orbitCourse, seminarCourse, story } from "#screenshot-story";
import type {
	ItemRef,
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
import { ITEM_KIND } from "@/lib/item-kinds";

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

const isPersonal = (item: Wire<ItemRef>) => item.label === "#219";

function courseTables(course: typeof orbitCourse | typeof seminarCourse) {
	const { practices } = course;
	const workItem = (item: Wire<ItemRef>) => ({
		...item,
		id:
			item.kind === ITEM_KIND.pullRequest
				? item.label.slice(1)
				: String(1000 + course.work.findIndex((entry) => entry.item.id === item.id)),
	});

	const planFor = new Map(
		course.reviews
			.filter(({ item }) => item.kind !== ITEM_KIND.board)
			.map((review) => [review.id, review]),
	);

	const courseResults = course.observations.flatMap((result): Wire<ReviewResult>[] => {
		const review = planFor.get(result.reviewId);
		if (review === undefined) {
			return [];
		}
		const problems =
			result.problem === null ? [] : [{ ...result.problem, severity: "MINOR" as const }];
		return [
			{
				acceptedAt: result.recordedAt,
				anchors: [],
				capturedAt: review.createdAt,
				currentness: "CURRENT",
				feedback: deliveries(course.feedback.filter(({ resultId }) => resultId === result.id)),
				id: result.id,
				item: workItem(review.item),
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

	const results = courseResults.filter(({ item }) => !isPersonal(item));

	const REVISIONS = [
		"8c664fd771239cab97f071ab1ce8a05b3ca75dd4",
		"1fc843a071d9739a72c00f69780c4921ca362a0b",
		"d4ab17f40fa91dcac695838e2ae2fe6b9952de75",
		"b832ef164725462dca71d569c6d1d074a9c51ea3",
	] as const;

	const courseReviews: Wire<ReviewSummary>[] = [...planFor.values()].map((review, index) => {
		const active = review.status === "RUNNING" || review.status === "QUEUED";
		const revision = REVISIONS[index % REVISIONS.length] ?? REVISIONS[0];
		const personal = isPersonal(review.item);
		const recorded = results.filter(({ reviewId }) => reviewId === review.id);
		const planned = practices.filter((practice) =>
			personal
				? practice.slug === story.feedback.verify.practice.slug
				: practice.active && practice.itemKind === review.item.kind,
		);
		let itemVersion: string | null = null;
		if (review.item.kind === ITEM_KIND.pullRequest) {
			itemVersion = revision;
		} else if (review.item.kind === ITEM_KIND.document) {
			itemVersion = String(
				[...planFor.values()].filter(
					(earlier) => earlier.item.id === review.item.id && earlier.createdAt <= review.createdAt,
				).length,
			);
		}
		return {
			activeJobCount: active ? 1 : 0,
			audience: { kind: personal ? "PERSONAL" : "OPERATIONAL", teamProjectId: null },
			batchId: null,
			change: null,
			completedAt: review.completedAt,
			contentState: "SHOWN",
			coverage: [],
			createdAt: review.createdAt,
			feedback: deliveries(
				personal ? [] : course.feedback.filter(({ reviewId }) => reviewId === review.id),
			),
			feedbackAfterReview: null,
			id: review.id,
			item: workItem(review.item),
			itemVersion,
			jobCount: 1,
			kind: "ITEM",
			model: orbitCourse.models.review,
			orderedAt: review.createdAt,
			origin: review.origin,
			practices: planned.map((practice) => ({
				itemCounts: { listed: 1, reviewed: 0, reused: 0, notReviewed: 0, withheld: 0 },
				level: "MEMBER",
				number: 1,
				practiceName: practice.name,
				practiceSlug: practice.slug,
				practiceVersionId: null,
				reason: null,
				results: personal
					? null
					: outcomes(recorded.filter(({ practiceSlug }) => practiceSlug === practice.slug)),
				status: active ? "QUEUED" : "DONE",
			})),
			progress: null,
			results: personal || recorded.length === 0 ? null : outcomes(recorded),
			reviewedVersion: null,
			sealedAt: recorded[0]?.recordedAt ?? null,
			setup: null,
			startedBy:
				review.item.kind === ITEM_KIND.pullRequest && review.origin === "EVENT"
					? {
							id: review.id.replace(/^1/u, "7"),
							itemId: workItem(review.item).id,
							name: "scm.pull_request.synchronized",
							itemVersion: revision,
							occurredAt: review.createdAt,
							decidedAt: review.createdAt,
							foundBy: "WEBHOOK",
							reviewId: review.id,
							reason: null,
							state: "STARTED",
						}
					: null,
			status: review.status,
			stopReason: review.status === "FAILED" || review.status === "PARTIAL" ? "TIMED_OUT" : null,
			versionKind: "ITEM_REVISION",
		};
	});

	const reviews = courseReviews;

	const courseProblems: Wire<ReviewProblem>[] = results.flatMap((result) =>
		result.problems.map(({ id, severity, summary }) => ({
			acceptedAt: result.acceptedAt,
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

	const problems = courseProblems;
	const active = reviews.filter(({ status }) => status === "RUNNING" || status === "QUEUED");
	const queue = {
		asOf: NOW.toISOString(),
		finishedLastDay: reviews.filter(
			({ completedAt }) => completedAt !== null && completedAt >= daysAgo(1),
		).length,
		finishedLastHour: reviews.filter(
			({ completedAt }) => completedAt !== null && completedAt >= minutesAgo(60).toISOString(),
		).length,
		finishedPerHourLastDay:
			reviews.filter(({ completedAt }) => completedAt !== null && completedAt >= daysAgo(1))
				.length / 24,
		head: active.map(({ id, status, item, createdAt }) => ({
			reviewId: id,
			jobId: id.replace(/^1/u, "5"),
			status: status === "RUNNING" ? "RUNNING" : "QUEUED",
			item,
			since: createdAt,
			progress: null,
			heldForBudget: false,
		})),
		heldForBudget: 0,
		oldestWaitingSince: active.find(({ status }) => status === "QUEUED")?.createdAt ?? null,
		running: active.filter(({ status }) => status === "RUNNING").length,
		waiting: active.filter(({ status }) => status === "QUEUED").length,
	} satisfies Wire<ReviewQueue>;

	const LOCATIONS = {
		ON_WORK: "GITHUB",
		PRACTICE_PAGE: "PRACTICE_PAGES",
		CONVERSATION: "CONVERSATION",
	} as const;

	const courseFeedback = course.feedback.flatMap((piece) => {
		const review = planFor.get(piece.reviewId);
		const onWork = piece.destination === "ON_WORK";
		if (review === undefined || isPersonal(review.item)) {
			return [];
		}
		const delivered = onWork && piece.state === "DELIVERED";
		const { person } = review;
		return [
			{
				resultId: piece.resultId,
				row: {
					id: piece.id,
					bodyPreview: onWork ? piece.body : null,
					bodyTruncated: false,
					copyCounts: {
						failed: Number(onWork && piece.state === "FAILED"),
						planned: Number(onWork && piece.state === "READY"),
						posted: Number(delivered),
						retracted: 0,
						withheld: Number(onWork && piece.state === "WITHHELD"),
						writeStarted: Number(onWork && piece.state === "UNCONFIRMED"),
					},
					createdAt: piece.createdAt,
					deliveredAt: piece.deliveredAt,
					destination: piece.destination,
					item: workItem(review.item),
					location: LOCATIONS[piece.destination],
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
					textHidden: !onWork,
					unverifiedHistory: false,
					withdrawn: false,
				} satisfies Wire<ReviewFeedback>,
			},
		];
	});

	const feedback = courseFeedback;

	function reviewList(query: URLSearchParams) {
		const order = query.get("sort");
		let sorted = reviews;
		if (order === "OLDEST") {
			sorted = reviews.toReversed();
		}
		if (order === "ACTIONABILITY") {
			sorted = reviews.toSorted((a, b) => (b.results?.notMet ?? 0) - (a.results?.notMet ?? 0));
		}
		const queueState = query.get("queueState");
		return sorted.filter((review) => {
			const from = query.get("from");
			const to = query.get("to");
			const reviewId = query.get("reviewId");
			const statuses = query.getAll("status");
			const recorded = results.filter((result) => result.reviewId === review.id);
			const group = query.getAll("groupSlug");
			const practice = query.getAll("practiceSlug");
			const failed = query.get("failedPractice");
			const outcome = query.get("outcome");
			const hasProblem = query.get("hasProblem");
			const severity = query.get("severity");
			const mark = query.get("mark");
			return (
				(query.get("origin") === null || query.get("origin") === review.origin) &&
				(query.get("itemId") === null || query.get("itemId") === review.item.id) &&
				(query.get("itemKind") === null || query.get("itemKind") === review.item.kind) &&
				(query.get("kind") === null || query.get("kind") === review.kind) &&
				(failed === null ||
					recorded.some(
						(result) => result.practiceSlug === failed && result.outcome === "NOT_MET",
					)) &&
				(outcome === null || recorded.some((result) => result.outcome === outcome)) &&
				(hasProblem === null ||
					recorded.some((result) => String(result.problemCount > 0) === hasProblem)) &&
				(severity === null || recorded.some((result) => result.severity === severity)) &&
				(mark === null ||
					recorded.some(
						(result) => (result.markedIncorrectAt !== null) === (mark === "INCORRECT"),
					)) &&
				(practice.length === 0 ||
					review.practices.some(({ practiceSlug }) => practice.includes(practiceSlug))) &&
				(group.length === 0 ||
					review.practices.some(({ practiceSlug }) =>
						practices.some(
							({ slug, group: entry }) => practiceSlug === slug && group.includes(entry.slug),
						),
					)) &&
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
			practices.filter(({ group }) => groupSlugs.includes(group.slug)).map(({ slug }) => slug),
		);
		const includes = (row: { reviewId: string; practiceSlug: string }) =>
			reviewIds.has(row.reviewId) &&
			(practiceSlugs.length === 0 || practiceSlugs.includes(row.practiceSlug)) &&
			(groupSlugs.length === 0 || groupPracticeSlugs.has(row.practiceSlug));
		return { results: results.filter(includes), problems: problems.filter(includes) };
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
					(!query.has("stopReason") ||
						(row.stopReason !== null && query.getAll("stopReason").includes(row.stopReason))),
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
			connected: course.slug === seminarCourse.slug ? ["OUTLINE"] : ["GITHUB", "SLACK"],
			faults:
				course.slug === seminarCourse.slug
					? []
					: [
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

	return {
		practices,
		courseReviews,
		courseResults,
		courseProblems,
		courseFeedback,
		reviews,
		overview,
		queue,
		reviewList,
		reviewScope,
		feedbackList,
		reviewBuckets,
	};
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

export const { courseReviews, courseResults, courseProblems, courseFeedback } =
	courseTables(orbitCourse);
export const seminar = courseTables(seminarCourse);

export function handlers(
	role: WorkspaceMembership["role"],
	instanceAdmin = false,
	course: typeof orbitCourse | typeof seminarCourse = orbitCourse,
) {
	const {
		practices,
		overview,
		queue,
		reviewList,
		reviewScope,
		feedbackList,
		reviewBuckets,
		courseFeedback: feedback,
	} = courseTables(course);
	const canAdminister = instanceAdmin || role === "ADMIN" || role === "OWNER";
	const workspace = `*/workspaces/${course.slug}`;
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
				pageOf(reviewList(query), query) satisfies Wire<OffsetPageDtoReviewSummary>,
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
			const sent = feedbackList(query);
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
						: practices.map(({ name, slug, group }) => ({
								practiceName: name,
								practiceSlug: slug,
								group,
								feedback: deliveries(
									feedback
										.filter(({ resultId }) =>
											scoped.results.some(
												(result) => result.id === resultId && result.practiceSlug === slug,
											),
										)
										.map(({ row }) => row),
								),
								results: outcomes(
									scoped.results.filter(({ practiceSlug }) => practiceSlug === slug),
								),
								resultsMarkedIncorrect: scoped.results.filter(
									(result) => result.practiceSlug === slug && result.markedIncorrectAt !== null,
								).length,
							})),
				results: outcomes(scoped.results),
				resultsMarkedIncorrect: null,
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
