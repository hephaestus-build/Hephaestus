import { defineRule, type ESTree } from "@oxlint/plugins";

import { propertyName } from "../property.ts";

const STORY_SUFFIX = /\.stories\.[cm]?[jt]sx?$/u;

/** The meta's object: a CSF 3 literal, or the argument of CSF 4's `preview.meta(…)`. */
function objectExpression(expression: ESTree.Expression | null | undefined) {
	let current = expression;
	if (
		current?.type === "CallExpression" &&
		current.callee.type === "MemberExpression" &&
		current.callee.property.type === "Identifier" &&
		current.callee.property.name === "meta" &&
		current.arguments[0]?.type === "ObjectExpression"
	) {
		return current.arguments[0];
	}
	while (
		current?.type === "TSSatisfiesExpression" ||
		current?.type === "TSAsExpression" ||
		current?.type === "TSInstantiationExpression"
	) {
		current = current.expression;
	}
	return current?.type === "ObjectExpression" ? current : undefined;
}

export const preferAutoStoryTitle = defineRule({
	meta: {
		type: "suggestion",
		docs: {
			description:
				"Omit the Storybook meta title. The file and its Storybook group supply the title.",
		},
		messages: {
			explicit:
				"Remove `title`. Storybook uses the file and its group. See Find a story in webapp/DESIGN.md.",
		},
	},
	create(context) {
		if (!STORY_SUFFIX.test(context.filename)) {
			return {};
		}
		return {
			VariableDeclarator(node) {
				if (node.id.type !== "Identifier" || node.id.name !== "meta") {
					return;
				}
				const title = objectExpression(node.init)?.properties.find(
					(property) => property.type === "Property" && propertyName(property) === "title",
				);
				if (title !== undefined) {
					context.report({ node: title, messageId: "explicit" });
				}
			},
		};
	},
});
