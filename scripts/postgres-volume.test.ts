import assert from "node:assert/strict";
import { execFile, spawn } from "node:child_process";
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
import { promisify } from "node:util";

import {
	get,
	kindOf,
	layersFor,
	list,
	podSpec,
	rendered,
	rolloutAccess,
} from "./kubernetes-chart-render-support.ts";
import { bounded } from "./lib/process.ts";

// oxlint-disable-next-line typescript/strict-void-return -- The same types as in scripts/lib/process.ts.
const execFileAsync = promisify(execFile);
const file = (name: string) => fileURLToPath(new URL(`../${name}`, import.meta.url));
const MIB = 1024;
// The tests run the POSIX scripts of the image and of the chart on paths of this host.
const posixOnly = { skip: process.platform === "win32" };

const statusOf = async (run: Promise<{ status: unknown }>) => {
	const { status } = await run;
	return status;
};
const outputOf = async (run: Promise<{ output: string }>) => {
	const { output } = await run;
	return output;
};
const CLEAN = "shut down";

/**
 * A PostgreSQL volume in a directory, the image's real scripts with their paths moved to it, and programs that stand in
 * for PostgreSQL's. A cluster's pg_control holds only its state. initdb fails, which ends an upgrade that passed every
 * check before it, unless WORKS is set. KILL_AT names the number of the step, counted over the programs that change the
 * volume, at which the upgrade is killed as by a loss of power.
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
	const steps = at("steps");
	// The sampler of the free space is a child of the upgrade. In a container, it ends with the upgrade.
	const step = `printf x >>"${steps}"; [ "$(wc -c <"${steps}" | tr -d ' ')" != "$KILL_AT" ] || {
		for child in $(pgrep -P "$PPID"); do [ "$child" = "$$" ] || kill -9 "$child"; done
		kill -9 "$PPID"; exit 1; }`;
	const program = (name: string, body: string) => {
		mkdirSync(path.dirname(at(name)), { recursive: true });
		writeFileSync(at(name), `#!/bin/sh\n${body}\n`, { mode: 0o755 });
	};
	const calls = at("calls");
	writeFileSync(calls, "");
	mkdirSync(at("data"));
	mkdirSync(at("tmp"));
	for (const major of ["18", "19"]) {
		program(
			`lib/${major}/bin/pg_controldata`,
			`state=$(cat "$2/global/pg_control") || exit 1; echo "Database cluster state: $state"; echo "Time of latest checkpoint: in $LC_ALL $TZ"`,
		);
	}
	program(
		"lib/18/bin/postgres",
		`echo "postgres $*$(cat)" >>"${calls}"; [ -n "$CRASHES" ] || printf '${CLEAN}' >"$3/global/pg_control"`,
	);
	program(
		"lib/19/bin/initdb",
		`${step}
		echo initdb >>"${calls}"; [ -n "$WORKS" ] || exit 1
		new=\${1#--pgdata=}; mkdir -p "$new/global"; echo 19 >"$new/PG_VERSION"; printf '${CLEAN}' >"$new/global/pg_control"`,
	);
	// A link renames the pg_control of the old cluster. PEAK is the space in KiB that the upgrade takes while it runs.
	program(
		"lib/19/bin/pg_upgrade",
		`${step}
		case "$*" in *--check*) exit ;; *--link*) /bin/mv "${at("data/18/docker/global/pg_control")}" "${at("data/18/docker/global/pg_control.old")}" ;; esac
		[ "$WORKS" != fails ] || exit 1
		[ -z "$PEAK" ] || { echo "$PEAK" >"${at("taken")}"; tries=0
			until [ "$(wc -l <"${at("sampled")}" 2>/dev/null || echo 0)" -ge 2 ] || [ "$tries" = 250 ]; do tries=$((tries + 1)); sleep; done; echo 1024 >"${at("taken")}"; }`,
	);
	// The shell starts a background program with SIGINT ignored, and only a program with a handler of its own hears it.
	program(
		"lib/19/bin/postgres",
		`exec "${process.execPath}" -e 'process.on("SIGINT", () => process.exit(0)); setInterval(() => {}, 1000); require("node:fs").writeFileSync("${at("ready")}", "")'`,
	);
	program("lib/19/bin/pg_isready", `[ -e "${at("ready")}" ]`);
	program("lib/19/bin/vacuumdb", "exit 0");
	program("bin/nproc", "echo 2");
	// As root, the script starts again as postgres through the image's gosu. These tests run as one user.
	program("bin/id", "echo 999");
	program("bin/sleep", "exec /bin/sleep 0.02");
	// BSD sed has no -ri, and the setting that it writes plays no role here.
	program("bin/sed", `[ "$1" = -ri ] || exec /usr/bin/sed "$@"`);
	program(
		"bin/mv",
		`${step}
		echo "mv $(echo "$*" | /usr/bin/sed "s|${at("data")}/||g")" >>"${calls}"; exec /bin/mv "$@"`,
	);
	program(
		"bin/df",
		`taken=$(cat "${at("taken")}" 2>/dev/null || echo 0); [ "$taken" != "$PEAK" ] || echo x >>"${at("sampled")}"
		echo header; echo "disk \${TOTAL:-104857600} 0 $((\${FREE:-104857600} - taken)) 0% /"`,
	);
	program("bin/du", `printf '%s\\t.\\n' "\${SIZE:-51200}"`);
	// What is on the volume when a write must reach the disk.
	program(
		"bin/sync",
		`${step}
		[ $# = 0 ] && { echo "sync all" >>"${calls}"; exit; }; echo "sync $(cat "$1") over $(cat "${at("data/hephaestus-major")}" 2>/dev/null)" >>"${calls}"`,
	);
	const run = async (script: string, environment: Record<string, string> = {}) => {
		const options = {
			...bounded(60_000),
			env: {
				PATH: `${at("bin")}${path.delimiter}${process.env.PATH ?? ""}`,
				TMPDIR: at("tmp"),
				...environment,
			},
		};
		// A program that the script leaves behind would hold a pipe open, and the run would never end.
		const output = at("output");
		const command = `exec >"${output}" 2>&1\n${moved(script)}`;
		let status: unknown = 0;
		try {
			await execFileAsync("sh", ["-c", command], options);
		} catch (error) {
			if (!(error instanceof Error && "code" in error)) {
				throw error;
			}
			assert.ok(
				!("killed" in error && error.killed === true),
				`timeout: ${readFileSync(output, "utf8")}`,
			);
			// A signal leaves no code.
			status = error.code;
		}
		return { status, output: readFileSync(output, "utf8") };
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
			for (const name of ["pg_hba.conf", "postgresql.auto.conf", ...files]) {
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
		upgrade: async (mode: "copy" | "link" | "return", environment: Record<string, string> = {}) => {
			rmSync(steps, { force: true });
			rmSync(at("ready"), { force: true });
			return run(`exec ${at("upgrade-cluster.sh")}`, {
				HEPHAESTUS_POSTGRES_MAJOR: mode === "return" ? "18" : "19",
				HEPHAESTUS_POSTGRES_UPGRADE_MODE: mode,
				...environment,
			});
		},
		/** The major that a start selects, in another time zone than the upgrade, or the refusal. */
		start: async () =>
			run(`set -eu; . /usr/local/bin/postgres-major.sh; postgres_select_major`, {
				TZ: "America/New_York",
				LC_ALL: "C.UTF-8",
			}),
	};
}

void test(
	"the upgrade keeps 15 % of the disk free after its reserve",
	posixOnly,
	async (context) => {
		const disk = volume(context);
		disk.cluster("18", CLEAN);
		const total = 1000 * MIB;
		const size = 200 * MIB;
		// The databases of initdb and the directory of temporary files add nothing.
		const added = ["16384", "16385", "123456"];
		for (const [mode, databases] of [
			["link", 0],
			["link", 1],
			["link", 3],
			["copy", 3],
		] as const) {
			rmSync(disk.at("data/18/docker/base"), { recursive: true, force: true });
			for (const name of ["1", "4", "5", "pgsql_tmp", ...added.slice(0, databases)]) {
				mkdirSync(disk.at("data/18/docker/base", name), { recursive: true });
			}
			const reserve = Math.max(databases, 1) * 256 * MIB + (mode === "copy" ? size + size / 10 : 0);
			const fits = { TOTAL: `${total}`, SIZE: `${size}`, FREE: `${(total * 15) / 100 + reserve}` };
			assert.match(
				await outputOf(disk.upgrade(mode, fits)),
				/upgrading PostgreSQL 18 to 19/u,
				mode,
			);
			const short = await disk.upgrade(mode, { ...fits, FREE: `${Number(fits.FREE) - 1}` });
			assert.equal(short.status, 1, mode);
			assert.match(short.output, /must leave 150 MiB free/u, mode);
			assert.doesNotMatch(short.output, /upgrading/u, mode);
		}
	},
);

void test(
	"a failure before pg_upgrade also says that PostgreSQL 18 is unchanged",
	posixOnly,
	async (context) => {
		const disk = volume(context);
		disk.cluster("18", CLEAN);
		const failed = await disk.upgrade("link");
		assert.equal(failed.status, 1);
		assert.match(failed.output, /the upgrade failed, and PostgreSQL 18 is unchanged/u);
		assert.match(disk.calls(), /^initdb$/mu);
		assert.equal(disk.record(), "18");
	},
);

void test(
	"the upgrade recovers an 18 cluster that did not stop cleanly, and continues",
	posixOnly,
	async (context) => {
		for (const state of ["in production", "in crash recovery", "shutting down"]) {
			const disk = volume(context);
			disk.cluster("18", state);
			assert.match(await outputOf(disk.upgrade("link")), /upgrading PostgreSQL 18 to 19/u, state);
			// One server without input. fsync stays on, because nothing else syncs this cluster.
			assert.equal(
				disk.calls().split("\n", 1)[0],
				`postgres --single -D ${disk.at("data/18/docker")} -c archive_mode=off template1`,
				state,
			);
		}
	},
);

void test(
	"the upgrade refuses an 18 cluster that it cannot or must not recover",
	posixOnly,
	async (context) => {
		const crashes = volume(context);
		crashes.cluster("18", "in production");
		assert.match(
			await outputOf(crashes.upgrade("link", { CRASHES: "1" })),
			/did not stop cleanly .*Start it/u,
		);
		assert.doesNotMatch(crashes.calls(), /initdb/u);
		// A restored backup needs its archive and the operator's target.
		for (const name of ["backup_label", "recovery.signal", "standby.signal"]) {
			const restored = volume(context);
			restored.cluster("18", "in production", name);
			assert.match(
				await outputOf(restored.upgrade("link")),
				/did not stop cleanly .*Start it/u,
				name,
			);
			assert.equal(restored.calls(), "", name);
		}
	},
);

void test(
	"the upgrade leaves WAL that waits for the archive to the release",
	posixOnly,
	async (context) => {
		// PostgreSQL also stops cleanly when the archive fails or takes too long.
		for (const state of [CLEAN, "in production"]) {
			const disk = volume(context);
			disk.cluster("18", state);
			mkdirSync(disk.at("data/18/docker/pg_wal/archive_status"), { recursive: true });
			const status = (name: string) =>
				disk.at("data/18/docker/pg_wal/archive_status", `000000010000000000000001.${name}`);
			writeFileSync(status("ready"), "");
			const refused = await disk.upgrade("link");
			assert.equal(refused.status, 1, state);
			assert.match(refused.output, /still wait for the archive, and PostgreSQL 18 is unchanged/u);
			assert.equal(disk.calls(), "", state);
			// The archive has them all, as after the old server of pg_upgrade was killed.
			renameSync(status("ready"), status("done"));
			assert.match(await outputOf(disk.upgrade("link")), /upgrading PostgreSQL 18 to 19/u, state);
		}
	},
);

void test(
	"the new cluster is on the disk before it becomes active, and active before the record",
	posixOnly,
	async (context) => {
		for (const mode of ["link", "copy"] as const) {
			const disk = volume(context);
			disk.cluster("18", CLEAN);
			const upgraded = await disk.upgrade(mode, { WORKS: "1", PEAK: `${50 * MIB}` });
			assert.equal(upgraded.status, 0, upgraded.output);
			assert.match(upgraded.output, /took up to 50 MiB of free space/u, mode);
			const marker = mode === "link" ? "hephaestus-linked" : "hephaestus-upgraded-from";
			for (const name of ["pg_hba.conf", "postgresql.auto.conf", marker]) {
				assert.ok(existsSync(disk.at("data/19/docker", name)), `${mode} ${name}`);
			}
			const calls = disk.calls();
			assert.equal(
				calls.slice(calls.indexOf("initdb")),
				"initdb\nsync all\nmv 19/upgrade 19/docker\nsync 19 over 18\nmv hephaestus-major.tmp hephaestus-major\nsync all\n",
				mode,
			);
			assert.match(await outputOf(disk.start()), /running PostgreSQL 19/u, mode);
			// A linked 18 cluster whose pg_control comes back is neither a way back nor a source, whatever the record says.
			if (mode === "link") {
				const control = disk.at("data/18/docker/global/pg_control");
				renameSync(`${control}.old`, control);
				assert.match(
					await outputOf(disk.upgrade("return")),
					/became part of the PostgreSQL 19 cluster/u,
				);
				disk.record("18");
				const again = await disk.upgrade("copy");
				assert.equal(again.status, 1);
				assert.match(again.output, /is part of an earlier link upgrade/u);
			}
		}
	},
);

void test(
	"an upgrade that fails inside pg_upgrade gives the 18 cluster back at once",
	posixOnly,
	async (context) => {
		for (const mode of ["link", "copy"] as const) {
			const disk = volume(context);
			disk.cluster("18", CLEAN);
			const failed = await disk.upgrade(mode, { WORKS: "fails" });
			assert.equal(failed.status, 1);
			assert.match(failed.output, /the upgrade failed, and PostgreSQL 18 is unchanged/u, mode);
			assert.ok(existsSync(disk.at("data/18/docker/global/pg_control")), mode);
			assert.ok(!existsSync(disk.at("data/19/upgrade")), mode);
			assert.match(await outputOf(disk.start()), /running PostgreSQL 18/u, mode);
		}
	},
);

/** Kills the upgrade at one step. Returns false if it ended before that step, with every step done. */
async function survivesKill(context: TestContext, mode: "copy" | "link", step: number) {
	const disk = volume(context);
	disk.cluster("18", CLEAN);
	const upgrade = await disk.upgrade(mode, { WORKS: "1", KILL_AT: `${step}` });
	if (upgrade.status === 0) {
		return false;
	}
	const at = `${mode}, step ${step}: ${upgrade.output}`;
	assert.equal(upgrade.status, null, at);
	const committed = existsSync(disk.at("data/19/docker/PG_VERSION"));
	const started = await disk.start();
	assert.equal(started.status, 0, `${at}${started.output}`);
	const serves = /running PostgreSQL (?<major>\d+)/u.exec(started.output)?.groups?.major ?? "";
	// A copy that the volume does not record yet leaves 18 active.
	if (mode === "link") {
		assert.equal(serves, committed ? "19" : "18", at);
	}
	assert.ok(existsSync(disk.at("data", serves, "docker/global/pg_control")), at);
	const next = await disk.upgrade(mode, { WORKS: "1" });
	assert.equal(next.status, 0, `${at}${next.output}`);
	assert.equal(disk.record(), "19", at);
	assert.match(await outputOf(disk.start()), /running PostgreSQL 19/u, at);
	return true;
}

void test(
	"after a kill at any step, one complete cluster serves and the next try ends on 19",
	posixOnly,
	async (context) => {
		// initdb, two calls of pg_upgrade, two records of two steps, two syncs of everything, and the commit.
		const steps = 10;
		for (const mode of ["link", "copy"] as const) {
			const killed = await Promise.all(
				Array.from({ length: steps + 1 }, async (_, index) =>
					survivesKill(context, mode, index + 1),
				),
			);
			assert.deepEqual(killed, [...Array.from({ length: steps }, () => true), false], mode);
		}
	},
);

void test("a record that cannot be written leaves the old one", posixOnly, async (context) => {
	for (const failing of ["sync", "mv"]) {
		const disk = volume(context);
		disk.cluster("18", CLEAN);
		disk.cluster("19", CLEAN);
		disk.record("19");
		disk.program("bin/pgbackrest", "exit 0");
		disk.program(`bin/${failing}`, "exit 1");
		assert.notEqual(await statusOf(disk.run(restoreScript(18), { RESTORE_TIME: "" })), 0, failing);
		assert.equal(disk.record(), "19", failing);
	}
	const full = volume(context);
	full.cluster("18", CLEAN);
	full.cluster("19", CLEAN);
	full.record("19");
	full.program("bin/pgbackrest", "exit 0");
	// A directory at the name of the temporary file stands for a write that fails.
	mkdirSync(full.at("data/hephaestus-major.tmp"));
	assert.notEqual(await statusOf(full.run(restoreScript(18), { RESTORE_TIME: "" })), 0);
	assert.equal(full.record(), "19");
});

void test(
	"a return never starts an 18 cluster that PostgreSQL 19 can have written to",
	posixOnly,
	async (context) => {
		const linked = volume(context);
		linked.cluster("19", CLEAN, "hephaestus-linked");
		linked.cluster("18", CLEAN);
		linked.record("19");
		const control = linked.at("data/18/docker/global/pg_control");
		renameSync(control, `${control}.old`);
		assert.match(
			await outputOf(linked.upgrade("return")),
			/became part of the PostgreSQL 19 cluster/u,
		);
		// Someone renames it back by hand, as the output of pg_upgrade describes.
		renameSync(`${control}.old`, control);
		const renamed = await linked.upgrade("return");
		assert.equal(renamed.status, 1);
		assert.match(renamed.output, /became part of the PostgreSQL 19 cluster/u);
		assert.equal(linked.record(), "19");

		const copied = volume(context);
		copied.cluster("19", CLEAN, "hephaestus-upgraded-from");
		copied.cluster("18", CLEAN);
		copied.record("19");
		assert.equal(await statusOf(copied.upgrade("return")), 0);
		assert.equal(copied.record(), "18");
		// The new record is on the disk before it replaces the old one.
		assert.match(
			copied.calls(),
			/^sync 18 over 19\nmv hephaestus-major.tmp hephaestus-major\nsync all\n$/u,
		);
	},
);

void test(
	"an 18 cluster whose restore did not end is never upgraded or returned to",
	posixOnly,
	async (context) => {
		const disk = volume(context);
		disk.cluster("18", undefined);
		disk.record("18");
		const upgrade = await disk.upgrade("link");
		assert.equal(upgrade.status, 1);
		assert.match(upgrade.output, /18 cluster is not complete, .*Repeat the restore/u);
		assert.doesNotMatch(disk.calls(), /postgres|initdb/u);

		disk.cluster("19", CLEAN, "hephaestus-upgraded-from");
		disk.record("19");
		const returned = await disk.upgrade("return");
		assert.equal(returned.status, 1);
		assert.match(returned.output, /18 cluster is not complete, .*Restore the final archive/u);
		assert.equal(disk.record(), "19");
		assert.equal(await statusOf(disk.start()), 0);
	},
);

void test(
	"the files of one major in the directory of the other are no cluster",
	posixOnly,
	async (context) => {
		const disk = volume(context);
		disk.cluster("18", CLEAN);
		writeFileSync(disk.at("data/18/docker/PG_VERSION"), "19\n");
		const refused = await disk.start();
		assert.equal(refused.status, 1);
		assert.match(refused.output, /holds files but no complete cluster/u);
		disk.cluster("19", CLEAN);
		disk.record("19");
		assert.equal(await statusOf(disk.start()), 0);
		disk.record("18");
		assert.match(
			await outputOf(disk.start()),
			/records PostgreSQL 18 as active, but holds no cluster of it/u,
		);
	},
);

void test("each refusal to choose a cluster links to its steps", posixOnly, async (context) => {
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
		const refused = await disk.start();
		assert.equal(refused.status, 1, message);
		assert.ok(refused.output.includes(message), refused.output);
		assert.match(refused.output, /upgrade#if-postgresql-refuses-the-volume/u, message);
		assert.ok(guide.includes(message), message);
	}
});

void test(
	"an 18 cluster whose restore did not end does not stop the 19 copy that runs",
	posixOnly,
	async (context) => {
		const disk = volume(context);
		disk.cluster("18", undefined);
		disk.cluster("19", CLEAN);
		writeFileSync(
			disk.at("data/19/docker/hephaestus-upgraded-from"),
			`Database cluster state: ${CLEAN}\nLatest checkpoint location: ${CLEAN}\n`,
		);
		disk.record("19");
		const started = await disk.start();
		assert.equal(started.status, 0, started.output);
		assert.match(started.output, /18 cluster beside it is not complete/u);
		assert.match(started.output, /running PostgreSQL 19/u);
	},
);

/** The shell command of the chart's restore Job. */
function restoreScript(majorVersion: 18 | 19): string {
	const restore = rendered([
		...layersFor("small"),
		rolloutAccess,
		{
			postgresql: {
				majorVersion,
				backup: {
					enabled: true,
					clientTlsSecret: "hephaestus-postgresql-backup-tls",
					s3: { bucket: "hephaestus-backups", endpoint: "s3.example.test", region: "eu-central-1" },
					readOnly: false,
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

void test(
	"the restore Job records the major only after pgBackRest succeeded",
	posixOnly,
	async (context) => {
		const script = restoreScript(18);
		const disk = volume(context);
		disk.cluster("18", CLEAN);
		disk.cluster("19", CLEAN);
		disk.record("19");
		disk.program("bin/pgbackrest", `echo "pgbackrest $*" >>"${disk.at("calls")}"; exit "$RESULT"`);
		const time = "2026-10-24 19:25:31+00";

		const failed = await disk.run(script, { RESULT: "3", RESTORE_TIME: time });
		assert.equal(failed.status, 3, failed.output);
		assert.equal(disk.record(), "19");
		assert.match(
			disk.calls(),
			/--delta --type=time --target=2026-10-24 19:25:31\+00 --target-action=promote restore$/mu,
		);

		const restored = await disk.run(script, { RESULT: "0", RESTORE_TIME: "" });
		assert.equal(restored.status, 0, restored.output);
		assert.equal(disk.record(), "18");
		assert.match(
			disk.calls(),
			/^pgbackrest --stanza=hephaestus --delta restore\nsync 18 over 19\nmv hephaestus-major.tmp hephaestus-major\nsync all$/mu,
		);

		// The backup is from the other major: pgBackRest succeeds, and the major that runs stays.
		disk.record("19");
		disk.program("bin/pgbackrest", `echo 19 >"${disk.at("data/18/docker/PG_VERSION")}"`);
		const other = await disk.run(script, { RESTORE_TIME: "" });
		assert.equal(other.status, 1, other.output);
		assert.match(other.output, /the restored cluster is not PostgreSQL 18/u);
		assert.equal(disk.record(), "19");
		assert.equal(await statusOf(disk.start()), 0);

		// The Pod is deleted while pgBackRest runs: the Job ends at once and records nothing.
		disk.record("19");
		disk.program("bin/pgbackrest", "echo started; exec sleep 20");
		const job = spawn("sh", ["-c", disk.moved(script)], {
			env: {
				PATH: `${disk.at("bin")}${path.delimiter}${process.env.PATH ?? ""}`,
				RESTORE_TIME: "",
			},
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
	},
);

void test(
	"the restore Job never writes into files that a link upgrade shares",
	posixOnly,
	async (context) => {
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
			const refused = await disk.run(script, { RESTORE_TIME: "" });
			assert.equal(refused.status, 1, name);
			assert.match(refused.output, /Move both aside first/u, name);
			assert.equal(disk.calls(), "", name);
		}
	},
);

void test(
	"the space check counts the indexes of every database that the rebuild covers",
	posixOnly,
	async (context) => {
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
			*max_wal_size*) echo "1048576 \${ARCHIVED:-f} 2" ;;
			*datname*) printf 'postgres\\nhephaestus\\nsecond database\\n' ;;
			*) case $PGDATABASE in
				hephaestus) echo "4194304 1048576" ;;
				"second database") [ -z "$UNREAD" ] || exit 1; echo "2097152 1572864" ;;
				*) echo "0 0" ;;
			esac ;;
		esac`,
		);
		const check = async (environment: Record<string, string> = {}) =>
			disk.run(
				readFileSync(file("deploy/platform/hephaestus-postgres-upgrade-space.sh"), "utf8").replace(
					/^PENDING_MIB=$/mu,
					"PENDING_MIB=0",
				),
				{ POSTGRES_USER: "root", POSTGRES_DB: "hephaestus", SIZE: "10485760", ...environment },
			);
		const { output } = await check();
		assert.match(output, / 6\.00 GiB {2}the database without its indexes/u);
		assert.match(output, /-0\.50 GiB {2}link upgrade \(databases: 2\)/u);
		assert.match(output, /-6\.00 GiB {2}index rebuild at the first start/u);
		assert.match(output, /-1\.65 GiB {2}way back: temporary files of its largest index/u);
		assert.match(output, /[- ]0\.00 GiB {2}WAL of the index rebuild/u);
		assert.match(
			await outputOf(check({ ARCHIVED: "t" })),
			/-6\.00 GiB {2}WAL of the index rebuild/u,
		);
		const unread = await check({ UNREAD: "1" });
		assert.equal(unread.status, 2, unread.output);
		assert.doesNotMatch(unread.output, /^GO/mu);
	},
);
