/**
 * What `@hephaestus/workflow` gives the author of a workflow. A workflow is one file: `export const meta`, a literal, and
 * a default export, an async function. What the function returns is the result of the practice.
 */
import type { z } from "zod";
import type { WorkViews } from "./work.ts";

export type Json =
	| string
	| number
	| boolean
	| null
	| readonly Json[]
	| { readonly [key: string]: Json };

export type ModelChoice = "quick" | "strong";
export type Effort = "low" | "medium" | "high";

/** A literal: the server reads it without running the file. */
export interface Meta {
	name: string;
	description?: string;
	phases: readonly { title: string; detail?: string }[];
	/** The models that `agent()` may ask for, also in the workflows that this one calls. Default `["strong"]`. */
	models?: readonly ModelChoice[];
}

/** One practice of the review, as the server froze it. */
export interface Practice {
	/** The only name of the practice in this review that a workflow sees. */
	readonly key: string;
	readonly slug: string;
	readonly name: string;
	/** What the practice asks, in the words of its author. */
	readonly criteria: string;
	/** What the practice says it cannot judge. */
	readonly limits: readonly string[];
	/** The person of the review in this work, such as the author of a pull request or a reviewer. Null for a scan. */
	readonly about: { readonly role: string; readonly name: string } | null;
	/** The name for `workflow()`: "default", or the practice's own. */
	readonly workflow: string;
}

/** Captured work that fits one agent. The host adds its text to the prompt, so the host knows what an agent got. */
export interface Part {
	readonly id: string;
	readonly title: string;
	readonly sources: readonly string[];
	readonly characters: number;
}

export interface AgentOptions {
	label?: string;
	/** The title of a phase of `meta`. Default: the phase that `phase()` started last. */
	phase?: string;
	model?: ModelChoice;
	effort?: Effort;
	/** The host adds the text with its line numbers, marked as captured work. */
	work?: Part | readonly Part[];
	/** Answers of other agents, or facts. Marked as data too, so quoted words never stand in the task. */
	data?: Json;
	/** Default true: the agent can read and search the captured work of the practice. */
	tools?: boolean;
}

/** A reason goes back to the agent as an error of its answer tool. It must not change anything: it can run again. */
export type Check<T> = (answer: T) => string | undefined | Promise<string | undefined>;

/** One agent with its own context. It throws when the agent does not answer: a failure is never an empty answer. */
export interface Agent {
	(prompt: string, options?: AgentOptions): Promise<string>;
	<S extends z.ZodType>(
		prompt: string,
		options: AgentOptions & { schema: S; check?: Check<z.output<S>> },
	): Promise<z.output<S>>;
}

/** Waits for all, then throws the first error. */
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

/** Runs a workflow in the same package, in its own process. */
export type CallWorkflow = <T = unknown>(name: string, args?: Json) => Promise<T>;

export interface Budget {
	/** Tokens. Null without a limit. The server holds the limit; this only shows it. */
	readonly total: number | null;
	spent: () => number;
	remaining: () => number;
}

/** The captured work, only from the sources that the practice declares. */
export interface Work {
	readonly kind: string;
	readonly name: string;
	as: <K extends keyof WorkViews>(kind: K) => WorkViews[K];
	/**
	 * The work in parts that fit one agent: a change by file, a board by section, a document by heading, a conversation by
	 * messages. Without `sources`, it is all that the practice reads, but not the repository: search that. `atMost` leaves the rest out, and says so in the log: the practice can then not be met.
	 */
	parts: (options?: { sources?: readonly string[]; atMost?: number }) => Promise<Part[]>;
}
