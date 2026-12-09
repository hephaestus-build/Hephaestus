import assert from "node:assert/strict";
import { readdir, readFile } from "node:fs/promises";
import test from "node:test";

const byName = (left: string, right: string) => left.localeCompare(right, "en");

const sdk = new URL("../../packages/sdk/src/generated/", import.meta.url);
const query = new URL("../../packages/ui/src/generated/query/@tanstack/", import.meta.url);

async function moduleNames(directory: URL): Promise<string[]> {
	const files = await readdir(directory);
	return files.map((file) => file.replace(/\.gen\.ts$/u, "")).toSorted(byName);
}

// api.config.ts routes symbols by their metadata and names. A symbol that it no longer recognizes
// falls back to the plugin file without an error, so its operation loads with the entry again.
await test("each operation has its own SDK and query module, and the plugin files hold none", async () => {
	const spec = await readFile(new URL("../../server/openapi.yaml", import.meta.url), "utf8");
	const operations = [...spec.matchAll(/^\s+operationId: (?<id>\S+)$/gmu)]
		.map((match) => match.groups?.id ?? "")
		.toSorted(byName);
	assert.ok(operations.length > 0);

	assert.deepEqual(await moduleNames(new URL("sdk/", sdk)), operations);
	assert.deepEqual(await moduleNames(new URL("react-query/", query)), operations);

	const sdkPlugin = await readFile(new URL("sdk.gen.ts", sdk), "utf8");
	assert.doesNotMatch(sdkPlugin, /\burl:\s*["']/u);
	const queryPlugin = await readFile(new URL("react-query.gen.ts", query), "utf8");
	assert.doesNotMatch(queryPlugin, /queryOptions\(|infiniteQueryOptions</u);
	assert.doesNotMatch(queryPlugin, /mutationFn/u);
});

// The SDK is headless (ADR 0183): its output has no TanStack Query module, and the query factories
// live in `packages/ui`.
await test("the SDK output has no TanStack Query module", async () => {
	const files = await readdir(sdk);
	assert.deepEqual(files.toSorted(byName), [
		"client",
		"client.gen.ts",
		"core",
		"schemas.gen.ts",
		"sdk",
		"sdk.gen.ts",
		"transformers.gen.ts",
		"types.gen.ts",
		"zod.gen.ts",
	]);
});
