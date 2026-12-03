import { defineConfig } from "@hey-api/openapi-ts";

/**
 * The host API only (the `Host` tag, ADR 0166), generated a third time for the Figma plugin, which acts with a team
 * grant and never with an account session. No `@hey-api/transformers`: the panel passes answers to the main thread
 * as messages, so it keeps the wire's ISO strings and the types say so.
 */
export default defineConfig({
	input: "../../server/openapi.yaml",
	output: {
		path: "../../figma-plugin/src/api",
		entryFile: false,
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
