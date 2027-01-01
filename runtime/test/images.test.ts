import assert from "node:assert/strict";
import { test } from "node:test";
import { stripImage, withImages, type ImageInput } from "#src/platform/runtime/images.ts";
import { imageBudget } from "#src/platform/runtime/models.ts";
import { png } from "./png.ts";

const ref = { mimeType: png.mimeType, sha256: png.sha256 };
const input: ImageInput = { ref, load: async () => png };
void test("only the digest and media type reach a session or Review", () => {
	const value = { image: png };
	stripImage(value);
	assert.deepEqual(value.image, ref);
	const pinned = { result: { image: png } };
	stripImage(pinned);
	assert.deepEqual(pinned.result.image, ref);
	for (const image of [
		null,
		{ ...png, mimeType: "image/svg+xml" },
		{ ...png, data: "x".repeat(7_000_000) },
		{ ...png, sha256: "" },
	]) {
		assert.throws(() => stripImage({ image }));
	}
});
void test("a refused, changed, corrupt or missing image leaves a gap", async () => {
	const denied: ImageInput[] = [
		{ ref, load: async () => undefined },
		{
			ref,
			load: async () => {
				throw new Error("refused");
			},
		},
		...[
			{ ...png, sha256: "0".repeat(64) },
			{ ...png, data: "!" },
			{ ...png, data: png.data.replace("CAQ", "AAA") },
			{ ...png, mimeType: "image/jpeg" as const },
		].map((image) => ({ ref, load: async () => image })),
	];
	for (const item of denied) {
		const prompt = JSON.stringify(await withImages([], [item], 4096));
		assert.match(prompt, /image unavailable/u);
		assert.doesNotMatch(prompt, /image_url/u);
	}
});
void test("reserve for all images before Java chooses an eligible model", () => {
	const endpoint = { model: "a", url: "https://provider.invalid" };
	const bindings = JSON.stringify({
		"instance:1": { ...endpoint, imageTokens: 2048 },
		"1/workspace:1": { ...endpoint, imageTokens: 4096 },
		"2/workspace:2": { ...endpoint, imageTokens: 8192 },
	});
	assert.equal(imageBudget(bindings, "1", [input, input]), (4096 + 256) * 2);
	assert.equal(imageBudget(bindings, "3", [input]), 2048 + 256);
	assert.equal(imageBudget(bindings, "3", []), 0);
});
