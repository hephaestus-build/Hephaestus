import path from "node:path";

import { storybookTest } from "@storybook/addon-vitest/vitest-plugin";
import { defineConfig } from "vite-plus";
import { playwright } from "vite-plus/test/browser-playwright";

import uiSdk from "@ui-sdk/react/package.json" with { type: "json" };
import pkg from "./package.json" with { type: "json" };
import { appSourcePlugins } from "./vite.shared.ts";

const runtimeDeps = Object.keys(pkg.dependencies);
// `@ui-sdk/react` has no root export, so each subpath is pre-bundled. The agent entry is one of them:
// the page proposal stories reach it through `src/lib/page-tools/`, and `createHistory` accepts only
// an agent from the same copy of the core.
const uiSdkParts = Object.keys(uiSdk.exports)
	.filter((subpath) => subpath !== "./package.json")
	.map((subpath) => `@ui-sdk/react${subpath.slice(1)}`);

export default defineConfig({
	plugins: [
		...appSourcePlugins(),
		storybookTest({
			configDir: path.join(import.meta.dirname, ".storybook"),
			storybookScript: "vp run storybook:dev --ci",
		}),
	],
	resolve: {
		tsconfigPaths: true,
	},
	optimizeDeps: {
		noDiscovery: true,
		include: [
			// `@shadcn/react` has no root export; only the subpath the app imports can be pre-bundled.
			...runtimeDeps.filter(
				(dependency) =>
					dependency !== "monaco-editor" &&
					dependency !== "@shadcn/react" &&
					dependency !== "@ui-sdk/react",
			),
			"@shadcn/react/questionnaire",
			...uiSdkParts,
			// Base UI, TanStack Store and Recharts import React's shim; it is not an app dependency.
			"@base-ui/react > use-sync-external-store/shim",
			"@base-ui/react > use-sync-external-store/shim/with-selector",
		],
	},
	test: {
		name: "storybook",
		maxWorkers: 2,
		isolate: false,
		browser: {
			enabled: true,
			headless: true,
			provider: playwright({
				contextOptions: { reducedMotion: "reduce" },
			}),
			instances: [{ browser: "chromium" }],
		},
		setupFiles: [".storybook/vitest.setup.ts"],
		reporters: ["default", "junit"],
		outputFile: {
			junit: "./test-results/junit-storybook.xml",
		},
	},
});
