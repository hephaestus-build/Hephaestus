/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { z } from "zod";

import type { Json } from "../lib/workflow.ts";

function isJsonArray(value: Json | undefined): value is readonly Json[] {
	return Array.isArray(value);
}

function isJsonObject(value: Json | undefined): value is Readonly<Record<string, Json>> {
	return value !== undefined && value !== null && typeof value === "object" && !isJsonArray(value);
}

export function decodeJsonContainer(value: Json): Json {
	if (typeof value !== "string") {
		return value;
	}
	try {
		const parsed = z.json().safeParse(JSON.parse(value));
		if (parsed.success && (isJsonArray(parsed.data) || isJsonObject(parsed.data))) {
			return parsed.data;
		}
		return value;
	} catch {
		return value;
	}
}

function resolve(root: Json, ref: string): Json | undefined {
	let target: Json | undefined = root;
	for (const segment of ref.slice(2).split("/")) {
		target = isJsonObject(target)
			? target[segment.replaceAll("~1", "/").replaceAll("~0", "~")]
			: undefined;
	}
	return target;
}

function fixedValue(branch: Json | undefined, field: string, required: boolean) {
	if (!isJsonObject(branch) || !isJsonObject(branch.properties)) {
		return;
	}
	if (required && (!isJsonArray(branch.required) || !branch.required.includes(field))) {
		return;
	}
	const property = branch.properties[field];
	if (!isJsonObject(property) || !Object.hasOwn(property, "const")) {
		return;
	}
	const value = property.const;
	return value === null || typeof value !== "object" ? value : undefined;
}

function discriminator(branches: readonly (Json | undefined)[]) {
	const first = branches[0];
	if (!isJsonObject(first) || !isJsonObject(first.properties)) {
		return null;
	}
	for (const field of Object.keys(first.properties)) {
		const values = branches.map((branch) => fixedValue(branch, field, true));
		if (values.every((value) => value !== undefined) && new Set(values).size === branches.length) {
			return { field, values };
		}
	}
	return null;
}

const types = {
	undefined: "a missing field",
	string: "text",
	number: "a number",
	boolean: "a boolean",
	object: "an object",
	bigint: "a big integer",
	function: "a function",
	symbol: "a symbol",
};

function describe(value: unknown): string {
	if (Array.isArray(value)) {
		return "a list";
	}
	return value === null ? "null" : types[typeof value];
}

function childPath(path: string, key: PropertyKey) {
	return typeof key === "number" ? `${path}[${key}]` : `${path}.${String(key)}`;
}

function fieldPath(path: readonly PropertyKey[], root = "answer") {
	let label = root;
	for (const key of path) {
		label = childPath(label, key);
	}
	return label;
}

function atPath(input: unknown, path: readonly PropertyKey[]) {
	let found = input;
	for (const key of path) {
		found = typeof found === "object" && found !== null ? Reflect.get(found, key) : undefined;
	}
	return found;
}

export function shapeRefusal(error: z.ZodError, input: unknown, root = "answer"): string {
	function format(issue: z.core.$ZodIssue, base: readonly PropertyKey[] = []): string[] {
		const path = [...base, ...issue.path];
		const field = fieldPath(path, root);
		const value = atPath(input, path);
		if (issue.code === "invalid_type") {
			const expected: Readonly<Record<string, string>> = { array: "a list", string: "text" };
			const type = expected[issue.expected] ?? `a value of type ${issue.expected}`;
			return [`${field}: expected ${type}, received ${describe(value)}.`];
		}
		if (issue.code === "invalid_union") {
			// A branch whose fixed value matches is the one that the agent chose.
			const chosen = issue.errors.filter(
				(alternative) =>
					!alternative.some((entry) => entry.code === "invalid_value" && entry.path.length === 1),
			);
			const details = (chosen.length === 1 ? chosen : issue.errors).flatMap((alternative) =>
				alternative.flatMap((entry) => format(entry, path)),
			);
			return details.length === 0
				? [`${field}: expected one of the schema alternatives, received ${describe(value)}.`]
				: details;
		}
		if (issue.code === "invalid_value") {
			return [
				`${field}: expected one of ${issue.values.map((entry) => JSON.stringify(entry)).join(", ")}, received ${describe(value)}.`,
			];
		}
		if (issue.code === "unrecognized_keys") {
			return issue.keys.map(
				(key) => `${childPath(field, key)}: expected only fields declared in the schema.`,
			);
		}
		return [
			issue.message === "Invalid input"
				? `${field}: expected a value that satisfies the schema, received ${describe(value)}.`
				: `${field}: ${issue.message}`,
		];
	}
	return [...new Set(error.issues.flatMap((issue) => format(issue)))].join("\n").slice(0, 8000);
}

/** Repair JSON transport and follow the same branches when collecting nested values by their description. */
export function answerShape(schema: Json, value: Json, mode: "host" | "transport" = "host") {
	const matches: { value: Json; path: string }[] = [];
	let wanted: string | undefined;
	const problems: string[] = [];

	function union(
		alternatives: readonly Json[],
		item: Json,
		path: readonly PropertyKey[],
		collect: boolean,
		refs: ReadonlySet<string>,
		report: boolean,
	) {
		const resolved = alternatives.map((choice) =>
			isJsonObject(choice) && typeof choice.$ref === "string" && choice.$ref.startsWith("#/")
				? resolve(schema, choice.$ref)
				: choice,
		);
		const fixed = discriminator(resolved);
		if (fixed !== null) {
			const facets = decodeJsonContainer(item);
			if (!isJsonObject(facets)) {
				if (report) {
					problems.push(`${fieldPath(path)}: expected an object, received ${describe(facets)}.`);
				}
				return item;
			}
			const received = facets[fixed.field];
			const index =
				received !== undefined && (typeof received !== "object" || received === null)
					? fixed.values.indexOf(received)
					: -1;
			if (index !== -1) {
				return visit(alternatives[index], facets, path, collect, report, refs);
			}
			if (report) {
				const choices = fixed.values.map((choice) => JSON.stringify(choice)).join(", ");
				problems.push(
					`${fieldPath([...path, fixed.field])}: expected one of ${choices}, received ${describe(received)}.`,
				);
			}
			return item;
		}

		const matching = resolved.findIndex(
			(choice) =>
				isJsonObject(choice) &&
				(Object.hasOwn(choice, "const")
					? choice.const === item
					: (choice.type === "null" && item === null) ||
						(mode === "host" &&
							isJsonObject(item) &&
							Object.entries(item).some(
								([field, candidate]) => fixedValue(choice, field, false) === candidate,
							))),
		);
		if (matching !== -1) {
			return visit(alternatives[matching], item, path, collect, report, refs);
		}

		const original = JSON.stringify(item);
		const candidates = alternatives
			.map((choice) => visit(choice, item, path, false, false, refs))
			.filter((candidate) => mode === "host" || JSON.stringify(candidate) !== original);
		const first = candidates[0];
		return first !== undefined &&
			candidates.every((candidate) => JSON.stringify(candidate) === JSON.stringify(first))
			? first
			: item;
	}

	function visit(
		shape: Json | undefined,
		item: Json,
		path: readonly PropertyKey[],
		collect: boolean,
		report: boolean,
		refs: ReadonlySet<string> = new Set(),
	): Json {
		if (!isJsonObject(shape) || (mode === "transport" && path.length > 16)) {
			return item;
		}
		if (typeof shape.$ref === "string" && shape.$ref.startsWith("#/") && !refs.has(shape.$ref)) {
			return visit(
				resolve(schema, shape.$ref),
				item,
				path,
				collect,
				report,
				new Set([...refs, shape.$ref]),
			);
		}
		const isWanted = shape.description === wanted;
		if (collect && isWanted) {
			matches.push({ value: item, path: fieldPath(path) });
		}
		const readChildren = collect && !isWanted;
		const alternatives = shape.anyOf ?? shape.oneOf;
		if (isJsonArray(alternatives)) {
			return union(alternatives, item, path, readChildren, refs, report);
		}
		const decoded =
			shape.type === "array" || shape.type === "object" ? decodeJsonContainer(item) : item;
		if (isJsonArray(decoded) && (shape.type === "array" || decoded === item)) {
			const prefix = isJsonArray(shape.prefixItems) ? shape.prefixItems : [];
			return decoded.map((element, index) =>
				visit(prefix[index] ?? shape.items, element, [...path, index], readChildren, report),
			);
		}
		if (!isJsonObject(decoded) || (shape.type !== "object" && decoded !== item)) {
			return item;
		}
		const required = isJsonArray(shape.required) ? shape.required : [];
		const fields = isJsonObject(shape.properties) ? shape.properties : {};
		return Object.fromEntries(
			Object.entries(decoded).flatMap(([key, field]) => {
				const spec = fields[key];
				if (field === null && spec !== undefined && !required.includes(key) && !allowsNull(spec)) {
					return [];
				}
				return [
					[
						key,
						visit(spec ?? shape.additionalProperties, field, [...path, key], readChildren, report),
					],
				];
			}),
		);
	}

	const normalized = visit(schema, value, [], false, true);
	return {
		normalized,
		refusal: problems.length === 0 ? undefined : problems.join("\n").slice(0, 8000),
		described(description: string) {
			matches.length = 0;
			wanted = description;
			visit(schema, normalized, [], true, false);
			return [...matches];
		},
	};
}

function allowsNull(shape: Json): boolean {
	if (!isJsonObject(shape)) {
		return shape === true;
	}
	if (shape.type === "null" || shape.const === null) {
		return true;
	}
	const choices = shape.anyOf ?? shape.oneOf ?? shape.type;
	return isJsonArray(choices) && choices.some((choice) => choice === "null" || allowsNull(choice));
}
