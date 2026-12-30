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
]);
export interface RunNode {
	kind: z.infer<typeof operation> | "branch" | "loop" | "helper";
	id?: string;
	label: string;
	body: RunNode[];
	otherwise?: RunNode[];
}
const runNode: z.ZodType<RunNode> = z.lazy(() =>
	z.object({
		kind: z.union([operation, z.enum(["branch", "loop", "helper"])]),
		id: z.string().optional(),
		label: z.string(),
		body: z.array(runNode),
		otherwise: z.array(runNode).optional(),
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
export function stepName(step: RunNode) {
	if (step.id === "targets" && step.kind === "each") {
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
	stages?: string[];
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
	if (closure === "result" || closure === "checked") {
		return span?.state === "reused" ? "reused" : "finished";
	}
	// A finished or failed step does not end the check. Only its recorded closure does.
	if (closure === "open" && (span?.state === "finished" || span?.state === "failed")) {
		return "running";
	}
	return span?.state;
}
export function practiceOrder(practice: PracticeRun) {
	const state = practice.state ?? practice.span?.state;
	if (state === "failed") {
		return 0;
	}
	if (state === "running" || state === "waiting") {
		return 1;
	}
	if (practice.outcome === "NOT_MET") {
		return 2;
	}
	return practice.outcome === "DOES_NOT_APPLY" ? 4 : 3;
}
export function comparePractices(a: PracticeRun, b: PracticeRun) {
	return practiceOrder(a) - practiceOrder(b);
}
export function interval(span: WorkSpan, axis: { start: number; end: number }) {
	const duration = axis.end - axis.start;
	const end = span.end ?? axis.end;
	if (duration <= 0 || end < span.start || span.start < axis.start || end > axis.end) {
		return;
	}
	return {
		left: `${((span.start - axis.start) * 100) / duration}%`,
		width: `${((end - span.start) * 100) / duration}%`,
	};
}
