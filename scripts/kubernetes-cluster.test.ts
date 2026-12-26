import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, statSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

import { parseAllDocuments } from "yaml";

import {
	restoreFailures,
	soleManager,
	apiEndpoint,
	applicationSecret,
	chartImagesFrom,
	clusterState,
	DEV_CLUSTER,
	DEV_HOST,
	DEV_MEMORY,
	devProblems,
	devClusterArguments,
	devSignIn,
	devSummary,
	drillLayer,
	forwardedPort,
	gatewayApi,
	heldChecks,
	trustSteps,
	mergeSecret,
	NAMESPACE,
	operatorValues,
	RELEASE,
	restartedPods,
	SANDBOXES,
	signInPod,
	statefulPods,
	outcomeChecks,
	turnOutcome,
	turnState,
	anchorChecks,
	type Copies,
	fencedChecks,
	choiceChecks,
	deletionChecks,
	leaveChecks,
	removedTurn,
	seenResult,
	useKubectl,
	verify,
	scriptChecks,
	slackWriteChecks,
	SLACK_API_BASE,
	SLACK_API_BASE_ENV,
	slackFakeChecks,
	evidenceChecks,
	journeyEnv,
	imageIds,
	liveChecks,
	livePass,
	sameImageChecks,
	readLiveKey,
} from "./kubernetes-cluster.ts";
import { asArray, asRecord, isRecord } from "./lib/json.ts";
import {
	awaitSlackReply,
	slackFailureEvidence,
	receivedCalls,
	type ReceivedCall,
	slackDeliveryFailure,
	type SlackTurnState,
	slackTurnState,
	type SlackWatch,
} from "./lib/slack-turn.ts";

const chart = fileURLToPath(new URL("../deploy/chart/hephaestus/", import.meta.url));
const digest = (character: string) => `sha256:${character.repeat(64)}`;
const resolved = ["server", "agent", "postgres"].map((image, index) => ({
	image,
	repository: `ghcr.io/hephaestus-build/${image}`,
	indexDigest: digest(String(index)),
}));
const upstream = [
	{
		name: "victoria-metrics",
		repository: "docker.io/victoriametrics/victoria-metrics",
		digest: digest("f"),
	},
	{ name: "vmalert", repository: "docker.io/victoriametrics/vmalert", digest: digest("9") },
	{ name: "alertmanager", repository: "docker.io/prom/alertmanager", digest: digest("8") },
	{
		name: "postgres-exporter",
		repository: "docker.io/prometheuscommunity/postgres-exporter",
		digest: digest("7"),
	},
	{ name: "alpine", repository: "docker.io/library/alpine", digest: digest("a") },
];
const images = chartImagesFrom(resolved, upstream);

await test("the chart's images come from the resolved first-party images and the upstream pins", () => {
	assert.deepEqual(images, {
		agent: `ghcr.io/hephaestus-build/agent@${digest("1")}`,
		alertmanager: `docker.io/prom/alertmanager@${digest("8")}`,
		server: `ghcr.io/hephaestus-build/server@${digest("0")}`,
		postgres: `ghcr.io/hephaestus-build/postgres@${digest("2")}`,
		"postgres-exporter": `docker.io/prometheuscommunity/postgres-exporter@${digest("7")}`,
		"victoria-metrics": `docker.io/victoriametrics/victoria-metrics@${digest("f")}`,
		vmalert: `docker.io/victoriametrics/vmalert@${digest("9")}`,
	});
	assert.throws(() => chartImagesFrom(resolved.slice(1), upstream), /no image for server/u);
});

await test("the API endpoint is the address and port of the kubernetes Service's endpoint", () => {
	const slices = {
		items: [{ endpoints: [{ addresses: ["172.18.0.3"] }], ports: [{ name: "https", port: 6443 }] }],
	};
	assert.deepEqual(apiEndpoint(slices), { address: "172.18.0.3", port: 6443 });
	assert.throws(() => apiEndpoint({ items: [] }), /no EndpointSlice/u);
});

await test("the generated Secret holds every key that the chart reads", () => {
	const first = applicationSecret();
	for (const key of [
		"DATABASE_ADMIN_USERNAME",
		"DATABASE_ADMIN_PASSWORD",
		"DATABASE_OWNER_PASSWORD",
		"DATABASE_APP_PASSWORD",
		"HEPHAESTUS_SECURITY_ENCRYPTION_KEY",
		"HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY",
		"HEPHAESTUS_AUTH_STATE_COOKIE_KEY",
		"GITHUB_WEBHOOK_SECRET",
		"HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY",
		"HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY",
	]) {
		assert.ok((first[key] ?? "").length > 0, key);
	}
});

await test("a second run keeps every value of the Secret and adds only the keys it lacks", () => {
	const first = mergeSecret({}, applicationSecret());
	assert.deepEqual(first.added.toSorted(), Object.keys(applicationSecret()).toSorted());
	const second = mergeSecret(first.data, applicationSecret());
	assert.deepEqual(second, { data: first.data, added: [] });
	// A cluster from before a key existed, with a value that the generator does not make.
	const { HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY: _missing, ...older } = first.data;
	const third = mergeSecret({ ...older, GITHUB_OAUTH_CLIENT_SECRET: "kept" }, applicationSecret());
	assert.deepEqual(third.added, ["HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY"]);
	assert.equal(third.data.DATABASE_APP_PASSWORD, first.data.DATABASE_APP_PASSWORD);
	assert.equal(third.data.GITHUB_OAUTH_CLIENT_SECRET, "kept");
	assert.ok((third.data.HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY ?? "").length > 0);
});

/** `helm template` of the dev profile with the values that `prepare` writes. */
function render(values: object) {
	const directory = mkdtempSync(path.join(tmpdir(), "hephaestus-cluster-"));
	try {
		const file = path.join(directory, "values.yaml");
		writeFileSync(file, JSON.stringify(values));
		const result = spawnSync(
			"helm",
			[
				"template",
				RELEASE,
				chart,
				"--namespace",
				NAMESPACE,
				"--values",
				path.join(chart, "profiles", "dev.yaml"),
				"--values",
				file,
			],
			{ encoding: "utf8", timeout: 30_000 },
		);
		assert.equal(result.status, 0, result.stderr);
		return parseAllDocuments(result.stdout)
			.map((document) => document.toJS() as unknown)
			.filter(isRecord);
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
}

/** `helm template` of the dev profile with the prepared values, then each of `layers`. */
function renderLayers(values: object, layers: readonly string[]) {
	const directory = mkdtempSync(path.join(tmpdir(), "hephaestus-cluster-"));
	try {
		const file = path.join(directory, "values.yaml");
		writeFileSync(file, JSON.stringify(values));
		const result = spawnSync(
			"helm",
			[
				"template",
				RELEASE,
				chart,
				"--namespace",
				NAMESPACE,
				"--values",
				path.join(chart, "profiles", "dev.yaml"),
				"--values",
				file,
				...layers,
			],
			{ encoding: "utf8", timeout: 30_000 },
		);
		return {
			status: result.status,
			stderr: result.stderr,
			documents: parseAllDocuments(result.stdout)
				.map((document) => document.toJS() as unknown)
				.filter(isRecord),
		};
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
}

function serverEnv(documents: readonly Record<string, unknown>[], name: string): string {
	const server = documents.find(
		(resource) =>
			resource.kind === "Deployment" &&
			isRecord(resource.metadata) &&
			resource.metadata.name === `${RELEASE}-server`,
	);
	const text = JSON.stringify(server);
	const match = new RegExp(`"name":"${name}","value":"(?<value>[^"]*)"`, "u").exec(text);
	assert.ok(match?.groups?.value !== undefined, name);
	return match.groups.value;
}

function postgresSetting(documents: readonly Record<string, unknown>[], name: string): number {
	const text = JSON.stringify(
		documents.find(
			(resource) =>
				resource.kind === "StatefulSet" &&
				isRecord(resource.metadata) &&
				resource.metadata.name === `${RELEASE}-postgresql`,
		),
	);
	const values = [...text.matchAll(new RegExp(`"${name}=(\\d+)"`, "gu"))].map((match) =>
		Number(match[1]),
	);
	assert.ok(values.length > 0, name);
	return values.at(-1) ?? Number.NaN;
}

await test("a backup drill install keeps the installed release's capacity and the pinned max_connections", async () => {
	const prepared = operatorValues({
		images,
		commit: "c".repeat(40),
		api: { address: "172.18.0.3", port: 6443 },
	});
	// What CI adds on the command line of its install: the gVisor runtime class and its pod overhead.
	const gvisor = {
		sandbox: {
			templates: { runtimeClassName: "gvisor", podOverhead: { memoryMi: 48, cpuMillis: 10 } },
		},
	};
	const directory = mkdtempSync(path.join(tmpdir(), "hephaestus-drill-"));
	try {
		const gvisorFile = path.join(directory, "gvisor.yaml");
		writeFileSync(gvisorFile, JSON.stringify(gvisor));
		const installed = renderLayers(prepared, ["--values", gvisorFile]);
		const plain = renderLayers(prepared, []);
		assert.equal(installed.status, 0, installed.stderr);
		assert.equal(plain.status, 0, plain.stderr);
		const capacity = (documents: readonly Record<string, unknown>[]) => ({
			reviews: serverEnv(documents, "SANDBOX_MAX_CONCURRENT"),
			pool: serverEnv(documents, "SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE"),
			maxConnections: postgresSetting(documents, "max_connections"),
		});
		// The two installs differ, so a drill install that forgets the first one can pin a limit that the second exceeds.
		const source = capacity(installed.documents);
		assert.notDeepEqual(capacity(plain.documents), source);
		assert.ok(source.maxConnections < capacity(plain.documents).maxConnections);

		const pinned = (restore: object) => ({
			postgresql: {
				parameters: { max_connections: source.maxConnections },
				backup: { restore },
			},
		});
		const pinnedFile = path.join(directory, "pinned.yaml");
		writeFileSync(pinnedFile, JSON.stringify(pinned({ enabled: false, time: "" })));
		const forgotten = renderLayers(prepared, ["--values", pinnedFile]);
		assert.notEqual(forgotten.status, 0);
		assert.match(forgotten.stderr, /PostgreSQL max_connections needs at least/u);

		// The release's own values, as `helm get values` reports them.
		const merge = (base: unknown, change: unknown): unknown =>
			isRecord(base) && isRecord(change)
				? Object.fromEntries(
						[...new Set([...Object.keys(base), ...Object.keys(change)])].map((key) => [
							key,
							key in change ? merge(base[key], change[key]) : base[key],
						]),
					)
				: change;
		const releaseValues = asRecord(merge(prepared, gvisor), "release values");
		const paused = ["--set", "migration.enabled=false,server.stopped=true"];
		for (const [name, restore, layers] of [
			["backup", { enabled: false, time: "" }, []],
			["backup", { enabled: false, time: "" }, paused],
			["restore", { enabled: true, time: "2026-01-01 00:00:00.000000+00" }, paused],
		] as const) {
			const work = path.join(directory, `work-${name}-${layers.length}`);
			mkdirSync(work);
			const kept = renderLayers(prepared, [
				...(await drillLayer(work, releaseValues, name, pinned(restore))),
				...layers,
			]);
			assert.equal(kept.status, 0, kept.stderr);
			assert.deepEqual(capacity(kept.documents), source);
			assert.match(JSON.stringify(kept.documents), /"runtimeClassName":"gvisor"/u);
			assert.equal(
				kept.documents.some(
					(resource) =>
						resource.kind === "Job" &&
						isRecord(resource.metadata) &&
						isRecord(resource.metadata.labels) &&
						resource.metadata.labels["app.kubernetes.io/component"] === "migration",
				),
				layers.length === 0,
			);
			if (process.platform !== "win32") {
				assert.equal(statSync(path.join(work, "source.yaml")).mode.toString(8).slice(-3), "600");
			}
		}
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
});

await test("the prepared values run the sandboxes on the dev profile's server, with the bundled or an external PostgreSQL", () => {
	const api = { address: "172.18.0.3", port: 6443 };
	const bundled = render(operatorValues({ images, commit: "c".repeat(40), api }));
	const server = bundled.find(
		(resource) =>
			resource.kind === "Deployment" &&
			isRecord(resource.metadata) &&
			resource.metadata.name === `${RELEASE}-server`,
	);
	assert.ok(server, "a server Deployment");
	assert.match(JSON.stringify(server), /"name":"AGENT_ENABLED","value":"true"/u);
	assert.ok(
		bundled.some(
			(resource) =>
				resource.kind === "NetworkPolicy" &&
				isRecord(resource.metadata) &&
				resource.metadata.namespace === SANDBOXES,
		),
	);
	const external = render(
		operatorValues({
			images,
			commit: "c".repeat(40),
			api,
			externalPostgresql: { host: "postgresql.external-postgresql.svc", cidr: "192.168.0.0/16" },
		}),
	);
	assert.equal(
		external.some(
			(resource) =>
				isRecord(resource.metadata) && resource.metadata.name === `${RELEASE}-postgresql`,
		),
		false,
	);
});

await test("the dev values route the dev host through Traefik, and pass the GitHub OAuth app and first admins", () => {
	const resources = render(
		operatorValues({
			images,
			commit: "c".repeat(40),
			api: { address: "172.18.0.3", port: 6443 },
			gateway: {
				host: DEV_HOST,
				namespace: "kube-system",
				podLabels: { "app.kubernetes.io/name": "traefik" },
			},
			signIn: { clientId: "Iv1.client", bootstrapAdmins: "github:@octocat,gitlab:@example" },
		}),
	);
	const spec = (kind: string, name: string) => {
		const resource = resources.find(
			(candidate) =>
				candidate.kind === kind && isRecord(candidate.metadata) && candidate.metadata.name === name,
		);
		assert.ok(isRecord(resource) && isRecord(resource.spec), `${kind} ${name}`);
		return resource.spec;
	};
	assert.deepEqual(spec("HTTPRoute", `${RELEASE}-route`).hostnames, [DEV_HOST]);
	const { ingress } = spec("NetworkPolicy", `${RELEASE}-server`);
	assert.ok(Array.isArray(ingress) && isRecord(ingress[0]) && Array.isArray(ingress[0].from));
	assert.deepEqual(ingress[0].from[0], {
		namespaceSelector: { matchLabels: { "kubernetes.io/metadata.name": "kube-system" } },
		podSelector: { matchLabels: { "app.kubernetes.io/name": "traefik" } },
	});
	const { template } = spec("Deployment", `${RELEASE}-server`);
	assert.ok(
		isRecord(template) && isRecord(template.spec) && Array.isArray(template.spec.containers),
	);
	const server: unknown = template.spec.containers[0];
	assert.ok(isRecord(server) && Array.isArray(server.env));
	const environment = new Map(
		server.env.filter(isRecord).map((variable) => [variable.name, variable.value]),
	);
	assert.equal(environment.get("GITHUB_OAUTH_CLIENT_ID"), "Iv1.client");
	assert.equal(
		environment.get("HEPHAESTUS_AUTH_BOOTSTRAP_ADMINS"),
		"github:@octocat,gitlab:@example",
	);
	assert.equal(environment.get("HEPHAESTUS_AUTH_ISSUER"), `https://${DEV_HOST}`);
});

await test("dev reports one problem of each kind, and none when all is in place", () => {
	const ready = { missing: [], dockerMemory: DEV_MEMORY, helmVersion: "v4.3.1" };
	const kinds = (check: Partial<Parameters<typeof devProblems>[0]>) =>
		devProblems({ ...ready, ...check }).map((problem) => problem.kind);
	assert.deepEqual(kinds({}), []);
	assert.deepEqual(kinds({ missing: ["pack", "k3d"] }), ["tool", "tool"]);
	// No Docker: no question about its memory, networks or port.
	assert.deepEqual(kinds({ missing: ["docker"], dockerMemory: undefined }), ["tool"]);
	assert.deepEqual(kinds({ dockerMemory: undefined }), ["docker"]);
	assert.deepEqual(kinds({ dockerMemory: Number.NaN }), ["docker"]);
	// Docker Desktop reports about 97 % of its setting.
	assert.deepEqual(kinds({ dockerMemory: 0.97 * 10 * 1024 ** 3 }), []);
	assert.deepEqual(kinds({ dockerMemory: 0.97 * 8 * 1024 ** 3 }), ["memory"]);
	assert.deepEqual(kinds({ unusedNetworks: 25 }), ["network"]);
	assert.deepEqual(kinds({ portBusy: true }), ["port"]);
	assert.deepEqual(kinds({ portBusy: false }), []);
	assert.deepEqual(kinds({ helmVersion: "v3.19.0" }), ["helm"]);
	const [tool] = devProblems({ ...ready, missing: ["k3d"] });
	assert.equal(tool?.message.includes("https://k3d.io"), true, "names where to get the tool");
});

/** A `k3d cluster list -o json` with another cluster and the dev cluster. */
const listed = (
	serversRunning: number,
	ports: Record<string, unknown> | null,
	api: unknown = [{ HostIp: "127.0.0.1" }],
) => [
	{ name: "other", serversRunning: 1, nodes: [] },
	{
		name: DEV_CLUSTER,
		serversRunning,
		nodes: [
			{ role: "loadbalancer", portMappings: { "6443/tcp": api, ...ports } },
			{ role: "server", portMappings: null },
		],
	},
];

await test("the dev cluster is absent, stopped, running, or from a run that published no HTTPS port", () => {
	assert.equal(clusterState([]), "absent");
	assert.equal(clusterState(listed(1, null)), "without-port");
	assert.equal(clusterState(listed(0, { "443/tcp": [{}] })), "stopped");
	assert.equal(clusterState(listed(1, { "443/tcp": [{}] })), "running");
});

await test("the created cluster publishes the API and HTTPS on loopback", () => {
	const args = devClusterArguments("/tmp/registries.yaml");
	assert.equal(args[args.indexOf("--api-port") + 1], "127.0.0.1:random");
	assert.equal(args[args.indexOf("--port") + 1], "127.0.0.1:443:443@loadbalancer");
});

await test("an existing wildcard, non-loopback or unknown API binding needs reset even while stopped", () => {
	for (const running of [0, 1]) {
		for (const host of [
			"0.0.0.0",
			"::",
			"",
			"192.168.1.2",
			"localhost",
			"127.example.invalid",
			null,
		]) {
			assert.equal(
				clusterState(listed(running, { "443/tcp": [{}] }, [{ HostIp: host }])),
				"needs-reset",
			);
		}
		for (const api of [{}, null, [], [{}], [{ HostIp: "127.0.0.1" }, { HostIp: "0.0.0.0" }]]) {
			assert.equal(clusterState(listed(running, { "443/tcp": [{}] }, api)), "needs-reset");
		}
	}
	for (const host of ["127.0.0.1", "127.2.3.4", "::1", "0:0:0:0:0:0:0:1", "::ffff:127.0.0.1"]) {
		assert.equal(clusterState(listed(1, { "443/tcp": [{}] }, [{ HostIp: host }])), "running");
	}
});

await test("an extra API publication on a server node also requires reset", () => {
	const clusters = [
		{
			name: DEV_CLUSTER,
			serversRunning: 1,
			nodes: [
				{
					role: "loadbalancer",
					portMappings: { "443/tcp": [{}], "6443/tcp": [{ HostIp: "127.0.0.1" }] },
				},
				{ role: "server", portMappings: { "6443/tcp": [{ HostIp: "0.0.0.0" }] } },
			],
		},
	];
	assert.equal(clusterState(clusters), "needs-reset");
	assert.equal(
		clusterState([
			{
				name: DEV_CLUSTER,
				serversRunning: 1,
				nodes: [{ role: "loadbalancer", portMappings: { "443/tcp": [{}] } }],
			},
		]),
		"needs-reset",
	);
});

await test("sign-in takes the OAuth app from the shell, else keeps an earlier run's, and refuses half an app", () => {
	const app = { GITHUB_OAUTH_CLIENT_ID: "Iv1.client", GITHUB_OAUTH_CLIENT_SECRET: "secret" };
	assert.equal(devSignIn({}, undefined), undefined);
	assert.deepEqual(devSignIn(app, undefined), {
		clientId: "Iv1.client",
		clientSecret: "secret",
		bootstrapAdmins: "",
	});
	const saved = { clientId: "Iv1.saved", bootstrapAdmins: "github:@octocat" };
	assert.deepEqual(devSignIn({}, saved), saved);
	assert.deepEqual(devSignIn({ HEPHAESTUS_AUTH_BOOTSTRAP_ADMINS: "github:@hubot" }, saved), {
		clientId: "Iv1.saved",
		bootstrapAdmins: "github:@hubot",
	});
	assert.deepEqual(devSignIn(app, saved), {
		clientId: "Iv1.client",
		clientSecret: "secret",
		bootstrapAdmins: "github:@octocat",
	});
	assert.throws(() => devSignIn({ GITHUB_OAUTH_CLIENT_ID: "Iv1.client" }, saved), /set both/u);
	assert.throws(() => devSignIn({ GITHUB_OAUTH_CLIENT_SECRET: "secret" }, undefined), /set both/u);
});

await test("the summary gives the address, the trust steps for the system, and the OAuth app steps until the app is set", () => {
	const options = { host: DEV_HOST, ca: "/work/ca.crt", platform: "darwin" as const };
	const without = devSummary({ ...options, signIn: false });
	assert.ok(without.includes(`https://${DEV_HOST}`));
	assert.ok(without.includes(`https://${DEV_HOST}/api/login/oauth2/code/github`));
	for (const step of trustSteps("darwin", "/work/ca.crt")) {
		assert.ok(without.includes(step), step);
	}
	assert.equal(devSummary({ ...options, signIn: true }).includes("/api/login/oauth2"), false);
	assert.equal(
		trustSteps("darwin", "/work/ca.crt")[0]?.startsWith("security add-trusted-cert"),
		true,
	);
	assert.ok(trustSteps("linux", "/work/ca.crt").includes("sudo update-ca-certificates"));
	// Every system gets the mkcert route, which also covers the browsers' own stores.
	for (const platform of ["darwin", "linux", "win32"] as const) {
		assert.equal(
			trustSteps(platform, "/work/ca.crt").at(-1)?.includes('CAROOT="/work/mkcert"'),
			true,
		);
	}
});

const statefulPod = (name: string, component: string, uid: string, deleting = false) => ({
	metadata: {
		name,
		namespace: "hephaestus",
		uid,
		labels: { "app.kubernetes.io/component": component },
		...(deleting ? { deletionTimestamp: "2026-10-26T18:00:00Z" } : {}),
	},
});

await test("an upgrade check names each PostgreSQL Pod that it replaced or lost", () => {
	const before = statefulPods({
		items: [
			statefulPod("heph-postgresql-0", "postgresql", "a"),
			statefulPod("heph-server-1", "server", "c"),
		],
	});
	assert.deepEqual([...before], [["hephaestus/heph-postgresql-0", "a"]]);
	assert.deepEqual(restartedPods(before, before), []);
	const after = statefulPods({
		items: [statefulPod("heph-postgresql-0", "postgresql", "d")],
	});
	assert.deepEqual(restartedPods(before, after), ["hephaestus/heph-postgresql-0"]);
});

const externalPostgresqlPod = (uid: string) => ({
	metadata: {
		namespace: "external-postgresql",
		name: "postgresql-0",
		uid,
		labels: { app: "postgresql" },
	},
});

await test("the external-database upgrade checks the PostgreSQL Pod outside the release namespace", () => {
	const database = externalPostgresqlPod("database-before");
	const before = statefulPods({
		items: [
			database,
			statefulPod("heph-server-1", "server", "server"),
			statefulPod("heph-postgresql-0", "postgresql", "terminating", true),
			{ metadata: { ...database.metadata, namespace: "unrelated" } },
		],
	});
	assert.deepEqual([...before], [["external-postgresql/postgresql-0", "database-before"]]);
	assert.deepEqual(restartedPods(before, statefulPods({ items: [database] })), []);
	assert.deepEqual(
		restartedPods(before, statefulPods({ items: [externalPostgresqlPod("database-after")] })),
		["external-postgresql/postgresql-0"],
	);
	assert.deepEqual(restartedPods(before, statefulPods({ items: [] })), [
		"external-postgresql/postgresql-0",
	]);
});

await test("the retired live qualifier invokes no cluster or build tool", () => {
	const emptyPath = mkdtempSync(path.join(tmpdir(), "heph-live-no-tools-"));
	try {
		const result = spawnSync(
			process.execPath,
			[fileURLToPath(new URL("kubernetes-cluster.ts", import.meta.url)), "live"],
			{
				encoding: "utf8",
				env: { ...process.env, CI: "false", PATH: emptyPath },
			},
		);
		assert.equal(result.status, 1);
		assert.match(result.stderr, /usage: kubernetes-cluster/u);
	} finally {
		rmSync(emptyPath, { recursive: true, force: true });
	}
});

await test("replacement-storage drill refuses local execution before invoking cluster tools", () => {
	const emptyPath = mkdtempSync(path.join(tmpdir(), "heph-restore-no-tools-"));
	try {
		const result = spawnSync(
			process.execPath,
			[
				fileURLToPath(new URL("kubernetes-cluster.ts", import.meta.url)),
				"backup-drill",
				"--pod-cidr",
				"10.42.0.0/16",
			],
			{ encoding: "utf8", env: { ...process.env, CI: "false", PATH: emptyPath } },
		);
		assert.equal(result.status, 1);
		assert.match(result.stderr, /requires the disposable CI cluster/u);
	} finally {
		rmSync(emptyPath, { recursive: true, force: true });
	}
});

await test("the sign-in Pod runs the server template with the e2e sign-in, on loopback and outside every Service", () => {
	const template = {
		metadata: { labels: { "app.kubernetes.io/component": "server" } },
		spec: {
			serviceAccountName: "heph-server",
			containers: [
				{
					name: "server",
					image: "server@sha256:original",
					env: [
						{ name: "DATABASE_URL", value: "postgresql://heph-postgresql:5432/hephaestus" },
						{ name: "SPRING_PROFILES_ACTIVE", value: "prod" },
						{ name: "HEPHAESTUS_AUTH_ASSURANCE_ENFORCED", value: "true" },
					],
					readinessProbe: { httpGet: { path: "/actuator/health/readiness", port: "management" } },
				},
			],
		},
	};
	const deployment = { metadata: { namespace: "hephaestus" }, spec: { template } };
	const before = structuredClone(deployment);
	const pod = signInPod(deployment, "heph-turn-roll-sign-in");
	assert.deepEqual(deployment, before);
	assert.deepEqual(pod.metadata, {
		...template.metadata,
		name: "heph-turn-roll-sign-in",
		namespace: "hephaestus",
	});
	const spec = asRecord(pod.spec, "Pod spec");
	assert.equal(spec.restartPolicy, "Never");
	assert.equal(spec.serviceAccountName, "heph-server");
	assert.deepEqual(spec.readinessGates, [{ conditionType: "hephaestus.build/never-ready" }]);
	const container = asRecord(asArray(spec.containers, "containers")[0], "container");
	assert.equal(container.image, "server@sha256:original");
	assert.deepEqual(container.readinessProbe, template.spec.containers[0]?.readinessProbe);
	const variables = asArray(container.env, "env").map((variable) => asRecord(variable, "variable"));
	const env = new Map(variables.map((variable) => [variable.name, variable.value]));
	assert.equal(env.get("SPRING_PROFILES_ACTIVE"), "e2e");
	assert.equal(env.get("HEPHAESTUS_AUTH_ASSURANCE_ENFORCED"), "false");
	assert.equal(env.get("SERVER_ADDRESS"), "127.0.0.1");
	assert.equal(env.get("HEPHAESTUS_AUTH_ISSUER"), undefined);
	assert.equal(env.get("HEPHAESTUS_AUTH_COOKIE_SECURE"), "true");
	assert.equal(env.get("SPRING_DATASOURCE_URL"), "jdbc:$(DATABASE_URL)");
	// Kubernetes expands a variable only from one that an earlier entry defines.
	const names = variables.map((variable) => variable.name);
	assert.ok(names.indexOf("DATABASE_URL") < names.indexOf("SPRING_DATASOURCE_URL"));
	assert.equal(new Set(names).size, names.length);
	assert.throws(
		() => signInPod({ metadata: {}, spec: { template: { spec: { containers: [] } } } }, "x"),
		/single-container server template/u,
	);
});

await test("the sign-in Pod's extra variables replace the template's own", () => {
	const template = {
		metadata: {},
		spec: {
			containers: [
				{
					env: [
						{ name: "SLACK_API_BASE_URL", value: "https://slack.com" },
						{ name: "KEEP", value: "1" },
					],
				},
			],
		},
	};
	const pod = signInPod({ metadata: { namespace: "hephaestus" }, spec: { template } }, "p", {
		SLACK_API_BASE_URL: "http://slack.fake:8080",
	});
	const container = asRecord(
		asArray(asRecord(pod.spec, "Pod spec").containers, "containers")[0],
		"container",
	);
	const env = asArray(container.env, "env").map((variable) => asRecord(variable, "variable"));
	assert.deepEqual(
		env.filter((variable) => variable.name === "SLACK_API_BASE_URL"),
		[{ name: "SLACK_API_BASE_URL", value: "http://slack.fake:8080" }],
	);
	assert.ok(env.some((variable) => variable.name === "KEEP"));
});

interface Entry {
	text: string;
	slackTs: string | null;
}
const row = (requestId: string, status: string, entries: Entry[], post: string | null) => ({
	requestId,
	status,
	entries,
	post,
});

await test("the drill reads what the Slack fake received, and the state of the Slack turn", () => {
	assert.deepEqual(
		receivedCalls(
			JSON.stringify([
				{
					at: "2026-01-01T00:00:00.000Z",
					method: "chat.postMessage",
					authorized: true,
					channel: "D1",
					threadTs: null,
					text: "an answer",
					blocksText: "the visible answer",
					ts: "1760000001.000100",
					error: null,
				},
			]),
		),
		[
			{
				at: "2026-01-01T00:00:00.000Z",
				method: "chat.postMessage",
				authorized: true,
				channel: "D1",
				threadTs: null,
				text: "an answer",
				blocksText: "the visible answer",
				ts: "1760000001.000100",
				error: null,
			},
		],
	);
	assert.throws(() => receivedCalls('[{"method":1}]'), /method/u);
	const ours = "slack:T:D:1.0";
	const read = (entries: Entry[], status = "DONE", post: string | null = "DONE") =>
		slackTurnState(JSON.stringify([row(ours, status, entries, post)]), ours);
	assert.equal(slackTurnState("", ours), null);
	assert.equal(slackTurnState("[]", ours), null);
	assert.deepEqual(read([{ text: "a", slackTs: "1.2" }]), {
		status: "DONE",
		answer: "a",
		replyTs: "1.2",
		post: "DONE",
	});
	assert.deepEqual(read([], "QUEUED", null), {
		status: "QUEUED",
		answer: "",
		replyTs: null,
		post: null,
	});
	assert.throws(() => slackTurnState('[{"requestId":"r","status":"DONE"}]', "r"), /entries/u);
	// The server records the ts on the entry that it posted as the answer, whatever that entry shows. The drill reads
	// that entry and does not choose one: a tool call before the answer, or a final entry with no text that shows
	// only feedback, may be the one.
	assert.deepEqual(
		read([
			{ text: "", slackTs: null },
			{ text: "The commands printed: .", slackTs: "1.2" },
		]),
		{ status: "DONE", answer: "The commands printed: .", replyTs: "1.2", post: "DONE" },
	);
	assert.deepEqual(
		read([
			{ text: "The commands printed: .", slackTs: null },
			{ text: "", slackTs: "1.2" },
		]),
		{ status: "DONE", answer: "The commands printed: .", replyTs: "1.2", post: "DONE" },
	);
	assert.equal(
		read([
			{ text: "an answer", slackTs: null },
			{ text: "", slackTs: null },
		])?.replyTs,
		null,
		"no entry carries a ts yet",
	);
	assert.equal(
		read([
			{ text: "first", slackTs: null },
			{ text: "last", slackTs: "1.3" },
		])?.answer,
		"first\n\nlast",
	);
	// Two turns: only the other one has a reply. It is not this turn's.
	const two = JSON.stringify([
		row("slack:T:D:2.0", "DONE", [{ text: "other", slackTs: "9.9" }], "DONE"),
		row(ours, "RUNNING", [], null),
	]);
	assert.deepEqual(slackTurnState(two, ours), {
		status: "RUNNING",
		answer: "",
		replyTs: null,
		post: null,
	});
	assert.equal(slackTurnState(two, "slack:T:D:3.0"), null);
});

const turn = (
	status: string,
	post: string | null,
	replyTs: string | null = null,
): SlackTurnState => ({
	status,
	answer: "The commands printed: .",
	replyTs,
	post,
});

await test("the drill ends its wait for the Slack reply when the server records a failure", () => {
	assert.equal(slackDeliveryFailure(null), null);
	for (const state of [
		turn("QUEUED", null),
		turn("RUNNING", null),
		turn("DONE", "ADMITTED"),
		turn("DONE", "EXECUTING"),
		turn("DONE", "DONE", "1.2"),
	]) {
		assert.equal(slackDeliveryFailure(state), null, JSON.stringify(state));
	}
	assert.equal(slackDeliveryFailure(turn("FAILED", null)), "the Slack turn is FAILED");
	assert.equal(slackDeliveryFailure(turn("STOPPED", null)), "the Slack turn is STOPPED");
	for (const post of [
		"FAILED:REJECTED",
		"CANCELLED:RECIPIENT_UNAVAILABLE",
		"UNCERTAIN:WRITE_UNCONFIRMED",
		"FAILED",
	]) {
		assert.equal(slackDeliveryFailure(turn("DONE", post)), `the server's Slack post is ${post}`);
	}
});

const accepted: ReceivedCall = {
	at: "2026-01-01T00:00:00.000Z",
	method: "chat.postMessage",
	authorized: true,
	channel: "D1",
	threadTs: null,
	text: "The commands printed: .",
	blocksText: "The commands printed: .",
	ts: "1760000001.000100",
	error: null,
};

/** A watch on a clock that only the waits move: it records how long each wait asked for. */
function clocked(
	start: number,
	arrivals: ReceivedCall[][],
	states: (SlackTurnState | null)[],
): { watch: SlackWatch; waits: number[]; clock: () => number; snapshots: () => number } {
	let now = start;
	let read = 0;
	const waits: number[] = [];
	return {
		waits,
		clock: () => now,
		snapshots: () => read,
		watch: {
			now: () => now,
			receive: async (_after, timeoutMs) => {
				waits.push(timeoutMs);
				const next = arrivals.shift() ?? [];
				// A wait with a call returns at once; an empty one lasts its whole time.
				now += next.length === 0 ? timeoutMs : 0;
				return next;
			},
			snapshot: async () => {
				read += 1;
				return states.shift() ?? states.at(-1) ?? null;
			},
		},
	};
}

await test("the drill's wait fails at once when the post that the fake accepted ends UNCERTAIN", async () => {
	const { watch, waits, clock } = clocked(
		1000,
		[[accepted]],
		[turn("DONE", "UNCERTAIN:WRITE_UNCONFIRMED", null)],
	);
	await assert.rejects(
		awaitSlackReply(1000 + 300_000, watch),
		/the Slack reply failed: the server's Slack post is UNCERTAIN:WRITE_UNCONFIRMED/u,
	);
	assert.equal(waits.length, 1);
	assert.equal(clock(), 1000, "it did not wait for its deadline");
});

await test("the drill's wait fails at once on a failed turn, and on a post that the fake refused", async () => {
	const failed = clocked(0, [[]], [turn("FAILED", null)]);
	await assert.rejects(awaitSlackReply(60_000, failed.watch), /the Slack turn is FAILED/u);
	assert.equal(failed.waits.length, 1);
	const refused = clocked(
		0,
		[[{ ...accepted, ts: null, error: "invalid_blocks" }]],
		[turn("DONE", null)],
	);
	await assert.rejects(
		awaitSlackReply(60_000, refused.watch),
		/refused the reply with invalid_blocks/u,
	);
	assert.equal(
		refused.snapshots(),
		0,
		"a refused post ends the wait before the server's record is read",
	);
});

await test("a failed Slack reply names each call and the outbox row, never a text, also when one read fails", async () => {
	const refused = { ...accepted, ts: null, error: "invalid_blocks" };
	const stored = '[{"state":"FAILED","stop_reason":"REJECTED"}]';
	const [calls, action] = await slackFailureEvidence({
		calls: async () => [refused],
		action: async () => `${stored}\n`,
	});
	assert.equal(
		calls,
		'turn roll: the fake Slack received: [{"at":"2026-01-01T00:00:00.000Z","method":"chat.postMessage","authorized":true,"error":"invalid_blocks"}]',
	);
	assert.equal(action, `turn roll: the reply's agent_action: ${stored}`);
	const [unread, still] = await slackFailureEvidence({
		calls: async () => {
			throw new Error("the fake is gone");
		},
		action: async () => stored,
	});
	assert.equal(unread, "turn roll: the fake Slack received: not read: the fake is gone");
	assert.equal(still, `turn roll: the reply's agent_action: ${stored}`);
});

await test("the drill's wait returns once the fake accepted the post and the server committed its ts", async () => {
	const { watch, waits } = clocked(
		0,
		[[], [accepted], []],
		[turn("RUNNING", null), turn("DONE", "DONE", null), turn("DONE", "DONE", accepted.ts)],
	);
	const settled = await awaitSlackReply(300_000, watch);
	assert.deepEqual(settled.reply, accepted);
	assert.equal(settled.turn.replyTs, accepted.ts);
	// Five seconds while no post has arrived, then a short wait for the commit.
	assert.deepEqual(waits, [5000, 5000, 500]);
});

await test("no wait of the drill outlasts its deadline", async () => {
	const { watch, waits, clock } = clocked(10_000, [], [turn("RUNNING", null)]);
	const deadline = 10_000 + 12_000;
	await assert.rejects(awaitSlackReply(deadline, watch), /did not settle by the deadline/u);
	assert.deepEqual(waits, [5000, 5000, 2000]);
	assert.equal(clock(), deadline, "the clock stops at the deadline");
	// A deadline that has passed waits for nothing.
	const late = clocked(50_000, [], [null]);
	await assert.rejects(awaitSlackReply(40_000, late.watch), /did not settle by the deadline/u);
	assert.deepEqual(late.waits, []);
	// A post that the server never settles ends at the deadline too, with a wait that is clamped to what is left.
	const unsettled = clocked(0, [[accepted]], [turn("DONE", "DONE", null)]);
	await assert.rejects(awaitSlackReply(1200, unsettled.watch), /did not settle by the deadline/u);
	assert.deepEqual(unsettled.waits, [1200, 500, 500, 200]);
	assert.equal(unsettled.clock(), 1200);
});

await test("a call that outlasts the deadline ends the wait, and every call's signal is aborted when it settles", async () => {
	// The calls wait for the test to let them go, so nothing here depends on how fast the machine is.
	const signals: AbortSignal[] = [];
	const snapshot = Promise.withResolvers<SlackTurnState | null>();
	const slowSnapshot: SlackWatch = {
		now: Date.now,
		receive: async (_after, _timeoutMs, signal) => {
			signals.push(signal);
			return [accepted];
		},
		// It ignores its signal and would succeed when released: the wait must not wait for it.
		snapshot: async (signal) => {
			signals.push(signal);
			return snapshot.promise;
		},
	};
	await assert.rejects(
		awaitSlackReply(Date.now() + 25, slowSnapshot),
		/did not settle by the deadline/u,
	);
	assert.equal(signals.length, 2);
	assert.ok(
		signals.every((signal) => signal.aborted),
		"every call's signal is aborted once the wait has settled",
	);
	snapshot.resolve(turn("DONE", "DONE", accepted.ts));

	const receive = Promise.withResolvers<ReceivedCall[]>();
	const slowReceive: SlackWatch = {
		now: Date.now,
		receive: async (_after, _timeoutMs, signal) => {
			signals.push(signal);
			return receive.promise;
		},
		snapshot: async () => turn("RUNNING", null),
	};
	await assert.rejects(
		awaitSlackReply(Date.now() + 25, slowReceive),
		/did not settle by the deadline/u,
	);
	assert.equal(signals.at(-1)?.aborted, true);
	receive.resolve([]);
});

await test("a wait that returns aborts the signals of its calls", async () => {
	const signals: AbortSignal[] = [];
	const watch: SlackWatch = {
		now: () => 0,
		receive: async (_after, _timeoutMs, signal) => {
			signals.push(signal);
			return [accepted];
		},
		snapshot: async (signal) => {
			signals.push(signal);
			return turn("DONE", "DONE", accepted.ts);
		},
	};
	const settled = await awaitSlackReply(300_000, watch);
	assert.deepEqual(settled.reply, accepted);
	assert.equal(signals.length, 2);
	assert.ok(signals.every((signal) => signal.aborted));
});

await test("no call starts after the deadline", async () => {
	let snapshots = 0;
	let receives = 0;
	const deadline = 5000;
	let now = 1000;
	const watch: SlackWatch = {
		now: () => now,
		// This call uses the whole time that was left.
		receive: async () => {
			receives += 1;
			now = deadline + 1;
			return [];
		},
		snapshot: async () => {
			snapshots += 1;
			return null;
		},
	};
	await assert.rejects(awaitSlackReply(deadline, watch), /did not settle by the deadline/u);
	assert.equal(receives, 1);
	assert.equal(snapshots, 0, "the snapshot did not start");
	// A deadline that has passed starts nothing at all.
	await assert.rejects(awaitSlackReply(deadline, watch), /did not settle by the deadline/u);
	assert.equal(receives, 1);
});

await test("a reply of another turn does not settle this turn", async () => {
	const other: ReceivedCall = { ...accepted, ts: "1760000009.000100" };
	const rows = JSON.stringify([
		row("slack:T:D:2.0", "DONE", [{ text: "other", slackTs: other.ts }], "DONE"),
		row("slack:T:D:1.0", "RUNNING", [], null),
	]);
	const { watch, waits } = clocked(0, [[other]], []);
	watch.snapshot = async () => slackTurnState(rows, "slack:T:D:1.0");
	await assert.rejects(awaitSlackReply(11_000, watch), /did not settle by the deadline/u);
	assert.ok(waits.length > 1, "it kept waiting");
	// The fake's accepted post must be the one whose ts this turn's answer holds.
	const mismatch = clocked(0, [[accepted]], []);
	mismatch.watch.snapshot = async () => turn("DONE", "DONE", "1760000009.000100");
	await assert.rejects(awaitSlackReply(11_000, mismatch.watch), /did not settle by the deadline/u);
	// A tool-call entry before the answer does not hide the delivered answer.
	const delivered = clocked(0, [[accepted]], []);
	const entries = [
		{ text: "", slackTs: null },
		{ text: "The commands printed: .", slackTs: accepted.ts },
	];
	delivered.watch.snapshot = async () =>
		slackTurnState(
			JSON.stringify([row("slack:T:D:1.0", "DONE", entries, "DONE")]),
			"slack:T:D:1.0",
		);
	const settled = await awaitSlackReply(11_000, delivered.watch);
	assert.equal(settled.turn.replyTs, accepted.ts);
});

await test("the drill reads the local port that kubectl port-forward reports", () => {
	assert.equal(forwardedPort("Forwarding from 127.0.0.1:43127 -> 8080\n"), 43_127);
	assert.equal(
		forwardedPort("Forwarding from 127.0.0.1:43127 -> 8080\nForwarding from [::1]:43127 -> 8080\n"),
		43_127,
	);
	assert.equal(forwardedPort("Forwarding from [::1]:43127 -> 8080\n"), undefined);
	assert.equal(forwardedPort(""), undefined);
});

const DRILL_RUN = "11111111-1111-4111-8111-111111111111";
const DRILL_SANDBOX = "22222222-2222-4222-8222-222222222222";
const OTHER_SANDBOX = "33333333-3333-4333-8333-333333333333";

await test("the drill reads the turn's run fence and physical sandbox, and refuses malformed identities", () => {
	const running = {
		status: "RUNNING",
		attempt: 1,
		runId: DRILL_RUN,
		epoch: 2,
		sandboxId: DRILL_SANDBOX,
		claim: "heph-sandbox-a",
	};
	assert.deepEqual(turnState(JSON.stringify(running)), running);
	const queued = {
		...running,
		status: "QUEUED",
		attempt: 0,
		epoch: 0,
		sandboxId: null,
		claim: null,
	};
	assert.deepEqual(turnState(JSON.stringify(queued)), queued);
	for (const changed of [
		{ claim: "../x" },
		{ sandboxId: "../x" },
		{ epoch: -1 },
		{ epoch: 0.5 },
		{ runId: "../x" },
		{ claim: null },
	]) {
		assert.throws(
			() => turnState(JSON.stringify({ ...running, ...changed })),
			/valid|fence|disagree/u,
		);
	}
	assert.throws(() => turnState(JSON.stringify({ ...queued, status: undefined })), /no status/u);
});

await test("a server roll keeps the exact TURN fence and physical conversation sandbox", () => {
	const recorded = {
		attempt: 1,
		runId: DRILL_RUN,
		epoch: 2,
		sandboxId: DRILL_SANDBOX,
		claim: "heph-sandbox-a",
	};
	const failures = (changed: Partial<ReturnType<typeof turnState>>) =>
		heldChecks("after the roll", recorded, { status: "RUNNING", ...recorded, ...changed }).flatMap(
			(check) => (check.failure === undefined ? [] : [check.failure]),
		);
	assert.deepEqual(failures({}), []);
	assert.deepEqual(
		failures({ status: "QUEUED", attempt: 2, epoch: 3, sandboxId: null, claim: null }),
		[
			"the turn is QUEUED",
			"it runs attempt 2",
			"it holds epoch 3",
			"it holds sandbox none",
			"it holds claim none",
		],
	);
	assert.deepEqual(failures({ sandboxId: OTHER_SANDBOX, claim: "heph-sandbox-b" }), [
		`it holds sandbox ${OTHER_SANDBOX}`,
		"it holds claim heph-sandbox-b",
	]);
	assert.deepEqual(failures({ runId: OTHER_SANDBOX }), [`it holds run ${OTHER_SANDBOX}`]);
});

await test("the ended turn passes only DONE on attempt 1, with every bash output in its results and its answer", () => {
	const outcome = turnOutcome(
		JSON.stringify({
			status: "DONE",
			attempt: 1,
			answer: "The commands printed: rolled-1 rolled-2.",
			bash: [
				{ isError: false, text: "rolled-1\n" },
				{ isError: false, text: "rolled-2\n" },
			],
		}),
	);
	const failures = (changed: Partial<typeof outcome>) =>
		outcomeChecks({ ...outcome, ...changed }).flatMap((check) =>
			check.failure === undefined ? [] : [check.failure],
		);
	assert.deepEqual(failures({}), []);
	assert.deepEqual(failures({ status: "FAILED", attempt: 2 }), [
		"it ended FAILED",
		"it ran 2 attempts",
	]);
	assert.deepEqual(failures({ bash: [] }), ["the turn stored no bash result"]);
	assert.deepEqual(
		failures({
			bash: [
				{ isError: false, text: "rolled-1\n" },
				{ isError: true, text: "Command timed out" },
			],
		}),
		['bash call 2 returned "Command timed out"'],
	);
	assert.deepEqual(failures({ answer: "The commands printed: rolled-1." }), [
		"the answer lacks rolled-2: The commands printed: rolled-1.",
	]);
});

const policy = (...managers: [manager: string, operation: string][]) => ({
	metadata: {
		name: "heph-sandbox-deny",
		managedFields: managers.map(([manager, operation]) => ({ manager, operation })),
	},
});

void test("the negative control restores the sandbox policies as the one field manager that owned them", () => {
	// Helm records an install as an update and an upgrade as a server-side apply, under one manager.
	assert.equal(soleManager([policy(["helm", "Update"]), policy(["helm", "Apply"])]), "helm");
	assert.throws(
		() => soleManager([policy(["helm", "Apply"]), policy(["kubectl-client-side-apply", "Update"])]),
		/2 field managers/u,
	);
	// A client-side apply would own the fields that Helm's next upgrade applies, and that upgrade then conflicts.
	assert.deepEqual(
		restoreFailures([policy(["helm", "Apply"], ["kubectl-client-side-apply", "Update"])], "helm"),
		["kubectl-client-side-apply owns fields beside helm"],
	);
	assert.deepEqual(restoreFailures([policy(["helm", "Apply"])], "helm"), []);
});

void test("a policy that names no field manager fails the control, as a read without managedFields would show it", () => {
	const stripped = { metadata: { name: "heph-sandbox-gateway" } };
	// A read without --show-managed-fields shows no owner, which proves nothing: it must not pass as owned.
	assert.deepEqual(restoreFailures([policy(["helm", "Apply"]), stripped], "helm"), [
		"heph-sandbox-gateway names no field manager",
	]);
	assert.deepEqual(restoreFailures([policy()], "helm"), [
		"heph-sandbox-deny names no field manager",
	]);
	assert.throws(
		() => soleManager([policy(["helm", "Update"]), stripped]),
		/heph-sandbox-gateway name no field manager/u,
	);
});

/**
 * A kubectl stand-in that records each call. It lists no workloads, one server Pod, and the sandbox gateway
 * Service only under `release`; every later call fails, so verify() stops right after the Service lookup.
 */
function fakeKubectl(release: string): { calls: () => string; restore: () => void } {
	const directory = mkdtempSync(path.join(tmpdir(), "fake-kubectl-"));
	const log = path.join(directory, "calls");
	const script = path.join(directory, "kubectl.mjs");
	writeFileSync(log, "");
	writeFileSync(
		script,
		`import { appendFileSync } from "node:fs";
const call = process.argv.slice(2).join(" ");
appendFileSync(${JSON.stringify(log)}, call + "\\n");
const answers = [
	[/get (deployment|statefulset|daemonset) -o name$/u, ""],
	[/get pods -l app\\.kubernetes\\.io\\/component=server -o json$/u, '{"items":[{"metadata":{"name":"server-0"}}]}'],
	[new RegExp(${JSON.stringify(`get service ${release}-sandbox-gateway -o json$`)}, "u"), '{"spec":{"clusterIP":"10.43.0.12"}}'],
];
const answer = answers.find(([pattern]) => pattern.test(call));
if (answer === undefined) process.exit(1);
process.stdout.write(answer[1]);
`,
	);
	const restore = useKubectl([process.execPath, script]);
	return {
		calls: () => readFileSync(log, "utf8"),
		restore: () => {
			restore();
			rmSync(directory, { recursive: true, force: true });
		},
	};
}

await test("verify queries the release that it is given, and the dev cluster's release by default", async () => {
	for (const [release, run] of [
		["hephaestus", async () => verify("hephaestus")],
		[RELEASE, async () => verify()],
	] as const) {
		const fake = fakeKubectl(release);
		try {
			// The fake serves only the given release's gateway, so a wrong name fails at that lookup.
			await assert.rejects(run());
			const calls = fake.calls();
			assert.match(calls, new RegExp(`get service ${release}-sandbox-gateway -o json`, "u"));
			assert.match(calls, /get pod\/server-0 -o json/u);
		} finally {
			fake.restore();
		}
	}
});

await test("the removal drill reads the fake's two counts and refuses anything else", () => {
	assert.deepEqual(seenResult('{"requests":7,"containing":2}'), { requests: 7, containing: 2 });
	for (const text of [
		'{"requests":7}',
		'{"requests":1,"containing":2}',
		'{"requests":"7","containing":0}',
		'{"requests":1.5,"containing":0}',
	]) {
		assert.throws(() => seenResult(text), /not two counts/u, text);
	}
	assert.deepEqual(removedTurn('{"status":"STOPPED","entries":3,"answers":0}'), {
		status: "STOPPED",
		entries: 3,
		answers: 0,
	});
	assert.throws(
		() => removedTurn('{"status":"STOPPED","entries":3}'),
		/no status or entry counts/u,
	);
});

await test("a removal fenced its reply only when the turn stopped at once and stored nothing after it", () => {
	const atRemoval = { status: "STOPPED", entries: 3, answers: 0 };
	const failures = (removed: Partial<typeof atRemoval>, later: Partial<typeof atRemoval>) =>
		fencedChecks({ ...atRemoval, ...removed }, { ...atRemoval, ...later }).flatMap((check) =>
			check.failure === undefined ? [] : [check.failure],
		);
	assert.deepEqual(failures({}, {}), []);
	assert.deepEqual(failures({ status: "RUNNING" }, {}), ["the turn was RUNNING"]);
	assert.deepEqual(failures({}, { status: "DONE", entries: 4, answers: 1 }), [
		"it is DONE",
		"it stored 1",
		"it stored 1 more entries",
	]);
});

await test('"No AI" passes only when it stopped the answer and the other person got theirs', () => {
	const stopped = {
		turn: { status: "FAILED", entries: 1, answers: 0 },
		atChange: { requests: 4, containing: 1 },
		later: { requests: 9, containing: 1 },
	};
	const kept = {
		turn: { status: "DONE", entries: 2, answers: 1 },
		atChange: { requests: 4, containing: 1 },
		later: { requests: 9, containing: 2 },
	};
	const failures = (changed: Partial<typeof stopped>, control: Partial<typeof kept> = {}) =>
		choiceChecks({ ...stopped, ...changed }, { ...kept, ...control }).flatMap((check) =>
			check.failure === undefined ? [] : [check.failure],
		);
	assert.deepEqual(failures({}), []);
	// An answer that a failed turn stored, a turn that ended DONE, and a turn that can still answer.
	for (const [status, answers] of [
		["FAILED", 1],
		["DONE", 0],
		["RUNNING", 0],
		["QUEUED", 0],
	] as const) {
		assert.deepEqual(failures({ turn: { status, entries: 1 + answers, answers } }), [
			`it is ${status} with ${answers} answers`,
		]);
	}
	assert.deepEqual(failures({ later: { requests: 9, containing: 2 } }), [
		"1 requests held it before the choice, 2 after it",
	]);
	// A question that never reached the model proves nothing.
	const never = { requests: 4, containing: 0 };
	assert.deepEqual(failures({ atChange: never, later: never }), [
		"0 requests held it before the choice, 0 after it",
	]);
	assert.deepEqual(failures({}, { turn: { status: "FAILED", entries: 1, answers: 0 } }), [
		"it is FAILED after 1 more requests",
	]);
	assert.deepEqual(failures({}, { later: kept.atChange }), ["it is DONE after 0 more requests"]);
	assert.equal(failures({}, { turn: { status: "DONE", entries: 1, answers: 0 } }).length, 1);
});

await test("a leave passes only when it ended the leaver's answer and no other", () => {
	const left = {
		turn: { status: "FAILED", entries: 1, answers: 0 },
		atChange: { requests: 4, containing: 1 },
		later: { requests: 9, containing: 1 },
	};
	const before = {
		status: "RUNNING",
		attempt: 1,
		runId: "3f0c2d5e-8a41-4b8e-9c55-0d1b6a7e2f10",
		epoch: 1,
		sandboxId: "7b1e4c92-5d3a-4f6b-8e07-c2a9d4f1b635",
		claim: "sandbox-a",
	};
	const failures = (
		ended: Partial<typeof left>,
		after: Partial<typeof before> = {},
		requests = 1,
	) =>
		leaveChecks(
			{ ...left, ...ended },
			{ before, after: { ...before, ...after }, requests },
		).flatMap((check) => (check.failure === undefined ? [] : [check.failure]));
	assert.deepEqual(failures({}), []);
	assert.deepEqual(failures({ turn: { status: "DONE", entries: 2, answers: 1 } }), [
		"it is DONE with 1 answers",
	]);
	assert.deepEqual(failures({ later: { requests: 9, containing: 2 } }), [
		"1 requests held it before the leave, 2 after it",
	]);
	// A turn that started again, one in another sandbox, one that ended, and one that asked the model nothing more.
	assert.equal(failures({}, { attempt: 2 }).length, 1);
	assert.equal(failures({}, { claim: "sandbox-b" }).length, 1);
	assert.equal(failures({}, { status: "FAILED" }).length, 1);
	assert.equal(failures({}, {}, 0).length, 1);
});

await test("a deleted account passes only when each place held its texts and none does now", () => {
	const before = {
		tables: ["public.conversation_entry"],
		sandbox: "sandbox-a",
		seen: { requests: 4, containing: 1 },
	};
	const later = { tables: [], sandbox: null, seen: { requests: 5, containing: 1 } };
	const failures = (first: Partial<typeof before>, last: Partial<Copies> = {}) =>
		deletionChecks({ ...before, ...first }, { ...later, ...last }).flatMap((check) =>
			check.failure === undefined ? [] : [check.failure],
		);
	assert.deepEqual(failures({}), []);
	assert.deepEqual(failures({}, { tables: ["public.agent_run"] }), [
		"these tables hold it: public.agent_run",
	]);
	assert.deepEqual(failures({}, { sandbox: "sandbox-a" }), [
		"the sandbox sandbox-a is still there",
	]);
	assert.deepEqual(failures({}, { seen: { requests: 5, containing: 2 } }), [
		"1 of 4 requests held them before the deletion, 2 of 5 after it",
	]);
	// A place that never held a text, and a model that got no request after the deletion, prove nothing.
	assert.deepEqual(failures({ tables: [] }), ["no table held it before the deletion"]);
	assert.equal(
		deletionChecks({ ...before, sandbox: null }, later).filter(
			(check) => check.failure !== undefined,
		).length,
		1,
	);
	assert.equal(failures({}, { seen: before.seen }).length, 1);
});

await test("a removed question passes only when each thread reply sent its text and no later request did", () => {
	const counts = {
		beforeReply: { requests: 4, containing: 1 },
		afterQuestionReply: { requests: 5, containing: 2 },
		afterAnswerReply: { requests: 6, containing: 3 },
		beforeNext: { requests: 6, containing: 3 },
		afterNext: { requests: 9, containing: 3 },
	};
	const failures = (changed: Partial<typeof counts>) =>
		anchorChecks({ ...counts, ...changed }).flatMap((check) =>
			check.failure === undefined ? [] : [check.failure],
		);
	assert.deepEqual(failures({}), []);
	// Each positive control must see the text, or its later absence proves nothing.
	assert.deepEqual(failures({ afterQuestionReply: { requests: 5, containing: 1 } }), [
		"no request of the reply held it",
	]);
	assert.deepEqual(failures({ afterAnswerReply: { requests: 6, containing: 2 } }), [
		"no request of the reply held it",
	]);
	assert.deepEqual(failures({ afterNext: { requests: 6, containing: 3 } }), [
		"they made no model request",
	]);
	assert.deepEqual(failures({ afterNext: { requests: 9, containing: 4 } }), ["1 requests held it"]);
});

await test("the team proof fails on an unscripted model request or an unused turn", () => {
	assert.deepEqual(
		scriptChecks({ used: { a: 1 }, unused: [], unscripted: 0, requests: 1 }).map(
			({ failure }) => failure,
		),
		[undefined, undefined],
	);
	const [unscripted, unused] = scriptChecks({
		used: {},
		unused: ["review"],
		unscripted: 2,
		requests: 2,
	});
	assert.match(unscripted?.failure ?? "", /2 request/u);
	assert.match(unused?.failure ?? "", /review/u);
});

const slackCall = (method: string) => ({
	at: "2026-01-01T00:00:00.000Z",
	method,
	authorized: true,
	channel: null,
	threadTs: null,
	text: null,
	blocksText: null,
	ts: null,
	error: null,
});

await test("the team proof's row 9 allows Slack reads and fails on any other call", () => {
	assert.equal(
		slackWriteChecks([slackCall("auth.test"), slackCall("users.info")])[0]?.failure,
		undefined,
	);
	assert.equal(
		slackWriteChecks([slackCall("conversations.history"), slackCall("conversations.members")])[0]
			?.failure,
		undefined,
	);
	assert.equal(
		slackWriteChecks([slackCall("users.info"), slackCall("chat.postMessage")])[0]?.failure,
		"chat.postMessage",
	);
});

const serverPod = (name: string, env: { name: string; value: string }[]) => ({
	metadata: { name },
	spec: { containers: [{ name: "server", env }] },
});

await test("the team proof's row 9 counts only on servers that call the Slack fake", () => {
	const fake = { name: SLACK_API_BASE_ENV, value: SLACK_API_BASE };
	assert.deepEqual(
		slackFakeChecks([serverPod("server-a", [fake]), serverPod("sign-in", [fake])]).map(
			({ failure }) => failure,
		),
		[undefined, undefined],
	);
	const [, unset, real] = slackFakeChecks([
		serverPod("server-a", [fake]),
		serverPod("server-b", []),
		serverPod("server-c", [{ name: SLACK_API_BASE_ENV, value: "https://slack.com/api/" }]),
	]);
	assert.match(unset?.failure ?? "", /unset/u);
	assert.match(real?.failure ?? "", /slack\.com/u);
});

await test("the team proof starts the journey only when every evidence path answers", () => {
	const metrics = new Map([["http://proxy/pod-a", "# TYPE practice_review_ended_total counter\n"]]);
	assert.deepEqual(
		evidenceChecks('[{"one":1}]\n', metrics, 3).map(({ failure }) => failure),
		[undefined, undefined, undefined],
	);
	const [sql, scrape, logs] = evidenceChecks(
		"ERROR: cannot execute INSERT in a read-only transaction",
		new Map([["http://proxy/pod-a", "Forbidden"]]),
		0,
	);
	assert.match(sql?.failure ?? "", /read-only/u);
	assert.match(scrape?.failure ?? "", /Prometheus/u);
	assert.match(logs?.failure ?? "", /no Pod log/u);
});

const live = {
	"live-journey": "./run-journey",
	"live-base-url": "https://gateway.example/v1",
	"live-key-file": "key",
	"live-model": "openai/gpt-oss-120b",
};

await test("the team proof runs LIVE passes only with all four live options", () => {
	assert.equal(livePass({}), undefined);
	const expected = {
		journey: "./run-journey",
		passes: 1,
		baseUrl: "https://gateway.example/v1",
		keyFile: path.resolve("key"),
		model: "openai/gpt-oss-120b",
	};
	assert.deepEqual(livePass(live), expected);
	assert.deepEqual(livePass({ ...live, "live-passes": "3" }), { ...expected, passes: 3 });
	for (const option of Object.keys(live)) {
		assert.throws(
			() => livePass({ ...live, [option]: undefined }),
			/--live-journey, --live-base-url, --live-key-file and --live-model together/u,
			option,
		);
	}
	assert.throws(() => livePass({ "live-passes": "3" }), /together/u);
	for (const passes of ["0", "-1", "1.5", "21", "three"]) {
		assert.throws(() => livePass({ ...live, "live-passes": passes }), /1\.\.20/u, passes);
	}
	assert.throws(
		() => livePass({ ...live, "live-base-url": "http://gateway.example/v1" }),
		/https/u,
	);
	assert.throws(() => livePass({ ...live, "live-model": "a model; rm" }), /model id/u);
});

// Windows reports every file as mode 0666, and the team proof runs only on Linux and macOS hosts.
const posixModes = process.platform === "win32" ? "Windows has no POSIX file modes" : false;

await test(
	"the team proof reads the live key only from a file that its owner alone can read",
	{ skip: posixModes },
	async () => {
		const directory = mkdtempSync(path.join(tmpdir(), "heph-live-key-"));
		const key = "sk-team-proof-test-0123456789";
		try {
			const file = path.join(directory, "key");
			writeFileSync(file, `${key}\n`, { mode: 0o600 });
			assert.equal(await readLiveKey(file), key);
			const shared = path.join(directory, "shared");
			writeFileSync(shared, key, { mode: 0o640 });
			await assert.rejects(readLiveKey(shared), (error: Error) => {
				assert.match(error.message, /0600/u);
				assert.doesNotMatch(error.message, new RegExp(key, "u"));
				return true;
			});
			const two = path.join(directory, "two");
			writeFileSync(two, `${key}\n${key}\n`, { mode: 0o600 });
			await assert.rejects(readLiveKey(two), (error: Error) => {
				assert.match(error.message, /one key on one line/u);
				assert.doesNotMatch(error.message, new RegExp(key, "u"));
				return true;
			});
		} finally {
			rmSync(directory, { recursive: true, force: true });
		}
	},
);

await test("every journey reads its model at TEAM_PROOF_MODEL: the replay fake in REPLAY, the forwarder in LIVE", () => {
	const shared = { TEAM_PROOF_API: "http://127.0.0.1:1/api", TEAM_PROOF_WORKSPACE: "lf-proof" };
	assert.deepEqual(journeyEnv(shared, "http://127.0.0.1:2"), {
		...shared,
		TEAM_PROOF_PASS: "REPLAY",
		TEAM_PROOF_MODEL: "http://127.0.0.1:2",
	});
	assert.deepEqual(journeyEnv(shared, "http://127.0.0.1:3", 2), {
		...shared,
		TEAM_PROOF_PASS: "LIVE",
		TEAM_PROOF_PASS_INDEX: "2",
		TEAM_PROOF_MODEL: "http://127.0.0.1:3",
	});
});

const liveRecord = (
	call: number,
	refused: string | null,
	status: number | null = refused === null ? 200 : 403,
) => ({
	call,
	sha256: "0",
	body: "{}",
	headers: {},
	refused,
	status,
});

await test("a LIVE pass fails on no model call, a refused call, a non-2xx answer or a Slack write", () => {
	const calls = [liveRecord(1, null), liveRecord(2, null)];
	assert.deepEqual(
		liveChecks(calls, [slackCall("users.info")]).map(({ failure }) => failure),
		[undefined, undefined, undefined, undefined],
	);
	assert.match(liveChecks([], [])[0]?.failure ?? "", /no model call/u);
	assert.equal(
		liveChecks([liveRecord(1, null), liveRecord(2, "the gateway refused the key (401)")], [])[1]
			?.failure,
		"call 2: the gateway refused the key (401)",
	);
	assert.equal(
		liveChecks([liveRecord(1, null, 429), liveRecord(2, null, null), liveRecord(3, null)], [])[2]
			?.failure,
		"call 1: 429, call 2: no answer",
	);
	assert.equal(liveChecks(calls, [slackCall("chat.postMessage")])[3]?.failure, "chat.postMessage");
});

await test("every pass of the team proof must run the first pass's images", () => {
	const first = imageIds(
		"heph-server-a\tdocker.io/server@sha256:aa\nheph-postgresql-0\tdocker.io/pg@sha256:bb docker.io/init@sha256:cc\npending\t\n",
	);
	assert.deepEqual(first, [
		"docker.io/init@sha256:cc",
		"docker.io/pg@sha256:bb",
		"docker.io/server@sha256:aa",
	]);
	// Other Pod names, the same images: a fresh release.
	const again = imageIds(
		"heph-server-b\tdocker.io/server@sha256:aa\nheph-postgresql-0\tdocker.io/init@sha256:cc docker.io/pg@sha256:bb\n",
	);
	assert.equal(sameImageChecks(first, again)[0]?.failure, undefined);
	const other = imageIds(
		"heph-server-b\tdocker.io/server@sha256:ff\nheph-postgresql-0\tdocker.io/pg@sha256:bb docker.io/init@sha256:cc\n",
	);
	assert.equal(
		sameImageChecks(first, other)[0]?.failure,
		"-docker.io/server@sha256:aa, +docker.io/server@sha256:ff",
	);
});

/**
 * A kubectl stand-in for the Gateway API definitions. `k3s` says whether the API server reports a k3s
 * version; the definitions become Established after `pending` failed waits. It records each call.
 */
function gatewayKubectl(
	k3s: boolean,
	pending: number,
): { calls: () => string[]; restore: () => void } {
	const directory = mkdtempSync(path.join(tmpdir(), "fake-kubectl-"));
	const log = path.join(directory, "calls");
	const script = path.join(directory, "kubectl.mjs");
	writeFileSync(log, "");
	writeFileSync(
		script,
		`import { appendFileSync, readFileSync } from "node:fs";
const call = process.argv.slice(2).join(" ");
appendFileSync(${JSON.stringify(log)}, call + "\\n");
if (call === "get --raw /version") {
	process.stdout.write(${JSON.stringify(JSON.stringify({ gitVersion: k3s ? "v1.37.3+k3s1" : "v1.37.3" }))});
	process.exit(0);
}
if (call.startsWith("wait ")) {
	const waits = readFileSync(${JSON.stringify(log)}, "utf8").split("\\n").filter((line) => line.startsWith("wait ")).length;
	process.exit(waits > ${pending} ? 0 : 1);
}
if (call === "get crd -o name") {
	process.stdout.write("customresourcedefinition.apiextensions.k8s.io/httproutes.gateway.networking.k8s.io\\n");
	process.exit(0);
}
process.exit(1);
`,
	);
	const restore = useKubectl([process.execPath, script]);
	return {
		calls: () =>
			readFileSync(log, "utf8")
				.split("\n")
				.filter((line) => line !== ""),
		restore: () => {
			restore();
			rmSync(directory, { recursive: true, force: true });
		},
	};
}

await test("on k3s the Gateway API definitions wait for k3s's own chart and nothing is applied", async () => {
	const fake = gatewayKubectl(true, 2);
	try {
		await gatewayApi(tmpdir(), 0);
		const calls = fake.calls();
		assert.equal(
			calls.filter((call) => call.startsWith("wait --for=condition=Established")).length,
			3,
		);
		assert.ok(!calls.some((call) => call.startsWith("apply")), calls.join("\n"));
		assert.ok(!calls.includes("get crd -o name"), calls.join("\n"));
	} finally {
		fake.restore();
	}
});

await test("k3s's chart that never establishes the definitions stops the install with its name", async () => {
	const fake = gatewayKubectl(true, 100);
	try {
		await assert.rejects(gatewayApi(tmpdir(), 0), /gateway-api-crd/u);
		assert.ok(!fake.calls().some((call) => call.startsWith("apply")));
	} finally {
		fake.restore();
	}
});

await test("on a cluster other than k3s, definitions that it already has stay as they are", async () => {
	const fake = gatewayKubectl(false, 0);
	try {
		await gatewayApi(tmpdir(), 0);
		assert.deepEqual(fake.calls(), ["get --raw /version", "get crd -o name"]);
	} finally {
		fake.restore();
	}
});
