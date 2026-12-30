import type { Detail, Pin, Quote, Ref, Some } from "./review.ts";

export interface Mentor {
	kind: "mentor";
	person: string;
}
// Only these two fields may travel with an account. Reject additional keys on input.
export interface Profile {
	revision: string;
	developmentAreas: readonly string[];
	workPreferences: readonly string[];
}
export type Conversation =
	| { kind: "app"; id: string }
	| { kind: "dm"; id: string; connection: string; channel: string }
	| { kind: "shared"; id: string; connection: string; channel: string; thread: string };
export interface Message {
	conversation: Conversation;
	sender: string;
	nativeId: string;
	revision: string;
	at: string;
	replyTo?: string;
	text: string;
	attachments: readonly Ref[];
}
export type History =
	| {
			op: "search";
			query: string;
			conversations?: readonly string[];
			from?: string;
			to?: string;
			cursor?: string;
	  }
	| { op: "messages"; conversation: string; message: string; before: number; after: number };
export type HistoryPage = {
	scope: readonly string[];
	position: number;
	coverage: "complete" | "partial" | "unavailable";
	omitted: readonly string[];
	cursor?: string;
} & (
	| {
			op: "search";
			matches: readonly Pick<Message, "conversation" | "nativeId" | "revision" | "at">[];
	  }
	| { op: "messages"; messages: readonly Message[] }
);

export interface Cause {
	source: string;
	id: string;
	at: string;
}
export interface Generation {
	task: string;
	generation: number;
}
export type Instruction = Generation & {
	source: string;
	revision: string;
	latestInstruction: { message: string; text: string };
	cause: Cause;
	conversation: string;
};
export type TaskResult = Instruction &
	(
		| { state: "done"; summary: string; evidence: readonly Quote[] }
		| { state: "blocked" | "failed" | "canceled"; reason: string }
	);
export interface Automation {
	id: string;
	version: number;
	instruction: string;
	conversation: string;
	trigger:
		| { at: string; repeat?: { rule: string; zone: string } }
		| { work: string; event: "revision" | "checks" | "reply" };
	stop: { kind: "once" } | { kind: "until"; at: string } | { kind: "untilCanceled" };
	state: "enabled" | "paused" | "expired" | "fulfilled" | "canceled";
}
export type Delivery =
	| { state: "confirmed"; nativeId: string }
	| { state: "pending" | "uncertain" | "refused" | "failed"; reason: string };
export interface WorkSource {
	fact: "read" | "tested" | "tried";
	quote: Quote;
}
export type Action = {
	decision: string;
	copy: string;
	cause: Cause;
	task?: Generation;
	text: string;
	provenance: Ref;
} & (
	| {
			audience: "private";
			destination: Extract<Conversation, { kind: "app" | "dm" }>;
			evidence: readonly Quote[];
	  }
	| {
			audience: "shared";
			destination: Extract<Conversation, { kind: "shared" }>;
			evidence: Some<Quote>;
			discussion: Pin;
			facts: readonly WorkSource[];
	  }
	| {
			audience: "work";
			destination: string;
			pin: Pin;
			evidence: Some<Quote>;
			discussion: Pin;
			facts: readonly WorkSource[];
	  }
);
export type TurnEnd = { state: "reply"; action: Action } | { state: "quiet"; reason: string };
export type Activity = { cause: Cause; conversation: string; run?: string } & (
	| {
			kind: "decision";
			decision: string;
			state: "quiet" | "deferred" | "refused" | "failed";
			reason: string;
	  }
	| { kind: "delivery"; decision: string; copy: string; status: Delivery }
	| { kind: "task"; task: (Instruction & { state: "running" | "waiting" }) | TaskResult }
	| { kind: "automation"; automation: Automation }
);
export type MentorEvent =
	| { kind: "message"; message: Message }
	| { kind: "correct" | "stop"; message: Message; target: Generation | { turn: string } }
	| { kind: "results"; review: string; results: Some<string> }
	| { kind: "revision" | "checks" | "reply"; pin: Pin; thread?: string }
	| { kind: "reaction"; copy: string; actor: string; reaction: string }
	| { kind: "plan"; version: string; occurrence: string }
	| { kind: "automation"; rule: string; version: number; occurrence: string }
	| { kind: "task"; result: TaskResult }
	| { kind: "startTask"; instruction: Instruction }
	| { kind: "delivery"; copy: string; status: Delivery }
	| { kind: "editAutomation"; expectedVersion: number | null; value: Automation }
	| { kind: "note"; id: string; expectedRevision: string | null; text: string | null }
	| {
			kind: "conversation";
			conversation: Conversation;
			op: "open" | "archive" | "reopen" | "erase";
	  }
	| {
			kind: "mark";
			conversation: string;
			message: string;
			op: "read" | "up" | "down" | "clearVote" | "erase";
	  };
export type MentorPage = Detail<
	| HistoryPage
	| readonly Activity[]
	| readonly Conversation[]
	| readonly Automation[]
	| readonly { id: string; revision: string; text: string }[]
>;
