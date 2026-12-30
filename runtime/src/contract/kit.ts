import type { Graph } from "./graph.ts";
import type { Answer, Pin, Query, Quote, Read, Reason, Target, Version } from "./review.ts";

export type * from "./review.ts";
export type Meta = Pick<Graph, "name" | "inputs" | "roles">;
export type Branch<T> =
	| { id: string; ok: true; value: T }
	| { id: string; ok: false; reason: Reason };
export interface Schema<T> {
	jsonSchema: object;
	parse: (value: unknown) => T;
}
interface Item {
	id: string;
}
type Each = <I extends Item, T>(
	name: string,
	items: readonly I[],
	body: (item: I) => Promise<T>,
) => Promise<readonly Branch<T>[]>;
export interface Kit {
	pin: Pin;
	targets: readonly Target[];
	answer: Schema<Answer>;
	quotes: Schema<readonly Quote[]>;
	step: <T>(
		name: string,
		options: { label: string; role?: string },
		run: () => Promise<T>,
	) => Promise<T>;
	read: (name: string, query: Query) => Promise<Read>;
	// Each investigation can read, save cited notes and release old pages within its own limit.
	agent: <T>(
		name: string,
		prompt: string,
		options: {
			role: string;
			label: string;
			schema: Schema<T>;
			target?: Target;
			evidence?: readonly Read[];
			focus?: readonly Quote[];
			check?: (answer: T) => string | undefined;
			tools?:
				| false
				| {
						allow?: readonly Query["op"][];
						maxCalls: number;
						maxInputTokens: number;
						maxContextTokens?: number;
				  };
		},
	) => Promise<T>;
	each: Each;
	parallel: Each;
	pipeline: <I extends Item, T, U>(
		name: string,
		items: readonly I[],
		first: (item: I) => Promise<T>,
		next: (value: T, item: I) => Promise<U>,
	) => Promise<readonly Branch<U>[]>;
	child: <T>(name: string, version: Version, input: unknown, output: Schema<T>) => Promise<T>;
	log: (name: string, text: string) => void;
	waitFor: (
		name: string,
		event: { thread: string; author: string; withinMs: number },
	) => Promise<{ kind: "reply" | "revision"; pin: Pin } | { kind: "timeout" }>;
}
export interface Investigation {
	read: (query: Query) => Promise<Read>;
	note: (statement: string, quotes: readonly [Quote, ...Quote[]]) => Promise<string>;
	drop: (receipts: readonly string[]) => Promise<void>;
}
export type Workflow = (kit: Kit) => Promise<readonly Branch<Answer>[]>;
