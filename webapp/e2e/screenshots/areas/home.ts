import { HttpResponse, http } from "msw";

import type {
	HomeActivity,
	HomeFeedbackList,
	HomePlans,
	MentoringPlan,
	OwnMentoringPlan,
	PersonalGoal,
	PracticePageFeedback,
	WorkspaceMembership,
	WorkspaceProviders,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

import { NOW, orbitPersonalFeedback, orbitPlanAudience, story } from "#screenshot-story";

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
) satisfies Wire<HomeFeedbackList>["feedback"];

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
		evidence: evidence.map((source) => ({ ...source, summary: source.item.title })),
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
			} satisfies HomeActivity),
		),
		http.get("*/user/home/feedback", () =>
			HttpResponse.json({
				feedback: student ? feedbackRows : [],
				unavailable: [],
			} satisfies Wire<HomeFeedbackList>),
		),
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
