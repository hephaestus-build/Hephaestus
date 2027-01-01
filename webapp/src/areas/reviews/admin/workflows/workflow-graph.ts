import { z } from "zod";
import type { Outcome } from "@/components/practice-vocabulary/outcome-defs";

const operation = z.enum([
	"step",
	"read",
	"agent",
	"each",
	"parallel",
	"pipeline",
	"child",
	"log",
	"waitFor",
	"sources",
	"subjects",
]);
const evaluator = z.enum(["MODEL", "RULE", "TOOL"]);
export interface RunNode {
	kind: z.infer<typeof operation> | "check" | "branch" | "loop" | "helper";
	id?: string;
	label: string;
	body: RunNode[];
	otherwise?: RunNode[];
	/** Of a check: the keys of the criteria that it answers, and who answers them. */
	criteria?: string[];
	by?: z.infer<typeof evaluator>;
	/** Of a check by a model: one more call tries to refute the answers that read as needs work. */
	secondLook?: boolean;
}
const runNode: z.ZodType<RunNode> = z.lazy(() =>
	z.object({
		kind: z.union([operation, z.enum(["check", "branch", "loop", "helper"])]),
		id: z.string().optional(),
		label: z.string(),
		body: z.array(runNode),
		otherwise: z.array(runNode).optional(),
		criteria: z.array(z.string()).optional(),
		by: evaluator.optional(),
		secondLook: z.boolean().optional(),
	}),
);
export const runGraph = z.object({ name: z.string(), sequence: z.array(runNode) });
export interface WorkflowNode extends RunNode {
	line: number;
	body: WorkflowNode[];
	otherwise?: WorkflowNode[];
}
const publishedNode: z.ZodType<WorkflowNode> = z.lazy(() =>
	z
		.object({
			line: z.number().int().positive(),
			label: z.string(),
			body: z.array(publishedNode),
		})
		.and(
			z.union([
				z.object({ kind: operation, id: z.string().min(1) }),
				z.object({
					kind: z.literal("check"),
					id: z.string().min(1),
					criteria: z.array(z.string()).min(1),
					by: evaluator,
					secondLook: z.boolean(),
				}),
				z.object({
					kind: z.enum(["branch", "loop", "helper"]),
					otherwise: z.array(publishedNode).optional(),
				}),
			]),
		),
);
export const workflowGraph = z.object({
	name: z.string(),
	inputs: z.array(z.string()),
	sequence: z.array(publishedNode),
});
export type WorkflowGraph = z.infer<typeof workflowGraph>;

export function findStep<T extends RunNode & { body: T[]; otherwise?: T[] }>(
	nodes: T[],
	id: string,
): T | undefined {
	for (const node of nodes) {
		if (node.id === id) {
			return node;
		}
		const child = findStep(node.body, id) ?? findStep(node.otherwise ?? [], id);
		if (child) {
			return child;
		}
	}
	return undefined;
}
/** The step in which a workflow checks its practices. */
export const CHECKS_STEP = "targets";

export function stepName(step: RunNode) {
	if (step.id === CHECKS_STEP && step.kind === "each") {
		return "Check practices";
	}
	if (step.id === "source" && step.kind === "read") {
		return "Read sources";
	}
	if (step.kind === "loop") {
		return "Repeat while needed";
	}
	if (step.kind === "branch") {
		return "Choose while running";
	}
	return step.label;
}
/** An author who gives no label leaves only the identifier in the code. */
export function namedStep(step: RunNode) {
	const name = stepName(step);
	return name === step.id ? undefined : name;
}
export interface WorkSpan {
	work?: { start: number; end: number }[];
	start: number;
	end?: number;
	state: string;
}
export interface PracticeRun {
	parts?: number;
	/** Parts that ended without an answer. */
	unanswered?: number;
	id: string;
	name: string;
	outcome?: Outcome;
	reason?: string;
	span?: WorkSpan;
	state?: string;
}
export function practiceState(closure: string, span?: WorkSpan) {
	if (closure === "unchecked" || closure === "partial") {
		return "failed";
	}
	if (closure === "check" || closure === "checked") {
		return span?.state === "reused" ? "reused" : "finished";
	}
	// A finished or failed step does not end the check. Only its recorded closure does.
	if (closure === "open" && (span?.state === "finished" || span?.state === "failed")) {
		return "running";
	}
	return span?.state;
}
