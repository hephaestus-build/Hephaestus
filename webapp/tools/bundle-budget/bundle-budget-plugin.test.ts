import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";

import { build } from "vite";
import { afterEach, beforeEach, describe, expect, it } from "vitest";

import { bundleBudget } from "./bundle-budget-plugin";

let root = "";

beforeEach(async () => {
	root = await mkdtemp(path.join(tmpdir(), "bundle-budget-"));
	await writeFile(path.join(root, "index.html"), '<script type="module" src="/main.js"></script>');
});

afterEach(async () => {
	await rm(root, { recursive: true, force: true });
});

/** The message of the error that a build of this entry ends with, under the budget plugin alone. */
async function buildError(main: string) {
	await writeFile(path.join(root, "main.js"), main);
	try {
		await build({ root, configFile: false, logLevel: "silent", plugins: [bundleBudget()] });
	} catch (error) {
		return String(error);
	}
	return "";
}

describe("bundleBudget", () => {
	it("leaves the error of a failed build as the only one", async () => {
		const error = await buildError('import "./missing.js";');
		expect(error).toContain("./missing.js");
		expect(error).not.toContain("bundle-metadata.json");
	});

	it("fails a build that succeeds without metadata", async () => {
		await expect(buildError("export {};")).resolves.toContain("bundle-metadata.json");
	});
});
