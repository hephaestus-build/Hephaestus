/**
 * The scripted replies of the replay provider's `script` tool mode. A proof drill supplies the model's answers in
 * run order, so the provider answers each request with its own turn instead of synthetic text. A request that no
 * turn matches is refused and counted, and a turn left unused fails the drill: a canned answer can never pass for a
 * scripted one. The format is learning-fund/TEAM-PROOF.md § Harness, "Scripted model turns".
 */
import { asArray, asRecord, asString, parseJson } from "./json.ts";

export interface ToolCall {
	name: string;
	arguments: Record<string, unknown>;
}

export interface ScriptTurn {
	id: string;
	/** Every string must occur in the raw request body. */
	contains: readonly string[];
	times: number;
	/** Each pattern's one group, read from the request, replaces `{{name}}` in the reply. */
	capture: ReadonlyMap<string, RegExp>;
	content: string | null;
	toolCall: ToolCall | null;
}

export interface Script {
	turns: readonly ScriptTurn[];
}

const PLACEHOLDER = /\{\{(?<name>[A-Za-z][A-Za-z0-9_]*)\}\}/gu;

function captures(value: unknown, id: string): Map<string, RegExp> {
	const patterns = new Map<string, RegExp>();
	for (const [name, source] of Object.entries(asRecord(value ?? {}, `turn ${id}.capture`))) {
		if (!/^[A-Za-z][A-Za-z0-9_]*$/u.test(name)) {
			throw new Error(`turn ${id}.capture.${name}: a name is a letter, then letters, digits or _`);
		}
		const pattern = new RegExp(asString(source, `turn ${id}.capture.${name}`), "u");
		// A group count of one: the source with an empty alternative matches the empty string with every group unset.
		if (new RegExp(`${pattern.source}|`, "u").exec("")?.length !== 2) {
			throw new Error(`turn ${id}.capture.${name} must have exactly one group`);
		}
		patterns.set(name, pattern);
	}
	return patterns;
}

function toolCallOf(value: unknown, id: string): ToolCall | null {
	const calls = asArray(value ?? [], `turn ${id}.reply.toolCalls`);
	if (calls.length > 1) {
		// Both response paths of the provider write one tool call per reply.
		throw new Error(
			`turn ${id} may reply with one tool call; script the next call as the next turn`,
		);
	}
	const [call] = calls;
	if (call === undefined) {
		return null;
	}
	const entry = asRecord(call, `turn ${id}.reply.toolCalls[0]`);
	return {
		name: asString(entry.name, `turn ${id} tool name`),
		arguments: asRecord(entry.arguments ?? {}, `turn ${id} tool arguments`),
	};
}

function replyOf(
	value: unknown,
	id: string,
): { content: string | null; toolCall: ToolCall | null } {
	const reply = asRecord(value, `turn ${id}.reply`);
	const content = reply.content ?? null;
	if (content !== null && typeof content !== "string") {
		throw new Error(`turn ${id}.reply.content must be a string or null`);
	}
	const toolCall = toolCallOf(reply.toolCalls, id);
	if (content === null && toolCall === null) {
		throw new Error(`turn ${id} must reply with content, a tool call or both`);
	}
	return { content, toolCall };
}

/** Every `{{name}}` of the reply needs a capture of that name. */
function requireCaptures(
	reply: { content: string | null; toolCall: ToolCall | null },
	capture: ReadonlyMap<string, RegExp>,
	id: string,
): void {
	for (const text of [reply.content ?? "", JSON.stringify(reply.toolCall?.arguments ?? {})]) {
		for (const [placeholder] of text.matchAll(PLACEHOLDER)) {
			if (!capture.has(placeholder.slice(2, -2))) {
				throw new Error(`turn ${id} uses ${placeholder} with no capture of that name`);
			}
		}
		// A `{{` that is no placeholder, such as `{{ id }}`, would be sent as it stands.
		if (text.replaceAll(PLACEHOLDER, "").includes("{{")) {
			throw new Error(`turn ${id} has a {{ that is no {{name}} placeholder`);
		}
	}
}

function parseTurn(entry: unknown, index: number): ScriptTurn {
	const turn = asRecord(entry, `turn ${index}`);
	const id = asString(turn.id, `turn ${index}.id`);
	const contains = asArray(
		asRecord(turn.when, `turn ${id}.when`).contains,
		`turn ${id}.when.contains`,
	).map((text) => asString(text, `turn ${id}.when.contains`));
	if (contains.length === 0 || contains.includes("")) {
		throw new Error(`turn ${id} must match on at least one non-empty string`);
	}
	const times = turn.times ?? 1;
	if (typeof times !== "number" || !Number.isSafeInteger(times) || times < 1) {
		throw new Error(`turn ${id}.times must be a positive integer`);
	}
	const reply = replyOf(turn.reply, id);
	const capture = captures(turn.capture, id);
	requireCaptures(reply, capture, id);
	return { id, contains, times, capture, ...reply };
}

export function parseScript(value: unknown): Script {
	const root = asRecord(value, "script");
	if (root.version !== 1) {
		throw new Error("script.version must be 1");
	}
	const turns = asArray(root.turns, "script.turns").map((entry, index) => parseTurn(entry, index));
	if (new Set(turns.map((turn) => turn.id)).size !== turns.length) {
		throw new Error("script turn ids must be unique");
	}
	return { turns };
}

/** The first turn, in file order, that matches the request and still has a use left; it takes that use. */
export function claimTurn(
	script: Script,
	used: Map<string, number>,
	raw: string,
): ScriptTurn | null {
	for (const turn of script.turns) {
		const count = used.get(turn.id) ?? 0;
		if (count < turn.times && turn.contains.every((text) => raw.includes(text))) {
			used.set(turn.id, count + 1);
			return turn;
		}
	}
	return null;
}

/**
 * The turn's reply for this request, with each capture put in its place; null when a capture finds nothing, which
 * the provider refuses like an unscripted request.
 */
export function renderReply(
	turn: ScriptTurn,
	raw: string,
): { content: string | null; toolCall: ToolCall | null } | null {
	const values = new Map<string, string>();
	for (const [name, pattern] of turn.capture) {
		const found = pattern.exec(raw)?.[1];
		if (found === undefined) {
			return null;
		}
		values.set(name, found);
	}
	const fill = (text: string, escape: (value: string) => string) =>
		text.replaceAll(PLACEHOLDER, (placeholder: string) =>
			escape(values.get(placeholder.slice(2, -2)) ?? ""),
		);
	return {
		content: turn.content === null ? null : fill(turn.content, (value) => value),
		toolCall:
			turn.toolCall === null
				? null
				: {
						name: turn.toolCall.name,
						// Each value goes into a JSON string, so it is escaped as one.
						arguments: asRecord(
							parseJson(
								fill(JSON.stringify(turn.toolCall.arguments), (value) =>
									JSON.stringify(value).slice(1, -1),
								),
							),
							`turn ${turn.id} tool arguments`,
						),
					},
	};
}

/** The turns whose uses the drill did not consume. */
export function unusedTurns(script: Script, used: ReadonlyMap<string, number>): string[] {
	return script.turns
		.filter((turn) => (used.get(turn.id) ?? 0) < turn.times)
		.map((turn) => turn.id);
}
