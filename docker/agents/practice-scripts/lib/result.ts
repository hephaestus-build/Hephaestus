/** What an agent and a workflow answer about the captured work. The server checks each value of it again. */
import { z } from "zod";

const words = z.string().trim().min(1);

/**
 * A place in the captured work, as a model writes it. The server looks for the quote and returns the exact place.
 * In any schema, an object with a `path` and a `quote` is evidence.
 */
export const evidence = z.strictObject({
	path: words.describe("The path of the text, as the work or a tool names it"),
	line: z.int().positive().optional().describe("The number of the first line of the quote"),
	quote: words.describe("Copied exactly. One element of a board for each quote"),
	removed: z.literal(true).optional().describe("The change removes this line"),
});
export type Evidence = z.infer<typeof evidence>;

export const SEVERITIES = ["CRITICAL", "MAJOR", "MINOR", "TRIVIAL"] as const;

export const problem = z.strictObject({
	what: words.describe("What is seen, in one sentence"),
	why: words.describe("Why it matters here"),
	severity: z.enum(SEVERITIES),
	evidence: z.array(evidence).min(1),
	missing: words
		.optional()
		.describe("What is not there, if the problem is that something is missing"),
	next: words.optional().describe("One step that a person can do now"),
});
export type Problem = z.infer<typeof problem>;

const reason = words.describe("Why this outcome, in one or two sentences");

/** The result of one practice. An answer without its proof has no shape. */
export const result = z.discriminatedUnion("outcome", [
	z.strictObject({
		outcome: z.literal("MET"),
		reason,
		evidence: z.array(evidence).min(1),
		example: z.strictObject({ evidence, note: words }).optional(),
	}),
	z.strictObject({ outcome: z.literal("NOT_MET"), reason, problems: z.array(problem).min(1) }),
	z.strictObject({
		outcome: z.literal("DOES_NOT_APPLY"),
		reason,
		evidence: z.array(evidence).optional(),
	}),
	z.strictObject({
		outcome: z.literal("COULD_NOT_DETERMINE"),
		reason,
		open: z.array(z.strictObject({ question: words, settledBy: words })).min(1),
		evidence: z.array(evidence).optional(),
	}),
]);
export type Result = z.infer<typeof result>;
