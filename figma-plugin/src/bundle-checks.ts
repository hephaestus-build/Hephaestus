// Checks that build.ts runs on the bundles it writes, so a defect that only the bundled code shows stops the build.
import vm from "node:vm";

/** The names that hold a node's `cellAt` apart from its node: `x = node.cellAt`, `{ cellAt }` and `{ cellAt: x }`. */
function cellAtAliases(bundle: string): Set<string> {
	const names = new Set(["cellAt"]);
	for (const { groups } of bundle.matchAll(/(?<name>[\w$]+)\s*=\s*[\w$.]+\.cellAt\b(?!\s*\()/gu)) {
		names.add(groups?.name ?? "cellAt");
	}
	for (const { groups } of bundle.matchAll(
		/\{[^{}]*\bcellAt\s*:\s*(?<name>[\w$]+)[^{}]*\}\s*=/gu,
	)) {
		names.add(groups?.name ?? "cellAt");
	}
	return names;
}

/**
 * The places where the bundle calls `cellAt` on no node: a bare call of `cellAt` or of a name that holds it. Figma
 * throws "in cellAt: Expected node, got undefined" for such a call, and the type check does not see what the bundler
 * emits. A call through `.call(node, …)`, as the bundler writes `node.cellAt?.(…)`, is bound.
 */
export function detachedCellAtCalls(bundle: string): string[] {
	return [...cellAtAliases(bundle)].flatMap((name) =>
		[
			...bundle.matchAll(
				new RegExp(String.raw`(?<![\w$.])${name.replaceAll("$", String.raw`\$`)}\s*\(`, "gu"),
			),
		].map(({ index }) =>
			bundle.slice(Math.max(0, index - 40), index + 20).replaceAll(/\s+/gu, " "),
		),
	);
}

/**
 * How many widgets the bundle registers when it runs, against a fake `figma.widget` with the members the card uses.
 * Figma places an empty card and reports "Could not find widget code to run" when the code registers none.
 */
export function widgetRegistrations(bundle: string): number {
	let registered = 0;
	const widget = {
		register: () => {
			registered += 1;
		},
		h: () => ({}),
		AutoLayout: "AutoLayout",
		SVG: "SVG",
		Text: "Text",
		useWidgetId: () => "0:1",
	};
	vm.runInNewContext(bundle, { figma: { widget } });
	return registered;
}
