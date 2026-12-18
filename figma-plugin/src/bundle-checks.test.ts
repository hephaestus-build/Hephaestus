import assert from "node:assert/strict";
import { test } from "node:test";

import { detachedCellAtCalls, widgetRegistrations } from "./bundle-checks.ts";

await test("a detached cellAt call is found, and a call on the node is not", () => {
	const bound = [
		"const a = node.cellAt?.(0, column).width;",
		"const b = (_node$cellAt = node.cellAt) === null ? void 0 : _node$cellAt.call(node, row, 0);",
		"if (node.cellAt === undefined) return null;",
	].join("\n");
	assert.deepEqual(detachedCellAtCalls(bound), []);
	assert.equal(
		detachedCellAtCalls("const { cellAt } = node;\nconst w = cellAt(0, column).width;").length,
		1,
	);
	assert.equal(
		detachedCellAtCalls("const { cellAt: at } = node;\nconst w = at === null ? void 0 : at(0, 1);")
			.length,
		1,
	);
	assert.equal(detachedCellAtCalls("const $at = table.cellAt;\nconst w = $at(0, 1);").length, 1);
});

await test("the widget check counts the widgets that the code registers when it runs", () => {
	assert.equal(widgetRegistrations("(function() { figma.widget.register(() => null); })();"), 1);
	assert.equal(
		widgetRegistrations("(async function() { await 0; figma.widget.register(() => null); })();"),
		0,
	);
	assert.throws(() => widgetRegistrations("figma.currentPage.selection;"));
});
