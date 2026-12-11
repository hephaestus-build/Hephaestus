import { defineRule, type ESTree } from "@oxlint/plugins";

import { propertyName } from "../property.ts";

/** Whether an expression can evaluate to a destructive variant, such as `"destructive-outline"`: the literal, or a branch of `?:`, `&&` or `||`. */
function canBeDestructive(node: ESTree.Node): boolean {
	if (node.type === "Literal") {
		return typeof node.value === "string" && node.value.startsWith("destructive");
	}
	if (node.type === "ConditionalExpression") {
		return canBeDestructive(node.consequent) || canBeDestructive(node.alternate);
	}
	if (node.type === "LogicalExpression") {
		return canBeDestructive(node.left) || canBeDestructive(node.right);
	}
	return false;
}

export const destructiveIsAButton = defineRule({
	meta: {
		type: "problem",
		docs: {
			description:
				'The destructive look belongs to `<Button variant="destructive">` only, never to `buttonVariants()` on a link or another element. The confirm sweep over the pages that `open_page` opens finds a destructive control by the Button\'s `data-variant`, and fails it when it has no `data-agent-confirm` (ADR 0170 decision 3). A destructive look on another element hides that control from the sweep.',
		},
		messages: {
			notAButton:
				'Use `<Button variant="destructive">` with its `data-agent-confirm` sentence, so the confirm sweep can find this control.',
		},
	},
	create(context) {
		return {
			CallExpression(node) {
				if (node.callee.type !== "Identifier" || node.callee.name !== "buttonVariants") {
					return;
				}
				const [options] = node.arguments;
				if (options?.type !== "ObjectExpression") {
					return;
				}
				for (const property of options.properties) {
					if (
						property.type === "Property" &&
						propertyName(property) === "variant" &&
						canBeDestructive(property.value)
					) {
						context.report({ node: property, messageId: "notAButton" });
					}
				}
			},
		};
	},
});
