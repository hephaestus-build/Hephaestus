import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

import { bounded } from "./lib/process.ts";

const file = (name: string) => fileURLToPath(new URL(`../${name}`, import.meta.url));
const SCRIPT = file("deploy/platform/hephaestus-postgres-upgrade-space.sh");
const GIB = 1024 * 1024;

/** The sizes in KiB as the Pod prints them: the file system, the cluster, then the database. */
interface Sizes {
	total: number;
	free: number;
	cluster: number;
	/** The Hephaestus database without its indexes. */
	tables: number;
	/** The indexes of all databases. */
	indexes: number;
	largest: number;
	wal: number;
	/** The WAL of the index rebuild that waits for the archive. */
	archived: number;
	/** How many databases the installation added to those of initdb. */
	databases: number;
}
const fits: Sizes = {
	total: 100 * GIB,
	free: 40 * GIB,
	cluster: 10 * GIB,
	tables: 6 * GIB,
	indexes: 4 * GIB,
	largest: GIB,
	wal: GIB,
	archived: 0,
	databases: 1,
};

/** Runs the script with a kubectl that answers the Pod list and the sizes. */
function check(
	sizes: Partial<Sizes>,
	args: string[] = [],
	pods = "pod/hephaestus-postgresql-0",
	output?: string,
	closed = "",
) {
	const directory = mkdtempSync(path.join(tmpdir(), "heph-space-"));
	const { total, free, cluster, tables, indexes, largest, wal, archived, databases } = {
		...fits,
		...sizes,
	};
	const answer =
		output ??
		`${total} ${free}\n${cluster}\n${tables} ${indexes} ${largest} ${wal} ${archived} ${databases}\n`;
	try {
		writeFileSync(
			path.join(directory, "kubectl"),
			`#!/bin/sh\ncase " $* " in\n*" get pods "*) printf '%s\\n' "$FAKE_PODS" ;;\n*"NOT datallowconn"*) printf '%s' "$CLOSED" ;;\n*" exec "*) printf '%s' "$ANSWER" ;;\n*) exit 9 ;;\nesac\n`,
			{ mode: 0o755 },
		);
		const result = spawnSync("sh", [SCRIPT, "--pending-mib", "0", ...args], {
			encoding: "utf8",
			...bounded(30_000),
			env: {
				PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
				FAKE_PODS: pods,
				ANSWER: answer,
				CLOSED: closed,
			},
		});
		return { status: result.status, output: result.stdout + result.stderr };
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
}

await test("the check counts the upgrade and the way back with the old clusters kept", () => {
	// 40 − 6 (database without indexes) − 0.25 − 4 − 1 = 28.75, then − 10 − 1.1 − 1 = 16.65 above a floor of 15.
	const go = check({});
	assert.equal(go.status, 0, go.output);
	assert.match(go.output, /28\.75 GiB {2}left after the upgrade/u);
	assert.match(go.output, /16\.65 GiB {2}left after the way back/u);
	assert.match(go.output, /1\.65 GiB {2}margin\nGO:/u);
});

await test("the check refuses a window whose way back needs the old clusters deleted", () => {
	// The upgrade itself leaves 26.75 GiB, but the way back leaves 14.65 GiB, below the floor.
	const result = check({ free: 38 * GIB });
	assert.equal(result.status, 1, result.output);
	assert.match(result.output, /0\.35 GiB {2}missing\nNO-GO: the upgrade fits, but its way back/u);
	const full = check({ free: 26 * GIB });
	assert.equal(full.status, 1, full.output);
	assert.match(full.output, /NO-GO: the upgrade does not fit/u);
	// The floor itself is enough, and one KiB less is not.
	const { total, cluster, tables, indexes, largest, wal } = fits;
	const exact =
		(total * 15) / 100 +
		tables +
		GIB / 4 +
		indexes +
		wal +
		cluster +
		largest +
		Math.floor(largest / 10) +
		wal;
	assert.equal(check({ free: exact }).status, 0);
	assert.equal(check({ free: exact - 1 }).status, 1);
});

await test("a copy needs its full size, and its way back needs nothing", () => {
	// 40 − 6 − 11 − 0.25 − 4 − 1.1 − 1 = 16.65 for both.
	const copy = check({}, ["--mode", "copy"]);
	assert.equal(copy.status, 0, copy.output);
	assert.match(copy.output, /16\.65 GiB {2}left after the upgrade/u);
	assert.match(copy.output, /16\.65 GiB {2}left after the way back/u);
	assert.equal(check({ free: 36 * GIB }, ["--mode", "copy"]).status, 1);
});

await test("each database of the cluster needs its own reserve, in both modes", () => {
	for (const [mode, left] of [
		// 28.75 and 16.65 with one database, then − 7 × 0.25.
		["link", String.raw`27\.00`],
		["copy", String.raw`14\.90`],
	] as const) {
		const { output } = check({ databases: 8 }, ["--mode", mode]);
		assert.match(output, new RegExp(`${mode} upgrade \\(databases: 8\\)`, "u"));
		assert.match(output, new RegExp(`${left} GiB {2}left after the upgrade`, "u"));
	}
});

await test("the measured archive and the other writes of the window count", () => {
	const free = 38 * GIB;
	assert.equal(check({ free }, ["--dump-percent", "50"]).status, 0);
	assert.equal(check({ free }, ["--dump-percent", "50", "--pending-mib", "4096"]).status, 1);
});

await test("a WAL archive keeps the WAL of the index rebuild on the volume", () => {
	const archived = fits.indexes;
	// 16.65 − 4 = 12.65, below the floor of 15.
	const result = check({ archived });
	assert.equal(result.status, 1, result.output);
	assert.match(result.output, /2\.35 GiB {2}missing\nNO-GO/u);
	assert.equal(check({ archived, free: 43 * GIB }).status, 0);
});

await test("a database that pg_upgrade refuses stops the window before it starts", () => {
	const result = check({}, [], undefined, undefined, "heph_failed_20261204T101500\n");
	assert.equal(result.status, 1, result.output);
	assert.match(result.output, /NO-GO: pg_upgrade refuses .*\nheph_failed_20261204T101500/u);
	assert.doesNotMatch(result.output, /^GO/mu);
});

await test("sizes that the operator read give the same answer without a Pod", () => {
	const { total, free, cluster, tables, indexes, largest, wal, archived, databases } = fits;
	const sizes = [total, free, cluster, tables, indexes, largest, wal, archived, databases].join(
		" ",
	);
	const read = check({}, ["--sizes", sizes], "");
	assert.equal(read.status, 0, read.output);
	assert.equal(read.output, check({}).output);
	for (const wrong of [
		"",
		"1 2 3",
		`${sizes} 8`,
		// Without the number of databases, and with none.
		sizes.slice(0, sizes.lastIndexOf(" ")),
		`${sizes.slice(0, sizes.lastIndexOf(" "))} 0`,
		sizes.replace(" ", " -"),
		`0${sizes}`,
		"0 0 0 0 0 0 0 0 0",
		// Free space and total exchanged, and bytes instead of KiB.
		[free, total, cluster, tables, indexes, largest, wal, archived, databases].join(" "),
		`${total * 1024 * 1024} ${sizes.slice(sizes.indexOf(" ") + 1)}`,
	]) {
		assert.equal(check({}, ["--sizes", wrong]).status, 2, wrong);
	}
});

await test("the check never reports a go when it cannot read the sizes", () => {
	for (const result of [
		check({}, [], ""),
		check({}, [], "pod/a\npod/b"),
		check({}, [], undefined, ""),
		check({}, [], undefined, "1 2\n3\n4 5 6 7 8 x\n"),
		check({}, ["--dump-percent", "6GiB"]),
		check({}, ["--pending-mib"]),
		check({}, ["--pending-mib", ""]),
		// The shell would read the first as octal, and the second would wrap to zero.
		check({}, ["--pending-mib", "011000"]),
		check({}, ["--pending-mib", "18014398509481984"]),
		check({}, ["--mode", "swap"]),
		check({}, ["--unknown", "1"]),
	]) {
		assert.equal(result.status, 2, result.output);
	}
});

await test("the check and the upgrade reserve the same space for each database", () => {
	const reserved = /^DATABASE_MIB=(?<mib>\d+)$/mu.exec(readFileSync(SCRIPT, "utf8"))?.groups?.mib;
	assert.ok(reserved !== undefined);
	assert.match(
		readFileSync(file("docker/postgres/upgrade-cluster.sh"), "utf8"),
		new RegExp(String.raw`need_kib=\$\(\(databases \* ${reserved} \* 1024\)\)`, "u"),
	);
});
