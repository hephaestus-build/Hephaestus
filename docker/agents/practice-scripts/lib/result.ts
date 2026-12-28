/** What an agent and a workflow answer about the captured work. The server checks each value of it again. */
import { z } from "zod";

const words = z.string().trim().min(1);

/**
 * A place in the captured work. A model sees only the input: it may omit the line and cannot say `added`. The server
 * looks for the quote, and `agent()` returns the server's place. In any schema, an object with a `path` and a `quote` is
 * evidence. The object is not strict, because a place of the server comes back in a result; the server asks again.
 */
export const quote = z.object({
	path: words.describe("The path of the text, as the work or a tool names it"),
	line: z.int().positive().optional().describe("The number of the first line of the quote"),
	quote: words.describe("Copied exactly. One element of a board for each quote"),
	removed: z.literal(true).optional().describe("The change removes this line"),
});
export type EvidenceQuote = z.infer<typeof quote>;

export const evidence = quote
	.loose()
	.transform(({ path, quote: text, line, removed, added, from }) => ({
		path,
		quote: text,
		line: line ?? 1,
		...(removed === true ? { removed } : {}),
		/** The change adds a line of the quote. Only the server sets it. */
		added: added === true,
		...(typeof from === "string" ? { from } : {}),
	}));
export type Evidence = z.infer<typeof evidence>;

export const SEVERITIES = ["CRITICAL", "MAJOR", "MINOR", "TRIVIAL"] as const;

const SUBJECT =
	"The first quote is what the sentence is about, the others are context. In a conversation, the first one is by the person of the review";

export const PROBLEM_DESCRIPTION = "A problem in the reviewed work.";

export const problem = z
	.strictObject({
		evidence: z.array(evidence).min(1).describe(SUBJECT),
		what: words.describe("What is seen, in one sentence"),
		why: words
			.optional()
			.describe(
				"Only an effect that the work itself shows. Leave it out otherwise: the practice says why it matters",
			),
		severity: z
			.enum(SEVERITIES)
			.describe(
				"CRITICAL: people or data come to harm. MAJOR: the work fails its purpose. MINOR: it costs others time. TRIVIAL: a detail",
			),
		missing: words
			.optional()
			.describe(
				"What is not there, if the problem is that something is missing. Always name it here then",
			),
	})
	.describe(PROBLEM_DESCRIPTION);
export type Problem = z.infer<typeof problem>;

const reason = words.describe("Why this outcome, in one or two sentences");

export const RESULT_DESCRIPTION = "The result of one practice.";

/** The result of one practice. An answer without its proof has no shape. */
export const result = z
	.discriminatedUnion("outcome", [
		z.strictObject({
			reason,
			outcome: z.literal("MET"),
			evidence: z.array(evidence).min(1).describe(SUBJECT),
			example: z.strictObject({ evidence, note: words }).optional(),
		}),
		z.strictObject({ reason, outcome: z.literal("NOT_MET"), problems: z.array(problem).min(1) }),
		z.strictObject({
			reason,
			outcome: z.literal("DOES_NOT_APPLY"),
			evidence: z.array(evidence).optional(),
		}),
		z.strictObject({
			reason,
			outcome: z.literal("COULD_NOT_DETERMINE"),
			open: z.array(z.strictObject({ question: words, settledBy: words })).min(1),
			evidence: z.array(evidence).optional(),
		}),
	])
	.describe(RESULT_DESCRIPTION);
export type Result = z.infer<typeof result>;
