import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import process from "node:process";
import { test } from "node:test";
import { pathToFileURL } from "node:url";

import { asArray, asRecord, asString } from "./lib/json.ts";

/** The part whose process is killed, as when the runner has no memory left. */
const KILLED = "10";

interface Call {
	part: string;
	args: string[];
}

/**
 * Checks that a process creates containers under its own prefix, and uses its own network and writable volumes. A part
 * names nothing of the run or of another part, except the run's cluster, which it reads. All share one Docker host.
 */
function assertOwnNames({ part, args }: Call, runId: string): void {
	const prefix = part === "run" ? `${runId}-` : `${runId}-${part}-`;
	if (args[0] === "run" || args[0] === "create") {
		assert.ok(args.includes("--name"), `A container has no name: ${args.join(" ")}`);
	}
	// The run also names what a killed part left.
	if (part !== "run") {
		const others = args
			.filter((arg) => arg !== `${runId}-data:/from:ro`)
			.filter((arg) => arg.includes(runId) && !`${arg}-`.includes(prefix));
		assert.deepEqual(others, [], `Part ${part} names what is not its own: ${args.join(" ")}`);
	}
	for (const [index, arg] of args.entries()) {
		const value = args[index + 1] ?? "";
		if (arg === "--publish") {
			assert.match(value, /^127\.0\.0\.1::\d+$/u, "Docker chooses the port on the host");
		} else if (arg === "--network") {
			assert.equal(`${value}-`, prefix);
		} else if (arg === "--name" || (arg === "--volume" && !value.endsWith(":ro"))) {
			assert.ok(value.startsWith(prefix), `${value} does not belong to ${prefix}`);
		}
	}
}

const readLines = (file: string) =>
	readFileSync(file, "utf8")
		.trim()
		.split("\n")
		.map((line) => asRecord(JSON.parse(line), "line"));

/** Checks that no two processes write to one directory of the runner. */
function assertOwnDirectories(writes: ReturnType<typeof readLines>): void {
	const writers = new Map<string, Set<string>>();
	for (const write of writes) {
		const directory = asString(write.directory, "directory");
		const parts = writers.get(directory) ?? new Set();
		writers.set(directory, parts.add(asString(write.part, "part")));
	}
	for (const kind of ["heph-hold-", "heph-space-"]) {
		assert.ok(
			[...writers.keys()].some((directory) => path.basename(directory).startsWith(kind)),
			kind,
		);
	}
	for (const [directory, parts] of writers) {
		assert.equal(parts.size, 1, `${directory} is written by ${[...parts].join(", ")}`);
	}
}

// A stub Docker answers each part and the run that starts it. It proves which names they use and what the run reports.
// CI runs the PostgreSQL operations.
// Windows has no signal that ends a process, and the drill runs only on Linux.
await test(
	"the parts of the PostgreSQL 19 upgrade share no name or directory, and each failed or killed part names itself",
	{
		skip: process.platform === "win32",
	},
	() => {
		const directory = mkdtempSync(path.join(tmpdir(), "major-upgrade-parts-"));
		try {
			const preload = path.join(directory, "stubs.mjs");
			const commands = path.join(directory, "commands");
			const writes = path.join(directory, "writes");
			writeFileSync(
				preload,
				`import childProcess from "node:child_process";
import fs from "node:fs";
import { syncBuiltinESMExports } from "node:module";
import path from "node:path";
let major = "18";
let attempts = 0;
const part = process.argv[6] ?? "run";
const write = fs.writeFileSync;
const record = (file, line) => write(file, JSON.stringify({ part, ...line }) + "\\n", { flag: "a" });
for (const name of ["mkdirSync", "writeFileSync"]) {
  const original = fs[name];
  fs[name] = (file, ...rest) => {
    record(${JSON.stringify(writes)}, { directory: path.dirname(String(file)) });
    return original(file, ...rest);
  };
}
globalThis.fetch = async () => new Response("ok");
childProcess.spawnSync = (executable, args, options = {}) => {
  const done = (stdout, status = 0) => {
    const binary = options.encoding === undefined;
    return { status, signal: null, stdout: binary ? Buffer.from(stdout) : stdout, stderr: binary ? Buffer.alloc(0) : "" };
  };
  if (executable === "sh") return done("  -2.00 GiB  link upgrade (databases: 8) heph_failed_20261218t000000");
  if (executable !== "docker") throw new Error("Unexpected command: " + executable);
  record(${JSON.stringify(commands)}, { args });
  if (args[0] === "run" && args.includes("--detach")) {
    major = args.find((arg) => arg.startsWith("HEPHAESTUS_POSTGRES_MAJOR="))?.split("=")[1] ?? major;
  }
  const command = args.join(" ");
  if (args[0] === "ps") return done("container-of-" + args.at(-1).split("^")[1]);
  if (command.includes("upgrade-cluster.sh")) {
    if (part === "0" && ++attempts === 1) return done("the upgrade failed, and PostgreSQL 18 is unchanged", 1);
    if (part === "0") return done("the unfinished link upgrade is undone");
    if (part === "3" && command.includes("MODE=return") && major === "19") return done("became part of the PostgreSQL 19 cluster in a link upgrade", 1);
    if (part === "3" && command.includes("MODE=copy")) return done("must allow connections", 1);
    return done("and 1000 MiB were reserved");
  }
  if (part === "4" && args.at(-1) === "new-postgres" && args.includes("--detach")) major = "19";
  if (args[0] === "port") return done("127.0.0.1:18080");
  if (args[0] === "inspect") return done("running");
  // More than a pipe takes at once, so an output that ends early loses the last line.
  if (args[0] === "logs") return done("HELD\\n" + "x".repeat(300_000) + "\\nend of the log of " + part);
  if (part === ${JSON.stringify(KILLED)} && args[0] === "run") process.kill(process.pid, "SIGKILL");
  if (/pg_dump(?:all)? /u.test(command)) return done("dump");
  if (command.includes("pg_restore --list")) return done("TABLE DATA");
  if (command.includes("datcollversion")) return done("");
  if (command.includes("server_version_num") && command.includes("SHOW")) return done(major + "0004");
  if (command.includes("pg_database_size")) return done("1000");
  return done("");
};
syncBuiltinESMExports();
`,
			);
			const result = spawnSync(
				process.execPath,
				[
					"scripts/postgres-major-upgrade-test.ts",
					"old-app",
					"old-postgres",
					"new-app",
					"new-postgres",
				],
				{
					encoding: "utf8",
					timeout: 60_000,
					maxBuffer: 64 * 1024 * 1024,
					env: { ...process.env, NODE_OPTIONS: `--import=${pathToFileURL(preload).href}` },
				},
			);
			const calls = readLines(commands).map((call) => ({
				part: asString(call.part, "part"),
				args: asArray(call.args, "args").map(String),
			}));

			const runId =
				calls.find(({ args }) => args[0] === "network" && args[1] === "create")?.args[2] ?? "";
			assert.match(runId, /^major-upgrade-[0-9a-f]{8}$/u);
			for (const call of calls) {
				assertOwnNames(call, runId);
			}
			// Each kind of container appears in a part, so the check above has seen its name.
			for (const kind of [
				"postgres",
				"application",
				"migration",
				"upgrade",
				"shell",
				"sampler",
				"refused",
			]) {
				assert.ok(
					calls.some(
						({ part, args }) => part !== "run" && args.includes(`${runId}-${part}-${kind}`),
					),
					kind,
				);
			}

			assertOwnDirectories(readLines(writes));

			const [, results = ""] = result.stdout.split("== Results\n");
			const named = [...results.matchAll(/^(?<verdict>passed|FAILED): (?<name>.+)$/gmu)];
			assert.equal(new Set(calls.map(({ part }) => part)).size, named.length + 1, result.stdout);
			assert.equal(named.length, 11);
			const ordered = (part: string, patterns: RegExp[]) => {
				const steps = calls.filter((call) => call.part === part).map(({ args }) => args.join(" "));
				let next = 0;
				for (const pattern of patterns) {
					const index = steps.slice(next).findIndex((command) => pattern.test(command));
					assert.ok(index !== -1, `Part ${part} must run ${String(pattern)} in order`);
					next += index + 1;
				}
			};
			ordered("run", [
				/e2e,migrate .*old-app/u,
				/e2e .*old-app/u,
				/INSERT INTO major_upgrade_probe/u,
				/stop /u,
				/pg_dump /u,
				/pg_restore --list/u,
				/pg_restore --file/u,
				/pg_dumpall/u,
				/stop /u,
			]);
			ordered("0", [
				/MODE=link/u,
				/MODE=return/u,
				/kill --signal KILL/u,
				/MODE=return/u,
				/pg_dumpall/u,
				/INSERT INTO major_upgrade_probe/u,
			]);
			ordered("1", [
				/MODE=link/u,
				/MAJOR=19 .*new-postgres/u,
				/e2e,migrate .*new-app/u,
				/e2e .*new-app/u,
				/INSERT INTO major_upgrade_probe/u,
			]);
			ordered("3", [
				/MODE=link/u,
				/MAJOR=19 .*new-postgres/u,
				/MODE=return/u,
				/MAJOR=18 .*old-postgres/u,
				/pg_restore .*--create/u,
				/e2e,migrate .*old-app/u,
				/e2e .*old-app/u,
				/DROP DATABASE/u,
			]);
			ordered("4", [
				/MODE=copy/u,
				/MAJOR=19 .*new-postgres/u,
				/INSERT INTO major_upgrade_probe/u,
				/MODE=return/u,
				/pg_dumpall/u,
				/INSERT INTO major_upgrade_probe/u,
			]);
			for (const { args } of calls) {
				if (args.some((arg) => arg.startsWith("SPRING_PROFILES_ACTIVE="))) {
					assert.ok(args.includes("JDK_JAVA_OPTIONS=-XX:TieredStopAtLevel=1"));
				}
			}
			// The stub upgrades nothing, so parts fail. Each later part still runs, and a failed part prints its whole log.
			assert.equal(result.status, 1);
			const started = [...result.stdout.matchAll(/^Started: /gmu)];
			const firstEnd = result.stdout.search(/^== .+ \(\d+ s\)$/mu);
			assert.ok(
				(started[3]?.index ?? Infinity) < firstEnd,
				"Four parts start before one has ended",
			);
			const [, ...sections] = result.stdout.split(/^== /mu);
			for (const [number, { groups }] of named.entries()) {
				const name = groups?.name ?? "";
				assert.ok(result.stdout.includes(`Started: ${name}\n`), name);
				const section = sections.find((text) => text.startsWith(`${name} (`)) ?? "";
				const id = String(number);
				if (id === KILLED) {
					assert.equal(groups?.verdict, "FAILED");
					assert.match(section, /^end of the log of run\nThe part ended with SIGKILL\.$/mu);
				} else if (groups?.verdict === "FAILED") {
					assert.match(section, /^Error: .+/mu, name);
					assert.match(section, new RegExp(`^end of the log of ${id}$`, "mu"), name);
				}
			}
			assert.ok(named.filter(({ groups }) => groups?.verdict === "FAILED").length > 1);

			// The killed part removed nothing itself, so the run removes what the part could have left.
			const removed = calls
				.filter(({ part, args }) => part === "run" && args.includes("--force"))
				.map(({ args }) => args.at(-1));
			const container = removed.indexOf(`container-of-${runId}-${KILLED}-`);
			assert.ok(container !== -1);
			assert.ok(
				removed.indexOf(`${runId}-${KILLED}-data`) > container,
				"A container in use keeps its volume",
			);
			assert.ok(
				calls.some(
					({ part, args }) => part === "run" && args.join(" ") === `network rm ${runId}-${KILLED}`,
				),
			);
		} finally {
			rmSync(directory, { recursive: true, force: true });
		}
	},
);
