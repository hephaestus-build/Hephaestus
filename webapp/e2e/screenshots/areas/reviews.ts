import { HttpResponse, http } from "msw";
import { storyLineage } from "@/areas/reviews/admin/practice-reviews/lineage-fixtures";

import { WORKSPACE, minutesAgo, story } from "#screenshot-story";
import type {
	CursorPageDtoMyReview,
	FollowedItemTrace,
	ItemRef,
	ItemTrace,
	OffsetPageDtoReviewSummary,
	PracticePageFeedback,
	ProfileReview,
	ResultDetail,
	ResultList,
	ReviewDetail,
	ReviewRef,
	ReviewQueue,
	ReviewStep,
	ReviewStepDetail,
	ReviewSteps,
	ReviewTraceResult,
	WorkPage,
	WorkspaceMembership,
} from "@/api/types.gen";
import {
	feedbackCounts,
	idleReviewQueue,
	practiceReviewOverview,
	practiceReviewTiming,
	reviewDetailCompleted,
	reviewTraceOf,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import {
	COMPLETE_REPORT,
	EMPTY_COUNTS,
} from "@/areas/reviews/admin/practice-reviews/report/fixtures";
import type { Wire } from "@/lib/dates";

export const paging = {
	...story.work.paging,
	id: "219",
	removedAt: undefined,
} satisfies ItemRef;
export const reviewId = "70b7d04a-60a7-4e07-9a9f-d84ee6406289";
export const scanId = "e49ec9fd-9131-4aeb-8940-614a992dc2e8";
const resultId = "ae45ae15-ef61-4c85-bc36-4cee44bdc09a";
const feedbackId = "4b5c3a97-20ef-43f5-b2fd-b57b2fe37e89";
const { practice } = story.feedback.verify;
const review = {
	kind: "ITEM",
	origin: "EVENT",
	status: "COMPLETE",
	id: reviewId,
	item: paging,
	createdAt: minutesAgo(90).toISOString(),
	completedAt: minutesAgo(88).toISOString(),
} satisfies Wire<ReviewRef>;
const result = {
	currentness: "CURRENT",
	origin: "EVENT",
	outcome: "NOT_MET",
	id: resultId,
	item: paging,
	reviewId,
	recordedAt: minutesAgo(88).toISOString(),
	practiceName: practice.name,
	practiceSlug: practice.slug,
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
		practices: [{ name: practice.name, slug: practice.slug, status: "DONE" }],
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
	coverage: null,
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
	practiceName: practice.name,
	practiceSlug: practice.slug,
	body: "The dashboard change gives reviewers no steps to check the second page.",
	nextStep: "Describe how to open the second page and what its result should contain.",
	groupName: null,
	groupSlug: null,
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
	feedbackAfterReview: null,
	item: paging,
	audience: { kind: "PERSONAL" as const, teamProjectId: null },
	feedback: feedbackCounts([]),
	results: null,
	runtime: null,
	sealedAt: null,
	usage: null,
	practices: reviewDetailCompleted.practices.slice(0, 1).map((entry) => ({
		...entry,
		practiceName: practice.name,
		practiceSlug: practice.slug,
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
	audience: { kind: "OPERATIONAL", teamProjectId: null },
	kind: "SCAN",
	itemVersion: commit,
	reviewedVersion: { kind: "REPOSITORY_COMMIT", commit, ref: "main" },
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

const scanStep = {
	id: "d7c78c21-f96e-4e48-96a8-07a67b530df1",
	jobId: "ee6d791e-bdc8-4d61-97e6-97b363747383",
	attempt: 0,
	contents: "STORED",
	kind: "AGENT",
	label: "Find the test command",
	name: "test-command",
	parentPath: null,
	path: "repository[0].test-command",
	practice: story.feedback.tests.practice,
	reason: null,
	state: "SUCCEEDED",
	startedAt: scan.createdAt,
	endedAt: scan.completedAt,
} satisfies ReviewStep;
const scanSteps = {
	contentState: "SHOWN",
	reviewId: scanId,
	steps: [scanStep],
} satisfies ReviewSteps;
const scanResult = {
	id: "addeed35-3761-4eaf-84b0-7da5d93ef391",
	item: scan.item,
	practiceSlug: story.feedback.tests.practice.slug,
	outcome: "MET",
	severity: null,
	summary: "The README gives the command to run the test suite.",
	recordedAt: scan.completedAt,
	anchors: [],
	places: [],
	problems: [],
	evidenceHidden: false,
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

const personalRows = Array.from({ length: 8 }, (_, position) => {
	const items = [story.work.retries, story.work.cache, story.work.metrics, story.work.paging];
	const item = items[position % items.length] ?? story.work.paging;
	const id = `4ea7efe6-9558-4136-b82d-7065541b7b2${position}`;
	const statuses = [
		"RUNNING",
		"QUEUED",
		"FAILED",
		"PARTIAL",
		"COMPLETE",
		"COMPLETE",
		"CANCELLED",
		"COMPLETE",
	];
	const status = statuses[position] ?? "COMPLETE";
	return {
		...staff,
		id,
		item: { ...item, id: item.label.slice(1), removedAt: undefined },
		origin: position % 2 === 0 ? "REQUEST" : "EVENT",
		status,
		createdAt: minutesAgo(position * 11 + 4),
		orderedAt: minutesAgo(position * 11 + 4),
		completedAt: position < 2 ? null : minutesAgo(position * 11 + 2),
		stopReason: position === 2 ? "TIMED_OUT" : null,
	} satisfies ReviewDetail;
});

const waiting = personalRows[1];
const running = personalRows[0];
const queue = {
	...idleReviewQueue,
	finishedLastHour: 4,
	finishedLastDay: 8,
	running: 1,
	waiting: 1,
	oldestWaitingSince: waiting?.createdAt ?? null,
	head: [running, waiting].flatMap((entry, index) =>
		entry === undefined
			? []
			: [
					{
						item: entry.item,
						jobId:
							index === 0
								? "6ef757d4-8cbc-459e-9812-49e0033581a2"
								: "db47bcd8-e4f4-4d60-a823-da635cb58eea",
						reviewId: entry.id,
						heldForBudget: false,
						progress: null,
						since: entry.createdAt,
						status: index === 0 ? "RUNNING" : "QUEUED",
					},
				],
	),
} satisfies ReviewQueue;

const unknown = () => HttpResponse.json({ status: 404 }, { status: 404 });

export function handlers(role: WorkspaceMembership["role"], instanceAdmin = false) {
	const admin = role !== "MEMBER" || instanceAdmin;
	const owner = (request: Request) =>
		role === "MEMBER" &&
		!instanceAdmin &&
		!/\bas\d+=lea\b/u.test(request.headers.get("cookie") ?? "");
	const prefix = `*/workspaces/${WORKSPACE}`;
	return [
		http.get(`${prefix}/my-reviews`, ({ request }) =>
			HttpResponse.json({
				content: owner(request)
					? [
							{
								reviewId,
								itemId: paging.id,
								label: story.work.paging.title ?? "#219",
								status: "COMPLETE",
								createdAt: review.createdAt,
							},
						]
					: [],
			} satisfies Wire<CursorPageDtoMyReview>),
		),
		http.get(`${prefix}/my-reviews/:reviewId`, ({ request, params }) =>
			owner(request) && params.reviewId === reviewId ? HttpResponse.json(own) : unknown(),
		),
		http.get(`${prefix}/practices/results/${resultId}`, ({ request }) =>
			owner(request) ? HttpResponse.json(ownResult) : unknown(),
		),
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
				author: { login: story.people.alex.login, name: story.people.alex.name, avatarUrl: null },
				reviews: {
					content: owner(request) ? [profile] : [],
					page: 0,
					size: 20,
					totalPages: owner(request) ? 1 : 0,
					totalElements: owner(request) ? 1 : 0,
				},
			} satisfies Wire<WorkPage>),
		),
		http.get(`${prefix}/practices/items/${paging.id}/trace`, () =>
			admin
				? HttpResponse.json({
						item: paging,
						reviews: [review],
						events: [],
						practices: [],
					} satisfies Wire<ItemTrace>)
				: unknown(),
		),
		http.get(`${prefix}/practices/reviews/${reviewId}`, () =>
			admin ? HttpResponse.json(staff) : unknown(),
		),
		http.get(`${prefix}/practices/reviews`, ({ request }) => {
			const search = new URL(request.url).searchParams;
			const size = Number(search.get("size") ?? 20);
			const status = search.getAll("status");
			const origin = search.get("origin");
			const content = [scan, staff, ...personalRows].filter(
				(entry) =>
					(status.length === 0 || status.includes(entry.status)) &&
					(origin === null || origin === entry.origin),
			);
			return admin
				? HttpResponse.json({
						content,
						page: 0,
						size,
						totalElements: content.length,
						totalPages: content.length === 0 ? 0 : 1,
					} satisfies OffsetPageDtoReviewSummary)
				: unknown();
		}),
		http.get(`${prefix}/practices/reviews/queue`, () =>
			admin ? HttpResponse.json(queue) : unknown(),
		),
		http.get(`${prefix}/practices/reviews/tab-counts`, () =>
			admin ? HttpResponse.json({ reviews: 10, results: 1, problems: 0, feedback: 0 }) : unknown(),
		),
		http.get(`${prefix}/practices/reviews/lineage`, ({ request }) =>
			admin && new URL(request.url).searchParams.get("reviewId") === scanId
				? HttpResponse.json(scanLineage)
				: unknown(),
		),
		http.get(`${prefix}/practices/reviews/overview`, () =>
			admin ? HttpResponse.json(practiceReviewOverview) : unknown(),
		),
		http.get(`${prefix}/practices/reviews/timing`, () =>
			admin ? HttpResponse.json(practiceReviewTiming) : unknown(),
		),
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
		http.get(`${prefix}/practices/reviews/${scanId}/steps`, () =>
			admin ? HttpResponse.json(scanSteps) : unknown(),
		),
		http.get(`${prefix}/practices/reviews/${scanId}/steps/${scanStep.id}`, () =>
			admin
				? HttpResponse.json({
						step: scanStep,
						error: null,
						loopKey: "README.md",
						output: "The README gives the command to run the test suite.",
					} satisfies ReviewStepDetail)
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
			const entry = personalRows.find(({ id }) => id === params.reviewId);
			return admin && entry !== undefined ? HttpResponse.json(entry) : undefined;
		}),
	];
}
