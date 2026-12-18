import assert from "node:assert/strict";
import { spawn, spawnSync } from "node:child_process";
import { once } from "node:events";
import {
	existsSync,
	mkdirSync,
	mkdtempSync,
	readFileSync,
	renameSync,
	rmSync,
	writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test, type TestContext } from "node:test";
import { fileURLToPath } from "node:url";

import {
	get,
	kindOf,
	layersFor,
	list,
	podSpec,
	rendered,
	sandboxLayer,
} from "./kubernetes-chart-render-support.ts";
import { bounded } from "./lib/process.ts";

const file = (name: string) => fileURLToPath(new URL(`../${name}`, import.meta.url));
const MIB = 1024;
const CLEAN = "shut down";

/**
 * A PostgreSQL volume in a directory, the image's real scripts with their paths moved to it, and programs that stand in
 * for PostgreSQL's. A cluster's pg_control holds only its state. initdb fails, which ends an upgrade that passed every
 * check before it.
 */
function volume(context: TestContext) {
	const root = mkdtempSync(path.join(tmpdir(), "heph-volume-"));
	context.after(() => rmSync(root, { recursive: true, force: true }));
	const at = (...parts: string[]) => path.join(root, ...parts);
	const moved = (script: string) =>
		script
			.replaceAll("/usr/local/bin/postgres-major.sh", at("postgres-major.sh"))
			.replaceAll("/var/lib/postgresql", at("data"))
			.replaceAll("/usr/lib/postgresql", at("lib"));
	for (const name of ["postgres-major.sh", "upgrade-cluster.sh"]) {
		writeFileSync(at(name), moved(readFileSync(file(`docker/postgres/${name}`), "utf8")), {
			mode: 0o755,
		});
	}
	const program = (name: string, body: string) => {
		mkdirSync(path.dirname(at(name)), { recursive: true });
		writeFileSync(at(name), `#!/bin/sh\n${body}\n`, { mode: 0o755 });
	};
	const calls = at("calls");
	writeFileSync(calls, "");
	mkdirSync(at("data"));
	for (const major of ["18", "19"]) {
		program(
			`lib/${major}/bin/pg_controldata`,
			`state=$(cat "$2/global/pg_control") || exit 1; echo "Database cluster state: $state"; echo "Latest checkpoint location: $state"`,
		);
	}
	program(
		"lib/18/bin/pg_ctl",
		`echo "pg_ctl $*" >>"${calls}"; case "$*" in *stop) [ -n "$CRASHES" ] || printf '${CLEAN}' >"$2/global/pg_control" ;; esac`,
	);
	program("lib/19/bin/initdb", `echo initdb >>"${calls}"; exit 1`);
	program("bin/df", `echo header; echo "disk \${TOTAL:-104857600} 0 \${FREE:-104857600} 0% /"`);
	program("bin/du", `printf '%s\\t.\\n' "\${SIZE:-51200}"`);
	// What is on the volume when a write must reach the disk.
	program(
		"bin/sync",
		`[ $# = 0 ] && exit; echo "sync $(cat "$1") over $(cat "${at("data/hephaestus-major")}" 2>/dev/null)" >>"${calls}"`,
	);
	const run = (script: string, environment: Record<string, string> = {}) => {
		const result = spawnSync("sh", ["-c", moved(script)], {
			encoding: "utf8",
			...bounded(30_000),
			env: { PATH: `${at("bin")}${path.delimiter}${process.env.PATH ?? ""}`, ...environment },
		});
		return { status: result.status, output: result.stdout + result.stderr };
	};
	return {
		at,
		moved,
		program,
		run,
		calls: () => readFileSync(calls, "utf8"),
		cluster: (major: "18" | "19", state: string | undefined, ...files: string[]) => {
			mkdirSync(at("data", major, "docker/global"), { recursive: true });
			writeFileSync(at("data", major, "docker/PG_VERSION"), `${major}\n`);
			if (state !== undefined) {
				writeFileSync(at("data", major, "docker/global/pg_control"), state);
			}
			for (const name of files) {
				writeFileSync(at("data", major, "docker", name), "");
			}
		},
		record: (major?: "18" | "19") => {
			if (major !== undefined) {
				writeFileSync(at("data/hephaestus-major"), `${major}\n`);
			}
			return existsSync(at("data/hephaestus-major"))
				? readFileSync(at("data/hephaestus-major"), "utf8").trim()
				: undefined;
		},
		upgrade: (mode: "copy" | "link" | "return", environment: Record<string, string> = {}) =>
			run(at("upgrade-cluster.sh"), {
				HEPHAESTUS_POSTGRES_MAJOR: mode === "return" ? "18" : "19",
				HEPHAESTUS_POSTGRES_UPGRADE_MODE: mode,
				...environment,
			}),
		start: () => run(`set -eu; . /usr/local/bin/postgres-major.sh; postgres_select_major`),
	};
}

void test("the upgrade keeps 15 % of the disk free after its reserve", (context) => {
	const disk = volume(context);
	disk.cluster("18", CLEAN);
	const total = 1000 * MIB;
	const size = 200 * MIB;
	for (const [mode, reserve] of [
		["link", 256 * MIB],
		["copy", 256 * MIB + size + size / 10],
	] as const) {
		const fits = { TOTAL: `${total}`, SIZE: `${size}`, FREE: `${(total * 15) / 100 + reserve}` };
		assert.match(disk.upgrade(mode, fits).output, /upgrading PostgreSQL 18 to 19/u, mode);
		const short = disk.upgrade(mode, { ...fits, FREE: `${Number(fits.FREE) - 1}` });
		assert.equal(short.status, 1, mode);
		assert.match(short.output, /must leave 150 MiB free/u, mode);
		assert.doesNotMatch(short.output, /upgrading/u, mode);
	}
});

void test("a failure before pg_upgrade also says that PostgreSQL 18 is unchanged", (context) => {
	const disk = volume(context);
	disk.cluster("18", CLEAN);
	const failed = disk.upgrade("link");
	assert.equal(failed.status, 1);
	assert.match(failed.output, /the upgrade failed, and PostgreSQL 18 is unchanged/u);
	assert.match(disk.calls(), /^initdb$/mu);
	assert.equal(disk.record(), "18");
});

void test("the upgrade recovers an 18 cluster that did not stop cleanly, and continues", (context) => {
	for (const state of ["in production", "in crash recovery", "shutting down"]) {
		const disk = volume(context);
		disk.cluster("18", state);
		assert.match(disk.upgrade("link").output, /upgrading PostgreSQL 18 to 19/u, state);
		const [start, stop] = disk.calls().split("\n");
		assert.match(start ?? "", /listen_addresses= .*archive_mode=off.* start$/u, state);
		assert.match(stop ?? "", /-m fast stop$/u, state);
	}
});

void test("the upgrade refuses an 18 cluster that it cannot or must not recover", (context) => {
	const crashes = volume(context);
	crashes.cluster("18", "in production");
	assert.match(
		crashes.upgrade("link", { CRASHES: "1" }).output,
		/did not stop cleanly .*Start it/u,
	);
	assert.doesNotMatch(crashes.calls(), /initdb/u);
	// A restored backup needs its archive and the operator's target.
	for (const name of ["backup_label", "recovery.signal", "standby.signal"]) {
		const restored = volume(context);
		restored.cluster("18", "in production", name);
		assert.match(restored.upgrade("link").output, /did not stop cleanly .*Start it/u, name);
		assert.equal(restored.calls(), "", name);
	}
});

void test("a return never starts an 18 cluster that PostgreSQL 19 can have written to", (context) => {
	const linked = volume(context);
	linked.cluster("19", CLEAN, "hephaestus-linked");
	linked.cluster("18", CLEAN);
	linked.record("19");
	const control = linked.at("data/18/docker/global/pg_control");
	renameSync(control, `${control}.old`);
	assert.match(linked.upgrade("return").output, /became part of the PostgreSQL 19 cluster/u);
	// Someone renames it back by hand, as the output of pg_upgrade describes.
	renameSync(`${control}.old`, control);
	const renamed = linked.upgrade("return");
	assert.equal(renamed.status, 1);
	assert.match(renamed.output, /became part of the PostgreSQL 19 cluster/u);
	assert.equal(linked.record(), "19");

	const copied = volume(context);
	copied.cluster("19", CLEAN, "hephaestus-upgraded-from");
	copied.cluster("18", CLEAN);
	copied.record("19");
	assert.equal(copied.upgrade("return").status, 0);
	assert.equal(copied.record(), "18");
	// The new record is on the disk before it replaces the old one.
	assert.match(copied.calls(), /^sync 18 over 19$/mu);
});

void test("an 18 cluster whose restore did not end is never upgraded or returned to", (context) => {
	const disk = volume(context);
	disk.cluster("18", undefined);
	disk.record("18");
	const upgrade = disk.upgrade("link");
	assert.equal(upgrade.status, 1);
	assert.match(upgrade.output, /18 cluster is not complete, .*Repeat the restore/u);
	assert.equal(disk.calls(), "");

	disk.cluster("19", CLEAN, "hephaestus-upgraded-from");
	disk.record("19");
	const returned = disk.upgrade("return");
	assert.equal(returned.status, 1);
	assert.match(returned.output, /18 cluster is not complete, .*Restore the final archive/u);
	assert.equal(disk.record(), "19");
	assert.equal(disk.start().status, 0);
});

void test("the files of one major in the directory of the other are no cluster", (context) => {
	const disk = volume(context);
	disk.cluster("18", CLEAN);
	writeFileSync(disk.at("data/18/docker/PG_VERSION"), "19\n");
	const refused = disk.start();
	assert.equal(refused.status, 1);
	assert.match(refused.output, /holds files but no complete cluster/u);
	disk.cluster("19", CLEAN);
	disk.record("19");
	assert.equal(disk.start().status, 0);
	disk.record("18");
	assert.match(disk.start().output, /records PostgreSQL 18 as active, but holds no cluster of it/u);
});

void test("each refusal to choose a cluster links to its steps", (context) => {
	const lost = volume(context);
	lost.cluster("18", CLEAN);
	lost.record("19");
	const both = volume(context);
	both.cluster("18", CLEAN);
	both.cluster("19", CLEAN);
	const partial = volume(context);
	mkdirSync(partial.at("data/18/docker/base"), { recursive: true });
	const older = volume(context);
	older.cluster("18", "in production");
	older.cluster("19", CLEAN);
	older.record("19");
	writeFileSync(
		older.at("data/19/docker/hephaestus-upgraded-from"),
		`Database cluster state: ${CLEAN}\nLatest checkpoint location: ${CLEAN}\n`,
	);
	const guide = readFileSync(file("docs/admin/upgrade.mdx"), "utf8");
	assert.match(guide, /^### If PostgreSQL refuses the volume$/mu);
	for (const [disk, message] of [
		[lost, "as active, but holds no cluster of it"],
		[both, "but no record of the active one"],
		[partial, "holds files but no complete cluster"],
		[older, "is a copy of an older state of the PostgreSQL 18 cluster"],
	] as const) {
		const refused = disk.start();
		assert.equal(refused.status, 1, message);
		assert.ok(refused.output.includes(message), refused.output);
		assert.match(refused.output, /upgrade#if-postgresql-refuses-the-volume/u, message);
		assert.ok(guide.includes(message), message);
	}
});

void test("an 18 cluster whose restore did not end does not stop the 19 copy that runs", (context) => {
	const disk = volume(context);
	disk.cluster("18", undefined);
	disk.cluster("19", CLEAN);
	writeFileSync(
		disk.at("data/19/docker/hephaestus-upgraded-from"),
		`Database cluster state: ${CLEAN}\nLatest checkpoint location: ${CLEAN}\n`,
	);
	disk.record("19");
	const started = disk.start();
	assert.equal(started.status, 0, started.output);
	assert.match(started.output, /18 cluster beside it is not complete/u);
	assert.match(started.output, /running PostgreSQL 19/u);
});

/** The shell command of the chart's restore Job. */
function restoreScript(majorVersion: 18 | 19): string {
	const restore = rendered([
		...layersFor("small"),
		sandboxLayer,
		{
			postgresql: {
				majorVersion,
				backup: {
					enabled: true,
					clientTlsSecret: "hephaestus-postgresql-backup-tls",
					s3: { bucket: "hephaestus-backups", endpoint: "s3.example.test", region: "eu-central-1" },
					restore: { enabled: true },
				},
			},
		},
	]).find(
		(resource) =>
			kindOf(resource) === "Job" &&
			get(podSpec(resource), "restartPolicy") === "Never" &&
			JSON.stringify(resource).includes("RESTORE_TIME"),
	);
	const [container] = list(get(podSpec(restore), "containers"));
	return String(list(get(container, "command")).at(-1));
}

void test("the restore Job records the major only after pgBackRest succeeded", async (context) => {
	const script = restoreScript(18);
	const disk = volume(context);
	disk.cluster("18", CLEAN);
	disk.cluster("19", CLEAN);
	disk.record("19");
	disk.program("bin/pgbackrest", `echo "pgbackrest $*" >>"${disk.at("calls")}"; exit "$RESULT"`);
	const time = "2026-10-24 19:25:31+00";

	const failed = disk.run(script, { RESULT: "3", RESTORE_TIME: time });
	assert.equal(failed.status, 3, failed.output);
	assert.equal(disk.record(), "19");
	assert.match(
		disk.calls(),
		/--delta --type=time --target=2026-10-24 19:25:31\+00 --target-action=promote restore$/mu,
	);

	const restored = disk.run(script, { RESULT: "0", RESTORE_TIME: "" });
	assert.equal(restored.status, 0, restored.output);
	assert.equal(disk.record(), "18");
	assert.match(disk.calls(), /^pgbackrest --stanza=hephaestus --delta restore\nsync 18 over 19$/mu);

	// The backup is from the other major: pgBackRest succeeds, and the major that runs stays.
	disk.record("19");
	disk.program("bin/pgbackrest", `echo 19 >"${disk.at("data/18/docker/PG_VERSION")}"`);
	const other = disk.run(script, { RESTORE_TIME: "" });
	assert.equal(other.status, 1, other.output);
	assert.match(other.output, /the restored cluster is not PostgreSQL 18/u);
	assert.equal(disk.record(), "19");
	assert.equal(disk.start().status, 0);

	// The Pod is deleted while pgBackRest runs: the Job ends at once and records nothing.
	disk.record("19");
	disk.program("bin/pgbackrest", "echo started; exec sleep 20");
	const job = spawn("sh", ["-c", disk.moved(script)], {
		env: { PATH: `${disk.at("bin")}${path.delimiter}${process.env.PATH ?? ""}`, RESTORE_TIME: "" },
		detached: true,
		stdio: ["ignore", "pipe", "ignore"],
	});
	const ended = once(job, "exit");
	await once(job.stdout, "data");
	const stopped = Date.now();
	job.kill("SIGTERM");
	assert.deepEqual(await ended, [143, null]);
	assert.ok(Date.now() - stopped < 5000, "the Job waited for pgBackRest");
	assert.equal(disk.record(), "19");
	// The kernel ends the rest of a Pod with its first process. Here, the process group stands for it.
	process.kill(-(job.pid ?? Number.NaN), "SIGKILL");
});

void test("the restore Job never writes into files that a link upgrade shares", (context) => {
	const script = restoreScript(18);
	for (const [name, files] of [
		["18/docker/global/pg_control.old", []],
		["18/docker/global/pg_control", ["hephaestus-linked"]],
	] as const) {
		const disk = volume(context);
		disk.cluster("18", undefined);
		disk.cluster("19", CLEAN, ...files);
		writeFileSync(disk.at("data", name), CLEAN);
		disk.program("bin/pgbackrest", `echo pgbackrest >>"${disk.at("calls")}"`);
		const refused = disk.run(script, { RESTORE_TIME: "" });
		assert.equal(refused.status, 1, name);
		assert.match(refused.output, /Move both aside first/u, name);
		assert.equal(disk.calls(), "", name);
	}
});

void test("the space check counts the indexes of every database that the rebuild covers", (context) => {
	const disk = volume(context);
	disk.cluster("18", CLEAN);
	// The Pod's own command runs here, against a psql that knows three databases.
	disk.program(
		"bin/kubectl",
		`
		case " $* " in *" get pods "*) echo pod/hephaestus-postgresql-0; exit ;; esac
		while [ "$1" != -- ]; do shift; done
		shift; exec "$@"`,
	);
	disk.program(
		"bin/psql",
		`
		case "$*" in
			*datcon* | *NOT*) ;;
			*pg_database_size*) echo 6291456 ;;
			*max_wal_size*) echo "1048576 \${ARCHIVED:-f}" ;;
			*datname*) printf 'postgres\\nhephaestus\\nsecond database\\n' ;;
			*) case $PGDATABASE in
				hephaestus) echo "4194304 1048576" ;;
				"second database") [ -z "$UNREAD" ] || exit 1; echo "2097152 1572864" ;;
				*) echo "0 0" ;;
			esac ;;
		esac`,
	);
	const check = (environment: Record<string, string> = {}) =>
		disk.run(
			readFileSync(file("deploy/platform/hephaestus-postgres-upgrade-space.sh"), "utf8").replace(
				/^PENDING_MIB=$/mu,
				"PENDING_MIB=0",
			),
			{ POSTGRES_USER: "root", POSTGRES_DB: "hephaestus", SIZE: "10485760", ...environment },
		);
	const { output } = check();
	assert.match(output, / 6\.00 GiB {2}the database without its indexes/u);
	assert.match(output, /-6\.00 GiB {2}index rebuild at the first start/u);
	assert.match(output, /-1\.65 GiB {2}way back: temporary files of its largest index/u);
	assert.match(output, / 0\.00 GiB {2}WAL of the index rebuild/u);
	assert.match(check({ ARCHIVED: "t" }).output, /-6\.00 GiB {2}WAL of the index rebuild/u);
	const unread = check({ UNREAD: "1" });
	assert.equal(unread.status, 2, unread.output);
	assert.doesNotMatch(unread.output, /^GO/mu);
});
