import { createRequire } from "node:module";
import path from "node:path";
import { defineMain } from "@storybook/react-vite/node";
import { mergeConfig } from "vite";

import { storybookChunkBudgets } from "./chunk-budgets.ts";

const require = createRequire(import.meta.url);

function getAbsolutePath(value: string): string {
	return path.dirname(require.resolve(path.join(value, "package.json")));
}
export default defineMain({
	// A title starts at the segment that says something: `ai-models/admin/workspace-llm/ModelPicker`, not
	// `areas/ai-models/admin/workspace-llm/ModelPicker`; the runtime's few stories keep their `runtime` root.
	stories: [
		{ directory: "../src/components", files: "**/*.@(mdx|stories.ts|stories.tsx)" },
		{ directory: "../src/areas", files: "**/*.stories.@(ts|tsx)" },
		{ directory: "../src/runtime", titlePrefix: "runtime", files: "**/*.stories.@(ts|tsx)" },
	],
	storySorts: [
		{
			order: [
				"design-system",
				["Foundations", "Library"],
				"ui",
				"brand",
				"icons",
				"common",
				"layout",
				"command-palette",
				"keyboard-shortcuts",
				"practice-vocabulary",
				"*",
				"runtime",
			],
		},
		{ method: "alphabetical" },
	],
	addons: [
		getAbsolutePath("@storybook/addon-docs"),
		getAbsolutePath("@storybook/addon-a11y"),
		getAbsolutePath("@chromatic-com/storybook"),
		getAbsolutePath("@storybook/addon-vitest"),
		getAbsolutePath("@storybook/addon-themes"),
	],
	features: { sidebarOnboardingChecklist: false },
	core: { disableTelemetry: true },
	framework: {
		name: getAbsolutePath("@storybook/react-vite"),
		options: {},
	},
	// Docgen reads props with the TypeScript compiler API, which the workspace's TypeScript 7.0 lacks.
	typescript: { docgenSpecifier: "@typescript/typescript6" },
	// The MSW worker, for stories and story tests only: outside Vite's `public/`, the app build never
	// ships it.
	staticDirs: ["./public"],
	// Pre-bundling prevents Vite from reloading the page while browser-mode tests are running.
	viteFinal: (viteConfig) => {
		viteConfig.build ??= {};
		viteConfig.build.rolldownOptions ??= {};
		// The budget plugin checks every chunk, failing unknown oversize or growth in the two
		// monolithic tool assets. Replace only Vite's redundant aggregate warning, not other logs.
		viteConfig.build.rolldownOptions.onLog = (level, log, handler) => {
			if (
				log.plugin === "builtin:vite-reporter" &&
				log.message.startsWith("\n(!) Some chunks are larger than 500 kB after minification.")
			) {
				return;
			}
			handler(level, log);
		};
		// The story index lists every story with its preload dependencies, so it grows with each story.
		// It is application code: its own chunk keeps it out of the preview runtime's tooling budget.
		viteConfig.build.rolldownOptions.output ??= {};
		const { output } = viteConfig.build.rolldownOptions;
		if (Array.isArray(output)) {
			throw new TypeError("Storybook builds one Rolldown output");
		}
		// The upstream UI's shared dependencies stay in separate chunks, so modules must still run in source order.
		output.strictExecutionOrder = true;
		const splitting = typeof output.codeSplitting === "object" ? output.codeSplitting : {};
		output.codeSplitting = {
			...splitting,
			groups: [
				...(splitting.groups ?? []),
				{ name: "storybook-stories", test: /storybook-stories\.js$/u },
				// The network mock is a test tool that only route-level stories still load, so it stays out
				// of the preview runtime chunk and its tooling budget.
				{ name: "msw", test: /\/node_modules\/(?:msw|@mswjs\/interceptors)\//u },
				// UI SDK requests the code of a drawer's sheet when the first drawer mounts, and keeps the drawer
				// hidden until then. The page is still meanwhile, so a play would start and find no drawer. In
				// one chunk with the drawer, the sheet needs no request of its own.
				{
					name: "ui-sdk-popups",
					test: /\/node_modules\/@ui-sdk\/core\/dist\/(?:components\/drawer|foundation\/popups)\//u,
				},
				// Preserve the upstream UI module boundary without recursively merging its shared dependencies.
				{
					name: "storybook-components",
					test: /\/node_modules\/storybook\/dist\/components\/index\.js$/u,
					includeDependenciesRecursively: false,
				},
			],
		};
		// The bundle budget and release inventory describe the SPA. The preview has its own chunk budgets.
		viteConfig.plugins = (viteConfig.plugins ?? []).filter(
			(plugin) =>
				!(
					typeof plugin === "object" &&
					plugin !== null &&
					"name" in plugin &&
					(plugin.name === "bundle-budget" || plugin.name === "bundle-packages")
				),
		);
		viteConfig.plugins.push(storybookChunkBudgets());
		viteConfig.optimizeDeps ??= {};
		viteConfig.optimizeDeps.include = [
			...(viteConfig.optimizeDeps.include ?? []),
			"@tanstack/react-query-devtools",
			"@tanstack/react-router-devtools",
		];
		// Stories render the form contract; the production runtime check exercises Monaco itself.
		return mergeConfig(viteConfig, {
			resolve: {
				alias: [
					{
						find: /^@\/components\/common\/CodeEditor$/u,
						replacement: path.resolve(import.meta.dirname, "../src/test/code-editor.mock.tsx"),
					},
				],
			},
		});
	},
});
