import type { ConversationEntry, ConversationTurn } from "@/api/types.gen";
import type { ReadyTimeline } from "@/areas/mentoring/conversation/ConversationTimeline";
import { daysBefore, earlierToday, minutesBefore } from "@/stories/story-clock";

import type { MessageAuthor } from "./ConversationMessage";

export const DEVELOPER: MessageAuthor = { name: "Ada Lovelace" };

export const WORKSPACE_SLUG = "aet";
export const WORKSPACE_NAME = "AET";

const CONVERSATION_ID = "0a7c4f3e-6b1d-4e25-9c8a-1f2e3d4c5b6a";

let seq = 0;

export function entry(
	overrides: Partial<ConversationEntry> & Pick<ConversationEntry, "id" | "kind" | "text">,
): ConversationEntry {
	seq += 1;
	return {
		conversationId: CONVERSATION_ID,
		position: seq,
		seq,
		surface: "APP",
		createdAt: minutesBefore(30),
		deleted: false,
		links: [],
		...overrides,
	};
}

export const QUESTION = entry({
	id: "e1000000-0000-4000-8000-000000000001",
	kind: "USER",
	text: "Why did I get feedback on how I describe my pull requests?",
	turnId: "t1000000-0000-4000-8000-000000000001",
	createdAt: daysBefore(1),
});

export const ANSWER = entry({
	id: "e1000000-0000-4000-8000-000000000002",
	kind: "ANSWER",
	text: [
		"Your team asks for pull request descriptions that **explain significant decisions**. A reviewer can read *what* changed from the diff, but not *why* this approach won.",
		"",
		"In your last three pull requests, the descriptions list the changes but leave the reasons out.",
	].join("\n"),
	turnId: QUESTION.turnId,
	createdAt: new Date(daysBefore(1).getTime() + 20_000),
	vote: "HELPFUL",
});

export const SLACK_QUESTION = entry({
	id: "e1000000-0000-4000-8000-000000000003",
	kind: "USER",
	surface: "SLACK",
	text: "Can you show me what a better description looks like?",
	turnId: "t1000000-0000-4000-8000-000000000003",
	createdAt: minutesBefore(70),
	thread: {
		conversationId: "0a7c4f3e-6b1d-4e25-9c8a-000000000002",
		parentEntryId: "e1000000-0000-4000-8000-000000000003",
		replyCount: 3,
		// An age whose phrase, "about 1 hour ago", holds while a story run lasts.
		lastReplyAt: minutesBefore(50),
		position: 1,
		latestSeq: 3,
	},
});

export const SLACK_ANSWER = entry({
	id: "e1000000-0000-4000-8000-000000000004",
	kind: "ANSWER",
	surface: "SLACK",
	text: [
		"Here is one way to shape it:",
		"",
		"## Why",
		"",
		"Loading the catalog on every request made the practices page slow for large workspaces.",
		"",
		"## Decision",
		"",
		"- Cache the catalog for **five minutes**.",
		"- Invalidating on write was simpler to reason about, but three services write to it.",
		"",
		"```ts",
		"const catalog = await cache.get(workspaceId, loadCatalog, { ttl: minutes(5) });",
		"```",
	].join("\n"),
	turnId: SLACK_QUESTION.turnId,
	createdAt: minutesBefore(69),
});

export const FOLLOW_UP = entry({
	id: "e1000000-0000-4000-8000-000000000005",
	kind: "USER",
	text: "And my latest one?",
	turnId: "t1000000-0000-4000-8000-000000000005",
	requestId: "r1000000-0000-4000-8000-000000000005",
	createdAt: earlierToday(5),
});

export const EARLIER_RESULT_ID = "5d7f9b1c-3e5a-4c7e-8f1b-2d4f6a8c0e3b";

export const ANSWER_WITH_FEEDBACK = entry({
	id: "e1000000-0000-4000-8000-000000000006",
	kind: "ANSWER",
	text: "I looked at your latest pull request, **Cache the practice catalog**. What made you pick the time-based cache?",
	turnId: FOLLOW_UP.turnId,
	createdAt: earlierToday(4),
	// As the server sends them: a problem's practice and work through its result, feedback's work and
	// its practice when it is about one, and a result that names no work to link to.
	links: [
		{
			id: "3f0c2b4e-8a1d-4c6e-9b7f-2d5e8a1c4b6f",
			kind: "PROBLEM",
			available: true,
			itemUnavailable: false,
			text: "Your description names **the decision**, a five-minute cache, but not why it beat invalidating on write.",
			practiceSlug: "explain-decisions",
			itemId: 421,
		},
		{
			id: "8b2e4d6f-1a3c-4e5b-9d7f-0c2e4a6b8d1f",
			kind: "FEEDBACK",
			available: true,
			itemUnavailable: false,
			text: "Before you merge, add one line on why the cache beats invalidating on write.",
			itemId: 433,
		},
		{
			id: EARLIER_RESULT_ID,
			kind: "RESULT",
			available: true,
			itemUnavailable: false,
			text: "Your earlier pull request explained its decision well.",
		},
	],
});

/** The server's refusal of a message while Hephaestus has too many waiting. */
export const FOLLOW_UPS_FULL =
	"Hephaestus is still answering. Wait for an answer before you send more messages.";

/** A follow-up whose turn failed: the question carries why. */
export const FAILED_FOLLOW_UP: ConversationEntry = {
	...FOLLOW_UP,
	turnStatus: "FAILED",
	turnError: "Hephaestus took too long to answer.",
};

export const CONVERSATION: ConversationEntry[] = [
	QUESTION,
	ANSWER,
	SLACK_QUESTION,
	SLACK_ANSWER,
	FOLLOW_UP,
	ANSWER_WITH_FEEDBACK,
];

export function turn(
	overrides: Partial<ConversationTurn> & Pick<ConversationTurn, "id" | "status">,
): ConversationTurn {
	return {
		conversationId: CONVERSATION_ID,
		requestId: `request-${overrides.id}`,
		surface: "APP",
		createdAt: minutesBefore(1),
		attempt: overrides.status === "QUEUED" ? 0 : 1,
		maxAttempts: 2,
		position: 1,
		scopeEpoch: 0,
		...overrides,
	};
}

export function ready(overrides: Partial<ReadyTimeline> = {}): ReadyTimeline {
	return {
		status: "ready",
		entries: CONVERSATION,
		pending: [],
		turns: [],
		earlier: { status: "none" },
		...overrides,
	};
}
