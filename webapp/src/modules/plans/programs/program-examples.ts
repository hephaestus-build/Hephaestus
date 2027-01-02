import type { Program, ProgramDocument, ProgramPreview, ProgramSummary } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { daysBefore, hoursBefore } from "@/stories/story-clock";

import type { ProgramMember } from "./ProgramAudienceDialog";

export const FINAL_PROJECT: ProgramDocument = {
	name: "Final project",
	purpose: "Show a working prototype and explain the choices behind it.",
	startsOn: "2027-01-04",
	endsOn: "2027-02-26",
	timeZone: "Europe/Berlin",
	steps: [
		{ key: "first-demo", name: "First demo", dueOn: "2027-01-22" },
		{ key: "feedback-from-users", name: "Feedback from three users", dueAfterDays: 35 },
		{ key: "final-talk", name: "Final talk", dueOn: "2027-02-24" },
	],
	moments: [
		{
			type: "AROUND_STEP",
			key: "before-the-demo",
			step: "first-demo",
			days: -3,
			time: "09:00:00",
			help: "Go through the demo once and find what is still missing.",
		},
		{
			type: "AROUND_STEP",
			key: "before-the-talk",
			step: "final-talk",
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

const EMPTY_AFTER_CREATE: ProgramDocument = {
	name: "Final project",
	timeZone: "Europe/Berlin",
	steps: [],
	moments: [],
};

export const DRAFT_PROGRAM: Program = {
	id: "9a1c2a7e-0d4b-4a8e-9b51-1a2b3c4d5e6f",
	revision: 4,
	draft: FINAL_PROJECT,
	problems: [],
	status: "DRAFT",
	unpublishedChanges: true,
	audience: "WORKSPACE",
	people: [],
};

/** A program right after an admin named it: every other field is still missing. */
export const NEW_PROGRAM: Program = {
	...DRAFT_PROGRAM,
	revision: 1,
	draft: EMPTY_AFTER_CREATE,
	problems: [
		{ field: "endsOn", message: "Say when the program ends." },
		{ field: "purpose", message: "Say what people work toward." },
		{ field: "steps", message: "Use 1 to 30 steps." },
		{ field: "startsOn", message: "Say when the program starts." },
	],
};

/** A draft with a problem in each kind of row, and one that belongs to no field of the page. */
export const PROGRAM_WITH_PROBLEMS: Program = {
	...DRAFT_PROGRAM,
	draft: {
		...FINAL_PROJECT,
		steps: [
			{ key: "first-demo", name: "First demo", dueOn: "2027-04-22" },
			{ key: "final-talk", name: "Final talk", dueOn: "2027-02-24" },
		],
		moments: [
			{ type: "AROUND_STEP", key: "before-the-demo", step: "gone", days: -3 },
			{ type: "WEEKLY", key: "start-of-the-week", time: "09:00:00" },
		],
	},
	problems: [
		{
			field: "steps[0].dueOn",
			message: "The step must be between the start and the end of the program.",
		},
		{
			field: "moments[0].step",
			message: "No step has this key. Choose one of: final-talk, first-demo.",
		},
		{ field: "moments[1].day", message: "Choose a day of the week." },
		{ field: "moments[1].help", message: "Say what Hephaestus should help with." },
		{ field: "somethingNew", message: "This version of the program needs one more thing." },
	],
};

export const PUBLISHED_PROGRAM: Program = {
	...DRAFT_PROGRAM,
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

export const WITHDRAWN_PROGRAM: Program = {
	...PUBLISHED_PROGRAM,
	revision: 10,
	status: "WITHDRAWN",
	publishedVersion: undefined,
	publishedAt: undefined,
};

export const VERSIONS = [
	{ number: 2, publishedAt: daysBefore(3), author: { accountId: "1", name: "Ada Lovelace" } },
	{ number: 1, publishedAt: daysBefore(12) },
];

const comesUp = (at: string, moment: string, step?: string) => ({
	at: new Date(at),
	moment,
	step,
});
const MONDAYS = ["04", "11", "18", "25"].map((day) => `2027-01-${day}T08:00:00Z`);
const BEFORE_DEMO = comesUp("2027-01-19T08:00:00Z", "before-the-demo", "first-demo");
const BEFORE_TALK = comesUp("2027-02-19T09:00:00Z", "before-the-talk", "final-talk");

export const TIMELINES: ProgramPreview["timelines"] = [
	{
		person: "ON_TIME",
		moments: [
			...MONDAYS.slice(0, 3).map((at) => comesUp(at, "start-of-the-week")),
			BEFORE_DEMO,
			...MONDAYS.slice(3).map((at) => comesUp(at, "start-of-the-week")),
			BEFORE_TALK,
		],
	},
	{
		person: "DONE_EARLY",
		moments: [
			...MONDAYS.slice(0, 3).map((at) => comesUp(at, "start-of-the-week")),
			{ ...BEFORE_DEMO, silence: "STEP_DONE" },
			...MONDAYS.slice(3).map((at) => comesUp(at, "start-of-the-week")),
			BEFORE_TALK,
		],
	},
	{
		person: "NEEDS_MORE_TIME",
		moments: [
			...MONDAYS.map((at) => comesUp(at, "start-of-the-week")),
			{ ...BEFORE_DEMO, at: new Date("2027-01-22T08:00:00Z") },
			BEFORE_TALK,
		].sort((one, other) => one.at.getTime() - other.at.getTime()),
	},
	{
		person: "ONLY_WHEN_ASKED",
		moments: [...MONDAYS.map((at) => comesUp(at, "start-of-the-week")), BEFORE_TALK].map(
			(each) => ({
				...each,
				silence: "NO_YES" as const,
			}),
		),
	},
];

export const PROGRAM_SUMMARIES: ProgramSummary[] = [
	{
		id: DRAFT_PROGRAM.id,
		name: "Final project",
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

export const NAMESAKES: ProgramMember[] = [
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

export const MEMBERS: ProgramMember[] = [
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
