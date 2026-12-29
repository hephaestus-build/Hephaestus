import { describe, expect, it, vi } from "vitest";

import { levelPathAt } from "./level-path";

const stack = [
	{ kind: "group", id: "code-review" },
	{ kind: "practice", id: "describe-what-and-why" },
];
const onClose = vi.fn();
const pathAt = levelPathAt(stack, {
	pageLabel: "Practice setup",
	labelOf: (entry, index) => `${entry.kind}#${index}`,
});

describe("levelPathAt", () => {
	it("puts the page first and names only the levels below the one asked for", () => {
		expect(pathAt({ depth: 1, closeTo: onClose }).behind).toStrictEqual([
			{ label: "Practice setup", depth: 0 },
			{ label: "group#0", depth: 1 },
		]);
	});

	it("gives the bottom level the page alone", () => {
		expect(pathAt({ depth: 0, closeTo: onClose }).behind).toStrictEqual([
			{ label: "Practice setup", depth: 0 },
		]);
	});

	it("routes a breadcrumb through the drawer that owns the exit", () => {
		pathAt({ depth: 2, closeTo: onClose }).onClose(1);
		expect(onClose).toHaveBeenCalledWith(1);
	});
});
