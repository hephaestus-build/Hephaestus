import type { Address, Id, Ref } from "./forms.ts";
import type { Because, Entry, Intent, News, Placed, Problem, Refusal, Touch } from "./protocol.ts";

interface Pair<I, O> {
	request: I;
	response: O;
}
/** The words of a problem, from the newest review that found it. */
export interface Finding {
	practice: string;
	commentAtPlace: boolean;
	severity: string;
	statement: string;
	/** Why it is a problem, and what the review proposes. */
	why?: string;
	nextStep?: string;
	/** The exact words of the work that it rests on. */
	quotes: { path?: string; line?: number; text: string }[];
}
/** How a person whom the shared session of an item addresses wants feedback. Only how, never why. */
export interface FeedbackPreference {
	person: Id;
	/** The practice that it is about. Absent: all feedback. */
	practice?: string;
	words: string;
}
export interface Picture {
	matter: Ref;
	/** Only the shared session of this item gets them, for one request. It never stores or shows them. */
	preferences?: FeedbackPreference[];
	/** For an item: its number, its problems and the feedback plan. */
	item?: {
		n: number;
		revision: string;
		/** The finding is there for the session that writes on the work, if it may be written there now. */
		problems: (Problem & { finding?: Finding })[];
		/**
		 * The private entries are only those of the person who asks. `blocked`: why this may not be said on the work now.
		 * Only the session that writes there gets it, and it names no private cause.
		 */
		entries: ({ key: string; blocked?: string } & Entry)[];
	};
}
/**
 * A person as a shared session sees them when it writes to them. Computed for each call from
 * what the readers of the work may open. It is never stored, and nothing of it comes from a private conversation.
 */
export interface PersonPicture {
	person: Id;
	/** What they were asked or told on other work, newest first, and what they answered. */
	asked: { text: string; answer?: string; sources: Ref[] }[];
	/** What was already told to them on the work, and how they answered there. */
	said: { problem: Id; state: Entry["state"]; reaction?: string }[];
	/** Their earlier work in the open, as far as the readers of this work may open it. */
	history: { text: string; sources: Ref[] }[];
}
/** Everything that is new for a session since it last read, in one answer. */
export interface Inbox {
	/** News on the items it follows, after the number it last read. */
	news: { item: Id; n: number; revision: string; news: News[] }[];
}
export interface Together {
	inbox: Pair<{ session: Address }, Inbox>;
	read: Pair<{ session: Address; items: { item: Id; n: number }[] }, { ok: true }>;
	/**
	 * A person removed a message in a conversation. The rows that name this message as a source
	 * go. The conversation stays a source of what was written in it, so no text gets more readers.
	 * A second call changes nothing. `tool`: the message is an answer that a tool can have or wait to send.
	 */
	removed: Pair<
		{ session: Address; conversation: Id; message: Id; tool?: true; receipt?: string },
		{ ok: true }
	>;
	/**
	 * A person said "not now" to Hephaestus. It holds for every session until the time comes or the
	 * person ends it (`until` absent). Java has the clock and ends it. The shared session learns only that a point waits.
	 */
	quiet: Pair<{ key: string; personal: Address; until?: string }, { ok: true }>;
	person: Pair<{ session: Address; item: Id; person: Id }, PersonPicture>;
	look: Pair<{ session: Address; matter: Ref }, Picture>;
	/** A personal session takes private entries before it talks about them, and gets the evidence. */
	take: Pair<
		/** `asked`: the person asked about it in this turn. Without it, a point that is told on the work is refused. */
		{ item: Id; personal: Address; token: string; entries: string[]; asked?: true },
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
	 * the reason in the plan. Only a confirmed app answer has the UUID of its transcript entry.
	 */
	spoken: Pair<
		{ item: Id; personal: Address; token: string } & (
			| { outcome: "said"; text: string; receipt?: string; startMessage?: true }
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
			/** A person in whose name a personal session asked for it. The shared session still decides and sends. */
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
			/**
			 * What the session had looked at when it wrote the text: the id of an item, or `code:<repository>`. Without
			 * it, nobody can say that. An erasure finds the text by it.
			 */
			looked?: readonly Id[];
			/** The inputs by the names that the integration declares. */
			action: { name: string; input: Record<string, string> };
		},
		{ ok: true; n: number; intent: Intent } | Refusal
	>;
}
export type Operation = keyof Together;
