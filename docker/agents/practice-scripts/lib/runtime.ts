import type { z } from "zod";
import type { AgentOptions, Budget, CallWorkflow, Check, Work } from "./workflow.ts";

interface Runtime {
	agent: (
		prompt: string,
		options?: AgentOptions & { schema?: z.ZodType; check?: Check<never> },
	) => Promise<unknown>;
	workflow: CallWorkflow;
	branch: () => <T>(index: number, run: () => Promise<T>) => Promise<T>;
	notRead: (error: Error) => void;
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
