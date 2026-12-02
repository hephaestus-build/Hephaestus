import { defineRule, type ESTree } from "@oxlint/plugins";

/** A name that says a request is in flight, such as `isPending`, `submitting` or `isDeletePending`. */
const IN_FLIGHT = /pending|submitting|saving|deleting|removing|disconnecting|resetting|busy/iu;

/** Whether the expression names a request in flight: an identifier, or a member's property. */
function namesRequestInFlight(node: ESTree.Node): boolean {
	if (node.type === "Identifier") {
		return IN_FLIGHT.test(node.name);
	}
	if (node.type === "MemberExpression") {
		return (
			(node.property.type === "Identifier" && IN_FLIGHT.test(node.property.name)) ||
			namesRequestInFlight(node.object)
		);
	}
	if (node.type === "LogicalExpression" || node.type === "BinaryExpression") {
		return namesRequestInFlight(node.left) || namesRequestInFlight(node.right);
	}
	if (node.type === "UnaryExpression") {
		return namesRequestInFlight(node.argument);
	}
	if (node.type === "ChainExpression" || node.type === "ParenthesizedExpression") {
		return namesRequestInFlight(node.expression);
	}
	if (node.type === "ConditionalExpression") {
		return [node.test, node.consequent, node.alternate].some(namesRequestInFlight);
	}
	return false;
}

function attribute(
	opening: ESTree.JSXOpeningElement,
	name: string,
): ESTree.JSXAttribute | undefined {
	return opening.attributes.find(
		(candidate): candidate is ESTree.JSXAttribute =>
			candidate.type === "JSXAttribute" &&
			candidate.name.type === "JSXIdentifier" &&
			candidate.name.name === name,
	);
}

export const confirmKeepsFocus = defineRule({
	meta: {
		type: "problem",
		docs: {
			description:
				"A confirmation's action whose request is in flight takes `pending`. A native `disabled` drops the focus of the reader who just pressed it: Chrome moves focus off a disabled button, to the page, while the dialog is still open (#5863).",
		},
		messages: {
			disabledWhilePending:
				"Pass `pending={…}` for the request in flight instead of putting it in `disabled`. `pending` blocks a second press and keeps the focus on the action. Keep `disabled` for a reason the admin can fix, such as an unchecked confirmation.",
		},
	},
	create(context) {
		return {
			JSXOpeningElement(node) {
				if (node.name.type !== "JSXIdentifier" || node.name.name !== "AlertDialogAction") {
					return;
				}
				const disabled = attribute(node, "disabled");
				if (
					disabled?.value?.type !== "JSXExpressionContainer" ||
					disabled.value.expression.type === "JSXEmptyExpression" ||
					attribute(node, "pending") !== undefined
				) {
					return;
				}
				if (namesRequestInFlight(disabled.value.expression)) {
					context.report({ node: disabled, messageId: "disabledWhilePending" });
				}
			},
		};
	},
});
