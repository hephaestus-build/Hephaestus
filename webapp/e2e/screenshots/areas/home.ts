import { HttpResponse, http } from "msw";

import type {
	HomeActivity,
	HomeFeedbackList,
	HomePlans,
	OwnMentoringPlan,
	PracticePageFeedback,
	WorkspaceMembership,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

const orbit = { slug: "orbit", name: "Orbit Labs" };
const planId = "01aaae34-28c2-7ac0-b404-000000000001";
const feedbackId = "01aaae34-28c2-7ac0-b404-000000000002";
const secondId = "01aaae34-28c2-7ac0-b404-000000000003";
const reviewId = "01aaae34-28c2-7ac0-b404-000000000004";
const resultId = "01aaae34-28c2-7ac0-b404-000000000005";
const preparedAt = "2026-10-20T08:30:00Z";

const feedback = [
	{
		id: feedbackId,
		headline: "Reviewers cannot see how to check your change",
		practice: "State how to verify the change",
		practiceSlug: "state-how-to-verify-the-change",
		isNew: true,
		open: true,
		preparedAt,
	},
	{
		id: secondId,
		headline: "New behavior arrives without a test",
		practice: "Include tests with the change",
		practiceSlug: "include-tests-with-the-change",
		isNew: false,
		open: true,
		preparedAt,
	},
] satisfies Wire<HomeFeedbackList>["feedback"][number]["feedback"][];

const plan = {
	id: planId,
	plan: {
		name: "First release",
		goal: "Prepare the work for its first release.",
		startsOn: "2026-10-19",
		endsOn: "2026-10-30",
		timeZone: "Europe/Berlin",
		milestones: [{ key: "test-plan", name: "Write the first test plan", date: "2026-10-23" }],
		moments: [],
	},
	ownMilestones: [
		{
			milestone: "test-plan",
			status: "OPEN",
			daysLater: 0,
			date: "2026-10-23",
			planDate: "2026-10-23",
		},
	],
	contactName: "Theo Marsh",
	youAreContact: false,
	inAudience: true,
	publishedVersion: 1,
	homeNew: false,
} satisfies Wire<OwnMentoringPlan>;

const paging = {
	id: "219",
	label: "#219",
	kind: "scm.pull_request",
	provider: "GITHUB",
	title: "Page the dashboard query",
	url: "https://github.com/orbit-labs/dashboard/pull/219",
} as const;

export const handlers = (_role: WorkspaceMembership["role"], instanceAdmin = false) => [
	http.get("*/api/user/home/activity", () =>
		HttpResponse.json({ hasNew: !instanceAdmin } satisfies HomeActivity),
	),
	http.get("*/api/user/home/feedback", () =>
		HttpResponse.json({
			feedback: instanceAdmin ? [] : feedback.map((row) => ({ workspace: orbit, feedback: row })),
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
							plan,
							state: "RUNNING",
							nextMilestone: "test-plan",
							nextDueAt: "2026-10-23T22:00:00Z",
						},
					],
			unavailable: [],
		} satisfies Wire<HomePlans>),
	),
	http.get(`*/api/workspaces/orbit/mentoring-plans/${planId}`, () => HttpResponse.json(plan)),
	http.post(
		"*/api/workspaces/orbit/practices/feedback/practice-page/seen",
		() => new HttpResponse(null, { status: 204 }),
	),
	http.post(
		"*/api/workspaces/orbit/practices/feedback/practice-page/:feedbackId/read",
		({ params }) => {
			const match = feedback.find(({ id }) => id === params.feedbackId);
			if (match === undefined || instanceAdmin) {
				return new HttpResponse(null, { status: 404 });
			}
			return HttpResponse.json({
				id: match.id,
				kind: "FEEDBACK",
				headline: match.headline,
				practiceName: match.practice,
				practiceSlug: match.practiceSlug,
				body: "The dashboard change gives reviewers no steps to check the second page.",
				nextStep: "Describe how to open the second page and what its result should contain.",
				groupName: null,
				groupSlug: null,
				whyItMatters: null,
				whatGoodLooksLike: null,
				evidence: [
					{
						item: paging,
						recordedAt: preparedAt,
						resultId,
						reviewId,
						summary: "The change adds another page to the dashboard.",
					},
				],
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
