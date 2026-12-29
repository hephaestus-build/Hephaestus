import path from "node:path";
import { fileURLToPath } from "node:url";

import { type Context, defineRule, type ESTree } from "@oxlint/plugins";

import { importedBinding, variableOf } from "./no-ichnaea-statistics.ts";

type Kind = "keydown" | "focus" | "aria" | "role" | "part";

export const WEBAPP_ROOT = fileURLToPath(new URL("../../../", import.meta.url));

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

/**
 * Attributes that a UI SDK docs page itself writes on a part, so a caller that writes them owns nothing. Each entry
 * names one part and one attribute value, and cites its page in `@ui-sdk/react/docs/components/`. Only documented
 * usage belongs here.
 */
const DOCUMENTED_PART_ATTRIBUTES = [
	// scroll-area.md: `<ScrollAreaViewport role="region" aria-label="…">` makes a named scroller a landmark.
	{ part: "ScrollAreaViewport", attribute: "role", value: "region" },
] as const;

/** `part` is the exported name of the element's import; `<Part.Slot>` never matches. */
function isAllowedPartAttribute(
	file: string,
	part: string | undefined,
	node: ESTree.JSXAttribute,
): boolean {
	// A request can outlive the SDK press. Only the controls with an explicit pending prop
	// report that work (switch.md, Saving on Toggle). The SDK still owns checked and disabled.
	if (
		((part === "Switch" && file === "src/components/ui/switch.tsx") ||
			(part === "Button" && file === "src/components/ui/button.tsx") ||
			(part === "SelectTrigger" && file === "src/components/ui/select.tsx")) &&
		node.parent.type === "JSXOpeningElement" &&
		node.parent.name.type === "JSXIdentifier" &&
		node.name.type === "JSXIdentifier" &&
		node.name.name === "aria-busy" &&
		node.value?.type === "JSXExpressionContainer"
	) {
		return true;
	}
	return DOCUMENTED_PART_ATTRIBUTES.some(
		(entry) =>
			entry.part === part &&
			node.parent.type === "JSXOpeningElement" &&
			node.parent.name.type === "JSXIdentifier" &&
			node.name.type === "JSXIdentifier" &&
			entry.attribute === node.name.name &&
			node.value?.type === "Literal" &&
			entry.value === node.value.value,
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
	if (callee.type === "MemberExpression") {
		return callee.computed ? literalStrings(callee.property)[0] : propertyName(callee.property);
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

/**
 * A call of UI SDK's `definePrimitive`. Inside one, the two forms that UI SDK documents do not count
 * (`@ui-sdk/core` docs, core.md):
 *
 * - ARIA state in the object that a slot's `attrs` returns: § Define a Primitive, § Roles, Focus and Keys.
 * - `roving.focus(key)`: § Add a Key, § Focus Items That Come and Go.
 */
function isDefinePrimitive(context: Context, node: ESTree.Node): boolean {
	if (node.type !== "CallExpression" || node.callee.type !== "Identifier") {
		return false;
	}
	const binding = importedBinding(context, node.callee);
	return binding?.module === "@ui-sdk/core" && binding.name === "definePrimitive";
}

/** `roving.focus(…)` or `<anything>.roving.focus(…)`, for a call already known to be a focus move. */
function isRovingFocusInPrimitive(context: Context, node: ESTree.CallExpression): boolean {
	if (node.callee.type !== "MemberExpression" || calleeName(node.callee.object) !== "roving") {
		return false;
	}
	let ancestor: ESTree.Node = node.parent;
	while (ancestor.type !== "Program" && !isDefinePrimitive(context, ancestor)) {
		ancestor = ancestor.parent;
	}
	return ancestor.type !== "Program";
}

const FUNCTIONS = new Set(["ArrowFunctionExpression", "FunctionExpression", "FunctionDeclaration"]);

/** The call that takes `function_` as its option `name`: `call({ name: function_ })`. */
function callWithOption(function_: ESTree.Node, name: string): ESTree.Node | undefined {
	const property = function_.parent;
	return property?.type === "Property" && !property.computed && propertyName(property.key) === name
		? (property.parent.parent ?? undefined)
		: undefined;
}

/** A key of the object that `attrs` returns, in `slot({ attrs })`, where `slot` is the parameter of `slots`. */
function isSlotAttribute(context: Context, object: ESTree.ObjectExpression): boolean {
	let returning: ESTree.Node = object.parent;
	if (returning.type === "ReturnStatement") {
		while (returning.type !== "Program" && !FUNCTIONS.has(returning.type)) {
			returning = returning.parent;
		}
	}
	const slotCall = callWithOption(returning, "attrs");
	if (slotCall?.type !== "CallExpression" || slotCall.callee.type !== "Identifier") {
		return false;
	}
	const slots = variableOf(context, slotCall.callee)?.defs[0]?.node;
	const primitive = slots && callWithOption(slots, "slots");
	return primitive !== undefined && isDefinePrimitive(context, primitive);
}

export const ownedInteraction = defineRule({
	meta: {
		type: "suggestion",
		docs: {
			description:
				"Keyboard handlers, focus moves, ARIA state and interactive roles belong to UI SDK parts, and so do the role, ARIA and `data-slot` on a UI SDK part.",
		},
		messages: {
			keydown:
				"Keyboard handling belongs to the UI SDK part or `@ui-sdk/core/shortcuts`. See webapp/DESIGN.md § Layers.",
			focus:
				"Focus moves belong to the UI SDK part (initial focus, focus return) or `@ui-sdk/core` focus behaviors. See webapp/DESIGN.md § Layers.",
			aria: "ARIA state belongs to the UI SDK part that owns the state. See webapp/DESIGN.md § Layers.",
			role: "An interactive role belongs to the UI SDK part that implements its pattern. See webapp/DESIGN.md § Layers.",
			part: "A UI SDK part writes its own role, ARIA and data-slot. Pass state through its props, and style it from the data-slot it renders. See webapp/DESIGN.md § Layers.",
		},
		schema: [],
	},
	create(context) {
		const file = path.relative(WEBAPP_ROOT, context.filename).split(path.sep).join("/");
		// The local name of each UI SDK import, mapped to the name its module exports.
		const sdkNames = new Map<string, string | undefined>();
		// Whether an element is a UI SDK part is known once every import is read.
		const onElements: { node: ESTree.JSXAttribute; root: string; kind: Kind | undefined }[] = [];

		return {
			ImportDeclaration(node) {
				if (isSdkModule(node.source.value)) {
					for (const specifier of node.specifiers) {
						sdkNames.set(
							specifier.local.name,
							specifier.type === "ImportSpecifier" ? propertyName(specifier.imported) : undefined,
						);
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
					context.report({ node, messageId: kind });
				}
			},
			// A prop in an object literal reaches the element through a spread or a props merge.
			Property(node) {
				if (node.parent.type !== "ObjectExpression") {
					return;
				}
				const name = node.computed
					? (literalStrings(node.key)[0] ?? "")
					: (propertyName(node.key) ?? "");
				if (KEY_HANDLERS.has(name)) {
					context.report({ node, messageId: "keydown" });
				} else if (ARIA_STATE.has(name)) {
					if (!isSlotAttribute(context, node.parent)) {
						context.report({ node, messageId: "aria" });
					}
				} else if (
					name === "role" &&
					literalStrings(node.value).some((role) => INTERACTIVE_ROLES.has(role))
				) {
					context.report({ node, messageId: "role" });
				}
			},
			CallExpression(node) {
				const kind = callKind(node);
				if (kind !== undefined && !(kind === "focus" && isRovingFocusInPrimitive(context, node))) {
					context.report({ node, messageId: kind });
				}
			},
			"Program:exit"() {
				// On a UI SDK part, the attribute counts as `part` only.
				for (const { node, root, kind } of onElements) {
					if (sdkNames.has(root) && isAllowedPartAttribute(file, sdkNames.get(root), node)) {
						continue;
					}
					const counted = sdkNames.has(root) ? "part" : kind;
					if (counted !== undefined) {
						context.report({ node, messageId: counted });
					}
				}
			},
		};
	},
});
