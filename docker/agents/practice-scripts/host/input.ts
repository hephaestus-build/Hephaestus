import { z } from "zod";

import { SOURCES } from "../lib/workflow.ts";
import type { ReviewInput } from "./contract.ts";

const text = z.string().min(1);
const name = text.max(100);
const model = z.object({
	id: text,
	contextTokens: z.int().positive(),
	efforts: z.array(z.enum(["low", "medium", "high"])),
});
const file = z.string().regex(/^(?:[\w-]+\/)*[\w.-]+\.ts$/u);
const workflowPackage = z
	.object({
		digest: z.string().regex(/^[0-9a-f]{64}$/u),
		files: z.record(file, z.string()),
	})
	.refine(
		({ files }) => Object.hasOwn(files, "workflow.ts"),
		"The package needs a workflow.ts entry.",
	);

export const reviewInputSchema: z.ZodType<ReviewInput> = z.object({
	kind: text,
	name: text,
	item: z.json(),
	scope: z.enum(["ITEM", "SCAN"]),
	trial: z.boolean(),
	practices: z.array(
		z.object({
			key: text,
			name: text,
			text,
			person: z.object({ name: text, role: text }).nullable(),
			workflow: name,
			budget: z.int().nonnegative().nullable(),
			sources: z.array(z.object({ kind: z.enum(SOURCES), required: z.boolean() })),
			models: z.array(model),
		}),
	),
	workflows: z.record(name, workflowPackage),
	review: workflowPackage,
	deadline: z.int().positive(),
	models: z.object({ strong: model, quick: model.nullable() }),
	limits: z.object({
		agentsAtOnce: z.int().positive(),
		calls: z.int().positive(),
		modelCallsOfAgent: z.int().positive(),
		answerBytes: z.int().positive(),
	}),
});
