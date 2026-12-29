import { z } from "zod";
import { captureFailure, commitIdSchema, type RecordReader } from "../../lib/core/record.ts";

const changedFileSchema = z.object({
	status: z.string().min(1),
	path: z.string().min(1),
	oldPath: z.string().optional(),
	additions: z.number().optional(),
	deletions: z.number().optional(),
});

const optionalText = z.string().default("");

export const issueOccurrence = z
	.object({
		start: z.int().nonnegative(),
		end: z.int().positive(),
		number: z.int().positive(),
		local: z.boolean(),
	})
	.refine(({ start, end }) => start < end);
const commitsRecordSchema = z.object({
	commits: z.array(
		z.object({
			sha: commitIdSchema,
			message: z.string(),
			references: z.array(issueOccurrence.safeExtend({ field: z.literal("message") })).default([]),
			author: optionalText,
			authoredAt: optionalText,
			committer: optionalText,
			committedAt: optionalText,
			parents: z.array(commitIdSchema),
			files: z.array(changedFileSchema),
		}),
	),
});

export type ChangedFile = z.infer<typeof changedFileSchema>;
export type ChangeCommit = z.infer<typeof commitsRecordSchema>["commits"][number];

/**
 * The commits from base to head, in no promised order, as the server staged them in the context
 * (`commits.json` in the task-declared context). Null means that the record was not captured; an empty
 * array is a captured empty range. A malformed record throws.
 */
export async function readCapturedCommits(evidence: RecordReader): Promise<ChangeCommit[] | null> {
	const record = await evidence.record("commits.json");
	if (record.status !== "FOUND") {
		return null;
	}
	let source: unknown;
	try {
		source = JSON.parse(record.text);
	} catch {
		throw captureFailure("commits.json is not valid JSON");
	}
	const parsed = commitsRecordSchema.safeParse(source);
	if (!parsed.success) {
		throw captureFailure("commits.json has an invalid record shape");
	}
	return parsed.data.commits;
}
