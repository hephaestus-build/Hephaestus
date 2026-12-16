import assert from "node:assert/strict";
import { test } from "node:test";

import { createShowInFile } from "./show-in-file.ts";

await test("only available nodes move the selection and viewport", async () => {
	const visits: string[][] = [];
	const show = createShowInFile(
		async (id) => (id === "gone" ? null : id),
		(id) => id !== "hidden",
		(nodes) => {
			visits.push(nodes);
		},
	);
	assert.equal(await show(["a", "b"]), "shown");
	assert.equal(await show(["gone", "b", "hidden"]), "partial");
	assert.equal(await show(["gone", "hidden"]), "missing");
	assert.deepEqual(visits, [["a", "b"], ["b"]]);
});

await test("a slower lookup cannot override the next choice, even if Figma refuses it", async () => {
	const show = createShowInFile(
		async (id) => id,
		() => true,
		() => {
			throw new Error("Page changed");
		},
	);
	const first = show(["first"]);
	assert.equal(await show(["second"]), "failed");
	assert.equal(await first, "cancelled");
});
