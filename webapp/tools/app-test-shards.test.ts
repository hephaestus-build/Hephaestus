import { describe, expect, it } from "vite-plus/test";

import { seconds, shards } from "./app-test-shards.ts";

const LONG = "src/routes/_authenticated/w/$workspaceSlug/admin/-confirm-sweep-route.test.tsx";
const LONG_TOO =
	"src/routes/_authenticated/w/$workspaceSlug/admin/practices/-confirm-sweep-route.test.tsx";
const files = [LONG, LONG_TOO, ...Array.from({ length: 80 }, (_, index) => `src/${index}.test.ts`)];

describe("the shards of the app tests", () => {
	it("hold each file once, whatever the order of the files", () => {
		for (const count of [1, 2, 3, 200]) {
			const parts = shards(files, count);
			expect(parts).toHaveLength(count);
			expect(parts.flat().toSorted()).toStrictEqual(files.toSorted());
			expect(shards(files.toReversed(), count)).toStrictEqual(parts);
		}
	});

	it("separate the longest files and take about the same time", () => {
		const parts = shards(files, 3);
		const longest = new Set([LONG, LONG_TOO]);
		const held = parts.map((part) => part.filter((file) => longest.has(file)).length);
		expect(Math.max(...held)).toBe(1);
		const totals = parts.map((part) => part.reduce((sum, file) => sum + seconds(file), 0));
		expect(Math.max(...totals) - Math.min(...totals)).toBeLessThan(10);
	});
});
