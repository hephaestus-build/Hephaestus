import { readFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

import { defineRule, type ESTree } from "@oxlint/plugins";

import { isRecord } from "../../../src/lib/is-record.ts";

export const KINDS = ["keydown", "focus", "aria", "role", "part"] as const;
export type Kind = (typeof KINDS)[number];
export type Counts = Partial<Record<Kind, number>>;
export type Baseline = Record<string, Counts>;

/** Baseline keys are paths relative to this directory, `webapp/`. */
export const WEBAPP_ROOT = fileURLToPath(new URL("../../../", import.meta.url));
export const BASELINE_FILE = new URL("../../owned-interaction-baseline.json", import.meta.url);

const KEY_HANDLERS = new Set(
	["onKeyDown", "onKeyUp", "onKeyPress"].flatMap((name) => [name, `${name}Capture`]),
);
const KEY_EVENTS = new Set(["keydown", "keyup", "keypress"]);

/** ARIA that says what state a widget is in. Names and descriptions are not counted. */
const ARIA_STATE = new Set([
	"aria-expanded",
	"aria-selected",
	"aria-controls",
	"aria-activedescendant",
	"aria-pressed",
	"aria-checked",
	"aria-current",
]);

/** The widget and composite roles whose keyboard pattern a UI SDK part implements. */
const INTERACTIVE_ROLES = new Set([
	"button",
	"checkbox",
	"combobox",
	"dialog",
	"alertdialog",
	"grid",
	"gridcell",
	"link",
	"listbox",
	"menu",
	"menubar",
	"menuitem",
	"menuitemcheckbox",
	"menuitemradio",
	"option",
	"radio",
	"radiogroup",
	"scrollbar",
	"searchbox",
	"separator",
	"slider",
	"spinbutton",
	"switch",
	"tab",
	"tablist",
	"tabpanel",
	"textbox",
	"toolbar",
	"tree",
	"treegrid",
	"treeitem",
]);

/**
 * A UI SDK part renders its own role, ARIA and `data-slot`. A name is the exception: a name you pass replaces the
 * part's own (`@ui-sdk/react` docs, parts-and-composition.md). Spread props and a local name that shadows an
 * import are not seen.
 */
const PART_NAMES = new Set(["aria-label", "aria-labelledby", "aria-description"]);

function writesPartAttribute(name: string): boolean {
	return (
		name === "role" || name === "data-slot" || (name.startsWith("aria-") && !PART_NAMES.has(name))
	);
}

function isSdkModule(source: string): boolean {
	return source === "@ui-sdk/react" || source.startsWith("@ui-sdk/react/");
}

/** `Tabs` in `<Tabs.List>`, `Button` in `<Button>`; nothing for an intrinsic element or a namespaced name. */
function elementRoot(name: ESTree.JSXElementName): string | undefined {
	if (name.type === "JSXIdentifier") {
		return name.name;
	}
	return name.type === "JSXMemberExpression" ? elementRoot(name.object) : undefined;
}

function isCounts(value: unknown): value is Counts {
	return (
		isRecord(value) &&
		Object.entries(value).every(
			([kind, count]) =>
				(KINDS as readonly string[]).includes(kind) &&
				typeof count === "number" &&
				Number.isInteger(count) &&
				count > 0,
		)
	);
}

export function toBaseline(value: unknown): Baseline {
	if (!isRecord(value)) {
		throw new TypeError("The owned-interaction baseline is a JSON object");
	}
	const baseline: Baseline = {};
	for (const [file, counts] of Object.entries(value)) {
		if (!isCounts(counts)) {
			throw new TypeError(
				`The owned-interaction baseline entry for ${file} maps a kind to a positive count`,
			);
		}
		baseline[file] = counts;
	}
	return baseline;
}

let fileBaseline: Baseline | undefined;

/** Read once per lint process: every linted file looks up its own entry. */
function readBaseline(): Baseline {
	fileBaseline ??= toBaseline(JSON.parse(readFileSync(BASELINE_FILE, "utf8")));
	return fileBaseline;
}

/** The written strings an expression can take: a literal, or the branches of a condition. */
function literalStrings(node: ESTree.Node): string[] {
	if (node.type === "Literal") {
		return typeof node.value === "string" ? [node.value] : [];
	}
	if (node.type === "TemplateLiteral") {
		return node.expressions.length === 0
			? node.quasis.map((quasi) => quasi.value.cooked ?? "")
			: [];
	}
	if (node.type === "ConditionalExpression") {
		return [...literalStrings(node.consequent), ...literalStrings(node.alternate)];
	}
	if (node.type === "LogicalExpression") {
		return [...literalStrings(node.left), ...literalStrings(node.right)];
	}
	if (node.type === "ParenthesizedExpression" || node.type === "TSAsExpression") {
		return literalStrings(node.expression);
	}
	return [];
}

function attributeStrings(value: ESTree.JSXAttribute["value"]): string[] {
	if (value === null) {
		return [];
	}
	if (value.type === "JSXExpressionContainer") {
		return value.expression.type === "JSXEmptyExpression" ? [] : literalStrings(value.expression);
	}
	return literalStrings(value);
}

/** The called name: `addEventListener` in both `addEventListener(…)` and `el.addEventListener(…)`. */
function calleeName(callee: ESTree.Node): string | undefined {
	if (callee.type === "Identifier") {
		return callee.name;
	}
	if (
		callee.type === "MemberExpression" &&
		!callee.computed &&
		callee.property.type === "Identifier"
	) {
		return callee.property.name;
	}
	return undefined;
}

function firstStringArgument(node: ESTree.CallExpression): string | undefined {
	const [first] = node.arguments;
	if (first === undefined || first.type === "SpreadElement") {
		return undefined;
	}
	const [text] = literalStrings(first);
	return text;
}

function callKind(node: ESTree.CallExpression): Kind | undefined {
	const name = calleeName(node.callee);
	if (name === "focus" && node.callee.type === "MemberExpression") {
		return "focus";
	}
	if (name === "addEventListener" && KEY_EVENTS.has(firstStringArgument(node) ?? "")) {
		return "keydown";
	}
	if (
		(name === "setAttribute" || name === "toggleAttribute") &&
		ARIA_STATE.has(firstStringArgument(node) ?? "")
	) {
		return "aria";
	}
	return undefined;
}

function attributeKind(node: ESTree.JSXAttribute): Kind | undefined {
	if (node.name.type !== "JSXIdentifier") {
		return undefined;
	}
	const { name } = node.name;
	if (KEY_HANDLERS.has(name)) {
		return "keydown";
	}
	if (ARIA_STATE.has(name)) {
		return "aria";
	}
	if (name === "role" && attributeStrings(node.value).some((role) => INTERACTIVE_ROLES.has(role))) {
		return "role";
	}
	return undefined;
}

function propertyName(key: ESTree.Node): string | undefined {
	if (key.type === "Identifier") {
		return key.name;
	}
	return key.type === "Literal" && typeof key.value === "string" ? key.value : undefined;
}

/** The file's baseline key: its path from `webapp/`, with `/` on every platform. */
export function baselineKey(filename: string): string {
	return path.relative(WEBAPP_ROOT, filename).split(path.sep).join("/");
}

export const ownedInteraction = defineRule({
	meta: {
		type: "suggestion",
		docs: {
			description:
				"Keyboard handlers, focus moves, ARIA state and interactive roles belong to UI SDK parts, and so do the role, ARIA and `data-slot` on a UI SDK part. Each file may keep only the count that `tools/owned-interaction-baseline.json` records for it, and the baseline equals the code, so it only shrinks.",
		},
		messages: {
			keydown:
				"Keyboard handling belongs to the UI SDK part or `@ui-sdk/core/shortcuts`. See webapp/DESIGN.md § Layers.",
			focus:
				"Focus moves belong to the UI SDK part (initial focus, focus return) or `@ui-sdk/core` focus behaviors. See webapp/DESIGN.md § Layers.",
			aria: "ARIA state belongs to the UI SDK part that owns the state. See webapp/DESIGN.md § Layers.",
			role: "An interactive role belongs to the UI SDK part that implements its pattern. See webapp/DESIGN.md § Layers.",
			part: "A UI SDK part writes its own role, ARIA and data-slot. Pass state through its props, and style it from the data-slot it renders. See webapp/DESIGN.md § Layers.",
			stale:
				"The owned-interaction baseline allows {{allowed}} {{kind}} here and the file has {{found}}. Lower the entry in tools/owned-interaction-baseline.json.",
		},
		// Tests pass their own baseline; the lint config passes none and the rule reads the file.
		schema: [
			{
				type: "object",
				properties: { baseline: { type: "object" } },
				additionalProperties: false,
			},
		],
	},
	create(context) {
		const [options] = context.options;
		const baseline =
			isRecord(options) && options.baseline !== undefined
				? toBaseline(options.baseline)
				: readBaseline();
		const allowance = baseline[baselineKey(context.filename)] ?? {};
		const found: Record<Kind, ESTree.Node[]> = {
			keydown: [],
			focus: [],
			aria: [],
			role: [],
			part: [],
		};
		const sdkNames = new Set<string>();
		// Whether an element is a UI SDK part is known once every import is read.
		const onElements: { node: ESTree.JSXAttribute; root: string; kind: Kind | undefined }[] = [];

		return {
			ImportDeclaration(node) {
				if (isSdkModule(node.source.value)) {
					for (const specifier of node.specifiers) {
						sdkNames.add(specifier.local.name);
					}
				}
			},
			JSXAttribute(node) {
				const kind = attributeKind(node);
				const root =
					node.parent.type === "JSXOpeningElement" ? elementRoot(node.parent.name) : undefined;
				if (
					root !== undefined &&
					node.name.type === "JSXIdentifier" &&
					writesPartAttribute(node.name.name)
				) {
					onElements.push({ node, root, kind });
				} else if (kind !== undefined) {
					found[kind].push(node);
				}
			},
			// A prop in an object literal reaches the element through a spread or a props merge.
			Property(node) {
				if (node.parent.type !== "ObjectExpression" || node.computed) {
					return;
				}
				const name = propertyName(node.key) ?? "";
				if (KEY_HANDLERS.has(name)) {
					found.keydown.push(node);
				} else if (ARIA_STATE.has(name)) {
					found.aria.push(node);
				} else if (
					name === "role" &&
					literalStrings(node.value).some((role) => INTERACTIVE_ROLES.has(role))
				) {
					found.role.push(node);
				}
			},
			CallExpression(node) {
				const kind = callKind(node);
				if (kind !== undefined) {
					found[kind].push(node);
				}
			},
			"Program:exit"() {
				// On a UI SDK part, the attribute counts as `part` only.
				for (const { node, root, kind } of onElements) {
					const counted = sdkNames.has(root) ? "part" : kind;
					if (counted !== undefined) {
						found[counted].push(node);
					}
				}
				for (const kind of KINDS) {
					const allowed = allowance[kind] ?? 0;
					const nodes = found[kind].toSorted((a, b) => a.start - b.start);
					if (nodes.length < allowed) {
						context.report({
							messageId: "stale",
							data: { allowed: String(allowed), kind, found: String(nodes.length) },
							loc: { line: 1, column: 0 },
						});
					}
					for (const node of nodes.slice(allowed)) {
						context.report({ node, messageId: kind });
					}
				}
			},
		};
	},
});
