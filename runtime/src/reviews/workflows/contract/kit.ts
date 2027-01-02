import type { ReadName, ReadInput } from "./work.ts";

import type { Graph } from "./graph.ts";
import type {
	Answer,
	Cause,
	Pin,
	PinnedRead,
	Question,
	Quote,
	Read,
	Reason,
	Target,
	Version,
} from "./review.ts";

export type { Writer, ReadName, ReadInput, ReadResult } from "./work.ts";
export type { Method, WorkflowData } from "./checks.ts";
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
export type Reads = { [K in ReadName]: (input: ReadInput<K>) => Promise<PinnedRead<K>> };
// One node of a design. `image` is the open that returns its picture.
export interface DesignElement {
	partKey: string;
	text: string;
	image?: ReadInput<"open">;
}
export interface Design {
	kind: "design.board" | "figma.file";
	content: DesignElement[];
}
export interface Kit extends Reads {
	// Interpret one open of content. Images and native details require their own authorized open.
	design: (result: PinnedRead<"open">["result"]) => Design | undefined;
	pin: Pin;
	targets: readonly Target[];
	// Why this run started.
	cause: Cause;
	// Another look asks one question about the pinned revision.
	question?: Question;
	answer: Schema<Answer>;
	quotes: Schema<readonly Quote[]>;
	step: <T>(
		name: string,
		options: { label: string; role?: string },
		run: () => Promise<T>,
	) => Promise<T>;
	// Keep the reads and citation corrections in the same agent session.
	agent: <T>(
		name: string,
		prompt: string,
		options: {
			role: string;
			label: string;
			schema: Schema<T>;
			target?: Target;
			evidence?: readonly Read[];
			// Continue the same step of the earlier run on this item: the step gets what it read and
			// concluded then. Without an earlier run, or when its text is gone, the step starts from zero.
			continues?: boolean;
			focus?: readonly Quote[];
			check?: (answer: T) => string | undefined;
			tools?:
				| false
				| {
						allow?: readonly ReadName[];
						maxCalls?: number;
						maxInputTokens?: number;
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
export type Workflow = (kit: Kit) => Promise<readonly Branch<Answer>[]>;
