import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { checkAnswer, dataOf, fixture, met, patch } from "./bundled-workflow-fixture.ts";

const run = fixture("ships-a-preview-with-each-new-view");

void test("a separate preview can construct a host that renders a new private view", async () => {
	await run({
		diff:
			patch(
				"Balance.swift",
				"private struct Balance: View {",
				"  var body: some View { Text(credit) }",
				"}",
			) +
			patch(
				"Host.swift",
				"struct ExampleHost: View {",
				'  var body: some View { Balance(credit: "25") }',
				"}",
			) +
			patch("Sample.swift", "#Preview {", "  ExampleHost()", "}"),
		async reply(options) {
			const quote = z.object({ quote: z.string() });
			const schema = z.object({
				views: z.array(
					z.object({
						name: z.string(),
						references: z.array(quote.extend({ possibleHost: z.string().nullable() })),
					}),
				),
				previews: z.array(
					z.object({ possibleViews: z.array(z.object({ index: z.int(), evidence: quote })) }),
				),
			});
			const { views, previews } = dataOf(options, schema);
			assert.deepEqual(views[0], {
				name: "Balance",
				references: [
					{ quote: '  var body: some View { Balance(credit: "25") }', possibleHost: "ExampleHost" },
				],
			});
			assert.deepEqual(previews, [
				{
					possibleViews: [
						{ index: 0, evidence: { quote: "  ExampleHost()" } },
						{ index: 1, evidence: { quote: "  ExampleHost()" } },
					],
				},
			]);
			assert.match(
				String(await checkAnswer(options, { views: [], result: met })),
				/Assess each listed view/u,
			);
			return {
				views: [
					{ index: 0, assessment: "Covered by the host." },
					{ index: 1, assessment: "Constructed by the preview." },
				],
				result: met,
			};
		},
	});
});
