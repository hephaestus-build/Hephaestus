import { defineConfig } from "@hey-api/openapi-ts";

/**
 * The plugin uses the host API with the member's paired editor session.
 * No `@hey-api/transformers`: the panel passes answers to the main thread
 * as messages, so it keeps the wire's ISO strings and the types say so.
 */
export default defineConfig({
	input: "../../server/openapi.yaml",
	output: {
		path: "../../figma-plugin/src/api",
		entryFile: false,
		module: { extension: ".js" },
		postProcess: [
			{
				command: "oxfmt",
				args: ["--config", "./oxfmt.generated.json", "--disable-nested-config", "{{path}}"],
			},
		],
	},
	parser: { filters: { tags: { include: ["Host"] } } },
	plugins: ["@hey-api/typescript", "@hey-api/client-fetch", "@hey-api/sdk"],
});
