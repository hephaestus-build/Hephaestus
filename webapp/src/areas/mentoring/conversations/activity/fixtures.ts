import type { ConversationSummary, PersonalNote, Tool } from "@/api/types.gen";
import { daysBefore, hoursBefore, minutesBefore } from "@/stories/story-clock";
import type { ActivityEntry } from "./ActivityLog";
import type { MatchedMessage } from "./ConversationList";

const SECOND_CONVERSATION = "7b0c9f6e-3d2a-4a51-9c1e-2f4f8a6b1d03";

export const ACTIVITY_ENTRIES: ActivityEntry[] = [
	{
		position: 7,
		at: minutesBefore(2),
		kind: "failed",
		source: "person",
		conversation: "main",
		reason: "The turn took too long.",
	},
	{ position: 6, at: minutesBefore(3), kind: "said", source: "person", conversation: "main" },
	{
		position: 5,
		at: hoursBefore(2),
		kind: "quiet",
		source: "event",
		conversation: "main",
		reason: "The work changed while Hephaestus waited.",
	},
	{ position: 4, at: hoursBefore(5), kind: "said", source: "event", conversation: "main" },
	{
		position: 3,
		at: daysBefore(1),
		kind: "edited",
		source: "person",
		conversation: SECOND_CONVERSATION,
	},
	{
		position: 2,
		at: daysBefore(1),
		kind: "stopped",
		source: "person",
		conversation: `thread:${SECOND_CONVERSATION}`,
	},
];

/** A note that Hephaestus wrote. */
export const KEPT_NOTE: PersonalNote = {
	id: "note-1",
	revision: 3,
	own: false,
	text: "Wants short answers with one example from their own pull requests.",
};
export const OWN_NOTE: PersonalNote = {
	id: "note-2",
	revision: 1,
	own: true,
	text: "I want to get better at splitting a large change into small pull requests.",
};
export const NOTES = [KEPT_NOTE, OWN_NOTE];

export const CONVERSATIONS: ConversationSummary[] = [
	{ id: "main", archived: false },
	{ id: SECOND_CONVERSATION, archived: false },
	{ id: "0d5c1c77-8a44-4c0b-b6a2-5f1e7c9d2e10", archived: true },
];

export const MATCHES: MatchedMessage[] = [
	{
		at: hoursBefore(3),
		conversation: "main",
		roomId: "main",
		entryId: "a3f1c2d4-5b6e-4f70-8a91-b2c3d4e5f601",
	},
	{
		at: daysBefore(2),
		conversation: SECOND_CONVERSATION,
		roomId: SECOND_CONVERSATION,
		entryId: "b4a2d3e5-6c7f-4081-9ba2-c3d4e5f60712",
	},
	// A message in the chat tool has no place in the app to open.
	{ at: daysBefore(6), conversation: "main", entryId: "c5b3e4f6-7d80-4192-8cb3-d4e5f6071823" },
];

export const TOOLS: Pick<Tool, "key" | "name">[] = [
	{ key: "GITHUB", name: "GitHub" },
	{ key: "SLACK", name: "Slack" },
];
