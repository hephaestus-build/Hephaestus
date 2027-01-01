import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import {
	after,
	before,
	commit,
	dataOf,
	fixture,
	met,
	finding,
} from "./bundled-workflow-fixture.ts";
import type { Person } from "./lib/workflow.ts";

const run = fixture("engaging-with-inline-review-comments");
const records = {
	"review_threads.json": { threads: [], reviewDecisions: [] },
	"comments.json": [
		{
			thread: 1,
			path: "App.swift",
			body: "Can this show the balance?",
			author: "reed",
			createdAt: before,
		},
		{ thread: 2, path: "App.swift", body: "Done.", author: "nori", createdAt: after },
		{ thread: 1, path: "App.swift", body: "Added it.", author: "nori", createdAt: after },
	],
	"general_comments.json": { comments: [] },
	"commits.json": { commits: [commit("a"), commit("b", { committedAt: after })] },
};

void test("one practice returns a separate judgment for each author", async () => {
	const nori = { id: "nori", name: "Nori", roles: ["AUTHOR"] } satisfies Person;
	const jo = { id: "jo", name: "Jo", roles: ["AUTHOR"] } satisfies Person;
	const { reviewChecks } = await run({
		records,
		people: [nori, jo],
		reply(options) {
			const data = dataOf(
				options,
				z.object({
					discussion: z.object({
						inline: z.array(z.object({ thread: z.number(), body: z.string() })),
					}),
					commits: z.array(z.object({ committedAt: z.string() })),
				}),
			);
			assert.deepEqual(
				data.discussion.inline.map(({ thread }) => thread),
				[1, 2, 1],
			);
			assert.deepEqual(
				data.commits.map(({ committedAt }) => committedAt),
				[before, after],
			);
			return options.label === "Nori"
				? met
				: { outcome: "NOT_MET", reason: "The request has no reply.", findings: [finding] };
		},
	});
	assert.deepEqual(
		reviewChecks.map(({ practice, person, outcome }) => [practice, person, outcome]),
		[
			["engaging-with-inline-review-comments", "nori", "MET"],
			["engaging-with-inline-review-comments", "jo", "NOT_MET"],
		],
	);
});

void test("missing decisions and general comments stay distinct from an empty inline discussion", async () => {
	await run({
		records: { "comments.json": [] },
		reply(options) {
			const schema = z.object({
				discussion: z.object({ inline: z.array(z.never()), general: z.null() }),
				reviews: z.null(),
			});
			assert.deepEqual(dataOf(options, schema), {
				discussion: { inline: [], general: null },
				reviews: null,
			});
			return met;
		},
	});
});
