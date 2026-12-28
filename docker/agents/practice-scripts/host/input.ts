/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { z } from "zod";

import { SOURCES, type Json } from "../lib/workflow.ts";
import type { ReviewInput } from "./contract.ts";

const text = z.string().min(1);
const name = text.max(100);
const model = z.strictObject({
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

const input = z.strictObject({
	kind: text,
	name: text,
	item: z.json(),
	scope: z.enum(["ITEM", "SCAN"]),
	trial: z.boolean(),
	practices: z.array(
		z.strictObject({
			key: text,
			name: text,
			text,
			person: z.strictObject({ name: text, role: text }).nullable(),
			workflow: name,
			identities: z.array(text),
			budget: z.int().nonnegative().nullable(),
			sources: z.array(z.strictObject({ kind: z.enum(SOURCES), required: z.boolean() })),
		}),
	),
	workflows: z.record(name, workflowPackage),
	review: workflowPackage,
	deadline: z.int().positive(),
	models: z.strictObject({ strong: model, quick: model.nullable() }),
	limits: z.strictObject({
		agentsAtOnce: z.int().positive(),
		calls: z.int().positive(),
		modelCallsOfAgent: z.int().positive(),
		answerBytes: z.int().positive(),
	}),
});

// The wire representation has the same fields as the readonly host contract.
type Mutable<T> = T extends readonly (infer Item)[]
	? Mutable<Item>[]
	: T extends object
		? { -readonly [Key in keyof T]: Mutable<T[Key]> }
		: T;
// Key paths also catch an optional field that structural assignability would accept.
type Fields<T> = [Mutable<Json>] extends [T]
	? never
	: T extends readonly (infer Item)[]
		? Fields<Item>
		: T extends object
			? { [Key in keyof T]-?: [Key, Fields<T[Key]>] }[keyof T]
			: never;
type Exact<A, B> = [A, Fields<A>] extends [B, Fields<B>]
	? [B, Fields<B>] extends [A, Fields<A>]
		? true
		: false
	: false;
export const reviewInputSchema: Exact<z.output<typeof input>, Mutable<ReviewInput>> extends true
	? typeof input
	: never = input;
