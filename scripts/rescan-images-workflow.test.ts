import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { test } from "node:test";
import { runInNewContext } from "node:vm";

import { parse } from "yaml";

import { asArray, asRecord, asString } from "./lib/json.ts";

/** Runs one github-script step of the platform rescan against stand-in issues, and returns its writes. */
async function platformRescanStep(
	name: string,
	open: { number: number; body: string; pull_request?: object }[],
) {
	const workflow = asRecord(
		parse(await readFile(".github/workflows/rescan-images.yml", "utf8")),
		"rescan-images",
	);
	const platform = asRecord(
		asRecord(workflow.jobs, "jobs")["dependencies-and-platform"],
		"dependencies-and-platform job",
	);
	const entry = asRecord(
		asArray(platform.steps, "steps").find((each) => asRecord(each, "step").name === name),
		name,
	);
	const code = asString(asRecord(entry.with, "with").script, "script");
	const writes: { kind: string; input: Record<string, unknown> }[] = [];
	const record = (kind: string) => async (input: Record<string, unknown>) => {
		writes.push({ kind, input });
	};
	const list = Symbol("issues");
	await runInNewContext(`(async () => { ${code} })()`, {
		context: { repo: { owner: "owner", repo: "repo" }, serverUrl: "https://github.com", runId: 9 },
		github: {
			rest: {
				issues: {
					listForRepo: list,
					create: record("create"),
					createComment: record("comment"),
					update: record("update"),
				},
			},
			paginate: async (endpoint: unknown, input: Record<string, unknown>) => {
				assert.equal(endpoint, list);
				assert.equal(input.state, "open");
				assert.equal(input.creator, "github-actions[bot]");
				return open;
			},
		},
	});
	return { entry, writes };
}

void test("the platform rescan closes the issue it opened once a run passes", async () => {
	const failed = await platformRescanStep("Notify maintainers when the rescan is unavailable", []);
	const opened = failed.writes.find((write) => write.kind === "create");
	const body = asString(opened?.input.body, "issue body");
	assert.match(body, /next passing run closes this issue/u);

	const own = { number: 6080, body };
	const other = { number: 7, body: "<!-- hephaestus:scheduled-failure:3 -->" };
	const pull = { number: 8, body, pull_request: {} };
	const passed = await platformRescanStep(
		"Close the unavailable-rescan issue when the rescan passes",
		[own, other, pull],
	);
	assert.equal(passed.entry.if, "success()");
	// Only the issue with the marker that the failure step writes, never another issue or a pull request.
	assert.deepEqual(
		passed.writes.map(({ kind, input }) => [kind, input.issue_number]),
		[
			["comment", 6080],
			["update", 6080],
		],
	);
	assert.match(asString(passed.writes[0]?.input.body, "comment"), /actions\/runs\/9/u);
	assert.equal(passed.writes[1]?.input.state, "closed");
	const quiet = await platformRescanStep(
		"Close the unavailable-rescan issue when the rescan passes",
		[],
	);
	assert.deepEqual(quiet.writes, []);
});
