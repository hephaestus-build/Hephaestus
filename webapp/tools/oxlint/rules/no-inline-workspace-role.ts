import { defineRule, type ESTree } from "@oxlint/plugins";

import { memberName } from "../property.ts";

const WORKSPACE_ROLES = new Set(["ADMIN", "MEMBER", "OWNER"]);

function comparesRole(member: ESTree.Node, literal: ESTree.Node): boolean {
	const expression = member.type === "ChainExpression" ? member.expression : member;
	const namesRole =
		(expression.type === "MemberExpression" && memberName(expression) === "role") ||
		(expression.type === "Identifier" && expression.name === "role");
	return (
		namesRole &&
		literal.type === "Literal" &&
		typeof literal.value === "string" &&
		WORKSPACE_ROLES.has(literal.value)
	);
}

export const noInlineWorkspaceRole = defineRule({
	meta: {
		type: "problem",
		docs: { description: "Workspace access decisions use the shared workspace role helpers." },
		messages: { role: "Use the shared workspace role helpers in src/lib/workspace-roles.ts." },
	},
	create(context) {
		return {
			BinaryExpression(node) {
				if (
					(node.operator === "===" || node.operator === "!==") &&
					(comparesRole(node.left, node.right) || comparesRole(node.right, node.left))
				) {
					context.report({ node, messageId: "role" });
				}
			},
		};
	},
});
