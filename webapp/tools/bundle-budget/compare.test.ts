import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";

import { afterEach, describe, expect, it } from "vitest";

import type { Acceptance } from "./bundle-budget";
import { acceptanceFile, ownAcceptances, proposeAcceptances, recordAcceptances } from "./compare";

const directories: string[] = [];

afterEach(() => {
	for (const directory of directories.splice(0)) {
		rmSync(directory, { recursive: true, force: true });
	}
});

function ledger(files: Record<string, readonly Acceptance[]> = {}): string {
	const root = mkdtempSync(path.join(tmpdir(), "accepted-growth-"));
	directories.push(root);
	const directory = path.join(root, "accepted-growth");
	mkdirSync(directory);
	for (const [name, accepted] of Object.entries(files)) {
		writeFileSync(path.join(directory, name), JSON.stringify({ accepted }));
	}
	return directory;
}

const pr = (number: number) => `https://github.com/hephaestus-build/Hephaestus/pull/${number}`;
const accept = (load: string, growthBytes: number, by: string): Acceptance => ({
	load,
	growthBytes,
	acceptedBy: by,
	reason: "measured growth",
});

describe("acceptanceFile", () => {
	it("names the file after the pull request, or after the branch before it has one", () => {
		expect(acceptanceFile(pr(4330))).toBe("pr-4330.json");
		expect(acceptanceFile("branch ci3/Bundle_Growth")).toBe("ci3-bundle-growth.json");
		expect(() => acceptanceFile("branch ///")).toThrow(/Cannot name/u);
	});
});

describe("ownAcceptances", () => {
	const merged = accept("entry", 4000, pr(1));
	const own = accept("src/a.tsx", 9000, pr(2));

	it("drops a file that the base holds: its growth is in the base build", () => {
		const base = ledger({ "pr-1.json": [merged] });
		expect(
			ownAcceptances(ledger({ "pr-1.json": [merged], "pr-2.json": [own] }), base),
		).toStrictEqual([own]);
		expect(ownAcceptances(base, base)).toStrictEqual([]);
	});

	it("drops a spent acceptance from a file that this change edits or renames", () => {
		const base = ledger({ "pr-1.json": [merged] });
		const edited = { ...merged, reason: "a clearer reason" };
		expect(ownAcceptances(ledger({ "pr-1.json": [edited, own] }), base)).toStrictEqual([own]);
		expect(ownAcceptances(ledger({ "pr-9.json": [merged] }), base)).toStrictEqual([]);
	});

	it("does not parse a file that the base holds unchanged, and skips the base's older form", () => {
		const older = JSON.stringify({ accepted: [{ load: "entry", gzipBytes: 9, acceptedBy: "#1" }] });
		const base = ledger();
		const head = ledger({ "pr-2.json": [own] });
		for (const directory of [base, head]) {
			writeFileSync(path.join(directory, "older.json"), older);
		}
		expect(ownAcceptances(head, base)).toStrictEqual([own]);
	});

	it("counts every file when the base has no directory", () => {
		const head = ledger({ "pr-1.json": [merged], "pr-2.json": [own] });
		expect(ownAcceptances(head, path.join(tmpdir(), "no-such-accepted-growth"))).toStrictEqual([
			merged,
			own,
		]);
	});

	it("refuses a file of this change that is not an accepted-growth file, naming it", () => {
		const directory = ledger();
		writeFileSync(path.join(directory, "pr-3.json"), JSON.stringify({ accepted: [{ load: "" }] }));
		expect(() => ownAcceptances(directory, ledger())).toThrow(
			/pr-3\.json is not an accepted-growth file[\s\S]*Delete it, then run/u,
		);
	});
});

describe("proposeAcceptances", () => {
	it("keeps the reason of a load that this change accepted before", () => {
		const directory = path.join(ledger(), "bundle-record");
		const grown = { ...accept("src/a.tsx", 9500, pr(3)), reason: "" };

		const file = proposeAcceptances(directory, pr(3), [grown], [accept("src/a.tsx", 9000, pr(3))]);

		expect(path.basename(file)).toBe("pr-3.json");
		expect(ownAcceptances(directory, ledger())).toStrictEqual([accept("src/a.tsx", 9500, pr(3))]);
	});

	it("leaves the reason of a new load empty, which the check refuses", () => {
		const directory = path.join(ledger(), "bundle-record");
		const grown = { ...accept("src/b.tsx", 7000, pr(3)), reason: "" };

		proposeAcceptances(directory, pr(3), [grown], []);

		expect(() => ownAcceptances(directory, ledger())).toThrow(
			/pr-3\.json is not an accepted-growth/u,
		);
	});
});

describe("recordAcceptances", () => {
	it("writes the change's own file and removes only files whose growth the base holds", () => {
		const spent = accept("entry", 400_000, pr(1));
		const parallel = accept("src/b.tsx", 7000, pr(2));
		const directory = ledger({ "pr-1.json": [spent], "pr-2.json": [parallel] });
		const own = [accept("src/a.tsx", 9000, pr(3))];

		const base = ledger({ "pr-1.json": [spent] });

		const { removed } = recordAcceptances(directory, pr(3), own, base);

		expect(removed).toStrictEqual(["pr-1.json"]);
		expect(readdirSync(directory).sort()).toStrictEqual(["pr-2.json", "pr-3.json"]);
		expect(JSON.parse(readFileSync(path.join(directory, "pr-3.json"), "utf8"))).toStrictEqual({
			accepted: own,
		});
	});

	it("leaves no file for a change that accepts nothing", () => {
		const directory = ledger({ "pr-3.json": [accept("src/a.tsx", 9000, pr(3))] });
		recordAcceptances(directory, pr(3), [], ledger());
		expect(readdirSync(directory)).toStrictEqual([]);
	});

	it("never lets two independent changes write the same file", () => {
		const spent = accept("entry", 400_000, pr(1));
		const base = { "pr-1.json": [spent] };
		const first = ledger(base);
		const second = ledger(base);

		const a = recordAcceptances(first, pr(4), [accept("src/a.tsx", 9000, pr(4))], ledger(base));
		const b = recordAcceptances(second, pr(5), [accept("src/b.tsx", 7000, pr(5))], ledger(base));

		// Each adds only its own file, and both remove the same base file: Git merges both changes.
		expect(path.basename(a.file)).not.toBe(path.basename(b.file));
		expect(a.removed).toStrictEqual(b.removed);
		expect(readdirSync(first)).toStrictEqual(["pr-4.json"]);
		expect(readdirSync(second)).toStrictEqual(["pr-5.json"]);
	});
});
