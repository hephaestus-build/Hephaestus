import { spawnSync } from "node:child_process";
import { randomBytes, randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import path from "node:path";
import { parseArgs } from "node:util";

import { databaseMigration } from "./lib/database-migration.ts";
import { applyDatabaseRoles, databaseRolePasswords } from "./lib/database-roles.ts";
import { finalServerAnswers } from "./lib/postgres-container.ts";
import { bounded, howItEnded } from "./lib/process.ts";
import {
	conversationBindingsEnabled,
	publicPagesClosed,
	restoreHolds,
	seedRestoreProbe,
} from "./lib/restore-probe.ts";

const { values } = parseArgs({ options: { "target-image": { type: "string" } } });
const targetImage = values["target-image"];
if (targetImage !== undefined && targetImage.trim() === "") {
	throw new Error("--target-image must name an existing local PostgreSQL image");
}
const credentials = databaseRolePasswords();
const migrate = databaseMigration();
// The throwaway database lives for this run only.
const password = randomBytes(16).toString("hex");

const id = `postgres-restore-${randomUUID().slice(0, 8)}`;
const source = `${id}-source`;
const target = `${id}-target`;
const volume = `${id}_postgresql-data`;

function run(command: string, args: string[], input?: Buffer): string {
	const result = spawnSync(command, args, {
		encoding: "utf8",
		input,
		maxBuffer: 64 * 1024 * 1024,
		...bounded(6 * 60 * 1000),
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

function sql(container: string, query: string, user = "root"): string {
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
		"-Atc",
		query,
	);
}

function wait(container: string): void {
	for (let attempt = 0; attempt < 60; attempt += 1) {
		if (finalServerAnswers(container)) {
			return;
		}
		Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 1000);
	}
	throw new Error(`${container} did not become ready`);
}

function start(container: string, dataVolume: string, mount: string, image: string): number {
	docker(
		"run",
		"-d",
		"--name",
		container,
		"-p",
		"127.0.0.1::5432",
		// The image sizes its memory settings from this limit.
		"--memory",
		"2g",
		"-v",
		`${dataVolume}:${mount}`,
		"-e",
		"POSTGRES_DB=hephaestus",
		"-e",
		"POSTGRES_USER=root",
		"-e",
		`POSTGRES_PASSWORD=${password}`,
		image,
	);
	wait(container);
	const mapping = docker("port", container, "5432/tcp");
	return Number(mapping.slice(mapping.lastIndexOf(":") + 1));
}

function fingerprint(container: string): string {
	return sql(
		container,
		"SELECT count(*) || ':' || md5(string_agg(id || ':' || author || ':' || filename, '|' ORDER BY orderexecuted)) FROM databasechangelog",
	);
}

try {
	if (targetImage === undefined) {
		run("docker", ["build", "-t", `${id}:local`, "docker/postgres"]);
	} else {
		docker("image", "inspect", targetImage);
	}
	docker("volume", "create", volume);

	const sourcePort = start(source, volume, "/var/lib/postgresql", targetImage ?? `${id}:local`);
	if (!sql(source, "SHOW server_version_num").startsWith("19")) {
		throw new Error("source is not PostgreSQL 19");
	}
	const sized = sql(
		source,
		"SELECT current_setting('shared_buffers') || ' ' || current_setting('max_connections') || ' ' || current_setting('shared_preload_libraries')",
	);
	if (sized !== "512MB 128 pg_stat_statements") {
		throw new Error(`source is not sized from its 2 GiB limit: ${sized}`);
	}

	applyDatabaseRoles(source, "hephaestus", credentials);
	migrate(sourcePort, credentials.DATABASE_OWNER_PASSWORD);
	if (sql(source, "SELECT extversion FROM pg_extension WHERE extname='pg_partman'") !== "5.5.0") {
		throw new Error("source pg_partman is not 5.5.0");
	}
	sql(
		source,
		"CREATE TABLE restore_qualification(id bigint PRIMARY KEY, value text NOT NULL); INSERT INTO restore_qualification VALUES (1, 'preserved')",
	);
	sql(source, seedRestoreProbe);
	sql(source, "CALL partman.run_maintenance_proc()");
	const sourceFingerprint = fingerprint(source);
	const partmanConfig = sql(
		source,
		"SELECT parent_table || ':' || partition_interval || ':' || premake || ':' || retention FROM partman.part_config WHERE parent_table='public.auth_event'",
	);
	if (!partmanConfig) {
		throw new Error("auth_event is not registered with pg_partman");
	}

	const capture = spawnSync(
		"docker",
		["exec", source, "pg_dump", "-U", "root", "-Fc", "hephaestus"],
		{
			maxBuffer: 64 * 1024 * 1024,
			...bounded(6 * 60 * 1000),
		},
	);
	if (capture.status !== 0) {
		throw new Error(`backup ${howItEnded(capture)}:\n${capture.stderr.toString("utf8")}`);
	}
	const dump = capture.stdout;
	if (!(dump instanceof Buffer) || dump.length === 0) {
		throw new Error("source dump is empty");
	}
	const listing = spawnSync("docker", ["exec", "-i", source, "pg_restore", "--list"], {
		input: dump,
		...bounded(2 * 60 * 1000),
	});
	if (listing.status !== 0) {
		throw new Error(`source dump is unreadable: pg_restore --list ${howItEnded(listing)}`);
	}
	docker("rm", "-f", source);

	docker("volume", "rm", volume);
	docker("volume", "create", volume);

	const targetPort = start(target, volume, "/var/lib/postgresql", targetImage ?? `${id}:local`);
	docker("exec", target, "dropdb", "-U", "root", "hephaestus");
	docker("exec", target, "createdb", "-U", "root", "hephaestus");
	applyDatabaseRoles(target, "hephaestus", credentials);
	const restore = spawnSync(
		"docker",
		[
			"exec",
			"-i",
			target,
			"pg_restore",
			"-U",
			"root",
			"-d",
			"hephaestus",
			"--exit-on-error",
			"--single-transaction",
		],
		{ input: dump, encoding: "utf8", maxBuffer: 64 * 1024 * 1024, ...bounded(6 * 60 * 1000) },
	);
	if (restore.status !== 0) {
		throw new Error(`restore ${howItEnded(restore)}:\n${restore.stdout}${restore.stderr}`);
	}

	// A restore into an existing database leaves the ACL of that database, so the change-set history can say that
	// TEMPORARY is revoked while the database still grants it.
	applyDatabaseRoles(target, "hephaestus", credentials);
	if (
		sql(
			target,
			"SELECT count(*) FROM pg_roles WHERE rolname IN ('hephaestus_owner', 'hephaestus_app', 'hephaestus_backup_reporter', 'hephaestus_monitor') AND has_database_privilege(oid, current_database(), 'TEMPORARY')",
		) !== "0"
	) {
		throw new Error("a restored Hephaestus role can create temporary tables");
	}

	if (!sql(target, "SHOW server_version_num").startsWith("19")) {
		throw new Error("target is not PostgreSQL 19");
	}
	if (sql(target, "SELECT extversion FROM pg_extension WHERE extname='pg_partman'") !== "5.5.0") {
		throw new Error("target pg_partman is not 5.5.0");
	}
	if (
		sql(
			target,
			"SELECT current_user || ':' || value FROM restore_qualification WHERE id=1",
			"hephaestus_app",
		) !== "hephaestus_app:preserved"
	) {
		throw new Error("qualification row was not restored");
	}
	if (fingerprint(target) !== sourceFingerprint) {
		throw new Error("Liquibase history changed during restore");
	}
	if (
		sql(
			target,
			"SELECT parent_table || ':' || partition_interval || ':' || premake || ':' || retention FROM partman.part_config WHERE parent_table='public.auth_event'",
		) !== partmanConfig
	) {
		throw new Error("pg_partman configuration changed during restore");
	}
	sql(target, "CALL partman.run_maintenance_proc()");
	if (
		sql(
			target,
			"SELECT count(*) > 0 FROM pg_inherits WHERE inhparent = 'public.auth_event'::regclass",
		) !== "t"
	) {
		throw new Error("auth_event partitions were not restored");
	}
	const files = path.join(import.meta.dirname, "..", "deploy", "chart", "hephaestus", "files");
	const applyFile = (name: string) =>
		run(
			"docker",
			["exec", "-i", target, "psql", "-U", "root", "-d", "hephaestus", "-v", "ON_ERROR_STOP=1"],
			readFileSync(path.join(files, name)),
		);
	const lockDown = () => applyFile("restore-clone-lockdown.sql");
	lockDown();
	if (sql(target, restoreHolds) !== "t") {
		throw new Error(
			"restored instance did not stop its work, engage Silent Mode and hold provider changes",
		);
	}
	const restoredPolicy = sql(
		target,
		`SELECT delivery_status || ':' || pause_count || ':' || practice_review_event_enabled || ':' || practice_review_request_enabled || ':' || ${conversationBindingsEnabled} FROM workspace JOIN feedback_settings ON workspace_id = workspace.id WHERE slug = 'restore-probe'`,
	);
	if (restoredPolicy !== "PAUSED:1:false:false:false") {
		throw new Error(`restored workspace did not pause all feedback paths: ${restoredPolicy}`);
	}
	applyFile("restore-close-public-pages.sql");
	if (sql(target, publicPagesClosed) !== "t") {
		throw new Error("restored instance did not close every public page");
	}
	// The first start must not claim a clone that has no address row.
	sql(target, "DELETE FROM connection_public_address WHERE id = 1");
	lockDown();
	const heldWithoutAddress = `SELECT engaged AND provider_changes_held AND public_address IS NULL
		FROM silent_mode JOIN connection_public_address USING (id) WHERE id = 1`;
	if (sql(target, heldWithoutAddress) !== "t") {
		throw new Error("the lockdown did not create a held address row");
	}

	// Run both passes on a backup with silent mode in the instance settings, the pause on the workspace and no address.
	sql(
		target,
		`DROP TABLE connection_public_address;
		DROP TABLE silent_mode;
		ALTER TABLE public_usage_policy RENAME TO instance_settings;
		ALTER TABLE instance_settings RENAME CONSTRAINT "public_usage_policyPK" TO instance_settings_pkey;
		ALTER TABLE instance_settings RENAME CONSTRAINT ck_public_usage_policy_singleton TO ck_instance_settings_singleton;
		CREATE TABLE usage_release();
		CREATE FUNCTION guard_usage_release() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NULL; END';
		ALTER TABLE instance_settings
			ADD COLUMN public_usage_withdrawn jsonb DEFAULT jsonb_build_array() NOT NULL,
			ADD CONSTRAINT ck_instance_settings_public_usage_withdrawn CHECK (jsonb_typeof(public_usage_withdrawn) = 'array');
		ALTER TABLE instance_settings
			ADD COLUMN silent_mode_engaged boolean DEFAULT true NOT NULL,
			ADD COLUMN silent_mode_reason varchar(500),
			ADD COLUMN silent_mode_changed_at timestamp(6) with time zone,
			ADD COLUMN silent_mode_changed_by_account_id bigint;
		DROP FUNCTION workspace_feedback_sending(bigint);
		DROP TABLE feedback_settings;
        DROP FUNCTION workspace_review_scope(bigint);
        DROP TABLE review_settings;
        ALTER TABLE workspace
            ADD COLUMN practice_config_version bigint DEFAULT 0 NOT NULL,
            ADD COLUMN practice_cooldown_minutes integer,
            ADD COLUMN review_scope_repositories varchar(24) DEFAULT 'ALL' NOT NULL,
            ADD COLUMN review_scope_people varchar(24) DEFAULT 'ALL' NOT NULL;
		ALTER TABLE workspace
			ADD COLUMN practice_delivery_status varchar(16) DEFAULT 'ACTIVE' NOT NULL,
			ADD COLUMN practice_rollout_revision bigint DEFAULT 0 NOT NULL,
			ADD COLUMN practice_deliver_to_merged boolean;
		DELETE FROM databasechangelog WHERE id IN ('1797938765492-1', '1798238920000-1', '1798240695716-1', '1798281147527-1', '1798316401417-1', '1798316401417-2', '1798364265000-1', '1798477200000-2');
		UPDATE instance_settings SET silent_mode_engaged = FALSE WHERE id = 1`,
	);
	lockDown();
	if (sql(target, "SELECT silent_mode_engaged FROM instance_settings WHERE id = 1") !== "t") {
		throw new Error("the lockdown did not engage Silent Mode without the provider changes column");
	}
	const earlierPause =
		"SELECT practice_delivery_status || ':' || practice_rollout_revision FROM workspace WHERE slug = 'restore-probe'";
	if (
		sql(target, earlierPause) !== "PAUSED:1" ||
		sql(target, "SELECT practice_config_version FROM workspace WHERE slug = 'restore-probe'") !==
			"1"
	) {
		throw new Error("the lockdown did not pause the feedback of a backup of an earlier release");
	}
	migrate(targetPort, credentials.DATABASE_OWNER_PASSWORD);
	const pause =
		"SELECT delivery_status || ':' || pause_count FROM feedback_settings JOIN workspace ON id = workspace_id WHERE slug = 'restore-probe'";
	if (sql(target, pause) !== "PAUSED:1") {
		throw new Error("the migration did not keep the pause of the lockdown");
	}
	const silent = "SELECT engaged || ':' || reason FROM silent_mode WHERE id = 1";
	if (sql(target, silent) !== "true:Restore clone: pre-boot safety lock") {
		throw new Error("the migration did not keep the Silent Mode of the lockdown");
	}
	lockDown();
	if (
		sql(target, pause) !== "PAUSED:2" ||
		sql(
			target,
			"SELECT s.version FROM review_settings s JOIN workspace w ON w.id=s.workspace_id WHERE w.slug='restore-probe'",
		) !== "2"
	) {
		throw new Error("the lockdown after the migration did not pause the feedback");
	}
	if (sql(target, heldWithoutAddress) !== "t") {
		throw new Error("the lockdown after the migration did not hold provider changes");
	}
} finally {
	for (const container of [source, target]) {
		spawnSync("docker", ["rm", "-f", container], bounded(60_000));
	}
	spawnSync("docker", ["volume", "rm", "-f", volume], bounded(60_000));
	if (targetImage === undefined) {
		spawnSync("docker", ["rmi", "-f", `${id}:local`], bounded(60_000));
	}
}
