import { describe, expect, it } from "vitest";

// oxlint-disable-next-line import/no-relative-parent-imports -- the manifest is what this test reads
import manifest from "../package.json" with { type: "json" };

const files = Object.keys(import.meta.glob("./**/*")).map((file) => file.replace(/^\./u, "./src"));

function namesAFile(target: string): boolean {
	const [prefix = "", suffix] = target.split("*");
	return files.some((file) =>
		suffix === undefined ? file === prefix : file.startsWith(prefix) && file.endsWith(suffix),
	);
}

describe("exports", () => {
	it("has no root barrel, so a host loads only the modules that it imports", () => {
		expect(Object.keys(manifest.exports)).not.toContain(".");
	});

	it.each(Object.values(manifest.exports))("%s names a file of the package", (target) => {
		expect(namesAFile(target)).toBe(true);
	});
});
