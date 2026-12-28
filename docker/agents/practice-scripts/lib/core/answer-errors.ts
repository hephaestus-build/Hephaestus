import type { z } from "zod";

/** Zod paths are relative to the branch when a union reports nested issues. */
export function answerErrors(
	issues: readonly z.core.$ZodIssue[],
	prefix: readonly PropertyKey[] = [],
): string {
	const messages = new Set<string>();
	for (const issue of issues) {
		const path = [...prefix, ...issue.path];
		if (issue.code === "invalid_union" && issue.errors.length > 0) {
			const matching = issue.errors.filter(
				(branch) => !branch.some((fault) => fault.path.length === 1 && fault.path[0] === "outcome"),
			);
			for (const branch of matching.length === 1 ? matching : issue.errors) {
				messages.add(answerErrors(branch, path));
			}
			continue;
		}
		const field = path.map(String).join(".") || "answer";
		const message = issue.message
			.replace(/^Invalid input:\s*/u, "")
			.replace(/^Invalid input$/u, "Give the value required by the schema.");
		messages.add([field, message].join(": "));
	}
	return [...messages].join("\n");
}
