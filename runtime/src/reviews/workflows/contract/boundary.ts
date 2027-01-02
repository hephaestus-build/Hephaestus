import type { Together } from "#src/mentoring/sessions/together/contract.ts";
import type { Readers } from "#src/mentoring/sessions/together/forms.ts";
import type { Edit, Finding, Saved, Steering, Trial } from "./calibration.ts";
import type { Assigned, Correction, EarlierFinding, RunResult, Source } from "./checks.ts";
import type { RunEvent } from "./graph.ts";
import type { QuestionEnd } from "./question.ts";
import type {
	Assignment,
	Cause,
	Closure,
	Detail,
	Pin,
	Question,
	Read,
	Ref,
	Some,
} from "./review.ts";
import type {
	Comparison,
	Delivery,
	DueFeedback,
	Envelope,
	History,
	PlaceNews,
	Owner as Durable,
	Profile,
	ProfileChange,
	RecurringFeedback,
	SessionPage,
	Subject,
	SubjectNow,
	Told,
} from "./session.ts";
import type { ReadName, ReadInput, ReadResult } from "./work.ts";

interface Run {
	kind: "run";
	id: string;
}
interface Session {
	kind: "case";
	id: string;
}
type Owner = Run | Durable | Session;
type Status = "queued" | "running" | "waiting" | "finished" | "failed" | "canceled";
// What started a run: an event, a person or another look, and when.
type ReviewStart = Assignment & {
	review: string;
	pin: Pin;
	cause: Cause;
	question?: Question;
	mode: "trial";
	trial: Trial;
	session?: string;
};
/** What a run answers: the criteria of its Workflow version, about every subject on the item. */
export interface Questions {
	reads: readonly Source[];
	criteria: Some<Assigned>;
	earlier: readonly (EarlierFinding & { criteria: readonly string[] })[];
	/** The answers of people that are in force about this item. */
	corrections?: readonly Correction[];
}
type CriteriaStart = Omit<ReviewStart, "targets" | "mode" | "trial" | "session"> & {
	mode: "official";
	questions: Questions;
};
type Start = ReviewStart | CriteriaStart;
interface Change {
	kind: "reply" | "revision";
	pin: Pin;
}
type Winner = Change | { kind: "timeout" };
interface Selector {
	author: string;
	thread: string;
}
type Event =
	// What a durable session receives. A wake says only that its inbox holds something.
	| Envelope
	| ({ cause: Cause } & (
			| {
					to: Session;
					event:
						| { kind: "open"; workflow: string; caseId?: string; sourceRun?: string }
						| { kind: "say"; text: string }
						| { kind: "trial"; run: string; report: Ref }
						| { kind: "stop" | "resume" };
			  }
			| {
					to: Run;
					event: Change | { kind: "reached"; step: string; payload: Winner };
			  }
	  ));
interface Attempt {
	owner: Owner;
	call: string;
	attempt: number;
	inputDigest: string;
	// For a durable session: what started the turn. Java stores each call's tokens with it.
	cause?: Cause;
}
/** `limited`: the turn used all its steps or its time and did not end itself. */
export type TurnEnd = "decided" | "failed" | "limited" | "stopped";
/** Why nothing was decided about this news. No turn reads it again by itself. */
export interface Unfinished {
	reason: string;
	/** The items whose news the turn read. A shared session has one item, its own. */
	items: string[];
}
interface Usage {
	input: number;
	output: number;
	cached: number;
	elapsedMs: number;
}
interface Tool {
	connection: string;
	provider: string;
	capabilities: readonly ("connect" | "read" | "events" | "write")[];
}
interface Pair<I, O> {
	request: I;
	response: O;
}
type Frame = { position: number; conversation: string; turn: string; generation: number } & (
	| { kind: "delta"; text: string }
	| { kind: "retract"; reason: string }
	| { kind: "message"; message: string; revision: string }
);
export interface Runtime {
	start: Pair<Start, { state: Status }>;
	event: Pair<Event, { position: number; steering?: Steering }>;
	control: Pair<
		| { owner: Durable; generation: 1; op: "absorb"; source: string }
		| { owner: Durable; generation: 1; op: "close" | "open" | "resume"; cursor?: string }
		| {
				owner: Owner;
				generation: number;
				op: "status" | "stop" | "revoke" | "erase" | "export";
				cursor?: string;
		  },
		{ state: Status | "absent"; page?: Ref; cursor?: string; progress?: number }
	>;
	stream: Pair<{ owner: Durable | Session; conversation: string; after: number }, Detail<Frame>>;
	inspect: Pair<
		| {
				owner: Durable;
				query:
					| History
					| { op: "activity" | "conversations" | "notes"; after: number }
					| { op: "waits"; call: string };
		  }
		| { owner: Session; after: number },
		{ position: number; page: SessionPage | Detail<Ref> }
	>;
}
export type Executable = Ref & {
	source: string;
	nodes: readonly string[];
	roles: readonly string[];
};
type WorkCalls = {
	[K in ReadName]: Pair<
		{ input: ReadInput<ReadName>; cause: Cause } & (
			| { owner: Durable; turn: string }
			| { owner: Session | Run; pin?: Pin }
		),
		ReadResult<K> | (Read & { result: ReadResult<K> })
	>;
};
export interface Java extends WorkCalls {
	start: Pair<
		{ owner: Run; digest: string },
		{ accepted: boolean; outcome?: "finished" | "failed" | "canceled" }
	>;
	receipt: Pair<
		{ owner: Durable; item?: string; key: string },
		{ state: "missing" | "pending" | "confirmed" | "unconfirmed" | "stopped"; nativeId?: string }
	>;
	decided: Pair<
		{ owner: Durable; item?: string; id: string; turn: string } & QuestionEnd,
		{ recorded: boolean }
	>;
	// What the conversation of this thread has not heard of its place since `since`.
	news: Pair<
		{ owner: Durable; item: string; thread: string; message: string; since?: string },
		PlaceNews
	>;
	// Which of these messages were deleted or have other words now. What the tool cannot say now is not among them.
	told: Pair<{ owner: Durable; told: readonly Told[] }, Comparison>;
	watch: Pair<
		{ owner: Run; step: string; cause: string; until: string; selector: Selector },
		{
			registered: true;
			winner?: {
				id: string;
				at: string;
				selector: Selector | "revision" | "timeout";
				payload: Winner;
			};
		}
	>;
	reach: Pair<
		{ owner: Run; id: string; at: string; selector: Selector | "revision"; payload: Change },
		{ steps: string[] }
	>;
	context: Pair<
		{
			owner: Owner;
			op:
				| "workflow"
				| "practice"
				| "run"
				| "step"
				| "earlier"
				| "diff"
				| "case"
				| "check"
				| "plan"
				| "goal";
			id: string;
			cursor?: string;
		},
		Detail<Ref | Executable | { text: string; cursor?: string }>
	>;
	// `continued` names the steps of the earlier run whose texts this run read before it wrote this one.
	detail: Pair<
		{
			owner: Run;
			part: number;
			parts: number;
			text: string;
			continued?: readonly string[];
		} & Ref,
		Ref
	>;
	tools: Pair<{ owner: Owner }, { tools: readonly Tool[] }>;
	// The outcomes, activities and resources that members see: all of them, or one with its words and links.
	learning: Pair<
		{ owner: Durable; id?: string },
		{
			workspace: string;
			entries: readonly {
				id: string;
				type: string;
				title: string;
				summary: string;
				link: string;
				page?: string;
				doneWhen?: string;
				minutes?: number;
				webAddress?: string;
				helpsWith?: readonly string[];
				helpedBy?: readonly string[];
			}[];
		}
	>;
	// What the question of a turn is about, as it is when the turn starts.
	about: Pair<{ owner: Durable; subject: Subject }, SubjectNow>;
	// What Hephaestus observed in the work of the personal session's person: a list, or one check with the quotes
	// that the person may open now. `found` is false for an id that this person cannot read and for a request that is refused.
	checks: Pair<
		{
			owner: Durable;
			request: { op: "list"; since?: string; limit?: number } | { op: "one"; id: string };
		},
		{ found: boolean; text: string }
	>;
	// Feedback for the personal session's person about a question that several pieces of their work did not meet.
	// Without `feedback` it names what is due now, or nothing. With it, Java keeps the text for the person's page once.
	// `looked`: what the session had looked at when it wrote the text, as `say` names it. Without it, nobody can say.
	recurring: Pair<
		{ owner: Durable; feedback?: RecurringFeedback; looked?: readonly string[] },
		{ due?: DueFeedback } | { saved: boolean; refused?: string }
	>;
	// The person's own rows. They go with the person to every workspace.
	profile: Pair<
		{ owner: Durable; key?: string; change?: ProfileChange },
		Profile & { app: string }
	>;
	// One operation of the database for sessions that work together, under the key that
	// the session wrote before the call.
	together: {
		[K in keyof Together]: Pair<
			{ owner: Durable; op: K; key: string; request: Together[K]["request"] },
			Together[K]["response"]
		>;
	}[keyof Together];
	// May every reader of the circle open what each of these allows? Not known is no.
	opens: Pair<{ owner: Durable; circle: Readers; of: readonly Readers[] }, { open: boolean[] }>;
	// The session holds a note about these people or tool accounts. Erasure finds it by this.
	appears: Pair<{ owner: Durable; subjects: readonly string[] }, { recorded: true }>;
	// Every turn ends its read trace. Stopped turns do not count as failures.
	ended: Pair<
		{ owner: Durable; turn: string; end: TurnEnd; unfinished?: Unfinished },
		{ recorded: true }
	>;
	// The model that the session's role is bound to now, with the model's own sizes in tokens.
	// `operations`: the operations of working together that Java has. A session offers no tool for another one.
	model: Pair<
		{ owner: Durable },
		Ref & { context: number; maxOutput: number; operations: string[] }
	>;
	// A personal session's answer in a direct message of a tool. Java delivers it or updates the same delivery.
	reply: Pair<
		{
			owner: Durable;
			key: string;
			to: { kind: "tool"; place: string };
			// The name of this answer in the session. `removed` names it when it is gone.
			message: string;
			// Omit the text to remove this delivery.
			text?: string;
		},
		Delivery
	>;
	// What a shared session can do on its item now, as the integrations declare it. What Java fills in itself is
	// not an input here. `own` names the earlier actions of Hephaestus that the action can address.
	// `reach`: where an answer can show besides its thread.
	offers: Pair<
		{ owner: Durable; item?: string },
		{
			offers: readonly {
				name: string;
				operation?: string;
				reach?: readonly ("TOP" | "BOTH")[];
				words: string;
				inputs: readonly { name: string; words: string; required: boolean }[];
				own: readonly { key: string; name: string; at: string; thread?: string; text?: string }[];
			}[];
		}
	>;
	// The comments that asked for a review and started none, without a decision of the shared session. `offered`: Hephaestus
	// may comment there now, and the request is not too old. `read`: the session has read all news of the item up to this
	// number once it decided. It is missing when anything else waits for the session, such as other news or a message.
	asked: Pair<
		{ owner: Durable },
		{ requests: readonly { id: string; offered: boolean }[]; read?: number }
	>;
	// The decision about one of them. Java holds the text, which names the reason. Without `say` the plan keeps that the
	// comment gets no answer.
	answer: Pair<{ owner: Durable; id: string; say: boolean }, { recorded: true }>;
	// Another look: a review of one revision with a question. The shared session never runs it.
	// A refusal carries its reason in words for the model.
	review: Pair<
		{
			owner: Durable;
			key: string;
			item: string;
			revision?: string;
			question: string;
			cause: Cause;
		},
		{ review: string } | { refused: string }
	>;
	cancel: Pair<
		{ owner: Session; input: { run: string }; key: string },
		{ state: "stopped" | "ended" }
	>;
	trial: Pair<{ owner: Session; trial: Trial }, { review: string; run: string }>;
	reserve: Pair<
		// `maxInput` bounds the text. Java adds what the images can cost with the model of the call.
		Attempt & { version?: string; role: string; maxInput: number; images?: number },
		| {
				state: "granted";
				lease: string;
				expires: string;
				maxOutput: number;
				answerTool: boolean;
				imageTokens?: number;
		  }
		| { state: "waiting"; retryAt: string }
	>;
	// Only `send` carries the address and the key of the provider, once. Nothing may store or log it.
	dispatch: Pair<
		Attempt & { lease: string },
		| {
				state: "send";
				url: string;
				model: string;
				key?: { header: "authorization" | "api-key"; value: string };
		  }
		| { state: "reconcile" }
	>;
	// What one image can cost with the model that a run has now. Absent when it cannot read images.
	imageTokens: Pair<{ owner: Owner }, { imageTokens?: number }>;
	settle: Pair<
		Attempt & { lease: string } & (
				| { end: "usable"; usage: Usage; response: Ref }
				| { end: "uncertain"; reason: string }
				| { end: "failed"; reason: string; cooldownMs: number }
				| { end: "refused" | "failed"; reason: string; usage?: Usage }
			),
		{ recorded: true }
	>;
	record: Pair<RunEvent, { position: number }>;
	/** One result of a trial. */
	close: Pair<Closure, { kind: "trial"; report: Ref }>;
	/** The whole result of a run with criteria. A repeated call with the same result changes nothing. */
	result: Pair<RunResult, { recorded: true }>;
	edit: Pair<{ owner: Session; edit: Edit }, Saved>;
	conclude: Pair<{ owner: Session; version: string; finding: Finding }, { report: Ref }>;
}
export interface Refusal {
	ok: false;
	reason:
		| "denied"
		| "stale"
		| "conflict"
		| "invalid"
		| "gone"
		| "unsupported"
		| "budget"
		| "paused"
		| "wrongAudience"
		| "trial"
		| "unknown"
		| "unbound"
		| "tooLarge"
		| "outOfOrder";
}
export type Wire = Runtime & Java;
export interface Exchange<K extends keyof Wire> {
	request: { op: K; workspace: string; key: string; body: Wire[K]["request"] };
	response: { ok: true; value: Wire[K]["response"] } | Refusal;
}
