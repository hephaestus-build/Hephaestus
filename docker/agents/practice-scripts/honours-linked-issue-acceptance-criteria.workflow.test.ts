import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { dataOf, fixture, met } from "./bundled-workflow-fixture.ts";

const run = fixture("honours-linked-issue-acceptance-criteria");

void test("provider closing candidates stay separate from mentions, with their own checklist state", async () => {
	await run({
		records: {
			"linked_work_items.json": {
				workItems: [
					{
						number: 3,
						title: "Invoices",
						how: "closesOnMerge",
						body: "1. [X] Show balance\n2. [ ] Export balance",
					},
					{ number: 4, title: "Small screens", how: "mentions", body: "- [x] Fit the balance" },
				],
			},
		},
		reply(options) {
			const schema = z.object({
				items: z.array(
					z.object({
						providerClosingCandidate: z.boolean(),
						checklist: z.array(z.object({ checked: z.boolean() })),
					}),
				),
			});
			assert.deepEqual(dataOf(options, schema).items, [
				{ providerClosingCandidate: true, checklist: [{ checked: true }, { checked: false }] },
				{ providerClosingCandidate: false, checklist: [{ checked: true }] },
			]);
			return met;
		},
	});
});
