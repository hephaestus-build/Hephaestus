/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
/* oxlint-disable eslint/max-classes-per-file -- Both terminal errors belong to the host contract. */
import type { Evidence, EvidenceQuote, Result } from "../lib/result.ts";
/**
 * What the host of the workflows needs from outside: a server and agents. The review sandbox gives it the gateway of the
 * server and Pi sessions. A measurement gives it a folder and any function that calls a model.
 */
import type {
	Effort,
	FeedbackReader,
	Json,
	ModelChoice,
	Part,
	Person,
	Practice,
	Source,
} from "../lib/workflow.ts";

/** `review.json` in the input folder of the sandbox, written by the server for each attempt. */
export interface ReviewInput {
	kind: string;
	name: string;
	/** The frozen record of the reviewed item. */
	item: Json;
	scope: "ITEM" | "SCAN";
	/** A test of a version: the types of its files are checked before any agent runs. */
	trial: boolean;
	/** The practices that are still open. One with a required source that was not captured is not here. */
	practices: readonly Practice[];
	people: readonly ReviewPerson[];
	/** The files of each workflow by `practice.workflow`, plus "default". They are frozen with the review. */
	workflows: Readonly<Record<string, WorkflowPackage>>;
	/** The `review.ts` of this review as `workflow.ts`: the shipped one or the one of the workspace. Frozen with the review. */
	review: WorkflowPackage;
	feedback: {
		enabled: boolean;
		measuring: boolean;
		code: string;
		style: string;
		work: string;
		page: string;
	};
	/** Epoch milliseconds. */
	deadline: number;
	/** Without a quick model, the strong one serves both. */
	models: { strong: ReviewModel; quick: ReviewModel | null };
	/** Tokens for the whole review, or null without a limit. The same in each attempt. */
	budget: number | null;
	limits: {
		agentsAtOnce: number;
		/** Agents in one review: the backstop against a loop without an end. */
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

export interface ReviewPerson extends Person {
	/**
	 * How the captured records name the person: account ids first, then logins, never a display name. The host puts
	 * `person.id` into the typed records by these. No author sees them.
	 */
	identities: readonly string[];
}

export interface WorkflowPackage {
	/** The SHA-256 of the files. */
	digest: string;
	/** By path in the package. `workflow.ts` is the entry. */
	files: Readonly<Record<string, string>>;
}

/** What happened beside the results of one workflow call. People read it, and no outcome depends on it. */
export interface Facts {
	/**
	 * For each source: "38 of 40". The unit is that of the source, such as files or messages. Read means that its text stood
	 * in the prompt of an agent that answered, that the program took it, or that a tool call of an agent named its path. A
	 * search that only listed it does not count.
	 */
	read: readonly {
		source: Source;
		read: number;
		of: number;
		/** The names of what was not read, at most 200. */
		missed?: readonly string[];
	}[];
	agents: { asked: number; failed: number };
	/** What the capture lacks, such as "12 pictures". */
	notCaptured: readonly string[];
}

/** The exact place of an evidence value, the same form in the journal and in results. */
export interface Place extends Evidence {
	source: Source;
	/** With `change: "removed"`, lines count in the old file. */
	endLine: number;
	/** The label of the element of a board, the heading of a document, the author of a record. */
	label?: string;
}
/** `refused` says that the quote was not found and gives the nearest text. */
export type CheckedEvidence = { place: Place } | { refused: string };

/** A result as `save` sends it: whose it is always stands in it. */
export type SavedResult = Result & { practice: string; person: string | null };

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
	/**
	 * SHA-256 of the key of the parent, what is asked, and how often the same was asked there before. Of an agent, what is
	 * asked is all that the model gets: prompt, tools, schema, model, effort. Of a workflow: name, practices, people and
	 * arguments. Two equal questions side by side can swap their keys, which changes nothing.
	 */
	key: string;
	/** The row id of the workflow that calls. Absent when `review.ts` makes the call. */
	parent?: string;
	/** The person and destination for a feedback call. The server resolves this entry. */
	reader?: string;
	kind: "AGENT" | "WORKFLOW";
	/** A title of the frozen `meta`, at most 128 characters, so it holds no words of a person. */
	phase?: string;
	label?: string;
	model?: ModelChoice;
	effort?: Effort;
	/** `parts` names the work in the prompt; its text stays in the copy. */
	asked:
		| { prompt: string; data?: Json; parts: readonly Part[] }
		| { workflow: string; practices: readonly string[]; people: readonly string[]; args?: Json };
}
export interface BegunCall {
	id: string;
	answer?: Answered;
}
/** An answer as the server stored it, so a live and a replayed one are the same value. */
export interface Answered {
	value: Json;
	/** Input and output tokens of the call, for `budget.spent()`. */
	tokens: number;
	/** Of an agent: its tool calls as stored, so a replayed one counts as read what it opened. */
	did?: CallEnd["did"];
	/** Of a workflow: what it stored at its end, so a replayed one saves its results with the same facts. */
	facts?: Facts;
}
export type CallEnd = ({ answer: Json } | { failure: Failure }) & {
	/** Answers that the agent had to correct. */
	refused?: readonly { at: number; answer: Json; reason: string }[];
	/** The tool calls. `on` is a path, a pattern or a command. */
	did?: readonly { at: number; tool: string; on: string; failed?: true }[];
	/** What the agent used, stored with the answer: a live and a replayed `budget.spent()` are equal. */
	tokens?: number;
	/** Of a workflow. */
	facts?: Facts;
};

export interface Reader extends FeedbackReader {
	readonly earlier?: readonly Json[];
	readonly results: readonly Json[];
	readonly said: readonly { at: string; text: string }[];
}

export type FeedbackEnd =
	| { pieces: readonly { reader: string; answer: Json }[] }
	| { failure: Failure };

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
	/** `POST …/review/evidence` with `{ call, values }`: the places in the order of the values. */
	evidence: (call: string, values: readonly EvidenceQuote[]) => Promise<readonly CheckedEvidence[]>;
	/**
	 * `PUT …/review/results/{practice}`: ends the practice with its results or a failed workflow step. If the journal refuses the step, send only the reason code. A repeated
	 * save of the same results does nothing, another one is refused (409). A refused value (422) gives the reason.
	 */
	save: (
		practice: string,
		end:
			| { results: readonly SavedResult[]; facts: Facts }
			| { failedStepId: string }
			| { unrecordedFailure: FailureReason },
	) => Promise<void>;
	readers: () => Promise<readonly Reader[]>;
	checkFeedback: (reader: string, answer: Json) => Promise<string | undefined>;
	feedback: (end: FeedbackEnd) => Promise<void>;
	/** `POST …/review/end`: every practice of this attempt has its end. */
	finish: () => Promise<void>;
}

/** The journal has no room for a new call. The attempt can still save results. */
export class JournalFullError extends Error {
	override name = "JournalFullError";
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
	/** The row of the call. The gateway counts the model calls of the agent on it. */
	call: string;
	system: string;
	prompt: string;
	model: ModelChoice;
	/** One that the model knows, or null. */
	effort: Effort | null;
	/** Read, grep, find, ls and bash over the folder with the captured work. */
	tools: boolean;
	/** JSON Schema of the answer tool. Without one the last text is the answer. */
	schema?: Json;
	/** Ends the agent with this answer, or gives a reason that the agent gets as an error of the tool. */
	answer: (value: Json) => Promise<{ accepted: Json } | { refused: string }>;
	/**
	 * An answer that never reached `answer`: cut off, one of several, or not an object. The host writes it into the
	 * journal with the time, beside the ones that `answer` refused.
	 */
	refuse: (refused: { answer: Json; reason: string }) => void;
	/** Every tool call, for the journal. */
	did: (call: { tool: string; on: string; failed?: true }) => void;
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
	/** For a local run: every ended call with its prompt, schema, answer, refused answers and tokens. */
	record?: (
		call: Call & {
			task?: Pick<AgentTask, "system" | "prompt" | "schema">;
			end: CallEnd;
			tokens: number;
		},
	) => void;
}
export type RunReview = (input: ReviewInput, outside: Outside) => Promise<void>;
