/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { z } from "zod";
import { CHANGES } from "../lib/result.ts";

import { ROLES, SOURCES, type Json } from "../lib/workflow.ts";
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

const person = z.strictObject({ id: text, name: text, roles: z.array(z.enum(ROLES)) });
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
			people: z.array(person),
			workflow: name,
			sources: z.array(z.strictObject({ kind: z.enum(SOURCES), required: z.boolean() })),
		}),
	),
	people: z.array(person.extend({ identities: z.array(text) })),
	budget: z.int().nonnegative().nullable(),
	workflows: z.record(name, workflowPackage),
	review: workflowPackage,
	feedback: z.strictObject({
		enabled: z.boolean(),
		measuring: z.boolean(),
		code: text,
		style: text,
		work: text,
		page: text,
	}),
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

export const answered = z.object({
	did: z
		.array(
			z.object({
				at: z.int(),
				tool: z.string(),
				on: z.string(),
				failed: z.literal(true).optional(),
			}),
		)
		.optional(),
	facts: z
		.object({
			read: z.array(
				z.object({
					source: z.enum(SOURCES),
					read: z.int().nonnegative(),
					of: z.int().nonnegative(),
					missed: z.array(z.string()).optional(),
				}),
			),
			agents: z.object({ asked: z.int().nonnegative(), failed: z.int().nonnegative() }),
			notCaptured: z.array(z.string()),
		})
		.optional(),
	value: z.json(),
	tokens: z.int().nonnegative(),
});
export const begun = z.object({ id: z.string().min(1), answer: answered.optional() });
const readerData = {
	id: text,
	person: text,
	results: z.array(z.record(z.string(), z.json())),
	said: z.array(z.object({ at: text, text })),
};
export const readers = z.array(
	z.discriminatedUnion("place", [
		z.object({ ...readerData, place: z.literal("WORK"), earlier: z.never().optional() }),
		z.object({
			...readerData,
			place: z.literal("PAGE"),
			earlier: z.array(z.record(z.string(), z.json())),
		}),
	]),
);
export const evidence = z.array(
	z.union([
		z.object({
			place: z.object({
				path: z.string(),
				quote: z.string(),
				source: z.enum(SOURCES),
				line: z.number().int().positive(),
				endLine: z.number().int().positive(),
				label: z.string().optional(),
				change: z.enum(CHANGES).optional(),
				by: z.string().optional(),
				call: z.string().optional(),
			}),
		}),
		z.object({ refused: z.string() }),
	]),
);
