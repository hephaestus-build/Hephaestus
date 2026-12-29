import { readFileSync } from "node:fs";

import { defineConfig } from "wxt";
import rootPackage from "../package.json" with { type: "json" };

import { extensionAliases, extensionVitePlugins } from "./vite.shared.ts";

/**
 * Three builds from one source. `production` is what ships: HTTPS only, no manifest `key`, no host
 * permission until the user grants one. `development` adds the fixed development identity and
 * loopback HTTP so a local server works. `e2e` is `development` plus pre-granted fixture origins,
 * because Playwright cannot answer Chrome's permission prompt.
 */
const DEVELOPMENT_MODES = new Set(["development", "e2e"]);
const LOOPBACK_ORIGINS = ["http://localhost/*", "http://127.0.0.1/*"];
const E2E_FIXTURE_ORIGINS = ["https://github.com/*", "https://gitlab.example.test/*"];

// The public half of the development key pins the extension id to ijkajblcbajjpjbknfgdiiiljipafiko,
// the id the development and e2e server profiles allowlist. It is not a secret.
const developmentKey = readFileSync(new URL("dev-public-key.txt", import.meta.url), "utf8").trim();

export default defineConfig({
	srcDir: "src",
	outDir: ".output",
	imports: false,
	webExt: { disabled: true },
	hooks: {
		"vite:build:extendConfig": (entrypoints, config) => {
			config.build ??= {};
			// WXT builds entrypoint groups separately, so one filename would overwrite earlier notices.
			const group = entrypoints
				.map((entrypoint) => entrypoint.name)
				.toSorted()
				.join("+");
			config.build.license = { fileName: `THIRD_PARTY_NOTICES/${group}.md` };
		},
		"build:publicAssets": (_wxt, files) => {
			const notice = "THIRD_PARTY_NOTICES/funnel-display-OFL.txt";
			files.push(
				{
					relativeDest: "LICENSE",
					contents: readFileSync(new URL("../LICENSE", import.meta.url), "utf8"),
				},
				{
					relativeDest: notice,
					contents: readFileSync(new URL(`../webapp/public/${notice}`, import.meta.url), "utf8"),
				},
			);
		},
		"build:manifestGenerated": (wxt, manifest) => {
			if (wxt.config.command === "serve" && manifest.manifest_version === 3) {
				// WXT grants its dev-server origin for HMR. Chrome warns if that same host is optional.
				manifest.optional_host_permissions = manifest.optional_host_permissions?.filter(
					(origin) => !(manifest.host_permissions ?? []).includes(origin),
				);
			}
		},
	},
	alias: extensionAliases,
	vite: () => ({ plugins: extensionVitePlugins() }),
	zip: {
		artifactTemplate: "hephaestus-{{versionName}}-{{mode}}-chrome.zip",
		includeSources: [],
	},
	manifest: ({ mode }) => {
		const development = DEVELOPMENT_MODES.has(mode);
		const webOrigins = development ? ["https://*/*", ...LOOPBACK_ORIGINS] : ["https://*/*"];
		return {
			name: "Hephaestus",
			description:
				"GitHub · GitLab — Ask your AI mentor to review a code change or issue and find the comments Hephaestus left for you.",
			// WXT derives the numeric `version` that Chrome requires from `version_name`, and drops the name when they are equal.
			version_name: development ? `${rootPackage.version}-${mode}` : rootPackage.version,
			// Chrome 130 serves `use_dynamic_url` resources through `runtime.getURL`.
			minimum_chrome_version: "130",
			permissions: ["storage", "identity", "scripting"],
			optional_host_permissions: webOrigins,
			...(mode === "e2e"
				? { host_permissions: [...E2E_FIXTURE_ORIGINS, ...LOOPBACK_ORIGINS] }
				: {}),
			...(development ? { key: developmentKey } : {}),
			action: { default_title: "Hephaestus" },
			web_accessible_resources: [
				{ resources: ["inline.html"], matches: webOrigins, use_dynamic_url: true },
			],
		};
	},
});
