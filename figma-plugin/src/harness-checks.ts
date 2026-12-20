/**
 * The checks the harness makes on one selection, shared by its tests and by the local run over real boards. Each
 * returns its disagreements as counts and ids only, never a text from the board.
 */

import type { Host } from "./harness-host.ts";

function isRecord(value: unknown): value is Record<string, unknown> {
	return typeof value === "object" && value !== null;
}

function isList(value: unknown): value is readonly unknown[] {
	return Array.isArray(value);
}

/** The last message of this type that the bundle posted. */
function isClick(value: unknown): value is () => unknown {
	return typeof value === "function";
}

/** The click handler of the first card that the widget registered, or undefined. */
export function cardClick(host: Host): (() => unknown) | undefined {
	const rendered = host.registered[0]?.();
	const onClick =
		isRecord(rendered) && isRecord(rendered.props) ? rendered.props.onClick : undefined;
	return isClick(onClick) ? onClick : undefined;
}

export function lastPosted(host: Host, type: string): Record<string, unknown> | undefined {
	for (let at = host.posted.length - 1; at >= 0; at -= 1) {
		const message = host.posted[at];
		if (isRecord(message) && message.type === type) {
			return message;
		}
	}
	return undefined;
}

export interface Counts {
	readonly elements: number;
	readonly hidden: number;
}

export interface Previewed {
	/** What the panel's selection line counts. */
	readonly summary: Counts | string;
	/** What the preview would send. */
	readonly preview: Counts | string;
	/** Rows × columns of each captured table, by id. */
	readonly tables: ReadonlyMap<string, string>;
}

function summaryOf(host: Host): Counts | string {
	const summary = lastPosted(host, "selection")?.summary;
	if (!isRecord(summary) || summary.kind !== "READY") {
		return `summary ${isRecord(summary) ? String(summary.kind) : "missing"}`;
	}
	return { elements: Number(summary.elements), hidden: Number(summary.hidden) };
}

/** Selects the nodes, asks for a preview as the panel does, and reads both counts. A throw is the bundle's error. */
export async function preview(host: Host, selection: readonly unknown[]): Promise<Previewed> {
	host.select(selection);
	await host.send({ type: "preview", excluded: [], headers: [] });
	const result = lastPosted(host, "preview")?.result;
	const document = isRecord(result) ? result.document : undefined;
	const elements = isRecord(document) ? document.elements : undefined;
	const limitations = isRecord(document) ? document.limitations : undefined;
	if (!isList(elements) || !isList(limitations)) {
		return { summary: summaryOf(host), preview: "no document", tables: new Map() };
	}
	const hidden = limitations.find((limit) => isRecord(limit) && limit.code === "HIDDEN");
	const tables = new Map(
		elements.flatMap((element) =>
			isRecord(element) && element.kind === "table" && typeof element.id === "string"
				? [[element.id, `${String(element.rows)} × ${String(element.columns)}`] as const]
				: [],
		),
	);
	return {
		summary: summaryOf(host),
		preview: {
			elements: elements.length,
			hidden: isRecord(hidden) ? Number(hidden.count) : 0,
		},
		tables,
	};
}

/** Where the panel's count and the preview disagree. */
export function countDisagreements({ summary, preview: sent }: Previewed): string[] {
	if (typeof summary === "string" || typeof sent === "string") {
		return [`the panel has ${JSON.stringify(summary)}, the preview ${JSON.stringify(sent)}`];
	}
	return (["elements", "hidden"] as const).flatMap((key) =>
		summary[key] === sent[key]
			? []
			: [`the panel counts ${summary[key]} ${key}, the preview sends ${sent[key]}`],
	);
}
