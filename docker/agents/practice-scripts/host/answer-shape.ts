/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { RESULT_DESCRIPTION } from "../lib/result.ts";
import type { Json } from "../lib/workflow.ts";

/** Follow the author’s schema for optional fields and nested practice results. */
export function answerShape(schema: Json, value: Json) {
	const results: Json[] = [];
	function visit(
		shape: Json | undefined,
		item: Json,
		collect: boolean,
		refs = new Set<string>(),
	): Json {
		if (!isJsonObject(shape)) {
			return item;
		}
		if (typeof shape.$ref === "string" && shape.$ref.startsWith("#/") && !refs.has(shape.$ref)) {
			let target: Json | undefined = schema;
			for (const segment of shape.$ref.slice(2).split("/")) {
				target = isJsonObject(target)
					? target[segment.replaceAll("~1", "/").replaceAll("~0", "~")]
					: undefined;
			}
			return visit(target, item, collect, new Set([...refs, shape.$ref]));
		}
		if (collect && shape.description === RESULT_DESCRIPTION) {
			results.push(item);
			collect = false;
		}
		const alternatives = shape.anyOf ?? shape.oneOf;
		if (Array.isArray(alternatives)) {
			const matching = alternatives.find((choice: Json) => {
				if (!isJsonObject(choice)) {
					return false;
				}
				if (Object.hasOwn(choice, "const")) {
					return choice.const === item;
				}
				if (choice.type === "null") {
					return item === null;
				}
				return (
					isJsonObject(choice.properties) &&
					isJsonObject(item) &&
					Object.entries(choice.properties).some(
						([key, field]) =>
							isJsonObject(field) && Object.hasOwn(field, "const") && field.const === item[key],
					)
				);
			});
			if (matching !== undefined) {
				return visit(matching, item, collect, refs);
			}
			// A nondiscriminated union only drops a field when every alternative would drop it.
			const candidates = alternatives.map((choice: Json) => visit(choice, item, false, refs));
			const first: Json | undefined = candidates[0];
			if (
				first !== undefined &&
				candidates.every((candidate) => JSON.stringify(candidate) === JSON.stringify(first))
			) {
				return first;
			}
		}
		if (Array.isArray(item)) {
			const prefix = Array.isArray(shape.prefixItems) ? shape.prefixItems : [];
			return item.map((element: Json, index) =>
				visit(prefix[index] ?? shape.items, element, collect),
			);
		}
		if (!isJsonObject(item)) {
			return item;
		}
		const required = Array.isArray(shape.required) ? shape.required : [];
		const fields = isJsonObject(shape.properties) ? shape.properties : {};
		return Object.fromEntries(
			Object.entries(item).flatMap(([key, field]) => {
				const spec = fields[key];
				if (field === null && spec !== undefined && !required.includes(key) && !allowsNull(spec)) {
					return [];
				}
				return [[key, visit(spec ?? shape.additionalProperties, field, collect)]];
			}),
		);
	}
	const normalized = visit(schema, value, false);
	return {
		normalized,
		results: () => {
			results.length = 0;
			visit(schema, value, true);
			return results;
		},
	};
}

function isJsonObject(value: Json | undefined): value is { readonly [key: string]: Json } {
	return (
		value !== undefined && value !== null && typeof value === "object" && !Array.isArray(value)
	);
}

function allowsNull(shape: Json): boolean {
	if (!isJsonObject(shape)) {
		return shape === true;
	}
	if (shape.type === "null" || shape.const === null) {
		return true;
	}
	const choices = shape.anyOf ?? shape.oneOf ?? shape.type;
	return (
		Array.isArray(choices) &&
		choices.some((choice: Json) => choice === "null" || allowsNull(choice))
	);
}
