import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readdirSync, readFileSync } from "node:fs";
import { test } from "node:test";

import { BASELINE_DIRECTORY, DEBT_MARKER } from "./check-architecture-debt.ts";
import { debtBase } from "./lib/debt-ratchet.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";

const directory = `${BASELINE_DIRECTORY}/verticals`;

function store(source: string, owner: string) {
	const [marker, scope, ...edges] = source.trimEnd().split(/\r?\n/u);
	assert.equal(marker, DEBT_MARKER, owner);
	assert.ok(scope === "# scope: projected" || scope === "# scope: declared", owner);
	for (const edge of edges) {
		assert.ok(edge.startsWith(`${owner}.`), `Wrong store for ${edge}`);
		assert.match(edge, /^[\w.$]+ -> [\w.$]+$/u);
	}
	assert.deepEqual(edges, [...new Set(edges)].toSorted(), `Sort and deduplicate ${owner}`);
	return { scope, edges };
}

function checkStore(owner: string, source: string, base?: string) {
	const current = store(source, owner);
	if (base === undefined) {
		return;
	}
	const previous = store(base, owner);
	if (previous.scope === "# scope: declared") {
		assert.equal(current.scope, previous.scope, `Restore the ${owner} declaration`);
	}
	const known = new Set(previous.edges);
	assert.deepEqual(
		current.edges.filter((edge) => !known.has(edge)),
		[],
		`New ${owner} dependencies`,
	);
}

void test("declaring a projected owner permits cuts and keeps exact identities", () => {
	const initial = `${DEBT_MARKER}\n# scope: projected\nwork.A -> reviews.B$Nested\nwork.C -> reviews.D`;
	const declared = initial.replace("projected", "declared");
	checkStore("work", initial);
	checkStore("work", declared, initial);
	const reduced = declared.split("\n").slice(0, -1).join("\n");
	checkStore("work", reduced, initial);
	assert.throws(() => checkStore("work", declared, reduced), /New work/u);
	assert.throws(
		() => checkStore("work", declared.replace("$Nested", "$Sibling"), initial),
		/New work/u,
	);
	assert.throws(() => checkStore("work", declared + " | reason", initial));
	assert.throws(() => checkStore("work", initial, declared), /Restore/u);
	assert.throws(
		() => checkStore("work", declared.replace("work.A", "delivery.A"), initial),
		/Wrong store/u,
	);
	assert.throws(
		() => checkStore("work", declared + "\nwork.C -> reviews.D", initial),
		/deduplicate/u,
	);
});

void test("every vertical store can only lose edges after the initial inventory", () => {
	const revision = debtBase(directory, process.cwd());
	const git = (...args: string[]) =>
		execFileSync("git", args, { encoding: "utf8", env: environmentWithoutGitRepository() });
	const previous = git("ls-tree", "-r", "--name-only", revision, "--", directory).trim();
	const files = readdirSync(directory).toSorted();
	assert.equal(files.length, 12);
	if (previous !== "") {
		assert.deepEqual(
			files.map((file) => `${directory}/${file}`),
			previous.split("\n"),
		);
	}
	for (const file of files) {
		const path = `${directory}/${file}`;
		const base = previous === "" ? undefined : git("show", `${revision}:${path}`);
		checkStore(file.replace(/\.txt$/u, ""), readFileSync(path, "utf8"), base);
	}
});
