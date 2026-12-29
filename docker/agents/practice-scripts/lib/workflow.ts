/**
 * What `@hephaestus/workflow` gives the author of a workflow. A workflow is one file: `export const meta`, a literal, and
 * a default export, an async function. What the function returns is the result of the practice.
 */
import type { z } from "zod";

import type { Result } from "./result.ts";
import type { WorkViews } from "./work.ts";

export type Json =
	| string
	| number
	| boolean
	| null
	| readonly Json[]
	| { readonly [key: string]: Json };

/** A source that a practice can declare, such as "scm.pull-request.diff". */
export const SOURCES = [
	"scm.pull-request.core",
	"scm.pull-request.checks",
	"scm.pull-request.diff",
	"scm.pull-request.comments",
	"scm.repository.tree",
	"scm.issue.core",
	"scm.issue.comments",
	"docs.document.core",
	"slack.conversation.thread",
	"scm.linked-work-items",
	"scm.review-threads",
	"scm.general-review-comments",
	"design.work.elements",
] as const;
export type Source = (typeof SOURCES)[number];

export type ModelChoice = "quick" | "strong";
export type Effort = "low" | "medium" | "high";

/** A literal: the server reads it without running the file. */
export interface Meta {
	name: string;
	phases: readonly { title: string; detail?: string }[];
	/** Empty when the workflow is only code and calls no agent. */
	models?: readonly [];
}

/** Somebody who took part in the work and may be reviewed. The server makes the list: membership, consent, a role here. */
export interface Person {
	/** What a result and the typed records of `work` name the person by. */
	readonly id: string;
	readonly name: string;
	readonly roles: readonly Role[];
}
export const ROLES = ["AUTHOR", "REVIEWER", "ASSIGNEE", "MERGER"] as const;
export type Role = (typeof ROLES)[number];

/** One practice of the review, as the server froze it. */
export interface Practice {
	/** The only name of the practice in this review that a workflow sees: its slug. */
	readonly key: string;
	readonly name: string;
	/** Name, criteria and what the practice does not cover: only the author's words. Put it into every prompt. */
	readonly text: string;
	/** The workflow that checks it. Practices with the same name share the same files, so one call can check them together. */
	readonly workflow: string;
	/** Those who hold the role of the practice in this work. Empty for a practice about the work or the team. */
	readonly people: readonly Person[];
	readonly sources: readonly { readonly kind: Source; readonly required: boolean }[];
}

/**
 * The default export of a workflow file, and of `review.ts`. One result, or several for several practices and people. A
 * result that leaves out `practice` belongs to the only one, and one that leaves out `person` to the only one of
 * `practice.people`, or to nobody when that list is empty.
 */
export type Workflow = (input: {
	practices: readonly Practice[];
	people: readonly Person[];
	args?: Json;
}) => Promise<Result | readonly Result[]>;

export interface FeedbackReader {
	readonly id: string;
	readonly person: string;
	readonly place: "WORK" | "PAGE";
}

/** The host supplies the reader's data to the agent and keeps its answer. */
export type FeedbackWorkflow = (input: { readers: readonly FeedbackReader[] }) => Promise<void>;

export interface ReaderOptions {
	reader: string;
}

/** Captured work that fits one agent. The host adds its text to the prompt, so the host knows what an agent got. */
export interface Part {
	readonly title: string;
	readonly sources: readonly Source[];
	/** The files, or the captured texts of a work without files. */
	readonly paths: readonly string[];
	readonly characters: number;
}

export interface AgentOptions {
	label?: string;
	/** The title of a phase of `meta`. Needed when `meta` has more than one. */
	phase?: string;
	/** Default "strong". Without a quick model, the strong one serves both. */
	model?: ModelChoice;
	/** Default: what the settings chose, which is also the most. The host takes the nearest that the model knows. */
	effort?: Effort;
	/** The host adds the text with its line numbers, marked as captured work. */
	work?: Part | readonly Part[];
	/** Answers or facts sent as JSON in a marked data block. */
	data?: unknown;
	/** Default true: read, grep, find, ls and bash on all the captured work of the review. */
	tools?: boolean;
}

/** Runs on the places of the server. A reason goes back to the agent as an error of its answer tool. It can run again. */
export type Check<T> = (answer: T) => string | undefined;

/** One agent with its own context. It throws when the agent does not answer: a failure is never an empty answer. */
export interface Agent {
	<S extends z.ZodType>(prompt: string, options: ReaderOptions & { schema: S }): Promise<null>;
	(prompt: string, options?: AgentOptions): Promise<string>;
	<S extends z.ZodType>(
		prompt: string,
		options: AgentOptions & { schema: S; check?: Check<z.output<S>> },
	): Promise<z.output<S>>;
}

/** Waits for all. A branch that fails gives `null`, and the log of the workflow says why. */
export type Parallel = <T>(thunks: readonly (() => Promise<T>)[]) => Promise<(T | null)[]>;

/** Each item goes through the stages by itself, without waiting for the others. An item that fails gives `null`. */
export interface Pipeline {
	<I, A>(
		items: readonly I[],
		a: (item: I, original: I, index: number) => Promise<A>,
	): Promise<(A | null)[]>;
	<I, A, B>(
		items: readonly I[],
		a: (item: I, original: I, index: number) => Promise<A>,
		b: (previous: A, original: I, index: number) => Promise<B>,
	): Promise<(B | null)[]>;
	<I, A, B, C>(
		items: readonly I[],
		a: (item: I, original: I, index: number) => Promise<A>,
		b: (previous: A, original: I, index: number) => Promise<B>,
		c: (previous: B, original: I, index: number) => Promise<C>,
	): Promise<(C | null)[]>;
}

/**
 * Runs another workflow, one level deep. Practices and people are those of the caller, unless given. It throws when the
 * workflow fails. With a schema, it gives any JSON instead of results.
 */
export interface CallWorkflow {
	(
		name: string,
		input?: WorkflowInput,
		options?: Pick<AgentOptions, "label" | "phase">,
	): Promise<Result[]>;
	<S extends z.ZodType>(
		name: string,
		input: WorkflowInput | undefined,
		options: Pick<AgentOptions, "label" | "phase"> & { schema: S },
	): Promise<z.output<S>>;
}
export interface WorkflowInput {
	practices?: readonly Practice[];
	people?: readonly Person[];
	args?: Json;
}

/** Tokens of the whole review. The limit itself is the server's. */
export interface Budget {
	/** Null without a limit. */
	readonly total: number | null;
	/** What the answered agents of this review used so far. */
	spent: () => number;
	/** Infinity without a limit. */
	remaining: () => number;
}

/** The captured work of the review. */
export interface Work {
	readonly kind: string;
	readonly name: string;
	as: <K extends keyof WorkViews>(kind: K) => WorkViews[K];
	/**
	 * The work in parts that fit one agent: a change by file, a board by section, a document by heading, a conversation by
	 * messages. Without `sources`, it is all that the practices of this call declare, but not the repository: search that.
	 * Without any captured text, the list is empty.
	 */
	parts: (options?: {
		sources?: readonly Source[];
		files?: (path: string) => boolean;
	}) => Promise<Part[]>;
}
