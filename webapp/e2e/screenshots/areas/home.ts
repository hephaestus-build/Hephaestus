import { HttpResponse, http } from "msw";

import type {
	HomeActivity,
	HomeFeedbackList,
	HomePlans,
	MentoringPlan,
	OffsetPageDtoProfileReview,
	OffsetPageDtoResultList,
	OwnMentoringPlan,
	PersonalGoal,
	PracticePageFeedback,
	ProfileReview,
	ProfileReviewDetail,
	ResultDetail,
	ResultList,
	ReviewRef,
	WorkspaceMembership,
	WorkspaceProviders,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

import {
	NOW,
	orbitPersonalFeedback,
	orbitPersonalResults,
	orbitPlanAudience,
	story,
} from "#screenshot-story";

const { orbit } = story.workspaces;
const planId = "01aaae34-28c2-7ac0-b404-000000000001";
const feedbackRows = orbitPersonalFeedback.map(
	({ id, headline, practice, isNew, preparedAt, cleanWork, cleanNeeded }) => ({
		workspace: orbit,
		feedback: {
			id,
			headline,
			practice: practice.name,
			practiceSlug: practice.slug,
			isNew,
			open: true,
			preparedAt,
			pattern: { cleanCount: cleanWork.length, cleanNeeded },
		},
	}),
) satisfies Wire<HomeFeedbackList>["page"]["content"];

export const practicePageFeedback = orbitPersonalFeedback.map(
	({
		id,
		headline,
		body,
		nextStep,
		practice,
		preparedAt,
		isNew,
		evidence,
		cleanWork,
		cleanNeeded,
	}) => ({
		id,
		kind: "FEEDBACK",
		headline,
		practiceName: practice.name,
		practiceSlug: practice.slug,
		body,
		nextStep,
		groupName: practice.group.name,
		groupSlug: practice.group.slug,
		whyItMatters: null,
		whatGoodLooksLike: null,
		evidence: evidence.map((source) => ({ ...source, summary: source.item.title ?? null })),
		preparedAt,
		readAt: isNew ? null : preparedAt,
		cleanNeeded,
		cleanWork,
		closedAt: null,
		closedBy: null,
		response: null,
		withdrawn: false,
		unverifiedHistory: false,
		copy: null,
	}),
) satisfies Wire<PracticePageFeedback>[];

const results = orbitPersonalResults.map(
	({ id, review, practice, outcome, recordedAt, problem, summary, markedIncorrectAt }) =>
		({
			id,
			item: review.item,
			reviewId: review.id,
			practiceSlug: practice.slug,
			practiceName: practice.name,
			currentness: "CURRENT",
			origin: review.origin,
			outcome,
			recordedAt,
			markedIncorrectAt: markedIncorrectAt ?? undefined,
			summary,
			problems: problem === null ? [] : [{ ...problem, severity: "MINOR" as const }],
		}) satisfies Wire<ResultList>,
);

const ownReviews = [
	...new Map(orbitPersonalResults.map(({ review }) => [review.id, review])).values(),
].map(
	({ item, id, createdAt, completedAt, status, origin }) =>
		({
			item,
			id,
			createdAt,
			completedAt: completedAt ?? undefined,
			status,
			origin,
			kind: "ITEM",
		}) satisfies Wire<ReviewRef>,
);

function reviewRows(group?: string): Wire<ProfileReview>[] {
	const groupResults =
		group === undefined
			? results
			: results.filter(({ practiceSlug }) =>
					orbitPersonalResults.some(
						({ practice }) => practice.slug === practiceSlug && practice.group.slug === group,
					),
				);
	return ownReviews.flatMap((review) => {
		const observed = groupResults.filter(({ reviewId }) => reviewId === review.id);
		if (observed.length === 0) {
			return [];
		}
		const sameWork = ownReviews.filter(({ item }) => item.id === review.item.id);
		return [
			{
				review,
				results: observed,
				feedback: [],
				totalOnWork: sameWork.length,
				positionOnWork: sameWork.length - sameWork.indexOf(review),
			},
		];
	});
}

function pageOf<T>(content: T[], query: URLSearchParams) {
	const size = Number(query.get("size") ?? 20);
	const page = Number(query.get("page") ?? 0);
	return {
		content: content.slice(page * size, (page + 1) * size),
		page,
		size,
		totalElements: content.length,
		totalPages: Math.ceil(content.length / size),
	};
}

const plan = {
	id: planId,
	plan: {
		name: story.plan.name,
		goal: "Prepare the work for its first release.",
		startsOn: "2026-10-19",
		endsOn: "2026-10-30",
		timeZone: "Europe/Berlin",
		milestones: [
			{ key: "test-plan", name: story.plan.nextStep, date: story.plan.due },
			{ key: "try-release", name: "Try the release in a test workspace", date: "2026-10-27" },
			{ key: "publish", name: "Publish the release notes", date: "2026-10-30" },
		],
		moments: [],
	},
	ownMilestones: [
		{
			milestone: "test-plan",
			status: "OPEN",
			daysLater: 0,
			date: story.plan.due,
			planDate: story.plan.due,
		},
		{
			milestone: "try-release",
			status: "OPEN",
			daysLater: 2,
			date: "2026-10-29",
			planDate: "2026-10-27",
		},
		{
			milestone: "publish",
			status: "OPEN",
			daysLater: 0,
			date: "2026-10-30",
			planDate: "2026-10-30",
		},
	],
	contactName: story.people.theo.name,
	youAreContact: false,
	inAudience: true,
	publishedVersion: 1,
	homeNew: false,
} satisfies Wire<OwnMentoringPlan>;

export const handlers = (role: WorkspaceMembership["role"], instanceAdmin = false) => {
	const teacher = role === "ADMIN" || role === "OWNER";
	const student = !instanceAdmin && !teacher;
	const ownPlan = teacher ? { ...plan, inAudience: false, youAreContact: true } : plan;
	return [
		http.get("*/workspaces/orbit/practices/results", ({ request }) => {
			const query = new URL(request.url).searchParams;
			const practice = query.get("practiceSlug");
			const rows = student
				? results.filter(({ practiceSlug }) => practice === null || practiceSlug === practice)
				: [];
			return HttpResponse.json(pageOf(rows, query) satisfies Wire<OffsetPageDtoResultList>);
		}),
		http.get("*/workspaces/orbit/practices/results/:resultId", ({ params }) => {
			const result = student ? results.find(({ id }) => id === params.resultId) : undefined;
			if (result === undefined) {
				return new HttpResponse(null, { status: 404 });
			}
			return HttpResponse.json({
				...result,
				acceptedAt: null,
				capturedAt: result.recordedAt,
				coverage: null,
				endReason: null,
				endedAt: null,
				evidence: null,
				example: null,
				explanation: result.summary ?? null,
				feedback: [],
				itemVersion: null,
				markedIncorrectAt: result.markedIncorrectAt ?? null,
				markedIncorrectReason: null,
				notRead: null,
				practiceVersionId: null,
				practiceVersionNumber: null,
				problems: result.problems.map((problem, position) => ({
					...problem,
					resultId: result.id,
					position,
					basis: null,
					citations: [],
					explanation: null,
					key: null,
					nextStep: null,
				})),
				severity: result.problems[0]?.severity ?? null,
				summary: result.summary ?? null,
				unverifiableReason: null,
			} satisfies Wire<ResultDetail>);
		}),
		http.get("*/workspaces/orbit/practice-groups/:groupSlug/reviews", ({ params, request }) => {
			const query = new URL(request.url).searchParams;
			const since = query.get("since");
			const rows = student
				? reviewRows(String(params.groupSlug)).filter(
						({ review }) => since === null || (review.completedAt ?? review.createdAt) >= since,
					)
				: [];
			return HttpResponse.json(pageOf(rows, query) satisfies Wire<OffsetPageDtoProfileReview>);
		}),
		http.get("*/workspaces/orbit/practice-profile/reviews/:reviewId", ({ params }) => {
			const row = student
				? reviewRows().find(({ review }) => review.id === params.reviewId)
				: undefined;
			if (row === undefined) {
				return new HttpResponse(null, { status: 404 });
			}
			return HttpResponse.json({
				review: row.review,
				results: row.results,
				feedback: row.feedback,
				practiceOutcomes: {
					met: row.results.filter(({ outcome }) => outcome === "MET").length,
					notMet: row.results.filter(({ outcome }) => outcome === "NOT_MET").length,
					doesNotApply: row.results.filter(({ outcome }) => outcome === "DOES_NOT_APPLY").length,
					couldNotDetermine: row.results.filter(({ outcome }) => outcome === "COULD_NOT_DETERMINE")
						.length,
				},
				trace: { events: [], item: row.review.item, results: row.results, review: row.review },
			} satisfies Wire<ProfileReviewDetail>);
		}),
		http.get("*/workspaces/providers", () =>
			HttpResponse.json({
				creationPolicy: "ADMIN_ONLY",
				available: [],
			} satisfies WorkspaceProviders),
		),
		http.get("*/user/personal-goal", () =>
			HttpResponse.json({
				revision: student ? 1 : 0,
				...(student
					? {
							words: story.goal,
							usedIn: { workspaceName: orbit.name, workspaceSlug: orbit.slug },
						}
					: {}),
			} satisfies PersonalGoal),
		),
		http.get("*/user/home/activity", () =>
			HttpResponse.json({
				hasNew: student && feedbackRows.some(({ feedback }) => feedback.isNew),
				unavailable: [],
			} satisfies HomeActivity),
		),
		http.get("*/user/home/feedback", ({ request }) => {
			const query = new URL(request.url).searchParams;
			const practice = query.get("practice");
			const since = query.get("preparedSince");
			const workId = query.get("work");
			const work = practicePageFeedback.flatMap((card) =>
				card.evidence.map(({ item }) => ({ ...item, id: item.id.replace(/^pr-/u, "") })),
			);
			const matches = student
				? feedbackRows.filter(
						({ feedback }, index) =>
							(practice === null || feedback.practiceSlug === practice) &&
							(since === null || feedback.preparedAt >= since) &&
							(workId === null ||
								practicePageFeedback[index]?.evidence.some(
									({ item }) => item.id === `pr-${workId}`,
								) === true) &&
							query.get("destination") !== "ON_WORK" &&
							(!query.has("response") || query.get("response") === "UNANSWERED") &&
							!query.has("respondedSince"),
					)
				: [];
			return HttpResponse.json({
				page: { content: query.get("view") === "CLOSED" ? [] : matches },
				scopes: student
					? [
							{
								workspace: orbit,
								summary: {
									open: matches.length,
									closed: 0,
									total: matches.length,
									work,
									practices: feedbackRows.map(({ feedback }) => ({
										slug: feedback.practiceSlug,
										name: feedback.practice,
									})),
									selected: feedbackRows.find(
										({ feedback }) => feedback.id === query.get("selected"),
									)?.feedback,
								},
							},
						]
					: [],
				unavailable: [],
			} satisfies Wire<HomeFeedbackList>);
		}),
		http.get("*/user/home/plans", () =>
			HttpResponse.json({
				plans: instanceAdmin
					? []
					: [
							{
								workspace: orbit,
								plan: ownPlan,
								state: "RUNNING",
								nextMilestone: "test-plan",
								nextDueAt: "2026-10-23T22:00:00Z",
							},
						],
				unavailable: [],
			} satisfies Wire<HomePlans>),
		),
		http.get(`*/workspaces/orbit/mentoring-plans/${planId}`, () => HttpResponse.json(ownPlan)),
		http.get(`*/workspaces/orbit/admin/mentoring-plans/${planId}`, () => {
			if (!teacher) {
				return new HttpResponse(null, { status: 403 });
			}
			return HttpResponse.json({
				id: planId,
				audience: "NAMED_PEOPLE",
				people: orbitPlanAudience.map(({ id, name }) => ({ accountId: String(id), name })),
				draft: plan.plan,
				problems: [],
				publishedVersion: 1,
				revision: 1,
				status: "PUBLISHED",
				unpublishedChanges: false,
			} satisfies Wire<MentoringPlan>);
		}),
		http.post(
			"*/workspaces/orbit/practices/feedback/practice-page/seen",
			() => new HttpResponse(null, { status: 204 }),
		),
		http.post(
			"*/workspaces/orbit/practices/feedback/practice-page/:feedbackId/read",
			({ params }) => {
				const match = practicePageFeedback.find(({ id }) => id === params.feedbackId);
				if (match === undefined || !student) {
					return new HttpResponse(null, { status: 404 });
				}
				return HttpResponse.json({ ...match, readAt: match.readAt ?? NOW.toISOString() });
			},
		),
	];
};
