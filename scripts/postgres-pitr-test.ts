import { spawnSync } from "node:child_process";
import { randomBytes, randomUUID } from "node:crypto";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { parseArgs } from "node:util";

import { databaseMigration } from "./lib/database-migration.ts";
import { applyDatabaseRoles, databaseRolePasswords } from "./lib/database-roles.ts";
import { finalServerAnswers } from "./lib/postgres-container.ts";
import { bounded, howItEnded, output } from "./lib/process.ts";
import { retryRegistryRead } from "./lib/registry.ts";
import {
	conversationBindingsEnabled,
	publicPagesClosed,
	restoreHolds,
	seedRestoreProbe,
} from "./lib/restore-probe.ts";

const { values } = parseArgs({ options: { "target-image": { type: "string" } } });
const credentials = databaseRolePasswords();
const migrate = databaseMigration(6 * 60 * 1000);
// The throwaway database lives for this run only.
const password = randomBytes(16).toString("hex");
const id = `pgbackrest-pitr-${randomUUID().slice(0, 8)}`;
const image = values["target-image"] ?? `${id}:local`;
const container = `${id}-db`;
const objectStore = `${id}-s3`;
const network = `${id}-network`;
const volumes = [`${id}-data`, `${id}-socket`, `${id}-objects`] as const;
const [data, socket, objects] = volumes;
const config = path.join(import.meta.dirname, "..", "deploy", "postgresql", "pgbackrest.conf");
const certificates = mkdtempSync(path.join(tmpdir(), `${id}-certs-`));
const minioImage =
	"cgr.dev/chainguard/minio@sha256:bd014394a80898e68c149f2311fdf8d5a2c2f3bb2c33b9327ae6d02b4b065ae1";
const minioClientImage =
	"cgr.dev/chainguard/minio-client@sha256:b8b144ab34694ecea25aa352c4be9de4c26ee2a02701521dce02ee5593c57338";
const repositoryEnvironment = (restored: boolean): string[] => [
	"-e",
	"PGBACKREST_REPO1_TYPE=s3",
	"-e",
	"PGBACKREST_REPO1_S3_BUCKET=hephaestus",
	"-e",
	"PGBACKREST_REPO1_S3_ENDPOINT=minio",
	"-e",
	"PGBACKREST_REPO1_S3_REGION=us-east-1",
	"-e",
	"PGBACKREST_REPO1_S3_URI_STYLE=path",
	"-e",
	"PGBACKREST_REPO1_STORAGE_PORT=9000",
	"-e",
	"PGBACKREST_REPO1_STORAGE_CA_FILE=/etc/pgbackrest/minio.crt",
	"-e",
	`PGBACKREST_REPO1_S3_KEY=${restored ? "restore-reader" : "backup-writer"}`,
	"-e",
	`PGBACKREST_REPO1_S3_KEY_SECRET=${restored ? "local-reader-secret" : "local-writer-secret"}`,
	"-e",
	"PGBACKREST_REPO1_CIPHER_PASS=local-test-only-passphrase-1234567890",
];

function run(command: string, args: string[], input?: Buffer, limitMs = 6 * 60 * 1000): string {
	const result = spawnSync(command, args, {
		encoding: "utf8",
		input,
		maxBuffer: 64 * 1024 * 1024,
		...bounded(limitMs),
	});
	if (result.status !== 0) {
		throw new Error(
			`${command} ${args.join(" ")} ${howItEnded(result)}:\n${result.stdout}${result.stderr}`,
		);
	}
	return result.stdout.trim();
}

function docker(...args: string[]): string {
	return run("docker", args);
}

function mc(role: "writer" | "reader", ...args: string[]): string {
	return mcWithin(6 * 60 * 1000, role, ...args);
}

function mcWithin(limitMs: number, role: "writer" | "reader", ...args: string[]): string {
	const minioCredentials =
		role === "writer" ? "backup-writer:local-writer-secret" : "restore-reader:local-reader-secret";
	return run(
		"docker",
		[
			"run",
			"--rm",
			"--network",
			network,
			"--user",
			"0",
			"-e",
			`MC_HOST_local=https://${minioCredentials}@minio:9000`,
			"-v",
			`${certificates}:/certs:ro`,
			minioClientImage,
			"--insecure",
			...args,
		],
		undefined,
		limitMs,
	);
}

// A CI step's timeout ends the drill without its own error, so the log names the phase that was running.
function phase(name: string): void {
	console.log(`PITR ${new Date().toISOString()}: ${name}`);
}

function pause(seconds: number): void {
	Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, seconds * 1000);
}

function waitForObjectStore(): void {
	for (let attempt = 0; attempt < 60; attempt += 1) {
		try {
			// A readiness probe answers in seconds. Under the 6 min command bound, one stuck probe would use
			// the whole step without a line in the log.
			mcWithin(30_000, "writer", "admin", "info", "local");
			return;
		} catch (error) {
			const reason = error instanceof Error ? (error.message.split("\n")[1] ?? error.message) : "";
			console.log(`PITR object store not ready (attempt ${attempt + 1}): ${reason.slice(0, 200)}`);
			pause(1);
		}
	}
	throw new Error(`S3 test service did not become ready:\n${docker("logs", objectStore)}`);
}

function startObjectStore(): void {
	writeFileSync(
		path.join(certificates, "restore-policy.json"),
		JSON.stringify({
			Version: "2012-10-17",
			Statement: [
				{
					Effect: "Allow",
					Action: ["s3:ListBucket", "s3:GetBucketLocation"],
					Resource: ["arn:aws:s3:::hephaestus"],
				},
				{
					Effect: "Allow",
					Action: ["s3:GetObject"],
					Resource: ["arn:aws:s3:::hephaestus/*"],
				},
			],
		}),
	);
	run("openssl", [
		"req",
		"-x509",
		"-newkey",
		"rsa:2048",
		"-nodes",
		"-days",
		"1",
		"-subj",
		"/CN=minio",
		"-addext",
		"subjectAltName=DNS:minio",
		"-keyout",
		path.join(certificates, "private.key"),
		"-out",
		path.join(certificates, "public.crt"),
	]);
	docker("network", "create", network);
	docker(
		"run",
		"-d",
		"--name",
		objectStore,
		"--network",
		network,
		"--network-alias",
		"minio",
		"--user",
		"0",
		"-e",
		"MINIO_ROOT_USER=backup-writer",
		"-e",
		"MINIO_ROOT_PASSWORD=local-writer-secret",
		"-v",
		`${objects}:/data`,
		"-v",
		`${certificates}:/certs:ro`,
		minioImage,
		"--certs-dir",
		"/certs",
		"server",
		"/data",
	);
	waitForObjectStore();
	mc("writer", "mb", "local/hephaestus");
	mc("writer", "admin", "user", "add", "local", "restore-reader", "local-reader-secret");
	mc(
		"writer",
		"admin",
		"policy",
		"create",
		"local",
		"restore-reader",
		"/certs/restore-policy.json",
	);
	mc("writer", "admin", "policy", "attach", "local", "restore-reader", "--user", "restore-reader");
}

function sql(query: string, user = "root"): string {
	return docker(
		"exec",
		container,
		"psql",
		"-U",
		user,
		"-d",
		"hephaestus",
		"-v",
		"ON_ERROR_STOP=1",
		"-qAtc",
		query,
	);
}

function waitForDatabase(restored: boolean): void {
	for (let attempt = 0; attempt < 60; attempt += 1) {
		if (
			finalServerAnswers(container) &&
			(!restored ||
				spawnSync(
					"docker",
					[
						"exec",
						container,
						"psql",
						"-U",
						"root",
						"-d",
						"hephaestus",
						"-Atc",
						"SELECT pg_is_in_recovery()",
					],
					{ encoding: "utf8", ...bounded(15_000) },
				).stdout.trim() === "f")
		) {
			return;
		}
		pause(1);
	}
	throw new Error(`restored PostgreSQL did not become ready:\n${serverLog()}`);
}

/** The container's log. PostgreSQL writes to standard error, and the image's start scripts to standard output. */
function serverLog(): string {
	const result = spawnSync("docker", ["logs", container], {
		encoding: "utf8",
		maxBuffer: 64 * 1024 * 1024,
		...bounded(60_000),
	});
	if (result.status !== 0) {
		throw new Error(`docker logs ${container} ${howItEnded(result)}:\n${result.stderr}`);
	}
	return `${result.stdout}${result.stderr}`;
}

function archiveCurrentWal(): void {
	const segment = sql("SELECT pg_walfile_name(pg_current_wal_lsn())");
	sql("SELECT pg_switch_wal()");
	for (let attempt = 0; attempt < 60; attempt += 1) {
		if (
			sql(
				`SELECT (pg_stat_file('pg_wal/archive_status/${segment}.done', true)).size IS NOT NULL`,
			) === "t"
		) {
			return;
		}
		pause(1);
	}
	throw new Error(`WAL segment ${segment} was not archived within 60 seconds`);
}

function start(restored = false): number {
	docker(
		"run",
		"-d",
		"--name",
		container,
		"--network",
		network,
		"-p",
		"127.0.0.1::5432",
		"-e",
		"POSTGRES_DB=hephaestus",
		"-e",
		"POSTGRES_USER=root",
		"-e",
		`POSTGRES_PASSWORD=${password}`,
		...repositoryEnvironment(restored),
		"-v",
		`${data}:/var/lib/postgresql`,
		"-v",
		`${socket}:/var/run/postgresql`,
		"-v",
		`${config}:/etc/pgbackrest/pgbackrest.conf:ro`,
		"-v",
		`${path.join(certificates, "public.crt")}:/etc/pgbackrest/minio.crt:ro`,
		image,
		"postgres",
		"-c",
		`archive_mode=${restored ? "off" : "on"}`,
		...(restored
			? []
			: [
					"-c",
					"archive_timeout=60s",
					"-c",
					"archive_command=pgbackrest --stanza=hephaestus archive-push %p",
				]),
	);
	waitForDatabase(restored);
	const mapping = docker("port", container, "5432/tcp");
	return Number(mapping.slice(mapping.lastIndexOf(":") + 1));
}

function sidecar(dataMode: "ro" | "rw", restored: boolean, ...args: string[]): string {
	return docker(
		"run",
		"--rm",
		"--network",
		network,
		"--user",
		"postgres",
		...repositoryEnvironment(restored),
		"-v",
		`${data}:/var/lib/postgresql:${dataMode}`,
		"-v",
		`${socket}:/var/run/postgresql`,
		"-v",
		`${config}:/etc/pgbackrest/pgbackrest.conf:ro`,
		"-v",
		`${path.join(certificates, "public.crt")}:/etc/pgbackrest/minio.crt:ro`,
		"--entrypoint",
		"pgbackrest",
		image,
		"--stanza=hephaestus",
		...args,
	);
}

try {
	// The drill's two upstream images, pulled once with the registry retry: `docker run` pulls with none, so
	// a stalled pull would hold the first phase until the step's limit.
	for (const reference of [minioImage, minioClientImage]) {
		await retryRegistryRead(reference, async () =>
			output("docker", ["pull", "--quiet", reference], { signal: AbortSignal.timeout(60_000) }),
		);
	}
	if (values["target-image"] === undefined) {
		docker("build", "-t", image, "docker/postgres");
	} else {
		docker("image", "inspect", image);
	}
	for (const volume of volumes) {
		docker("volume", "create", volume);
	}
	phase("starting the object store and the source database");
	startObjectStore();
	const sourcePort = start();
	applyDatabaseRoles(container, "hephaestus", credentials);
	phase("migrating the source database");
	migrate(sourcePort, credentials.DATABASE_OWNER_PASSWORD);
	docker("exec", "-u", "postgres", container, "pgbackrest", "--stanza=hephaestus", "stanza-create");
	docker("exec", "-u", "postgres", container, "pgbackrest", "--stanza=hephaestus", "check");
	sql(seedRestoreProbe);
	sql(
		"CREATE TABLE restore_probe(value text PRIMARY KEY); INSERT INTO restore_probe VALUES ('before')",
	);
	phase("taking and verifying a full backup");
	// Without start-fast, pgBackRest waits until PostgreSQL's next regular checkpoint: minutes that prove nothing here.
	sidecar("ro", false, "--type=full", "--start-fast", "backup");
	sidecar("ro", true, "verify");
	let readerWriteRejected = false;
	try {
		mc("reader", "cp", "/etc/hosts", "local/hephaestus/forbidden-write");
	} catch {
		readerWriteRejected = true;
	}
	if (!readerWriteRejected) {
		throw new Error("restore identity was able to write to the backup bucket");
	}
	phase("backing up while the repository is unavailable");
	docker("stop", objectStore);
	let outageFailed = false;
	try {
		sidecar("ro", false, "--io-timeout=5", "--type=diff", "backup");
	} catch {
		outageFailed = true;
	} finally {
		docker("start", objectStore);
		waitForObjectStore();
	}
	if (!outageFailed) {
		throw new Error("backup did not fail when the off-host repository was unavailable");
	}
	sidecar("ro", true, "verify");
	phase("archiving WAL around the restore target");
	sql("INSERT INTO restore_probe VALUES ('middle')");
	archiveCurrentWal();
	pause(2);
	const target = `${new Date().toISOString().slice(0, 19).replace("T", " ")}+00`;
	pause(2);
	sql("INSERT INTO restore_probe VALUES ('after')");
	archiveCurrentWal();
	docker("rm", "-f", container);
	docker("volume", "rm", data);
	docker("volume", "create", data);
	phase("restoring to the target and starting the restored database");
	const restoreStartedAt = performance.now();
	sidecar("rw", true, "--type=time", `--target=${target}`, "--target-action=promote", "restore");
	start(true);
	const restoreSeconds = ((performance.now() - restoreStartedAt) / 1000).toFixed(1);
	// A restored data directory has no collation marker, so the image's collation check runs the restore's
	// recovery in a temporary server. A stop of that server in the last steps of the recovery can lose the
	// target, so the stop comes after the end of the recovery.
	const restoreLog = serverLog();
	const recovered = restoreLog.indexOf("archive recovery complete");
	const stopped = restoreLog.indexOf("received fast shutdown request");
	if (
		restoreLog.includes("collation: checking each database") &&
		(recovered === -1 || stopped < recovered)
	) {
		throw new Error(
			`the collation check stopped its temporary server before the restore ended its recovery:\n${restoreLog}`,
		);
	}
	const restored = sql("SELECT string_agg(value, ',' ORDER BY value) FROM restore_probe");
	if (restored !== "before,middle") {
		throw new Error(
			`PITR did not replay pre-target WAL and exclude the post-target write: restored "${restored}" for target ${target}`,
		);
	}
	if (Number(sql("SELECT count(*) FROM databasechangelog")) < 1) {
		throw new Error("restored database has no application migration history");
	}
	phase("locking the restored data down");
	const files = path.join(import.meta.dirname, "..", "deploy", "chart", "hephaestus", "files");
	const applyFile = (name: string) =>
		run(
			"docker",
			["exec", "-i", container, "psql", "-U", "root", "-d", "hephaestus", "-v", "ON_ERROR_STOP=1"],
			readFileSync(path.join(files, name)),
		);
	applyFile("restore-clone-lockdown.sql");
	if (sql(restoreHolds) !== "t") {
		throw new Error(
			"restored instance did not stop its work, engage Silent Mode and hold provider changes",
		);
	}
	if (
		sql(
			`DO $$ BEGIN
                PERFORM set_config('hephaestus.organization_id', id::text, true)
                FROM organization WHERE host = 'restore-probe.example.org';
                PERFORM set_config('hephaestus.owner_workspace', id::text, true)
                FROM workspace WHERE slug = 'restore-probe';
            END $$;
            SELECT current_user || ':' || delivery_status || ':' || ${conversationBindingsEnabled} FROM workspace CROSS JOIN LATERAL workspace_feedback_sending(workspace.id) WHERE slug = 'restore-probe'`,
			"hephaestus_app",
		) !== "hephaestus_app:PAUSED:false"
	) {
		throw new Error("restored workspace did not pause feedback delivery and conversation");
	}
	applyFile("restore-close-public-pages.sql");
	if (sql(publicPagesClosed) !== "t") {
		throw new Error("restored instance did not close every public page");
	}
	console.log(
		`PITR passed: encrypted S3 repository verified; read-only restore and backup outage proved; restored target ${target} in ${restoreSeconds}s; pre-target WAL present; post-target row absent; application data locked down`,
	);
} catch (error) {
	// Said before the cleanup, which can take minutes on a stuck daemon, so a step limit cannot swallow it.
	console.error(error);
	process.exitCode = 1;
} finally {
	spawnSync("docker", ["rm", "-f", container], bounded(60_000));
	spawnSync("docker", ["rm", "-f", objectStore], bounded(60_000));
	for (const volume of volumes) {
		spawnSync("docker", ["volume", "rm", "-f", volume], bounded(60_000));
	}
	spawnSync("docker", ["network", "rm", network], bounded(60_000));
	rmSync(certificates, { recursive: true, force: true });
	if (values["target-image"] === undefined) {
		spawnSync("docker", ["rmi", "-f", image], bounded(60_000));
	}
}
