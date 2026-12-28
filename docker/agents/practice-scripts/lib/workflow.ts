/**
 * What `@hephaestus/workflow` gives the author of a workflow. A workflow is one file: `export const meta`, a literal, and
 * a default export, an async function. What the function returns is the result of the practice.
 */
import type { z } from "zod";

import type { result } from "./result.ts";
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
	"team.work.elements",
	"team.work.supporting",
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

/** One practice of the review, as the server froze it. */
export interface Practice {
	/** The only name of the practice in this review that a workflow sees: its slug. */
	readonly key: string;
	readonly name: string;
	/** Name, criteria and what the practice does not cover: only the author's words. Put it into every prompt. */
	readonly text: string;
	/**
	 * The person of the review in this work, such as the author of a pull request or a reviewer. Null for a scan. The host
	 * puts the name into the marked data of each prompt, never into the task.
	 */
	readonly person: { readonly role: string; readonly name: string } | null;
	readonly sources: readonly { readonly kind: Source; readonly required: boolean }[];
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
	/** Answers of other agents, or facts. Marked as data too, so quoted words never stand in the task. */
	data?: Json;
	/** Default true: read, grep, find and run on the captured work of the practice. What they show never counts as read. */
	tools?: boolean;
}

/** Runs on the places of the server. A reason goes back to the agent as an error of its answer tool. It can run again. */
export type Check<T> = (answer: T) => string | undefined;

/** One agent with its own context. It throws when the agent does not answer: a failure is never an empty answer. */
export interface Agent {
	(prompt: string, options?: AgentOptions): Promise<string>;
	<S extends z.ZodType>(
		prompt: string,
		options: AgentOptions & { schema: S; check?: Check<z.output<S>> },
	): Promise<z.output<S>>;
}

/**
 * Waits for all, then throws the first error. Only this and `pipeline` have agents side by side: a second call while one
 * of the same branch is open throws. Results and the first error come in the order of the items, not of the finish. Return
 * values and join them afterwards: a list outside the branch makes their order a matter of luck.
 */
export type Parallel = <T>(thunks: readonly (() => Promise<T>)[]) => Promise<T[]>;

/** Each item goes through the stages by itself. Waits for all, then throws the first error. */
export interface Pipeline {
	<I, A>(items: readonly I[], a: (item: I, original: I, index: number) => Promise<A>): Promise<A[]>;
	<I, A, B>(
		items: readonly I[],
		a: (item: I, original: I, index: number) => Promise<A>,
		b: (previous: A, original: I, index: number) => Promise<B>,
	): Promise<B[]>;
	<I, A, B, C>(
		items: readonly I[],
		a: (item: I, original: I, index: number) => Promise<A>,
		b: (previous: A, original: I, index: number) => Promise<B>,
		c: (previous: B, original: I, index: number) => Promise<C>,
	): Promise<C[]>;
}

/**
 * Runs a workflow of the same version, one level deep, with the practice, sources, rights and limits of the caller. It
 * runs in the process of the caller: in a second one, all callers could hold every place and wait for each other.
 */
export type CallWorkflow = <S extends z.ZodType = typeof result>(
	name: string,
	args?: Json,
	options?: Pick<AgentOptions, "label" | "phase"> & { schema?: S },
) => Promise<z.output<S>>;

/**
 * Asks about numbered items and gives each back with its one verdict: none is lost, doubled or merged. Without items, no
 * agent runs. Items that do not fit one prompt go to several agents.
 */
export type DecideEach = <T extends Json, S extends z.ZodType>(
	prompt: string,
	items: readonly T[],
	options: AgentOptions & { schema: S },
) => Promise<{ item: T; verdict: z.output<S> }[]>;

/** Splits items so that each group fits, as `data`, the request that is really sent. */
export type Batches = <T extends Json>(
	items: readonly T[],
	beside: { prompt: string; schema?: z.ZodType; work?: Part | readonly Part[] },
) => T[][];

/** Tokens to plan with. The numbers do not depend on which agent was faster. */
export interface Budget {
	/** The frozen share of this practice. Null without a limit. The limit itself is the server's. */
	readonly total: number | null;
	/**
	 * What the answered agents used that this branch has waited for: its own, those before the branch began, and those of
	 * each `parallel` and called workflow that it joined.
	 */
	spent: () => number;
	/** Infinity without a limit. */
	remaining: () => number;
}

/** The captured work, only from the sources that the practice declares. */
export interface Work {
	readonly kind: string;
	readonly name: string;
	as: <K extends keyof WorkViews>(kind: K) => WorkViews[K];
	/**
	 * The work in parts that fit one agent: a change by file, a board by section, a document by heading, a conversation by
	 * messages. Without `sources`, it is all that the practice reads, but not the repository: search that. What `files`
	 * leaves out stands beside the result. Without any captured text, the list is empty.
	 */
	parts: (options?: {
		sources?: readonly Source[];
		files?: (path: string) => boolean;
	}) => Promise<Part[]>;
}
