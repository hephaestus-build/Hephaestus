import { z } from "zod";
import { decimalIdSchema } from "../../lib/core/record.ts";

export const boardKindSchema = z.literal("design.board");

export const boardRecordSchema = z.strictObject({
	id: decimalIdSchema,
	sourceId: decimalIdSchema,
	kind: boardKindSchema,
	versionId: z.string().regex(/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/u),
	sequence: z.int().min(1),
});

export const board = { file: null, schema: boardRecordSchema };
