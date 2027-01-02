/** What `server/openapi.yaml` says that a person can ask, and a well-formed request for each operation. */
import { randomUUID } from "node:crypto";
import { readFile } from "node:fs/promises";
import path from "node:path";

import { parse } from "yaml";

import { asArray, asRecord, asString } from "../lib/json.ts";

type Schema = Readonly<Record<string, unknown>>;

/** A place in a request that can name a thing. */
export interface Input {
	/** `path`, `query`, `header` or `body`. */
	in: string;
	/** Its name there. In a body, the names of the fields that lead to it, such as `reviewScope.accountIds`. */
	name: string;
}

/** The value that the caller chose for an input. For any other input the request takes a made-up value. */
export type ValueOf = (input: Input) => string | undefined;

interface Parameter {
	name: string;
	/** `path`, `query` or `header`. */
	in: string;
	required: boolean;
	schema: Schema;
}

export interface Operation {
	method: string;
	route: string;
	/** `METHOD /route`, as a test names it. */
	name: string;
	parameters: Parameter[];
	body: Schema | undefined;
}

export interface Request {
	at: string;
	body: unknown;
	headers: Record<string, string>;
}

const METHODS = new Set(["get", "post", "put", "patch", "delete"]);
/** A step of an app's sign-in, not a request of a person. The server counts it by address, so each reader would spend it. */
export const SIGN_IN = "/mcp/oauth/authorize";

const FILE = path.join(import.meta.dirname, "..", "..", "server", "openapi.yaml");
const description = asRecord(parse(await readFile(FILE, "utf8")), "the API description");
const schemas = asRecord(asRecord(description.components, "components").schemas, "schemas");

export const OPERATIONS: readonly Operation[] = Object.entries(
	asRecord(description.paths, "paths"),
).flatMap(([route, methods]) =>
	Object.entries(asRecord(methods, route))
		.filter(([method]) => METHODS.has(method) && route !== SIGN_IN)
		.map(([key, value]) => {
			const method = key.toUpperCase();
			const name = `${method} ${route}`;
			const operation = asRecord(value, name);
			const content = asRecord(asRecord(operation.requestBody ?? {}, name).content ?? {}, name);
			const json = content["application/json"];
			return {
				method,
				route,
				name,
				parameters: asArray(operation.parameters ?? [], name).map((entry) => {
					const parameter = asRecord(entry, name);
					return {
						name: asString(parameter.name, name),
						in: asString(parameter.in, name),
						required: parameter.required === true,
						schema: asRecord(parameter.schema, name),
					};
				}),
				body: json === undefined ? undefined : asRecord(asRecord(json, name).schema, name),
			};
		}),
);

/** What an editor captures: a board with one note, and `text` on it. */
export const boardWith = (text: string) =>
	Buffer.from(
		JSON.stringify({
			normalizer: "figma-selection/1",
			elements: [
				{ id: "1:1", kind: "section", parent: null, name: "Plan" },
				{ id: "1:2", kind: "sticky", parent: "1:1", text },
			],
			limitations: [],
		}),
	).toString("base64");
export const BOARD = boardWith("A step");

/**
 * What a request needs besides its schema, because the server checks more than the schema says. A field that is
 * undefined stays out. An entry with an input counts only for the request about this input.
 */
const now = new Date().toISOString();
const capture = { document: BOARD, kind: "figma.board", normalizer: "figma-selection/1" };
const files = { "none.md": "None" };
const schedule = { itemKind: "gitlab.merge_request", cadence: "WEEKLY", lookbackDays: 7 };
const CORRECTIONS: Readonly<Record<string, Schema>> = {
	"POST /workspaces/{workspaceSlug}/connections body connectionId": {
		accessToken: "synthetic-token",
	},
	"PATCH /workspaces/{workspaceSlug}/admin/plans/programs/{programId}/status": {
		status: "PUBLISHED",
	},
	"PATCH /workspaces/{workspaceSlug}/conversation/turns/{turnId}/status": { status: "STOPPED" },
	// The request takes one of its two optional fields.
	"PATCH /workspaces/{workspaceSlug}/connections/{connectionId}/projects/{nativeId}": {
		paused: true,
	},
	"POST /admin/restore-barrier/confirm": { heldSince: now },
	"POST /admin/restore-barrier/hold": { heldSince: now },
	"POST /admin/restore-barrier/stop-checks": { heldSince: now },
	...Object.fromEntries(
		["feedback", "problem", "result", "review"].map((kind) => [
			`GET /workspaces/{workspaceSlug}/evaluation/traces/lineage query ${kind}Id`,
			{ kind: kind.toUpperCase() },
		]),
	),
	"GET /workspaces/{workspaceSlug}/config-audit query entityId": {
		entityType: "PRACTICE_DEFINITION",
	},
	"GET /workspaces/{workspaceSlug}/config-audit/count query entityId": {
		entityType: "PRACTICE_DEFINITION",
	},
	"GET /workspaces/{workspaceSlug}/host/boards/{boardKey}/reviews/{reviewId}/results/{resultId}/evidence/{index}":
		{ index: 0 },
	"GET /workspaces/{workspaceSlug}/practices/results/{resultId}/evidence/{piece}": {
		piece: "HEADER",
	},
	"GET /workspaces/{workspaceSlug}/practices/results/{resultId}/evidence/{piece} query problemId": {
		piece: "PROBLEM",
	},
	// A resource says where its words are, and only an example or a guide can point to an item.
	"POST /workspaces/{workspaceSlug}/learning/entries": {
		type: "EXAMPLE",
		"content.source": "WEB",
	},
	"POST /workspaces/{workspaceSlug}/learning/entries body content.place.itemId": {
		"content.source": "ITEM",
	},
	"PUT /workspaces/{workspaceSlug}/learning/entries/{key}/draft": { "content.source": "WEB" },
	"PUT /workspaces/{workspaceSlug}/learning/entries/{key}/draft body content.place.itemId": {
		"content.source": "ITEM",
	},
	// A goal has words, an outcome or both, and only a workspace has outcomes.
	"POST /user/plans/goals": { words: "None" },
	"POST /workspaces/{workspaceSlug}/plans/goals": { words: "None" },
	// Without one type of work, an answer has no total.
	...Object.fromEntries(
		["group", "person", "project"].map((filter) => [
			`GET /workspaces/{workspaceSlug}/work/counts query ${filter}`,
			{ type: "gitlab.merge_request" },
		]),
	),
	"GET /workspaces/{workspaceSlug}/work/overview": {
		from: new Date(Date.now() - 7 * 86_400_000).toISOString().slice(0, 10),
		to: now.slice(0, 10),
	},
	// Slack's time of a message, as a page of messages hands it out.
	"GET /workspaces/{workspaceSlug}/work/slack/threads/{itemId}/messages": {
		cursor: "1700000000.000000",
	},
	"POST /workspaces/{workspaceSlug}/host/previews": capture,
	"POST /workspaces/{workspaceSlug}/host/submissions": capture,
	"GET /workspaces/{workspaceSlug}/calibration/tests": { version: "9999999999" },
	// The description of the list does not say that the server needs one case.
	"POST /workspaces/{workspaceSlug}/calibration/tests": { cases: [randomUUID()] },
	"POST /workspaces/{workspaceSlug}/calibration/test-cases": { "trial.itemId": "9999999999" },
	"POST /workspaces/{workspaceSlug}/calibration/test-cases body trial.itemUrl": {
		"trial.itemId": undefined,
	},
	"POST /workspaces/{workspaceSlug}/practice-trials": { itemId: "9999999999" },
	"POST /workspaces/{workspaceSlug}/practice-trials body itemUrl": { itemId: undefined },
	"POST /workspaces/{workspaceSlug}/practices/review-schedules": schedule,
	"PUT /workspaces/{workspaceSlug}/practices/review-schedules/{scheduleId}": schedule,
	"PATCH /workspaces/{workspaceSlug}/practices/{practiceSlug} body placement.groupSlug": {
		"definition.reads.sources": [{ source: "scm.general-review-comments", need: "REQUIRED" }],
	},
	"POST /workspaces/{workspaceSlug}/practices/reviews": { budgetUsd: "1" },
	"POST /workspaces/{workspaceSlug}/practices/{practiceSlug}/file-check": { files },
	"PUT /workspaces/{workspaceSlug}/admin/plans/programs/{programId}/audience body accountIds": {
		audience: "NAMED_PEOPLE",
	},
	"PUT /workspaces/{workspaceSlug}/practice-drafts/{practiceSlug}": {
		expectedVersionId: "9999999999",
		instructions: "None",
	},
	"PUT /workspaces/{workspaceSlug}/practices/feedback/{feedbackId}/response": {
		usefulness: "HELPFUL",
	},
};

/** What to try for a text with a pattern or a length: the first that fits is taken. */
const TEXTS = [
	"none",
	"9999999999",
	"none.none",
	"https://none.invalid",
	"none@none.invalid",
	"2026-04",
	"C0000000000",
	"/",
	"none/none",
	"09:00",
	"0".repeat(8),
	"0".repeat(40),
	"0".repeat(43),
	"0".repeat(64),
	`0-${"0".repeat(64)}`,
	"a".repeat(32),
	"write",
	"manual",
	"full",
];

function textFor(schema: Schema, name: string): string {
	if (schema.format === "uuid") {
		return randomUUID();
	}
	if (schema.format === "date-time" || schema.format === "date") {
		return schema.format === "date" ? now.slice(0, 10) : now;
	}
	const written = asString(schema.pattern ?? ".*", name);
	const pattern = new RegExp(`^(?:${written})$`, "u");
	// A choice of words can stand in a pattern instead of an enum.
	const [word] = /^[a-z]+(?:\|[a-z]+)+$/u.test(written) ? written.split("|") : [];
	if (word !== undefined) {
		return word;
	}
	const fits = TEXTS.find(
		(text) =>
			pattern.test(text) &&
			text.length >= Number(schema.minLength ?? 0) &&
			text.length <= Number(schema.maxLength ?? Infinity),
	);
	if (fits === undefined) {
		throw new Error(`no text of this tree fits ${name}: ${JSON.stringify(schema)}`);
	}
	return fits;
}

interface Choices {
	/** The value of the field at this path in the body. */
	given: (field: string) => unknown;
	/** Whether the body must hold the field at this path although it is optional. */
	include: (field: string) => boolean;
}

const below = (where: string, field: string) => (where === "" ? field : `${where}.${field}`);
const leadsTo = (field: string, input: string) =>
	`${input.replaceAll("{}", "")}.`.startsWith(`${field.replaceAll("{}", "")}.`);

/** The smallest object that the schema accepts. */
function sampleObject(schema: Schema, at: string, choices: Choices): Record<string, unknown> {
	const fields = asRecord(schema.properties ?? {}, at);
	const required = new Set(asArray(schema.required ?? [], at));
	const least = Object.keys(fields).slice(0, Number(schema.minProperties ?? 0));
	const needed = required.size === 0 ? new Set<unknown>(least) : required;
	const chosen = Object.keys(fields).filter(
		(field) => needed.has(field) || choices.include(below(at, field)),
	);
	if (typeof schema.additionalProperties === "object" && choices.include(`${at}{}`)) {
		const value = sample(asRecord(schema.additionalProperties, at), `${at}{}`, choices);
		const key = choices.given(`${at}{}`);
		return { [typeof key === "string" ? key : "none"]: value };
	}
	return Object.fromEntries(
		chosen.map((field) => {
			const where = below(at, field);
			const inner = asRecord(fields[field], where);
			const given = choices.given(where);
			return [field, given === undefined ? sample(inner, where, choices) : fit(given, inner)];
		}),
	);
}

/** A given text as the schema wants it: as a number, or as the only entry of a list. */
function fit(given: unknown, schema: Schema): unknown {
	if (typeof given !== "string") {
		return given;
	}
	if (schema.items !== undefined) {
		return [fit(given, asRecord(schema.items, "items"))];
	}
	return [schema.type].flat().includes("integer") ? Number(given) : given;
}

/** The smallest value that the schema accepts, or the number of no thing. */
function sample(schema: Schema, at: string, choices: Choices): unknown {
	const { schema: plain, nullable } = resolved(schema, at);
	if (nullable && !choices.include(at)) {
		return null;
	}
	// The description names the values of an enum that can grow as examples.
	const [value] = [plain.enum, plain.examples].flatMap((values) => asArray(values ?? [], at));
	if (value !== undefined) {
		return value;
	}
	const least = Number(plain.minimum ?? Number(plain.exclusiveMinimum ?? 0) + 1);
	// A thing has a long number. The least one is a thing that exists.
	const whole = plain.format === "int64" && plain.maximum === undefined ? 9_999_999_999 : least;
	const byType: Readonly<Record<string, () => unknown>> = {
		string: () => textFor(plain, at),
		integer: () => whole,
		number: () => least,
		boolean: () => true,
		array: () => {
			const length = Math.max(Number(plain.minItems ?? 0), choices.include(at) ? 1 : 0);
			return Array.from({ length }, () => sample(asRecord(plain.items, at), at, choices));
		},
	};
	const type = [plain.type].flat().find((one) => one !== "null");
	const make = byType[String(type)];
	return make === undefined ? sampleObject(plain, at, choices) : make();
}

/** The schema that a reference or a choice stands for: of several, the first that is not null. */
function resolved(schema: Schema, at: string): { schema: Schema; nullable: boolean } {
	if (typeof schema.$ref === "string") {
		return resolved(asRecord(schemas[schema.$ref.split("/").at(-1) ?? ""], schema.$ref), at);
	}
	const all = asArray(schema.anyOf ?? schema.oneOf ?? [], at).map((one) => asRecord(one, at));
	const nullable = [schema.type].flat().includes("null") || all.some(({ type }) => type === "null");
	const first = all.find(({ type }) => type !== "null");
	return first === undefined
		? { schema, nullable }
		: { schema: resolved(first, at).schema, nullable };
}

/** Texts and whole numbers can name a thing. A date, a choice from a list, an amount and a flag cannot. */
function canName(schema: Schema): boolean {
	return schema.type === undefined || schema.enum !== undefined || schema.examples !== undefined
		? false
		: [schema.type]
				.flat()
				.some(
					(type) =>
						(type === "integer" && schema.format === "int64") ||
						(type === "string" && !["date", "date-time", "binary"].includes(String(schema.format))),
				);
}

function namesIn(schema: Schema, at: string, parents: readonly Schema[]): string[] {
	const { schema: plain } = resolved(schema, at);
	if (parents.includes(plain)) {
		return [];
	}
	const inner = [...parents, plain];
	return [
		...(canName(plain) ? [at] : []),
		...(typeof plain.additionalProperties === "object" ? [`${at}{}`] : []),
		...(plain.items === undefined ? [] : namesIn(asRecord(plain.items, at), at, inner)),
		...Object.entries(asRecord(plain.properties ?? {}, at)).flatMap(([field, value]) =>
			namesIn(asRecord(value, field), below(at, field), inner),
		),
	];
}

/** Every input of the operation that can name a thing. */
export function inputsOf({ parameters, body }: Operation): Input[] {
	return [
		...parameters
			.filter(({ name, schema }) => namesIn(schema, name, []).length > 0)
			.map(({ in: place, name }) => ({ in: place, name })),
		...(body === undefined ? [] : namesIn(body, "", [])).map((name) => ({ in: "body", name })),
	];
}

/**
 * A well-formed request for `operation`. It holds what `valueOf` returns, and a made-up value that nothing has for
 * everything else that the operation needs. It also holds the input `include`, which can be optional.
 */
export function requestFor(operation: Operation, valueOf: ValueOf, include?: Input): Request {
	const corrections: Schema = {
		...CORRECTIONS[operation.name],
		...(include && CORRECTIONS[`${operation.name} ${include.in} ${include.name}`]),
	};
	const isIncluded = (place: string, name: string) =>
		(include?.in === place && leadsTo(name, include.name)) || corrections[name] !== undefined;
	let at = operation.route;
	const query = new URLSearchParams();
	const headers: Record<string, string> = {};
	for (const { name, in: place, required, schema } of operation.parameters) {
		if (!required && place !== "header" && !isIncluded(place, name)) {
			continue;
		}
		const made = () => sample(schema, name, { given: () => undefined, include: () => true });
		const value =
			valueOf({ in: place, name }) ??
			String(corrections[name] ?? (name === "If-Match" ? '"0"' : made()));
		if (place === "path") {
			at = at.replace(`{${name}}`, encodeURIComponent(value));
		} else if (place === "query") {
			query.set(name, value);
		} else {
			headers[name] = value;
		}
	}
	const body =
		operation.body &&
		sample(operation.body, "", {
			given: (name) => valueOf({ in: "body", name }) ?? corrections[name],
			include: (name) => isIncluded("body", name),
		});
	return { at: query.size === 0 ? at : `${at}?${query}`, body, headers };
}
