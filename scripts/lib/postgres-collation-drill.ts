import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { randomBytes, randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";

import { bounded, CAPTURE_LIMIT_BYTES, howItEnded } from "./process.ts";

// The image rebuilds the indexes of a data directory that another glibc wrote, before PostgreSQL opens its
// port (docker/postgres/reindex-after-glibc-change.sh). This drill writes that data directory with the
// Debian bookworm image (glibc 2.36), and a physical backup of it, and shows that the image: keeps the port
// closed while it works, also reaches a named collation, fails closed and keeps the recorded version when an
// index cannot be built, resumes after a stop, does it once, and does the same for the restored backup, which
// also replays WAL first.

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

function docker(...args: string[]): string {
	const result = spawnSync("docker", args, {
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
		...bounded(args[0] === "pull" ? 600_000 : 120_000),
	});
	if (result.status !== 0) {
		throw new Error(
			`docker ${args.join(" ")} ${howItEnded(result)}:\n${result.stdout}${result.stderr}`,
		);
	}
	return result.stdout.trim();
}

export async function collationDrill(image: string): Promise<void> {
	const id = `postgres-collation-${randomUUID().slice(0, 8)}`;
	const container = `${id}-db`;
	const data = `${id}-data`;
	const backup = `${id}-backup`;
	const password = randomBytes(16).toString("hex");

	/** Whether a client in the container gets an answer over TCP or over the default socket. */
	function answers(...host: string[]): boolean {
		return ready(...host) === 0;
	}

	/** The exit status of pg_isready: 0 accepts, 1 rejects, 2 gets no answer. */
	function ready(...host: string[]): number | null {
		return spawnSync("docker", ["exec", container, "pg_isready", "-q", ...host], bounded(15_000))
			.status;
	}

	function logs(): string {
		const result = spawnSync("docker", ["logs", container], {
			encoding: "utf8",
			maxBuffer: CAPTURE_LIMIT_BYTES,
			...bounded(15_000),
		});
		return `${result.stdout}${result.stderr}`;
	}

	const count = (line: string) => logs().split(line).length - 1;

	async function waitFor(what: string, done: () => boolean): Promise<void> {
		const deadline = Date.now() + 90_000;
		while (!done()) {
			if (Date.now() > deadline) {
				throw new Error(`Timed out waiting for ${what}:\n${logs()}`);
			}
			await sleep(500);
		}
	}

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
		await waitFor("the bookworm server", () => answers("-h", "127.0.0.1"));
	}

	function stop(): void {
		docker("stop", "--time", "60", container);
	}

	try {
		docker("pull", "--quiet", BOOKWORM);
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
		await waitFor("the reindex of app", () => logs().includes("reindexing database app"));
		assert.equal(ready("-h", "127.0.0.1"), 2, "TCP is closed during the reindex");
		assert.equal(ready(), 2, "the default socket is closed during the reindex");
		stop();
		assert.equal(
			docker("inspect", "-f", "{{.State.ExitCode}}", container),
			"1",
			`the stop did not reach the reindex:\n${logs()}`,
		);
		assert.doesNotMatch(logs(), /reindexed \d+ databases/u);

		// The next start does the whole work, and records it.
		docker("start", container);
		await waitFor("the server after the reindex", () => answers("-h", "127.0.0.1"));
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

		// The start after it does nothing.
		const reindexes = count("reindexing database");
		docker("restart", "--time", "60", container);
		await waitFor("the restarted server", () => answers("-h", "127.0.0.1"));
		assert.equal(count("already checked with glibc"), 1, logs());
		assert.equal(count("reindexing database"), reindexes, logs());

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
		await waitFor("the restored server", () => answers("-h", "127.0.0.1"));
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
