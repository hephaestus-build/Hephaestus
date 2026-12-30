// The stored forms that sessions use to work together. Each is a row in PostgreSQL.
// The plan of an item and its news are in `protocol.ts`.

export type Id = string;
export type At = string;
export interface Ref {
	kind: string;
	id: Id;
}
/** A session's address. It never changes: `mentor:<workspace>/<person>`, `work:<item>`, `place:<place>`, `workspace:<workspace>`. */
export type Address = `${"mentor" | "work" | "place" | "workspace"}:${string}`;
/** Sessions by what they are to a subject, resolved when a message or briefing is delivered. */
export interface Role {
	role: "mentors" | "work" | "all";
	of: Ref;
}
/** The people who may open a text. The tool answers for an item and a place; unknown is no. */
export type Readers =
	| { people: Id[] }
	| { item: Id }
	| { place: Id }
	| { workspace: Id; admins?: true };
/** Where a text comes from. A text can be opened by the people who may open every source. */
export type Source =
	| Ref
	/** A conversation with one circle of readers. It is a source of everything written in it. */
	| { kind: "conversation"; id: Id; readers: Readers };
export interface Cause {
	source: "event" | "person" | "task" | "message" | "version" | "release";
	id: Id;
	root: Id;
}

/** One point of a briefing. A work session takes a person's points when it writes to that person. */
export interface Point {
	id: Id;
	about: { person: Id } | { subject: Ref };
	/** When it applies, in words: "while it is a draft". Empty means always. */
	when: string;
	text: string;
	sources: Source[];
}
/**
 * Standing advice from one session to others. A new version replaces the old one whole.
 * It is read by everybody who reads the session that gets it.
 */
export interface Briefing {
	id: Id;
	from: Address;
	to: Address | Role;
	version: number;
	points: Point[];
	/** The release of the person whose private conversation is a source. */
	allowance?: Id;
	ended?: { at: At; why: "author" | "person" | "subject ended" | "person left" };
}
/**
 * A person lets words from their private conversation reach other readers.
 * `once` and `work` release the exact text that the person saw. `always` releases each new version at once.
 */
export interface Allowance {
	id: Id;
	person: Id;
	scope: "once" | "work" | "always";
	to: Address | Role;
	/** For `once` and `work`: the digest of the released points. */
	digest?: string;
	ended?: At;
}
/** A briefing that waits for the person, with the exact words. Without an allowance, `brief` creates this. */
export interface Proposal {
	id: Id;
	person: Id;
	briefing: Omit<Briefing, "version" | "allowance">;
	readers: Readers;
	/** `replaced`: the author proposed other words to the same receiver before the person answered. */
	state: "asked" | "released" | "declined" | "replaced";
	/** How far the person released it. */
	scope?: Allowance["scope"];
}

/**
 * `next`: it wakes the receiver, which reads it when its current turn has ended. `whenThere`: it is
 * read with the next wake. Nothing steers a running turn: the check before a send stops a wrong text.
 */
export type Urgency = "next" | "whenThere";
export type Expects = "nothing" | "answer" | "decision" | "takeOver";
/** How long a message matters. */
export type Until = "answered" | "always" | { event: string; on: Ref };
export interface Message {
	id: Id;
	from: Address;
	/** The person in whose name the sender asks. */
	for?: Id;
	to: Address[];
	role?: Role;
	matters: Ref[];
	text: string;
	expects: Expects;
	urgency: Urgency;
	until: Until;
	/** An older message of this sender on the same matter. Unread, it is withdrawn. Read, this one corrects it. */
	replaces?: Id;
	/** An answer carries its question, so it is understood without the asker's transcript. */
	answers?: { message: Id; question: string };
	/** What it was made on: the number of each item it used. */
	madeOn?: { item: Id; n: number; revision: string }[];
	conversation?: Id;
	sources: Source[];
	cause: Cause;
	at: At;
}
/** How a message ended for one receiver. The sender learns each end. */
export type End = "read" | "answered" | "declined" | "replaced" | "closed" | "impossible";
export interface Delivery {
	message: Id;
	to: Address;
	state: "waiting" | End;
	reason?: string;
	at?: At;
}

/** Work with one owner. A second start with the same key returns the first task. */
export interface Task {
	id: Id;
	key: string;
	matters: Ref[];
	owner: Address | { person: Id };
	/** Raised by each change of owner. An act that names an older version is refused. */
	version: number;
	state: "running" | "waiting" | "done" | "givenBack" | "stopped" | "failed";
	waitsFor?: string;
	instruction: { generation: number; text: string; by: Address | { person: Id } };
	inputs: Ref[];
	givenBy?: Address;
	/** A person's coding agent works on it. The owner stays responsible. */
	with?: { agent: string; of: Id; since: At };
	/** Offered to another session, which accepts, declines or takes a part. */
	offered?: { to: Address; why: string };
	result?: { text: string; sources: Source[]; madeOn?: Message["madeOn"] };
	cause: Cause;
}
export interface Follow {
	session: Address;
	subject: Ref;
}
/** What a session knows something about. `who_knows` searches these. */
export interface Knows {
	session: Address;
	subject: string;
	matters: Ref[];
	readers: Readers;
}
/** Several sessions, and people, on one question. It holds only what all members may open. */
export interface JointConversation {
	id: Id;
	openedBy: Address;
	members: (Address | { person: Id })[];
	question: string;
	matters: Ref[];
	result?: { text: string; by: Address | { person: Id }; at: At };
}
