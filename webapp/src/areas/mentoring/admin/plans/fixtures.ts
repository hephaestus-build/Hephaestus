import type {
	MentoringPlan,
	MentoringPlanDocument,
	MentoringPlanPreview,
	MentoringPlanSummary,
} from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { daysBefore, hoursBefore } from "@/stories/story-clock";

import type { PlanMember } from "./PlanAudienceDialog";

export const FINAL_PROJECT: MentoringPlanDocument = {
	name: "Final project plan",
	goal: "Show a working prototype and explain the choices behind it.",
	startsOn: "2027-01-04",
	endsOn: "2027-02-26",
	timeZone: "Europe/Berlin",
	milestones: [
		{ key: "first-demo", name: "First demo", date: "2027-01-22" },
		{ key: "feedback-from-users", name: "Feedback from three users", daysAfterJoining: 35 },
		{ key: "final-talk", name: "Final talk", date: "2027-02-24" },
	],
	moments: [
		{
			type: "AROUND_MILESTONE",
			key: "before-the-demo",
			milestone: "first-demo",
			days: -3,
			time: "09:00:00",
			help: "Go through the demo once and find what is still missing.",
		},
		{
			type: "AROUND_MILESTONE",
			key: "before-the-talk",
			milestone: "final-talk",
			days: -5,
			time: "10:00:00",
			help: "Practise the talk and shorten it.",
		},
		{
			type: "WEEKLY",
			key: "start-of-the-week",
			day: "MONDAY",
			time: "09:00:00",
			help: "Choose the one thing that matters most this week.",
		},
	],
};

const EMPTY_AFTER_CREATE: MentoringPlanDocument = {
	name: "Final project plan",
	timeZone: "Europe/Berlin",
	milestones: [],
	moments: [],
};

export const DRAFT_PLAN: MentoringPlan = {
	id: "9a1c2a7e-0d4b-4a8e-9b51-1a2b3c4d5e6f",
	revision: 4,
	draft: FINAL_PROJECT,
	problems: [],
	status: "DRAFT",
	unpublishedChanges: true,
	audience: "WORKSPACE",
	people: [],
};

/** A plan right after an admin named it: every other field is still missing. */
export const NEW_PLAN: MentoringPlan = {
	...DRAFT_PLAN,
	revision: 1,
	draft: EMPTY_AFTER_CREATE,
	problems: [
		{ field: "endsOn", message: "Say when the plan ends." },
		{ field: "goal", message: "Say what people work toward." },
		{ field: "milestones", message: "Use 1 to 30 milestones." },
		{ field: "startsOn", message: "Say when the plan starts." },
	],
};

/** A draft with a problem in each kind of row, and one that belongs to no field of the page. */
export const PLAN_WITH_PROBLEMS: MentoringPlan = {
	...DRAFT_PLAN,
	draft: {
		...FINAL_PROJECT,
		milestones: [
			{ key: "first-demo", name: "First demo", date: "2027-04-22" },
			{ key: "final-talk", name: "Final talk", date: "2027-02-24" },
		],
		moments: [
			{ type: "AROUND_MILESTONE", key: "before-the-demo", milestone: "gone", days: -3 },
			{ type: "WEEKLY", key: "start-of-the-week", time: "09:00:00" },
		],
	},
	problems: [
		{
			field: "milestones[0].date",
			message: "The milestone must be between the start and the end of the plan.",
		},
		{
			field: "moments[0].milestone",
			message: "No milestone has this key. Choose one of: final-talk, first-demo.",
		},
		{ field: "moments[1].day", message: "Choose a day of the week." },
		{ field: "moments[1].help", message: "Say what Hephaestus should help with." },
		{ field: "somethingNew", message: "This version of the plan needs one more thing." },
	],
};

export const PUBLISHED_PLAN: MentoringPlan = {
	...DRAFT_PLAN,
	revision: 9,
	status: "PUBLISHED",
	publishedVersion: 2,
	publishedAt: daysBefore(3),
	publishedBy: { accountId: "1", name: "Ada Lovelace" },
	unpublishedChanges: false,
	audience: "NAMED_PEOPLE",
	people: [
		{ accountId: "2", name: "Alan Turing" },
		{ accountId: "3", name: "Grace Hopper" },
	],
};

export const WITHDRAWN_PLAN: MentoringPlan = {
	...PUBLISHED_PLAN,
	revision: 10,
	status: "WITHDRAWN",
	publishedVersion: undefined,
	publishedAt: undefined,
};

export const VERSIONS = [
	{ number: 2, publishedAt: daysBefore(3) },
	{ number: 1, publishedAt: daysBefore(12) },
];

const step = (at: string, moment: string, milestone?: string) => ({
	at: new Date(at),
	moment,
	milestone,
});
const MONDAYS = ["04", "11", "18", "25"].map((day) => `2027-01-${day}T08:00:00Z`);
const BEFORE_DEMO = step("2027-01-19T08:00:00Z", "before-the-demo", "first-demo");
const BEFORE_TALK = step("2027-02-19T09:00:00Z", "before-the-talk", "final-talk");

export const TIMELINES: MentoringPlanPreview["timelines"] = [
	{
		person: "ON_TIME",
		steps: [
			...MONDAYS.slice(0, 3).map((at) => step(at, "start-of-the-week")),
			BEFORE_DEMO,
			...MONDAYS.slice(3).map((at) => step(at, "start-of-the-week")),
			BEFORE_TALK,
		],
	},
	{
		person: "DONE_EARLY",
		steps: [
			...MONDAYS.slice(0, 3).map((at) => step(at, "start-of-the-week")),
			{ ...BEFORE_DEMO, silence: "MILESTONE_DONE" },
			...MONDAYS.slice(3).map((at) => step(at, "start-of-the-week")),
			BEFORE_TALK,
		],
	},
	{
		person: "NEEDS_MORE_TIME",
		steps: [
			...MONDAYS.map((at) => step(at, "start-of-the-week")),
			{ ...BEFORE_DEMO, at: new Date("2027-01-22T08:00:00Z") },
			BEFORE_TALK,
		].sort((one, other) => one.at.getTime() - other.at.getTime()),
	},
	{
		person: "ONLY_WHEN_ASKED",
		steps: [...MONDAYS.map((at) => step(at, "start-of-the-week")), BEFORE_TALK].map((each) => ({
			...each,
			silence: "NO_YES" as const,
		})),
	},
];

export const PLAN_SUMMARIES: MentoringPlanSummary[] = [
	{
		id: DRAFT_PLAN.id,
		name: "Final project plan",
		status: "DRAFT",
		audience: "WORKSPACE",
		updatedAt: hoursBefore(2),
	},
	{
		id: "9a1c2a7e-0d4b-4a8e-9b51-1a2b3c4d5e60",
		name: "First weeks in the team",
		status: "PUBLISHED",
		audience: "NAMED_PEOPLE",
		updatedAt: daysBefore(3),
	},
	{
		id: "9a1c2a7e-0d4b-4a8e-9b51-1a2b3c4d5e61",
		status: "WITHDRAWN",
		audience: "WORKSPACE",
		updatedAt: daysBefore(20),
	},
];

export const NAMESAKES: PlanMember[] = [
	{
		accountId: "51",
		name: "Robin Ward",
		signedIn: true,
		identities: [
			exampleReference({
				provider: "GITLAB",
				kind: "identity",
				id: "51",
				nativeLabel: "robin",
				host: "maps.example.org",
			}),
			exampleReference({ provider: "GITHUB", kind: "identity", id: "23", nativeLabel: "r-ward" }),
		],
	},
	{
		accountId: "52",
		name: "Robin Ward",
		signedIn: true,
		identities: [
			exampleReference({
				provider: "GITLAB",
				kind: "identity",
				id: "51",
				nativeLabel: "robin",
				host: "atlas.example.org",
			}),
		],
	},
];

export const MEMBERS: PlanMember[] = [
	{
		accountId: "1",
		name: "Ada Lovelace",
		identities: [
			exampleReference({ provider: "GITHUB", kind: "identity", id: "1", nativeLabel: "ada" }),
		],
		signedIn: true,
	},
	{
		accountId: "2",
		name: "Alan Turing",
		identities: [
			exampleReference({ provider: "GITHUB", kind: "identity", id: "2", nativeLabel: "alan" }),
		],
		signedIn: true,
	},
	{
		accountId: "3",
		name: "Grace Hopper",
		identities: [
			exampleReference({ provider: "GITHUB", kind: "identity", id: "3", nativeLabel: "grace" }),
		],
		signedIn: true,
	},
	{
		accountId: "4",
		name: "Katherine Johnson",
		identities: [
			exampleReference({ provider: "GITHUB", kind: "identity", id: "4", nativeLabel: "katherine" }),
		],
		signedIn: false,
	},
];
