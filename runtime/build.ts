import { copyFile, mkdir, readFile, rm, writeFile } from "node:fs/promises";
import path from "node:path";
import { build } from "esbuild";
import { z } from "zod";
import { bundle } from "./src/converter/bundle.ts";

const workers = await build({
	metafile: true,
	entryPoints: ["src/engine.ts", "src/loader.ts", "src/author.ts"],
	outdir: "dist",
	bundle: true,
	format: "esm",
	platform: "neutral",
	conditions: ["workerd", "worker", "import"],
	mainFields: ["module", "main"],
	external: ["node:*", "cloudflare:*", "./workflow.js", "./graph/publish.ts"],
	minify: true,
});
// Compile in the isolated executor. The engine never parses an author's TypeScript.
const compiler = await build({
	metafile: true,
	entryPoints: ["src/graph/publish.ts"],
	outfile: "dist/publish.js",
	bundle: true,
	platform: "browser",
	format: "esm",
	minify: true,
	define: { process: "undefined" },
});
for (const name of ["engine", "loader", "model-networks"]) {
	await copyFile(`${name}.capnp`, `dist/${name}.capnp`);
}
await copyFile("node_modules/workerd/workerd.capnp", "dist/workerd.capnp");
const converter = await bundle("dist/converter");

// Scanners cannot recover package identities from bundled JavaScript. Only inputs that
// contributed bytes to an output belong in the image, including the offline converter.
const manifests = new Set<string>();
for (const metadata of [workers.metafile, compiler.metafile, converter]) {
	for (const { inputs } of Object.values(metadata.outputs)) {
		for (const [file, { bytesInOutput }] of Object.entries(inputs)) {
			if (bytesInOutput === 0) {
				continue;
			}
			const root = /^(?<root>.*node_modules\/(?:@[^/]+\/)?[^/]+)\//u.exec(file)?.groups?.root;
			if (root !== undefined) {
				manifests.add(path.join(root, "package.json"));
			}
		}
	}
}
const identity = z.object({
	name: z.string().min(1),
	version: z.string().min(1),
	license: z.string().optional(),
});
await rm("dist/packages", { recursive: true, force: true });
for (const file of manifests) {
	const pkg = identity.parse(JSON.parse(await readFile(file, "utf8")));
	const directory = path.join("dist/packages", encodeURIComponent(`${pkg.name}@${pkg.version}`));
	await mkdir(directory, { recursive: true });
	await writeFile(path.join(directory, "package.json"), JSON.stringify(pkg));
}
