import { createRequire } from "node:module";
import path from "node:path";
import { defineMain } from "@storybook/react-vite/node";

const require = createRequire(import.meta.url);

function getAbsolutePath(value: string): string {
	return path.dirname(require.resolve(path.join(value, "package.json")));
}

/**
 * Titles start below `src/components`, as in the webapp: `context/ContextView`. The stories render
 * presentational components with fixtures and no worker, no Chrome API and no network.
 */
export default defineMain({
	stories: [{ directory: "../src/components", files: "**/*.stories.@(ts|tsx)" }],
	addons: [
		getAbsolutePath("@storybook/addon-docs"),
		getAbsolutePath("@storybook/addon-a11y"),
		getAbsolutePath("@storybook/addon-vitest"),
		getAbsolutePath("@storybook/addon-themes"),
	],
	core: { disableTelemetry: true },
	framework: { name: getAbsolutePath("@storybook/react-vite"), options: {} },
	// Docgen reads props with the TypeScript compiler API, which the workspace's TypeScript 7.0 lacks.
	typescript: { docgenSpecifier: "@typescript/typescript6" },
});
