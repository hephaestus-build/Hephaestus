/**
 * The public API of workflow packages, as `@hephaestus/practice-scripts`. What this file exports is a promise that
 * holds for a major version; see the runner guide before adding to it. Everything else is private.
 */
import type { WorkflowDefinition, WorkflowProgram } from "./core/workflow.ts";

export { listWithin } from "./core/bounded-text.ts";
export { UnratedError } from "./core/practice-script.ts";
export type { Assignment } from "./core/ipc.ts";
export type { WorkflowContext, WorkflowDefinition } from "./core/workflow.ts";
export type {
	Candidate,
	SessionCandidate,
	Reason,
	Citation,
	EvidenceLocation,
	Facts,
	Omission,
	Outcome,
	PreparedContext,
	Problem,
	ReviewLead,
	ReviewOptions,
	Severity,
	UnratedReason,
} from "./core/practice-script.ts";

/** The program of a workflow package: the default export of its `workflow.ts`. */
export const defineWorkflow = (run: WorkflowProgram): WorkflowDefinition => ({ workflow: run });
