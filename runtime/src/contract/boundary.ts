import type { Edit, Finding, Saved, Steering, Trial } from "./calibration.ts";
import type { RunEvent } from "./graph.ts";
import type {
	Action,
	Cause,
	Delivery,
	History,
	Mentor,
	MentorEvent,
	MentorPage,
	Profile,
} from "./mentor.ts";
import type {
	Assignment,
	Closure,
	Detail,
	Pin,
	Query,
	Question,
	Read,
	Reason,
	Ref,
	Result,
} from "./review.ts";

interface Run {
	kind: "run";
	id: string;
}
interface Session {
	kind: "calibration";
	id: string;
}
type Owner = Run | Mentor | Session;
type Status = "queued" | "running" | "waiting" | "finished" | "failed" | "canceled";
/** One model call without tools, sources or a workspace. Only this start uses the scope `instance`. */
interface TextStart {
	mode: "text";
	run: string;
	system: string;
	prompt: string;
	deadline: string;
}
type ReviewStart = Assignment & {
	review: string;
	pin: Pin;
	cause: Cause;
	question?: Question;
} & ({ mode: "official" } | { mode: "trial"; trial: Trial; session?: string });
type Start = ReviewStart | TextStart;
/** The one record of a text run. */
type TextEnd = { run: string; position: 1; kind: "text" } & (
	| { state: "finished"; text: string }
	| { state: "failed"; reason: Reason }
);
type Event = { cause: Cause } & (
	| { to: Mentor; event: MentorEvent }
	| {
			to: Session;
			event:
				| { kind: "open"; workflow: string; caseId?: string; sourceRun?: string }
				| { kind: "say"; text: string }
				| { kind: "trial"; run: string; report: Ref }
				| { kind: "stop" | "resume" };
	  }
	| { to: Run; event: { kind: "revision" | "reply" | "checks"; pin: Pin } }
);
interface Attempt {
	owner: Owner;
	call: string;
	attempt: number;
	inputDigest: string;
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
		| { owner: Mentor; generation: 1; op: "absorb"; source: string }
		| {
				owner: Owner;
				generation: number;
				op: "status" | "stop" | "revoke" | "erase" | "export";
				cursor?: string;
		  },
		{ state: Status | "absent"; page?: Ref; cursor?: string; progress?: number }
	>;
	stream: Pair<{ owner: Mentor | Session; conversation: string; after: number }, Detail<Frame>>;
	inspect: Pair<
		| {
				owner: Mentor;
				query:
					| History
					| { op: "activity" | "conversations" | "notes" | "automations"; after: number };
		  }
		| { owner: Session; after: number },
		{ position: number; page: MentorPage | Detail<Ref> }
	>;
}
export type Executable = Ref & {
	source: string;
	nodes: readonly string[];
	roles: readonly string[];
};
export interface Java {
	resolve: Pair<
		{ owner: Mentor | Session; work: string; revision: string | null; audience: string },
		Detail<Pin>
	>;
	read: Pair<{ owner: Owner; pin: Pin; query: Query; audience: string }, Read>;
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
				| "result"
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
	profile: Pair<{ owner: Mentor }, Profile>;
	cancel: Pair<
		{ owner: Session; input: { run: string }; key: string },
		{ state: "stopped" | "ended" }
	>;
	trial: Pair<{ owner: Session; trial: Trial }, { review: string; run: string }>;
	reserve: Pair<
		Attempt & { version?: string; role: string; maxInput: number },
		| { state: "granted"; lease: string; expires: string; binding: Ref; maxOutput: number }
		| { state: "waiting"; retryAt: string }
	>;
	dispatch: Pair<Attempt & { lease: string }, { state: "send" | "reconcile" }>;
	settle: Pair<
		Attempt & { lease: string } & (
				| { end: "usable"; usage: Usage; response: Ref }
				| { end: "uncertain"; reason: string }
				| { end: "failed"; reason: string; cooldownMs: number }
				| { end: "refused" | "failed"; reason: string; usage?: Usage }
			),
		{ recorded: true }
	>;
	record: Pair<RunEvent | TextEnd, { position: number }>;
	close: Pair<
		Closure,
		| { kind: "official"; closure: Exclude<Closure, { kind: "result" }> | Result }
		| { kind: "trial"; report: Ref }
	>;
	edit: Pair<{ owner: Session; edit: Edit }, Saved>;
	conclude: Pair<{ owner: Session; version: string; finding: Finding }, { report: Ref }>;
	deliver: Pair<{ owner: Mentor; action: Action }, Delivery>;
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
		| "wrongAudience"
		| "trial"
		| "unknown"
		| "unbound"
		| "outOfOrder";
}
export type Wire = Runtime & Java;
export interface Exchange<K extends keyof Wire> {
	request: { op: K; workspace: string; key: string; body: Wire[K]["request"] };
	response: { ok: true; value: Wire[K]["response"] } | Refusal;
}
