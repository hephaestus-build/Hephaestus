import type { FeedbackItem } from "@/api/types.gen";
import { daysBefore, hoursBefore, minutesAfter, minutesBefore } from "@/stories/story-clock";

export const bugReport = {
	id: "f1f1f1f1-0000-0000-0000-000000000001",
	kind: "BUG",
	message:
		"The practice page jumps to the top every time I change the filter.\n\nSteps: open a practice group, pick a team, watch the scroll reset.",
	account: { id: 2, displayName: "Grace Hopper", email: "grace@example.org" },
	workspace: { id: 7, slug: "acme", displayName: "Acme" },
	pagePath: "/w/acme/practices/code-review",
	appVersion: "0.71.0",
	createdAt: minutesBefore(40),
	canTriage: true,
	state: "SAVED_FOR_ADMINS",
	route: "ADMINS",
	visibility: "PRIVATE",
	canFile: false,
	savedBeforeDisclosure: false,
	waitingForModel: false,
	heldBySilentMode: false,
	allowPublic: false,
} satisfies FeedbackItem;

export const idea = {
	id: "f1f1f1f1-0000-0000-0000-000000000005",
	kind: "IDEA",
	message: "Let me pin the practices I am working on to the top of my page.",
	account: { id: 5, displayName: "Barbara Liskov", email: "barbara@example.org" },
	workspace: { id: 7, slug: "acme", displayName: "Acme" },
	appVersion: "0.71.0",
	createdAt: hoursBefore(2),
	canTriage: true,
	state: "SAVED_FOR_ADMINS",
	route: "ADMINS",
	visibility: "PRIVATE",
	canFile: false,
	savedBeforeDisclosure: false,
	waitingForModel: false,
	heldBySilentMode: false,
	allowPublic: false,
} satisfies FeedbackItem;

export const praise = {
	id: "f1f1f1f1-0000-0000-0000-000000000002",
	kind: "FEEDBACK",
	message: "Loving the summary on merged pull requests. A weekly digest would be even better.",
	account: { id: 3, displayName: "Linus Torvalds" },
	appVersion: "0.71.0",
	createdAt: hoursBefore(6),
	canTriage: true,
	state: "SAVED_FOR_ADMINS",
	route: "ADMINS",
	visibility: "PRIVATE",
	canFile: false,
	savedBeforeDisclosure: false,
	waitingForModel: false,
	heldBySilentMode: false,
	allowPublic: false,
} satisfies FeedbackItem;

/** Sent by an account that has since been erased. */
export const orphanedFeedback = {
	id: "f1f1f1f1-0000-0000-0000-000000000003",
	kind: "FEEDBACK",
	message: "Can Hephaestus answer in German?",
	workspace: { id: 9, slug: "globex", displayName: "Globex" },
	pagePath: "/w/globex/conversation",
	appVersion: "0.70.2",
	createdAt: daysBefore(2),
	canTriage: true,
	state: "SAVED_FOR_ADMINS",
	route: "ADMINS",
	visibility: "PRIVATE",
	canFile: false,
	savedBeforeDisclosure: false,
	waitingForModel: false,
	heldBySilentMode: false,
	allowPublic: false,
} satisfies FeedbackItem;

export const resolvedBugReport = {
	id: "f1f1f1f1-0000-0000-0000-000000000004",
	kind: "BUG",
	message: "Sign-in with GitLab looped back to the login page.",
	account: { id: 4, displayName: "Margaret Hamilton", email: "margaret@example.org" },
	workspace: { id: 7, slug: "acme", displayName: "Acme" },
	pagePath: "/login",
	appVersion: "0.69.0",
	createdAt: daysBefore(12),
	resolvedAt: daysBefore(10),
	resolvedBy: { id: 1, displayName: "Ada Lovelace", email: "ada@example.org" },
	canTriage: true,
	state: "SAVED_FOR_ADMINS",
	route: "ADMINS",
	visibility: "PRIVATE",
	canFile: false,
	savedBeforeDisclosure: false,
	waitingForModel: false,
	heldBySilentMode: false,
	allowPublic: false,
} satisfies FeedbackItem;

export const draftingFeedback = {
	...idea,
	id: "f1f1f1f1-0000-0000-0000-000000000006",
	state: "DRAFTING",
	route: "PUBLIC",
	visibility: "CAN_BECOME_PUBLIC",
	canTriage: false,
	allowPublic: true,
	filedAfter: minutesAfter(3),
	draftingSince: minutesBefore(2),
	draftDeadline: minutesAfter(10),
} satisfies FeedbackItem;

/** A private report whose draft waits for the model, which is busy with other work. */
export const waitingForModelFeedback = {
	...praise,
	id: "f1f1f1f1-0000-0000-0000-000000000009",
	state: "DRAFTING",
	route: "PRIVATE",
	visibility: "PRIVATE",
	canTriage: false,
	draftingSince: minutesBefore(4),
	draftDeadline: minutesAfter(8),
	waitingForModel: true,
} satisfies FeedbackItem;

/** A public report whose hold ended while silent mode keeps it from GitHub. */
export const silentModeFeedback = {
	...bugReport,
	id: "f1f1f1f1-0000-0000-0000-000000000011",
	state: "HELD",
	route: "PUBLIC",
	visibility: "CAN_BECOME_PUBLIC",
	allowPublic: true,
	canTriage: false,
	filedAfter: minutesBefore(20),
	draftTitle: "The practice page jumps to the top when the filter changes",
	heldBySilentMode: true,
} satisfies FeedbackItem;

/** A public report in its hold: drafted, and the reporter can still keep it private or edit it. */
export const heldFeedback = {
	...bugReport,
	id: "f1f1f1f1-0000-0000-0000-000000000010",
	state: "HELD",
	route: "PUBLIC",
	visibility: "CAN_BECOME_PUBLIC",
	canTriage: false,
	allowPublic: true,
	filedAfter: minutesAfter(4),
	draftTitle: "Practice page scrolls to the top when the filter changes",
	draftDescription:
		"On a practice page, changing the team filter resets the scroll position to the top of the page.",
} satisfies FeedbackItem;

export const filedPublicFeedback = {
	...bugReport,
	id: "f1f1f1f1-0000-0000-0000-000000000007",
	state: "FILED",
	route: "PUBLIC",
	visibility: "PUBLIC",
	canTriage: false,
	allowPublic: true,
	issueUrl: "https://github.com/acme/hephaestus/issues/412",
	issueNumber: 412,
	issueTitle: "Practice page jumps to the top when the filter changes",
	issueText: "## Problem\n\nChanging the team filter scrolls the page back to the top.",
} satisfies FeedbackItem;

export const filedPrivateFeedback = {
	...praise,
	id: "f1f1f1f1-0000-0000-0000-000000000008",
	state: "FILED",
	route: "PRIVATE",
	visibility: "PRIVATE",
	canTriage: false,
	reason: "security",
	issueUrl: "https://github.com/acme/hephaestus-private/issues/18",
	issueNumber: 18,
	issueTitle: "Report about session handling",
	issueText: "## Problem\n\nA session stayed valid after sign-out.",
} satisfies FeedbackItem;

export const closedPublicFeedback = {
	...filedPublicFeedback,
	id: "f1f1f1f1-0000-0000-0000-000000000011",
	createdAt: daysBefore(9),
	issueUrl: "https://github.com/acme/hephaestus/issues/398",
	issueNumber: 398,
	issueClosedAs: "completed",
} satisfies FeedbackItem;

/** Filed private because its reporter opted out; since then the reporter allows a public issue. */
export const privateAllowedFeedback = {
	...idea,
	id: "f1f1f1f1-0000-0000-0000-000000000012",
	state: "FILED",
	route: "PRIVATE",
	visibility: "PRIVATE",
	canTriage: false,
	reason: "opted out",
	allowPublic: true,
	issueUrl: "https://github.com/acme/hephaestus-private/issues/21",
	issueNumber: 21,
} satisfies FeedbackItem;

export const openFeedback: FeedbackItem[] = [bugReport, idea, praise, orphanedFeedback];
export const resolvedFeedback: FeedbackItem[] = [resolvedBugReport];
