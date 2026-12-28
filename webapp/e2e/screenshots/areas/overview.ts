import { HttpResponse, http } from "msw";

import {
	daysAgo,
	harbourCourse,
	NOW,
	orbitCourse,
	seminarCourse,
	studioCourse,
	WORKSPACE,
	story,
} from "#screenshot-story";
import type {
	OffsetPageDtoReviewFeedback,
	OffsetPageDtoReviewSummary,
	ReviewFeedback,
	ReviewFeedbackCounts,
	ReviewOverview,
	LlmUsageByDay,
	WorkspaceLlmUsageReport,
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

import { previewWorkspaces } from "./workspace-list";

type OverviewCourse = typeof orbitCourse | typeof studioCourse;

function outcomes(results: readonly Pick<ReviewResult, "outcome">[]): ReviewResultCounts {
	return {
		met: results.filter(({ outcome }) => outcome === "MET").length,
		notMet: results.filter(({ outcome }) => outcome === "NOT_MET").length,
		doesNotApply: results.filter(({ outcome }) => outcome === "DOES_NOT_APPLY").length,
		couldNotDetermine: results.filter(({ outcome }) => outcome === "COULD_NOT_DETERMINE").length,
	};
}

function deliveries(feedback: readonly Pick<ReviewFeedback, "state">[]): ReviewFeedbackCounts {
	const count = (value: string) => feedback.filter(({ state }) => state === value).length;
	return {
		delivered: count("DELIVERED"),
		failed: count("FAILED"),
		ready: count("READY"),
		rejected: count("REJECTED"),
		replaced: count("REPLACED"),
		unconfirmed: count("UNCONFIRMED"),
		withheld: count("WITHHELD"),
	};
}

function reviewPerson(person: { id: number; login: string; name: string }) {
	return {
		accountId: String(person.id),
		avatarUrl: null,
		displayName: person.name,
		providerLogin: person.login,
	};
}

function inWindow(time: string, query: URLSearchParams) {
	const from = query.get("from");
	const to = query.get("to");
	return (from === null || time >= from) && (to === null || time < to);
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

function courseReads(course: OverviewCourse, canAdminister: boolean) {
	const { practices } = course;
	const model = orbitCourse.models;
	const reviewById = new Map(course.reviews.map((review) => [review.id, review]));
	const finishedStatuses = new Set(["COMPLETE", "FAILED", "PARTIAL"]);

	const reviews = course.reviews.map((review): Wire<ReviewSummary> => {
		const active = review.completedAt === null;
		return {
			activeJobCount: active ? 1 : 0,
			audience: { kind: "OPERATIONAL", teamProjectId: null },
			batchId: null,
			change: null,
			completedAt: review.completedAt,
			contentState: "SHOWN",
			coverage: [],
			createdAt: review.createdAt,
			feedback: deliveries(course.feedback.filter(({ reviewId }) => reviewId === review.id)),
			feedbackAfterReview: null,
			id: review.id,
			item: review.item,
			itemVersion: null,
			jobCount: 1,
			kind: "ITEM",
			model: model.review,
			orderedAt: review.createdAt,
			origin: review.origin,
			practices: [],
			progress: null,
			results: null,
			reviewedVersion: null,
			sealedAt: active ? null : review.createdAt,
			setup: null,
			startedBy: null,
			status: review.status,
			stopReason: null,
			versionKind: "ITEM_REVISION",
		};
	});

	const results = course.observations.flatMap((observation): Wire<ReviewResult>[] => {
		const review = reviewById.get(observation.reviewId);
		if (!review) {
			return [];
		}
		const { id, practice, problem, outcome, recordedAt, markedIncorrectAt } = observation;
		const problems = problem ? [{ ...problem, severity: "MINOR" as const }] : [];
		return [
			{
				acceptedAt: null,
				anchors: [],
				capturedAt: review.createdAt,
				currentness: "CURRENT",
				feedback: deliveries(course.feedback.filter(({ resultId }) => resultId === id)),
				id,
				item: review.item,
				markedIncorrectAt,
				notRead: null,
				origin: review.origin,
				outcome,
				practiceName: practice.name,
				practiceSlug: practice.workspacePracticeSlug,
				problemCount: problems.length,
				problems,
				recordedAt,
				reviewId: review.id,
				severity: problem ? "MINOR" : null,
				summary: problem?.summary ?? null,
				unverifiableReason: null,
				withheld: false,
			},
		];
	});

	const problems = results.flatMap((result) =>
		result.problems.map(({ id, severity, summary }): Wire<ReviewProblem> => ({
			acceptedAt: null,
			capturedAt: result.capturedAt,
			currentness: result.currentness,
			endLine: null,
			evidenceHidden: false,
			group:
				practices.find(({ workspacePracticeSlug }) => workspacePracticeSlug === result.practiceSlug)
					?.group ?? null,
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

	const finished = reviews.filter(({ status }) => finishedStatuses.has(status));
	const waiting = reviews.filter(({ status }) => status === "QUEUED");
	const running = reviews.filter(({ status }) => status === "RUNNING");
	function finishedSince(since: string) {
		return finished.filter(({ completedAt }) => completedAt !== null && completedAt >= since)
			.length;
	}
	const queue = {
		asOf: NOW.toISOString(),
		finishedLastDay: finishedSince(daysAgo(1)),
		finishedLastHour: finishedSince(new Date(NOW.getTime() - 3_600_000).toISOString()),
		finishedPerHourLastDay: finishedSince(daysAgo(1)) / 24,
		head: [...waiting, ...running].map(({ id, status, item, createdAt }) => ({
			reviewId: id,
			jobId: id.replace(/^1/u, "5"),
			status: status === "RUNNING" ? "RUNNING" : "QUEUED",
			item,
			since: createdAt,
			progress: null,
			heldForBudget: false,
		})),
		heldForBudget: 0,
		oldestWaitingSince: waiting.at(-1)?.createdAt ?? null,
		running: running.length,
		waiting: waiting.length,
	} satisfies Wire<ReviewQueue>;

	const destinationLocations = {
		ON_WORK: "GITHUB",
		PRACTICE_PAGE: "PRACTICE_PAGES",
		CONVERSATION: "CONVERSATION",
	} as const;

	const feedback = course.feedback
		.flatMap(
			({
				id,
				body,
				destination,
				resultId,
				reviewId,
				state,
				stopReason,
				createdAt,
				deliveredAt,
			}) => {
				const review = reviewById.get(reviewId);
				if (!review) {
					return [];
				}
				const onWork = destination === "ON_WORK";
				return [
					{
						resultId,
						row: {
							id,
							bodyPreview: onWork ? body : null,
							bodyTruncated: false,
							copyCounts: {
								failed: onWork && state === "FAILED" ? 1 : 0,
								planned: onWork && state === "READY" ? 1 : 0,
								posted: onWork && deliveredAt !== null ? 1 : 0,
								retracted: 0,
								withheld: onWork && (state === "WITHHELD" || state === "REJECTED") ? 1 : 0,
								writeStarted: 0,
							},
							createdAt,
							deliveredAt,
							destination,
							item: review.item,
							location: destinationLocations[destination],
							person: onWork ? reviewPerson(review.person) : null,
							replacesId: null,
							resultCount: 1,
							reviewId,
							state,
							stopReason,
							textHidden: !onWork,
							unverifiedHistory: false,
							withdrawn: false,
						} satisfies Wire<ReviewFeedback>,
					},
				];
			},
		)
		.toSorted((left, right) => right.row.createdAt.localeCompare(left.row.createdAt));

	function reviewList(query: URLSearchParams) {
		const sorted = query.get("sort") === "OLDEST" ? reviews.toReversed() : reviews;
		const queueState = query.get("queueState");
		const item = query.get("itemId");
		const kind = query.get("itemKind");
		const reviewId = query.get("reviewId");
		const statuses = query.getAll("status");
		return sorted.filter(
			(review) =>
				inWindow(review.createdAt, query) &&
				(reviewId == null || review.id === reviewId) &&
				(item === null || item === review.item.id) &&
				(kind === null || kind === review.item.kind) &&
				(queueState === null ||
					(queueState === "RUNNING" && review.status === "RUNNING") ||
					(queueState === "WAITING" && review.status === "QUEUED")) &&
				(statuses.length === 0 || statuses.includes(review.status)),
		);
	}

	function practiceFilter(query: URLSearchParams) {
		const practiceSlugs = query.getAll("practiceSlug");
		const groupSlugs = query.getAll("groupSlug");
		const groupPracticeSlugs = new Set<string>(
			practices
				.filter(({ group }) => groupSlugs.includes(group.slug))
				.map(({ workspacePracticeSlug }) => workspacePracticeSlug),
		);
		return (slug: string) =>
			(practiceSlugs.length === 0 || practiceSlugs.includes(slug)) &&
			(groupSlugs.length === 0 || groupPracticeSlugs.has(slug));
	}

	function reviewScope(query: URLSearchParams) {
		const review = query.get("reviewId");
		const item = query.get("itemId");
		const kind = query.get("itemKind");
		const practice = practiceFilter(query);
		const includes = (row: {
			reviewId: string;
			practiceSlug: string;
			recordedAt: string;
			item: Wire<ReviewResult>["item"];
		}) =>
			(review === null || review === row.reviewId) &&
			(item === null || item === row.item.id) &&
			(kind === null || kind === row.item.kind) &&
			inWindow(row.recordedAt, query) &&
			practice(row.practiceSlug);
		return { results: results.filter(includes), problems: problems.filter(includes) };
	}

	function feedbackList(query: URLSearchParams) {
		const practice = practiceFilter(query);
		const resultIds = new Set(
			results.filter(({ practiceSlug }) => practice(practiceSlug)).map(({ id }) => id),
		);
		const selectedResult = query.get("resultId");
		const selectedReview = query.get("reviewId");
		const item = query.get("itemId");
		const kind = query.get("itemKind");
		const states = query.getAll("state");
		const destinations = query.getAll("destination");
		const reasons = query.getAll("stopReason");
		const location = query.get("location");
		const matching = feedback
			.filter(
				({ resultId, row }) =>
					resultIds.has(resultId) &&
					inWindow(row.createdAt, query) &&
					(selectedResult === null || selectedResult === resultId) &&
					(selectedReview === null || selectedReview === row.reviewId) &&
					(item === null || item === row.item.id) &&
					(kind === null || kind === row.item.kind) &&
					(states.length === 0 || states.includes(row.state)) &&
					(destinations.length === 0 || destinations.includes(row.destination)) &&
					(location === null || location === row.location) &&
					(query.get("partlyDelivered") !== "true" ||
						(row.state === "UNCONFIRMED" && row.deliveredAt !== null)) &&
					query.get("withdrawn") !== "true" &&
					(reasons.length === 0 || (row.stopReason !== null && reasons.includes(row.stopReason))),
			)
			.map(({ row }) => row);
		return query.get("sort") === "OLDEST" ? matching.reverse() : matching;
	}

	const DAY_MS = 24 * 60 * 60 * 1000;

	function reviewBuckets(
		from: string,
		to: string,
		rows: readonly Wire<ReviewSummary>[],
		observed: readonly Wire<ReviewResult>[],
		composed: readonly Wire<ReviewFeedback>[],
	) {
		const firstDay = Date.parse(from);
		const dayCount = Math.max(0, Math.ceil((new Date(to).getTime() - firstDay) / DAY_MS));
		let bucket: Wire<ReviewOverview>["bucket"] = "DAY";
		if (dayCount > 120) {
			bucket = "MONTH";
		} else if (dayCount > 45) {
			bucket = "WEEK";
		}
		const byStart = new Map<string, Wire<ReviewOverview>["buckets"][number]>();
		for (let offset = 0; offset < dayCount; offset += 1) {
			const day = new Date(firstDay + offset * DAY_MS);
			const date = day.toISOString().slice(0, 10);
			if (bucket === "MONTH") {
				day.setUTCDate(1);
			}
			if (bucket === "WEEK") {
				day.setUTCDate(day.getUTCDate() - ((day.getUTCDay() + 6) % 7));
			}
			const start = day.toISOString();
			const counts = byStart.get(start) ?? { start, reviews: 0, results: 0, feedback: 0 };
			counts.reviews =
				(counts.reviews ?? 0) + rows.filter(({ createdAt }) => createdAt.startsWith(date)).length;
			counts.results =
				(counts.results ?? 0) +
				observed.filter(({ recordedAt }) => recordedAt.startsWith(date)).length;
			counts.feedback =
				(counts.feedback ?? 0) +
				composed.filter(({ createdAt }) => createdAt.startsWith(date)).length;
			byStart.set(start, counts);
		}
		return { bucket, buckets: [...byStart.values()] };
	}

	const month = NOW.toISOString().slice(0, 7);
	const spendDays = Map.groupBy(
		course.reviews.filter(({ createdAt }) => createdAt.startsWith(month)),
		({ createdAt }) => createdAt.slice(0, 10),
	);
	const byDay: Wire<LlmUsageByDay>[] = Array.from(spendDays, ([day, dailyReviews]) => ({
		day,
		events: dailyReviews.filter(({ costCents }) => costCents > 0).length,
		instanceTotalCostUsd: dailyReviews.reduce((sum, { costCents }) => sum + costCents, 0) / 100,
		ownProviderTotalCostUsd: 0,
		unpricedEventCount: 0,
	})).sort((left, right) => left.day.localeCompare(right.day));
	const spentUsd =
		byDay.reduce(
			(sum, { instanceTotalCostUsd }) => sum + Math.round(instanceTotalCostUsd * 100),
			0,
		) / 100;
	const noUnmeasuredCalls = { calls: 0, upperBoundUsd: 0 };
	const usage = {
		month,
		byDay,
		byJobType: [
			{
				jobType: "PRACTICE_REVIEW",
				events: byDay.reduce((sum, day) => sum + day.events, 0),
				instanceTotalCostUsd: spentUsd,
				ownProviderTotalCostUsd: 0,
				unpricedEventCount: 0,
				cacheReadTokens: 0,
				cacheWriteTokens: 0,
				inputTokens: 0,
				outputTokens: 0,
				totalCalls: byDay.reduce((sum, day) => sum + day.events, 0),
			},
		],
		instanceBudgetChoice: "LIMIT",
		instanceBudgetVerdict: "WITHIN",
		instanceMonthlyBudgetUsd: model.sharedCapUsd,
		instancePaused: false,
		instanceTotalCostUsd: spentUsd,
		instanceUnmeasured: noUnmeasuredCalls,
		ownProviderBudgetChoice: "NO_LIMIT",
		ownProviderBudgetVerdict: "WITHIN",
		ownProviderInUse: false,
		ownProviderPaused: false,
		ownProviderTotalCostUsd: 0,
		ownProviderUnmeasured: noUnmeasuredCalls,
		unpricedEventCount: 0,
	} satisfies Wire<WorkspaceLlmUsageReport>;

	const feedbackEnabled = course.feedback.length > 0;
	const connected = [...new Set(course.work.flatMap(({ item }) => item.provider ?? []))];
	const overview = {
		checkedAt: NOW.toISOString(),
		reviews: { automatic: true, onRequest: true, sourceReady: true, faults: [] },
		feedback: {
			paused: false,
			automatic: feedbackEnabled,
			onRequest: false,
			workCopyEnabled: feedbackEnabled,
		},
		models: {
			reviewReady: true,
			chatReady: true,
			reviewNeedsBudget: false,
			budgetReached: false,
			unpricedUsage: false,
			reviewUnavailable: false,
			chatUnavailable: false,
			reviewModel: model.review,
			budget: { spentUsd, budgetUsd: model.sharedCapUsd },
		},
		integrations: {
			connected,
			faults:
				course.slug === WORKSPACE
					? [
							{
								tool: "SLACK",
								cause: "CREDENTIAL_REFUSED",
								action: "RECONNECT",
								openedAt: story.slackRefusedSince,
							},
						]
					: [],
		},
		commentDeliveryFailed: false,
		silentMode: false,
		practicesChosen: true,
		firstReviewAvailable: true,
		practiceUpdates:
			course.slug === WORKSPACE ? { total: 1, name: story.waitingUpdate.name } : { total: 0 },
		reviewActivity: {
			total: reviews.filter(({ createdAt }) => createdAt >= daysAgo(29).slice(0, 10)).length,
			latest: reviews[0]?.createdAt,
		},
		feedbackSent: feedback.filter(
			({ row }) =>
				row.state === "DELIVERED" &&
				row.deliveredAt !== null &&
				row.deliveredAt >= daysAgo(29).slice(0, 10),
		).length,
	} satisfies Wire<WorkspaceOverview>;

	const harbourOverview = {
		...overview,
		reviews: { automatic: false, onRequest: false, sourceReady: false, faults: [] },
		feedback: { paused: false, automatic: false, onRequest: false, workCopyEnabled: false },
		models: {
			reviewReady: false,
			chatReady: false,
			reviewNeedsBudget: false,
			budgetReached: false,
			unpricedUsage: false,
			reviewUnavailable: false,
			chatUnavailable: false,
		},
		integrations: { connected: [], faults: [] },
		practicesChosen: false,
		firstReviewAvailable: harbourCourse.reviews.some(({ completedAt }) => Boolean(completedAt)),
		practiceUpdates: { total: 0 },
		reviewActivity: { total: harbourCourse.reviews.length },
		feedbackSent: harbourCourse.feedback.length,
	} satisfies Wire<WorkspaceOverview>;

	function harbourReads() {
		const ws = `*/workspaces/${harbourCourse.slug}`;
		const review = harbourCourse.reviews[0];
		const list = `${ws}/practices/reviews`;
		const noTiming = { count: 0, medianSeconds: null, p90Seconds: null };
		return [
			http.get(`${ws}/overview`, () => HttpResponse.json(harbourOverview)),
			http.get(`${ws}/overview/attention`, () => HttpResponse.json(false)),
			http.get(`${ws}/connections/catalog`, () => HttpResponse.json([])),
			http.get(`${ws}/model-assignments`, () => HttpResponse.json([])),
			http.get(`${ws}/practices`, () => HttpResponse.json([])),
			http.get(`${ws}/practices/feedback-modes`, () =>
				HttpResponse.json({
					automatic: 0,
					automaticWorkCopyOff: 0,
					off: 0,
					onRequest: 0,
					defaultMode: "OFF",
					defaultModeChosen: false,
					defaultWorkCopyEnabled: false,
				}),
			),
			http.get(`${ws}/llm/usage`, () =>
				HttpResponse.json({
					...usage,
					byDay: [],
					byJobType: [],
					instanceBudgetChoice: "NOT_CHOSEN",
					instanceMonthlyBudgetUsd: undefined,
					instanceTotalCostUsd: 0,
				}),
			),
			http.get(list, ({ request }) =>
				HttpResponse.json(
					pageOf(
						inWindow(review.createdAt, new URL(request.url).searchParams) ? [review] : [],
						new URL(request.url).searchParams,
					),
				),
			),
			http.get(`${list}/queue`, () =>
				HttpResponse.json({
					...queue,
					waiting: 0,
					running: 0,
					head: [],
					oldestWaitingSince: null,
					finishedLastDay: 0,
					finishedLastHour: 0,
					finishedPerHourLastDay: 0,
				}),
			),
			http.get(`${list}/timing`, ({ request }) => {
				const search = new URL(request.url).searchParams;
				return HttpResponse.json({
					asked: noTiming,
					feedbackWithheldAsMerged: 0,
					finished: noTiming,
					finishedAfterMerge: 0,
					finishedAfterMergeStartedByMerge: 0,
					finishedShares: null,
					finishedSharesUnavailable: "NO_MEASURED_TIME",
					from: search.get("from") ?? review.createdAt,
					model: noTiming,
					posted: noTiming,
					preparation: noTiming,
					queue: noTiming,
					read: noTiming,
					to: search.get("to") ?? NOW.toISOString(),
					total: noTiming,
					totalShares: null,
					totalSharesUnavailable: "NO_MEASURED_TIME",
					waitingLong: 0,
				} satisfies Wire<ReviewTiming>);
			}),
			http.get(`${list}/overview`, ({ request }) => {
				const search = new URL(request.url).searchParams;
				const from = search.get("from") ?? `${review.createdAt.slice(0, 10)}T00:00:00.000Z`;
				const to =
					search.get("to") ?? new Date(new Date(NOW).setUTCHours(24, 0, 0, 0)).toISOString();
				const inRange = inWindow(review.createdAt, search);
				const time = reviewBuckets(from, to, [], [], []);
				return HttpResponse.json({
					...time,
					buckets: time.buckets.map((bucket) => ({
						...bucket,
						reviews: inRange && review.createdAt.startsWith(bucket.start.slice(0, 10)) ? null : 0,
						results: inRange && review.createdAt.startsWith(bucket.start.slice(0, 10)) ? null : 0,
					})),
					from,
					to,
					reviews: {
						complete: inRange ? null : 0,
						cancelled: 0,
						failed: 0,
						partial: 0,
						queued: 0,
						running: 0,
					},
					feedback: deliveries([]),
					practices: [],
					results: inRange ? null : outcomes([]),
					resultsMarkedIncorrect: inRange ? null : 0,
					workKinds: {},
				} satisfies Wire<ReviewOverview>);
			}),
		];
	}

	const workspace = `*/workspaces/${course.slug}`;
	const base = `${workspace}/overview`;
	const list = `${workspace}/practices/reviews`;
	return [
		...(canAdminister && course.slug === WORKSPACE ? harbourReads() : []),
		http.get(`${workspace}/notices`, () => {
			if (!canAdminister) {
				return new HttpResponse(null, { status: 403 });
			}
			return HttpResponse.json(
				course.slug === WORKSPACE
					? [
							...overview.integrations.faults,
							{
								tool: "GITHUB",
								cause: "WEBHOOK_CONNECTION_ERROR",
								action: "CHECK_WEBHOOK",
								openedAt: daysAgo(5),
								closedAt: daysAgo(4),
							},
						]
					: overview.integrations.faults,
			);
		}),
		http.get(`${workspace}/llm/usage`, () =>
			canAdminister ? HttpResponse.json(usage) : new HttpResponse(null, { status: 403 }),
		),
		http.get(base, () =>
			canAdminister ? HttpResponse.json(overview) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${base}/attention`, () =>
			canAdminister
				? HttpResponse.json(overview.integrations.faults.length > 0)
				: new HttpResponse(null, { status: 403 }),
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
			const marked = query.get("markedIncorrect");
			return canAdminister
				? HttpResponse.json(
						pageOf(
							reviewScope(query).results.filter(
								({ outcome, markedIncorrectAt }) =>
									(selectedOutcomes.length === 0 || selectedOutcomes.includes(outcome)) &&
									(marked !== "true" || markedIncorrectAt !== null),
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
				Array.from(
					Map.groupBy(rows, ({ location }) => location),
					([reason, group]) => ({
						reason,
						description: reason,
						count: group.length,
					}),
				),
			);
		}),
		http.get(`${list}/feedback/reasons`, ({ request }) => {
			if (!canAdminister) {
				return new HttpResponse(null, { status: 403 });
			}
			const rows = feedbackList(new URL(request.url).searchParams).filter(
				({ stopReason }) => stopReason !== null,
			);
			return HttpResponse.json(
				Array.from(
					Map.groupBy(rows, ({ stopReason }) => stopReason),
					([reason, group]) => ({
						reason,
						description: reason,
						count: group.length,
					}),
				),
			);
		}),
		http.get(`${list}/overview`, ({ request }) => {
			if (!canAdminister) {
				return new HttpResponse(null, { status: 403 });
			}
			const query = new URL(request.url).searchParams;
			const from = query.get("from") ?? `${daysAgo(59).slice(0, 10)}T00:00:00.000Z`;
			const to = query.get("to") ?? new Date(new Date(NOW).setUTCHours(24, 0, 0, 0)).toISOString();
			const rows = reviewList(query);
			const scoped = reviewScope(query);
			const composed = feedbackList(query);
			const statusCount = (status: string) => rows.filter((row) => row.status === status).length;
			return HttpResponse.json({
				...reviewBuckets(from, to, rows, scoped.results, composed),
				workKinds: Object.fromEntries(
					[...Map.groupBy(rows, ({ item }) => item.kind)].map(([kind, cases]) => [
						kind,
						cases.length,
					]),
				),
				feedback: deliveries(composed),
				from,
				to,
				practices:
					rows.length === 0
						? []
						: practices.flatMap(({ name, workspacePracticeSlug, group }) => {
								const observations = scoped.results.filter(
									({ practiceSlug }) => practiceSlug === workspacePracticeSlug,
								);
								if (observations.length === 0) {
									return [];
								}
								const ids = new Set(observations.map(({ id }) => id));
								return [
									{
										practiceName: name,
										practiceSlug: workspacePracticeSlug,
										group,
										feedback: deliveries(
											feedback
												.filter(
													({ resultId, row }) =>
														ids.has(resultId) && inWindow(row.createdAt, query),
												)
												.map(({ row }) => row),
										),
										results: outcomes(observations),
										resultsMarkedIncorrect: observations.filter(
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
			const postsOnWork = feedbackList(query).some(
				({ destination, state }) => destination === "ON_WORK" && state === "DELIVERED",
			);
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
				posted: postsOnWork ? stage(20) : unmeasured,
				preparation: stage(42),
				queue: stage(35),
				read: unmeasured,
				to: query.get("to") ?? NOW.toISOString(),
				total: postsOnWork ? stage(380) : unmeasured,
				totalShares:
					count > 0 && postsOnWork
						? {
								...shares,
								queue: 35 / 380,
								preparation: 42 / 380,
								model: 283 / 380,
								posted: 20 / 380,
							}
						: null,
				totalSharesUnavailable: count > 0 && postsOnWork ? null : "NO_MEASURED_TIME",
				waitingLong: 0,
			} satisfies Wire<ReviewTiming>);
		}),
	];
}

export function handlers(role: WorkspaceMembership["role"], instanceAdmin = false) {
	const canAdminister = instanceAdmin || role === "ADMIN" || role === "OWNER";
	return [
		...(instanceAdmin
			? []
			: [http.get("*/workspaces", () => HttpResponse.json(previewWorkspaces))]),
		...[orbitCourse, studioCourse, seminarCourse].flatMap((course) =>
			courseReads(course, canAdminister),
		),
	];
}
