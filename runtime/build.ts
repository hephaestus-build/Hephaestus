import { copyFile } from "node:fs/promises";
import { build } from "esbuild";
import { bundle } from "./src/converter/bundle.ts";

await build({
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
await build({
	entryPoints: ["src/graph/publish.ts"],
	outfile: "dist/publish.js",
	bundle: true,
	platform: "browser",
	format: "esm",
	minify: true,
	define: { process: "undefined" },
});
for (const name of ["engine", "loader"]) {
	await copyFile(`${name}.capnp`, `dist/${name}.capnp`);
}
await copyFile("node_modules/workerd/workerd.capnp", "dist/workerd.capnp");
await bundle("dist/converter");
