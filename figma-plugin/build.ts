// Builds the folder that the Figma desktop app imports, build/<target>/: manifest.json, code.js (the main thread) and
// ui.html (the panel, with its script inlined, because Figma loads the panel from a string and cannot fetch a file).
// build/<target>/widget/ holds the FigJam launcher widget: its own manifest and main thread, and the same panel.
// The target names the one Hephaestus instance that the plugin talks to: src/targets.ts.
//   node build.ts [production | staging | local]
import { Buffer } from "node:buffer";
import { mkdir, readFile, rm, writeFile } from "node:fs/promises";
import path from "node:path";

import { build } from "vite";

import manifest from "./manifest.json" with { type: "json" };
import { detachedCellAtCalls, widgetRegistrations } from "./src/bundle-checks.ts";
import { originOf, targetManifests } from "./src/targets.ts";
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
const origin = await originOf(name, manifest, serverPort);
const { plugin: targetManifest, widget: targetWidgetManifest } = targetManifests(
	manifest,
	widgetManifest,
	name,
	origin,
);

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
for (const [entry, bundled] of [
	["code.ts", code],
	["widget.ts", widget],
] as const) {
	const detached = detachedCellAtCalls(bundled);
	if (detached.length > 0) {
		throw new Error(`The ${entry} bundle calls cellAt on no node: ${detached.join(" | ")}`);
	}
}
const registered = widgetRegistrations(widget);
if (registered !== 1) {
	throw new Error(`The widget bundle registers ${registered} widgets when it runs, not 1.`);
}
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
const widgetOut = path.join(out, "widget");
await mkdir(widgetOut);
await writeFile(
	path.join(widgetOut, "manifest.json"),
	`${JSON.stringify(targetWidgetManifest, null, "\t")}\n`,
);
await writeFile(path.join(widgetOut, widgetManifest.main), widget);
await writeFile(path.join(widgetOut, widgetManifest.ui), panel);
console.log(`Built the FigJam widget. Import ${path.join(widgetOut, "manifest.json")}`);
