import { z } from "zod";
import type { WorkflowSetup } from "@/areas/learning/catalog/adoption/admin/WorkspacePracticeWorkflow";
import { formatNumber } from "@/lib/numbers";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";

const folderProblem = z.object({
	path: z.string().optional(),
	file: z.string().optional(),
	line: z.number().optional(),
	column: z.number().optional(),
	message: z.string(),
});
const conflict = z.object({
	practiceSlug: z.string(),
	by: z.object({ displayName: z.string().optional() }).nullish(),
	currentVersionId: z.string().optional(),
	changed: z
		.array(
			z.object({ field: z.string(), before: z.string().nullish(), after: z.string().nullish() }),
		)
		.catch([]),
});
const details = z.object({
	practiceSlug: z.string().optional(),
	problems: z.array(folderProblem).catch([]),
	errors: z.record(z.string(), z.array(z.string())).catch({}),
	conflicts: z.array(conflict).catch([]),
	largestFiles: z.array(z.object({ path: z.string(), sizeBytes: z.number() })).catch([]),
});

export function folderRefusal(problem: unknown, exists = false) {
	if (exists || details.safeParse(problem).data?.errors.expectedVersionId) {
		return "A practice or draft already has this identifier. Rename the folder to create a new practice.";
	}
	return workflowRefusal(problem)?.detail;
}

/** Another draft of the workflow would be replaced. A changed practice names itself in the conflicts. */
export function hasNewerWorkflowDraft(problem: unknown) {
	return (
		problemStatusOf(problem) === 409 && details.safeParse(problem).data?.conflicts.length === 0
	);
}

export function workflowRefusal(
	problem: unknown,
	onRefresh?: () => void,
): WorkflowSetup["refusal"] {
	if (problem == null) {
		return;
	}
	const status = problemStatusOf(problem);
	const extra = details.safeParse(problem).data;
	const message = problemDetailOf(problem);
	const messages = new Set([
		extra?.practiceSlug === undefined ? message : `${extra.practiceSlug} · ${message}`,
	]);
	for (const [field, errors] of Object.entries(extra?.errors ?? {})) {
		for (const error of errors) {
			if (error !== message) {
				messages.add(`${field}: ${error}`);
			}
		}
	}
	for (const { file, path, line, column, message: issue } of extra?.problems ?? []) {
		const location = [path ?? file, line, column].filter((value) => value !== undefined).join(":");
		messages.add(location ? `${location}: ${issue}` : issue);
	}
	for (const { path, sizeBytes } of extra?.largestFiles ?? []) {
		messages.add(`${path}: ${formatNumber(sizeBytes)} bytes`);
	}
	const detail = [...messages].join("\n");
	if (!onRefresh || (status !== 409 && status !== 412)) {
		return { detail };
	}
	const changes = extra?.conflicts.flatMap(({ practiceSlug, by, currentVersionId, changed }) => {
		const who = by?.displayName;
		const version =
			currentVersionId === undefined ? "" : ` · Current version ID ${currentVersionId}`;
		const author = who === undefined ? "" : ` · Saved by ${who}`;
		const info = practiceSlug + version + author;
		return changed.length === 0
			? [info]
			: changed.map(
					({ field, before, after }) =>
						`${info} · ${field}: ${before ?? "None"} → ${after ?? "None"}`,
				);
	});
	return {
		detail,
		stale: {
			onRefresh,
			difference:
				changes && changes.length > 0
					? changes.join("\n")
					: "Refresh the preview before you try again.",
		},
	};
}
