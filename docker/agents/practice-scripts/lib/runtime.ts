import type { z } from "zod";
import type { ReviewCheck } from "./review-check.ts";
import type {
	AgentOptions,
	Budget,
	WorkflowInput,
	Check,
	Part,
	ReaderOptions,
	Work,
} from "./workflow.ts";

type Task = AgentOptions &
	Partial<ReaderOptions> & {
		data?: z.output<ReturnType<typeof z.json>>;
		schema?: z.ZodType;
		check?: Check<never>;
	};
type Call = Pick<AgentOptions, "label" | "phase"> & { schema?: z.ZodType };

interface Runtime {
	agent: (prompt: string, options?: Task) => Promise<unknown>;
	workflow: (name: string, input?: WorkflowInput, options?: Call) => Promise<unknown>;
	failed: (label: string, error: unknown) => void;
	save: (reviewChecks: readonly ReviewCheck[]) => Promise<void>;
	dataBytes: number;
	workBytes: (part: Part) => number;
	log: (message: string) => void;
	budget: Budget;
	work: Work;
}

export const labels = new WeakMap<Error, string>();
let bound: Runtime | undefined;
export function bindWorkflow(value: Runtime): void {
	bound = value;
}

export function runtime(): Runtime {
	if (bound === undefined) {
		throw new Error("This function runs inside a review.");
	}
	return bound;
}
