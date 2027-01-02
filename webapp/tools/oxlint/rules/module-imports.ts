import path from "node:path";
import { defineRule } from "@oxlint/plugins";
import { baseline, project } from "../../../../scripts/web-modules.ts";

const root = path.resolve(import.meta.dirname, "../../../..");
let workspace: ReturnType<typeof project> | undefined;
export const moduleImports = defineRule({
	meta: {
		type: "problem",
		docs: { description: "Use a module through its public files in dependency order." },
		messages: { boundary: "{{reason}}" },
	},
	create(context) {
		return {
			Program(node) {
				const file = path
					.relative(path.join(root, "webapp/src"), context.filename)
					.split(path.sep)
					.join("/");
				if (file.startsWith("../") && !file.startsWith("../../extension/src/")) {
					return;
				}
				workspace ??= project(root);
				for (const reason of workspace.inspect(file, context.sourceCode.text).violations) {
					if (!baseline.includes(reason)) {
						context.report({ node, messageId: "boundary", data: { reason } });
					}
				}
			},
		};
	},
});
