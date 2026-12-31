/**
 * The upgrade of a bundled PostgreSQL 18 cluster to 19, and each way back, with the images and scripts of
 * docs/admin/upgrade.mdx § Upgrade the bundled PostgreSQL to 19 (ADR 0189). It runs neither Helm nor pgBackRest. The old release installs and seeds the cluster. In one
 * stopped window, the final archive is taken on 18, the candidate's image upgrades the cluster as the chart's init
 * container does, and the candidate migrates and runs on 19. Each way back ends on 18 with the data of the final
 * archive:
 *
 * - A link upgrade that failed, or that stopped before its commit: PostgreSQL 18 is unchanged, and the return mode
 *   renames pg_control.old back.
 * - After the commit of a link: the operator moves both clusters aside, the old release's image initializes a new 18
 *   cluster, and the final archive restores into it.
 * - After a copy: the return mode goes back to the unchanged 18 cluster.
 *
 * The first and the last keep the cluster that the old release already ran on. There a dump of the whole cluster, its
 * configuration files and its passwords must equal those from the window, and the release does not start again. The
 * second builds a new cluster, so there it does.
 *
 * The candidate's image can have another glibc than the old one. It then rebuilds the indexes of each cluster that
 * it starts, and the old image must never run on them. Each way back thus runs on a cluster that no server of the
 * candidate started, and each start checks that the indexes belong to the glibc that runs.
 *
 * Each part runs in a process of its own, on its own copy of the seeded cluster and in its own network. So the parts run
 * side by side, and a part that fails does not hide the result of another.
 *
 * It also stops the upgrade on each side of the rename that commits it, and measures the space that a link and a copy
 * take on the volume beside the cluster, with one database and with eight.
 */
import { spawnSync } from "node:child_process";
import { createHash, randomUUID } from "node:crypto";
import { chmodSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import process from "node:process";
import { setTimeout as sleep } from "node:timers/promises";
import { fileURLToPath } from "node:url";

import { applyDatabaseRoles, databaseRolePasswords } from "./lib/database-roles.ts";
import { flattenOr } from "./lib/flatten-or.ts";
import { asRecord, asString, isRecord } from "./lib/json.ts";
import { waitForFinalServer } from "./lib/postgres-container.ts";
import { bounded, CAPTURE_LIMIT_BYTES, output as outputOf } from "./lib/process.ts";
import { retryRegistryRead } from "./lib/registry.ts";

// Only the run itself passes the last two, to the process of a part.
const [
	oldApplication = "",
	oldPostgres = "",
	candidateApplication = "",
	candidatePostgres = "",
	partNumber,
	stateDirectory = "",
] = process.argv.slice(2);
if ([oldApplication, oldPostgres, candidateApplication, candidatePostgres].includes("")) {
	throw new Error(
		"Usage: node scripts/postgres-major-upgrade-test.ts <old-app-image> <old-postgres-image> <candidate-app-image> <candidate-postgres-image>",
	);
}

const SYSTEM_KEY = "majorUpgradeEncryptionKey0123456";
const CREDENTIAL_KEY = "majorUpgradeCredentialKey0123456";
const DATA = "/var/lib/postgresql";
/**
 * The client tools of the cluster's own major. A dump that a newer pg_dump writes can hold settings that an older
 * server refuses on restore.
 */
const TOOLS_18 = "/usr/lib/postgresql/18/bin";
/** The database that Restore the final logical archive retains under another name. */
const RETAINED = "heph_failed_20261218t000000";
const SCHEMA_FINGERPRINT = readFileSync(
	new URL("../server/application/src/main/resources/db/schema-fingerprint.sql", import.meta.url),
	"utf8",
);

/** What the run hands to its parts about the stopped 18 cluster that the old release seeded. */
interface Seeded {
	readonly runId: string;
	readonly credentials: ReturnType<typeof databaseRolePasswords>;
	readonly contents: string;
	/** The checksum of the final archive. The files ARCHIVE and WHOLE_CLUSTER are beside this one. */
	readonly archiveSha256: string;
}

const STATE = "seeded.json";
const ARCHIVE = "window.dump";
const WHOLE_CLUSTER = "cluster.sql";

function readSeeded(directory: string): Seeded {
	const state = asRecord(
		JSON.parse(readFileSync(path.join(directory, STATE), "utf8")),
		"the seeded cluster",
	);
	const passwords = asRecord(state.credentials, "credentials");
	return {
		runId: asString(state.runId, "runId"),
		credentials: {
			DATABASE_OWNER_PASSWORD: asString(passwords.DATABASE_OWNER_PASSWORD, "owner password"),
			DATABASE_APP_PASSWORD: asString(passwords.DATABASE_APP_PASSWORD, "app password"),
		},
		contents: asString(state.contents, "contents"),
		archiveSha256: asString(state.archiveSha256, "archiveSha256"),
	};
}

/** Only a part has it: the run itself seeds the cluster. */
const seeded = partNumber === undefined ? undefined : readSeeded(stateDirectory);
const credentials = seeded?.credentials ?? databaseRolePasswords();

/** The prefix of every container, network and volume of a part. The run knows it, so it can clean up after a killed part. */
const partId = (id: string, number: number | string) => `${id}-${number}`;
/** The volume of a cluster. Each part runs on a copy of the run's. */
const volumeOf = (id: string) => `${id}-data`;
const postgresOf = (id: string) => `${id}-postgres`;

const runId =
	seeded === undefined
		? `major-upgrade-${randomUUID().slice(0, 8)}`
		: partId(seeded.runId, String(partNumber));
const network = runId;
const postgres = postgresOf(runId);
const volume = volumeOf(runId);

interface Ended {
	status: number | null;
	stdout: string;
	stderr: string;
}

function attempt(args: string[], input?: Buffer | string, timeout = 600_000): Ended {
	const result = spawnSync("docker", args, {
		input,
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
		timeout,
		killSignal: "SIGKILL",
	});
	return { status: result.status, stdout: result.stdout, stderr: result.stderr };
}

function docker(...args: string[]): string {
	const result = attempt(args);
	if (result.status !== 0) {
		// The arguments carry the run's keys; a failure message names the variables, not the values.
		const shown = args.map((arg) =>
			arg.replace(/^(?<name>[A-Z_]*(?:KEY|PASSWORD))=.*/u, "$<name>=<redacted>"),
		);
		throw Object.assign(
			new Error(`docker ${shown.join(" ")} failed:\n${result.stdout}${result.stderr}`),
			{ stderr: result.stderr },
		);
	}
	return result.stdout.trim();
}

/** A dump file's bytes. pg_dump writes binary output, which a string would corrupt. */
function capture(args: string[]): Buffer {
	const result = spawnSync("docker", args, { maxBuffer: CAPTURE_LIMIT_BYTES, timeout: 600_000 });
	if (result.status !== 0 || result.stdout.length === 0) {
		throw new Error(`docker ${args.join(" ")} failed:\n${result.stderr.toString("utf8")}`);
	}
	return result.stdout;
}

function logs(name: string): string {
	const result = attempt(["logs", name]);
	return result.stdout + result.stderr;
}

function step(message: string): void {
	console.log(`\n== ${message}`);
}

function sql(query: string, database = "hephaestus"): string {
	return docker(
		"exec",
		postgres,
		"psql",
		"--username=root",
		`--dbname=${database}`,
		"--set=ON_ERROR_STOP=1",
		"--quiet",
		"--tuples-only",
		"--no-align",
		"--command",
		query,
	);
}

/** Prints how long the image's index check kept the port closed, from the times of its first and its last line. */
function reportIndexCheck(): void {
	const result = attempt(["logs", "--timestamps", postgres]);
	const lines = (result.stdout + result.stderr).split("\n");
	const at = (text: string) =>
		Date.parse(lines.find((line) => line.includes(text))?.split(" ", 1)[0] ?? "");
	const duration = at("collation: reindexed") - at("collation: checking");
	// An image before the check, and a new data directory, print neither line.
	if (!Number.isNaN(duration)) {
		const rebuilt =
			/reindexed (?<count>\d+) databases/u.exec(lines.join("\n"))?.groups?.count ?? "unknown";
		console.log(`The index check took ${duration} ms and rebuilt ${rebuilt} databases.`);
	}
}

/** Starts PostgreSQL on the volume, as the chart's StatefulSet does, and waits for the final server. */
async function startPostgres(
	image: string,
	major?: "18" | "19",
	user: "999:999" | "0:0" = "999:999",
): Promise<void> {
	docker(
		"run",
		"--detach",
		"--name",
		postgres,
		"--network",
		network,
		"--network-alias",
		"postgres",
		// The chart runs the Pod as 999, so each directory on the volume is its own.
		"--user",
		user,
		"--volume",
		`${volume}:${DATA}`,
		// The image sizes its memory settings from this limit.
		"--memory",
		"2g",
		"--env",
		"POSTGRES_DB=hephaestus",
		"--env",
		"POSTGRES_USER=root",
		"--env",
		"POSTGRES_PASSWORD=root",
		...(major === undefined ? [] : ["--env", `HEPHAESTUS_POSTGRES_MAJOR=${major}`]),
		image,
	);
	try {
		await waitForFinalServer(postgres);
		const foreign = sql(
			"SELECT string_agg(format('%s %s, not %s', datname, datcollversion, pg_database_collation_actual_version(oid)), '; ') FROM pg_database WHERE datallowconn AND datcollversion IS DISTINCT FROM pg_database_collation_actual_version(oid)",
			"postgres",
		);
		if (foreign !== "") {
			throw new Error(`PostgreSQL runs on indexes of another glibc: ${foreign}`);
		}
		reportIndexCheck();
	} catch (error) {
		console.log(logs(postgres));
		throw error;
	}
}

/** Stops PostgreSQL cleanly, as Kubernetes stops the Pod, and returns its log. */
function stopPostgres(): string {
	docker("stop", "--time", "60", postgres);
	const log = logs(postgres);
	docker("rm", postgres);
	return log;
}

function runningMajor(): string {
	return String(Math.trunc(Number(sql("SHOW server_version_num")) / 10_000));
}

function assertMajor(expected: string, why: string): void {
	const major = runningMajor();
	if (major !== expected) {
		throw new Error(`PostgreSQL ${major} runs, but ${why} needs ${expected}`);
	}
}

/** Starts the candidate's image on the volume and expects it to refuse to start, for the reason it logs. */
function assertRefuses(major: "18" | "19" | undefined, reason: RegExp): void {
	const name = `${runId}-refused`;
	const result = attempt(
		[
			"run",
			"--name",
			name,
			"--user",
			"999:999",
			"--volume",
			`${volume}:${DATA}`,
			"--memory",
			"2g",
			"--env",
			"POSTGRES_USER=root",
			"--env",
			"POSTGRES_PASSWORD=root",
			...(major === undefined ? [] : ["--env", `HEPHAESTUS_POSTGRES_MAJOR=${major}`]),
			candidatePostgres,
		],
		undefined,
		120_000,
	);
	spawnSync("docker", ["rm", "--force", name], { stdio: "ignore", ...bounded(60_000) });
	const output = result.stdout + result.stderr;
	if (result.status === 0 || !reason.test(output)) {
		throw new Error(`The image did not refuse with ${String(reason)}:\n${output}`);
	}
}

/** Runs a shell on the volume as the postgres user of the candidate's image. */
function onVolume(script: string): string {
	return docker(
		"run",
		"--rm",
		"--name",
		`${runId}-shell`,
		"--user",
		"999:999",
		"--volume",
		`${volume}:${DATA}`,
		"--entrypoint",
		"sh",
		candidatePostgres,
		"-c",
		script,
	);
}

type UpgradeMode = "copy" | "link" | "return";

/** The upgrade, as the chart's init container runs it: the postgres user and a read-only root file system. */
function upgradeArguments(mode: UpgradeMode, flags: string[]): string[] {
	return [
		"run",
		...flags,
		"--name",
		`${runId}-upgrade`,
		"--user",
		"999:999",
		"--read-only",
		"--tmpfs",
		"/tmp",
		"--tmpfs",
		"/var/run/postgresql",
		"--cap-drop",
		"ALL",
		"--security-opt",
		"no-new-privileges",
		"--volume",
		`${volume}:${DATA}`,
		"--env",
		"POSTGRES_USER=root",
		"--env",
		`HEPHAESTUS_POSTGRES_MAJOR=${mode === "return" ? 18 : 19}`,
		"--env",
		`HEPHAESTUS_POSTGRES_UPGRADE_MODE=${mode}`,
	];
}

function upgrade(mode: UpgradeMode): string {
	const output = docker(
		...upgradeArguments(mode, ["--rm"]),
		"--entrypoint",
		"upgrade-cluster.sh",
		candidatePostgres,
	);
	console.log(output);
	return output;
}

/** Runs the upgrade, expects it to fail, and returns its log. */
function failedUpgrade(mode: UpgradeMode): string {
	const result = attempt([
		...upgradeArguments(mode, ["--rm"]),
		"--entrypoint",
		"upgrade-cluster.sh",
		candidatePostgres,
	]);
	const output = result.stdout + result.stderr;
	if (result.status === 0) {
		throw new Error(`The upgrade did not fail:\n${output}`);
	}
	return output;
}

/**
 * The command that upgrade-cluster.sh holds at: its first sync of the whole file system, after pg_upgrade and before the
 * rename that commits the new cluster, or that rename, before the volume records the new major.
 */
const HOLDS = {
	"before the commit": [
		"sync",
		'#!/bin/sh\n[ $# = 0 ] || exec /usr/bin/sync "$@"\necho HELD; exec sleep 600',
	],
	"after the commit": [
		"mv",
		`#!/bin/sh\n/usr/bin/mv "$@" || exit\ncase "$2" in */19/docker) echo HELD; exec sleep 600 ;; esac`,
	],
} as const;

/** Kills the upgrade when it holds, as a node that loses power does, so that no trap of the script runs. */
async function killHeld(point: string): Promise<string> {
	const name = `${runId}-upgrade`;
	const deadline = Date.now() + 300_000;
	while (!/^HELD$/mu.test(logs(name))) {
		if (docker("inspect", "--format", "{{.State.Status}}", name) !== "running") {
			throw new Error(`The upgrade ended before the kill ${point}:\n${logs(name)}`);
		}
		if (Date.now() > deadline) {
			throw new Error(`The upgrade did not reach the kill ${point}:\n${logs(name)}`);
		}
		await sleep(500);
	}
	docker("kill", "--signal", "KILL", name);
	const output = logs(name);
	docker("rm", "--force", name);
	console.log(`${output}Killed ${point}.`);
	return output;
}

/**
 * A program that the upgrade calls by its path, and the shim that takes that path. The shim can call the real program
 * as /real/<name>. It holds at one point and passes everything else on.
 */
const PROGRAM_HOLDS = {
	// pg_upgrade runs the old server to dump its schema. It first checks the version of the program.
	"inside pg_upgrade": [
		"/usr/lib/postgresql/19/bin/pg_dumpall",
		'case "$*" in --version | -V) exec /real/pg_dumpall --version ;; esac\necho HELD; exec sleep 600',
	],
	// The prompt comes after the replay of the WAL. The open input then keeps the server from its clean stop.
	"during the recovery of PostgreSQL 18": [
		"/usr/lib/postgresql/18/bin/postgres",
		'[ "$1" = --single ] || exec /real/postgres "$@"\nsleep 600 | /real/postgres "$@" | { head -c 1 >/dev/null; echo HELD; exec sleep 600; }',
	],
} as const;

/** Kills the upgrade while it runs a program of PostgreSQL. */
async function killedInProgram(
	mode: UpgradeMode,
	point: keyof typeof PROGRAM_HOLDS,
): Promise<string> {
	const [program, shim] = PROGRAM_HOLDS[point];
	const name = path.basename(program);
	const directory = mkdtempSync(path.join(tmpdir(), "heph-hold-"));
	const source = `${runId}-refused`;
	const real = path.join(directory, "real");
	const shimPath = path.join(directory, name);
	try {
		mkdirSync(real);
		docker("create", "--name", source, candidatePostgres);
		docker("cp", `${source}:${program}`, path.join(real, name));
		docker("rm", "--force", source);
		// pg_upgrade sends the output of its programs to its own log files, and leaves its progress line open meanwhile.
		// The shell of the upgrade points its own standard output at /dev/null while it recovers the cluster.
		const held = String.raw`printf '\nHELD\n' >/proc/1/fd/2`;
		writeFileSync(shimPath, `#!/bin/sh\n${shim.replace("echo HELD", held)}\n`);
		// The postgres user of the container is not the runner's.
		for (const entry of [directory, real, shimPath, path.join(real, name)]) {
			chmodSync(entry, 0o755);
		}
		docker(
			...upgradeArguments(mode, [
				"--detach",
				"--volume",
				`${shimPath}:${program}:ro`,
				"--volume",
				`${real}:/real:ro`,
			]),
			"--entrypoint",
			"upgrade-cluster.sh",
			candidatePostgres,
		);
		return await killHeld(point);
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
}

/** Kills the upgrade on one side of its commit. */
async function killedUpgrade(mode: UpgradeMode, point: keyof typeof HOLDS): Promise<string> {
	const [command, shim] = HOLDS[point];
	docker(
		// Docker mounts a tmpfs noexec by default.
		...upgradeArguments(mode, ["--detach", "--tmpfs", "/shim:exec,mode=1777"]),
		"--env",
		`SHIM=${shim}`,
		"--entrypoint",
		"sh",
		candidatePostgres,
		"-c",
		`printf '%s\\n' "$SHIM" >/shim/${command} && chmod +x /shim/${command} && PATH=/shim:$PATH exec upgrade-cluster.sh`,
	);
	return killHeld(point);
}

function databaseEnvironment(role: "owner" | "app"): string[] {
	const password =
		role === "owner" ? credentials.DATABASE_OWNER_PASSWORD : credentials.DATABASE_APP_PASSWORD;
	return [
		"--env",
		"SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/hephaestus",
		"--env",
		`SPRING_DATASOURCE_USERNAME=hephaestus_${role}`,
		"--env",
		`SPRING_DATASOURCE_PASSWORD=${password}`,
		"--env",
		`HEPHAESTUS_SECURITY_ENCRYPTION_KEY=${SYSTEM_KEY}`,
		"--env",
		`HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY=${CREDENTIAL_KEY}`,
	];
}

/** The release's migrate run mode, after the roles that the chart's database-roles container applies. */
function migrate(image: string): void {
	applyDatabaseRoles(postgres, "hephaestus", credentials);
	docker(
		"run",
		"--rm",
		"--name",
		`${runId}-migration`,
		"--network",
		network,
		"--env",
		"SPRING_PROFILES_ACTIVE=e2e,migrate",
		"--env",
		"SPRING_LIQUIBASE_CONTEXTS=prod",
		"--env",
		`SPRING_LIQUIBASE_PASSWORD=${credentials.DATABASE_OWNER_PASSWORD}`,
		...databaseEnvironment("owner"),
		image,
	);
}

/** Migrates with the release, starts it as the application role, and waits until it is ready. */
async function assertReleaseRuns(image: string, label: string): Promise<void> {
	migrate(image);
	const name = `${runId}-application`;
	try {
		docker(
			"run",
			"--detach",
			"--name",
			name,
			"--network",
			network,
			"--publish",
			"127.0.0.1::8080",
			"--env",
			"SPRING_PROFILES_ACTIVE=e2e",
			"--env",
			"SPRING_LIQUIBASE_ENABLED=false",
			// Only a release with sandboxes reads the name. It refuses to start without one, also when its agent is off.
			"--env",
			"AGENT_ENABLED=false",
			"--env",
			`HEPHAESTUS_SANDBOX_KUBERNETES_NAMESPACE=${runId}`,
			...databaseEnvironment("app"),
			image,
		);
		const mapping = docker("port", name, "8080/tcp");
		const port = Number(mapping.slice(mapping.lastIndexOf(":") + 1));
		const deadline = Date.now() + 180_000;
		for (;;) {
			if (docker("inspect", "--format", "{{.State.Status}}", name) !== "running") {
				throw new Error(`${label} stopped during startup`);
			}
			const ready = await fetch(`http://127.0.0.1:${port}/readyz`, {
				signal: AbortSignal.timeout(2000),
			})
				.then((response) => response.ok)
				.catch(() => false);
			if (ready) {
				break;
			}
			if (Date.now() > deadline) {
				throw new Error(`${label} did not become ready within 180 seconds`);
			}
			await sleep(2000);
		}
		console.log(`${label} is ready on PostgreSQL ${runningMajor()}.`);
	} catch (error) {
		console.log(logs(name));
		throw error;
	} finally {
		spawnSync("docker", ["rm", "--force", name], { stdio: "ignore", ...bounded(60_000) });
	}
}

/** The rows that the drill wrote, the change-set history, and every object of the application schema. */
function contents(): string {
	return [
		sql("SELECT string_agg(id || ':' || written_on, ',' ORDER BY id) FROM major_upgrade_probe"),
		sql(
			"SELECT count(*) || ':' || md5(string_agg(id || ':' || author || ':' || filename, '|' ORDER BY orderexecuted)) FROM databasechangelog",
		),
		...sql(SCHEMA_FINGERPRINT).split("\n").map(flattenOr),
	].join("\n");
}

/**
 * A dump of every role, grant, object and row of the whole 18 cluster, which also reads each table in full. A dump
 * leaves out the configuration files of the server, which decide who can connect, so their checksums follow.
 */
function wholeCluster(): string {
	const dump = capture([
		"exec",
		postgres,
		`${TOOLS_18}/pg_dumpall`,
		"--username=root",
		// A difference is printed. The checksum below covers the passwords.
		"--no-role-passwords",
		// Without a fixed key, each dump has a random one.
		"--restrict-key=drill",
	]).toString("utf8");
	const configuration = sql(
		"SELECT file || ' ' || md5(pg_read_file(file)) FROM pg_ls_dir('.') file WHERE file LIKE '%.conf' ORDER BY file",
	);
	const passwords = sql(
		"SELECT 'passwords ' || md5(string_agg(rolname || ':' || coalesce(rolpassword, ''), ',' ORDER BY rolname)) FROM pg_authid",
	);
	return [dump, configuration, passwords].join("\n");
}

function assertContents(expected: string, why: string): void {
	assertSame(expected, contents(), why);
}

/** The way back kept the cluster of the window unchanged, and it takes writes. */
function assertReturned({ cluster }: WindowDump, why: string): void {
	assertSame(cluster, wholeCluster(), why);
	write(5);
}

function assertSame(expected: string, actual: string, why: string): void {
	if (actual !== expected) {
		const before = new Set(expected.split("\n"));
		const after = new Set(actual.split("\n"));
		const lost = [...before].filter((line) => !after.has(line));
		const gained = [...after].filter((line) => !before.has(line));
		throw new Error(
			`${why}: the cluster changed.\nLost:\n${lost.join("\n")}\nGained:\n${gained.join("\n")}`,
		);
	}
}

function remove(...args: string[]): void {
	spawnSync("docker", args, { stdio: "ignore", ...bounded(60_000) });
}

/** Removes every container, volume and network of a process of the drill. A container in use would keep the volume. */
function removeEverything(id: string): void {
	const containers = attempt(
		["ps", "--all", "--quiet", `--filter=name=^${id}-`],
		undefined,
		60_000,
	);
	for (const container of containers.stdout.split("\n").filter(Boolean)) {
		remove("rm", "--force", "--volumes", container);
	}
	remove("volume", "rm", "--force", volumeOf(id));
	remove("network", "rm", id);
}

interface Part {
	readonly name: string;
	readonly run: (before: string, window: WindowDump) => Promise<void>;
}

const parts: Part[] = [];

function part(name: string, run: Part["run"]): void {
	parts.push({ name, run });
}

/** Runs one part on its own copy of the seeded cluster. */
async function runPart({ run }: Part, from: Seeded): Promise<void> {
	try {
		docker("network", "create", network);
		docker("volume", "create", volume);
		docker(
			"run",
			"--rm",
			"--name",
			`${runId}-shell`,
			"--user",
			"0:0",
			"--volume",
			`${volumeOf(from.runId)}:/from:ro`,
			"--volume",
			`${volume}:/to`,
			"--entrypoint",
			"sh",
			candidatePostgres,
			"-c",
			"cp -a /from/. /to/ && chown --reference=/from /to && chmod --reference=/from /to",
		);
		await run(from.contents, {
			dump: readFileSync(path.join(stateDirectory, ARCHIVE)),
			sha256: from.archiveSha256,
			cluster: readFileSync(path.join(stateDirectory, WHOLE_CLUSTER), "utf8"),
		});
	} catch (error) {
		report(error);
	} finally {
		removeEverything(runId);
	}
}

/**
 * Prints why a process of the drill fails, and lets it end by itself. An uncaught error ends the process at once, and
 * drops the output that its pipe has not taken yet.
 */
function report(error: unknown): void {
	console.log(logs(postgres));
	console.error(error);
	process.exitCode = 1;
}

/** The parts that run at the same time. Each one runs at most one PostgreSQL server and one application at a time. */
const LANES = 3;
/** The end of a part that hangs. The job's own limit would end the job without the name and the log of the part. */
const PART_LIMIT_MS = 600_000;

/** Runs every part in a process of its own, and returns the names of those that passed. */
async function runParts(directory: string): Promise<string[]> {
	const passed: string[] = [];
	const waiting = parts.entries();
	await Promise.all(
		Array.from({ length: LANES }, async () => {
			// The lanes share one iterator, so each takes the next part that no other lane has.
			for (const [number, { name }] of waiting) {
				const startedAt = Date.now();
				console.log(`Started: ${name}`);
				let log: string;
				try {
					log = await outputOf(
						process.execPath,
						[
							import.meta.filename,
							oldApplication,
							oldPostgres,
							candidateApplication,
							candidatePostgres,
							String(number),
							directory,
						],
						{ signal: AbortSignal.timeout(PART_LIMIT_MS) },
					);
					passed.push(name);
				} catch (error) {
					const ended = isRecord(error) ? error : {};
					const late = ended.code === "ABORT_ERR";
					const killed = late || typeof ended.signal === "string";
					const reason = late
						? `at its limit of ${String(PART_LIMIT_MS / 1000)} s`
						: `with ${killed ? String(ended.signal) : `code ${String(ended.code ?? error)}`}`;
					log = [
						ended.stdout,
						ended.stderr,
						// A killed part did not print the log of its server.
						killed ? logs(postgresOf(partId(runId, number))) : "",
						`\nThe part ended ${reason}.`,
					].join("");
				}
				// A killed part did not clean up.
				removeEverything(partId(runId, number));
				// One part's log stays in one piece.
				step(`${name} (${((Date.now() - startedAt) / 1000).toFixed(0)} s)`);
				console.log(log);
			}
		}),
	);
	return passed;
}

function write(id: number): void {
	sql(`INSERT INTO major_upgrade_probe VALUES (${id}, current_setting('server_version_num'))`);
}

const sha256 = (bytes: Buffer) => createHash("sha256").update(bytes).digest("hex");

/**
 * The final archive of the upgrade window, after every writer stopped: the Hephaestus database in pg_dump's custom
 * format, read in full and with its checksum (docs/admin/upgrade.mdx § Take and verify the final archive).
 */
interface WindowDump {
	readonly dump: Buffer;
	readonly sha256: string;
	/** What {@link wholeCluster} gave in the same window. */
	readonly cluster: string;
}

function dumpWindow(): WindowDump {
	const dump = capture([
		"exec",
		postgres,
		`${TOOLS_18}/pg_dump`,
		"--username=root",
		"--format=custom",
		"--compress=zstd",
		"--dbname=hephaestus",
	]);
	const listing = attempt(["exec", "-i", postgres, `${TOOLS_18}/pg_restore`, "--list"], dump);
	const read = attempt(
		["exec", "-i", postgres, `${TOOLS_18}/pg_restore`, "--file=/dev/null"],
		dump,
	);
	if (listing.status !== 0 || read.status !== 0 || !listing.stdout.includes("TABLE DATA")) {
		throw new Error(`The window dump is unreadable:\n${listing.stderr}${read.stderr}`);
	}
	console.log(`The window dump holds ${dump.length} bytes.`);
	return { dump, sha256: sha256(dump), cluster: wholeCluster() };
}

/**
 * Restores the final archive into a new cluster, after the chart's role setup, as Restore the final logical archive
 * does: the database with its properties and grants, then its contents.
 */
function restoreWindow({ dump, sha256: expected }: WindowDump): void {
	if (sha256(dump) !== expected) {
		throw new Error("The window dump does not match its checksum");
	}
	applyDatabaseRoles(postgres, "hephaestus", credentials);
	// The new cluster's entrypoint created the database empty. The procedure retains it and closes it.
	sql("ALTER DATABASE hephaestus ALLOW_CONNECTIONS false", "postgres");
	sql(`ALTER DATABASE hephaestus RENAME TO ${RETAINED}`, "postgres");
	const restored = attempt(
		[
			"exec",
			"-i",
			postgres,
			`${TOOLS_18}/pg_restore`,
			"--username=root",
			"--dbname=postgres",
			"--create",
			"--exit-on-error",
		],
		dump,
	);
	if (restored.status !== 0) {
		throw new Error(`The window dump did not restore:\n${restored.stderr}`);
	}
}

/**
 * The operator's go or no-go on the running 18 cluster. A kubectl that hands `exec` to Docker runs the script's own
 * queries. The runner's disk decides between go and no-go, so only an unreadable size fails, and an archive estimate
 * below the real archive, which would pass a window that does not fit.
 */
function checkSpace(dumpBytes: number): string {
	let output: string;
	const directory = mkdtempSync(path.join(tmpdir(), "heph-space-"));
	try {
		writeFileSync(
			path.join(directory, "kubectl"),
			`#!/bin/sh\nwhile [ "$1" != get ] && [ "$1" != exec ]; do shift; done\nif [ "$1" = get ]; then echo pod/${postgres}; exit; fi\nwhile [ "$1" != -- ]; do shift; done\nshift\nexec docker exec ${postgres} "$@"\n`,
			{ mode: 0o755 },
		);
		const result = spawnSync(
			"sh",
			[
				fileURLToPath(
					new URL("../deploy/platform/hephaestus-postgres-upgrade-space.sh", import.meta.url),
				),
				"--pending-mib",
				"0",
			],
			{
				encoding: "utf8",
				...bounded(60_000),
				env: { ...process.env, PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}` },
			},
		);
		output = result.stdout + result.stderr;
		console.log(output);
		if (result.status !== 0 && result.status !== 1) {
			throw new Error("The space check could not read the sizes of the PostgreSQL 18 cluster");
		}
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
	const estimate = Number(
		sql(
			"SELECT pg_database_size(current_database()) - sum(pg_relation_size(indexrelid)) FROM pg_index",
		),
	);
	console.log(
		`The archive is ${((100 * dumpBytes) / estimate).toFixed(1)} % of the database without its indexes.`,
	);
	if (estimate < dumpBytes) {
		throw new Error(`The archive holds ${dumpBytes} bytes, above the estimate of ${estimate}`);
	}
	return output;
}

/** Bytes on the volume, each hard link counted once, as the file system holds them. */
function volumeKib(): number {
	return Number(onVolume(`du -sk ${DATA} | cut -f1`));
}

/**
 * The upgrade, with the volume's peak usage sampled while it runs. It fails above the space that the upgrade reserved.
 * Returns the KiB that the upgrade took at its peak.
 */
async function measuredUpgrade(mode: "copy" | "link"): Promise<number> {
	const baseline = volumeKib();
	const sampler = `${runId}-sampler`;
	docker(
		"run",
		"--detach",
		"--name",
		sampler,
		"--user",
		"999:999",
		"--volume",
		`${volume}:${DATA}:ro`,
		"--entrypoint",
		"sh",
		candidatePostgres,
		"-c",
		`while :; do du -sk ${DATA} 2>/dev/null | cut -f1; sleep 0.2; done`,
	);
	let samples: number[];
	let output: string;
	try {
		await sleep(500);
		output = upgrade(mode);
		await sleep(500);
	} finally {
		samples = logs(sampler)
			.split("\n")
			.map(Number)
			.filter((value) => Number.isInteger(value) && value > 0);
		spawnSync("docker", ["rm", "--force", sampler], { stdio: "ignore", ...bounded(60_000) });
	}
	const after = volumeKib();
	const peak = Math.max(after, ...samples);
	// One du counts each hard link once: the 18 cluster, then what the 19 cluster adds. Its WAL is its own.
	const sizes = onVolume(
		`du -sk ${DATA}/18/docker ${DATA}/19/docker; du -sk ${DATA}/19/docker/pg_wal; du -sk --exclude=pg_wal ${DATA}/18/docker`,
	);
	console.log(
		[
			`Space of the ${mode} upgrade on the volume, each hard link counted once:`,
			`  before ${baseline} KiB, peak ${peak} KiB (+${peak - baseline} KiB), after ${after} KiB (+${after - baseline} KiB), from ${samples.length} samples`,
			"  18, what 19 adds, 19's WAL, and 18 without its WAL:",
			...sizes.split("\n").map((line) => `  ${line}`),
		].join("\n"),
	);
	const reserved = Number(/and (?<mib>\d+) MiB were reserved/u.exec(output)?.groups?.mib) * 1024;
	if (!(peak - baseline <= reserved)) {
		throw new Error(
			`The ${mode} upgrade took ${peak - baseline} KiB, and upgrade-cluster.sh reserved ${reserved} KiB`,
		);
	}
	return peak - baseline;
}

part(
	"Way back A: a link upgrade that failed, and one that was killed before its commit",
	async (before, window) => {
		// pg_upgrade refuses a user column of a reg* type, because the object identifiers behind it change.
		await startPostgres(oldPostgres, "18");
		sql("CREATE TABLE major_upgrade_refused(reference regproc)");
		stopPostgres();
		if (!/the upgrade failed, and PostgreSQL 18 is unchanged/u.test(failedUpgrade("link"))) {
			throw new Error("The failed upgrade did not say that PostgreSQL 18 is unchanged");
		}
		upgrade("return");
		await startPostgres(oldPostgres, "18");
		sql("DROP TABLE major_upgrade_refused");
		assertContents(before, "The failed link upgrade");
		stopPostgres();
		await killedUpgrade("link", "before the commit");
		onVolume(`test -e ${DATA}/18/docker/global/pg_control.old && test ! -e ${DATA}/19/docker`);
		// The old image cannot undo the unfinished upgrade: its PostgreSQL 18 does not start without pg_control.
		if (!/the unfinished link upgrade is undone/u.test(upgrade("return"))) {
			throw new Error("The return did not say that it undid the unfinished link upgrade");
		}
		await startPostgres(oldPostgres, "18");
		assertReturned(window, "The 18 cluster after way back A");
		stopPostgres();
	},
);

part("The link upgrade, then the candidate migrates on PostgreSQL 19", async (before) => {
	await measuredUpgrade("link");
	const linked = volumeKib();
	await startPostgres(candidatePostgres, "19");
	assertMajor("19", "the link upgrade");
	console.log(
		`The first start of PostgreSQL 19, with any index rebuild, took ${volumeKib() - linked} KiB, and its indexes hold ${sql("SELECT sum(pg_relation_size(indexrelid))::bigint / 1024 FROM pg_index")} KiB.`,
	);
	assertContents(before, "The link upgrade");
	console.log(
		`Extensions on PostgreSQL 19: ${sql("SELECT string_agg(extname || ' ' || extversion, ', ' ORDER BY extname) FROM pg_extension")}`,
	);
	await assertReleaseRuns(candidateApplication, "The candidate on PostgreSQL 19");
	sql("CALL partman.run_maintenance_proc()");
	write(2);
	stopPostgres();
	// Without a value, the image keeps running the upgraded cluster.
	await startPostgres(candidatePostgres);
	assertMajor("19", "the volume's record after the upgrade");
	stopPostgres();
});

part("A link upgrade of eight databases stays within its reserve", async (before, window) => {
	// One reserve for the whole cluster, as for one database, is too small for this many.
	const copies = Array.from({ length: 7 }, (_, index) => `major_upgrade_copy_${index + 1}`);
	const probe =
		"SELECT string_agg(id || ':' || written_on, ',' ORDER BY id) FROM major_upgrade_probe";
	await startPostgres(oldPostgres, "18");
	for (const copy of copies) {
		sql(`CREATE DATABASE ${copy} TEMPLATE hephaestus`, "postgres");
	}
	if (!/-2\.00 GiB {2}link upgrade \(databases: 8\)/u.test(checkSpace(window.dump.length))) {
		throw new Error("The space check did not reserve the space of eight databases");
	}
	stopPostgres();
	const taken = await measuredUpgrade("link");
	if (taken <= 256 * 1024) {
		throw new Error(
			`Eight databases took ${taken} KiB, so this part does not show that they need more than one reserve`,
		);
	}
	await startPostgres(candidatePostgres, "19");
	assertContents(before, "The link upgrade of eight databases");
	const expected = sql(probe);
	for (const copy of copies) {
		if (sql(probe, copy) !== expected) {
			throw new Error(`The link upgrade of eight databases changed ${copy}`);
		}
	}
	stopPostgres();
});

part(
	"Way back B: after PostgreSQL 19 started, a new 18 cluster and the final archive",
	async (before, window) => {
		upgrade("link");
		await startPostgres(candidatePostgres, "19");
		write(2);
		stopPostgres();
		if (
			!/became part of the PostgreSQL 19 cluster in a link upgrade/u.test(failedUpgrade("return"))
		) {
			throw new Error("The return after a link did not refuse the 18 cluster");
		}
		// Both clusters and the record of the active major move aside. Only an explicit approval deletes them, at the end.
		const aside = `${DATA}/failed-upgrade`;
		onVolume(`mkdir ${aside} && mv ${DATA}/18 ${DATA}/19 ${DATA}/hephaestus-major ${aside}/`);
		await startPostgres(oldPostgres, "18");
		assertMajor("18", "the new cluster of way back B");
		restoreWindow(window);
		assertContents(before, "The restored final archive");
		await assertReleaseRuns(oldApplication, "The old release after way back B");
		assertContents(before, "The old release after way back B");
		// The database that the restore retained stops the next upgrade until the operator drops it.
		if (!checkSpace(window.dump.length).includes(RETAINED)) {
			throw new Error("The space check did not name the database that pg_upgrade refuses");
		}
		stopPostgres();
		if (!/must allow connections/u.test(failedUpgrade("copy"))) {
			throw new Error("pg_upgrade did not refuse the retained database");
		}
		upgrade("return");
		await startPostgres(oldPostgres, "18");
		sql(`DROP DATABASE ${RETAINED}`, "postgres");
		stopPostgres();
		// The step that needs the approval of the data's owner.
		onVolume(`rm -rf ${aside}`);
	},
);

part("Way back C: after a copy, the unchanged 18 cluster", async (_before, window) => {
	await measuredUpgrade("copy");
	await startPostgres(candidatePostgres, "19");
	assertMajor("19", "the copy upgrade");
	write(3);
	const upgraded = contents();
	stopPostgres();
	// A selected 18 that stays behind in the values does not hide the writes to 19.
	await startPostgres(candidatePostgres, "18");
	assertMajor("19", "a selected 18 without a return");
	assertContents(upgraded, "A selected 18 without a return");
	stopPostgres();
	upgrade("return");
	await startPostgres(oldPostgres, "18");
	assertReturned(window, "The 18 cluster after way back C");
	stopPostgres();
});

part("The candidate's image keeps the 18 cluster, also after a loss of power", async (before) => {
	await startPostgres(candidatePostgres);
	assertMajor("18", "an image change without a selected major");
	stopPostgres();
	await startPostgres(candidatePostgres, "19");
	assertMajor("18", "a selected 19 while the writers run");
	if (!/PostgreSQL 18 keeps running/u.test(stopPostgres())) {
		throw new Error("The image did not say why PostgreSQL 18 keeps running");
	}
	// A copy that was killed before the volume recorded it leaves 18 active.
	await killedUpgrade("copy", "after the commit");
	await startPostgres(candidatePostgres);
	assertMajor("18", "the unrecorded copy");
	assertContents(before, "The unrecorded copy");
	write(4);
	const returned = contents();
	// 18 ends without a checkpoint of its own, as at a loss of power.
	docker("kill", "--signal", "KILL", postgres);
	docker("rm", postgres);
	// The 19 copy is now older than the 18 cluster, so it never starts, even if the record names it.
	onVolume(`echo 19 >${DATA}/hephaestus-major`);
	assertRefuses(undefined, /is a copy of an older state of the PostgreSQL 18 cluster/u);
	onVolume(`echo 18 >${DATA}/hephaestus-major`);
	if (!/did not stop cleanly .* starts once to recover/u.test(upgrade("link"))) {
		throw new Error("The upgrade did not say that it recovered the 18 cluster");
	}
	await startPostgres(candidatePostgres);
	assertMajor("19", "the upgrade after a loss of power");
	assertContents(returned, "The recovered and upgraded cluster");
	stopPostgres();
});

part(
	"A link upgrade that was killed inside pg_upgrade continues at the next try",
	async (before) => {
		await killedInProgram("link", "inside pg_upgrade");
		onVolume(`test -e ${DATA}/18/docker/global/pg_control && test ! -e ${DATA}/19/docker`);
		// Kubernetes runs the init container again.
		if (!/did not stop cleanly .* starts once to recover/u.test(upgrade("link"))) {
			throw new Error("The next try did not recover the 18 cluster that pg_upgrade had started");
		}
		await startPostgres(candidatePostgres);
		assertMajor("19", "the second try of the upgrade");
		assertContents(before, "The upgrade after a kill inside pg_upgrade");
		stopPostgres();
	},
);

part(
	"A copy upgrade that was killed inside pg_upgrade, and again while it recovered 18, continues",
	async (before) => {
		const recovers = /did not stop cleanly .* starts once to recover/u;
		await killedInProgram("copy", "inside pg_upgrade");
		if (
			!recovers.test(await killedInProgram("copy", "during the recovery of PostgreSQL 18")) ||
			!recovers.test(upgrade("copy"))
		) {
			throw new Error("A try after a kill did not recover the 18 cluster");
		}
		await startPostgres(candidatePostgres);
		assertMajor("19", "the third try of the upgrade");
		assertContents(before, "The copy after two kills");
		stopPostgres();
		// The copy left 18 as the recovery did, so the way back still works.
		upgrade("return");
		await startPostgres(oldPostgres, "18");
		assertContents(before, "The 18 cluster after two kills and a copy");
		stopPostgres();
	},
);

part("A link upgrade that was killed after its commit keeps PostgreSQL 19", async (before) => {
	upgrade("copy");
	upgrade("return");
	// It first sets the old copy aside. The 18 cluster is then part of the 19 one, whatever the volume records.
	if (!/moved to .*superseded\/19-/u.test(await killedUpgrade("link", "after the commit"))) {
		throw new Error("The link upgrade did not set the earlier copy aside");
	}
	onVolume(`test "$(cat ${DATA}/hephaestus-major)" = 18`);
	// Kubernetes runs the init container again.
	if (!/nothing to upgrade \(active 19/u.test(upgrade("link"))) {
		throw new Error("The second run of a committed upgrade changed the volume");
	}
	await startPostgres(candidatePostgres);
	assertMajor("19", "the link upgrade that was killed after its commit");
	assertContents(before, "The link upgrade that was killed after its commit");
	stopPostgres();
});

part("A backup that is restored over a linked 18 cluster stops both majors", async () => {
	upgrade("link");
	await startPostgres(candidatePostgres, "19");
	stopPostgres();
	// A backup that is restored into the old directory writes into the files of the 19 cluster.
	onVolume(
		`cp ${DATA}/18/docker/global/pg_control.old ${DATA}/18/docker/global/pg_control && echo 19 >${DATA}/hephaestus-major`,
	);
	assertRefuses(undefined, /a restore wrote a PostgreSQL 18 cluster into the files/u);
	if (
		!/became part of the PostgreSQL 19 cluster in a link upgrade/u.test(failedUpgrade("return"))
	) {
		throw new Error("The return did not refuse an 18 cluster whose pg_control came back");
	}
});

part("Started as root, the image upgrades and runs as the postgres user", async (before) => {
	// The image's own entrypoint and user, as Docker runs it without the chart.
	const output = docker(
		"run",
		"--rm",
		"--name",
		`${runId}-upgrade`,
		"--volume",
		`${volume}:${DATA}`,
		"--env",
		"POSTGRES_USER=root",
		"--env",
		"HEPHAESTUS_POSTGRES_MAJOR=19",
		"--env",
		"HEPHAESTUS_POSTGRES_UPGRADE_MODE=link",
		candidatePostgres,
		"sh",
		"-c",
		'echo "The upgrade starts as uid $(id -u)"; exec upgrade-cluster.sh',
	);
	console.log(output);
	if (!/starts as uid 0$/mu.test(output)) {
		throw new Error("The image did not start as root");
	}
	const ownedByPostgres = `test -z "$(find ${DATA}/19 ${DATA}/hephaestus-major ! -user postgres)"`;
	onVolume(ownedByPostgres);
	await startPostgres(candidatePostgres, undefined, "0:0");
	assertMajor("19", "the upgrade that root started");
	assertContents(before, "The upgrade that root started");
	stopPostgres();
	onVolume(ownedByPostgres);
	console.log("Root started the upgrade and the server, and the postgres user owns every file.");
});

async function seedAndRunParts(): Promise<void> {
	const directory = mkdtempSync(path.join(tmpdir(), "heph-major-upgrade-"));
	try {
		await Promise.all(
			[oldApplication, oldPostgres, candidateApplication, candidatePostgres].map(async (image) => {
				if (
					spawnSync("docker", ["image", "inspect", image], { stdio: "ignore", ...bounded(60_000) })
						.status !== 0
				) {
					await retryRegistryRead(image, async () =>
						outputOf("docker", ["pull", "--quiet", image], {
							signal: AbortSignal.timeout(600_000),
						}),
					);
				}
			}),
		);
		docker("network", "create", network);
		docker("volume", "create", volume);

		step("The old release installs PostgreSQL 18 and writes to it");
		// A release that already carries both majors would give an empty volume 19.
		await startPostgres(oldPostgres, "18");
		assertMajor("18", "the old release");
		await assertReleaseRuns(oldApplication, "The old release");
		sql("CREATE TABLE major_upgrade_probe(id bigint PRIMARY KEY, written_on text NOT NULL)");
		// The procedure commits, so it runs in no other statement's transaction.
		sql("CALL partman.run_maintenance_proc()");
		write(1);
		stopPostgres();

		step("The window: every writer stopped, and the final archive verified");
		await startPostgres(oldPostgres, "18");
		const before = contents();
		const window = dumpWindow();
		if (/pg_upgrade refuses/u.test(checkSpace(window.dump.length))) {
			throw new Error("The space check refused a cluster that pg_upgrade accepts");
		}
		stopPostgres();
		writeFileSync(path.join(directory, ARCHIVE), window.dump);
		writeFileSync(path.join(directory, WHOLE_CLUSTER), window.cluster);
		writeFileSync(
			path.join(directory, STATE),
			JSON.stringify({
				runId,
				credentials,
				contents: before,
				archiveSha256: window.sha256,
			} satisfies Seeded),
			// It holds the passwords of this run's databases.
			{ mode: 0o600 },
		);

		const passed = await runParts(directory);
		step("Results");
		for (const { name } of parts) {
			console.log(`${passed.includes(name) ? "passed" : "FAILED"}: ${name}`);
		}
		if (passed.length < parts.length) {
			throw new Error("A part of the PostgreSQL 19 upgrade failed. Its error is above.");
		}
		console.log("\nThe PostgreSQL 19 upgrade and each way back hold.");
	} catch (error) {
		report(error);
	} finally {
		removeEverything(runId);
		rmSync(directory, { recursive: true, force: true });
	}
}

if (seeded === undefined) {
	await seedAndRunParts();
} else {
	const selected = parts[Number(partNumber)];
	if (selected === undefined) {
		throw new Error(`The upgrade has no part ${String(partNumber)}`);
	}
	await runPart(selected, seeded);
}
