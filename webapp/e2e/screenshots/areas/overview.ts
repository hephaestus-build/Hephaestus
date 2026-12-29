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
	ItemRef,
	OffsetPageDtoReviewFeedback,
	OffsetPageDtoReviewSummary,
	ReviewCalls,
	ReviewDetail,
	ReviewFileCoverage,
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
	ReviewTrace,
	ReviewTiming,
	WorkspaceMembership,
	WorkspaceOverview,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { ITEM_KIND } from "@/lib/item-kinds";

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

function distinctReviews(feedback: readonly Pick<ReviewFeedback, "reviewId">[]) {
	return new Set(feedback.map(({ reviewId }) => reviewId)).size;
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

function emptyPage({ request }: { request: Request }) {
	return HttpResponse.json(pageOf([], new URL(request.url).searchParams));
}

function workLocation(provider: Wire<ReviewSummary>["item"]["provider"]) {
	if (provider === "GITHUB" || provider === "GITLAB") {
		return provider;
	}
	return "OTHER_WORK" as const;
}
const tokens = (events: number) => ({
	inputTokens: events * 3200,
	cacheReadTokens: events * 2400,
	cacheWriteTokens: 0,
	outputTokens: events * 650,
});

const isPersonal = (item: Wire<ItemRef>) => item.label === "#219";

function courseTables(course: OverviewCourse) {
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
				practiceSlug: result.practice.workspacePracticeSlug,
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
		const audience = review.item.kind === ITEM_KIND.board ? "BOARD" : "OPERATIONAL";
		const recorded = courseResults.filter(({ reviewId }) => reviewId === review.id);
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
			audience: personal ? "PERSONAL" : audience,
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
				itemCounts: { listed: 1, reviewed: 0, notReviewed: 0, withheld: 0 },
				level: "ITEM",
				number: 1,
				practiceName: practice.name,
				practiceSlug: practice.workspacePracticeSlug,
				practiceVersionId: null,
				reason: null,
				results: personal
					? null
					: outcomes(
							recorded.filter(
								({ practiceSlug }) => practiceSlug === practice.workspacePracticeSlug,
							),
						),
				status: active ? "QUEUED" : "DONE",
			})),
			progress: null,
			results: personal || recorded.length === 0 ? null : outcomes(recorded),

			sealedAt: recorded[0]?.recordedAt ?? null,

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
				const review = planFor.get(reviewId);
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
							item: workItem(review.item),
							location: onWork ? workLocation(review.item.provider) : "PRACTICE_PAGES",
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

	return { courseReviews, courseResults, courseFeedback: feedback };
}
export const { courseReviews, courseResults, courseFeedback } = courseTables(orbitCourse);
export const seminar = courseTables(seminarCourse);
function courseReads(course: OverviewCourse, canAdminister: boolean) {
	const { practices } = course;
	const model = orbitCourse.models;
	const finishedStatuses = new Set(["COMPLETE", "FAILED", "PARTIAL"]);
	const {
		courseReviews: reviews,
		courseResults: results,
		courseFeedback: feedback,
	} = courseTables(course);
	const observationsByReview = Map.groupBy(results, ({ reviewId }) => reviewId);
	const summariesById = new Map(reviews.map((review) => [review.id, review]));

	function reviewDetail(review: Wire<ReviewSummary>): Wire<ReviewDetail> {
		const observations = observationsByReview.get(review.id) ?? [];
		const planned = observations.map(({ practiceName, practiceSlug, outcome }) => ({
			itemCounts: { listed: 1, notReviewed: 0, reviewed: 1, withheld: 0 },
			level: "ITEM" as const,
			number: null,
			practiceName,
			practiceSlug,
			practiceVersionId: null,
			reason: null,
			results: outcomes([{ outcome }]),
			status: "DONE" as const,
		}));
		return {
			...review,
			cost: { costUsd: null, includesUpperBound: false, priced: false },
			generatedPaths: null,
			linkedIssueNotes: [],
			requestedBy: null,
			live: {
				practices: planned.map(({ practiceName, practiceSlug }) => ({
					finished: 1,
					listed: 1,
					name: practiceName,
					slug: practiceSlug,
					status: "DONE",
				})),
				status: review.status,
				stopping: false,
			},
			practices: planned,
			results: review.completedAt === null ? null : outcomes(observations),
			runtime: null,
			usage: null,
		};
	}

	function reviewTrace(review: Wire<ReviewSummary>): Wire<ReviewTrace> {
		const detail = reviewDetail(review);
		const shown = (observationsByReview.get(review.id) ?? []).map((observation) => ({
			...observation,
			subject: null,
			evidenceHidden: false,
			places: [],
		}));
		return {
			audience: review.audience,
			contentState: review.contentState,
			day: `${review.createdAt.slice(0, 10)}T00:00:00.000Z`,
			reviewId: review.id,
			status: review.status,
			content: {
				...detail,
				results: { shown, total: shown.length },
				feedback: { loaded: true, onPracticePage: [], onWork: [] },
			},
		};
	}

	function answerReview(
		id: string | readonly string[] | undefined,
		read: (review: Wire<ReviewSummary>) => Response,
	) {
		if (!canAdminister) {
			return new HttpResponse(null, { status: 403 });
		}
		const review = typeof id === "string" ? summariesById.get(id) : undefined;
		return review === undefined ? new HttpResponse(null, { status: 404 }) : read(review);
	}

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
			operation: "REVIEW",
			people: [],
			delayReason: null,
			attempt: 1,
			models: null,
			tokens: null,
		})),
		heldForBudget: 0,
		oldestWaitingSince: waiting.at(-1)?.createdAt ?? null,
		profile: null,
		running: running.length,
		waiting: waiting.length,
	} satisfies Wire<ReviewQueue>;

	function actionableCount(id: string) {
		return (observationsByReview.get(id) ?? []).filter(
			(row) => row.outcome === "NOT_MET" && row.problemCount > 0,
		).length;
	}

	function reviewList(query: URLSearchParams) {
		const sorted = query.get("sort") === "OLDEST" ? reviews.toReversed() : reviews;
		const queueState = query.get("queueState");
		const item = query.get("itemId");
		const kind = query.get("itemKind");
		const reviewId = query.get("reviewId");
		const statuses = query.getAll("status");
		const origin = query.get("origin");
		const reviewKind = query.get("kind");
		const failed = query.get("failedPractice");
		const practice = practiceFilter(query);
		const outcome = query.get("outcome");
		const severity = query.get("severity");
		const problem = query.get("hasProblem");
		const mark = query.get("mark");
		const actionable = query.get("mostActionable") === "true";
		const filtersResults =
			outcome !== null || severity !== null || problem !== null || mark !== null;
		const rows = sorted.filter((review) => {
			const recorded = observationsByReview.get(review.id) ?? [];
			return (
				inWindow(review.createdAt, query) &&
				(reviewId === null || review.id === reviewId) &&
				(item === null || item === review.item.id) &&
				(kind === null || kind === review.item.kind) &&
				(reviewKind === null || review.kind === reviewKind) &&
				(origin === null || origin === review.origin) &&
				(!query.has("batchId") || query.get("batchId") === review.batchId) &&
				(query.get("excludeTrials") !== "true" || review.origin !== "TRIAL") &&
				(queueState === null ||
					(queueState === "RUNNING" && review.status === "RUNNING") ||
					(queueState === "WAITING" && review.status === "QUEUED")) &&
				(statuses.length === 0 || statuses.includes(review.status)) &&
				(failed === null ||
					review.practices.some((row) => row.practiceSlug === failed && row.status === "FAILED")) &&
				((!query.has("practiceSlug") && !query.has("groupSlug")) ||
					(review.audience !== "BOARD" && recorded.some((row) => practice(row.practiceSlug)))) &&
				(!(filtersResults || actionable) || review.audience === "OPERATIONAL") &&
				(!filtersResults ||
					recorded.some(
						(row) =>
							(outcome === null || outcome === row.outcome) &&
							(severity === null || severity === row.severity) &&
							(problem === null || (problem === "true") === row.problemCount > 0) &&
							(mark === null ||
								(mark === "INCORRECT" && row.markedIncorrectAt !== null) ||
								(mark === "ACCEPTED" && row.acceptedAt !== null)),
					))
			);
		});
		return actionable
			? rows.toSorted((a, b) => actionableCount(b.id) - actionableCount(a.id))
			: rows;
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
		rows: readonly Pick<Wire<ReviewSummary>, "id" | "createdAt" | "status" | "item">[],
		observed: readonly Wire<ReviewResult>[],
		composed: readonly Wire<ReviewFeedback>[],
		daily: boolean,
	) {
		const firstDay = Date.parse(from);
		const dayCount = Math.max(0, Math.ceil((new Date(to).getTime() - firstDay) / DAY_MS));
		let bucket: Wire<ReviewOverview>["bucket"] = "DAY";
		if (!daily && dayCount > 184) {
			bucket = "MONTH";
		} else if (!daily && dayCount > 31) {
			bucket = "WEEK";
		}
		const byStart = new Map<
			string,
			{
				start: string;
				breakdown: Record<string, Record<string, number>>;
				reviews: number;
				results: number;
				feedback: number;
			}
		>();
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
			const counts = byStart.get(start) ?? {
				breakdown: { reviews: {}, results: {}, feedback: {}, workKinds: {} },
				start,
				reviews: 0,
				results: 0,
				feedback: 0,
			};
			const dailyReviews = rows.filter(({ createdAt }) => createdAt.startsWith(date));
			const dailyResults = observed.filter(({ recordedAt }) => recordedAt.startsWith(date));
			const dailyFeedback = composed.filter(({ createdAt }) => createdAt.startsWith(date));
			const add = (key: string, values: string[]) => {
				const group: Record<string, number> = counts.breakdown[key] ?? {};
				for (const value of values) {
					group[value] = (group[value] ?? 0) + 1;
				}
				counts.breakdown[key] = group;
			};
			add(
				"reviews",
				dailyReviews.map((row) => row.status),
			);
			add(
				"workKinds",
				dailyReviews.map((row) => row.item.kind),
			);
			add(
				"results",
				dailyResults.map((row) => row.outcome),
			);
			add(
				"feedback",
				dailyFeedback.map((row) => row.state),
			);
			counts.reviews += dailyReviews.length;
			counts.results += dailyResults.length;
			counts.feedback += dailyFeedback.length;
			byStart.set(start, counts);
		}
		return {
			bucket,
			buckets: [...byStart.values()],
		};
	}

	const month = NOW.toISOString().slice(0, 7);
	const spendDays = Map.groupBy(course.reviews, ({ createdAt }) => createdAt.slice(0, 10));
	const history: Wire<LlmUsageByDay>[] = Array.from(spendDays, ([day, dailyReviews]) => ({
		day,
		events: dailyReviews.filter(({ costCents }) => costCents > 0).length,
		instanceTotalCostUsd: dailyReviews.reduce((sum, { costCents }) => sum + costCents, 0) / 100,
		ownProviderTotalCostUsd: 0,
		unpricedEventCount: 0,
	})).sort((left, right) => left.day.localeCompare(right.day));
	const byDay = history.filter(({ day }) => day.startsWith(month));
	const calls = byDay.reduce((sum, day) => sum + day.events, 0);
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
				events: calls,
				instanceTotalCostUsd: spentUsd,
				ownProviderTotalCostUsd: 0,
				unpricedEventCount: 0,
				...tokens(calls),
				totalCalls: calls,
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
	const recentWorkComments = feedbackList(
		new URLSearchParams({
			destination: "ON_WORK",
			from: `${daysAgo(29).slice(0, 10)}T00:00:00.000Z`,
			to: NOW.toISOString(),
		}),
	);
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
		commentDelivery: {
			failed: recentWorkComments.some(({ state }) => state === "FAILED"),
			unconfirmed: recentWorkComments.some(({ state }) => state === "UNCONFIRMED"),
		},
		silentMode: false,
		practicesChosen: true,
		firstReviewAvailable: true,
		practiceUpdates:
			course.slug === WORKSPACE ? { total: 1, name: story.waitingUpdate.name } : { total: 0 },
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
		firstReviewAvailable: false,
		practiceUpdates: { total: 0 },
		commentDelivery: { failed: false, unconfirmed: false },
	} satisfies Wire<WorkspaceOverview>;

	function harbourReads() {
		const ws = `*/workspaces/${harbourCourse.slug}`;
		const list = `${ws}/practices/reviews`;
		const noTiming = { count: 0, medianSeconds: null, p90Seconds: null };
		return [
			http.get(`${ws}/work-options`, () => HttpResponse.json({ kinds: [] })),
			http.get(`${ws}/setup`, () => HttpResponse.json({ open: true, sources: [] })),
			http.get(`${ws}/overview`, () => HttpResponse.json(harbourOverview)),
			http.get(`${ws}/overview/attention`, () => HttpResponse.json(false)),
			http.get(`${ws}/notices`, () => HttpResponse.json([])),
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
			http.get(`${ws}/overview/mentoring`, () =>
				HttpResponse.json({
					asOf: NOW,
					turns: 0,
					knownParticipants: 0,
					testDays: [],
					active: [],
					days: [],
				}),
			),
			http.get(`${ws}/practice-trials/comparisons/active`, () => HttpResponse.json([])),
			http.get(`${ws}/llm/usage/period`, () =>
				HttpResponse.json({
					from: daysAgo(30),
					to: NOW,
					partialHistory: false,
					totals: [],
					models: [],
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
			http.get(list, emptyPage),
			http.get(`${list}/results`, emptyPage),
			http.get(`${list}/problems`, emptyPage),
			http.get(`${list}/feedback`, emptyPage),
			http.get(`${list}/tab-counts`, () =>
				HttpResponse.json({ reviews: 0, results: 0, problems: 0, feedback: 0 }),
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
					from: search.get("from") ?? NOW.toISOString(),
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
				const from = search.get("from") ?? `${daysAgo(29).slice(0, 10)}T00:00:00.000Z`;
				const to =
					search.get("to") ?? new Date(new Date(NOW).setUTCHours(24, 0, 0, 0)).toISOString();
				const time = reviewBuckets(from, to, [], [], [], search.get("bucket") === "DAY");
				return HttpResponse.json({
					bucket: time.bucket,
					buckets: time.buckets,
					from,
					to,
					reviews: {
						complete: 0,
						cancelled: 0,
						failed: 0,
						partial: 0,
						queued: 0,
						running: 0,
					},
					feedback: deliveries([]),
					practices: [],
					results: outcomes([]),
					resultsMarkedIncorrect: 0,
					failedFeedback: {},
					failedReviews: {},
					withheldFeedback: {},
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
		http.get(`${workspace}/overview/mentoring`, ({ request }) => {
			const day = `${daysAgo(1).slice(0, 10)}T00:00:00.000Z`;
			const included = inWindow(day, new URL(request.url).searchParams);
			return HttpResponse.json({
				asOf: NOW,
				turns: included ? 12 : 0,
				knownParticipants: included ? 6 : 0,
				testDays: [],
				active: [],
				days: included
					? [
							{
								day,
								operation: "TURN",
								state: "ENDED",
								amount: 12,
								outcome: "COMPLETED",
								completionSeconds: 180,
								waiting: 24,
								elapsed: 156,
								retried: 0,
							},
						]
					: [],
			});
		}),
		http.get(`${workspace}/practice-trials/comparisons/active`, () => HttpResponse.json([])),
		http.get(`${workspace}/llm/usage/period`, ({ request }) => {
			const query = new URL(request.url).searchParams;
			const models = history.flatMap(({ day, events, instanceTotalCostUsd }) => {
				const at = `${day}T00:00:00.000Z`;
				return events > 0 && inWindow(at, query)
					? [
							{
								funding: "INSTANCE",
								day: at,
								model: model.review,
								operation: "REVIEW",
								confirmedUsd: instanceTotalCostUsd,
								unmeasured: 0,
								...tokens(events),
								reasoningTokens: 0,
							},
						]
					: [];
			});
			const confirmedUsd = models.reduce((sum, row) => sum + row.confirmedUsd, 0);
			return HttpResponse.json({
				from: query.get("from") ?? models[0]?.day ?? daysAgo(30),
				to: query.get("to") ?? NOW,
				partialHistory: false,
				totals: [{ funding: "INSTANCE", confirmedUsd, unmeasured: 0 }],
				models,
			});
		}),
		http.get(`${workspace}/llm/usage`, () =>
			canAdminister ? HttpResponse.json(usage) : new HttpResponse(null, { status: 403 }),
		),
		http.get(base, () =>
			canAdminister ? HttpResponse.json(overview) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${base}/attention`, () =>
			canAdminister
				? HttpResponse.json(
						overview.integrations.faults.length > 0 ||
							overview.commentDelivery.failed ||
							overview.commentDelivery.unconfirmed,
					)
				: new HttpResponse(null, { status: 403 }),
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
			const practiceFigures = practices.map(({ name, workspacePracticeSlug, group }) => {
				const observations = scoped.results.filter(
					({ practiceSlug }) => practiceSlug === workspacePracticeSlug,
				);
				const ids = new Set(
					results
						.filter(({ practiceSlug }) => practiceSlug === workspacePracticeSlug)
						.map(({ id }) => id),
				);
				const pieces = feedback
					.filter(({ resultId, row }) => ids.has(resultId) && inWindow(row.createdAt, query))
					.map(({ row }) => row);
				return { name, workspacePracticeSlug, group, observations, pieces };
			});
			const time = reviewBuckets(
				from,
				to,
				rows,
				scoped.results,
				composed,
				query.get("bucket") === "DAY",
			);
			function reasons(states: string[]) {
				return Object.fromEntries(
					[
						...Map.groupBy(
							composed.filter((row) => states.includes(row.state)),
							(row) => row.stopReason ?? "UNKNOWN",
						),
					].map(([reason, group]) => [reason, group.length]),
				);
			}
			return HttpResponse.json({
				bucket: time.bucket,
				buckets: time.buckets,
				failedFeedback: reasons(["FAILED"]),
				failedReviews: {},
				withheldFeedback: reasons(["WITHHELD", "REJECTED"]),
				workKinds: Object.fromEntries(
					[...Map.groupBy(rows, ({ item }) => item.kind)].map(([kind, cases]) => [
						kind,
						cases.length,
					]),
				),
				feedback: deliveries(composed),
				from,
				to,
				practices: practiceFigures
					.filter(({ observations, pieces }) => observations.length > 0 || pieces.length > 0)
					.toSorted(
						(left, right) =>
							distinctReviews(right.observations) - distinctReviews(left.observations) ||
							left.name.localeCompare(right.name),
					)
					.map(({ name, workspacePracticeSlug, group, observations, pieces }) => ({
						practiceName: name,
						practiceSlug: workspacePracticeSlug,
						group,
						feedback: deliveries(pieces),
						results: outcomes(observations),
						resultsMarkedIncorrect: observations.filter(
							({ markedIncorrectAt }) => markedIncorrectAt !== null,
						).length,
					})),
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
			let unavailable: ReviewTiming["finishedSharesUnavailable"] = null;
			if (count === 0) {
				unavailable = "NO_MEASURED_TIME";
			}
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
				finishedSharesUnavailable: unavailable,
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
				totalSharesUnavailable: postsOnWork ? unavailable : "NO_MEASURED_TIME",
				waitingLong: 0,
			} satisfies Wire<ReviewTiming>);
		}),
		http.get(`${list}/:reviewId/feedback-checks`, ({ params }) =>
			answerReview(params.reviewId, () => HttpResponse.json([])),
		),
		http.get(`${list}/:reviewId/coverage`, ({ params }) =>
			answerReview(params.reviewId, (review) =>
				HttpResponse.json({
					reviewId: review.id,
					status: review.status,
					practices: [],
					files: [],
					fileCount: 0,
					truncated: false,
					excluded: null,
					excludedCount: null,
					excludedTruncated: null,
				} satisfies ReviewFileCoverage),
			),
		),
		http.get(`${list}/:reviewId/calls`, ({ params }) =>
			answerReview(params.reviewId, (review) =>
				HttpResponse.json({
					reviewId: review.id,
					contentState: review.contentState,
					calls: [],
					workflows: [],
				} satisfies ReviewCalls),
			),
		),
		http.get(`${list}/:reviewId/trace`, ({ params }) =>
			answerReview(params.reviewId, (review) => HttpResponse.json(reviewTrace(review))),
		),
		http.get(`${list}/:reviewId`, ({ params }) =>
			answerReview(params.reviewId, (review) => HttpResponse.json(reviewDetail(review))),
		),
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
