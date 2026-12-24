import assert from "node:assert/strict";
import { glob, readFile } from "node:fs/promises";
import path from "node:path";
import { test } from "node:test";
import { asRecord, readJsonFile } from "./lib/json.ts";

// The other commands of this script set a cluster up and prove nothing.
const DRILLS = ["turn-roll", "turn-removal", "backup-drill"];

interface Entry {
	readonly id: string;
	readonly proof: string;
}

const entriesOf = (checklist: string): Entry[] =>
	Array.from(
		checklist.matchAll(/^\| `(?<id>[a-z-]+)` \| (?:.*) \| (?<proof>[^|]*) \|$/gmu),
		({ groups }) => ({ id: groups?.id ?? "", proof: groups?.proof ?? "" }),
	);

/** What is wrong with the proof of an entry: it names nothing, or a test or drill that is not there. */
const faultsOf = ({ id, proof }: Entry, existing: ReadonlySet<string>): string[] => {
	const names = Array.from(
		proof.matchAll(/`(?<name>[^`]+)`/gu),
		(match) => match.groups?.name ?? "",
	);
	const missing = names.filter((name) => !existing.has(name));
	if (missing.length > 0) {
		return missing.map((name) => `${id} names ${name}, which does not exist`);
	}
	return names.length > 0 || /^(?:By hand\b|Waits for \[#\d+\])/u.test(proof)
		? []
		: [`${id} names no test, drill or step by hand`];
};

const existingProofs = async (): Promise<Set<string>> => {
	const existing = new Set<string>();
	for await (const file of glob("server/*/src/test/java/**/*Test.java")) {
		existing.add(path.basename(file, ".java"));
	}
	const cluster = await readFile("scripts/kubernetes-cluster.ts", "utf8");
	for (const drill of DRILLS) {
		if (cluster.includes(`case "${drill}":`)) {
			existing.add(drill);
		}
	}
	return existing;
};

void test("each release plan entry is in the guide and names a proof that exists", async () => {
	const guide = await readFile("docs/contributor/release-management.mdx", "utf8");
	const entries = entriesOf(
		guide.slice(
			guide.indexOf("#### Release check for 1.0"),
			guide.indexOf("#### Sign the 1.0 release plan"),
		),
	);
	const template = asRecord(await readJsonFile("scripts/templates/release-plan.json"), "template");
	const fields = asRecord(template.checks, "template checks");
	assert.deepEqual(entries.map(({ id }) => id).toSorted(), Object.keys(fields).toSorted());

	const existing = await existingProofs();
	assert.deepEqual(
		entries.flatMap((entry) => faultsOf(entry, existing)),
		[],
	);
});

void test("an entry without a proof, or with a proof that does not exist, is refused", () => {
	const existing = new Set(["RealTest", "turn-roll"]);
	const faults = (proof: string) => faultsOf({ id: "entry", proof }, existing);
	assert.deepEqual(faults("Test `RealTest`. Drill `turn-roll`"), []);
	assert.deepEqual(faults("By hand"), []);
	assert.deepEqual(faults("Waits for [#1](https://example.com/1)"), []);
	for (const proof of ["", "The cases pass", "Waits for the suite"]) {
		assert.deepEqual(faults(proof), ["entry names no test, drill or step by hand"]);
	}
	assert.deepEqual(faults("By hand. Test `GoneTest`"), [
		"entry names GoneTest, which does not exist",
	]);
});
