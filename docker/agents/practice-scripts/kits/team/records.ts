import { z } from "zod";
import { decimalIdSchema } from "../../lib/core/contract.ts";

/** A board that a team submits, and one that a member captures for a private review: the server stages both alike. */
export const boardKindSchema = z.enum(["team.board", "design.board"]);

export const boardRecordSchema = z.strictObject({
	id: decimalIdSchema,
	sourceId: decimalIdSchema,
	kind: boardKindSchema,
	versionId: z.string().regex(/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/u),
	sequence: z.int().min(1),
});

const line = z.int().min(1);
const elementId = z.string().min(1);

/** What every element of the staged board has: its place in the tree and its lines in the snapshot's text. */
const placed = {
	id: elementId,
	parent: elementId.nullable(),
	firstLine: line,
	lastLine: line,
};

const end = z.discriminatedUnion("end", [
	z.strictObject({ end: z.literal("element"), element: elementId }),
	z.strictObject({ end: z.literal("free") }),
	z.strictObject({ end: z.literal("outside") }),
]);

/** The board that the server stages for scripts beside the snapshot's text: `TeamItemSource#boardJson` writes it. */
export const stagedBoardSchema = z.strictObject({
	text: z.string().regex(/^snapshot\/[a-z0-9][a-z0-9_-]{0,63}\.txt$/u),
	elements: z.array(
		z.discriminatedUnion("kind", [
			z.strictObject({ ...placed, kind: z.literal("section"), text: z.string() }),
			z.strictObject({
				...placed,
				kind: z.literal("table"),
				rows: z.int().min(0),
				columns: z.int().min(0),
				headerRow: z.boolean(),
				headerColumn: z.boolean(),
			}),
			z.strictObject({
				...placed,
				kind: z.literal("cell"),
				row: z.int().min(0),
				column: z.int().min(0),
				text: z.string(),
			}),
			z.strictObject({
				...placed,
				kind: z.enum(["sticky", "shape", "text"]),
				text: z.string(),
				cell: elementId.nullable(),
				tables: z.array(elementId),
			}),
			z.strictObject({
				...placed,
				kind: z.literal("connector"),
				text: z.string(),
				from: end,
				to: end,
			}),
		]),
	),
	limitations: z.array(z.strictObject({ code: z.string().min(1), count: z.int().min(1) })),
});

export type StagedBoard = z.infer<typeof stagedBoardSchema>;
