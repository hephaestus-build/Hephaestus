import assert from "node:assert/strict";
import { test } from "node:test";

import { groupOf, ledger } from "./owned-interaction-ledger.ts";

void test("groups a component by its area and anything else by its directory under src", () => {
	assert.equal(groupOf("src/components/ui/sidebar.tsx"), "components/ui");
	assert.equal(groupOf("src/components/admin/usage/MonthNavigator.tsx"), "components/admin");
	assert.equal(groupOf("src/routes/_authenticated/w/$workspaceSlug/index.tsx"), "routes");
	assert.equal(groupOf("src/lib/commands/use-plain-key-shortcuts.ts"), "lib");
	assert.equal(groupOf("src/hooks/use-thing.ts"), "hooks");
	assert.equal(groupOf("src/main.tsx"), "src");
});

void test("sums each kind and the files per directory, with a total row", () => {
	assert.equal(
		ledger({
			"src/routes/__root.tsx": { keydown: 2 },
			"src/components/ui/button.tsx": { keydown: 2, aria: 1 },
			"src/components/ui/breadcrumb.tsx": { aria: 1, role: 1 },
			"src/components/ui/tree.tsx": { part: 1 },
		}),
		[
			"| Directory | keydown | focus | aria | role | part | files |",
			"| --- | ---: | ---: | ---: | ---: | ---: | ---: |",
			"| `components/ui` | 2 | 0 | 2 | 1 | 1 | 3 |",
			"| `routes` | 2 | 0 | 0 | 0 | 0 | 1 |",
			"| **Total** | 4 | 0 | 2 | 1 | 1 | 4 |",
		].join("\n"),
	);
});

void test("refuses a count that is not a number", () => {
	assert.throws(() => ledger({ "src/main.tsx": { focus: "1" } }), /main\.tsx\.focus/u);
});
