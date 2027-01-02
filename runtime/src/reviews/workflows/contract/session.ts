import type { Address, Id, Readers, Ref, Source } from "#src/mentoring/sessions/together/forms.ts";

import type { Cause, Detail, Ref as Stored } from "./review.ts";

// The owner of a session on the wire. `personal:<workspace>/<person>` · `shared:<item>` · `shared:<workspace>/<place>`,
// a place where people talk about more than one item, such as a channel.
export interface Owner {
	kind: "session";
	address: Address;
}

// A person or a tool account. The session's own words carry `hephaestus`.
export type Sender = string;
// The time of the first and of the last text of other work that a transcript had taken up. Nothing says which
// of its texts a sentence rests on. So the end of a source ends everything written after a look in its time.
// `items` names all the work that these looks showed: the id of an item, or `code:<repository>` for its code and history. Without it, nobody can say what they showed. The end of
// an item then ends this too.
export interface Copied {
	from: string;
	to: string;
	items?: readonly Id[];
}
export interface Note {
	id: Id;
	revision: number;
	text: string;
	sources: readonly Source[];
	// Persons or tool accounts.
	about: readonly Id[];
	readers: Readers;
	// `session`, or the id of the person whose own note or correction it is.
	by: string;
	copied?: Copied;
	ended?: "corrected" | "erased" | "source gone" | "replaced";
}
export interface Conversation {
	id: Id;
	readers: Readers;
	// Empty: whoever Java lets in. Otherwise only these people write here.
	members: readonly Id[];
	task?: Id;
	state: "open" | "closed";
}
// Where a person wrote: in the app, or in a direct message of a tool.
export type Surface = { kind: "app" } | { kind: "tool"; place: string; conversation: string };
// What a question is about, as the page names it. It holds addresses and not the text of the part. An address
// can hold a few words: the path of a file, or the heading of a passage.
export interface Subject {
	item: Id;
	// `file:<path>:NEW:<line>`, `comment:<id>`, `message:<id>`, `passage:<heading>`, `section:<id>`, `sticky:<id>`
	// or `check:<id>`.
	part?: Ref;
	// The version that the person saw, in the words of the page. Only Java compares it.
	revision?: string;
}
// Java looks when a turn starts. `changed`: the item has another version now, and the one that the person saw
// cannot be read. `unavailable` is one answer for work that is gone, closed to the person or was never there.
export type SubjectNow = { state: "open" | "changed"; words?: string } | { state: "unavailable" };
export interface Said {
	conversation: Id;
	surface: Surface;
	sender: Sender;
	nativeId: string;
	revision: string;
	at: string;
	replyTo?: string;
	// Only from the app.
	about?: Subject;
	// The message had a file, and Hephaestus reads none.
	unreadFile?: true;
	text: string;
	attachments: readonly Stored[];
}
// A message of a tool that a session was told, without its words.
export interface Told {
	item: Id;
	id: Id;
	// The digest of what was shown.
	words: string;
	// At most so many characters were shown. Without it, the whole message was.
	size?: number;
	// Who wrote it, if the tool gives no name. Only for the number of that person.
	who?: Id;
}
// A line without `by` and `who` is Hephaestus's own.
export interface Line {
	by?: string;
	// A person whose name the tool does not give. The session gives them a number. An erasure names the same id.
	who?: Id;
	at: string;
	text: string;
}
// What one conversation of a place has not heard.
export type PlaceNews =
	| {
			state: "read";
			// What the conversation has heard after this.
			read: string;
			// Older messages were left out.
			more: boolean;
			// The question itself stands where everybody sees it.
			fromTop: boolean;
			items: readonly Id[];
			here: readonly Line[];
			top: readonly Line[];
			others: readonly { thread: Id; item: Id; messages: number; first: Line; last: Line }[];
			// Every message that a line here shows.
			told: readonly Told[];
	  }
	| { state: "unavailable" };
// What the server could compare in its time. An item in no list was not read yet.
export interface Comparison {
	// Deleted, or with other words now.
	gone: readonly Told[];
	compared: readonly Id[];
	// Nobody can read these now, so another try says the same.
	unread: readonly Id[];
	// The tool of these gives no answer now. `until`: when it takes requests again, if it says so.
	away: readonly { item: Id; until?: string }[];
}
export type Delivery =
	| { state: "confirmed"; nativeId: string }
	| { state: "pending" | "uncertain" | "refused" | "failed"; reason: string };

// Java keeps the message and findings. An event identifies the exact versions for this turn.
export type Input =
	| { kind: "said"; message: Said }
	| {
			kind: "edited";
			surface: Extract<Surface, { kind: "tool" }>;
			nativeId: string;
			revision: string;
			text: string | null;
	  }
	| { kind: "stop"; conversation: Id; turn: string }
	| { kind: "conversation"; id: Id; op: "open" | "archive" | "reopen" | "erase" }
	| {
			kind: "mark";
			conversation: Id;
			message: string;
			op: "read" | "up" | "down" | "clearVote" | "erase";
	  }
	| { kind: "note"; id: Id; expectedRevision: number | null; text: string | null }
	| {
			kind: "wake";
			item?: Id;
			seen?: number;
			cause: Id;
			effect: "NOTE" | "TURN" | "REVIEW" | "RECHECK" | "CLARIFY" | "WAKE";
			version?: Id;
			message?: Id;
			messagePartType?: Id;
			messagePartKey?: Id;
			messageVersion?: Id;
			thread?: Id;
			// `message` was deleted. A session that was told it drops its copy at once. A `NOTE` does only that.
			removed?: true;
			// The thread is a comment on the item itself. All of these are one conversation.
			onItem?: true;
			parent?: Id;
			findings?: readonly { finding: Id; version: Id }[];
	  }
	// The end of a call that this session made, found by the key that the session wrote before it.
	| { kind: "receipt"; key: string; state: Delivery["state"] }
	// A person or a tool account. The session ends what it holds about them and says what it ended.
	| { kind: "erase"; subject: Id }
	// Somebody took over a tool account or an unclaimed account. What the session holds about
	// `subject` is about the person `now` from then on.
	| { kind: "rename"; subject: Id; now: Id }
	// A tool was disconnected. The session ends everything that was said over this connection up
	// to the time of the envelope, and what rests on it. A later connection starts anew.
	| { kind: "forget"; connection: Id }
	// A message was deleted in a tool, and nobody can say who wrote it. The session that has it
	// ends it, with what rests on it.
	| { kind: "unsaid"; surface: Extract<Surface, { kind: "tool" }>; nativeId: string }
	// A database restore brought back what the person had deleted in the app: this message of theirs,
	// or everything in the conversation up to the time of the envelope.
	| { kind: "deleted"; conversation: Id; message?: string }
	// A source ended that a tool can have shown to a session in this time, such as a channel. The
	// session ends what it wrote after such a look.
	| ({ kind: "uncopy" } & Copied);
export interface Envelope {
	to: Address;
	at: string;
	cause: Cause;
	body: Input;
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
			matches: readonly Pick<Said, "conversation" | "nativeId" | "revision" | "at">[];
	  }
	| { op: "messages"; messages: readonly Said[] }
);
export interface Activity {
	position: number;
	at: string;
	source: string;
	kind: string;
	conversation: string;
	reason?: string;
}
export type SessionPage = Detail<
	HistoryPage | readonly Activity[] | readonly Conversation[] | readonly Note[]
>;

// The profile: a person's own rows in PostgreSQL. They go with the person to every workspace.
export interface LearningGoal {
	id: Id;
	// A goal has words, the name of a competency of the session's workspace, or both.
	words?: string;
	competency?: string;
	startedBy: "person" | "hephaestus";
	state: "active" | "reached" | "ended";
}
export interface FeedbackPreference {
	// A practice or a place, or always.
	on: "always" | Ref;
	words: string;
}
// What a personal session writes for the person's own page about one question.
export interface RecurringFeedback {
	id: Id;
	headline: string;
	text: string;
	nextStep: string;
}
export interface DueFeedback {
	id: Id;
	name: string;
	question: string;
	// Newest first. Work without a name has none that a model may read.
	work: readonly {
		item: Id;
		name?: string;
		at: string;
		answer: string;
		statements: readonly string[];
	}[];
}
export interface OwnNote {
	text: string;
	revision: number;
}
export interface Profile {
	goals: readonly LearningGoal[];
	preferences: readonly FeedbackPreference[];
	// One text that the person writes about themselves.
	note?: OwnNote;
}
export type ProfileChange =
	// Without an id it starts a new goal, which needs words. A goal that the person removed stays removed.
	| { op: "goal"; goal: { id?: Id; words?: string; state: LearningGoal["state"] } }
	| { op: "preference"; preference: FeedbackPreference; remove?: true };
