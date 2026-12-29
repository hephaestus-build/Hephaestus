import { defineRule, type ESTree } from "@oxlint/plugins";

const OTHER_STEP = /\bbg-(?:muted|accent)\/(?!50\b)[\w.[\]%-]+/u;

/** A gray fill is full or half. More steps look alike, so each screen invents its own. */
export const oneSoftFill = defineRule({
	meta: {
		type: "problem",
		docs: { description: "A gray fill is `bg-muted` or `bg-muted/50`, and never another opacity." },
		messages: {
			otherStep:
				"`{{fill}}` is a gray of its own. Write `bg-muted/50` for a soft fill, or `bg-muted` for the full one.",
		},
	},
	create(context) {
		const check = (node: ESTree.Node, text: string) => {
			const fill = OTHER_STEP.exec(text)?.[0];
			if (fill !== undefined) {
				context.report({ node, messageId: "otherStep", data: { fill } });
			}
		};
		return {
			Literal(node) {
				if (typeof node.value === "string") {
					check(node, node.value);
				}
			},
			TemplateElement(node) {
				check(node, node.value.cooked ?? node.value.raw);
			},
		};
	},
});
