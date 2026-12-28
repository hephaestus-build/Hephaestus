import type { z } from "zod";
import type { Result } from "./result.ts";
import type { AgentOptions, Budget, WorkflowInput, Check, Part, Work } from "./workflow.ts";

interface Runtime {
	agent: (
		prompt: string,
		options?: AgentOptions & {
			data?: z.output<ReturnType<typeof z.json>>;
			schema?: z.ZodType;
			check?: Check<never>;
		},
	) => Promise<unknown>;
	workflow: (
		name: string,
		input?: WorkflowInput,
		options?: Pick<AgentOptions, "label" | "phase"> & { schema?: z.ZodType },
	) => Promise<unknown>;
	failed: (label: string, error: unknown) => void;
	save: (results: readonly Result[]) => Promise<void>;
	dataBytes: number;
	workBytes: (part: Part) => number;

	log: (message: string) => void;
	budget: Budget;
	work: Work;
}

let bound: Runtime | undefined;
export function bindWorkflow(value: Runtime): void {
	if (bound !== undefined) {
		throw new Error("The workflow already has a runtime.");
	}
	bound = value;
}

export function runtime(): Runtime {
	if (bound === undefined) {
		throw new Error("This function runs inside a review.");
	}
	return bound;
}
