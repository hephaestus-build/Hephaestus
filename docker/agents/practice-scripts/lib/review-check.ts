/** What an agent and a workflow answer about the captured work. The server checks each value of it again. */
import { z } from "zod";

const words = z.string().trim().min(1);

/**
 * A place in the captured work. A model gives the path and the quote, and may give the line. The server looks for the
 * quote, and `agent()` returns the server's place with its facts. In any schema, an object with a `path` and a `quote` is
 * evidence. The object is not strict, because a place of the server comes back in a check; the server looks again.
 */
export const quote = z.object({
	path: words.describe("The path of the text, as the work or a tool names it"),
	line: z.int().positive().optional().describe("The number of the first line of the quote"),
	quote: words.describe("Copied exactly. One element of a board for each quote"),
});
export type EvidenceQuote = z.infer<typeof quote>;

export const CHANGES = ["added", "removed", "unchanged"] as const;
/** Facts of the server beside a place. They refuse nothing. */
const facts = z.object({
	/** What the reviewed change does to the line. Absent when the work is not a change. */
	// oxlint-disable-next-line promise/prefer-await-to-then -- zod's catch gives a default and is no promise.
	change: z.enum(CHANGES).optional().catch(undefined),
	/** The id of the person who wrote it, when that person is in `people`. */
	// oxlint-disable-next-line promise/prefer-await-to-then -- zod's catch gives a default and is no promise.
	by: z.string().optional().catch(undefined),
	/** The call whose agent quoted it. */
	// oxlint-disable-next-line promise/prefer-await-to-then -- zod's catch gives a default and is no promise.
	call: z.string().optional().catch(undefined),
});
export const evidence = quote.loose().transform((value) => ({
	path: value.path,
	line: value.line ?? 1,
	quote: value.quote,
	...facts.parse(value),
}));
export type Evidence = z.infer<typeof evidence>;

export const SEVERITIES = ["CRITICAL", "MAJOR", "MINOR", "TRIVIAL"] as const;

const SUBJECT = "The first quote is what the sentence is about, the others are context";

export const FINDING_DESCRIPTION = "What the review found in the work.";

export const finding = z
	.strictObject({
		evidence: z.array(evidence).min(1).describe(SUBJECT),
		what: words.max(1000).describe("What is seen, in one sentence"),
		why: words
			.max(2900)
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
			.describe("What is not there, if the finding is that something is missing"),
	})
	.describe(FINDING_DESCRIPTION);
export type Finding = z.infer<typeof finding>;

/** Left out when there is only one it can be. */
const about = {
	practice: words
		.optional()
		.describe("The key of the practice. Only when you were given more than one"),
	person: words
		.nullable()
		.optional()
		.describe(
			"The id of the person whose work it is about, null for the work as a whole. Only when you were given more than one person",
		),
};

const reason = words.max(4000);
const explanation = reason.describe(
	"Write for the person who did the work. Say what happens in the work, where and why it matters. Use at most three short sentences.",
);

export const CHECK_DESCRIPTION = "The check of one practice, for one person or for the work.";

export const reviewCheck = z
	.discriminatedUnion("outcome", [
		z.strictObject({
			...about,
			outcome: z.literal("MET"),
			reason: explanation,
			evidence: z.array(evidence).optional().describe(SUBJECT),
			example: z.strictObject({ evidence, note: words }).optional(),
		}),
		z.strictObject({
			...about,
			outcome: z.literal("NOT_MET"),
			reason: explanation,
			findings: z.array(finding).min(1),
		}),
		z.strictObject({
			...about,
			outcome: z.literal("DOES_NOT_APPLY"),
			reason: reason.describe(
				"In one short sentence, name the fact about the work that explains why the practice does not apply.",
			),
			evidence: z.array(evidence).optional(),
		}),
		z.strictObject({
			...about,
			outcome: z.literal("COULD_NOT_DETERMINE"),
			reason: reason.describe("In one short sentence, state the question the work leaves open."),
			open: z.array(z.strictObject({ question: words, settledBy: words.optional() })).optional(),
			evidence: z.array(evidence).optional(),
		}),
	])
	.describe(CHECK_DESCRIPTION);
export type ReviewCheck = z.infer<typeof reviewCheck>;
