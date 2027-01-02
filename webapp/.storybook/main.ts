import { createRequire } from "node:module";
import path from "node:path";
import { defineMain } from "@storybook/react-vite/node";
import { mergeConfig } from "vite";

// oxlint-disable-next-line import/no-relative-parent-imports -- Use the same task names as the library.
import { groups } from "../src/stories/primitive-groups.ts";
// oxlint-disable-next-line import/no-relative-parent-imports -- Storybook loads this configuration outside the app resolver.
import { productAreas, patternGroups } from "../src/stories/story-groups.ts";
import { storybookChunkBudgets } from "./chunk-budgets.ts";
import { sharedStories, componentIndex, indexedImports, reviewIndex } from "./shared-stories.ts";

const require = createRequire(import.meta.url);

function getAbsolutePath(value: string): string {
	return path.dirname(require.resolve(path.join(value, "package.json")));
}
const toolOrder = [
	"Overview",
	"Foundations",
	"Components",
	"Items",
	"Citations",
	"Feedback",
	"Examples",
];
const shared = sharedStories();

export default defineMain({
	stories: [
		{
			directory: "../src/components/design-system",
			titlePrefix: "foundations",
			files: "**/*.@(mdx|stories.ts|stories.tsx)",
		},
		{
			directory: "../src/components",
			titlePrefix: "foundations",
			files: "@(brand|icons)/**/*.stories.@(ts|tsx)",
		},
		...shared.entries,
		{ directory: "../src/areas", titlePrefix: "areas", files: "**/*.stories.@(ts|tsx)" },
		{ directory: "../src/modules", titlePrefix: "areas", files: "**/*.stories.@(ts|tsx)" },
		{
			directory: "../src/components/figma",
			titlePrefix: "integrations/Figma/Plugin",
			files: "**/*.stories.@(ts|tsx)",
		},
	],
	storySorts: [
		{
			order: [
				"foundations",
				[
					"Start",
					"Review",
					"Basics",
					"Library",
					"Workflows",
					"ReadingList",
					"brand",
					"icons",
					"examples",
					"Checks",
					"Tools",
				],
				"ui",
				groups.map(({ name }) => name),
				"patterns",
				Object.values(patternGroups),
				"domain",
				"integrations",
				[
					"GitHub",
					toolOrder,
					"GitLab",
					toolOrder,
					"Slack",
					toolOrder,
					"Outline",
					toolOrder,
					"Figma",
					toolOrder,
				],
				"areas",
				productAreas.map(({ id }) => id),
				"site",
				"app",
				"*",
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
	core: {
		disableTelemetry: true,
		allowedHosts:
			process.env.__VITE_ADDITIONAL_SERVER_ALLOWED_HOSTS === undefined
				? []
				: [process.env.__VITE_ADDITIONAL_SERVER_ALLOWED_HOSTS],
	},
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
		// Each story loads on demand. The index must not repeat the dependency graph of
		// every dynamic import. Vite keeps the CSS needed before a story can render.
		viteConfig.build.modulePreload = {
			resolveDependencies: (_url, dependencies, { hostId }) =>
				hostId.includes("storybook-stories-") ? [] : dependencies,
		};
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
		const { graph, parts, modules } = componentIndex(shared.titles);
		return mergeConfig(viteConfig, {
			define: {
				__STORY_IMPORTS__: JSON.stringify(indexedImports(graph)),
				__COMPONENT_MODULES__: JSON.stringify(modules),
				__INTEGRATION_PAGES__: JSON.stringify(
					Object.fromEntries(
						[...shared.titles.values()]
							.filter((title) => title.startsWith("integrations/") || title.startsWith("domain/"))
							.map((title) => {
								const segments = title.split("/");
								return [
									`${segments[1]?.toUpperCase() ?? ""}/${segments.at(-1)?.replace(/(?:Overview|Guide)$/u, "") ?? ""}`,
									title,
								];
							}),
					),
				),
				__PRIMITIVE_PARTS__: JSON.stringify(parts),
				__REVIEW_INDEX__: JSON.stringify(reviewIndex(shared.titles)),
			},
		});
	},
});
