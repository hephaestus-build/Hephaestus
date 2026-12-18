// Builds the folder that the Figma desktop app imports, build/<target>/: manifest.json, code.js (the main thread) and
// ui.html (the panel, with its script inlined, because Figma loads the panel from a string and cannot fetch a file).
// build/<target>/widget/ holds the FigJam launcher widget: its own manifest and main thread, and the same panel.
// The target names the one Hephaestus instance that the plugin talks to, and its manifest allows only that origin.
//   node build.ts [production | staging | local]
import { Buffer } from "node:buffer";
import { mkdir, readFile, rm, writeFile } from "node:fs/promises";
import path from "node:path";

import { build } from "vite";

import manifest from "./manifest.json" with { type: "json" };
import widgetManifest from "./widget.manifest.json" with { type: "json" };

const root = import.meta.dirname;
// Figma's main-thread sandbox runs ES2017 reliably; the panel is a browser frame, held to the same target for one rule.
const target = "es2017";

/** The server port of this checkout: the shell's SERVER_PORT, else server/.env's, else the default of the port map. */
async function serverPort(): Promise<string> {
	const env = await readFile(path.join(root, "../server/.env"), "utf8").catch(() => "");
	const port =
		process.env.SERVER_PORT ?? /^SERVER_PORT=(?<port>\d+)\s*$/mu.exec(env)?.groups?.port ?? "8080";
	if (!/^\d{1,5}$/u.test(port) || Number(port) > 65_535) {
		throw new Error(`SERVER_PORT must be a port number, not "${port}".`);
	}
	return port;
}

const name = process.argv[2] ?? "production";
// Figma accepts a localhost origin only as a development domain. The local server serves the /pair page only after
// `vp run build:webapp`; the Vite dev server answers no request from the panel's `null` origin.
async function originOf(instance: string): Promise<string> {
	switch (instance) {
		case "production": {
			const [domain] = manifest.networkAccess.allowedDomains;
			if (domain === undefined) {
				throw new Error("The manifest allows no production origin.");
			}
			return domain;
		}
		case "staging": {
			return "https://staging.hephaestus.build";
		}
		case "local": {
			return `http://localhost:${await serverPort()}`;
		}
		default: {
			throw new Error(`Build for production, staging or local, not "${instance}".`);
		}
	}
}
const origin = await originOf(name);
const development = name === "local";
const { reasoning } = manifest.networkAccess;
const targetManifest = {
	...manifest,
	name: name === "production" ? manifest.name : `${manifest.name} (${name})`,
	networkAccess: development
		? { allowedDomains: ["none"], devAllowedDomains: [origin], reasoning }
		: { allowedDomains: [origin], reasoning },
};
// Figma refuses a plugin ID for a widget. A person creates the widget's ID in the Figma desktop app with
// Widgets → Development → New widget and puts it in widget.manifest.json. A development import needs no ID.
const unregistered = widgetManifest.id === "FIGMA_WIDGET_ID_NOT_REGISTERED";
const { id: widgetId, ...widgetFields } = widgetManifest;
const targetWidgetManifest =
	unregistered && name === "production"
		? undefined
		: {
				...widgetFields,
				...(unregistered ? {} : { id: widgetId }),
				name: targetManifest.name,
				networkAccess: targetManifest.networkAccess,
			};

async function bundle(entry: string, global: string): Promise<string> {
	const result = await build({
		configFile: false,
		root,
		logLevel: "warn",
		define: {
			HEPHAESTUS_PLUGIN_ORIGIN: JSON.stringify(origin),
			HEPHAESTUS_MARK_SVG: JSON.stringify(mark),
		},
		build: {
			write: false,
			target,
			minify: false,
			lib: { entry, formats: ["iife"], name: global, fileName: () => `${global}.js` },
		},
	});
	if (!Array.isArray(result) && !("output" in result)) {
		throw new Error(`Building ${entry} started a watcher instead of writing a bundle.`);
	}
	const outputs = Array.isArray(result) ? result : [result];
	const chunk = outputs.flatMap((output) => output.output).find((file) => file.type === "chunk");
	if (chunk?.type !== "chunk") {
		throw new Error(`Building ${entry} produced no script.`);
	}
	return chunk.code;
}

const scriptTag = '<script type="module" src="./ui.ts"></script>';
const mark = await readFile(path.join(root, "../webapp/brand/hephaestus-mark.svg"), "utf8");
const layer = await readFile(new URL(import.meta.resolve("@ui-sdk/core/layer.css")), "utf8");
const html = await readFile(path.join(root, "src", "ui.html"), "utf8");
const template = html
	.replace(
		"hephaestus-mark.svg",
		`data:image/svg+xml;base64,${Buffer.from(mark).toString("base64")}`,
	)
	.replace("@layer ui-sdk;", () => layer);
if (!template.includes(scriptTag)) {
	throw new Error(`src/ui.html must load its script with ${scriptTag}.`);
}
const [code, widget, ui] = await Promise.all([
	bundle("src/code.ts", "hephaestusPlugin"),
	bundle("src/widget.ts", "hephaestusWidget"),
	bundle("src/ui.ts", "hephaestusPanel"),
]);
// A function replacement, so a `$` in the bundle is never read as a replacement pattern.
const panel = template.replace(scriptTag, () => `<script>${ui}</script>`);
const out = path.join(root, "build", name);
await rm(out, { recursive: true, force: true });
await mkdir(out, { recursive: true });
await writeFile(path.join(out, "manifest.json"), `${JSON.stringify(targetManifest, null, "\t")}\n`);
await writeFile(path.join(out, manifest.main), code);
await writeFile(path.join(out, manifest.ui), panel);
console.log(
	`Built ${targetManifest.name} for ${origin}. Import ${path.join(out, "manifest.json")}`,
);
if (targetWidgetManifest === undefined) {
	console.warn(
		"Built no widget: widget.manifest.json has no widget ID from Figma. Create one with Widgets → Development → New widget.",
	);
} else {
	const widgetOut = path.join(out, "widget");
	await mkdir(widgetOut);
	await writeFile(
		path.join(widgetOut, "manifest.json"),
		`${JSON.stringify(targetWidgetManifest, null, "\t")}\n`,
	);
	await writeFile(path.join(widgetOut, widgetManifest.main), widget);
	await writeFile(path.join(widgetOut, widgetManifest.ui), panel);
	console.log(`Built the FigJam widget. Import ${path.join(widgetOut, "manifest.json")}`);
}
