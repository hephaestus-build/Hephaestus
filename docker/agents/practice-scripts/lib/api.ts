/**
 * The public script API, as `@hephaestus/practice-scripts`. What this file exports is a promise that
 * holds for a major version; see the runner guide before adding to it. Everything else is private.
 */
import type { ScriptDefinition } from "./core/practice-script.ts";
import type { WorkflowDefinition, WorkflowProgram } from "./core/workflow.ts";

export { listWithin } from "./core/bounded-text.ts";
export { UnratedError } from "./core/practice-script.ts";
export type { Assignment } from "./core/ipc.ts";
export type { WorkflowContext, WorkflowDefinition } from "./core/workflow.ts";
export type {
	Candidate,
	Citation,
	EvidenceLocation,
	Facts,
	Omission,
	Outcome,
	PreparedContext,
	Problem,
	ReviewLead,
	ReviewOptions,
	ScriptContext as PracticeScriptContext,
	ScriptDefinition as PracticeScriptDefinition,
	Severity,
	UnratedReason,
} from "./core/practice-script.ts";

/** The script of a practice: the default export of its file. */
export const definePracticeScript = (definition: ScriptDefinition): ScriptDefinition => definition;

/** The program of a workflow package: the default export of its `workflow.ts`. */
export const defineWorkflow = (run: WorkflowProgram): WorkflowDefinition => ({ workflow: run });
