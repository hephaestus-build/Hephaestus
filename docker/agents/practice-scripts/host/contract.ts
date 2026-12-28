/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
/* oxlint-disable eslint/max-classes-per-file -- Both terminal errors belong to the host contract. */
import type { Evidence, Result } from "../lib/result.ts";
/**
 * What the host of the workflows needs from outside: a server and agents. The review sandbox gives it the gateway of the
 * server and Pi sessions. A measurement gives it a folder and any function that calls a model.
 */
import type { Effort, Json, ModelChoice, Practice } from "../lib/workflow.ts";

/** `review.json` in the input folder of the sandbox, written by the server for each attempt. */
export interface ReviewInput {
	kind: string;
	name: string;
	/** The frozen record of the reviewed item. */
	item: Json;
	scope: "ITEM" | "SCAN";
	/** The practices that have no result yet. */
	practices: readonly ReviewPractice[];
	/** The files of each workflow, by the practice workflow name, plus the default. They are frozen with the review. */
	workflows: Readonly<Record<string, WorkflowPackage>>;
	/** The shipped review.ts as workflow.ts, frozen with the review. */
	review: WorkflowPackage;
	/** Epoch milliseconds. */
	deadline: number;
	/** Tokens, null without a limit. */
	budget: number | null;
	limits: {
		agentsAtOnce: number;
		calls: number;
		modelCallsOfAgent: number;
		answerBytes: number;
		contextTokens: number;
	};
}

export interface ReviewPractice extends Practice {
	/** The sources that the practice may read. `required` ones must be read whole before "met" or "missing". */
	sources: readonly { kind: string; required: boolean }[];
	models: readonly ModelChoice[];
}

export interface WorkflowPackage {
	/** The SHA-256 of the files. */
	digest: string;
	/** By path in the package. `workflow.ts` is the entry. */
	files: Readonly<Record<string, string>>;
}

/**
 * What the host saw an agent that answered, a search or the program read. No workflow and no model reports it. WHOLE is
 * all that was captured: what the capture lacks is no fault of a reader, and the prompt names it.
 */
export type SourcesRead = Readonly<Record<string, "WHOLE" | "PART" | "NONE">>;

/** The exact place of an evidence value. A line belongs to the side that the place names. */
export interface Place extends Evidence {
	source: string;
	line: number;
	endLine: number;
	/** The label of the element of a board, the heading of a document, the author of a record. */
	label?: string;
}
export type CheckedEvidence = { place: Place } | { refused: string };

export type FailureReason =
	| "NOT_CAPTURED"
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
	key: string;
	/** The parent workflow’s row id from begin(). Absent when review.ts makes the call. */
	parent?: string;
	kind: "AGENT" | "WORKFLOW";
	/** A title of `meta`, so it holds no words of a person. */
	phase?: string;
	label?: string;
	/** The practice that the call works for. */
	practice?: string;
	model?: ModelChoice;
}
export interface BegunCall {
	id: string;
	answer?: { value: Json; searched?: readonly string[] };
}
export type CallEnd = ({ answer: Json; searched?: readonly string[] } | { failure: Failure }) & {
	/** Answers that the agent had to correct. */
	refused?: readonly { answer: Json; reason: string }[];
};

/** Each method can run again with the same values and then does nothing new. */
export interface Server {
	/** `POST …/review/calls`. With an answer, the call does not run. */
	begin: (call: Call) => Promise<BegunCall>;
	/** `PUT …/review/calls/{id}`. */
	end: (id: string, end: CallEnd) => Promise<void>;
	/** `PUT …/review/calls/{id}/log`: all lines of this workflow so far. */
	log: (id: string, lines: readonly string[]) => Promise<void>;
	/** `POST …/review/evidence`: the places in the order of the values. */
	evidence: (practice: string, values: readonly Evidence[]) => Promise<readonly CheckedEvidence[]>;
	/** `POST …/review/results/check`: why the result may not be kept, all reasons in one text, or undefined. */
	check: (practice: string, result: Result, read: SourcesRead) => Promise<string | undefined>;
	/** `PUT …/review/results/{practice}`: checks again and stores. */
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
/** A provider or the server stays away. The attempt ends and another one goes on later. No workflow sees it. */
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
	/** The row of the call. The gateway counts the model calls of the agent on it. */
	call: string;
	practice?: string;
	system: string;
	prompt: string;
	model: ModelChoice;
	effort: Effort;
	/** The captured paths that its tools may read, or false without tools. */
	reads: { sources: readonly string[] } | false;
	/** JSON Schema of the answer tool. Without one the last text is the answer. */
	schema?: Json;
	/** Ends the agent with this answer, or gives a reason that the agent gets as an error of the tool. */
	answer: (value: Json) => Promise<{ accepted: Json } | { refused: string }>;
	/** The agent searched all captured files of a source, and got the whole answer. */
	searchedWhole: (source: string) => void;
	maxModelCalls: number;
	signal: AbortSignal;
}

/** Runs one agent to its accepted answer. Throws an Error with a {@link Failure} as its cause, or one of the two above. */
export type RunAgent = (task: AgentTask) => Promise<{ answer: Json; tokens: number }>;

/** What `runReview` in `host/review.ts` gets. It resolves when every practice has its end. AttemptEndedError and AwayError stop the attempt. */
export interface Outside {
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
