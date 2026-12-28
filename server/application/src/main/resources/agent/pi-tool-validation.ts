import { z } from "zod";

import { answerShape, decodeJsonContainer } from "./work/practice-scripts/host/answer-shape.ts";

export function object(value: unknown): Record<string, unknown> | undefined {
	return typeof value === "object" && value !== null && !Array.isArray(value)
		? Object.fromEntries(Object.entries(value))
		: undefined;
}

const namedSchemas = new Set([
	"$defs",
	"definitions",
	"properties",
	"patternProperties",
	"dependentSchemas",
]);
const nestedSchemas = new Set([
	"additionalProperties",
	"allOf",
	"anyOf",
	"contains",
	"else",
	"if",
	"items",
	"not",
	"oneOf",
	"prefixItems",
	"propertyNames",
	"then",
	"unevaluatedItems",
	"unevaluatedProperties",
]);

function advertised(value: unknown): unknown {
	const fields = object(value);
	if (fields === undefined) {
		return value;
	}
	return Object.fromEntries(
		Object.entries(fields).map(([key, child]) => {
			if (
				key === "$ref" &&
				typeof child === "string" &&
				(child === "#" || child.startsWith("#/"))
			) {
				return [key, `#/properties/answer${child.slice(1)}`];
			}
			if (namedSchemas.has(key)) {
				return [
					key,
					Object.fromEntries(
						Object.entries(object(child) ?? {}).map(([name, schema]) => [name, advertised(schema)]),
					),
				];
			}
			if (nestedSchemas.has(key)) {
				return [
					key === "oneOf" ? "anyOf" : key,
					Array.isArray(child) ? child.map(advertised) : advertised(child),
				];
			}
			return [key, child];
		}),
	);
}

export function answerArguments(rawSchema: object) {
	const schema = z.json().parse(rawSchema);
	const fields = object(schema) ?? {};
	if (Object.keys(object(fields.not) ?? { allowed: true }).length === 0) {
		throw new Error("The answer schema accepts no value.");
	}
	z.fromJSONSchema(fields);
	return {
		parameters: {
			type: "object",
			properties: { answer: advertised(schema) },
			required: ["answer"],
			additionalProperties: false,
		},
		parse(value: unknown) {
			const json = z.json().safeParse(value);
			const args = json.success ? object(decodeJsonContainer(json.data)) : undefined;
			const answer = z.json().safeParse(args?.answer);
			if (
				args === undefined ||
				Object.keys(args).length !== 1 ||
				!Object.hasOwn(args, "answer") ||
				!answer.success
			) {
				throw new Error("answer: expected one value in the answer field.");
			}
			return answerShape(schema, answer.data, "transport").normalized;
		},
	};
}
