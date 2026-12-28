import { z } from "zod";

function object(value: unknown): Record<string, unknown> | undefined {
	return typeof value === "object" && value !== null && !Array.isArray(value)
		? Object.fromEntries(Object.entries(value))
		: undefined;
}

function decode(value: unknown, starts: string, ends: string): unknown {
	if (typeof value !== "string" || !value.trim().startsWith(starts)) {
		return value;
	}
	const text = value.trim();
	try {
		const parsed: unknown = JSON.parse(text);
		return parsed;
	} catch {
		if (text.endsWith(ends.repeat(2))) {
			try {
				const parsed: unknown = JSON.parse(text.slice(0, -1));
				return parsed;
			} catch {
				return value;
			}
		}
		return value;
	}
}

// Try the original value first. Only repair transports, containers, and numeric coordinates.
function repair(
	schema: unknown,
	value: unknown,
	root: Record<string, unknown>,
	depth = 0,
): unknown {
	const shape = object(schema);
	if (shape === undefined || depth >= 64) {
		return value;
	}
	const ref = shape.$ref;
	if (typeof ref === "string" && ref.startsWith("#/")) {
		let target: unknown = root;
		for (const key of ref.slice(2).split("/")) {
			target = object(target)?.[key.replaceAll("~1", "/").replaceAll("~0", "~")];
		}
		return repair(target, value, root, depth + 1);
	}
	const branches = shape.anyOf ?? shape.oneOf;
	if (Array.isArray(branches)) {
		const alternatives = branches.map((branch: unknown) => repair(branch, value, root, depth + 1));
		// If variants give different meanings, let the caller request a new answer.
		const changed = alternatives.filter((each) => JSON.stringify(each) !== JSON.stringify(value));
		return changed.every((each) => JSON.stringify(each) === JSON.stringify(changed[0]))
			? (changed[0] ?? value)
			: value;
	}
	if (shape.type === "object") {
		const fields = object(decode(value, "{", "}"));
		const properties = object(shape.properties);
		return fields === undefined
			? value
			: Object.fromEntries(
					Object.entries(fields).map(([key, field]) => [
						key,
						repair(properties?.[key], field, root, depth + 1),
					]),
				);
	}
	if (shape.type === "array") {
		const list = decode(value, "[", "]");
		return Array.isArray(list)
			? list.map((item: unknown) => repair(shape.items, item, root, depth + 1))
			: value;
	}
	if ((shape.type === "integer" || shape.type === "number") && typeof value === "string") {
		const match = /^(?:\[L(?<bracketed>\d+)\]|L?(?<digits>\d+))$/iu.exec(value.trim());
		const number = Number(match?.groups?.bracketed ?? match?.groups?.digits);
		if (Number.isSafeInteger(number)) {
			return number;
		}
	}
	return value;
}

export function answerArguments(rawSchema: object) {
	const schema = object(rawSchema) ?? {};
	const validator = z.fromJSONSchema(schema);
	return (value: unknown) => {
		const original = validator.safeParse(value);
		if (original.success) {
			return z.json().parse(value);
		}
		const fields = object(decode(value, "{", "}"));
		const key = fields === undefined ? undefined : Object.keys(fields)[0];
		const unwrapped =
			fields !== undefined &&
			key !== undefined &&
			Object.keys(fields).length === 1 &&
			["args", "arguments", "input"].includes(key) &&
			!Object.hasOwn(object(schema.properties) ?? {}, key)
				? fields[key]
				: value;
		const repaired = repair(schema, unwrapped, schema);
		const result = validator.safeParse(repaired);
		if (!result.success) {
			const issue = result.error.issues[0];
			const location = issue?.path.map(String).join(".") ?? "";
			const field = location === "" ? "arguments" : location;
			throw new Error(
				`${field}: ${issue?.message ?? "Invalid answer"}. Send the complete answer with the declared shape.`,
			);
		}
		return z.json().parse(repaired);
	};
}
