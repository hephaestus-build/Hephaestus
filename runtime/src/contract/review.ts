export type Some<T> = readonly [T, ...T[]];
export interface Ref {
	id: string;
	digest: string;
}
export interface Pin {
	work: string;
	revision: string;
	asOf: string;
	manifest: Ref;
}
export type Version = Ref & { workflow: string };
export type About = { kind: "work" } | { kind: "account"; id: string; role: string };
export type Severity = "TRIVIAL" | "MINOR" | "MAJOR" | "CRITICAL";
export type ProblemState = "open" | "repaired" | "withdrawn";
// A problem that an earlier check of this item, practice and about named. The workflow checks it as a claim.
export interface KnownProblem {
	id: string;
	state: ProblemState;
	statement: string;
	severity: Severity;
	firstSeen: string;
	lastSeen: string;
	quotes: readonly Quote[];
}
export interface Target {
	id: string;
	practice: {
		key: string;
		version: string;
		name: string;
		text: string;
		whatCountsHere: string;
		required: readonly Scope[];
		extensions?: readonly string[];
	};
	about: About;
	problems: readonly KnownProblem[];
	// The last run of this workflow on this item, and this target in it. A diff from `revision` gives
	// the changes since then.
	earlier?: { run: string; target: string; revision: string; problems: readonly string[] };
}
// Why a run or a turn started: the event, schedule, person or session, and when. A chain of causes names its
// first one in `root`. Without `root`, this cause is the first.
export interface Cause {
	source: string;
	id: string;
	at: string;
	root?: string;
}
export interface Question {
	words: string;
	sources: readonly Ref[];
}
export interface Assignment {
	run: string;
	version: Version;
	targets: Some<Target>;
	dependencies: readonly Version[];
	roles: Ref;
}

export type Reason =
	| "INELIGIBLE"
	| "WITHHELD"
	| "SUPERSEDED"
	| "STOPPED"
	| "WAIT_EXPIRED"
	| "UNAVAILABLE"
	| "UNSUPPORTED"
	| "ERASED"
	| "EXPIRED"
	| "INCOMPLETE"
	| "MODEL_UNBOUND"
	| "BUDGET_REACHED"
	| "TIME_LIMIT"
	| "ANSWER_TOO_LONG"
	| "INVALID_ANSWER"
	| "PROVIDER_FAILED"
	| "UNCERTAIN"
	| "RESOURCE_LIMIT"
	| "WORKFLOW_FAILED"
	| "NO_RESULT"
	| "DUPLICATE_RESULT"
	| "BAD_TARGET"
	| "BAD_QUOTE"
	| "UNPROVEN_ABSENCE"
	| "CONTRADICTION";

export type Scope =
	| "record"
	| "discussion"
	| "decisions"
	| "issues"
	| "commits"
	| "change"
	| "repository"
	| "tests"
	| "document"
	| "answer";
export type Query = (
	| { op: "source"; scope: Scope }
	| { op: "list"; root: string; glob?: string }
	| {
			op: "search";
			scope: Scope;
			mode: "literal" | "regex" | "issueReference";
			pattern: string;
			glob?: string;
	  }
	| { op: "range"; path: string; from: number; to: number }
	| { op: "diff"; base: string; glob?: string }
	| { op: "history"; path: string }
	| { op: "references"; symbol: string; index: string }
) & { cursor?: string };
export interface Span {
	source: string;
	revision: string;
	from: number;
	to: number;
}
export type Quote = Span & { quote: string };
export type Page = Span & {
	id: string;
	path: string;
	text: string;
	plain: string;
	receipt: string;
	author?: string;
};
interface Omission {
	source?: string;
	reason: Reason;
}
export type Receipt = {
	id: string;
	pin: Pin;
	scope: Scope;
	query: Query;
	scanned: number;
	total: number | null;
	matches: number;
} & (
	| { status: "complete"; omitted: readonly []; cursor?: never }
	| {
			status: "partial" | "unavailable" | "withheld" | "unsupported";
			omitted: Some<Omission>;
			cursor?: string;
	  }
);
export interface Read {
	receipt: Receipt;
	pages: readonly Page[];
}
export interface Coverage {
	step: string;
	receipts: readonly Receipt[];
	read: readonly Span[];
	presented: readonly Span[];
	omitted: readonly Omission[];
	observations?: readonly Extract<Claim, { kind: "observed" }>[];
}
type Missing = {
	[K in Scope]: {
		kind: "missing";
		expected: string;
		scope: K;
		search: Receipt & { status: "complete"; scope: K };
	};
}[Scope];
export type Claim = { statement: string } & (
	| { kind: "observed"; quotes: Some<Quote> }
	| (Missing & { quotes: readonly Quote[] })
);
// `known` names a KnownProblem that is still there. `key` is the workflow's own stable name for a new one.
export type Finding = Claim & {
	severity: Severity;
	why?: string;
	nextStep?: string;
	known?: string;
	key?: string;
};
export type Judgment = { summary: string } & (
	| { outcome: "MET"; evidence: Some<Claim>; example?: Quote }
	| { outcome: "NOT_MET"; findings: Some<Finding> }
	| { outcome: "DOES_NOT_APPLY"; evidence: Some<Claim> }
	| { outcome: "COULD_NOT_DETERMINE"; evidence: Some<Claim>; question: string; settledBy: string }
);
export type Answer =
	| { kind: "check"; judgment: Judgment }
	| { kind: "checked"; reason: string; evidence: Some<Claim> }
	| { kind: "partial"; missing: Some<Omission> }
	| { kind: "unchecked"; reason: Reason };
// Only the trusted host adds coverage. Even a preflight failure has an empty coverage record.
export type Closure = {
	review: string;
	run: string;
	version: Version;
	pin: Pin;
	target: string;
	coverage: Some<Coverage>;
} & Answer;
export type ReviewCheck = Extract<Closure, { kind: "check" }> & {
	id: string;
};
export type Detail<T> =
	| { state: "available"; value: T }
	| { state: "expired" | "deleted" | "unavailable" };
