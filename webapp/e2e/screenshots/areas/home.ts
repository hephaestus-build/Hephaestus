import { HttpResponse, http } from "msw";

import type {
	HomeActivity,
	HomeFeedbackList,
	HomePlans,
	MentoringPlan,
	OwnMentoringPlan,
	PersonalGoal,
	PracticePageFeedback,
	PracticeGroupStanding,
	WorkspaceMembership,
	WorkspaceProviders,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

import { minutesAgo, story } from "#screenshot-story";

const { orbit } = story.workspaces;
const planId = "01aaae34-28c2-7ac0-b404-000000000001";
const feedbackId = "01aaae34-28c2-7ac0-b404-000000000002";
const secondId = "01aaae34-28c2-7ac0-b404-000000000003";
const reviewId = "01aaae34-28c2-7ac0-b404-000000000004";
const resultId = "01aaae34-28c2-7ac0-b404-000000000005";
const preparedAt = minutesAgo(60).toISOString();
const packagingGroup = { slug: "packaging-work", name: "Packaging work for review" };

const feedback = [
	{
		id: feedbackId,
		headline: story.feedback.verify.headline,
		practice: story.feedback.verify.practice.name,
		practiceSlug: story.feedback.verify.practice.slug,
		isNew: true,
		open: true,
		preparedAt,
	},
	{
		id: secondId,
		headline: story.feedback.tests.headline,
		practice: story.feedback.tests.practice.name,
		practiceSlug: story.feedback.tests.practice.slug,
		isNew: false,
		open: true,
		preparedAt,
	},
] satisfies Wire<HomeFeedbackList>["feedback"][number]["feedback"][];

const plan = {
	id: planId,
	plan: {
		name: story.plan.name,
		goal: "Prepare the work for its first release.",
		startsOn: "2026-10-19",
		endsOn: "2026-10-30",
		timeZone: "Europe/Berlin",
		milestones: [{ key: "test-plan", name: story.plan.nextStep, date: story.plan.due }],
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
		http.get("*/api/workspaces/providers", () =>
			HttpResponse.json({
				creationPolicy: "ADMIN_ONLY",
				available: [],
			} satisfies WorkspaceProviders),
		),
		http.get("*/api/user/personal-goal", () =>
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
		http.get("*/api/user/home/activity", () =>
			HttpResponse.json({ hasNew: student } satisfies HomeActivity),
		),
		http.get("*/api/user/home/feedback", () =>
			HttpResponse.json({
				feedback: student ? feedback.map((row) => ({ workspace: orbit, feedback: row })) : [],
				unavailable: [],
			} satisfies Wire<HomeFeedbackList>),
		),
		http.get("*/api/user/home/plans", () =>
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
		http.get(`*/api/workspaces/orbit/mentoring-plans/${planId}`, () => HttpResponse.json(ownPlan)),
		http.get(`*/api/workspaces/orbit/admin/mentoring-plans/${planId}`, () => {
			if (!teacher) {
				return new HttpResponse(null, { status: 403 });
			}
			const { alex, mina, jonas, priya, sam, lea } = story.people;
			return HttpResponse.json({
				id: planId,
				audience: "NAMED_PEOPLE",
				people: [alex, mina, jonas, priya, sam, lea, { id: 15, name: "Riley Chen" }].map(
					({ id, name }) => ({ accountId: String(id), name }),
				),
				draft: plan.plan,
				problems: [],
				publishedVersion: 1,
				revision: 1,
				status: "PUBLISHED",
				unpublishedChanges: false,
			} satisfies Wire<MentoringPlan>);
		}),
		http.get("*/api/workspaces/orbit/practice-groups/standings", () =>
			HttpResponse.json([
				{
					groupSlug: packagingGroup.slug,
					groupName: packagingGroup.name,
					groupColor: "indigo",
					groupDescription: null,
					groupIcon: null,
					basis: null,
					direction: null,
					feedbackSince: null,
					feedbackSpanDays: null,
					guidance: null,
					guidanceSource: null,
					results: [],
					sources: [],
					standing: "NOT_OBSERVED",
					trendSupport: null,
				},
			] satisfies Wire<PracticeGroupStanding>[]),
		),
		http.post(
			"*/api/workspaces/orbit/practices/feedback/practice-page/seen",
			() => new HttpResponse(null, { status: 204 }),
		),
		http.post(
			"*/api/workspaces/orbit/practices/feedback/practice-page/:feedbackId/read",
			({ params }) => {
				const match = feedback.find(({ id }) => id === params.feedbackId);
				if (match === undefined || !student) {
					return new HttpResponse(null, { status: 404 });
				}
				const verifies = match.id === feedbackId;
				const works = verifies
					? [story.work.paging, story.work.metrics]
					: [story.work.retries, story.work.cache];
				return HttpResponse.json({
					id: match.id,
					kind: "FEEDBACK",
					headline: match.headline,
					practiceName: match.practice,
					practiceSlug: match.practiceSlug,
					body: verifies
						? "The dashboard change gives reviewers no steps to check the second page."
						: "The ingest retry and the cache expiry each add behavior that has no test.",
					nextStep: verifies
						? "Describe how to open the second page and what its result should contain."
						: "Add a test for the last retry and a test for an expired cache entry.",
					groupName: packagingGroup.name,
					groupSlug: packagingGroup.slug,
					whyItMatters: null,
					whatGoodLooksLike: null,
					evidence: works.map((item) => ({
						item: { ...item, id: item.label.slice(1) },
						recordedAt: preparedAt,
						resultId,
						reviewId,
						summary: item.title ?? null,
					})),
					preparedAt,
					readAt: preparedAt,
					cleanNeeded: 3,
					cleanWork: [],
					closedAt: null,
					closedBy: null,
					response: null,
					withdrawn: false,
					unverifiedHistory: false,
					copy: null,
				} satisfies Wire<PracticePageFeedback>);
			},
		),
	];
};
