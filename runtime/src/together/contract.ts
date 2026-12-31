// What a session asks of the database to work with other sessions. Java implements it;
// `fake.ts` implements it for the tests. Each operation is one transaction. An operation
// on an item runs under the item's lock.

import type {
	Address,
	Briefing,
	Delivery,
	End,
	Id,
	JointConversation,
	Knows,
	Message,
	Point,
	Proposal,
	Ref,
	Role,
	Source,
	Task,
} from "./forms.ts";
import type {
	Advice,
	Because,
	Entry,
	Intent,
	News,
	Placed,
	Problem,
	Refusal,
	Touch,
} from "./protocol.ts";

interface Pair<I, O> {
	request: I;
	response: O;
}
interface Refused<R extends string> {
	ok: false;
	reason: R;
	detail?: string;
}
type Done<T> = { ok: true } & T;

/** The words of a problem, from the newest review that found it. */
export interface Finding {
	practice: string;
	severity: string;
	statement: string;
	/** Why it is a problem, and what the review proposes. */
	why?: string;
	nextStep?: string;
	/** The exact words of the work that it rests on. */
	quotes: { path?: string; line?: number; text: string }[];
}
/** What runs, what is open and what was said on a matter. Every write on a matter returns it. */
export interface Picture {
	matter: Ref;
	/** Each task on the matter. Its words are empty if a reader of the asking session may not open them. */
	tasks: Task[];
	/** Questions and requests on the matter that have not ended, with who has them. */
	open: { message: Message; deliveries: Delivery[] }[];
	/** For an item: its number, its problems and the feedback plan. */
	item?: {
		n: number;
		revision: string;
		/** The finding is there for the session that writes on the work, if it may be written there now. */
		problems: (Problem & { finding?: Finding })[];
		/** `blocked`: why this may not be said on the work now. Only the session that writes there gets it. */
		entries: ({ key: string; blocked?: string } & Entry)[];
		advice: Advice[];
	};
}
/**
 * A person as a work session sees them when it writes to them. Computed for each call from
 * what the readers of the work may open. It is never stored.
 */
export interface PersonPicture {
	person: Id;
	/** The briefing points about this person that apply now. */
	points: Point[];
	/** They want quiet until then. Only what is serious is written to them. Nobody learns why. */
	quietUntil?: string;
	/** What they were asked or told on other work, newest first, and what they answered. */
	asked: { text: string; answer?: string; sources: Ref[] }[];
	/** What was already told to them on this item, where, and how they answered. */
	said: { problem: Id; place: Entry["place"]; state: Entry["state"]; reaction?: string }[];
	/** Their earlier work in the open, as far as the readers of this work may open it. */
	history: { text: string; sources: Ref[] }[];
	/** Problems that are for this person only. The work session learns that they exist, not what they say. */
	personal: number;
}
/** Everything that is new for a session since it last read, in one answer. */
export interface Inbox {
	messages: Message[];
	/** Questions and requests that it read and has neither answered nor declined. */
	owed: Message[];
	/** Ends of the session's own messages that it has not seen. */
	ends: Delivery[];
	/** Tasks that it owns, that were offered to it, or that returned to it. */
	tasks: Task[];
	/** News on the items it follows, after the number it last read. */
	news: { item: Id; n: number; revision: string; news: News[] }[];
	/** Briefings for it whose version changed. */
	briefings: Briefing[];
	/** How the person answered the briefings that this session proposed. */
	proposals: Proposal[];
}
/** A message as its sender writes it. An answer names the message it answers; the database adds the question. */
export type Draft = Omit<Message, "id" | "to" | "at" | "from" | "answers"> & {
	to: (Address | Role)[];
	answers?: Id;
};

export interface Together {
	inbox: Pair<{ session: Address }, Inbox>;
	/** The session has read these. The senders learn "read". A second call changes nothing. */
	read: Pair<{ session: Address; messages: Id[]; items: { item: Id; n: number }[] }, { ok: true }>;
	/**
	 * A person removed a message in a conversation. The rows that name this message as a source
	 * go. The conversation stays a source of what was written in it, so no text gets more readers.
	 * A second call changes nothing. `tool`: the message is an answer that a tool can have or wait to send.
	 */
	removed: Pair<{ session: Address; conversation: Id; message: Id; tool?: true }, { ok: true }>;
	/**
	 * Send a message. Each receiver gets it in the widest circle of readers that may open
	 * its sources, or not at all. The answer says which, and the picture of each matter.
	 */
	send: Pair<
		{ key: string; from: Address; conversation: Source; message: Draft },
		Done<{ id: Id; deliveries: Delivery[]; pictures: Picture[] }> | Refused<"loop" | "invalid">
	>;
	/** Decline a message with a reason. "Answered" is a sent message that names it in `answers`. */
	end: Pair<
		{ session: Address; message: Id; end: Extract<End, "declined">; reason: string },
		{ ok: true }
	>;
	/**
	 * Replace the briefing from one session to another. Points that have a private conversation
	 * as a source need the person's allowance; without it the answer is a proposal for the person.
	 * A point that rests on a problem that is for one person only is refused. A receiver gets a
	 * point only while each of its readers may open the point's sources; `withheld` names the rest.
	 */
	brief: Pair<
		{ from: Address; to: Address | Role; conversation: Source; points: Omit<Point, "id">[] },
		| Done<{ briefing: Briefing; withheld: { point: Id; from: Address }[] }>
		| { ok: false; reason: "notReleased"; proposal: Proposal }
		| { ok: false; reason: "personal" }
	>;
	/** The person answers a proposal, or ends a briefing about them. */
	release: Pair<
		| { person: Id; proposal: Id; answer: "once" | "work" | "always" | "no" }
		| { person: Id; end: Id },
		{ ok: true; written: Id[] }
	>;
	/**
	 * A person said "not now" to their Mentor. It holds for every session until the time comes or the
	 * person ends it (`until` absent). Java has the clock and ends it. The reason is never a part of it.
	 */
	quiet: Pair<{ key: string; mentor: Address; until?: string }, { ok: true }>;
	person: Pair<{ session: Address; item: Id; person: Id }, PersonPicture>;
	look: Pair<{ session: Address; matter: Ref }, Picture>;
	start: Pair<
		{
			by: Address;
			key: string;
			matters: Ref[];
			text: string;
			inputs: Ref[];
			cause: Message["cause"];
		},
		{ task: Task; existing: boolean; pictures: Picture[] }
	>;
	/** Change a task. `version` is the one the caller saw; an older one is refused with the owner's name. */
	task: Pair<
		{ by: Address | { person: Id }; task: Id; version: number } & (
			| { do: "steer"; text: string }
			| { do: "wait"; for: string }
			| { do: "stop" | "accept" | "giveBack" }
			| { do: "decline"; why: string }
			| { do: "handOver"; to: Address; why: string }
			| { do: "lend"; agent: string; of: Id }
			| { do: "finish"; text: string; sources: Source[]; madeOn?: Message["madeOn"] }
		),
		Done<{ task: Task }> | (Refused<"notYours" | "stale" | "unknown"> & { owner?: Task["owner"] })
	>;
	follow: Pair<{ session: Address; subject: Ref; stop?: true }, { ok: true }>;
	know: Pair<Knows, { ok: true }>;
	whoKnows: Pair<
		{ session: Address; about: string },
		{ sessions: Pick<Knows, "session" | "subject" | "matters">[] }
	>;
	open: Pair<
		{ by: Address; members: JointConversation["members"]; question: string; matters: Ref[] },
		Done<{ conversation: JointConversation }> | Refused<"readers">
	>;
	close: Pair<{ by: Address | { person: Id }; conversation: Id; text: string }, { ok: true }>;

	/** A Mentor's word after a review: a row in the plan, read with all others. */
	advise: Pair<
		{
			item: Id;
			key: string;
			mentor: Address;
			conversation: Source;
			kind: Advice["kind"];
			text?: string;
			until?: string;
		},
		{ ok: true; n: number } | Refusal
	>;
	/** A Mentor takes private entries before it talks about them, and gets the evidence. */
	take: Pair<
		/** `asked`: the person asked about it in this turn. Without it, a point that is told on the work is refused. */
		{ item: Id; mentor: Address; token: string; entries: string[]; asked?: true },
		| {
				ok: true;
				n: number;
				takeBack: string[];
				/** The words of each finding. An entry whose words the person may not read now is absent. */
				evidence: { entry: string; problem: Problem; text: string; sources: Ref[] }[];
		  }
		| Refusal
	>;
	/**
	 * The answer stands, or it never came. A taken point that the text is not about stays open, with
	 * the reason in the plan.
	 */
	spoken: Pair<
		{ item: Id; mentor: Address; token: string } & (
			| { outcome: "said"; text: string }
			| { outcome: "free" }
		),
		{ n: number }
	>;
	/**
	 * The writer of a place decides that a point is not told there. The reason is recorded and shown
	 * in the plan. A serious one on the work also needs `because`: it is fixed already, it is said
	 * there already, or it is wrong after a look at the code. What a person prefers decides how and
	 * when it is said, never whether. Without a reason, or without `because` where it is needed, the
	 * answer is `noReason`.
	 */
	leave: Pair<
		{ item: Id; by: Address; entry: string; reason: string; because?: Because },
		{ ok: true; n: number } | Refusal
	>;
	/**
	 * The door. An action on the work, with the state it was decided on. The action itself
	 * is whatever the integration declares; this contract carries it unread.
	 */
	say: Pair<
		{
			item: Id;
			/** 1 to 200 characters of `A-Z a-z 0-9 . _ : -`. It is also the key of the action. */
			key: string;
			by: Address;
			/** A person in whose name a Mentor asked for it. The work session still decides and sends. */
			for?: Id;
			kind: Intent["kind"];
			covers: string[];
			dependsOn: Touch[];
			seen: number;
			/**
			 * What people will read. It is refused with `notInText` if it is not about an entry in
			 * `covers`: that point stays open. `notes` are the texts that stand at a place of the
			 * work, in the order in which the action has them.
			 */
			text: string;
			notes?: Placed[];
			/**
			 * For an entry whose problem has no place or name of its own: the exact words of the text
			 * that tell it, by the key of the entry.
			 */
			words?: Record<string, string>;
			/** The inputs by the names that the integration declares. */
			action: { name: string; input: Record<string, string> };
		},
		{ ok: true; n: number; intent: Intent } | Refusal
	>;
	/**
	 * Nobody could prove whether a text was sent. A person who looked at the work says it: the
	 * author of the item, or an admin who may open it.
	 */
	settle: Pair<
		{ item: Id; key: string; person: Id; sent: boolean },
		{ ok: true; n: number } | Refusal
	>;
}
export type Operation = keyof Together;
