import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { randomBytes, randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
import { parseArgs } from "node:util";

import { bounded, CAPTURE_LIMIT_BYTES, howItEnded } from "./lib/process.ts";

// PostgreSQL 18's postmaster restarts every backend when a child it did not start exits non-zero.
// As PID 1 it inherits such children from exec sessions, for example the pg_isready of a probe
// that timed out. This drill shows that the image's init reaps them, that an unclean stop restarts,
// and that an image whose postmaster ran as PID 1 upgrades to this one after an unclean stop. Then
// the collation drill upgrades a data directory that another glibc wrote.

const { values } = parseArgs({ options: { "target-image": { type: "string" } } });
const targetImage = values["target-image"];
if (targetImage !== undefined && targetImage.trim() === "") {
	throw new Error("--target-image must name an existing local PostgreSQL image");
}
const id = `postgres-init-${randomUUID().slice(0, 8)}`;
const image = targetImage ?? `${id}:18`;
const container = `${id}-db`;
const initVolume = `${id}-init`;
const password = randomBytes(16).toString("hex");
// The chart's user. The entrypoint then initializes the volume directly, without gosu.
const user = "999:999";

// Every Docker call ends by its deadline, so the waits below keep theirs and the cleanup cannot hang. Only
// pg_isready's readiness answer counts a call that ran out as not ready yet, and its wait fails at its own deadline.
const quick = bounded(15_000);

function docker(command: string, ...args: string[]): string {
	const timeout = { build: 900_000, pull: 600_000 };
	const result = spawnSync("docker", [command, ...args], {
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
		...bounded(command === "build" || command === "pull" ? timeout[command] : 120_000),
	});
	if (result.status !== 0) {
		const ended = howItEnded(result);
		throw new Error(`docker ${command} ${ended}:\n${result.stdout}${result.stderr}`);
	}
	return result.stdout.trim();
}

function readiness(...host: string[]): number | null {
	const probe = spawnSync("docker", ["exec", container, "pg_isready", "-q", ...host], {
		stdio: "ignore",
		...quick,
	});
	return probe.status;
}

function ready(): boolean {
	return readiness("-h", "127.0.0.1") === 0;
}

async function waitReady(step: string): Promise<void> {
	const deadline = Date.now() + 90_000;
	while (!ready()) {
		if (Date.now() > deadline) {
			throw new Error(`${step}: PostgreSQL is not ready after 90 s:\n${logsForError()}`);
		}
		await sleep(1000);
	}
}

/**
 * The process's /proc status inside the container, or "" once it no longer exists. Only cat's own
 * "No such file" proves that the process is gone: a Docker call that timed out or failed proves nothing, so it
 * fails the drill.
 */
function procStatus(pid: string): string {
	const result = spawnSync("docker", ["exec", container, "cat", `/proc/${pid}/status`], {
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
		...quick,
	});
	if (result.status === 0) {
		return result.stdout;
	}
	if (
		result.status === 1 &&
		result.stderr.includes(`cat: /proc/${pid}/status: No such file or directory`)
	) {
		return "";
	}
	throw new Error(
		`Reading /proc/${pid}/status ${howItEnded(result)}:\n${result.stdout}${result.stderr}`,
	);
}

async function waitFor(what: string, done: () => boolean, timeout = 15_000): Promise<void> {
	const deadline = Date.now() + timeout;
	while (!done()) {
		if (Date.now() > deadline) {
			throw new Error(`Timed out waiting for ${what}:\n${logsForError()}`);
		}
		await sleep(200);
	}
}

/** The container's log. A call that did not finish fails, because the drill decides on what the log says. */
function logs(): string {
	const result = spawnSync("docker", ["logs", container], {
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
		...quick,
	});
	if (result.status !== 0) {
		throw new Error(`docker logs ${container} ${howItEnded(result)}:\n${result.stderr}`);
	}
	return `${result.stdout}${result.stderr}`;
}

/** The log for an error message: a failed read is reported in its place, so the original error stays visible. */
function logsForError(): string {
	try {
		return logs();
	} catch (error) {
		return error instanceof Error ? error.message : String(error);
	}
}

function start(entrypoint?: string): void {
	docker(
		"run",
		"-d",
		"--name",
		container,
		"--user",
		user,
		"-e",
		`POSTGRES_PASSWORD=${password}`,
		"-v",
		`${initVolume}:/var/lib/postgresql`,
		...(entrypoint === undefined ? [image] : ["--entrypoint", entrypoint, image, "postgres"]),
	);
}

function killAndRemove(): void {
	docker("kill", "--signal", "KILL", container);
	docker("rm", container);
}

// The image rebuilds the indexes of a data directory that another glibc wrote, before PostgreSQL opens its
// port (docker/postgres/reindex-after-glibc-change.sh). This drill writes that data directory with the
// Debian bookworm image (glibc 2.36), and a physical backup of it, and shows that the image: keeps the port
// closed while it works, also reaches a named collation, fails closed and keeps the recorded version when an
// index cannot be built, resumes after a stop, does it once, does it again for a database that the bookworm image
// restored in between, and does the same for the restored backup, which also replays WAL first.

const BOOKWORM =
	"postgres:18-bookworm@sha256:1c59e2c3c818eaa0f0628f695b36e7c9e362d6b219b36a54a32df645cbd7e1af";

// The unique index calls a function that the control row steers: `collide` makes every key equal, so that
// the index cannot be built, and `delay` slows its build by that many seconds for each row.
const SEED = `
CREATE TABLE public.word (value text PRIMARY KEY);
INSERT INTO public.word VALUES ('a'), ('B'), ('a-b'), ('ab');
CREATE TABLE public.control (collide boolean NOT NULL, delay double precision NOT NULL);
INSERT INTO public.control VALUES (false, 0);
CREATE FUNCTION public.indexed(value text) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE control public.control;
BEGIN
	SELECT * INTO control FROM public.control;
	PERFORM pg_sleep(control.delay);
	RETURN CASE WHEN control.collide THEN 'same key' ELSE value END;
END $$;
CREATE UNIQUE INDEX word_indexed ON public.word (public.indexed(value));
`;

// A database whose default collation records no version, with an index under a named one.
const NAMED = `
CREATE TABLE public.word (value text);
CREATE INDEX word_named ON public.word (value COLLATE "en_US.utf8");
`;
const NAMED_FILE = "SELECT pg_relation_filenode('public.word_named')";
const STALE_COLLATIONS = `SELECT count(*) FROM pg_collation WHERE collversion IS DISTINCT FROM pg_collation_actual_version(oid) AND collprovider <> 'd' AND collencoding IN (-1, pg_char_to_encoding(getdatabaseencoding()))`;

const VERSIONS = `SELECT datname || ' ' || (datcollversion IS NOT DISTINCT FROM pg_database_collation_actual_version(oid)) FROM pg_database WHERE datallowconn ORDER BY datname`;

const count = (line: string) => logs().split(line).length - 1;

function sql(database: string, statement: string): string {
	return docker(
		"exec",
		container,
		"psql",
		"-X",
		"-q",
		"-At",
		"-v",
		"ON_ERROR_STOP=1",
		"-U",
		"postgres",
		"-d",
		database,
		"-c",
		statement,
	);
}

function remove(): void {
	spawnSync("docker", ["rm", "-f", container], { stdio: "ignore", ...bounded(60_000) });
}

function run(from: string, volume: string, options: string[] = [], args: string[] = []): void {
	remove();
	docker(
		"run",
		"-d",
		"--name",
		container,
		"--user",
		"999:999",
		"-e",
		`POSTGRES_PASSWORD=${password}`,
		"-v",
		`${volume}:/var/lib/postgresql`,
		...options,
		from,
		...args,
	);
}

/** The Bookworm server on the volume. It listens on TCP only once the data directory exists. */
async function onBookworm(volume: string, ...options: string[]): Promise<void> {
	run(BOOKWORM, volume, options);
	await waitReady("the bookworm server");
}

function stop(): void {
	docker("stop", "--time", "60", container);
}

async function collationDrill(): Promise<void> {
	const data = `${id}-data`;
	const backup = `${id}-backup`;
	try {
		// CI loads the image from the Actions cache (the pinned-images step in ci-build.yml), because Docker Hub
		// limits anonymous reads per runner address. A local run without it pulls.
		if (
			spawnSync("docker", ["image", "inspect", BOOKWORM], { stdio: "ignore", ...quick }).status !==
			0
		) {
			docker("pull", "--quiet", BOOKWORM);
		}
		for (const volume of [data, backup]) {
			docker("volume", "create", volume);
			docker(
				"run",
				"--rm",
				"--user",
				"0",
				"--entrypoint",
				"chown",
				"-v",
				`${volume}:/var/lib/postgresql`,
				BOOKWORM,
				"999:999",
				"/var/lib/postgresql",
			);
		}

		await onBookworm(data, "-v", `${backup}:/backup`);
		sql("postgres", "CREATE DATABASE app");
		sql("app", SEED);
		sql("postgres", "CREATE DATABASE named TEMPLATE template0 LOCALE 'C'");
		sql("named", NAMED);
		const bookwormFile = sql("named", NAMED_FILE);
		sql("postgres", "CREATE DATABASE closed");
		sql("postgres", "ALTER DATABASE closed ALLOW_CONNECTIONS false");
		docker(
			"exec",
			container,
			"sh",
			"-c",
			"pg_basebackup -U postgres -D /backup/18/docker -X stream -c fast && " +
				// The restored copy replays its WAL and then promotes itself, as a pgBackRest restore does.
				"touch /backup/18/docker/recovery.signal && " +
				"echo \"restore_command = 'false'\" >>/backup/18/docker/postgresql.auto.conf",
		);
		sql("app", "UPDATE public.control SET collide = true");
		stop();

		// An index that cannot be built: the container ends, and the database keeps its recorded version.
		run(image, data);
		const status = docker("wait", container);
		assert.notEqual(status, "0", logs());
		assert.match(logs(), /could not create unique index "word_indexed"/u);
		assert.match(logs(), /REINDEX failed in database app/u);
		assert.doesNotMatch(logs(), /Key \(|same key/u, "the log must not quote a key value");
		await onBookworm(data);
		assert.equal(sql("app", VERSIONS).split("\n")[0], "app true", "app keeps the bookworm version");
		sql("app", "UPDATE public.control SET collide = false, delay = 2");
		stop();

		// While it reindexes, no client gets in, and a stop ends it at once. As root, the entrypoint
		// forwards the signal to the child that does the work.
		run(image, data, ["--user", "0:0"]);
		await waitFor("the reindex of app", () => logs().includes("reindexing database app"), 90_000);
		assert.equal(readiness("-h", "127.0.0.1"), 2, "TCP is closed during the reindex");
		assert.equal(readiness(), 2, "the default socket is closed during the reindex");
		stop();
		assert.equal(
			docker("inspect", "-f", "{{.State.ExitCode}}", container),
			"1",
			`the stop did not reach the reindex:\n${logs()}`,
		);
		assert.doesNotMatch(logs(), /reindexed \d+ databases/u);

		// The next start does the whole work, and records it.
		docker("start", container);
		await waitReady("the server after the reindex");
		assert.match(logs(), /reindexed 4 databases in \d+ s/u);
		assert.match(logs(), /database closed does not accept connections/u);
		assert.equal(sql("postgres", VERSIONS), "app true\nnamed true\npostgres true\ntemplate1 true");
		assert.equal(sql("named", STALE_COLLATIONS), "0");
		assert.notEqual(
			sql("named", NAMED_FILE),
			bookwormFile,
			"the named collation's index is rebuilt",
		);
		docker("exec", container, "pg_amcheck", "-U", "postgres", "--all", "--install-missing");

		// The start after it rebuilds nothing.
		const reindexes = count("reindexing database");
		docker("restart", "--time", "60", container);
		await waitReady("the restarted server");
		assert.equal(count("reindexed 0 databases"), 1, logs());
		assert.equal(count("reindexing database"), reindexes, logs());

		// A return to the earlier release restores a dump into this data directory with its own glibc.
		stop();
		await onBookworm(data);
		sql("postgres", "CREATE DATABASE returned TEMPLATE template0");
		sql("returned", "CREATE TABLE word (value text PRIMARY KEY)");
		sql("returned", "INSERT INTO word VALUES ('a'), ('B'), ('a-b'), ('ab')");
		stop();
		run(image, data);
		await waitReady("the server after the return");
		assert.equal(count("reindexing database returned"), 1, logs());
		assert.equal(
			sql("postgres", VERSIONS),
			"app true\nnamed true\npostgres true\nreturned true\ntemplate1 true",
		);
		docker("exec", container, "pg_amcheck", "-U", "postgres", "--all", "--install-missing");

		// A restore that pauses at its target cannot be rebuilt, and no client could resume it.
		run(
			image,
			backup,
			[],
			["postgres", "-c", "recovery_target=immediate", "-c", "recovery_target_action=pause"],
		);
		assert.notEqual(docker("wait", container), "0", logs());
		assert.match(logs(), /recovery is paused/u);

		run(image, backup);
		await waitReady("the restored server");
		assert.match(logs(), /reindexed 4 databases in \d+ s/u);
		assert.equal(sql("postgres", "SELECT pg_is_in_recovery()"), "f");
		assert.equal(sql("postgres", VERSIONS), "app true\nnamed true\npostgres true\ntemplate1 true");
		console.log("PostgreSQL collation drill passed");
	} finally {
		remove();
		for (const volume of [data, backup]) {
			spawnSync("docker", ["volume", "rm", "-f", volume], { stdio: "ignore", ...bounded(60_000) });
		}
	}
}

try {
	if (targetImage === undefined) {
		docker("build", "-t", image, "docker/postgres");
	} else {
		docker("image", "inspect", targetImage);
	}
	docker("volume", "create", initVolume);
	docker(
		"run",
		"--rm",
		"--user",
		"0",
		"--entrypoint",
		"chown",
		"-v",
		`${initVolume}:/var/lib/postgresql`,
		image,
		"999:999",
		"/var/lib/postgresql",
	);

	// The entrypoint before this fix: the postmaster is PID 1. An entrypoint override drops the
	// image's command, so it names postgres again. A SIGKILL leaves its lock file,
	// which names PID 1, as a node power loss does.
	start("size-from-memory.sh");
	await waitReady("the PID 1 postmaster");
	killAndRemove();

	// The image's entrypoint starts on that data directory.
	start();
	await waitReady("the upgrade after an unclean stop");
	const init = docker("exec", container, "cat", "/proc/1/comm");
	if (init !== "tini") {
		throw new Error(`PID 1 is ${init}, not tini`);
	}

	// An orphan that exits non-zero, as a killed probe's pg_isready does. The subshell outlives its
	// exec session, so PID 1 adopts it; it is reaped when its /proc entry disappears.
	const orphan = docker(
		"exec",
		container,
		"sh",
		"-c",
		"(sleep 3; exit 2) >/dev/null 2>&1 & echo $!",
	);
	await waitFor(`PID 1 to adopt the orphan ${orphan}`, () =>
		/^PPid:\s+1$/mu.test(procStatus(orphan)),
	);
	await waitFor(`PID 1 to reap the orphan ${orphan}`, () => procStatus(orphan) === "");
	if (/untracked child process|terminating any other active server processes/u.test(logs())) {
		throw new Error(`PostgreSQL treated an orphan as a crashed backend:\n${logsForError()}`);
	}
	if (!ready()) {
		throw new Error(
			`PostgreSQL stopped accepting connections after an orphan exited:\n${logsForError()}`,
		);
	}

	// An unclean stop of the image's own postmaster.
	docker("kill", "--signal", "KILL", container);
	docker("start", container);
	await waitReady("the restart after an unclean stop");
	killAndRemove();
	console.log("PostgreSQL init drill passed");
	await collationDrill();
} finally {
	remove();
	spawnSync("docker", ["volume", "rm", "-f", initVolume], { stdio: "ignore", ...quick });
	if (targetImage === undefined) {
		spawnSync("docker", ["rmi", "-f", image], { stdio: "ignore", ...bounded(60_000) });
	}
}
