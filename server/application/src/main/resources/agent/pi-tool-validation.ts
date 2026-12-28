import { z } from "zod";

export function object(value: unknown): Record<string, unknown> | undefined {
	return typeof value === "object" && value !== null && !Array.isArray(value)
		? Object.fromEntries(Object.entries(value))
		: undefined;
}

function decode(value: unknown): unknown {
	if (typeof value !== "string") {
		return value;
	}
	try {
		const parsed: unknown = JSON.parse(value);
		return parsed;
	} catch {
		return value;
	}
}

function resolve(root: object, ref: string): unknown {
	let target: unknown = root;
	for (const key of ref.slice(2).split("/")) {
		target = object(target)?.[key.replaceAll("~1", "/").replaceAll("~0", "~")];
	}
	return target;
}

function repair(schema: unknown, value: unknown, root: object, depth = 0): unknown {
	const shape = object(schema);
	if (shape === undefined || depth >= 64) {
		return value;
	}
	if (typeof shape.$ref === "string" && shape.$ref.startsWith("#/")) {
		return repair(resolve(root, shape.$ref), value, root, depth + 1);
	}
	const branches = shape.anyOf ?? shape.oneOf;
	if (Array.isArray(branches)) {
		const changes = branches
			.map((branch: unknown) => repair(branch, value, root, depth + 1))
			.filter((candidate) => JSON.stringify(candidate) !== JSON.stringify(value));
		if (changes.every((candidate) => JSON.stringify(candidate) === JSON.stringify(changes[0]))) {
			return changes[0] ?? value;
		}
		return value;
	}
	const decoded = Array.isArray(value) || object(value) !== undefined ? value : decode(value);
	if (shape.type === "array" && Array.isArray(decoded)) {
		return decoded.map((item: unknown) => repair(shape.items, item, root, depth + 1));
	}
	const fields = object(decoded);
	if (shape.type === "object" && fields !== undefined) {
		const properties = object(shape.properties);
		const required: unknown[] = Array.isArray(shape.required) ? shape.required : [];
		return Object.fromEntries(
			Object.entries(fields).flatMap(([key, field]) =>
				field === null && Object.hasOwn(properties ?? {}, key) && !required.includes(key)
					? []
					: [[key, repair(properties?.[key], field, root, depth + 1)]],
			),
		);
	}
	return value;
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
	const schema = object(rawSchema) ?? {};
	if (Object.keys(object(schema.not) ?? { allowed: true }).length === 0) {
		throw new Error("The answer schema accepts no value.");
	}
	z.fromJSONSchema(schema);
	return {
		parameters: {
			type: "object",
			properties: { answer: advertised(schema) },
			required: ["answer"],
			additionalProperties: false,
		},
		parse(value: unknown) {
			const args = object(decode(value));
			if (args === undefined || Object.keys(args).length !== 1 || !Object.hasOwn(args, "answer")) {
				throw new Error("Provide one answer in the answer field.");
			}
			return z.json().parse(repair(schema, args.answer, schema));
		},
	};
}
