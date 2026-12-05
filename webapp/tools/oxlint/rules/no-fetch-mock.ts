import { type Context, defineRule, type ESTree, type Scope } from "@oxlint/plugins";

import { memberName } from "../property.ts";

function isBrowserGlobal(context: Context, node: ESTree.Node | undefined): boolean {
	return (
		node?.type === "Identifier" &&
		(node.name === "globalThis" || node.name === "window") &&
		context.sourceCode.isGlobalReference(node)
	);
}

function isVitest(context: Context, node: ESTree.Node): boolean {
	if (node.type !== "Identifier") {
		return false;
	}
	for (let scope: Scope | null = context.sourceCode.getScope(node); scope; scope = scope.upper) {
		const variable = scope.set.get(node.name);
		if (variable !== undefined && variable.defs.length > 0) {
			return variable.defs.some(
				({ node: binding, parent }) =>
					binding.type === "ImportSpecifier" &&
					binding.imported.type === "Identifier" &&
					(binding.imported.name === "vi" || binding.imported.name === "vitest") &&
					parent?.type === "ImportDeclaration" &&
					parent.source.value === "vitest",
			);
		}
	}
	return node.name === "vi" || node.name === "vitest";
}

function isFetchName(node: ESTree.Node | undefined): boolean {
	return (
		(node?.type === "Literal" && node.value === "fetch") ||
		(node?.type === "TemplateLiteral" &&
			node.expressions.length === 0 &&
			node.quasis[0]?.value.cooked === "fetch")
	);
}

export const noFetchMock = defineRule({
	meta: {
		type: "problem",
		docs: { description: "Webapp tests mock the network with MSW." },
		messages: { mock: "Use an MSW handler instead of replacing the browser's fetch in a test." },
	},
	create(context) {
		return {
			CallExpression(node) {
				const { callee, arguments: args } = node;
				if (callee.type !== "MemberExpression") {
					return;
				}
				const method = memberName(callee);
				const targetsFetch =
					(method === "stubGlobal" && isFetchName(args[0])) ||
					(method === "spyOn" && isFetchName(args[1]) && isBrowserGlobal(context, args[0]));
				if (targetsFetch && isVitest(context, callee.object)) {
					context.report({ node, messageId: "mock" });
				}
			},
			AssignmentExpression(node) {
				const { left } = node;
				if (
					left.type === "MemberExpression" &&
					memberName(left) === "fetch" &&
					isBrowserGlobal(context, left.object)
				) {
					context.report({ node, messageId: "mock" });
				}
			},
		};
	},
});
