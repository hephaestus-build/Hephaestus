import { defineRule, type ESTree } from "@oxlint/plugins";

import { memberName } from "../property.ts";

const WORKSPACE_ROLES = new Set(["ADMIN", "MEMBER", "OWNER"]);

/** `role`, `readerRole` and `membership.role` all hold a role; `to` and `kind` do not. */
const holdsRole = (name: string | undefined) =>
	name === "role" || (name?.endsWith("Role") ?? false);

function comparesRole(member: ESTree.Node, literal: ESTree.Node): boolean {
	const expression = member.type === "ChainExpression" ? member.expression : member;
	const namesRole =
		(expression.type === "MemberExpression" && holdsRole(memberName(expression))) ||
		(expression.type === "Identifier" && holdsRole(expression.name));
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
		messages: {
			role: "Use the shared workspace role helpers in src/modules/organizations/workspaces/shared/workspace-roles.ts.",
		},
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
