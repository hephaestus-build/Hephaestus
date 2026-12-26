import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";
import {
	amount,
	assertCaOnly,
	assertDatabaseSetup,
	backupsOn,
	bundled,
	byCodePoint,
	chart,
	componentOf,
	container,
	containers,
	databaseSetupDirectory,
	databaseUserOf,
	env,
	envValue,
	external,
	get,
	installNotes,
	javaCapacityConstant,
	kindOf,
	kubernetesApi,
	type Layer,
	layersFor,
	list,
	maxConnections,
	memoryFor,
	migrationJobOf,
	mountsS3Ca,
	named,
	nameOf,
	operator,
	podSpec,
	podTemplate,
	prepared,
	profile,
	profiles,
	render,
	rendered,
	type Resource,
	reviews,
	sandboxLayer,
	sandboxPods,
	secretKeysOf,
	secretName,
	tlsSecret,
	verifyFull,
	withSandboxes,
	workload,
	workloads,
} from "./kubernetes-chart-render-support.ts";
import { isRecord } from "./lib/json.ts";

await test("every role verifies the bundled PostgreSQL at its Service name with the CA alone", () => {
	const resources = rendered([...layersFor("small"), sandboxLayer]);
	const service = resources.find(
		(resource) => kindOf(resource) === "Service" && componentOf(resource) === "postgresql",
	);
	assert.ok(service, "the PostgreSQL Service");
	const url = `postgresql://${nameOf(service)}.hephaestus.svc:5432/hephaestus?${verifyFull}`;
	for (const component of ["server"]) {
		const role = workload(resources, component);
		assert.equal(envValue(role, "DATABASE_URL"), url, component);
		assertCaOnly(role, component);
	}

	// The image's own entrypoint starts the server with TLS, from the certificate and key alone.
	const postgresql = workload(resources, "postgresql");
	const entry = container(postgresql);
	assert.equal(get(entry, "command"), undefined);
	assert.deepEqual(list(get(entry, "args")).slice(0, 6), [
		"-c",
		"ssl=on",
		"-c",
		"ssl_cert_file=/etc/postgresql/tls/tls.crt",
		"-c",
		"ssl_key_file=/etc/postgresql/tls/tls.key",
	]);
	assert.deepEqual(
		list(get(entry, "volumeMounts")).filter((mount) => get(mount, "name") === "tls"),
		[{ name: "tls", mountPath: "/etc/postgresql/tls", readOnly: true }],
	);
	assert.deepEqual(
		list(get(podSpec(postgresql), "volumes")).filter(
			(volume) => get(volume, "secret") !== undefined,
		),
		[
			{
				name: "tls",
				secret: {
					secretName: tlsSecret,
					items: [
						{ key: "tls.crt", path: "tls.crt" },
						{ key: "tls.key", path: "tls.key" },
					],
					defaultMode: 288,
				},
			},
		],
	);
	const security = get(podSpec(postgresql), "securityContext");
	assert.deepEqual(
		[get(security, "runAsUser"), get(security, "runAsGroup"), get(security, "fsGroup")],
		[999, 999, 999],
	);
	assert.equal(get(entry, "securityContext", "readOnlyRootFilesystem"), true);
	// No other pod projects the server's key.
	assert.deepEqual(
		workloads(resources)
			.filter((resource) =>
				list(get(podSpec(resource), "volumes")).some((volume) =>
					list(get(volume, "secret", "items")).some((item) => get(item, "key") === "tls.key"),
				),
			)
			.map(componentOf),
		["postgresql"],
	);
});

/** How long the startup probe waits for the bundled PostgreSQL, in seconds. */
function postgresStartupBudget(layers: Parameters<typeof rendered>[0]): number {
	const probe = get(container(workload(rendered(layers), "postgresql")), "startupProbe");
	return Number(get(probe, "periodSeconds")) * Number(get(probe, "failureThreshold"));
}

await test("an operator can give a starting PostgreSQL longer than the default hour", () => {
	assert.equal(postgresStartupBudget(layersFor("small")), 3600);
	const longer = { postgresql: { startupMinutes: 240 } };
	assert.equal(postgresStartupBudget([...layersFor("small"), longer]), 14_400);
});

await test("the bundled PostgreSQL offers the hybrid post-quantum group first", () => {
	const resources = rendered([...layersFor("small"), sandboxLayer]);
	const settings = list(get(container(workload(resources, "postgresql")), "args"))
		.map(String)
		.filter((argument) => argument.startsWith("ssl_groups="));
	assert.deepEqual(settings, ["ssl_groups=X25519MLKEM768:X25519:prime256v1"]);
});

await test("every exec probe outlasts the command it runs", () => {
	// A probe that times out kills only its shell. The orphaned pg_isready then exits under
	// PostgreSQL's PID 1 init. pg_isready gives up after 3 s, so 10 s lets it answer on its own.
	const resources = rendered([
		...layersFor("small"),
		sandboxLayer,
		backupsOn,
		{ networkPolicy: { kubernetesApi } },
	]);
	const probes = workloads(resources).flatMap((resource) =>
		containers(resource).flatMap((entry) =>
			["startupProbe", "livenessProbe", "readinessProbe"]
				.filter((kind) => get(entry, kind, "exec") !== undefined)
				.map((kind) => ({
					probe: `${String(componentOf(resource))}/${String(get(entry, "name"))}/${kind}`,
					timeoutSeconds: get(entry, kind, "timeoutSeconds"),
				})),
		),
	);
	assert.deepEqual(
		probes.map(({ probe }) => probe),
		[
			"postgresql/postgresql/startupProbe",
			"postgresql/postgresql/livenessProbe",
			"postgresql/postgresql/readinessProbe",
		],
	);
	for (const { probe, timeoutSeconds } of probes) {
		assert.equal(timeoutSeconds, 10, probe);
	}
});

const checksum = (layers: readonly Layer[]) =>
	get(
		workload(rendered(layers), "postgresql"),
		"spec",
		"template",
		"metadata",
		"annotations",
		"checksum/backup",
	);

await test("backups archive the WAL, read through mutual TLS and report the oldest recovery point", () => {
	const s3 = { bucket: "hephaestus-backups", endpoint: "s3.example.com", region: "eu-central-1" };
	const resources = rendered([
		...layersFor("small"),
		{
			postgresql: {
				majorVersion: 19,
				backup: { clientTlsSecret: "hephaestus-postgresql-backup-tls", enabled: true, s3 },
			},
		},
	]);
	const postgresql = workload(resources, "postgresql");
	const [database, server] = list(get(podSpec(postgresql), "containers"));
	assert.ok(
		list(get(database, "args")).includes(
			"archive_command=pgbackrest --stanza=hephaestus archive-push %p",
		),
	);
	assert.deepEqual(get(server, "command"), ["pgbackrest", "server"]);
	// The repository's credentials reach both sides by reference only.
	for (const side of [database, server]) {
		for (const [variable, key] of [
			["PGBACKREST_REPO1_S3_KEY", "BACKUP_S3_KEY"],
			["PGBACKREST_REPO1_S3_KEY_SECRET", "BACKUP_S3_KEY_SECRET"],
			["PGBACKREST_REPO1_CIPHER_PASS", "BACKUP_CIPHER_PASS"],
		] as const) {
			const entry = list(get(side, "env")).find((candidate) => get(candidate, "name") === variable);
			assert.deepEqual(
				get(entry, "valueFrom", "secretKeyRef"),
				{ name: secretName, key },
				variable,
			);
		}
	}
	const jobs = resources.filter((resource) =>
		["CronJob", "Job"].includes(String(kindOf(resource))),
	);
	assert.deepEqual(
		jobs.map((resource) => `${String(kindOf(resource))}/${nameOf(resource)}`).toSorted(byCodePoint),
		[
			"CronJob/heph-postgresql-backup-diff",
			"CronJob/heph-postgresql-backup-full",
			"Job/heph-migration-1",
			"Job/heph-postgresql-backup-stanza-1",
		],
	);
	for (const job of jobs.filter((resource) => kindOf(resource) === "CronJob")) {
		assert.equal(get(job, "spec", "concurrencyPolicy"), "Forbid");
		assert.equal(get(job, "spec", "timeZone"), "Etc/UTC");
		const pod = get(job, "spec", "jobTemplate", "spec", "template", "spec");
		assert.equal(get(pod, "automountServiceAccountToken"), false);
		// The backup Pods mount no PostgreSQL volume: they read through the TLS server.
		assert.equal(
			list(get(pod, "volumes")).some(
				(volume) => get(volume, "persistentVolumeClaim") !== undefined,
			),
			false,
		);
		const keys = list(get(pod, "volumes"))
			.flatMap((volume) => list(get(volume, "secret", "items")))
			.map((item) => String(get(item, "key")))
			.toSorted(byCodePoint);
		assert.deepEqual(keys, ["ca.crt", "ca.crt", "tls.crt", "tls.key"]);
		const [backupContainer] = list(get(pod, "containers"));
		assert.match(
			String(get(backupContainer, "command", 2)),
			/backup-publish-horizon\.sh (?:full|diff)$/u,
		);
		const backupEnvironment = list(get(backupContainer, "env"));
		const value = (name: string) => backupEnvironment.find((entry) => get(entry, "name") === name);
		assert.equal(get(value("PGUSER"), "value"), "hephaestus_backup_reporter");
		assert.equal(get(value("PGSSLMODE"), "value"), "verify-full");
		assert.deepEqual(get(value("PGPASSWORD"), "valueFrom", "secretKeyRef"), {
			name: secretName,
			key: "DATABASE_BACKUP_REPORTER_PASSWORD",
		});
	}
	const config = resources.find(
		(resource) => kindOf(resource) === "ConfigMap" && componentOf(resource) === "postgresql-backup",
	);
	assert.match(
		String(get(config, "data", "server.conf")),
		/^tls-server-auth=hephaestus-backup=hephaestus$/mu,
	);
	assert.match(
		String(get(config, "data", "client.conf")),
		/^pg1-host=heph-postgresql\.hephaestus\.svc$/mu,
	);
	assert.match(
		String(get(config, "data", "client.conf")),
		/^repo1-s3-bucket=hephaestus-backups$/mu,
	);
	assert.doesNotMatch(JSON.stringify(config), /key-secret|cipher-pass/u);
	// PostgreSQL admits the TLS server's port from the backup Jobs only.
	const policy = resources.find(
		(resource) => kindOf(resource) === "NetworkPolicy" && nameOf(resource) === "heph-postgresql",
	);
	const backupIngress = list(get(policy, "spec", "ingress")).find(
		(rule) => get(rule, "ports", 0, "port") === 8432,
	);
	assert.equal(
		get(backupIngress, "from", 0, "podSelector", "matchLabels", "app.kubernetes.io/component"),
		"postgresql-backup",
	);
	assert.deepEqual(get(policy, "spec", "policyTypes"), ["Ingress", "Egress"]);
	// The backup Jobs reach the TLS server through PostgreSQL's Service.
	const service = resources.find(
		(resource) => kindOf(resource) === "Service" && nameOf(resource) === "heph-postgresql",
	);
	assert.deepEqual(
		list(get(service, "spec", "ports")).map((port) => get(port, "port")),
		[5432, 8432],
	);
	// A change of the repository restarts PostgreSQL, whose archive command reads it.
	const bucket = {
		postgresql: {
			majorVersion: 19,
			backup: {
				clientTlsSecret: "hephaestus-postgresql-backup-tls",
				enabled: true,
				s3: { ...s3, bucket: "other-backups" },
			},
		},
	};
	assert.equal(
		typeof checksum([
			...layersFor("small"),
			{
				postgresql: {
					majorVersion: 19,
					backup: { clientTlsSecret: "hephaestus-postgresql-backup-tls", enabled: true, s3 },
				},
			},
		]),
		"string",
	);
	assert.notEqual(
		checksum([
			...layersFor("small"),
			{
				postgresql: {
					majorVersion: 19,
					backup: { clientTlsSecret: "hephaestus-postgresql-backup-tls", enabled: true, s3 },
				},
			},
		]),
		checksum([...layersFor("small"), bucket]),
	);
});

/** The bundled PostgreSQL's upgrade init container and the major its main container selects. */
const selectedMajor = (layers: Layer[]) => {
	const workloadOf = workload(rendered([...layersFor("small"), ...layers]), "postgresql");
	const upgrade = list(get(podSpec(workloadOf), "initContainers")).find(
		(entry) => get(entry, "name") === "postgresql-upgrade",
	);
	const database = list(get(podSpec(workloadOf), "containers")).find(
		(entry) => get(entry, "name") === "postgresql",
	);
	const major = list(get(database, "env")).find(
		(entry) => get(entry, "name") === "HEPHAESTUS_POSTGRES_MAJOR",
	);
	return { upgrade, major: get(major, "value") };
};

await test("only an apply that stops every writer upgrades the bundled PostgreSQL to the selected major", () => {
	const stopped = { server: { stopped: true } };
	// Without a value, the image runs the major of the cluster on the volume, and nothing upgrades it.
	assert.deepEqual(selectedMajor([]), { upgrade: undefined, major: undefined });
	assert.deepEqual(selectedMajor([stopped]), { upgrade: undefined, major: undefined });
	// The selected major alone only reaches the image, which keeps running the older cluster.
	for (const layers of [[], [stopped]]) {
		assert.deepEqual(selectedMajor([...layers, { postgresql: { majorVersion: 19 } }]), {
			upgrade: undefined,
			major: "19",
		});
	}
	for (const mode of ["copy", "link"]) {
		const { upgrade, major } = selectedMajor([
			stopped,
			{ postgresql: { majorVersion: 19, upgradeMode: mode } },
		]);
		assert.equal(major, "19");
		assert.deepEqual(get(upgrade, "command"), ["upgrade-cluster.sh"]);
		const value = (name: string) =>
			get(
				list(get(upgrade, "env")).find((entry) => get(entry, "name") === name),
				"value",
			);
		assert.equal(value("HEPHAESTUS_POSTGRES_MAJOR"), "19");
		assert.equal(value("HEPHAESTUS_POSTGRES_UPGRADE_MODE"), mode);
		assert.deepEqual(
			list(get(upgrade, "volumeMounts")).map((mount) => get(mount, "mountPath")),
			["/var/lib/postgresql", "/var/run/postgresql", "/tmp"],
		);
	}
	// The chart offers no return: it would start 18 with this release's image (docker/postgres/upgrade-cluster.sh).
	for (const value of [
		{ majorVersion: 17 },
		{ majorVersion: 19, upgradeMode: "swap" },
		{ majorVersion: 18, upgradeMode: "return" },
	]) {
		assert.equal(render([...layersFor("small"), stopped, { postgresql: value }]).ok, false);
	}
	// An upgrade mode that stays in the values stops the next apply that starts the writers.
	const started = render([
		...layersFor("small"),
		{ postgresql: { majorVersion: 19, upgradeMode: "link" } },
	]);
	assert.equal(started.ok, false);
	assert.match(started.stderr, /only in an apply with server\.stopped=true/u);
	for (const postgresql of [
		{ majorVersion: null, upgradeMode: "link" },
		{ majorVersion: 18, upgradeMode: "copy" },
	]) {
		const unselected = render([...layersFor("small"), stopped, { postgresql }]);
		assert.equal(unselected.ok, false);
		assert.match(unselected.stderr, /upgradeMode needs the major that it upgrades/u);
	}
	// pgBackRest reads the data directory of one major, so backups need the operator to name it.
	const s3 = { bucket: "hephaestus-backups", endpoint: "s3.example.com", region: "eu-central-1" };
	const backup = { clientTlsSecret: "hephaestus-postgresql-backup-tls", enabled: true, s3 };
	const unnamed = render([...layersFor("small"), { postgresql: { backup } }]);
	assert.equal(unnamed.ok, false);
	assert.match(unnamed.stderr, /postgresql\.backup\.enabled needs postgresql\.majorVersion/u);
	for (const major of [18, 19]) {
		const config = rendered([
			...layersFor("small"),
			{ postgresql: { backup, majorVersion: major } },
		]).find(
			(resource) =>
				kindOf(resource) === "ConfigMap" && componentOf(resource) === "postgresql-backup",
		);
		for (const file of ["server.conf", "client.conf"]) {
			assert.match(
				String(get(config, "data", file)),
				new RegExp(`^pg1-path=/var/lib/postgresql/${major}/docker$`, "mu"),
				file,
			);
		}
	}
});

await test("a restore stops PostgreSQL and the database roles, suspends the backups, and replays to the asked time", () => {
	const s3 = { bucket: "hephaestus-backups", endpoint: "s3.example.com", region: "eu-central-1" };
	const enabled = [
		...layersFor("small"),
		sandboxLayer,
		{
			postgresql: {
				majorVersion: 19,
				backup: { clientTlsSecret: "hephaestus-postgresql-backup-tls", enabled: true, s3 },
			},
		},
	];
	const time = "2026-10-24 19:25:31+00";
	const restoring = rendered([
		...enabled,
		{ postgresql: { backup: { readOnly: false, restore: { enabled: true, time } } } },
	]);
	for (const component of ["postgresql", "server"]) {
		assert.equal(get(workload(restoring, component), "spec", "replicas"), 0, component);
	}
	const jobs = restoring.filter((resource) =>
		["CronJob", "Job"].includes(String(kindOf(resource))),
	);
	// No stanza Job: it would reach a PostgreSQL that does not run.
	assert.deepEqual(
		jobs.map((resource) => `${String(kindOf(resource))}/${nameOf(resource)}`).toSorted(byCodePoint),
		[
			"CronJob/heph-postgresql-backup-diff",
			"CronJob/heph-postgresql-backup-full",
			"Job/heph-postgresql-backup-restore-1",
		],
	);
	for (const job of jobs.filter((resource) => kindOf(resource) === "CronJob")) {
		assert.equal(get(job, "spec", "suspend"), true, nameOf(job));
	}
	const restore = jobs.find((resource) => kindOf(resource) === "Job");
	const [entry] = list(get(podSpec(restore), "containers"));
	assert.equal(
		get(
			list(get(entry, "env")).find((variable) => get(variable, "name") === "RESTORE_TIME"),
			"value",
		),
		time,
	);
	// The restore Job alone mounts PostgreSQL's volume.
	assert.deepEqual(
		list(get(podSpec(restore), "volumes"))
			.map((volume) => get(volume, "persistentVolumeClaim", "claimName"))
			.filter((claim) => claim !== undefined),
		["data-heph-postgresql-0"],
	);

	// Ending the restore starts the release again with its backups.
	const running = rendered(enabled);
	for (const component of ["postgresql", "server"]) {
		assert.equal(get(workload(running, component), "spec", "replicas"), 1, component);
	}
	for (const job of running.filter((resource) => kindOf(resource) === "CronJob")) {
		assert.equal(get(job, "spec", "suspend"), false, nameOf(job));
	}
	assert.equal(named(running, "Job", "heph-postgresql-backup-restore-1"), false);
});

const backupJobs = (resources: Resource[]) =>
	resources
		.filter(
			(resource) =>
				["CronJob", "Job", "Role"].includes(String(kindOf(resource))) &&
				nameOf(resource).includes("backup"),
		)
		.map((resource) => `${String(kindOf(resource))}/${nameOf(resource)}`)
		.toSorted(byCodePoint);

const archiveSettings = (resources: Resource[]) =>
	list(get(podSpec(workload(resources, "postgresql")), "containers", 0, "args")).filter((arg) =>
		String(arg).startsWith("archive_"),
	);

await test("a restore drill on a clone reads the backups and writes nothing to their bucket", () => {
	const s3 = { bucket: "hephaestus-backups", endpoint: "s3.example.com", region: "eu-central-1" };
	const source = [
		...layersFor("small"),
		{
			postgresql: {
				majorVersion: 19,
				backup: { clientTlsSecret: "hephaestus-postgresql-backup-tls", enabled: true, s3 },
			},
		},
	];
	const drill = [...source, { postgresql: { backup: { readOnly: true } } }];

	// The clone restores from the repository: the restore Job alone, no stanza Job and no scheduled backups.
	const restoring = rendered([
		...drill,
		{ postgresql: { backup: { restore: { enabled: true } } } },
	]);
	assert.deepEqual(backupJobs(restoring), ["Job/heph-postgresql-backup-restore-1"]);

	// After the restore, PostgreSQL replays the WAL from the repository and pushes none to it.
	const clone = rendered(drill);
	assert.deepEqual(backupJobs(clone), []);
	assert.deepEqual(archiveSettings(clone), ["archive_mode=off"]);
	assert.ok(
		clone.some(
			(resource) =>
				kindOf(resource) === "ConfigMap" && componentOf(resource) === "postgresql-backup",
		),
		"archive-get reads the repository from this configuration",
	);
	const server = workload(clone, "server");
	assert.equal(envValue(server, "HEPHAESTUS_DATABASE_BACKUP_COVERAGE"), "NONE");
	// The privacy journal stays in the clone's database, never under the source's bucket.
	assert.equal(envValue(server, "HEPHAESTUS_PRIVACY_JOURNAL_BUCKET"), undefined);

	const notes = installNotes(drill);
	assert.ok(notes.includes("This release is the clone of a restore drill"), notes);
	assert.ok(notes.includes("HephaestusBackupNotConfigured"), notes);
	assert.ok(!notes.includes("WARNING: the bundled PostgreSQL has no backup."), notes);

	const externalDrill = [...drill, { postgresql: { backup: { externallyManaged: true } } }];
	const externalClone = rendered(externalDrill);
	assert.equal(
		envValue(workload(externalClone, "server"), "HEPHAESTUS_DATABASE_BACKUP_COVERAGE"),
		"EXTERNAL",
	);
	assert.deepEqual(backupJobs(externalClone), []);
	assert.deepEqual(archiveSettings(externalClone), ["archive_mode=off"]);
	const externalNotes = installNotes(externalDrill);
	assert.ok(externalNotes.includes("This release is the clone of a restore drill"), externalNotes);
	assert.ok(!externalNotes.includes("HephaestusBackupNotConfigured"), externalNotes);

	// The installation that owns the backups keeps writing to them.
	const live = rendered(source);
	assert.ok(archiveSettings(live).includes("archive_mode=on"));
	assert.equal(
		envValue(workload(live, "server"), "HEPHAESTUS_DATABASE_BACKUP_COVERAGE"),
		"SCHEDULED",
	);
	assert.equal(
		envValue(workload(live, "server"), "HEPHAESTUS_PRIVACY_JOURNAL_BUCKET"),
		"hephaestus-backups",
	);
});

await test("a restore states whether it runs on a clone, and a clone refuses a journal bucket", () => {
	const s3 = { bucket: "hephaestus-backups", endpoint: "s3.example.com", region: "eu-central-1" };
	const source = [
		...layersFor("small"),
		{
			postgresql: {
				majorVersion: 19,
				backup: { clientTlsSecret: "hephaestus-postgresql-backup-tls", enabled: true, s3 },
			},
		},
	];
	const unstated = render([...source, { postgresql: { backup: { restore: { enabled: true } } } }]);
	assert.equal(unstated.ok, false);
	assert.match(
		unstated.stderr,
		/postgresql\.backup\.restore\.enabled needs postgresql\.backup\.readOnly/u,
	);

	const journal = render([
		...source,
		{ postgresql: { backup: { readOnly: true } } },
		{ privacyJournal: { bucket: "hephaestus-journal" } },
	]);
	assert.equal(journal.ok, false);
	assert.match(journal.stderr, /clear privacyJournal\.bucket/u);

	const withoutBackups = render([
		...layersFor("small"),
		{ postgresql: { backup: { readOnly: true } } },
	]);
	assert.equal(withoutBackups.ok, false);
	assert.match(
		withoutBackups.stderr,
		/postgresql\.backup\.readOnly needs postgresql\.backup\.enabled/u,
	);
});

await test("the restore guide sets readOnly for a clone and clears it for the live installation", () => {
	const guide = readFileSync(path.join(chart, "../../../docs/admin/backup-restore.mdx"), "utf8");
	const section = (heading: string) => {
		const start = guide.indexOf(`### ${heading}`);
		assert.ok(start !== -1, heading);
		const end = guide.indexOf("\n### ", start + 1);
		return guide.slice(start, end === -1 ? undefined : end);
	};
	assert.match(section("Isolated restore drill"), /`postgresql\.backup\.readOnly: true`/u);
	assert.match(section("Recover the live installation"), /`postgresql\.backup\.readOnly: false`/u);
	const older = section("Drill with an older chart");
	assert.match(older, /independent copy of the pgBackRest repository/u);
	assert.match(older, /`privacyJournal.bucket`/u);
	assert.match(older, /omit `postgresql\.backup\.readOnly`/u);
});

await test("a private S3 CA reaches only Pods that use the backup bucket", () => {
	const s3 = {
		bucket: "hephaestus-backups",
		endpoint: "s3.internal",
		region: "local",
		privateCa: true,
	};
	const resources = rendered([
		...layersFor("small"),
		sandboxLayer,
		{
			postgresql: {
				majorVersion: 19,
				backup: { clientTlsSecret: "hephaestus-postgresql-backup-tls", enabled: true, s3 },
			},
		},
	]);
	const config = resources.find(
		(resource) => kindOf(resource) === "ConfigMap" && componentOf(resource) === "postgresql-backup",
	);
	for (const file of ["server.conf", "client.conf"]) {
		assert.match(
			String(get(config, "data", file)),
			/^repo1-storage-ca-file=\/etc\/hephaestus\/s3-ca\/s3-ca\.crt$/mu,
			file,
		);
	}
	const readers = [
		...workloads(resources).map((resource) => ({
			name: String(componentOf(resource)),
			spec: podSpec(resource),
		})),
		...resources
			.filter((resource) => kindOf(resource) === "CronJob")
			.map((resource) => ({
				name: nameOf(resource),
				spec: get(resource, "spec", "jobTemplate", "spec", "template", "spec"),
			})),
		...resources
			.filter((resource) => kindOf(resource) === "Job")
			.map((resource) => ({ name: nameOf(resource), spec: podSpec(resource) })),
	];
	assert.deepEqual(
		readers
			.filter((reader) => mountsS3Ca(reader.spec))
			.map((reader) => reader.name)
			.toSorted(byCodePoint),
		[
			"heph-postgresql-backup-diff",
			"heph-postgresql-backup-full",
			"heph-postgresql-backup-stanza-1",
			"postgresql",
			"server",
		],
	);
});

await test("a release that changes neither image restarts PostgreSQL, in every profile", () => {
	// A Pod template that names the release would roll both on every upgrade. The application roles
	// report the release they run, so their Pods carry it on purpose.
	const next = { release: { version: "v1.2.4", commit: "b".repeat(40) } };
	for (const name of profiles.filter((candidate) => bundled(candidate))) {
		for (const component of ["postgresql"]) {
			assert.deepEqual(
				podTemplate([...withSandboxes(name), next], component),
				podTemplate(withSandboxes(name), component),
				`${name} ${component}`,
			);
		}
	}
});

await test("every revision migrates the database once, in a Job that only reaches PostgreSQL", () => {
	const first = rendered([...layersFor("small"), sandboxLayer]);
	const migration = first.find(
		(resource) => kindOf(resource) === "Job" && componentOf(resource) === "migration",
	);
	assert.ok(migration, "one migration Job");
	assert.equal(nameOf(migration), "heph-migration-1");
	assert.equal(get(migration, "spec", "backoffLimit"), 0);
	const entry = container(migration);
	assert.equal(get(entry, "image"), get(container(workload(first, "server")), "image"));
	assert.equal(
		get(
			list(get(entry, "env")).find(
				(variable) => get(variable, "name") === "SPRING_PROFILES_ACTIVE",
			),
			"value",
		),
		"prod,migrate",
	);
	assert.deepEqual(
		list(get(entry, "env")).map((variable) => get(variable, "name")),
		[
			"APP_VERSION",
			"HEPHAESTUS_RELEASE_COMMIT",
			"DEPLOYMENT_ENVIRONMENT",
			"GITLAB_DEFAULT_SERVER_URL",
			"SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE",
			"SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE",
			"SPRING_PROFILES_ACTIVE",
			"DATABASE_URL",
			"DATABASE_USERNAME",
			"DATABASE_PASSWORD",
			// A change set can read values sealed before or during a system key rotation.
			"HEPHAESTUS_SECURITY_ENCRYPTION_KEY",
			"HEPHAESTUS_SECURITY_PRIOR_ENCRYPTION_KEY",
		],
	);
	const priorSystemKey = list(get(entry, "env")).find(
		(variable) => get(variable, "name") === "HEPHAESTUS_SECURITY_PRIOR_ENCRYPTION_KEY",
	);
	assert.equal(get(priorSystemKey, "valueFrom", "secretKeyRef", "optional"), true);
	// It starts once PostgreSQL accepts connections: on a first install, both start together.
	const [wait] = list(get(podSpec(migration), "initContainers"));
	const waitEnv = (name: string) =>
		list(get(wait, "env")).find((variable) => get(variable, "name") === name);
	assert.equal(get(waitEnv("DATABASE_HOST"), "value"), "heph-postgresql.hephaestus.svc");
	assert.equal(get(waitEnv("DATABASE_PORT"), "value"), "5432");
	// pg_isready runs as a user that the image's passwd does not name: without PGUSER it never dials.
	assert.equal(get(waitEnv("PGUSER"), "value"), "hephaestus_owner");
	assert.match(String(list(get(wait, "command")).at(-1)), /pg_isready/u);
	// No Helm hook: the Job is part of the release, so `--wait-for-jobs` waits for it.
	assert.equal(get(migration, "metadata", "annotations", "helm.sh/hook"), undefined);
	const policy = first.find(
		(resource) => kindOf(resource) === "NetworkPolicy" && nameOf(resource) === "heph-migration",
	);
	assert.deepEqual(get(policy, "spec", "policyTypes"), ["Ingress", "Egress"]);
	assert.equal(list(get(policy, "spec", "egress")).length, 1);
	assert.equal(get(policy, "spec", "egress", 0, "ports", 0, "port"), 5432);
	// The server waits for the schema; it does not migrate.
	assert.equal(envValue(workload(first, "server"), "SPRING_PROFILES_ACTIVE"), "prod");
	// A restore stops every database role, and nothing migrates the restored database.
	const restoring = rendered([
		...layersFor("small"),
		{
			postgresql: {
				majorVersion: 19,
				backup: {
					clientTlsSecret: "hephaestus-postgresql-backup-tls",
					enabled: true,
					s3: { bucket: "hephaestus-backups", endpoint: "s3.example.com", region: "eu-central-1" },
					readOnly: false,
					restore: { enabled: true },
				},
			},
		},
	]);
	assert.equal(
		restoring.some(
			(resource) => componentOf(resource) === "migration" && kindOf(resource) === "Job",
		),
		false,
	);
});

await test("PostgreSQL containers reserve their full memory limits in bundled profiles", () => {
	for (const name of ["small", "dev"] as const) {
		const backup = {
			enabled: true,
			clientTlsSecret: "backup-tls",
			s3: { bucket: "test-backups", endpoint: "s3.example.com", region: "eu-central-1" },
		};
		// With backups on, the server reads the backup CronJobs through the API that the operator states.
		const api = { networkPolicy: { kubernetesApi } };
		const resources = rendered([
			...layersFor(name),
			api,
			{ postgresql: { backup, majorVersion: 19 } },
		]);
		const restoring = rendered([
			...layersFor(name),
			api,
			{
				postgresql: {
					backup: { ...backup, readOnly: false, restore: { enabled: true } },
					majorVersion: 19,
				},
			},
		]);
		const stanza = resources.find(
			(resource) => kindOf(resource) === "Job" && nameOf(resource).includes("-stanza-"),
		);
		const scheduled = resources.find(
			(resource) => kindOf(resource) === "CronJob" && componentOf(resource) === "postgresql-backup",
		);
		const restore = restoring.find(
			(resource) => kindOf(resource) === "Job" && nameOf(resource).includes("-restore-"),
		);
		assert.ok(stanza && scheduled && restore, name);
		// PostgreSQL can answer long after the upgrade starts, while it rebuilds its indexes.
		assert.match(
			String(list(get(container(stanza), "command"))[2]),
			/^until pg_isready .*; do sleep 5; done; \{ pgbackrest --stanza=hephaestus stanza-create \|\| pgbackrest --stanza=hephaestus stanza-upgrade; \} && /u,
		);
		const specs = [
			podSpec(workload(resources, "postgresql")),
			podSpec(stanza),
			get(scheduled, "spec", "jobTemplate", "spec", "template", "spec"),
			podSpec(restore),
		];
		for (const spec of specs) {
			const entries = list(get(spec, "containers"));
			assert.ok(entries.length > 0);
			for (const entry of entries) {
				const limit = amount(get(entry, "resources", "limits", "memory"));
				assert.ok(limit > 0);
				assert.equal(
					amount(get(entry, "resources", "requests", "memory")),
					limit,
					`${name}: ${String(get(entry, "name"))}`,
				);
			}
		}
	}
});

await test("PostgreSQL has a lower kubelet OOM adjustment than review and conversation sandboxes", () => {
	// Kubelet's Burstable formula: kubernetes.io/docs/concepts/scheduling-eviction/node-pressure-eviction/.
	// Sandbox Pod totals bound each container request. Actual OOM scores also depend on process memory use.
	const nodeBytes = 16 * 2 ** 30;
	const adjustment = (requestBytes: number) =>
		Math.min(999, Math.max(2, 1000 - Math.floor((1000 * requestBytes) / nodeBytes)));
	const resources = rendered(layersFor("small"));
	const postgres = workload(resources, "postgresql");
	const limits = get(container(postgres), "resources", "limits");
	const requests = get(container(postgres), "resources", "requests");
	assert.ok(amount(get(requests, "cpu")) < amount(get(limits, "cpu")), "CPU remains burstable");
	const score = adjustment(amount(get(requests, "memory")));
	for (const sandbox of [sandboxPods.review, sandboxPods.conversation]) {
		assert.ok(
			score < adjustment(sandbox.gib * 2 ** 30),
			"database precedes sandbox in OOM protection",
		);
	}
});

await test("each database purpose logs in with its own role, and no Hephaestus process as the administrator", () => {
	const bundledRelease = rendered([...layersFor("small"), sandboxLayer]);
	for (const component of ["server"]) {
		const role = workload(bundledRelease, component);
		assert.equal(databaseUserOf(container(role)), "hephaestus_app", component);
		assert.deepEqual(
			get(env(role, "DATABASE_PASSWORD"), "valueFrom", "secretKeyRef", "key"),
			"DATABASE_APP_PASSWORD",
			component,
		);
		assert.ok(
			!secretKeysOf(container(role)).some((key) => key.startsWith("DATABASE_ADMIN_")),
			component,
		);
	}
	const migration = migrationJobOf(bundledRelease);
	assert.equal(databaseUserOf(container(migration)), "hephaestus_owner");
	assert.deepEqual(
		secretKeysOf(container(migration)).filter((key) => key.startsWith("DATABASE_")),
		["DATABASE_OWNER_PASSWORD"],
	);
	// Only the init container that sets up the roles holds the administrator's login.
	const roles = list(get(podSpec(migration), "initContainers")).find(
		(entry) => get(entry, "name") === "database-roles",
	);
	assert.notEqual(roles, undefined, "the database-roles init container");
	assert.deepEqual(secretKeysOf(roles), [
		"DATABASE_ADMIN_USERNAME",
		"DATABASE_ADMIN_PASSWORD",
		"DATABASE_OWNER_PASSWORD",
		"DATABASE_APP_PASSWORD",
	]);
	// It runs the chart's script from the ConfigMap, the same script that the integration tests run: its command
	// holds no SQL, which Kubernetes would rewrite.
	assert.deepEqual(get(roles, "command"), ["sh", `${databaseSetupDirectory}/database-roles.sh`]);
	assertDatabaseSetup(bundledRelease, migration, roles);
	const postgresql = workload(bundledRelease, "postgresql");
	assert.deepEqual(secretKeysOf(container(postgresql)), [
		"DATABASE_ADMIN_USERNAME",
		"DATABASE_ADMIN_PASSWORD",
	]);
	// An operator's PostgreSQL: the chart never holds its administrator's login.
	const externalMigration = migrationJobOf(rendered(layersFor("external")));
	assert.equal(
		list(get(podSpec(externalMigration), "initContainers")).some(
			(entry) => get(entry, "name") === "database-roles",
		),
		false,
	);
	assert.ok(
		!secretKeysOf(container(externalMigration)).some((key) => key.startsWith("DATABASE_ADMIN_")),
	);
});

await test("every role verifies an external PostgreSQL with the CA alone", () => {
	const resources = rendered(layersFor("external"));
	assert.equal(
		workloads(resources).some((resource) => componentOf(resource) === "postgresql"),
		false,
	);
	const url = `postgresql://${external.postgresql.external.host}:5432/hephaestus?${verifyFull}`;
	const role = workload(resources, "server");
	assert.equal(envValue(role, "DATABASE_URL"), url);
	assertCaOnly(role, "server");
});

await test("the database admits only the roles that hold its login", () => {
	const resources = rendered([...layersFor("small"), sandboxLayer]);
	// The database admits only the roles that hold its login.
	const database = resources.find(
		(resource) => kindOf(resource) === "NetworkPolicy" && nameOf(resource).endsWith("postgresql"),
	);
	assert.ok(database, "the PostgreSQL NetworkPolicy");
	const admitted = new Set(
		list(get(database, "spec", "ingress", 0, "from")).map((peer) =>
			get(peer, "podSelector", "matchLabels", "app.kubernetes.io/component"),
		),
	);
	assert.deepEqual(admitted, new Set(["server", "migration"]));
});

const counts = (resources: Resource[]) => [get(workload(resources, "server"), "spec", "replicas")];

await test("server.stopped stops the server and restores the release", () => {
	const enabled = [...layersFor("small"), sandboxLayer];
	const running = rendered(enabled);
	assert.deepEqual(counts(running), [1]);

	// Stopped: the objects stay, so the server keeps its Deployment, its policies and the sandbox namespace's.
	const stopped = rendered([...enabled, { server: { stopped: true } }]);
	assert.deepEqual(counts(stopped), [0]);
	assert.deepEqual(
		stopped.map((resource) => `${String(kindOf(resource))}/${nameOf(resource)}`),
		running.map((resource) => `${String(kindOf(resource))}/${nameOf(resource)}`),
	);
	assert.equal(get(workload(stopped, "server"), "spec", "strategy", "type"), "RollingUpdate");
	for (const component of ["postgresql"]) {
		assert.equal(get(workload(stopped, component), "spec", "replicas"), 1, component);
	}

	// Restoring the prior counts renders the release as it was.
	const restored = rendered([...enabled, { server: { replicas: 1 } }]);
	assert.deepEqual(restored, running);

	// Without sandboxes the chart writes nothing into the sandbox namespace.
	const disabled = rendered([...layersFor("small"), { sandbox: { enabled: false } }]);
	assert.equal(
		disabled.some((resource) => componentOf(resource) === "sandbox"),
		false,
	);
});

await test("a restore clone starts PostgreSQL alone before lockdown and migrations", () => {
	const resources = rendered([
		profile("small"),
		prepared,
		operator,
		reviews,
		{
			server: { stopped: true },
			migration: { enabled: false },
		},
	]);
	assert.equal(
		resources.some(
			(resource) => kindOf(resource) === "Job" && componentOf(resource) === "migration",
		),
		false,
	);
	assert.equal(
		get(
			resources.find(
				(resource) => kindOf(resource) === "StatefulSet" && componentOf(resource) === "postgresql",
			),
			"spec",
			"replicas",
		),
		1,
	);
	for (const component of ["server"]) {
		assert.equal(
			get(
				resources.find(
					(resource) => kindOf(resource) === "Deployment" && componentOf(resource) === component,
				),
				"spec",
				"replicas",
			),
			0,
		);
	}
});

await test("small PostgreSQL overrides the image calculator and gives each database role its own pool", () => {
	const resources = rendered([prepared, profile("small"), operator, reviews]);
	const postgres = workload(resources, "postgresql");
	const args = list(get(container(postgres), "args"));
	const settings = Object.fromEntries(
		args.flatMap((arg, index) => {
			if (args[index - 1] !== "-c" || typeof arg !== "string") {
				return [];
			}
			const equals = arg.indexOf("=");
			return [[arg.slice(0, equals), arg.slice(equals + 1)]];
		}),
	);
	assert.equal(get(container(postgres), "command"), undefined, "the image entrypoint still runs");
	assert.equal(settings.shared_buffers, "256MB");
	assert.equal(settings.work_mem, "2MB");
	assert.equal(settings.hash_mem_multiplier, "1");
	assert.equal(settings.max_connections, "120");
	assert.equal(settings.maintenance_work_mem, "64MB");
	assert.equal(settings.autovacuum_work_mem, "32MB");
	assert.equal(settings.autovacuum_max_workers, "3");
	assert.equal(settings.effective_cache_size, "1GB");
	assert.equal(settings.max_parallel_workers_per_gather, "0");
	assert.equal(settings.max_wal_size, "1GB");
	const migration = resources.find(
		(resource) => kindOf(resource) === "Job" && componentOf(resource) === "migration",
	);
	assert.ok(migration);
	for (const [role, maximum, minimum] of [
		[workload(resources, "server"), "42", "2"],
		[migration, "2", "1"],
	] as const) {
		assert.equal(envValue(role, "SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE"), maximum);
		assert.equal(envValue(role, "SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE"), minimum);
	}
});

const postgresqlSettings = (resources: Resource[]) => {
	const args = list(get(container(workload(resources, "postgresql")), "args"));
	return new Map(
		args.flatMap((arg, index) => {
			if (args[index - 1] !== "-c" || typeof arg !== "string") {
				return [];
			}
			const equals = arg.indexOf("=");
			return [[arg.slice(0, equals), arg.slice(equals + 1)] as const];
		}),
	);
};

await test("every profile's PostgreSQL runs without JIT, in the memory that docs/admin/sizing.mdx derives", () => {
	const sizing = readFileSync(new URL("../docs/admin/sizing.mdx", import.meta.url), "utf8");
	const documented = (label: string) => {
		const mib = new RegExp(`^\\| ${label} \\| (?<mib>\\d+) MiB \\|`, "mu").exec(sizing)?.groups
			?.mib;
		assert.ok(mib !== undefined, `docs/admin/sizing.mdx states "${label}" in MiB`);
		return Number(mib);
	};
	const connectionMi = documented("Private memory of each connection");
	const processesMi = documented("Postmaster and background processes");
	// The page states the formula that this test computes, constant for constant.
	for (const line of [
		"shared memory   = shared_buffers + shared_buffers / 16 + 20 MiB + max_connections / 16 MiB",
		`each connection = ${connectionMi} MiB + shared_buffers / 512 + work_mem × hash_mem_multiplier`,
		"maintenance     = maintenance_work_mem + autovacuum_max_workers × autovacuum_work_mem",
		`processes       = ${processesMi} MiB`,
		"The chart rounds each part up to a whole MiB.",
		"it also adds 8 parallel workers as connections",
	]) {
		assert.ok(sizing.includes(line), `docs/admin/sizing.mdx states: ${line}`);
	}
	for (const name of profiles.filter((candidate) => candidate !== "external")) {
		const resources = rendered(layersFor(name));
		const settings = postgresqlSettings(resources);
		const setting = (key: string) => {
			const value = settings.get(key);
			assert.ok(value !== undefined, `${name}: ${key}`);
			return value;
		};
		const mib = (key: string) => {
			const { count, unit } = /^(?<count>\d+)(?<unit>kB|MB|GB)$/u.exec(setting(key))?.groups ?? {};
			assert.ok(count !== undefined && unit !== undefined, `${name}: ${key} in kB, MB or GB`);
			const perMib: Record<string, number> = { GB: 1024, MB: 1, kB: 1 / 1024 };
			return Math.ceil(Number(count) * (perMib[unit] ?? Number.NaN));
		};
		assert.equal(setting("jit"), "off", name);
		const connections = Number(setting("max_connections"));
		const parallelWorkers = Number(setting("max_parallel_workers_per_gather")) > 0 ? 8 : 0;
		const sharedBuffers = mib("shared_buffers");
		const shared = sharedBuffers + Math.ceil(sharedBuffers / 16) + 20 + Math.ceil(connections / 16);
		const perConnection =
			connectionMi +
			Math.ceil(sharedBuffers / 512) +
			Math.ceil(mib("work_mem") * Number(setting("hash_mem_multiplier")));
		const maintenance =
			mib("maintenance_work_mem") +
			Number(setting("autovacuum_max_workers")) * mib("autovacuum_work_mem");
		const required =
			shared + (connections + parallelWorkers) * perConnection + maintenance + processesMi;
		const memory = `${required}Mi`;
		const database = container(workload(resources, "postgresql"));
		assert.equal(get(database, "resources", "limits", "memory"), memory, name);
		assert.equal(get(database, "resources", "requests", "memory"), memory, name);
		assert.ok(
			sizing.includes(`| \`${name}\` | ${connections} | ${memory.replace("Mi", " MiB")} |`),
			`docs/admin/sizing.mdx gives ${name}: ${connections} connections, ${memory}`,
		);
	}
});

await test("PostgreSQL refuses a memory limit below its derived size, a request above it, and a missing memory setting", () => {
	const layers = layersFor("small");
	const derived = Number(
		String(
			get(container(workload(rendered(layers), "postgresql")), "resources", "limits", "memory"),
		).replace("Mi", ""),
	);
	const limited = (memory: string) =>
		render([...layers, { postgresql: { resources: { limits: { memory } } } }]);
	const short = limited(`${derived - 128}Mi`);
	assert.equal(short.ok, false);
	assert.match(
		short.stderr,
		/postgresql\.resources\.limits\.memory .* needs at least \d+Mi: shared memory=.*processes=/u,
	);
	const roomy = rendered([...layers, { postgresql: { resources: { limits: { memory: "4Gi" } } } }]);
	const database = container(workload(roomy, "postgresql"));
	assert.equal(get(database, "resources", "limits", "memory"), "4Gi");
	assert.equal(get(database, "resources", "requests", "memory"), "4Gi", "auto follows the limit");
	const overRequested = render([
		...layers,
		{ postgresql: { resources: { requests: { memory: `${derived + 128}Mi` } } } },
	]);
	assert.equal(overRequested.ok, false);
	assert.match(
		overRequested.stderr,
		/postgresql\.resources\.requests\.memory .* is above the memory limit/u,
	);
	// Equal decimal quantities are equal: only a larger request fails.
	const decimal = rendered([
		...layers,
		{ postgresql: { resources: { requests: { memory: "5G" }, limits: { memory: "5G" } } } },
	]);
	assert.equal(
		get(container(workload(decimal, "postgresql")), "resources", "requests", "memory"),
		"5G",
	);
	const missing = render([...layers, { postgresql: { parameters: { work_mem: null } } }]);
	assert.equal(missing.ok, false);
	assert.match(missing.stderr, /postgresql\.parameters\.work_mem is required/u);
});

await test("a restore that stops the servers keeps max_connections; a count of 0 needs the pin", () => {
	const base = [prepared, operator, reviews, { sandbox: { enabled: true } }];
	const source = maxConnections(base);
	assert.ok(typeof source === "string");
	const stopped = { migration: { enabled: false }, server: { stopped: true } };
	assert.equal(maxConnections([...base, stopped]), source);
	// A chart without server.stopped, or a replacement host, stops the servers with a count of 0.
	const paused = {
		migration: { enabled: false },
		server: { replicas: 0 },
	};
	assert.equal(maxConnections([...base, paused]), "max_connections=120");
	const preserved = {
		postgresql: {
			parameters: { max_connections: Number(source.slice("max_connections=".length)) },
		},
	};
	assert.equal(maxConnections([...base, paused, preserved]), source);
	assert.equal(maxConnections([...base, preserved]), source);
});

await test("the database budget holds the runtime pools, rollout, listeners and reserves", () => {
	const base = [
		...layersFor("small"),
		{
			postgresql: {
				metrics: { enabled: true },
				majorVersion: 19,
				backup: {
					enabled: true,
					clientTlsSecret: "backup-tls",
					s3: { bucket: "backups", endpoint: "s3.example.com", region: "eu" },
				},
			},
		},
	];

	const loads = javaCapacityConstant(
		"mentor/conversation/sandbox/TurnContextLoads.java",
		"LOADS_AT_ONCE",
	);
	const permits = javaCapacityConstant(
		"workflows/proxy/LlmCallPermits.java",
		"MAINTENANCE_THREADS",
	);
	const monitorSql = readFileSync(path.join(chart, "files/database-monitor.sql"), "utf8");
	const monitorLimit = /CONNECTION LIMIT (?<count>\d+)/u.exec(monitorSql)?.groups?.count;
	assert.ok(monitorLimit !== undefined, "the exporter must have a cluster-wide connection bound");
	const monitor = Number(monitorLimit);
	const defaults = [prepared, operator, reviews, { sandbox: { enabled: true } }];
	for (const { layers, expectedPool, expectedRequired, expectedMaximum } of [
		{ layers: base, expectedPool: 42, expectedRequired: 110, expectedMaximum: 120 },
		{
			layers: [...base, { server: { inboxClaimers: 12 } }],
			expectedPool: 46,
			expectedRequired: 118,
			expectedMaximum: 120,
		},
		{
			layers: [
				...base,
				{
					// The connection budget, not the node fit: a budget that holds eight reviews.
					sandbox: { reviewMemory: memoryFor(8), budget: { cpu: "8", memory: "32Gi" } },
					// Eight reviews and two conversation loads fit small's 20Gi Git cache at 1Gi each.
					server: { gitCache: { snapshotLimit: "1Gi" } },
				},
			],
			expectedPool: 51,
			expectedRequired: 128,
			expectedMaximum: 140,
		},
		{
			layers: [
				...base,
				{ server: { replicas: 2 }, sandbox: { budget: { cpu: "8", memory: "32Gi" } } },
			],
			expectedPool: 42,
			expectedRequired: 204,
			expectedMaximum: 220,
		},
		{ layers: defaults, expectedPool: 48, expectedRequired: 228, expectedMaximum: 240 },
	]) {
		const result = render(layers);
		assert.ok(result.ok, result.stderr);
		const { resources } = result;
		const server = workload(resources, "server");
		const pool = Number(envValue(server, "SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE"));
		const handlers = Number(envValue(server, "HEPHAESTUS_CONNECTIONS_INBOX_CONCURRENCY"));
		const captures = Number(envValue(server, "SANDBOX_MAX_CONCURRENT"));
		const boot = 1;
		const bounded = handlers + 3 * captures + 2 * loads + permits + boot;
		const syncReserve = 4 * 2;
		const httpReserve = 4;
		assert.equal(
			pool,
			bounded + syncReserve + httpReserve,
			"the pool follows the actual runtime caps and reserve",
		);
		const migration = resources.find(
			(resource) => kindOf(resource) === "Job" && componentOf(resource) === "migration",
		);
		assert.ok(migration);
		const peakServers = 2 * Number(get(server, "spec", "replicas"));
		const backupSessions = 2;
		const probeAndSetupSessions = 3;
		const ordinary =
			peakServers * (pool + 5) +
			Number(envValue(migration, "SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE")) +
			monitor +
			backupSessions +
			probeAndSetupSessions;
		const postgres = workload(resources, "postgresql");
		const database = containers(postgres).find((entry) => get(entry, "name") === "postgresql");
		assert.ok(isRecord(database));
		const args = list(get(database, "args"));
		const setting = (name: string) => {
			const value = args.findLast((arg) => typeof arg === "string" && arg.startsWith(`${name}=`));
			assert.equal(typeof value, "string", name);
			return Number(String(value).slice(name.length + 1));
		};
		const maximum = setting("max_connections");
		const reserved = setting("superuser_reserved_connections");
		const margin = 4;
		assert.equal(pool, expectedPool);
		assert.equal(ordinary + reserved + margin, expectedRequired);
		assert.ok(pool >= bounded, "the declared holders fit before reserve");
		assert.ok(
			ordinary <= maximum - reserved - margin,
			`${ordinary} ordinary clients leave reserved slots and margin`,
		);
		assert.equal(maximum, expectedMaximum);
		const tooSmall = render([
			...layers,
			{ postgresql: { parameters: { max_connections: ordinary + reserved + margin - 1 } } },
		]);
		assert.equal(tooSmall.ok, false);
		assert.match(tooSmall.stderr, /max_connections needs at least.*exporter=.*operator margin=/u);
		const shortPool = render([
			...layers,
			{ server: { databasePool: { maximumPoolSize: pool - 1 } } },
		]);
		assert.equal(shortPool.ok, false);
		assert.match(shortPool.stderr, /maximumPoolSize=.*needs at least/u);
	}
	// Explicit limits remain operator values after the complete rollout budget is checked.
	assert.equal(
		maxConnections([...defaults, { server: { databasePool: { maximumPoolSize: 200 } } }]),
		"max_connections=840",
	);
	assert.equal(
		maxConnections([...defaults, { postgresql: { parameters: { max_connections: 250 } } }]),
		"max_connections=250",
	);
});

await test("database pool and PostgreSQL settings reject invalid operator values", () => {
	for (const layer of [
		{ server: { databasePool: { maximumPoolSize: 1, minimumIdle: 2 } } },
		{ migration: { databasePool: { maximumPoolSize: 0 } } },
		{ postgresql: { parameters: { max_connections: "80" } } },
		{ postgresql: { parameters: { work_mem: "unbounded" } } },
		{ postgresql: { parameters: { fsync: "off" } } },
	]) {
		assert.equal(render([prepared, profile("small"), operator, reviews, layer]).ok, false);
	}
});

await test("every resident small-profile PostgreSQL container reserves its full memory ceiling", () => {
	const resources = rendered([
		...layersFor("small"),
		{
			postgresql: {
				majorVersion: 19,
				backup: {
					clientTlsSecret: "hephaestus-postgresql-backup-tls",
					enabled: true,
					s3: { bucket: "hephaestus-backups", endpoint: "s3.example.com", region: "eu-central-1" },
				},
			},
		},
	]);
	const postgres = workload(resources, "postgresql");
	const postgresContainers = list(get(podSpec(postgres), "containers"));
	assert.equal(postgresContainers.length, 2);
	for (const resident of postgresContainers) {
		assert.equal(
			get(resident, "resources", "requests", "memory"),
			get(resident, "resources", "limits", "memory"),
			String(get(resident, "name")),
		);
	}
});

await test("an install warns when the bundled PostgreSQL has no backup, and only then", () => {
	const warning = "WARNING: the bundled PostgreSQL has no backup.";
	const backupDocs = "https://docs.hephaestus.build/admin/backup-restore#back-up-the-database";
	const unprotected = installNotes(layersFor("small"));
	assert.ok(unprotected.includes(warning), unprotected);
	assert.ok(unprotected.includes(backupDocs), unprotected);

	const s3 = { bucket: "hephaestus-backups", endpoint: "s3.example.com", region: "eu-central-1" };
	const backedUp = installNotes([
		...layersFor("small"),
		{
			postgresql: {
				majorVersion: 19,
				backup: { clientTlsSecret: "hephaestus-postgresql-backup-tls", enabled: true, s3 },
			},
		},
	]);
	assert.ok(!backedUp.includes(warning), backedUp);
	// An external database is backed up where it runs, which the chart cannot see.
	assert.ok(!installNotes(layersFor("external")).includes(warning));
	const externallyManaged = { postgresql: { backup: { externallyManaged: true } } };
	assert.ok(!installNotes([...layersFor("small"), externallyManaged]).includes(warning));
});

const backupCoverage = (layers: Layer[]) =>
	envValue(workload(rendered(layers), "server"), "HEPHAESTUS_DATABASE_BACKUP_COVERAGE");

await test("the server reports who backs up the database, for the alert on a database with no backup", () => {
	assert.equal(backupCoverage(layersFor("small")), "NONE");
	assert.equal(backupCoverage([...layersFor("small"), backupsOn]), "SCHEDULED");
	assert.equal(
		backupCoverage([
			...layersFor("small"),
			{ postgresql: { backup: { externallyManaged: true } } },
		]),
		"EXTERNAL",
	);
	assert.equal(backupCoverage(layersFor("external")), "EXTERNAL");
});

await test("privacy journal retention waits for a backup report when backups exist", () => {
	const name = "HEPHAESTUS_PRIVACY_JOURNAL_BACKUPS_ENABLED";
	assert.equal(envValue(workload(rendered(layersFor("small")), "server"), name), "true");
	const noBackups = rendered([
		...layersFor("small"),
		{ privacyJournal: { backupsEnabled: false } },
	]);
	assert.equal(envValue(workload(noBackups, "server"), name), "false");
	assert.equal(envValue(workload(rendered(layersFor("external")), "server"), name), "true");
	const backups = rendered([...layersFor("small"), backupsOn]);
	assert.equal(envValue(workload(backups, "server"), name), "true");
	assert.equal(
		envValue(workload(backups, "server"), "DATABASE_BACKUP_REPORTER_PASSWORD"),
		undefined,
	);
	assert.equal(
		render([...layersFor("small"), backupsOn, { privacyJournal: { backupsEnabled: false } }]).ok,
		false,
	);
});

const postgresqlResources = (resources: Resource[]) =>
	resources.filter((resource) => componentOf(resource) === "postgresql");

await test("server.stopped stops the servers and changes no PostgreSQL value, at any replica count", () => {
	// The small profile's sandbox budget holds one server; dev holds more.
	for (const [name, replicaCounts] of [
		["small", [1]],
		["dev", [1, 2, 3]],
	] as const) {
		for (const replicas of replicaCounts) {
			const running = rendered([...layersFor(name), { server: { replicas } }]);
			const stopped = rendered([...layersFor(name), { server: { replicas, stopped: true } }]);
			assert.equal(get(workload(stopped, "server"), "spec", "replicas"), 0, `${name} ${replicas}`);
			assert.equal(
				get(workload(running, "server"), "spec", "replicas"),
				replicas,
				`${name} ${replicas}`,
			);
			assert.ok(postgresqlResources(running).length > 0);
			assert.deepEqual(
				postgresqlResources(stopped),
				postgresqlResources(running),
				`${name} ${replicas}`,
			);
		}
	}
});

/** What the server can reach of the Kubernetes API: its token, its egress to the API, and its RBAC rules. */
const serverApiAccess = (resources: Resource[]) => {
	const server = workload(resources, "server");
	const serverAccount = String(get(podSpec(server), "serviceAccountName"));
	const policy = resources.find(
		(resource) => kindOf(resource) === "NetworkPolicy" && nameOf(resource) === nameOf(server),
	);
	const apiEgress = list(get(policy, "spec", "egress")).some((rule) =>
		list(get(rule, "to")).some((peer) => get(peer, "ipBlock", "cidr") === kubernetesApi.cidr),
	);
	const boundRoles = new Set(
		resources
			.filter(
				(resource) =>
					kindOf(resource) === "RoleBinding" &&
					list(get(resource, "subjects")).some((subject) => get(subject, "name") === serverAccount),
			)
			.map((binding) => String(get(binding, "roleRef", "name"))),
	);
	const rules = resources
		.filter((resource) => kindOf(resource) === "Role" && boundRoles.has(nameOf(resource)))
		.flatMap((role) => list(get(role, "rules")));
	return {
		token: get(podSpec(server), "automountServiceAccountToken"),
		apiEgress,
		cronJobs: envValue(server, "HEPHAESTUS_DATABASE_BACKUP_CRONJOBS"),
		namespace: envValue(server, "HEPHAESTUS_DATABASE_BACKUP_NAMESPACE"),
		rules,
	};
};

await test("with backups on, the server may get exactly the two backup CronJobs, and nothing else of the release namespace", () => {
	const resources = rendered([...layersFor("small"), backupsOn]);
	const cronJobs = resources
		.filter(
			(resource) => kindOf(resource) === "CronJob" && componentOf(resource) === "postgresql-backup",
		)
		.map(nameOf)
		.toSorted();
	assert.equal(cronJobs.length, 2);
	const reader = resources.find(
		(resource) => kindOf(resource) === "Role" && nameOf(resource).endsWith("-backup-reader"),
	);
	assert.ok(reader, "the backup reader Role");
	// The exact rules: widening a verb, a resource or the names fails here.
	assert.deepEqual(get(reader, "rules"), [
		{
			apiGroups: ["batch"],
			resources: ["cronjobs"],
			resourceNames: [...cronJobs].toSorted((left, right) => right.localeCompare(left)),
			verbs: ["get"],
		},
	]);
	const access = serverApiAccess(resources);
	assert.equal(access.token, true);
	assert.equal(access.apiEgress, true);
	assert.deepEqual(String(access.cronJobs).split(",").toSorted(), cronJobs);
	assert.equal(
		access.namespace,
		get(workload(resources, "server"), "metadata", "namespace") ?? "hephaestus",
	);
});

/** Rules as comparable text, in a fixed order. */
const sorted = (rules: unknown[]) =>
	rules.map((rule) => JSON.stringify(rule)).toSorted(byCodePoint);

await test("the server has the Kubernetes API only for the sandboxes, the backups or its rollout, and no backup access without backups", () => {
	const rollout = [
		{ apiGroups: [""], resources: ["pods"], verbs: ["get"] },
		{ apiGroups: ["apps"], resources: ["replicasets"], verbs: ["get"] },
	];
	// Without sandboxes, backups or a stated API endpoint: no token, no API egress, no Role, no backup schedules.
	// Release history then records each server start, so it needs no API (docs/admin/instance-admin.mdx).
	const neither = serverApiAccess(rendered(layersFor("dev")));
	assert.deepEqual(neither, {
		token: false,
		apiEgress: false,
		cronJobs: undefined,
		namespace: undefined,
		rules: [],
	});
	// The API endpoint alone: the token, the egress and the rollout reader only.
	const endpointOnly = serverApiAccess(
		rendered([...layersFor("dev"), { networkPolicy: { kubernetesApi } }]),
	);
	assert.equal(endpointOnly.token, true);
	assert.equal(endpointOnly.apiEgress, true);
	assert.equal(endpointOnly.cronJobs, undefined);
	assert.deepEqual(sorted(endpointOnly.rules), sorted(rollout));
	// Backups: the backup reader, and the rollout reader that every server with the API holds.
	const backupsOnly = serverApiAccess(
		rendered([...layersFor("dev"), backupsOn, { networkPolicy: { kubernetesApi } }]),
	);
	assert.equal(backupsOnly.token, true);
	assert.equal(backupsOnly.apiEgress, true);
	assert.deepEqual(
		backupsOnly.rules.map((rule) => JSON.stringify(get(rule, "resources"))).toSorted(byCodePoint),
		['["cronjobs"]', '["pods"]', '["replicasets"]'],
	);
	// Sandboxes alone: their own Role and the rollout reader, and no backup reader or backup schedules.
	const sandboxesOnly = serverApiAccess(rendered(layersFor("small")));
	assert.equal(sandboxesOnly.token, true);
	assert.equal(sandboxesOnly.apiEgress, true);
	assert.equal(sandboxesOnly.cronJobs, undefined);
	for (const rule of sorted(rollout)) {
		assert.ok(sorted(sandboxesOnly.rules).includes(rule), rule);
	}
	assert.ok(!sandboxesOnly.rules.some((rule) => list(get(rule, "resources")).includes("cronjobs")));
	// Backups need the API endpoint that the network plugin sees.
	const unstated = render([...layersFor("dev"), backupsOn]);
	assert.equal(unstated.ok, false);
	assert.match(unstated.stderr, /networkPolicy\.kubernetesApi\.cidr is required/u);
});

await test("only a configured privacy journal adds bucket egress and its private CA to the server", () => {
	const cidr = "10.33.64.10/32";
	for (const enabled of [false, true]) {
		const resources = rendered([
			...layersFor("external"),
			{
				privacyJournal: {
					bucket: enabled ? "journal-bucket" : "",
					endpoint: "archive.example.test",
					uriStyle: "path",
					cidr,
					port: 9443,
					privateCa: "journal-ca",
					credentialSecret: "journal-credential",
				},
			},
		]);
		const server = workload(resources, "server");
		assert.equal(
			envValue(server, "HEPHAESTUS_PRIVACY_JOURNAL_BUCKET"),
			enabled ? "journal-bucket" : undefined,
		);
		assert.equal(
			envValue(server, "HEPHAESTUS_PRIVACY_JOURNAL_ENDPOINT"),
			enabled ? "https://archive.example.test:9443" : undefined,
		);
		assert.equal(
			envValue(server, "HEPHAESTUS_PRIVACY_JOURNAL_PATH_STYLE"),
			enabled ? "true" : undefined,
		);
		const ca = list(get(podSpec(server), "volumes")).find(
			(volume) => get(volume, "name") === "journal-s3-ca",
		);
		assert.equal(get(ca, "secret", "secretName"), enabled ? "journal-ca" : undefined);
		assert.equal(
			list(get(container(server), "volumeMounts")).some(
				(mount) => get(mount, "name") === "journal-s3-ca" && get(mount, "readOnly") === true,
			),
			enabled,
		);
		const policy = resources.find(
			(resource) => kindOf(resource) === "NetworkPolicy" && nameOf(resource) === nameOf(server),
		);
		assert.ok(policy);
		assert.equal(
			list(get(policy, "spec", "egress")).some(
				(rule) =>
					list(get(rule, "to")).some((peer) => get(peer, "ipBlock", "cidr") === cidr) &&
					list(get(rule, "ports")).some((port) => get(port, "port") === 9443),
			),
			enabled,
		);
	}
});

await test("the journal uses the backup bucket with its own credential by default", () => {
	const resources = rendered([...layersFor("small"), backupsOn]);
	const server = workload(resources, "server");
	assert.equal(envValue(server, "HEPHAESTUS_PRIVACY_JOURNAL_BUCKET"), "hephaestus-backups");
	assert.equal(envValue(server, "HEPHAESTUS_PRIVACY_JOURNAL_PREFIX"), "privacy-journal/");
	const key = env(server, "HEPHAESTUS_PRIVACY_JOURNAL_ACCESS_KEY_ID");
	assert.match(String(get(key, "valueFrom", "secretKeyRef", "name")), /-journal-s3$/u);
});
