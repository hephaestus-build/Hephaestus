import { createHash } from "node:crypto";
import { gzipSync } from "node:zlib";

import { expect, it } from "vitest";

import { checkChunkBudget, largestModules } from "./chunk-budgets";

it("keeps the ordinary chunk limit for application and story code", () => {
	expect(checkChunkBudget("a".repeat(500_000), ["/src/Example.stories.tsx"])).toBeUndefined();
	expect(() => checkChunkBudget("a".repeat(500_001), ["/src/Example.stories.tsx"])).toThrow(
		"Unrecognized oversized",
	);
});

it.each([
	["/repo/node_modules/storybook/dist/preview/runtime.js", 1_300_000],
	[String.raw`C:\repo\node_modules\axe-core\axe.js`, 672_000],
	["/repo/node_modules/@storybook/addon-docs/dist/blocks.js", 536_000],
	["/repo/webapp/.storybook/preview.tsx", 540_000],
])("budgets the exact upstream module %s", (id, limit) => {
	expect(checkChunkBudget("a".repeat(limit), [id])).toContain(`${limit}/${limit} bytes`);
	expect(() => checkChunkBudget("a".repeat(limit + 1), [id])).toThrow("exceeds its tooling budget");
});

it("does not recognize similarly named application modules as tooling", () => {
	expect(() => checkChunkBudget("a".repeat(500_001), ["/src/axe.js"])).toThrow(
		"Unrecognized oversized",
	);
});

it("enforces compressed size as well as raw size", () => {
	const code = Array.from({ length: 115_000 }, (_, index) => index.toString(36)).join("-");
	expect(() => checkChunkBudget(code, ["/repo/node_modules/axe-core/axe.js"])).toThrow(
		"gzip bytes",
	);
});

it("enforces tooling gzip budgets below the ordinary raw chunk limit", () => {
	const code = Array.from({ length: 7500 }, (_, index) =>
		createHash("sha256").update(String(index)).digest("hex"),
	).join("");
	expect(Buffer.byteLength(code)).toBeLessThanOrEqual(500_000);
	expect(gzipSync(code).byteLength).toBeGreaterThan(190_000);
	expect(() => checkChunkBudget(code, ["/repo/node_modules/axe-core/axe.js"])).toThrow(
		"gzip bytes",
	);
	expect(checkChunkBudget(code, ["/src/Example.stories.tsx"])).toBeUndefined();
});

it("names the largest modules of a chunk that is too large", () => {
	const largest = largestModules({
		"/src/Small.tsx": { renderedLength: 10 },
		"/src/Large.stories.tsx": { renderedLength: 400_000 },
		"/src/Middle.tsx": { renderedLength: 90_000 },
		"/src/Tiny.tsx": { renderedLength: 1 },
	});
	expect(largest).toBe(
		"/src/Large.stories.tsx (400000 bytes), /src/Middle.tsx (90000 bytes), /src/Small.tsx (10 bytes)",
	);
	expect(() => checkChunkBudget("a".repeat(500_001), ["/src/Large.stories.tsx"], largest)).toThrow(
		"(limit 500000). Largest modules before minification: /src/Large.stories.tsx (400000 bytes)",
	);
});
