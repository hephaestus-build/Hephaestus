import type { Coverage, Detail, Reason, Ref, Version } from "./review.ts";
import type { ReadName } from "./work.ts";

export type Operation =
	| "step"
	| ReadName
	| "agent"
	| "each"
	| "parallel"
	| "pipeline"
	| "child"
	| "log"
	| "waitFor"
	| "sources"
	| "subjects"
	| "check"
	| "finding";
export type Node = { line: number; body: readonly Node[] } & (
	| { kind: Exclude<Operation, "check">; id: string; label: string; role?: string }
	| {
			kind: "check";
			id: string;
			label: string;
			role?: string;
			criteria: readonly string[];
			by: "MODEL" | "RULE" | "TOOL";
			/** One more call tries to refute every answer. */
			secondLook: boolean;
	  }
	| { kind: "branch" | "loop" | "helper"; label: string; otherwise?: readonly Node[] }
);
export interface Graph {
	name: string;
	version: Version;
	inputs: readonly string[];
	roles: Record<
		string,
		{ kind: "language" | "decision" | "embedding" | "reranking"; required: boolean }
	>;
	sequence: readonly Node[];
}
export type Progress = {
	operation?: Operation | "begin" | "finish" | "fail" | "expected" | "wait" | "group";
	calls?: readonly string[];
	node: string;
	path: readonly string[];
	attempt: number;
	at: string;
	counts?: {
		expected: number;
		finished: number;
		failed: number;
		canceled: number;
		blocked: number;
	};
	childRun?: string;
	detail?: Ref;
} & (
	| { state: "queued" | "running" | "finished" }
	| { state: "waiting"; why: string; until?: string }
	| { state: "failed" | "canceled" | "blocked"; reason: Reason }
	| { state: "notTaken"; decision: string }
	| { state: "reused"; sourceRun: string; sourcePath: readonly string[] }
);
export interface Trace {
	input: Detail<Ref>;
	output: Detail<Ref>;
	evidence: readonly Ref[];
	coverage: readonly Coverage[];
	cost: { state: "known"; usd: string } | { state: "unknown" };
	timeMs: { waiting: number; reading: number; model: number; retry: number; elapsed: number };
	calls: readonly string[];
}
export type RunEvent = { run: string; position: number } & (
	| { kind: "expected"; path: readonly string[]; ids: readonly string[] }
	| { kind: "progress"; progress: Progress }
	| { kind: "end"; state: "finished" | "failed" | "canceled"; reason?: Reason }
);
