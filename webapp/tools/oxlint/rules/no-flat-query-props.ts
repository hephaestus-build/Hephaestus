import { defineRule, type ESTree } from "@oxlint/plugins";
import { propertyName } from "../property.ts";

const flatName = /^(?:is(?:[A-Z]\w*)?(?:Loading|Pending|Error|ing)|saving)$/u;

/** Skeletons can take loading alone. A failure and a retry belong to the same read. */
function hasReadProps(parent: ESTree.Node) {
	let members;
	if (parent.type === "TSInterfaceBody") {
		members = parent.body;
	} else if (parent.type === "TSTypeLiteral") {
		members = parent.members;
	} else {
		return false;
	}
	return members.some(
		(member) =>
			member.type === "TSPropertySignature" &&
			/^(?:error|loadError|loadFailure|onRetry|retryPending)$/u.test(propertyName(member) ?? ""),
	);
}

export const noFlatQueryProps = defineRule({
	meta: {
		type: "problem",
		docs: { description: "Pass a query as PanelState and use pending for a write." },
		messages: {
			flat: "Replace {{name}} with a PanelState for a query, or use pending for a write. See DESIGN.md, Component contract.",
		},
	},
	create(context) {
		const file = /(?:^|\/)src\/(?:components\/|(?=(?:areas|modules)\/))(?<file>.+)$/u.exec(
			context.filename.replaceAll("\\", "/"),
		)?.groups?.file;
		if (
			file === undefined ||
			file.startsWith("ui/") ||
			// The hooks and helpers of an area or a module are no more components than `src/lib` is.
			/^areas\/(?:[^/]+\/){1,2}(?:hooks|lib)\//u.test(file) ||
			/^modules\/(?:.+\/)?use-[^/]+\.tsx?$/u.test(file) ||
			/\.(?:test|stories)\.tsx?$/u.test(file)
		) {
			return {};
		}
		return {
			TSPropertySignature(node) {
				if (node.typeAnnotation?.typeAnnotation.type !== "TSBooleanKeyword") {
					return;
				}
				const name = propertyName(node);
				if (
					name === undefined ||
					!(flatName.test(name) || (name === "loading" && hasReadProps(node.parent)))
				) {
					return;
				}
				context.report({ node: node.key, messageId: "flat", data: { name } });
			},
		};
	},
});
