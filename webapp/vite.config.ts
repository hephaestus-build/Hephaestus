import path from "node:path";

import { storybookTest } from "@storybook/addon-vitest/vitest-plugin";
import { tanstackRouter } from "@tanstack/router-plugin/vite";
import { configDefaults, defineConfig, loadEnv } from "vite-plus";
import { playwright } from "vite-plus/test/browser-playwright";

import uiSdk from "@ui-sdk/react/package.json" with { type: "json" };
import pkg from "./package.json" with { type: "json" };
import { routes } from "./src/app/routes.ts";
import { bundleBudget } from "./tools/bundle-budget/bundle-budget-plugin.ts";
import { BUNDLE_LICENSE_FILE, bundlePackages } from "./tools/bundle-packages.ts";
import { checkoutMeta } from "./tools/checkout-meta.ts";
import { entryPreload } from "./tools/entry-preload.ts";
import { loadLintConfig } from "./tools/oxlint/load-config.ts";
import { precompress } from "./tools/precompress.ts";
import { appSourcePlugins } from "./vite.shared.ts";

const lint = loadLintConfig(new URL(".oxlintrc.json", import.meta.url));

// Only these public switches reach the development app.
const publicFlags = ["BROWSER_FAULT_REPORTS", "PAGE_EXPERIENCE_METRICS", "PAGE_TOOLS"] as const;
const flagEnv = loadEnv("development", path.resolve(import.meta.dirname, "../server"), [
	...publicFlags,
	...publicFlags.map((name) => `HEPHAESTUS_FEATURES_FLAGS_${name}`),
]);
const flagOn = (name: (typeof publicFlags)[number]) =>
	(flagEnv[`HEPHAESTUS_FEATURES_FLAGS_${name}`] ?? flagEnv[name])?.toLowerCase() === "true";

// The worktree's ports live in `server/.env` (docs/contributor/local-development.mdx § Port map). A variable in the
// shell wins. `loadEnv` takes name prefixes, and nothing it returns reaches the bundle: only the ports below read it.
const ports = loadEnv("development", path.resolve(import.meta.dirname, "../server"), [
	"WEBAPP_PORT",
	"SERVER_PORT",
]);
const webappPort = Number.parseInt(ports.WEBAPP_PORT ?? "", 10) || 4200;
const serverPort = Number.parseInt(ports.SERVER_PORT ?? "", 10) || 8080;

const runtimeDeps = Object.keys(pkg.dependencies);
// `@ui-sdk/react` has no root export, so each subpath is pre-bundled. The agent entry is one of them:
// the page tools reach it through `src/lib/page-tools/`, and `createHistory` accepts only
// an agent from the same copy of the core.
const uiSdkParts = Object.keys(uiSdk.exports)
	.filter((subpath) => subpath !== "./package.json")
	.map((subpath) => `@ui-sdk/react${subpath.slice(1)}`);

const preload = entryPreload();

const viteConfig = defineConfig(({ command, mode }) => ({
	define: {
		__DEV_FLAGS__: JSON.stringify({
			browserFaultReports:
				command === "serve" && mode === "development" && flagOn("BROWSER_FAULT_REPORTS"),
			pageExperienceMetrics:
				command === "serve" && mode === "development" && flagOn("PAGE_EXPERIENCE_METRICS"),
			pageTools: command === "serve" && mode === "development" && flagOn("PAGE_TOOLS"),
		}),
	},
	root: import.meta.dirname,
	lint,
	plugins: [
		tanstackRouter({
			autoCodeSplitting: true,
			routesDirectory: "./src",
			virtualRouteConfig: routes,
			routeFileIgnorePattern: String.raw`^(?:__root|_authenticated|admin|route)\.tsx$`,
		}),
		...appSourcePlugins(),
		checkoutMeta(),
		bundlePackages(),
		preload.plugin,
		precompress(),
		bundleBudget(),
	],
	// The server writes each request's script nonce in place of this placeholder (`WebAppIndex`).
	html: { cspNonce: "HEPHAESTUS_CSP_NONCE" },
	build: {
		license: { fileName: BUNDLE_LICENSE_FILE },
		modulePreload: { resolveDependencies: preload.resolveDependencies },
		// index.html preloads the wordmark's font. An inlined font still paints late.
		assetsInlineLimit: (file) => (file.endsWith(".woff2") ? false : undefined),
		rolldownOptions: {
			// The generated zod schemas carry no pure annotations. Without this, a chunk that imports one schema ships all of them.
			// It marks every `z.*` call pure, so a call kept only for its side effect, such as `z.config(...)`, would be dropped.
			// The generated client has no side effects. An import through `sdk.gen` or `react-query.gen`
			// then reaches only the operation that it names (scripts/api-generator/webapp.config.ts).
			treeshake: {
				manualPureFunctions: ["z"],
				moduleSideEffects: [{ test: /[/]webapp[/]src[/]api[/]/u, sideEffects: false }],
			},
			output: {
				codeSplitting: {
					// Keep the shared renderer cacheable across application releases. Do not collect all
					// dependencies: feature libraries belong to the routes that actually use them.
					groups: [
						{ name: "react-runtime", test: /[/]node_modules[/](?:react|react-dom|scheduler)[/]/u },
					],
				},
			},
		},
	},
	test: {
		globals: true,
		reporters: ["default", "junit"],
		outputFile: {
			junit: "./test-results/junit-webapp.xml",
		},
		// `test:webapp` measures it (docs/contributor/testing.mdx § Web app coverage). A source file that
		// no test loads counts as uncovered.
		coverage: {
			include: ["src/**/*.{ts,tsx}"],
			exclude: [
				"src/api/**",
				"src/routeTree.gen.ts",
				"src/**/*.d.ts",
				"src/**/*.test.{ts,tsx}",
				"src/**/*.stories.tsx",
				"src/**/*fixtures.ts",
				"src/**/__mocks__/**",
				"src/mocks/**",
				"src/routes/**/-*-server.ts",
				"src/app/shell/sidebar/sidebar-story-frame.tsx",
				"src/app/*-example.{ts,tsx}",
				"src/stories/**",
				"src/test/**",
			],
			reporter: ["text-summary", "json-summary"],
			reportsDirectory: "./test-results/coverage",
			thresholds: { statements: 90, branches: 78, functions: 83, lines: 90 },
		},
		projects: [
			{
				extends: true,
				test: {
					name: "app",
					environment: "jsdom",
					// The index of date-fns loads each of its functions from a file of its own, in every test file
					// that reaches a date. Vitest writes one bundle, and each test file loads that one file.
					// CodeMirror checks extensions with instanceof. Load its packages together so the
					// editor and its extensions share the same state classes in jsdom.
					deps: {
						optimizer: {
							client: {
								enabled: true,
								include: [
									"date-fns",
									...runtimeDeps.filter((name) => name.startsWith("@codemirror/")),
								],
							},
						},
					},
					exclude: [...configDefaults.exclude, "e2e/**/*.spec.ts", "tools/oxlint/rules/**"],
					setupFiles: [
						"./src/test/setup-zod.ts",
						"./src/test/setup-login.ts",
						"./src/test/setup-msw.ts",
						"./src/test/setup-drawer.tsx",
					],
				},
			},
			{
				extends: true,
				test: {
					name: "lint-rules",
					environment: "node",
					include: ["tools/oxlint/rules/**/*.test.ts"],
				},
			},
			// The story tests. Storybook's own runner (`storybook tools test run`, the Testing widget)
			// loads this file from the package root and selects the project that `storybookTest` names,
			// so the project lives here. It does not extend the app's root options: those would add the
			// app's plugins a second time and the app server's `strictPort` to the browser server.
			{
				extends: false,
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
						...runtimeDeps.filter((dependency) => dependency !== "@ui-sdk/react"),
						...uiSdkParts,
						// With `noDiscovery`, an entry is pre-bundled only when it is named here exactly. The stories
						// import `motion/react`, not the `motion` root, and the preview and the mock handlers import `msw`.
						// Unbundled, these load as hundreds of separate modules when a worker starts, and the
						// browser can then fail to fetch a story file's imports.
						"motion/react",
						"msw",
						"msw-storybook-addon",
						// Recharts imports React's shim; it is not an app dependency.
						"recharts > use-sync-external-store/shim/with-selector",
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
				},
			},
		],
	},
	resolve: {
		tsconfigPaths: true,
	},
	server: {
		port: webappPort,
		strictPort: true,
		// The app and its API share one origin, as they do in production.
		proxy: { "/api": `http://localhost:${serverPort}` },
		// Storybook writes a separate site inside this root; rebuilding it must not reload the app.
		watch: { ignored: ["**/storybook-static/**"] },
		fs: {
			allow: [path.resolve(import.meta.dirname, "..")],
		},
	},
}));

export default viteConfig;
