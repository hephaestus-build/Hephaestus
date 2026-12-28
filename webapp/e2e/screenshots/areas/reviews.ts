import { HttpResponse, http } from "msw";

import { WORKSPACE, minutesAgo, story } from "#screenshot-story";
import type {
	CursorPageDtoMyReview,
	FollowedItemTrace,
	ItemRef,
	ItemTrace,
	OffsetPageDtoReviewSummary,
	ProfileReview,
	ResultDetail,
	ResultList,
	ReviewDetail,
	ReviewRef,
	ReviewStep,
	ReviewStepDetail,
	ReviewSteps,
	WorkPage,
	WorkspaceMembership,
} from "@/api/types.gen";
import {
	feedbackCounts,
	idleReviewQueue,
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
			id: "4b5c3a97-20ef-43f5-b2fd-b57b2fe37e89",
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
		http.get(`${prefix}/practices/items/${paging.id}`, ({ request }) =>
			HttpResponse.json({
				item: paging,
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
			const size = Number(new URL(request.url).searchParams.get("size") ?? 20);
			return admin
				? HttpResponse.json({
						content: [scan, staff],
						page: 0,
						size,
						totalElements: 2,
						totalPages: 1,
					} satisfies OffsetPageDtoReviewSummary)
				: unknown();
		}),
		http.get(`${prefix}/practices/reviews/queue`, () =>
			admin
				? HttpResponse.json({ ...idleReviewQueue, finishedLastHour: 1, finishedLastDay: 2 })
				: unknown(),
		),
		http.get(`${prefix}/practices/reviews/${scanId}`, () =>
			admin ? HttpResponse.json(scan) : unknown(),
		),
		http.get(`${prefix}/practices/reviews/${scanId}/trace`, () =>
			admin ? HttpResponse.json(reviewTraceOf(scan)) : unknown(),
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
					})
				: unknown(),
		),
		http.get(`${prefix}/practices/reviews/${scanId}/report/:list`, () =>
			admin ? HttpResponse.json({ content: [] }) : unknown(),
		),
	];
}
