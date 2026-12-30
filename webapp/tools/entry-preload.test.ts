import { expect, it } from "vitest";

import { entryClosure } from "./entry-preload.ts";

it("holds the entry and each chunk that it imports statically, also through another chunk", () => {
	const loaded = entryClosure({
		"index.js": { type: "chunk", isEntry: true, imports: ["react.js", "frame.js"] },
		"frame.js": { type: "chunk", imports: ["react.js", "icons.js"] },
		"react.js": { type: "chunk", imports: [] },
		"icons.js": { type: "chunk" },
		// A lazy page and the chunk that only it imports are not loaded with the entry.
		"page.js": { type: "chunk", imports: ["frame.js", "chart.js"] },
		"chart.js": { type: "chunk" },
		"index.css": { type: "asset" },
	});

	expect([...loaded].toSorted()).toStrictEqual(["frame.js", "icons.js", "index.js", "react.js"]);
});

it("ends on chunks that import each other", () => {
	const loaded = entryClosure({
		"index.js": { type: "chunk", isEntry: true, imports: ["a.js"] },
		"a.js": { type: "chunk", imports: ["b.js"] },
		"b.js": { type: "chunk", imports: ["a.js"] },
	});

	expect([...loaded].toSorted()).toStrictEqual(["a.js", "b.js", "index.js"]);
});
