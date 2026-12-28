/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
/* oxlint-disable eslint/max-classes-per-file -- Both terminal errors belong to the host contract. */
import type { Evidence, EvidenceQuote, Result } from "../lib/result.ts";
/**
 * What the host of the workflows needs from outside: a server and agents. The review sandbox gives it the gateway of the
 * server and Pi sessions. A measurement gives it a folder and any function that calls a model.
 */
import type { Effort, Json, ModelChoice, Part, Practice } from "../lib/workflow.ts";

/** `review.json` in the input folder of the sandbox, written by the server for each attempt. */
export interface ReviewInput {
	kind: string;
	name: string;
	/** The frozen record of the reviewed item. */
	item: Json;
	scope: "ITEM" | "SCAN";
	/** A test of a version: the types of its files are checked before any agent runs. */
	trial: boolean;
	/** The practices that have no result yet. */
	practices: readonly ReviewPractice[];
	/** The files of each workflow, by the practice workflow name, plus the default. They are frozen with the review. */
	workflows: Readonly<Record<string, WorkflowPackage>>;
	/** The shipped review.ts as workflow.ts, frozen with the review. */
	review: WorkflowPackage;
	/** Epoch milliseconds. */
	deadline: number;
	/** Without a quick model, the strong one serves both. */
	models: { strong: ReviewModel; quick: ReviewModel | null };
	limits: {
		agentsAtOnce: number;
		calls: number;
		modelCallsOfAgent: number;
		answerBytes: number;
	};
}

export interface ReviewModel {
	/** Part of the key of a call: another model is another question. */
	id: string;
	contextTokens: number;
	/**
	 * From the lowest to the one that the settings chose, which is also the default. An author can ask for less, not for
	 * more. Empty when the model knows none: the host then sends none.
	 */
	efforts: readonly Effort[];
}

export interface ReviewPractice extends Practice {
	/** The entry in `workflows`: "default", or the practice's own. */
	workflow: string;
	/**
	 * How the captured records name the person of the review: account ids first, then logins. `mine` compares these and never
	 * a display name. No author sees them.
	 */
	identities: readonly string[];
	/** Tokens: what the review had at its start, divided by its practices. The same in each attempt. Null without a limit. */
	budget: number | null;
}

export interface WorkflowPackage {
	/** The SHA-256 of the files. */
	digest: string;
	/** By path in the package. `workflow.ts` is the entry. */
	files: Readonly<Record<string, string>>;
}

/**
 * What the host saw that a workflow read, with the workflows that it called. No workflow and no model reports it. A
 * source without an entry was not opened. WHOLE is all that the workflow selected: a cut source stood whole in prompts of
 * agents that answered, any other was taken whole by the program. PART is unfinished: an agent died on a piece, or a rule
 * for files selected none. LISTED is the complete list of changed files and none of their lines. It opens the change only
 * for DOES_NOT_APPLY. Tools of agents never count, but `searched` says that all of the repository was searched.
 */
export type SourcesRead = Readonly<Record<string, SourceRead>>;
export interface SourceRead {
	state: "WHOLE" | "PART" | "LISTED";
	/** What a rule for files left out, such as "40 of 900 files". */
	leftOut?: string;
	/** What the capture lacks, such as "12 pictures". */
	gaps?: readonly string[];
	/** The patterns that searched all of the repository. */
	searched?: readonly string[];
}

/** The exact place of an evidence value, the same form in the journal and in results. A line belongs to the side that the place names. */
export interface Place extends Evidence {
	source: string;
	endLine: number;
	/** The label of the element of a board, the heading of a document, the author of a record. */
	label?: string;
}
export type CheckedEvidence = { place: Place } | { refused: string };

export type FailureReason =
	| "NOT_CAPTURED"
	| "NOT_READ"
	| "NO_ACCESS"
	| "MODEL_FAILED"
	| "TIME"
	| "BUDGET"
	| "LIMIT"
	| "WORKFLOW_FAILED";
/** `at` is a place in a file of the workflow, such as `workflow.ts:12:5`. */
export interface Failure {
	reason: FailureReason;
	message: string;
	at?: string;
}

/** One `agent()` or `workflow()` call in the journal. The server keeps one row for each key in a review and copy. */
export interface Call {
	/**
	 * SHA-256 of `input`, the workflow that calls, the branch, and how many equal inputs this branch asked before. A branch
	 * does one thing after another, so the key does not depend on who was faster. Below review.ts the branch is the slug of
	 * the practice, so it does not depend on which others are still open.
	 */
	key: string;
	/**
	 * SHA-256 of the practice's slug and what the model gets: prompt, tools, schema, model, effort. Of a workflow: slug, name
	 * and arguments. No digest of a file. Equal inputs in two tests are equal questions.
	 */
	input: string;
	/** The parent workflow’s row id from begin(). Absent when review.ts makes the call. */
	parent?: string;
	kind: "AGENT" | "WORKFLOW";
	/** A title of the frozen `meta`, at most 128 characters, so it holds no words of a person. */
	phase?: string;
	/**
	 * Digits only: `2.3` is the third item of the second `parallel` or `pipeline` of its workflow, `2.3/1.1` one inside
	 * it. Absent in line. At most 255 characters.
	 */
	branch?: string;
	label?: string;
	/** The practice that the call works for. */
	practice?: string;
	model?: ModelChoice;
	effort?: Effort;
	/** What was asked. `parts` names the work in the prompt; its text stays in the copy. */
	asked?: {
		prompt: string;
		data?: Json;
		/** `data` is the numbered items of `decideEach`, and the answer has one verdict with each number. */
		decides?: true;
		parts: readonly Part[];
	};
}
export interface BegunCall {
	id: string;
	answer?: Answered;
}
/** An answer as the server stored it, so a live and a replayed one are the same value. */
export interface Answered {
	value: Json;
	/** Patterns that searched all of the repository. */
	searched?: readonly string[];
	/** Input and output tokens of the call, for `budget.spent()`. */
	tokens: number;
}
export type CallEnd = ({ answer: Json; searched?: readonly string[] } | { failure: Failure }) & {
	/** Answers that the agent had to correct. */
	refused?: readonly { at: number; answer: Json; reason: string }[];
	/** The tool calls. `on` is a path, a pattern or a program. */
	did?: readonly { at: number; tool: string; on: string; result: "WHOLE" | "PART" | "ERROR" }[];
	/** What the agent used, stored with the answer: a live and a replayed `budget.spent()` are equal. */
	tokens?: number;
	/** Of a workflow. */
	read?: SourcesRead;
};

/** Each method can run again with the same values and then does nothing new. */
export interface Server {
	/** `POST …/review/calls`. With an answer, the call does not run. */
	begin: (call: Call) => Promise<BegunCall>;
	/** `PUT …/review/calls/{id}/start`: the call left the queue. */
	start: (id: string) => Promise<void>;
	/** `PUT …/review/calls/{id}`. Of an answer, the stored value. */
	end: (id: string, end: CallEnd) => Promise<Answered | undefined>;
	/** `PUT …/review/calls/{id}/log`: all lines of this workflow so far. */
	log: (id: string, lines: readonly { at: number; text: string }[]) => Promise<void>;
	/** `POST …/review/evidence`: rule R1, the places in the order of the values. */
	evidence: (
		practice: string,
		values: readonly EvidenceQuote[],
	) => Promise<readonly CheckedEvidence[]>;
	/**
	 * `POST …/review/results/check`: rules R2 and R3 on a result in an answer, and the search for a `missing` in the
	 * repository. All reasons in one text, or undefined. Rule R4 is only in `save`: no agent can repair it.
	 */
	check: (
		practice: string,
		result: Result,
		searched: readonly string[],
	) => Promise<string | undefined>;
	/**
	 * `PUT …/review/results/{practice}`: all four rules, then stores. A refused result becomes the failure of its
	 * practice, so this rejects only when the attempt ends.
	 */
	save: (
		practice: string,
		end: { result: Result; read: SourcesRead } | { failure: Failure },
	) => Promise<void>;
	/** `POST …/review/end`: no practice of this attempt is open. */
	finish: () => Promise<void>;
}

/** The server ended this attempt: erased, no longer allowed, cancelled, or taken by another attempt. No workflow sees it. */
export class AttemptEndedError extends Error {
	override name = "AttemptEndedError";
}
/**
 * A provider or the server stays away: calls failed, none got anything for two minutes, and no accepted call is open.
 * Silence of an accepted call is no failure within the gateway's five minutes. The attempt ends and another one goes on later. No workflow sees it.
 */
export class AwayError extends Error {
	override name = "AwayError";
	override readonly cause: "PROVIDER_UNAVAILABLE" | "SERVER_UNAVAILABLE" | "BUDGET";

	constructor(cause: AwayError["cause"], message: string = cause) {
		super(message);
		this.cause = cause;
	}
}

/** What an agent gets. The host built the prompt; the runner of the agent adds nothing to it. */
export interface AgentTask {
	/** Tool comparison in a local measurement. */
	toolSet?: "four" | "six";
	/** The row of the call. The gateway counts the model calls of the agent on it. */
	call: string;
	practice?: string;
	system: string;
	prompt: string;
	model: ModelChoice;
	/** One that the model knows, or null. */
	effort: Effort | null;
	/** The captured paths that its tools may read, or false without tools. */
	reads: { sources: readonly string[] } | false;
	/** JSON Schema of the answer tool. Without one the last text is the answer. */
	schema?: Json;
	/** Ends the agent with this answer, or gives a reason that the agent gets as an error of the tool. */
	answer: (value: Json) => Promise<{ accepted: Json } | { refused: string }>;
	/**
	 * An answer that never reached `answer`: cut off, one of several, or not an object. The host writes it into the
	 * journal with the time, beside the ones that `answer` refused.
	 */
	refuse: (refused: { answer: Json; reason: string }) => void;
	/** Runs a small program over the declared sources, in a process of its own. Text of an error has line and column. */
	run: (program: string) => Promise<{ value: Json } | { error: string }>;
	/** A grep searched all of the repository, and the agent got the whole answer. */
	searchedWhole: (pattern: string) => void;
	/** Every other tool call, for the journal. */
	did: (call: { tool: string; on: string; result: "WHOLE" | "PART" | "ERROR" }) => void;
	maxModelCalls: number;
	signal: AbortSignal;
}

/** Runs one agent to its accepted answer. Throws an Error with a {@link Failure} as its cause, or one of the two above. */
export type RunAgent = (task: AgentTask) => Promise<{ answer: Json; tokens: number }>;

/** What `runReview` in `host/review.ts` gets. It resolves when every practice has its end. AttemptEndedError and AwayError stop the attempt. */
export interface Outside {
	/** Each choice starts with an empty journal. */
	toolSet?: AgentTask["toolSet"];
	server: Server;
	runAgent: RunAgent;
	/** The folder with the captured work and its manifest. */
	folder: string;
	signal: AbortSignal;
	/** For a measurement: every ended call with its prompt, schema, answer, refused answers and tokens. */
	record?: (
		call: Call & {
			task?: Pick<AgentTask, "system" | "prompt" | "schema">;
			end: CallEnd;
			tokens: number;
		},
	) => void;
}
export type RunReview = (input: ReviewInput, outside: Outside) => Promise<void>;
