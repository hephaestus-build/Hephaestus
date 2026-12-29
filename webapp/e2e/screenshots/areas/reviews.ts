import { HttpResponse, http } from "msw";
import { mockDefinitionOptions } from "@/areas/practices/admin/practice-editor/fixtures";
import { storyLineage } from "@/areas/reviews/admin/practice-reviews/lineage-fixtures";
import {
	callDetails,
	reviewCall,
	callJournal,
} from "@/areas/reviews/admin/practice-reviews/review-call-fixtures";

import { WORKSPACE, minutesAgo, orbitCourse, seminarCourse, story } from "#screenshot-story";
import type {
	CursorPageDtoMyReview,
	EvidenceCitation,
	FollowedItemTrace,
	ItemRef,
	ItemTrace,
	PracticePageFeedback,
	ProfileReview,
	ResultDetail,
	ResultList,
	ReviewDetail,
	ReviewRef,
	ReviewCallDetail,
	ReviewCall,
	ReviewTraceResult,
	WorkPage,
	WorkspaceMembership,
} from "@/api/types.gen";
import {
	feedbackCounts,
	feedbackDetail,
	reviewDetailCompleted,
	resultDetail,
	reviewTraceOf,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import {
	COMPLETE_REPORT,
	EMPTY_COUNTS,
} from "@/areas/reviews/admin/practice-reviews/report/fixtures";
import type { Wire } from "@/lib/dates";
import {
	courseFeedback,
	courseResults,
	courseReviews,
	handlers as courseHandlers,
	seminar,
} from "./overview";
import {
	practiceKey,
	caseCitations,
	caseEvidencePlaces,
	casePredecessor,
	completeCaseContext,
	caseWorkflowCalls,
	traceSubject,
	factsByPractice,
	emptyQuestion,
	unreturnedPractice,
	visibleToAlex,
} from "./review-case";

export const paging = {
	...story.work.paging,
	id: "219",
	removedAt: undefined,
} satisfies ItemRef;
export const reviewId = "70b7d04a-60a7-4e07-9a9f-d84ee6406289";
export const scanId = "e49ec9fd-9131-4aeb-8940-614a992dc2e8";
const resultId = "ae45ae15-ef61-4c85-bc36-4cee44bdc09a";
const feedbackId = "4b5c3a97-20ef-43f5-b2fd-b57b2fe37e89";
const verifyPractice = story.feedback.verify.practice;
const pagingReviews = courseReviews.filter(({ item }) => item.id === paging.id);
const review = {
	kind: "ITEM",
	origin: "EVENT",
	status: "COMPLETE",
	id: reviewId,
	item: paging,
	createdAt: minutesAgo(90).toISOString(),
	completedAt: minutesAgo(88).toISOString(),
	itemVersion: "1b67995341cce6e7c43914a5b74d91522030b0f3",
} satisfies Wire<ReviewRef>;
const result = {
	currentness: "CURRENT",
	origin: "EVENT",
	outcome: "NOT_MET",
	id: resultId,
	item: paging,
	reviewId,
	recordedAt: minutesAgo(88).toISOString(),
	practiceName: verifyPractice.name,
	practiceSlug: verifyPractice.slug,
	summary: story.feedback.verify.headline,
	problems: [],
} satisfies Wire<ResultList>;
const own: Wire<FollowedItemTrace> = {
	item: paging,
	review,
	events: [],
	results: [result],
	live: {
		status: "COMPLETE",
		stopping: false,
		practices: [{ name: verifyPractice.name, slug: verifyPractice.slug, status: "DONE" }],
	},
};
const profile: Wire<ProfileReview> = {
	review,
	results: [result],
	feedback: [
		{
			id: feedbackId,
			destination: "ON_WORK",
			deliveredAt: minutesAgo(87).toISOString(),
			state: "DELIVERED",
			copies: [],
		},
	],
	positionOnWork: 1,
	totalOnWork: 1,
};
const ownResult = {
	...result,
	acceptedAt: result.recordedAt,
	capturedAt: review.createdAt,
	facts: null,
	endReason: null,
	endedAt: null,
	evidence: null,
	example: null,
	explanation: "Add the command to run and the output a reviewer should expect.",
	feedback: profile.feedback,
	itemVersion: null,
	markedIncorrectAt: null,
	markedIncorrectReason: null,
	notRead: null,
	practiceVersionId: null,
	practiceVersionNumber: 1,
	severity: null,
	unverifiableReason: null,
} satisfies Wire<ResultDetail>;
const feedbackCard = {
	id: feedbackId,
	kind: "FEEDBACK",
	headline: story.feedback.verify.headline,
	practiceName: verifyPractice.name,
	practiceSlug: verifyPractice.slug,
	body: "The dashboard change gives reviewers no steps to check the second page.",
	nextStep: "Describe how to open the second page and what its result should contain.",
	groupName: orbitCourse.groups.packaging.name,
	groupSlug: orbitCourse.groups.packaging.slug,
	whyItMatters: null,
	whatGoodLooksLike: null,
	evidence: [paging, { ...story.work.metrics, id: "223" }].map((item) => ({
		item,
		recordedAt: result.recordedAt,
		resultId,
		reviewId,
		summary: story.feedback.verify.headline,
	})),
	preparedAt: result.recordedAt,
	readAt: result.recordedAt,
	cleanNeeded: 3,
	cleanWork: [],
	closedAt: null,
	closedBy: null,
	response: null,
	withdrawn: false,
	unverifiedHistory: false,
	copy: null,
} satisfies Wire<PracticePageFeedback>;
const staff = {
	...reviewDetailCompleted,
	...review,
	createdAt: minutesAgo(90),
	completedAt: minutesAgo(88),
	orderedAt: minutesAgo(90),
	startedBy: null,
	feedbackAfterReview: null,
	item: paging,
	audience: "PERSONAL" as const,
	feedback: feedbackCounts([]),
	results: null,
	runtime: null,
	sealedAt: null,
	usage: null,
	practices: reviewDetailCompleted.practices.slice(0, 1).map((entry) => ({
		...entry,
		practiceName: verifyPractice.name,
		practiceSlug: verifyPractice.slug,
		results: null,
	})),
} satisfies ReviewDetail;

const repository = story.repositories[0];
const commit = "1b67995341cce6e7c43914a5b74d91522030b0f3";
const scan = {
	...reviewDetailCompleted,
	id: scanId,
	item: {
		id: "300",
		kind: "scm.repository",
		provider: "GITHUB",
		label: repository,
		url: `https://github.com/${repository}`,
	},
	audience: "OPERATIONAL",
	kind: "SCAN",
	itemVersion: commit,

	versionKind: "REPOSITORY_COMMIT",
	createdAt: minutesAgo(40),
	completedAt: minutesAgo(39),
	orderedAt: minutesAgo(40),
	startedBy: null,
	change: null,
	coverage: [],
	practices: staff.practices.map((entry) => ({
		...entry,
		practiceName: story.feedback.tests.practice.name,
		practiceSlug: story.feedback.tests.practice.slug,
	})),
	feedbackAfterReview: null,
	feedback: staff.feedback,
	results: null,
	runtime: null,
	sealedAt: null,
	usage: null,
	cost: { costUsd: "0.04", priced: true, includesUpperBound: false },
} satisfies ReviewDetail;

const scanCall = reviewCall("Find the test command", {
	id: "d7c78c21-f96e-4e48-96a8-07a67b530df1",
	practiceSlugs: [story.feedback.tests.practice.slug],
	askedAt: scan.createdAt,
	startedAt: scan.createdAt,
	endedAt: scan.completedAt,
});
function summaryOf(detail: ReviewCallDetail): ReviewCall {
	return {
		askedAt: detail.askedAt,
		attempt: detail.attempt,
		cachedTokens: detail.cachedTokens,
		contentState: detail.contentState,
		cost: detail.cost,
		effort: detail.effort,
		endedAt: detail.endedAt,
		failureReason: detail.failureReason,
		id: detail.id,
		inputTokens: detail.inputTokens,
		key: detail.key,
		kind: detail.kind,
		label: detail.label,
		model: detail.model,
		modelCalls: detail.modelCalls,
		modelName: detail.modelName,
		outputTokens: detail.outputTokens,
		parentId: detail.parentId,
		phase: detail.phase,
		practiceSlugs: detail.practiceSlugs,
		refusedAnswers: detail.refusedAnswers,
		startedAt: detail.startedAt,
		state: detail.state,
	};
}
const scanResult = {
	id: "addeed35-3761-4eaf-84b0-7da5d93ef391",
	item: scan.item,
	practiceSlug: story.feedback.tests.practice.slug,
	outcome: "MET",
	severity: null,
	summary: "The README gives the command to run the test suite.",
	recordedAt: scan.completedAt,

	places: [],
	problems: [],
	evidenceHidden: false,
	subject: { person: null },
} satisfies ReviewTraceResult;
const scanLineage = storyLineage({
	root: { kind: "REVIEW", id: scanId },
	item: scan.item,
	reviews: [
		{
			id: scanId,
			kind: scan.kind,
			status: scan.status,
			createdAt: scan.createdAt,
			completedAt: scan.completedAt,
			origin: scan.origin,
			item: scan.item,
		},
	],
	results: [
		{
			result: {
				...scanResult,
				practiceName: story.feedback.tests.practice.name,
				reviewId: scanId,
				capturedAt: scan.createdAt,
				currentness: "CURRENT",
				unverifiableReason: null,
			},
		},
	],
	feedback: [],
});

const reviewById = new Map(orbitCourse.reviews.map((entry) => [entry.id, entry]));
const partialCase = courseReviews.find(
	(entry) =>
		entry.item.kind === "scm.pull_request" &&
		entry.status === "PARTIAL" &&
		entry.results !== null &&
		entry.results.notMet > 0 &&
		entry.feedback.delivered > 0,
);
const completeCase = courseReviews.find(({ id }) => id === "10000000-0000-4000-8000-000000000005");
const earlierCase = casePredecessor(completeCase);
export const caseId = completeCase?.id ?? partialCase?.id ?? scanId;
const featuredResults = courseResults.filter((row) => row.reviewId === caseId);

const passages = [
	{
		path: "src/queue/retry.ts",
		startLine: 14,
		quote:
			"export function retry(request: Request) {\n  const signal = AbortSignal.timeout(RETRY_TIMEOUT_MS);\n  return retryQueue.enqueue(request, { signal });\n}",
	},
	{
		path: "src/queue/worker.ts",
		startLine: 32,
		quote:
			"const next = await queue.take();\nif (next) {\n  await run(next.request, { signal: next.signal });\n}",
	},
	{
		path: "test/queue/retry.test.ts",
		startLine: 21,
		quote:
			'it("rejects a retry after the client timeout", async () => {\n  await expect(retry(slowRequest)).rejects.toThrow("Timeout");\n});',
	},
];

type CourseResult = (typeof courseResults)[number];

function courseProblems(stored: CourseResult) {
	return stored.problems.map((problem, position) => ({
		...problem,
		basis: null,
		key: null,
		citations: [],
		position,
		resultId: stored.id,
		explanation: problem.summary,
		nextStep: courseProblemAdvice(stored),
	}));
}

function courseProblemAdvice(stored: CourseResult) {
	if (stored.practiceSlug === practiceKey("engaging-with-inline-review-comments")) {
		return "Explain why the generated settings must change with the retry policy.";
	}
	if (stored.reviewId !== completeCase?.id) {
		return "Keep the queue behavior in this change and move unrelated settings to another change.";
	}
	return stored.practiceSlug === practiceKey("describe-what-and-why")
		? "Explain why a retry needs its own timeout, and what the caller sees when it expires."
		: "Give reviewers the test command and say which error a timed-out retry should return.";
}

function courseCitations(stored: CourseResult): EvidenceCitation[] {
	if (stored.reviewId === completeCase?.id || stored.reviewId === earlierCase?.id) {
		return caseCitations(stored, stored.reviewId === earlierCase?.id);
	}
	if (stored.problemCount === 0) {
		return [];
	}
	const index = courseResults
		.filter((recorded) => recorded.reviewId === stored.reviewId)
		.indexOf(stored);
	const first = passages[index % passages.length] ?? passages[0];
	return first === undefined
		? []
		: [
				{
					...first,
					endLine: first.startLine + first.quote.split("\n").length - 1,
					side: "NEW",
					sourceKind: "scm.pull-request.diff",
					sourcePath: null,
					commit: null,
					verification: null,
				},
			];
}

const ownProfiles: Wire<ProfileReview>[] = [
	profile,
	...pagingReviews.map((entry): Wire<ProfileReview> => ({
		review: asReviewRef(entry),
		results: courseResults
			.filter(({ reviewId: id }) => id === entry.id)
			.map((stored) => ({
				...stored,
				acceptedAt: stored.acceptedAt ?? undefined,
				capturedAt: stored.capturedAt ?? undefined,
				summary: stored.summary ?? undefined,
				markedIncorrectAt: stored.markedIncorrectAt ?? undefined,
				severity: stored.severity ?? undefined,
				unverifiableReason: stored.unverifiableReason ?? undefined,
			})),
		feedback: orbitCourse.feedback
			.filter(({ reviewId: id }) => id === entry.id)
			.map((piece) => ({
				id: piece.id,
				destination: piece.destination,
				state: piece.state,
				deliveredAt: piece.deliveredAt ?? undefined,
				copies: [],
			})),
		positionOnWork: 1,
		totalOnWork: 1,
	})),
]
	.sort((a, b) => b.review.createdAt.localeCompare(a.review.createdAt))
	.map((entry, index, entries) => ({
		...entry,
		positionOnWork: entries.length - index,
		totalOnWork: entries.length,
	}));

function asReviewRef(
	entry: Wire<ReviewDetail> | Wire<(typeof courseReviews)[number]>,
): Wire<ReviewRef> {
	return {
		id: entry.id,
		kind: entry.kind,
		item: entry.item,
		origin: entry.origin,
		status: entry.status,
		createdAt: entry.createdAt,
		completedAt: entry.completedAt ?? undefined,
		itemVersion: entry.itemVersion ?? undefined,
		feedbackAfterReview: entry.feedbackAfterReview ?? undefined,
	};
}

function plannedPractices(entry: (typeof courseReviews)[number]) {
	return entry.id === completeCase?.id ? entry.practices.map(unreturnedPractice) : entry.practices;
}

function fixtureFeedbackDecision(entry: (typeof courseReviews)[number]) {
	if (entry.id === completeCase?.id) {
		return { work: "FEEDBACK" };
	}
	if (entry.id === partialCase?.id) {
		return { work: "PERSON_ONLY" };
	}
	return entry.feedbackAfterReview;
}

function reviewDetail(entry: (typeof courseReviews)[number]): ReviewDetail {
	const { item, completedAt, createdAt, orderedAt, sealedAt, startedBy, ...facts } = entry;
	const source = reviewById.get(entry.id);
	return {
		...facts,
		requestedBy: null,
		practices: plannedPractices(entry),
		feedbackAfterReview: fixtureFeedbackDecision(entry),
		item: { ...item, removedAt: undefined },
		completedAt: completedAt === null ? null : new Date(completedAt),
		createdAt: new Date(createdAt),
		orderedAt: new Date(orderedAt),
		sealedAt: sealedAt === null ? null : new Date(sealedAt),
		startedBy:
			startedBy === null
				? null
				: {
						...startedBy,
						occurredAt: new Date(startedBy.occurredAt),
						decidedAt: startedBy.decidedAt === null ? null : new Date(startedBy.decidedAt),
						retryAt: undefined,
					},
		cost:
			source === undefined
				? { costUsd: null, priced: false, includesUpperBound: false }
				: { costUsd: (source.costCents / 100).toFixed(2), priced: true, includesUpperBound: false },
		generatedPaths: null,
		linkedIssueNotes: [],
		live: {
			status: entry.status,
			stopping: false,
			practices: [],
		},
		runtime: null,
		usage: null,
	};
}

function courseCalls(entry: (typeof courseReviews)[number]): ReviewCallDetail[] {
	if (entry.id === caseId) {
		return caseWorkflowCalls(entry, featuredResults);
	}
	if (entry.id !== partialCase?.id) {
		return [];
	}
	return plannedPractices(entry).map((practice, index) => {
		const answer = courseResults.find(
			(row) => row.reviewId === entry.id && row.practiceSlug === practice.practiceSlug,
		);
		const call = reviewCall(practice.practiceName, {
			id: `d7c78c21-f96e-4e48-96a8-${String(index + 1).padStart(12, "0")}`,
			practiceSlugs: [practice.practiceSlug],
			state: answer ? "SUCCEEDED" : "FAILED",
			failureReason: answer ? null : "TIME",
			askedAt: new Date(entry.createdAt),
			startedAt: new Date(entry.createdAt),
			endedAt: entry.completedAt === null ? null : new Date(entry.completedAt),
		});
		return {
			...callDetails(call),
			answer:
				answer?.summary ??
				(answer?.outcome === "MET" ? "The reviewed change follows this practice." : null),
			failure: answer
				? null
				: { reason: "TIME", message: "The check did not finish in time.", at: null },
		};
	});
}

function courseTrace(entry: (typeof courseReviews)[number]) {
	const detail = reviewDetail(entry);
	const trace = reviewTraceOf(detail);
	if (trace.content === null || entry.audience === "PERSONAL") {
		return { ...trace, content: null, contentState: "HIDDEN" };
	}
	const results = courseResults.filter((recorded) => recorded.reviewId === entry.id);
	const pieces = orbitCourse.feedback.filter(
		(entryFeedback) => entryFeedback.reviewId === entry.id,
	);
	return {
		...trace,
		content: {
			...trace.content,
			caseContext:
				entry.id === caseId || entry.id === earlierCase?.id
					? completeCaseContext(results, entry.id === caseId)
					: undefined,
			results: {
				total: results.length,
				shown: results.map((recorded) => ({
					...recorded,
					subject:
						entry.id === caseId || entry.id === earlierCase?.id ? traceSubject(recorded) : null,
					evidenceHidden: false,

					places:
						entry.id === caseId
							? caseEvidencePlaces(recorded)
							: courseCitations(recorded).map(({ path, startLine, endLine, side, sourceKind }) => ({
									callId: null,
									path,
									startLine,
									endLine,
									side,
									sourceKind,
								})),
				})),
			},
			feedback: {
				loaded: true,
				onPracticePage: pieces
					.filter(({ destination }) => destination === "PRACTICE_PAGE")
					.map((piece) => ({ id: piece.id, resultIds: [piece.resultId] })),
				onWork: pieces
					.filter(({ destination }) => destination === "ON_WORK")
					.map((piece) => ({
						id: piece.id,
						resultIds: [piece.resultId],
						state: piece.state,
						text: piece.body,
						textHidden: false,
						deliveredAt: piece.deliveredAt,
						comments: [],
					})),
			},
		},
	};
}

function courseLineage(entry: (typeof courseReviews)[number]) {
	const detail = reviewDetail(entry);
	const pieces = orbitCourse.feedback
		.filter(({ reviewId: id, destination }) => id === entry.id && destination === "ON_WORK")
		.map((piece) => ({ ...piece, resultIds: [piece.resultId] }));
	return storyLineage({
		root: { kind: "REVIEW", id: entry.id },
		item: detail.item,
		reviews: [
			{
				id: detail.id,
				kind: detail.kind,
				status: detail.status,
				createdAt: detail.createdAt,
				completedAt: detail.completedAt ?? undefined,
				origin: detail.origin,
				item: detail.item,
			},
		],
		results: courseResults
			.filter((recorded) => recorded.reviewId === entry.id)
			.map((stored) => ({
				result: {
					id: stored.id,
					reviewId: stored.reviewId,
					item: detail.item,
					practiceSlug: stored.practiceSlug,
					practiceName: stored.practiceName,
					outcome: stored.outcome,
					summary: stored.summary,
					severity: stored.severity,
					currentness: stored.currentness,
					capturedAt: stored.capturedAt === null ? null : new Date(stored.capturedAt),
					recordedAt: new Date(stored.recordedAt),
					unverifiableReason: stored.unverifiableReason,
				},
				problems: stored.problems.map(({ id, severity, summary }) => ({ id, severity, summary })),
			})),
		feedback: pieces.map((piece) => ({
			basis: piece.resultIds,
			feedback: {
				id: piece.id,
				destination: "ON_WORK",
				state: piece.state,
				deliveredAt: piece.deliveredAt === null ? null : new Date(piece.deliveredAt),
				withdrawn: false,
			},
		})),
	});
}

const unknown = () => HttpResponse.json({ status: 404 }, { status: 404 });

const peopleByActor = new Map(Object.entries(story.people));

function previewActor(request: Request) {
	return (
		/\bas\d+=(?<actor>\w+)\b/u.exec(request.headers.get("cookie") ?? "")?.groups?.actor ?? "alex"
	);
}

function profileResult(stored: CourseResult): Wire<ResultList> {
	return {
		...stored,
		acceptedAt: stored.acceptedAt ?? undefined,
		capturedAt: stored.capturedAt ?? undefined,
		summary: stored.summary ?? undefined,
		markedIncorrectAt: stored.markedIncorrectAt ?? undefined,
		severity: stored.severity ?? undefined,
		unverifiableReason: stored.unverifiableReason ?? undefined,
	};
}

function orbitProfiles(actor: string): Wire<ProfileReview>[] {
	const person = peopleByActor.get(actor);
	if (person === undefined) {
		return [];
	}
	const allowed = new Set(
		orbitCourse.reviews.filter((entry) => entry.person.id === person.id).map(({ id }) => id),
	);
	const ordinary = courseReviews.filter(
		(entry) =>
			entry.item.id !== paging.id &&
			entry.id !== caseId &&
			entry.id !== earlierCase?.id &&
			allowed.has(entry.id),
	);
	const featured =
		actor === "alex" ? [completeCase, earlierCase].filter((entry) => entry !== undefined) : [];
	return [
		...(actor === "alex" ? ownProfiles : []),
		...[...ordinary, ...featured].map((entry): Wire<ProfileReview> => ({
			review: {
				...asReviewRef(entry),
				feedbackAfterReview: fixtureFeedbackDecision(entry) ?? undefined,
			},
			results: courseResults
				.filter(
					(recorded) =>
						recorded.reviewId === entry.id &&
						(!featured.includes(entry) || visibleToAlex(recorded)),
				)
				.map(profileResult),
			feedback: orbitCourse.feedback
				.filter((piece) => piece.reviewId === entry.id && piece.state === "DELIVERED")
				.map(({ id, destination, state, deliveredAt }) => ({
					id,
					destination,
					state,
					deliveredAt: deliveredAt ?? undefined,
					copies: [],
				})),
			positionOnWork: courseReviews.filter(
				(row) =>
					allowed.has(row.id) && row.item.id === entry.item.id && row.createdAt <= entry.createdAt,
			).length,
			totalOnWork: courseReviews.filter(
				(row) => allowed.has(row.id) && row.item.id === entry.item.id,
			).length,
		})),
	];
}

function ownCalls({ review: ref, results }: Wire<ProfileReview>) {
	return callJournal(
		ref.id,
		results.map(({ id, practiceName, practiceSlug }) =>
			reviewCall(practiceName, {
				id,
				kind: "WORKFLOW",
				contentState: "HIDDEN",
				practiceSlugs: [practiceSlug],
				askedAt: new Date(ref.createdAt),
				startedAt: new Date(ref.createdAt),
				endedAt: ref.completedAt === undefined ? null : new Date(ref.completedAt),
			}),
		),
	);
}

function orbitOwnReview(view: Wire<ProfileReview>) {
	const earlier = courseReviews.find(({ id }) => id === view.review.id);
	const context =
		earlier?.id === caseId ? completeCaseContext(featuredResults.filter(visibleToAlex)) : undefined;
	return {
		item: view.review.item,
		results: view.results,
		review: view.review,
		live: {
			status: view.review.status,
			stopping: false,
			practices:
				earlier === undefined
					? []
					: plannedPractices(earlier)
							.filter(
								(practice) =>
									earlier.id !== caseId ||
									view.results.some(({ practiceSlug }) => practiceSlug === practice.practiceSlug),
							)
							.map((practice) => ({
								slug: practice.practiceSlug,
								name: practice.practiceName,
								status: practice.status,
								reason: practice.reason ?? undefined,
							})),
		},
		events: [],
		caseContext: context,
	};
}

export function handlers(role: WorkspaceMembership["role"], instanceAdmin = false) {
	const admin = role !== "MEMBER" || instanceAdmin;
	const owner = (request: Request) => !instanceAdmin && previewActor(request) === "alex";
	const profiles = (request: Request) =>
		instanceAdmin ? [] : orbitProfiles(previewActor(request));
	const prefix = `*/workspaces/${WORKSPACE}`;
	return [
		http.get(`${prefix}/practices/definition-options`, () =>
			HttpResponse.json({
				...mockDefinitionOptions,
				itemTypes: mockDefinitionOptions.itemTypes.map((type) => ({
					...type,
					events: type.events.map((event) =>
						event.name === "scm.pull_request.synchronized"
							? { ...event, label: "a new commit" }
							: event,
					),
				})),
			}),
		),
		http.get(`${prefix}/my-reviews`, ({ request }) =>
			HttpResponse.json({
				content: profiles(request).map(({ review: earlier }) => ({
					reviewId: earlier.id,
					itemId: earlier.item.id,
					label: earlier.item.title ?? earlier.item.label,
					status: earlier.status,
					createdAt: earlier.createdAt,
				})),
			} satisfies Wire<CursorPageDtoMyReview>),
		),
		http.get(`${prefix}/my-reviews/:reviewId`, ({ request, params }) => {
			const found = profiles(request).find(({ review: entry }) => entry.id === params.reviewId);
			if (found === undefined) {
				return unknown();
			}
			return found.review.item.id === paging.id
				? HttpResponse.json({
						...own,
						review: found.review,
						results: found.results,
						live: { ...own.live, status: found.review.status },
					})
				: HttpResponse.json(orbitOwnReview(found));
		}),
		http.get(`${prefix}/my-reviews/:reviewId/calls`, ({ request, params }) => {
			const view = profiles(request).find((entry) => entry.review.id === params.reviewId);
			return view ? HttpResponse.json(ownCalls(view)) : unknown();
		}),
		http.get(`${prefix}/practices/reviews/results/:id`, ({ params }) => {
			const stored = courseResults.find(
				({ id, item }) => id === params.id && item.id !== paging.id,
			);
			if (!admin || stored === undefined) {
				return;
			}
			const { item, id, summary, outcome, practiceName, practiceSlug } = stored;
			const detail = resultDetail();
			return HttpResponse.json({
				...detail,
				facts: factsByPractice[practiceSlug] ?? null,
				id,
				item,
				summary,
				outcome,
				practiceName,
				practiceSlug,
				explanation: summary,
				problems: courseProblems(stored),
				example: null,
				marks: [],
				evidence: {
					citations: courseCitations(stored),
					openQuestions: [],
					inapplicability: null,
					search: null,
				},
			});
		}),
		http.get(`${prefix}/practices/results/:id`, ({ request, params }) => {
			const earlier = profiles(request).find(({ results }) =>
				results.some(({ id }) => id === params.id),
			);
			const summary = earlier?.results.find(({ id }) => id === params.id);
			if (summary === undefined) {
				return unknown();
			}
			if (params.id === resultId) {
				return HttpResponse.json(ownResult);
			}
			const stored = courseResults.find(({ id }) => id === params.id);
			return HttpResponse.json({
				...ownResult,
				...summary,
				facts: factsByPractice[summary.practiceSlug] ?? null,
				explanation: summary.summary,
				problems: stored ? courseProblems(stored) : [],
				evidence:
					stored === undefined
						? null
						: {
								citations: courseCitations(stored),
								openQuestions: [],
								inapplicability: null,
								search: null,
							},
				feedback:
					earlier?.feedback.filter((piece) =>
						orbitCourse.feedback.some(
							(record) => record.id === piece.id && record.resultId === params.id,
						),
					) ?? [],
			});
		}),
		http.get(`${prefix}/practices/feedback/practice-page`, ({ request }) => {
			const item = new URL(request.url).searchParams.get("itemId");
			return item === null
				? undefined
				: HttpResponse.json(owner(request) && item === paging.id ? [feedbackCard] : []);
		}),
		http.get(`${prefix}/practices/items/${paging.id}`, ({ request }) =>
			HttpResponse.json({
				item: paging,
				state: "OPEN",
				author: {
					login: story.people.alex.login,
					name: story.people.alex.name,
					avatarUrl: undefined,
				},
				reviews: {
					content: owner(request) ? ownProfiles : [],
					page: 0,
					size: 20,
					totalPages: owner(request) ? 1 : 0,
					totalElements: owner(request) ? ownProfiles.length : 0,
				},
			} satisfies Wire<WorkPage>),
		),
		http.get(`${prefix}/practices/items/${paging.id}/trace`, () =>
			admin
				? HttpResponse.json({
						item: paging,
						reviews: ownProfiles.map(({ review: entry }) => entry),
						events: [],
						practices: [],
					} satisfies Wire<ItemTrace>)
				: unknown(),
		),
		http.get(`${prefix}/practices/items/:itemId`, ({ request, params }) => {
			const entry = courseReviews.find(({ item }) => item.id === params.itemId);
			if (entry === undefined) {
				return unknown();
			}
			const content = profiles(request).filter(({ review: row }) => row.item.id === params.itemId);
			return HttpResponse.json({
				item: entry.item,
				reviews: { content, page: 0, size: 20, totalPages: 1, totalElements: content.length },
			} satisfies Wire<WorkPage>);
		}),
		http.get(`${prefix}/practices/items/:itemId/trace`, ({ params }) => {
			const matching = courseReviews.filter(
				({ item, audience }) => item.id === params.itemId && audience !== "PERSONAL",
			);
			return admin && matching[0] !== undefined
				? HttpResponse.json({
						item: matching[0].item,
						reviews: matching.map(asReviewRef),
						events: [],
						practices: [],
					} satisfies Wire<ItemTrace>)
				: unknown();
		}),
		http.get(`${prefix}/practices/reviews/${reviewId}`, () =>
			admin ? HttpResponse.json(staff) : unknown(),
		),
		http.get(`${prefix}/practices/reviews/lineage`, ({ request }) => {
			const reviewKey = new URL(request.url).searchParams.get("reviewId");
			if (!admin) {
				return unknown();
			}
			if (reviewKey === scanId) {
				return HttpResponse.json(scanLineage);
			}
			const entry = courseReviews.find(
				({ id, audience }) => id === reviewKey && audience !== "PERSONAL",
			);
			return entry === undefined ? unknown() : HttpResponse.json(courseLineage(entry));
		}),
		http.get(`${prefix}/practices/reviews/:reviewId/coverage`, ({ params }) => {
			if (!admin || !courseReviews.some(({ id }) => id === params.reviewId)) {
				return unknown();
			}
			const featured = params.reviewId === caseId || params.reviewId === partialCase?.id;
			const count = params.reviewId === caseId ? 4 : 1;
			return HttpResponse.json({
				contentState: featured ? "SHOWN" : "UNAVAILABLE",
				fileCount: featured ? count : null,
				files: [],
				practices: [],
				excluded: null,
				truncated: false,
			});
		}),
		http.get(`${prefix}/practices/reviews/${scanId}`, () =>
			admin ? HttpResponse.json(scan) : unknown(),
		),
		http.get(`${prefix}/practices/reviews/${scanId}/trace`, () =>
			admin
				? HttpResponse.json({
						...reviewTraceOf(scan),
						content: { ...reviewTraceOf(scan).content, results: { total: 1, shown: [scanResult] } },
					})
				: unknown(),
		),
		http.get(`${prefix}/practices/reviews/${scanId}/calls`, () =>
			admin ? HttpResponse.json(callJournal(scanId, [scanCall])) : unknown(),
		),
		http.get(`${prefix}/practices/reviews/${scanId}/calls/${scanCall.id}`, () =>
			admin
				? HttpResponse.json({
						...callDetails(scanCall),
						key: "README.md",
						answer: "The README gives the command to run the test suite.",
					} satisfies ReviewCallDetail)
				: unknown(),
		),
		http.get(`${prefix}/practices/reviews/${scanId}/report`, () =>
			admin
				? HttpResponse.json({
						...COMPLETE_REPORT,
						reviewId: scanId,
						counts: { ...EMPTY_COUNTS, files: 1, practiceItemPairs: 1, reviewed: 1, met: 1 },
						recordedCounts: null,
						requestedBy: null,
						withheldReasons: [],
						notReviewedReasons: [],
						practices: [],
						problemChanges: { new: 0, unchanged: 0, updated: 0, absent: 0 },
					})
				: unknown(),
		),
		http.get(`${prefix}/practices/reviews/${scanId}/report/:list`, () =>
			admin ? HttpResponse.json({ content: [] }) : unknown(),
		),
		http.get(`${prefix}/practices/reviews/:reviewId`, ({ params }) => {
			const entry = courseReviews.find(({ id }) => id === params.reviewId);
			return admin && entry !== undefined ? HttpResponse.json(reviewDetail(entry)) : undefined;
		}),
		http.get(`${prefix}/practices/reviews/:reviewId/trace`, ({ params }) => {
			const entry = courseReviews.find(({ id }) => id === params.reviewId);
			return admin && entry !== undefined ? HttpResponse.json(courseTrace(entry)) : unknown();
		}),
		http.get(`${prefix}/practices/reviews/:reviewId/calls`, ({ params }) => {
			const entry = courseReviews.find(({ id }) => id === params.reviewId);
			return admin && entry !== undefined
				? HttpResponse.json(callJournal(entry.id, courseCalls(entry).map(summaryOf)))
				: unknown();
		}),
		http.get(`${prefix}/practices/reviews/:reviewId/calls/:callId`, ({ params }) => {
			const entry = courseReviews.find(({ id }) => id === params.reviewId);
			const call = entry && courseCalls(entry).find((row) => row.id === params.callId);
			return admin && call ? HttpResponse.json(call) : unknown();
		}),
		http.get(`${prefix}/practices/reviews/feedback/:id`, ({ params }) => {
			const piece = courseFeedback.find(({ row }) => row.id === params.id);
			if (!admin || !piece) {
				return;
			}
			const { row } = piece;
			return HttpResponse.json({
				...feedbackDetail(),
				...row,
				body: row.bodyPreview,
				basis: [],
				copies: [],
				sends: [],
				checks: [],
				decisions: [],
			});
		}),
		...seminarHandlers(role, instanceAdmin),
		...courseHandlers(role, instanceAdmin),
	];
}

const documentEvidence = {
	openQuestions: [],
	inapplicability: null,
	search: null,
	citations: [
		{
			sourceKind: "docs.document.core",
			path: "Method → Sources",
			sourcePath: null,
			startLine: null,
			endLine: null,
			side: null,
			commit: null,
			quote:
				"The study includes sources from the two public archives. Interview notes stay in a separate collection.",
			verification: null,
		},
	],
};

const documentCall = "71000000-0000-4000-8000-000000000011";

function documentContext(results: { id: string }[], forStaff = false) {
	const evidence = documentEvidence.citations.map(({ path, sourceKind, quote }) => ({
		path,
		source: sourceKind,
		quote,
		line: 2,
		endLine: 2,
		call: forStaff ? documentCall : undefined,
		context: {
			startLine: 1,
			lines: [
				"We collected material from January to June.",
				quote,
				"We removed duplicate records before coding the sample.",
			],
		},
	}));
	return { results: Object.fromEntries(results.map(({ id }) => [id, { person: null, evidence }])) };
}

function documentWorkflow(
	entry: (typeof seminar.courseReviews)[number],
	results: CourseResult[],
): ReviewCallDetail[] {
	if (entry.completedAt === null || results.length === 0) {
		return [];
	}
	const askedAt = new Date(entry.createdAt);
	const startedAt = new Date(askedAt.getTime() + 12_000);
	const endedAt = new Date(entry.completedAt);
	const path = "Method → Sources";
	return [
		{
			...callDetails(
				reviewCall("Review the method", {
					id: "71000000-0000-4000-8000-000000000010",
					kind: "WORKFLOW",
					practiceSlugs: results.map((row) => row.practiceSlug),
				}),
			),
			askedAt,
			startedAt,
			endedAt,
			asked: {
				...emptyQuestion,
				workflow: "Review the method",
				people: [],
				practices: results.map((row) => row.practiceSlug),
			},
			answer: results.map((row) => ({
				practice: row.practiceSlug,
				person: null,
				outcome: row.outcome,
				reason: row.summary ?? row.practiceName,
			})),
			facts: {
				agents: { asked: 1, failed: 0 },
				read: [{ source: "docs.document.core", read: 1, of: 1 }],
				notCaptured: [],
			},
		},
		{
			...callDetails(
				reviewCall("Read the method", { practiceSlugs: results.map((row) => row.practiceSlug) }),
			),
			id: documentCall,
			parentId: "71000000-0000-4000-8000-000000000010",
			kind: "AGENT",
			label: "Check the sources",
			phase: "Read the method",
			askedAt: startedAt,
			startedAt,
			endedAt,
			inputTokens: 1000,
			outputTokens: 124,
			asked: {
				...emptyQuestion,
				prompt:
					"Which sources did the authors include? Quote the selection rule if the method gives one.",
				parts: [{ title: "Method", paths: [path] }],
			},
			did: [{ at: startedAt.getTime(), tool: "Read", on: path }],
			answer:
				"The method identifies two public archives. It does not say how the authors chose the records.",
		},
	];
}

function documentProblems(stored: Wire<Pick<ResultList, "id" | "problems">>) {
	return stored.problems.map((problem, position) => ({
		...problem,
		basis: null,
		key: null,
		citations: documentEvidence.citations,
		position,
		resultId: stored.id,
		explanation: problem.summary,
		nextStep: "Explain which sources are included and why.",
	}));
}

function seminarReview(id: string | readonly string[] | undefined) {
	return seminar.courseReviews.find((entry) => entry.id === id);
}

const seminarPeople = new Map(Object.entries(story.people));
function ownSeminarReviews(request: Request, instanceAdmin: boolean): Wire<ProfileReview>[] {
	const actor =
		/\bas\d+=(?<actor>\w+)\b/u.exec(request.headers.get("cookie") ?? "")?.groups?.actor ?? "alex";
	const person = seminarPeople.get(actor);
	if (instanceAdmin || person === undefined) {
		return [];
	}
	const allowed = new Set(
		seminarCourse.reviews.filter((entry) => entry.person.id === person.id).map(({ id }) => id),
	);
	return seminar.courseReviews
		.filter((entry) => allowed.has(entry.id))
		.map((entry) => ({
			review: asReviewRef(entry),
			results: seminar.courseResults
				.filter((found) => found.reviewId === entry.id)
				.map((stored) => ({
					...stored,
					acceptedAt: stored.acceptedAt ?? undefined,
					capturedAt: stored.capturedAt ?? undefined,
					summary: stored.summary ?? undefined,
					markedIncorrectAt: stored.markedIncorrectAt ?? undefined,
					severity: stored.severity ?? undefined,
					unverifiableReason: stored.unverifiableReason ?? undefined,
				})),
			feedback: [],
			positionOnWork: 1,
			totalOnWork: 1,
		}));
}

function seminarHandlers(role: WorkspaceMembership["role"], instanceAdmin: boolean) {
	const canAdminister = role !== "MEMBER" || instanceAdmin;
	const prefix = `*/workspaces/${seminarCourse.slug}/practices`;
	const ownPath = `*/workspaces/${seminarCourse.slug}/my-reviews`;
	const visiblePractice = seminarCourse.practices.map((practice) => ({
		slug: practice.slug,
		groupSlug: practice.group.slug,
		currentVersion: { name: practice.name },
		feedbackMode: { effective: practice.active ? "AUTOMATIC" : "OFF" },
	}));

	return [
		http.get(`*/workspaces/${seminarCourse.slug}/practice-groups`, () =>
			HttpResponse.json(seminarCourse.groups),
		),
		http.get(prefix, () => HttpResponse.json(visiblePractice)),

		http.get(ownPath, ({ request }) =>
			HttpResponse.json({
				content: ownSeminarReviews(request, instanceAdmin).map(({ review: entry }) => ({
					reviewId: entry.id,
					itemId: entry.item.id,
					label: entry.item.title ?? entry.item.label,
					status: entry.status,
					createdAt: entry.createdAt,
				})),
			}),
		),
		http.get(`${ownPath}/:reviewId`, ({ request, params }) => {
			const entry = ownSeminarReviews(request, instanceAdmin).find(
				({ review: owned }) => owned.id === params.reviewId,
			);
			return entry === undefined
				? unknown()
				: HttpResponse.json({
						item: entry.review.item,
						review: entry.review,
						caseContext: documentContext(entry.results),
						results: entry.results,
						events: [],
						live: {
							status: entry.review.status,
							stopping: false,
							practices: entry.results.map((stored) => ({
								slug: stored.practiceSlug,
								name: stored.practiceName,
								status: "DONE",
							})),
						},
					});
		}),
		http.get(`${ownPath}/:reviewId/calls`, ({ request, params }) => {
			const view = ownSeminarReviews(request, instanceAdmin).find(
				(entry) => entry.review.id === params.reviewId,
			);
			return view ? HttpResponse.json(ownCalls(view)) : unknown();
		}),
		http.get(`${prefix}/results/:resultId`, ({ request, params }) => {
			const stored = ownSeminarReviews(request, instanceAdmin)
				.flatMap(({ results }) => results)
				.find(({ id }) => id === params.resultId);
			return stored === undefined
				? unknown()
				: HttpResponse.json({
						...ownResult,
						...stored,
						practiceVersionNumber: 1,
						evidence: documentEvidence,
						problems: documentProblems(stored),
						explanation:
							stored.summary ??
							"The method names the archives, but the passage does not give a rule for including sources.",
						feedback: [],
					});
		}),
		http.get(`${prefix}/items/:itemId`, ({ request, params }) => {
			const reviews = ownSeminarReviews(request, instanceAdmin).filter(
				({ review: owned }) => owned.item.id === params.itemId,
			);
			const item = reviews[0]?.review.item;
			if (item === undefined) {
				return unknown();
			}
			return HttpResponse.json({
				item,
				reviews: {
					content: reviews,
					page: 0,
					size: 20,
					totalPages: 1,
					totalElements: reviews.length,
				},
			});
		}),
		http.get(`${prefix}/feedback/practice-page`, () => HttpResponse.json([])),
		http.get(`${prefix}/definition-options`, () =>
			HttpResponse.json({
				...mockDefinitionOptions,
				itemTypes: mockDefinitionOptions.itemTypes.filter(({ kind }) => kind === "docs.document"),
			}),
		),
		http.get(`${prefix}/reviews/:reviewId`, ({ params }) => {
			const entry = seminarReview(params.reviewId);
			return canAdminister && entry !== undefined
				? HttpResponse.json(reviewDetail(entry))
				: unknown();
		}),
		http.get(`${prefix}/reviews/:reviewId/trace`, ({ params }) => {
			const entry = seminarReview(params.reviewId);
			if (!canAdminister || entry === undefined) {
				return unknown();
			}
			const trace = reviewTraceOf(reviewDetail(entry));
			const results = seminar.courseResults.filter((found) => found.reviewId === entry.id);
			return HttpResponse.json({
				...trace,
				content: {
					...trace.content,
					caseContext: documentContext(results, true),
					results: {
						total: results.length,
						shown: results.map((stored) => ({
							...stored,
							subject: { person: null },
							evidenceHidden: false,
							places: documentEvidence.citations.map(
								({ path, startLine, endLine, side, sourceKind }) => ({
									callId: documentCall,
									path,
									startLine,
									endLine,
									side,
									sourceKind,
								}),
							),
						})),
					},
					feedback: { loaded: true, onWork: [], onPracticePage: [] },
				},
			});
		}),
		http.get(`${prefix}/reviews/results/:resultId`, ({ params }) => {
			const stored = seminar.courseResults.find(({ id }) => id === params.resultId);
			return canAdminister && stored !== undefined
				? HttpResponse.json({
						...resultDetail(),
						...stored,
						explanation:
							stored.summary ??
							"The method names the archives, but the passage does not give a rule for including sources.",
						problems: documentProblems(stored),
						example: null,
						marks: [],
						feedback: [],
						evidence: documentEvidence,
					})
				: unknown();
		}),
		http.get(`${prefix}/reviews/:reviewId/calls`, ({ params }) => {
			const entry = seminarReview(params.reviewId);
			if (!canAdminister || !entry) {
				return unknown();
			}
			const calls = documentWorkflow(
				entry,
				seminar.courseResults.filter((row) => row.reviewId === entry.id),
			);
			return HttpResponse.json(callJournal(entry.id, calls.map(summaryOf)));
		}),
		http.get(`${prefix}/reviews/:reviewId/calls/:callId`, ({ params }) => {
			const entry = seminarReview(params.reviewId);
			if (!canAdminister || !entry) {
				return unknown();
			}
			const call = documentWorkflow(
				entry,
				seminar.courseResults.filter((row) => row.reviewId === entry.id),
			).find((row) => row.id === params.callId);
			return call ? HttpResponse.json(call) : unknown();
		}),
		http.get(`${prefix}/reviews/:reviewId/coverage`, ({ params }) =>
			canAdminister && seminarReview(params.reviewId)
				? HttpResponse.json({
						contentState: "UNAVAILABLE",
						fileCount: null,
						files: [],
						practices: [],
						excluded: null,
						truncated: false,
					})
				: unknown(),
		),
		http.get(`${prefix}/items/:itemId/trace`, ({ params }) => {
			const entries = seminar.courseReviews.filter(({ item }) => item.id === params.itemId);
			return canAdminister && entries[0] !== undefined
				? HttpResponse.json({
						item: entries[0].item,
						reviews: entries.map(asReviewRef),
						events: [],
						practices: [],
					})
				: unknown();
		}),
	];
}
