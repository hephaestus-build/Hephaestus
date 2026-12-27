import { hoursBefore, minutesBefore } from "@/stories/story-clock";

import type {
	TeamChoicePoint,
	TeamEntryData,
	TeamCitation,
	TeamMemberMessageData,
	TeamMemberRef,
	TeamMentorMessageData,
	TeamRevisit,
} from "./team-place-entries";
import type { TeamThreadData } from "./team-threads";

/** Synthetic people and work only. */
export const YOU: TeamMemberRef = {
	accountId: 1,
	displayName: "Ada Lovelace",
	you: true,
	former: false,
};
export const TEAMMATE: TeamMemberRef = {
	accountId: 2,
	displayName: "Alan Turing",
	you: false,
	former: false,
};
/** A member who left the team. They keep their name. */
export const FORMER_MEMBER: TeamMemberRef = {
	accountId: 3,
	displayName: "Grace Hopper",
	you: false,
	former: true,
};

const VERSION_1 = "3b0f6a52-1c1e-4d7a-9a51-0a5c2f1d0001";
const SNAPSHOT = "3b0f6a52-1c1e-4d7a-9a51-0a5c2f1d0101";

export const CITATIONS: readonly TeamCitation[] = [
	{
		observationId: "6c1d2e3f-0000-4000-8000-000000000041",
		anchor: {
			versionId: VERSION_1,
			versionSequence: 1,
			snapshotId: SNAPSHOT,
			elementId: "12:40",
			label: "Students × Define",
		},
		available: true,
	},
	{
		observationId: "6c1d2e3f-0000-4000-8000-000000000041",
		anchor: {
			versionId: VERSION_1,
			versionSequence: 1,
			snapshotId: SNAPSHOT,
			elementId: "12:44",
			label: "Students × Ideate",
		},
		available: true,
	},
];

/** As the server sends a citation whose source is gone: not available, with no anchor. */
export const UNAVAILABLE_CITATION: TeamCitation = {
	observationId: "6c1d2e3f-0000-4000-8000-000000000042",
	available: false,
};

export const QUESTION = {
	id: "a1000000-0000-4000-8000-000000000001",
	author: TEAMMATE,
	text: "Which user need should we take into the next version first?",
	createdAt: hoursBefore(2),
	deleted: false,
} satisfies TeamMemberMessageData;

/** A deleted message, as the server sends it: no author and no words. */
export const DELETED_QUESTION: TeamMemberMessageData = {
	id: "a1000000-0000-4000-8000-000000000003",
	createdAt: hoursBefore(1),
	deleted: true,
};

export const ANSWER: TeamMentorMessageData = {
	id: "a1000000-0000-4000-8000-000000000002",
	seq: 3,
	kind: "ANSWER",
	status: "COMPOSED",
	body: [
		"The review found two needs from your interviews that no idea answers yet.",
		"",
		"One option: start with the need in **Students × Define**, because three of your interview notes name it.",
	].join("\n"),
	citations: CITATIONS,
	revisits: [],
	answerUse: { observations: 2, decisions: 1, messages: 3 },
	createdAt: minutesBefore(110),
};

/** A redacted answer, as the server sends it: no words, citations, choice, revisits or list of what it used. */
export const STALE_ANSWER: TeamMentorMessageData = {
	...ANSWER,
	status: "STALE",
	body: undefined,
	citations: [],
	revisits: [],
	answerUse: { observations: 0, decisions: 0, messages: 0 },
};

/** The review's discussion, oldest first: Hephaestus's feedback, then a question, its answer, and what followed. */
export const DISCUSSION: readonly TeamEntryData[] = [
	{
		kind: "MENTOR",
		message: {
			...ANSWER,
			id: "a1000000-0000-4000-8000-000000000010",
			seq: 1,
			kind: "REVIEW_FEEDBACK",
			createdAt: minutesBefore(130),
		},
	},
	{ kind: "MEMBER", message: QUESTION },
	{ kind: "MENTOR", message: ANSWER },
	{
		kind: "MEMBER",
		message: {
			...QUESTION,
			id: "a1000000-0000-4000-8000-000000000011",
			author: FORMER_MEMBER,
			text: "I wrote the interview notes. They name the caregiver twice.",
			createdAt: minutesBefore(100),
		},
	},
	{ kind: "MEMBER", message: DELETED_QUESTION },
	{
		kind: "MENTOR",
		message: {
			...STALE_ANSWER,
			id: "a1000000-0000-4000-8000-000000000012",
			seq: 6,
			createdAt: minutesBefore(40),
		},
	},
];

export const CHOICE_POINT: TeamChoicePoint = {
	problemId: "p1000000-0000-4000-8000-000000000001",
	options: [
		{ id: "o1", text: "Verify the current step-free route to the return point." },
		{ id: "o2", text: "Compare another return point that has a documented route." },
	],
	citations: CITATIONS.slice(0, 1),
};

/** Hephaestus's feedback on a review, with a choice for the team on the problem that the review stories list. */
export const CHOICE_MESSAGE: TeamMentorMessageData = {
	...ANSWER,
	id: "a1000000-0000-4000-8000-000000000013",
	seq: 2,
	kind: "REVIEW_FEEDBACK",
	createdAt: minutesBefore(125),
	choicePoint: CHOICE_POINT,
};

export const REVISIT: TeamRevisit = {
	decisionId: "p1000000-0000-4000-8000-000000000001",
	decisionRecordId: "d1000000-0000-4000-8000-000000000002",
	conclusion: "CHANGE_SHOWN",
	statement: "The route is now documented. The step-free entrance is still unverified.",
	citations: CITATIONS.slice(1),
};

export const REVIEW_THREAD: TeamThreadData = {
	reviewId: "r1000000-0000-4000-8000-000000000001",
	versionNumber: 1,
	contentState: "SHOWN",
	itemTitle: "Journey map",
	sealedAt: minutesBefore(110),
};

export const LATER_REVIEW_THREAD: TeamThreadData = {
	reviewId: "r1000000-0000-4000-8000-000000000002",
	versionNumber: 2,
	contentState: "SHOWN",
	itemTitle: "Journey map",
	sealedAt: minutesBefore(20),
};

/** An unavailable version: its title is version content, so only its number is left. */
export const UNAVAILABLE_REVIEW_THREAD: TeamThreadData = {
	reviewId: REVIEW_THREAD.reviewId,
	versionNumber: 1,
	contentState: "UNAVAILABLE",
	sealedAt: minutesBefore(110),
};
