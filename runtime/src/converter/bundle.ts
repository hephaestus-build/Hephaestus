import { copyFile, mkdir } from "node:fs/promises";
import path from "node:path";
import { build } from "esbuild";

import { catalog } from "./conversion.ts";

export async function bundle(output: string) {
	const src = import.meta.dirname;
	const { metafile } = await build({
		metafile: true,
		entryPoints: [path.join(src, "cli.ts")],
		outfile: path.join(output, "convert.mjs"),
		bundle: true,
		platform: "node",
		minifyWhitespace: true,
		format: "esm",
		// TypeScript and pg still require Node builtins from CommonJS.
		banner: {
			js: 'import {createRequire} from "node:module"; const require=createRequire(import.meta.url), __filename=import.meta.filename, __dirname=import.meta.dirname;',
		},
		external: ["pg-native"],
	});
	await copyFile(path.join(src, "inventory.sql"), path.join(output, "inventory.sql"));
	await mkdir(path.join(output, "workflows"), { recursive: true });
	for (const key of catalog.keys()) {
		const file = path.join("workflows", `${key}.ts`);
		await copyFile(path.join(src, file), path.join(output, file));
	}
	return metafile;
}
