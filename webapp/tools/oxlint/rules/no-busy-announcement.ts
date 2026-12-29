import { defineRule, type ESTree } from "@oxlint/plugins";

function attribute(node: ESTree.JSXElement, name: string) {
	return node.openingElement.attributes.find(
		(attr) =>
			attr.type === "JSXAttribute" && attr.name.type === "JSXIdentifier" && attr.name.name === name,
	);
}

export const noBusyAnnouncement = defineRule({
	meta: {
		type: "problem",
		docs: { description: "Keep loading announcements outside busy regions." },
		messages: {
			busy: "A busy region can hold back its loading message. Use LoadingRegion around the placeholders or put the status outside the busy content.",
		},
		schema: [],
	},
	create(context) {
		return {
			JSXElement(node) {
				const busy = attribute(node, "aria-busy");
				if (busy?.type !== "JSXAttribute") {
					return;
				}
				const { value } = busy;
				if (
					value &&
					!(value.type === "Literal" && value.value === "true") &&
					!(
						value.type === "JSXExpressionContainer" &&
						value.expression.type === "Literal" &&
						value.expression.value === true
					)
				) {
					return;
				}
				for (const child of node.children) {
					if (child.type !== "JSXElement") {
						continue;
					}
					const role = attribute(child, "role");
					const classes = attribute(child, "className");
					const status =
						role?.type === "JSXAttribute" &&
						role.value?.type === "Literal" &&
						role.value.value === "status";
					const hidden =
						classes?.type === "JSXAttribute" &&
						classes.value?.type === "Literal" &&
						classes.value.value === "sr-only";
					if (
						status ||
						(hidden &&
							child.children.some(
								(part) => part.type === "JSXText" && /^\s*(?:Loading|Checking)\b/u.test(part.value),
							))
					) {
						context.report({ node: child, messageId: "busy" });
					}
				}
			},
		};
	},
});
