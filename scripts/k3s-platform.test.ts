import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { once } from "node:events";
import {
	cpSync,
	existsSync,
	mkdirSync,
	mkdtempSync,
	readFileSync,
	rmSync,
	symlinkSync,
	writeFileSync,
} from "node:fs";
import { createServer } from "node:net";
import { tmpdir } from "node:os";
import path from "node:path";
import { test, type TestContext } from "node:test";
import { fileURLToPath } from "node:url";

import { parse, parseAllDocuments } from "yaml";

import { durationSeconds, gatewayCertificate } from "./kubernetes-cluster.ts";
import { gvisorPin } from "./lib/gvisor-pin.ts";
import { isRecord } from "./lib/json.ts";

const PLATFORM = fileURLToPath(new URL("../deploy/platform/", import.meta.url));
/**
 * Skips a test that runs k3s-install.sh on Windows. The script runs only on the Linux host that k3s
 * needs, and the Linux legs run the test. In Git Bash on the Windows runner each process that the
 * script starts is so much slower that a run can pass its time limit.
 */
function skipsOnWindows(t: TestContext): boolean {
	if (process.platform !== "win32") {
		return false;
	}
	t.skip("k3s-install.sh runs only on Linux");
	return true;
}
const read = (file: string) => readFileSync(path.join(PLATFORM, file), "utf8");
const documents = (source: string) =>
	parseAllDocuments(source)
		.map((document) => document.toJS() as unknown)
		.filter(isRecord);
const digest = (character: string) => `@sha256:${character.repeat(64)}`;
const named = (resources: Record<string, unknown>[], kind: string, name: string) =>
	resources.find(
		(resource) =>
			resource.kind === kind && isRecord(resource.metadata) && resource.metadata.name === name,
	);

await test("the kubelet reserves memory for k3s and the host, and states every hard eviction signal", () => {
	const [kubelet] = documents(read("k3s-kubelet.yaml"));
	assert.ok(kubelet);
	assert.deepEqual(kubelet.kubeReserved, { cpu: "250m", memory: "1Gi" });
	assert.deepEqual(kubelet.systemReserved, { cpu: "250m", memory: "512Mi" });
	// A partial map sets the signals that it leaves out to zero, so each Linux signal is stated.
	assert.deepEqual(
		Object.keys(isRecord(kubelet.evictionHard) ? kubelet.evictionHard : {}).toSorted(),
		[
			"imagefs.available",
			"imagefs.inodesFree",
			"memory.available",
			"nodefs.available",
			"nodefs.inodesFree",
		],
	);
});

await test("the node policy keeps only hard eviction and bounds logs, images, and swap", () => {
	const [policy] = documents(read("k3s-kubelet.yaml"));
	assert.ok(policy);
	assert.deepEqual(policy.evictionHard, {
		"memory.available": "256Mi",
		"nodefs.available": "10%",
		"nodefs.inodesFree": "5%",
		"imagefs.available": "15%",
		"imagefs.inodesFree": "5%",
	});
	assert.deepEqual(policy.evictionSoft, {});
	assert.deepEqual(policy.evictionSoftGracePeriod, {});
	assert.equal(policy.evictionMaxPodGracePeriod, undefined);
	assert.deepEqual(policy.evictionMinimumReclaim, { "memory.available": "256Mi" });
	assert.equal(policy.evictionPressureTransitionPeriod, "5m0s");
	assert.deepEqual(policy.enforceNodeAllocatable, ["pods"]);
	assert.equal(policy.failSwapOn, true);
	assert.deepEqual(policy.memorySwap, { swapBehavior: "NoSwap" });
	assert.equal(policy.containerLogMaxSize, "10Mi");
	assert.equal(policy.containerLogMaxFiles, 5);
	assert.equal(policy.imageGCHighThresholdPercent, 75);
	assert.equal(policy.imageGCLowThresholdPercent, 65);
	const journal = read("k3s-journald.conf");
	assert.match(journal, /^SystemMaxUse=512M$/mu);
	assert.match(journal, /^RuntimeMaxUse=128M$/mu);
	assert.match(journal, /^MaxRetentionSec=7day$/mu);
});

/** Quantities as the platform files and the sizing page write them: millicores and whole MiB. */
const millicores = (value: unknown) => {
	const cpu = String(value);
	return cpu.endsWith("m") ? Number(cpu.slice(0, -1)) : Number(cpu) * 1000;
};
const mebibytes = (value: unknown) =>
	Number(/^(?<count>\d+)Mi$/u.exec(String(value))?.groups?.count);
await test("the single-node profile reserves the platform's own requests, as the sizing page names them", () => {
	const traefik = named(documents(read("k3s-platform.yaml")), "HelmChart", "traefik");
	assert.ok(traefik && isRecord(traefik.spec));
	const traefikValues: unknown = parse(String(traefik.spec.valuesContent));
	assert.ok(isRecord(traefikValues) && isRecord(traefikValues.resources));
	const controller = named(
		documents(read("k3s-agent-sandbox.yaml")),
		"Deployment",
		"agent-sandbox-controller",
	);
	const controllerSpec: unknown = isRecord(controller?.spec) ? controller.spec.template : undefined;
	const container: unknown =
		isRecord(controllerSpec) &&
		isRecord(controllerSpec.spec) &&
		Array.isArray(controllerSpec.spec.containers)
			? controllerSpec.spec.containers[0]
			: undefined;
	assert.ok(isRecord(container) && isRecord(container.resources));
	const sizing = readFileSync(new URL("../docs/admin/sizing.mdx", import.meta.url), "utf8");
	const documented = (workload: string) => {
		const row = new RegExp(
			`^\\| ${workload} \\| (?<cpu>\\d+m) CPU, (?<memory>\\d+Mi) \\|`,
			"mu",
		).exec(sizing)?.groups;
		assert.ok(
			row?.cpu !== undefined && row.memory !== undefined,
			`docs/admin/sizing.mdx names ${workload}`,
		);
		return { cpu: millicores(row.cpu), memory: mebibytes(row.memory) };
	};
	const fromFile = (resources: Record<string, unknown>) => {
		assert.ok(isRecord(resources.requests));
		return {
			cpu: millicores(resources.requests.cpu),
			memory: mebibytes(resources.requests.memory),
		};
	};
	const parts = [
		{ name: "Traefik", requests: fromFile(traefikValues.resources) },
		{ name: "The agent-sandbox controller", requests: fromFile(container.resources) },
		// k3s's own manifest at the pinned version: the page states it, and nothing here can read it.
		{ name: "CoreDNS", requests: documented("CoreDNS") },
	];
	for (const part of parts.slice(0, 2)) {
		assert.deepEqual(documented(part.name), part.requests, part.name);
	}
	const small: unknown = parse(
		readFileSync(
			new URL("../deploy/chart/hephaestus/profiles/small.yaml", import.meta.url),
			"utf8",
		),
	);
	const outside =
		isRecord(small) && isRecord(small.sandbox) && isRecord(small.sandbox.budget)
			? small.sandbox.budget.outsideRelease
			: undefined;
	assert.ok(isRecord(outside));
	assert.deepEqual(
		{ cpu: millicores(outside.cpu), memory: mebibytes(outside.memory) },
		{
			cpu: parts.reduce((total, part) => total + part.requests.cpu, 0),
			memory: parts.reduce((total, part) => total + part.requests.memory, 0),
		},
	);
});

await test("a Go duration reads in seconds, and anything else is refused", () => {
	assert.equal(durationSeconds("5m0s"), durationSeconds("5m"));
	assert.equal(durationSeconds("1h2m3s"), 3723);
	assert.throws(() => durationSeconds("5 minutes"), /not a duration/u);
});

/** `helm template` of the small profile, the one-host values and a site.yaml, as k3s-install.sh installs them. */
function renderOneHost(extra: Record<string, unknown> = {}, siteValues?: unknown) {
	const chart = fileURLToPath(new URL("../deploy/chart/hephaestus/", import.meta.url));
	const directory = mkdtempSync(path.join(tmpdir(), "hephaestus-k3s-"));
	try {
		// The release chart carries these values; the source chart names no image.
		const release = {
			release: { version: "v0.95.0", commit: "c".repeat(40) },
			images: {
				agent: `ghcr.io/hephaestus-build/agent${digest("1")}`,
				alertmanager: `docker.io/prom/alertmanager${digest("6")}`,
				server: `ghcr.io/hephaestus-build/server${digest("2")}`,
				postgres: `ghcr.io/hephaestus-build/postgres${digest("4")}`,
				"postgres-exporter": `docker.io/prometheuscommunity/postgres-exporter${digest("9")}`,
				"victoria-metrics": `docker.io/victoriametrics/victoria-metrics${digest("7")}`,
				vmalert: `docker.io/victoriametrics/vmalert${digest("8")}`,
			},
		};
		const site = siteValues ?? {
			host: "hephaestus.example.com",
			networkPolicy: { kubernetesApi: { cidr: "192.168.5.15/32", port: 6443 }, ...extra },
		};
		const releaseFile = path.join(directory, "release.yaml");
		const siteFile = path.join(directory, "site.yaml");
		writeFileSync(releaseFile, JSON.stringify(release));
		writeFileSync(siteFile, JSON.stringify(site));
		const result = spawnSync(
			"helm",
			[
				"template",
				"hephaestus",
				chart,
				"--namespace",
				"hephaestus",
				"--values",
				path.join(chart, "profiles", "small.yaml"),
				"--values",
				releaseFile,
				"--values",
				path.join(PLATFORM, "k3s-values.yaml"),
				"--values",
				siteFile,
			],
			{ encoding: "utf8", timeout: 30_000 },
		);
		assert.equal(result.status, 0, result.stderr);
		return { text: result.stdout, resources: documents(result.stdout) };
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
}

/** The egress rules of the server's own NetworkPolicy. */
const serverEgress = (resources: Record<string, unknown>[]) => {
	const policy = named(resources, "NetworkPolicy", "hephaestus-server");
	assert.ok(policy && isRecord(policy.spec) && Array.isArray(policy.spec.egress));
	return policy.spec.egress.filter(isRecord);
};

await test("the one-host values bind the release to the platform, with reviews on", () => {
	const { text, resources } = renderOneHost();
	const route = named(resources, "HTTPRoute", "hephaestus-route");
	assert.ok(route && isRecord(route.spec));
	assert.deepEqual(route.spec.parentRefs, [
		{ name: "traefik-gateway", namespace: "traefik", sectionName: "websecure" },
	]);
	// The certificate that k3s-certificates.yaml issues names the host the roles connect to.
	assert.match(
		text,
		/postgresql:\/\/hephaestus-postgresql\.hephaestus\.svc:5432\/hephaestus\?sslmode=verify-full/u,
	);
	assert.match(read("k3s-certificates.yaml"), /- hephaestus-postgresql\.hephaestus\.svc\n/u);
	const server = named(resources, "Deployment", "hephaestus-server");
	assert.ok(server, "the server runs");
	assert.match(JSON.stringify(server), /"name":"AGENT_ENABLED","value":"true"/u);
	assert.match(JSON.stringify(server), /"name":"GIT_CHECKOUT_ENABLED","value":"true"/u);
	assert.ok(!JSON.stringify(serverEgress(resources)).includes('"traefik"'));
});

await test("modelGatewayPorts lets the server reach the Gateway Pods on those ports only", () => {
	const { resources } = renderOneHost({ modelGatewayPorts: [8443] });
	const rules = serverEgress(resources).filter((rule) =>
		JSON.stringify(rule).includes('"traefik"'),
	);
	assert.deepEqual(
		rules.map((rule) => rule.ports),
		[[{ port: 8443, protocol: "TCP" }]],
	);
});

await test("the platform add-ons run at a priority that the release's roles cannot preempt", () => {
	const platform = documents(read("k3s-platform.yaml"));
	const values = (name: string) => {
		const chart = named(platform, "HelmChart", name);
		assert.ok(chart && isRecord(chart.spec), `${name} is missing`);
		const parsed: unknown = parse(String(chart.spec.valuesContent));
		assert.ok(isRecord(parsed), `${name} has no values`);
		return parsed;
	};
	assert.equal(values("traefik").priorityClassName, "system-cluster-critical");
	const certManager = values("cert-manager");
	assert.ok(isRecord(certManager.global));
	assert.equal(certManager.global.priorityClassName, "system-cluster-critical");
	// A preempted or evicted agent-sandbox controller creates no sandbox until it runs again.
	const controller = named(
		documents(read("k3s-agent-sandbox.yaml")),
		"Deployment",
		"agent-sandbox-controller",
	);
	assert.ok(controller && isRecord(controller.spec) && isRecord(controller.spec.template));
	const pod = controller.spec.template.spec;
	assert.ok(isRecord(pod) && Array.isArray(pod.containers));
	assert.equal(pod.priorityClassName, "system-cluster-critical");
	const [container] = pod.containers as unknown[];
	assert.ok(isRecord(container) && isRecord(container.resources));
	assert.ok(isRecord(container.resources.requests) && isRecord(container.resources.limits));
	assert.equal(
		typeof container.resources.limits.memory,
		"string",
		"the controller has no memory limit",
	);
});

await test("the Gateway, its certificate, the installer and the smoke name one namespace", async () => {
	const platform = documents(read("k3s-platform.yaml"));
	const traefik = named(platform, "HelmChart", "traefik");
	assert.ok(traefik && isRecord(traefik.spec));
	const namespace = String(traefik.spec.targetNamespace);
	// The smoke reads the certificate's Secret where this returns it.
	assert.deepEqual(await gatewayCertificate(read("k3s-certificates.yaml")), {
		namespace,
		secretName: "hephaestus-tls",
	});
	assert.match(read("k3s-install.sh"), new RegExp(`^GATEWAY_NAMESPACE=${namespace}$`, "mu"));
	const issuer = named(documents(read("k3s-certificates.yaml")), "ClusterIssuer", "gateway");
	assert.match(JSON.stringify(issuer), new RegExp(`"namespace":"${namespace}"`, "u"));
	assert.match(
		read("k3s-values.yaml"),
		new RegExp(`namespace: ${namespace}\\n\\s+sectionName`, "u"),
	);
});

/** The certificates file that k3s-install.sh would install for these arguments. */
function rendered(...args: string[]) {
	return renderedAt(PLATFORM, ...args);
}

function renderedAt(platform: string, ...args: string[]) {
	return installerAt(platform, ...args, "--render-certificates");
}

function installerAt(platform: string, ...args: string[]) {
	return runInstaller(platform, "--version", "0.95.0", ...args);
}

function runInstaller(platform: string, ...args: string[]) {
	const result = spawnSync("sh", [path.join(platform, "k3s-install.sh"), ...args], {
		encoding: "utf8",
		timeout: 30_000,
		env: {
			...process.env,
			PATH: `${path.join(platform, "bin")}${path.delimiter}${process.env.PATH ?? ""}`,
		},
	});
	return { status: result.status, stderr: result.stderr, resources: documents(result.stdout) };
}

await test("the installer accepts RC versions and refuses malformed candidate numbers", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	for (const version of ["1.0.0-rc.1", "1.0.0-rc.10"]) {
		assert.equal(
			rendered("--host", "heph.example.org", "--email", "ops@example.org", "--version", version)
				.status,
			0,
		);
	}
	assert.notEqual(
		rendered("--host", "heph.example.org", "--email", "ops@example.org", "--version", "1.0.0-rc.01")
			.status,
		0,
	);
});

/** The Traefik values and the redirect route of the k3s-platform.yaml that the installer would install. */
function renderedTraefik(...args: string[]) {
	const result = spawnSync(
		"sh",
		[path.join(PLATFORM, "k3s-install.sh"), "--version", "0.95.0", ...args, "--render-platform"],
		{ encoding: "utf8", timeout: 30_000 },
	);
	assert.equal(result.status, 0, result.stderr);
	const traefik = named(documents(result.stdout), "HelmChart", "traefik");
	assert.ok(traefik && isRecord(traefik.spec));
	const values: unknown = parse(String(traefik.spec.valuesContent));
	assert.ok(isRecord(values) && isRecord(values.gateway) && isRecord(values.gateway.listeners));
	assert.ok(Array.isArray(values.extraObjects));
	return {
		text: result.stdout,
		listeners: values.gateway.listeners,
		extraObjects: values.extraObjects,
	};
}

await test("Traefik watches only Gateway API resources", () => {
	const traefik = named(documents(read("k3s-platform.yaml")), "HelmChart", "traefik");
	assert.ok(traefik && isRecord(traefik.spec));
	const values: unknown = parse(String(traefik.spec.valuesContent));
	assert.ok(isRecord(values));
	// The chart turns on its Traefik resource provider unless the values turn it off.
	assert.deepEqual(values.providers, {
		kubernetesGateway: { enabled: true },
		kubernetesIngress: { enabled: false },
		kubernetesCRD: { enabled: false },
	});
});

await test("each extra host gets an HTTPS listener and an HTTP-01 certificate, and the redirect covers it", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const args = ["--host", "heph.example.org", "--email", "ops@example.org"];
	assert.equal(renderedTraefik(...args).text, read("k3s-platform.yaml"));
	const extra = ["--extra-host", "old.example.org", "--extra-host", "alias.example.org"];
	const { listeners, extraObjects } = renderedTraefik(...args, ...extra);
	const shipped = renderedTraefik(...args).listeners;
	assert.deepEqual(listeners.websecure, shipped.websecure);
	assert.deepEqual(listeners.web, shipped.web);
	for (const host of ["old.example.org", "alias.example.org"]) {
		assert.deepEqual(listeners[host], {
			port: 8443,
			protocol: "HTTPS",
			hostname: host,
			namespacePolicy: { from: "All" },
			certificateRefs: [{ name: `${host}-tls` }],
		});
	}
	// The redirect names no host, so it answers plain HTTP for every listener.
	const redirect = extraObjects.find(isRecord);
	assert.ok(redirect && isRecord(redirect.spec));
	assert.equal(redirect.spec.hostnames, undefined);
	assert.deepEqual(redirect.spec.parentRefs, [{ name: "traefik-gateway", sectionName: "web" }]);

	for (const certificates of [
		rendered(...args, ...extra),
		rendered(...args, ...extra, "--public-workspace-hosts", "--dns01-issuer", "zone-dns"),
	]) {
		assert.equal(certificates.status, 0, certificates.stderr);
		for (const host of ["old.example.org", "alias.example.org"]) {
			const certificate = named(certificates.resources, "Certificate", `${host}-tls`);
			assert.ok(certificate && isRecord(certificate.metadata) && isRecord(certificate.spec));
			assert.equal(certificate.metadata.namespace, "traefik");
			assert.deepEqual(certificate.spec, {
				secretName: `${host}-tls`,
				dnsNames: [host],
				issuerRef: { kind: "ClusterIssuer", name: "gateway" },
			});
		}
	}

	const custom = path.join(
		mkdtempSync(path.join(tmpdir(), "hephaestus-extra-")),
		"certificates.yaml",
	);
	writeFileSync(custom, read("k3s-certificates.yaml"));
	try {
		for (const [refused, message] of [
			[["--extra-host", "old.example.org", "--extra-host", "old.example.org"], /given twice/u],
			[["--extra-host", "heph.example.org"], /is the --host/u],
			[
				[
					"--extra-host",
					"acme.heph.example.org",
					"--public-workspace-hosts",
					"--dns01-issuer",
					"zone",
				],
				/is a workspace host of heph\.example\.org/u,
			],
			[["--extra-host", "Old.example.org"], /lowercase DNS name/u],
			[["--extra-host", ""], /one lowercase DNS name/u],
			[["--extra-host", "*"], /one lowercase DNS name/u],
			[["--extra-host", "a.example.org b.example.org"], /one lowercase DNS name/u],
			[
				["--extra-host", `${"a".repeat(63)}.${"b".repeat(63)}.${"c".repeat(63)}.${"d".repeat(58)}`],
				/at most 249/u,
			],
			[
				["--extra-host", "old.example.org", "--certificates", custom],
				/put the certificates of extra hosts/u,
			],
		] as const) {
			const result = rendered(...args, ...refused);
			assert.notEqual(result.status, 0, refused.join(" "));
			assert.match(result.stderr, message);
		}
	} finally {
		rmSync(path.dirname(custom), { recursive: true, force: true });
	}
});

await test("the node options take only an address and a DNS name", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const args = ["--host", "heph.example.org", "--email", "ops@example.org"];
	for (const node of [
		["--node-ip", "192.0.2.10"],
		["--node-ip", "192.0.2.10,2001:db8::10"],
		["--node-name", "node-1.example.org"],
	]) {
		assert.equal(rendered(...args, ...node).status, 0, node.join(" "));
	}
	for (const node of [
		["--node-ip", "192.0.2.10 --disable=coredns"],
		["--node-ip", "a,b,c"],
		["--node-name", "Node_1"],
		["--node-name", 'node"1'],
	]) {
		assert.notEqual(rendered(...args, ...node).status, 0, node.join(" "));
	}
});

await test("workspace certificates use DNS-01, and backup Jobs get their own client identity", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const result = rendered(
		"--host",
		"heph.example.org",
		"--email",
		"ops@example.org",
		"--public-workspace-hosts",
		"--dns01-issuer",
		"zone-dns",
	);
	assert.equal(result.status, 0, result.stderr);
	const { resources } = result;
	const gateway = named(resources, "Certificate", "hephaestus-tls");
	assert.ok(gateway && isRecord(gateway.spec) && isRecord(gateway.spec.issuerRef));
	assert.deepEqual(gateway.spec.dnsNames, ["heph.example.org", "*.heph.example.org"]);
	assert.equal(gateway.spec.issuerRef.name, "zone-dns");
	const backup = named(resources, "Certificate", "hephaestus-postgresql-backup-tls");
	assert.ok(
		backup &&
			isRecord(backup.spec) &&
			isRecord(backup.spec.issuerRef) &&
			Array.isArray(backup.spec.usages),
	);
	assert.equal(backup.spec.commonName, "hephaestus-backup");
	assert.equal(backup.spec.issuerRef.name, "hephaestus-postgresql-ca");
	assert.ok(backup.spec.usages.includes("client auth"));
	assert.notEqual(
		rendered("--host", "heph.example.org", "--email", "ops@example.org", "--public-workspace-hosts")
			.status,
		0,
	);
});

await test(
	"the installer writes the operator's host and address, and the staging service on request",
	{ skip: process.platform === "win32" },
	() => {
		const acme = (resources: Record<string, unknown>[]) => {
			const issuer = named(resources, "ClusterIssuer", "gateway");
			assert.ok(issuer && isRecord(issuer.spec) && isRecord(issuer.spec.acme));
			return issuer.spec.acme;
		};
		const production = rendered("--host", "hephaestus.example.org", "--email", "ops@example.org");
		assert.equal(production.status, 0, production.stderr);
		assert.equal(
			acme(production.resources).server,
			"https://acme-v02.api.letsencrypt.org/directory",
		);
		assert.equal(acme(production.resources).email, "ops@example.org");
		const certificate = named(production.resources, "Certificate", "hephaestus-tls");
		assert.ok(certificate && isRecord(certificate.spec));
		assert.deepEqual(certificate.spec.dnsNames, ["hephaestus.example.org"]);
		const staging = rendered("--host", "h.example.org", "--email", "a@example.org", "--staging");
		assert.equal(staging.status, 0, staging.stderr);
		assert.equal(
			acme(staging.resources).server,
			"https://acme-staging-v02.api.letsencrypt.org/directory",
		);
		// A sed metacharacter never reaches sed.
		assert.notEqual(rendered("--host", "a.example.org", "--email", "a|b@example.org").status, 0);
		assert.notEqual(rendered("--host", "a&b.example.org", "--email", "a@example.org").status, 0);
	},
);

const nodeStatus = {
	capacity: { memory: "16372036Ki", cpu: "4" },
	allocatable: { memory: "14537028Ki", cpu: "3500m" },
	nodeInfo: { osImage: "Ubuntu 24.04.4 LTS", kernelVersion: "6.8.0-100-generic" },
};

/**
 * Run the installer's operator-facing check against recorded API responses, with real Helm parsing.
 * The check asks 31 times before it refuses. `once` answers its first question whole and then gives
 * no node, so only the first attempt compares. `always` compares in each attempt, and `settling`
 * gives the state of a node before a restart until its second configz.
 */
function checkKubelet(
	live: Record<string, unknown>,
	status: Record<string, unknown> = nodeStatus,
	args: readonly string[] = [],
	answers: "once" | "always" | "settling" = "once",
) {
	const directory = mkdtempSync(path.join(tmpdir(), "hephaestus-kubelet-"));
	try {
		cpSync(PLATFORM, directory, { recursive: true });
		writeFileSync(path.join(directory, "site.yaml"), "publicWorkspaceHosts:\n  enabled: true\n");
		writeFileSync(path.join(directory, "configz.json"), JSON.stringify({ kubeletconfig: live }));
		writeFileSync(
			path.join(directory, "nodes.json"),
			JSON.stringify({ items: [{ metadata: { name: "one-host" }, status }] }),
		);
		if (answers === "settling") {
			writeFileSync(path.join(directory, "settling"), "");
			writeFileSync(
				path.join(directory, "stale-nodes.json"),
				JSON.stringify({
					items: [
						{ metadata: { name: "one-host" }, status: { ...status, allocatable: status.capacity } },
					],
				}),
			);
		}
		writeFileSync(path.join(directory, "sleep"), "#!/bin/sh\nexit 0\n", { mode: 0o755 });
		const calls = path.join(directory, "calls");
		writeFileSync(calls, "");
		writeFileSync(
			path.join(directory, "kubectl"),
			`#!/bin/sh
set -eu
printf '%s\\n' "$*" >> "$KUBELET_FIXTURE/calls"
case "$*" in
'get nodes -o json')
if [ -f "$KUBELET_FIXTURE/answered" ]; then exit 1; fi
if [ -f "$KUBELET_FIXTURE/settling" ]; then cat "$KUBELET_FIXTURE/stale-nodes.json"; exit 0; fi
cat "$KUBELET_FIXTURE/nodes.json" ;;
'get --raw /api/v1/nodes/one-host/proxy/configz')
if [ -f "$KUBELET_FIXTURE/settling" ]; then
 if [ ! -f "$KUBELET_FIXTURE/body-ready" ]; then touch "$KUBELET_FIXTURE/body-ready"; exit 1; fi
 rm "$KUBELET_FIXTURE/settling"
fi
if [ "$KUBELET_ANSWERS" = once ]; then : > "$KUBELET_FIXTURE/answered"; fi
cat "$KUBELET_FIXTURE/configz.json" ;;
*) echo "unexpected cluster command" >&2; exit 1 ;;
esac
`,
			{ mode: 0o755 },
		);
		const result = spawnSync(
			"sh",
			[path.join(directory, "k3s-install.sh"), "--verify-kubelet", ...args],
			{
				encoding: "utf8",
				timeout: 30_000,
				env: {
					...process.env,
					PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
					KUBELET_FIXTURE: directory,
					KUBELET_ANSWERS: answers,
				},
			},
		);
		return { ...result, calls: readFileSync(calls, "utf8").trim().split("\n").filter(Boolean) };
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
}

await test("the operator can repeat the effective-policy check without a cluster mutation", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const [wanted] = documents(read("k3s-kubelet.yaml"));
	assert.ok(wanted);
	for (let run = 0; run < 2; run += 1) {
		const result = checkKubelet({
			...wanted,
			address: "0.0.0.0",
			authentication: { anonymous: { enabled: false } },
		});
		assert.equal(result.status, 0, result.stderr);
		assert.match(result.stdout, /Effective kubelet policy and node allocatable match/u);
		assert.deepEqual(result.calls, [
			"get nodes -o json",
			"get --raw /api/v1/nodes/one-host/proxy/configz",
		]);
	}
});

await test("an overridden or absent kubelet budget stops the upgrade check", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const [wanted] = documents(read("k3s-kubelet.yaml"));
	assert.ok(wanted);
	for (const [key, value, answers] of [
		["kubeReserved", null, "always"],
		["evictionSoft", { "memory.available": "1Gi" }, "once"],
		["failSwapOn", false, "once"],
		["enforceNodeAllocatable", ["pods", "system-reserved"], "once"],
		["imageGCHighThresholdPercent", 85, "once"],
		["containerLogMaxFiles", 20, "once"],
	] as const) {
		const result = checkKubelet({ ...wanted, [key]: value }, nodeStatus, [], answers);
		assert.notEqual(result.status, 0, key);
		assert.match(result.stderr, /effective kubelet policy differs/u);
		assert.ok(result.stderr.includes(key), result.stderr);
		assert.match(result.stderr, /did not converge after 31 attempts/u);
		assert.equal(result.calls.filter((call) => call === "get nodes -o json").length, 31);
	}
});

await test("allocatable matches measured capacity less reserves and the hard floor", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const [wanted] = documents(read("k3s-kubelet.yaml"));
	assert.ok(wanted);
	const capacity = { memory: "16Gi", cpu: "4000m" };
	const correct = { memory: "14592Mi", cpu: "3.5" };
	assert.equal(checkKubelet(wanted, { ...nodeStatus, capacity, allocatable: correct }).status, 0);
	for (const allocatable of [
		{ ...correct, memory: "16Gi" },
		{ ...correct, memory: "13568Mi" },
		{ ...correct, cpu: "4" },
		{ cpu: "3500m" },
	]) {
		const result = checkKubelet(wanted, { ...nodeStatus, capacity, allocatable });
		assert.notEqual(result.status, 0);
		assert.match(result.stderr, /node allocatable does not enforce/u);
	}
});

await test("soft eviction cannot be re-enabled through a startup override", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const [wanted] = documents(read("k3s-kubelet.yaml"));
	assert.ok(wanted);
	for (const key of ["evictionSoft", "evictionSoftGracePeriod"]) {
		for (const value of [null, {}]) {
			const allowed = checkKubelet({ ...wanted, [key]: value });
			assert.equal(allowed.status, 0, allowed.stderr);
		}
		const refused = checkKubelet({ ...wanted, [key]: { "memory.available": "1Gi" } });
		assert.notEqual(refused.status, 0);
		assert.match(refused.stderr, /effective kubelet policy differs/u);
	}
});

await test("an unknown host requires explicit qualification override without skipping resource checks", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const [wanted] = documents(read("k3s-kubelet.yaml"));
	assert.ok(wanted);
	for (const nodeInfo of [
		{ osImage: "Ubuntu 26.04.1 LTS", kernelVersion: "7.0.0-34-generic" },
		{ osImage: "Ubuntu 24.04.4 LTS", kernelVersion: "7.0.0-34-generic" },
		{ osImage: "Debian GNU/Linux 13", kernelVersion: "6.8.0-100-generic" },
		{},
	]) {
		const status = { ...nodeStatus, nodeInfo };
		const refused = checkKubelet(wanted, status);
		assert.notEqual(refused.status, 0);
		assert.match(refused.stderr, /unqualified host/u);
		const allowed = checkKubelet(wanted, status, ["--allow-unqualified-host"]);
		assert.equal(allowed.status, 0, allowed.stderr);
		assert.match(allowed.stderr, /explicit host qualification override/u);
		const badPolicy = checkKubelet({ ...wanted, kubeReserved: null }, status, [
			"--allow-unqualified-host",
		]);
		assert.notEqual(badPolicy.status, 0);
		assert.match(badPolicy.stderr, /effective kubelet policy differs/u);
	}
});

await test("verification waits for configz and refreshed allocatable after restart", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const [wanted] = documents(read("k3s-kubelet.yaml"));
	assert.ok(wanted);
	const result = checkKubelet(wanted, nodeStatus, [], "settling");
	assert.equal(result.status, 0, result.stderr);
	assert.match(result.stdout, /Effective kubelet policy and node allocatable match/u);
	assert.equal(result.calls.filter((call) => call === "get nodes -o json").length, 3);
	assert.equal(
		result.calls.filter((call) => call === "get --raw /api/v1/nodes/one-host/proxy/configz").length,
		3,
	);
});

function installerProbe(helm: string) {
	const fixture = platformWith({
		// Permit only the release read and sudo credential check, never a host mutation.
		sudo: `#!/bin/sh
case "$1" in
-v) exit 0 ;;
test) exit 1 ;;
find) exit 0 ;;
k3s) printf 'probe-host' ;;
*helm) shift; exec "$(dirname "$0")/helm" "$@" ;;
*) echo "unexpected host mutation" >&2; exit 97 ;;
esac
`,
		helm,
		k3s: "#!/bin/sh\nexit 0\n",
		systemctl: "#!/bin/sh\nexit 0\n",
		hostname: "#!/bin/sh\nprintf 'probe-host\\n'\n",
		sysctl: "#!/bin/sh\nprintf '1\\n'\n",
		// A permitted release stops at the first host check, before any host mutation.
		awk: "#!/bin/sh\nprintf '1'\n",
		cosign: "#!/bin/sh\nexit 97\n",
		getent: "#!/bin/sh\nexit 97\n",
		ss: "#!/bin/sh\nexit 97\n",
	});
	writeFileSync(
		path.join(fixture.directory, "site.yaml"),
		"config: {github: {oauthClientId: example}}\n",
	);
	return fixture;
}

await test(
	"a first install without k3s reaches host checks without reading a release",
	{ skip: process.platform === "win32" },
	() => {
		const fixture = installerProbe(`#!/bin/sh
case "$1" in
version) printf 'v4.0.0' ;;
template) printf 'loginProvider: found' ;;
*) echo 'unexpected release read' >&2; exit 97 ;;
esac
`);
		try {
			const bin = path.join(fixture.directory, "bin");
			rmSync(path.join(bin, "k3s"));
			// A closed PATH proves the absent-k3s path even on a developer's installed cluster.
			for (const tool of [
				"sh",
				"curl",
				"jq",
				"openssl",
				"sha256sum",
				"sha512sum",
				"bzip2",
				"grep",
				"dirname",
				"mktemp",
				"mkdir",
				"rm",
			]) {
				const real = spawnSync("sh", ["-c", 'command -v "$1"', "sh", tool], {
					encoding: "utf8",
				}).stdout.trim();
				assert.ok(real, tool);
				symlinkSync(real, path.join(bin, tool));
			}
			const result = spawnSync(
				"sh",
				[
					path.join(fixture.directory, "k3s-install.sh"),
					"--version",
					"0.95.0",
					"--host",
					"heph.example.org",
					"--email",
					"ops@example.org",
					"--standard-certificates",
				],
				{ encoding: "utf8", timeout: 30_000, env: { ...process.env, PATH: bin } },
			);
			assert.equal(result.status, 1, result.stderr);
			assert.match(result.stderr, /swap is active/u);
			assert.doesNotMatch(result.stderr, /unexpected/u);
			assert.equal(existsSync(path.join(bin, "queries")), false);
		} finally {
			fixture.done();
		}
	},
);

await test(
	"real Helm accepts the release probe and reports cluster access failures",
	{ skip: process.platform === "win32" },
	async () => {
		const listener = createServer();
		const listening = once(listener, "listening");
		listener.listen(0, "127.0.0.1");
		await listening;
		const address = listener.address();
		assert.ok(address !== null && typeof address !== "string");
		const closed = once(listener, "close");
		listener.close();
		await closed;
		const realHelm = spawnSync("sh", ["-c", "command -v helm"], { encoding: "utf8" }).stdout.trim();
		assert.ok(realHelm);
		const quotedHelm = `'${realHelm.replaceAll("'", String.raw`'\''`)}'`;
		const fixture = installerProbe(`#!/bin/sh
if [ "$1" = --kubeconfig ]; then
  shift 2
  exec ${quotedHelm} --kubeconfig "$(dirname "$0")/kubeconfig" "$@"
fi
exec ${quotedHelm} "$@"
`);
		try {
			writeFileSync(
				path.join(fixture.directory, "bin", "kubeconfig"),
				JSON.stringify({
					apiVersion: "v1",
					kind: "Config",
					clusters: [{ name: "closed", cluster: { server: `http://127.0.0.1:${address.port}` } }],
					contexts: [{ name: "closed", context: { cluster: "closed" } }],
					"current-context": "closed",
				}),
			);
			const result = installerAt(
				fixture.directory,
				"--host",
				"heph.example.org",
				"--email",
				"ops@example.org",
				"--standard-certificates",
			);
			assert.equal(result.status, 1, result.stderr);
			assert.match(result.stderr, /connect: connection refused/u);
			assert.match(result.stderr, /cannot read the installed release/u);
			assert.doesNotMatch(result.stderr, /unknown flag|unexpected host mutation/u);
		} finally {
			fixture.done();
		}
	},
);

await test(
	"the installer refuses release changes and uncertain release state before host changes",
	{ skip: process.platform === "win32" },
	() => {
		const deployed = { status: "deployed", chart: "hephaestus-0.95.0", app_version: "0.95.0" };
		const failed = { ...deployed, status: "failed" };
		const attempt = (revision: number) => ({ ...failed, revision });
		const cases = [
			{ releases: [{ ...deployed, chart: "hephaestus-0.94.0", app_version: "0.94.0" }] },
			{
				releases: [failed],
				history: [{ ...deployed, revision: 1, status: "superseded" }, attempt(2)],
			},
			{ releases: [failed], history: [], permitted: false },
			// Another release ran its migration first.
			{
				releases: [failed],
				history: [{ ...attempt(1), chart: "hephaestus-0.94.0", app_version: "0.94.0" }, attempt(2)],
			},
			// Helm trimmed the start of the history, which could hide another release.
			{ releases: [failed], history: [attempt(11), attempt(12)] },
			{ releases: [{ ...failed, chart: "hephaestus-0.94.0" }] },
			{ releases: [{ ...deployed, status: "pending-upgrade" }] },
			{ releases: [{ ...deployed, app_version: "0.94.0" }] },
			{ releases: [{ ...deployed, chart: "hephaestus-0.94.0" }] },
			{ releases: [{}] },
			{ releases: [deployed, deployed] },
			{ releases: {}, raw: "malformed response" },
			{ releases: [], status: 1 },
			{ releases: [deployed], permitted: true },
			{ releases: [], permitted: true },
			// A first install that failed, and a retry of it, ran only this release.
			{ releases: [failed], history: [attempt(1), attempt(2)], permitted: true },
		];
		for (const scenario of cases) {
			const fixture = installerProbe(`#!/bin/sh
case "$1" in
version) printf 'v4.0.0' ;;
template) printf 'loginProvider: found' ;;
--kubeconfig)
  printf '%s\\n' "$*" >> "$(dirname "$0")/queries"
  if [ "$3" = history ]; then cat "$(dirname "$0")/history.json"; exit 0; fi
  cat "$(dirname "$0")/release.json"
  exit ${String(scenario.status ?? 0)} ;;
*) echo "unexpected Helm mutation" >&2; exit 97 ;;
esac
`);
			try {
				writeFileSync(
					path.join(fixture.directory, "bin", "release.json"),
					scenario.raw ?? JSON.stringify(scenario.releases),
				);
				writeFileSync(
					path.join(fixture.directory, "bin", "history.json"),
					JSON.stringify(scenario.history ?? []),
				);
				const result = installerAt(
					fixture.directory,
					"--host",
					"heph.example.org",
					"--email",
					"ops@example.org",
					"--standard-certificates",
				);
				assert.equal(result.status, 1, result.stderr);
				assert.doesNotMatch(result.stderr, /unexpected .* mutation/u);
				let expected = /Stopped schema upgrades.*restore the matching backup/u;
				if (scenario.permitted === true) {
					expected = /swap is active/u;
				} else if (scenario.status !== undefined && scenario.status !== 0) {
					expected = /cannot read the installed release/u;
				}
				assert.match(result.stderr, expected);
				assert.match(
					readFileSync(path.join(fixture.directory, "bin", "queries"), "utf8"),
					/list --namespace hephaestus --filter \^hephaestus\$ --output json/u,
				);
			} finally {
				fixture.done();
			}
		}
	},
);

await test(
	"the installer refuses a kernel without Yama before any host change",
	{ skip: process.platform === "win32" },
	() => {
		const fixture = installerProbe(`#!/bin/sh
echo 'unexpected Helm call' >&2; exit 97
`);
		try {
			rmSync(path.join(fixture.directory, "site.yaml"));
			writeFileSync(path.join(fixture.directory, "bin", "sysctl"), "#!/bin/sh\nexit 255\n", {
				mode: 0o755,
			});
			const result = runInstaller(
				fixture.directory,
				"--platform-only",
				"--host",
				"heph.example.org",
				"--email",
				"ops@example.org",
				"--standard-certificates",
			);
			assert.equal(result.status, 1, result.stderr);
			assert.match(result.stderr, /this kernel has no Yama/u);
			assert.doesNotMatch(result.stderr, /unexpected|swap is active/u);
		} finally {
			fixture.done();
		}
	},
);

await test(
	"--platform-only reads no release, needs no release value, and keeps the host checks",
	{ skip: process.platform === "win32" },
	() => {
		const fixture = installerProbe(`#!/bin/sh
case "$1" in
--kubeconfig) echo 'unexpected release read' >&2; exit 97 ;;
*) echo 'unexpected Helm call' >&2; exit 97 ;;
esac
`);
		try {
			// A main commit's platform folder has no site.yaml, and the run needs no login provider.
			rmSync(path.join(fixture.directory, "site.yaml"));
			const args = ["--platform-only", "--host", "heph.example.org", "--email", "ops@example.org"];
			const result = runInstaller(fixture.directory, ...args, "--standard-certificates");
			assert.equal(result.status, 1, result.stderr);
			assert.match(result.stderr, /swap is active/u);
			assert.doesNotMatch(result.stderr, /unexpected/u);
			const refusals = [
				[[...args], /--platform-only replaces the installed certificates: choose/u],
				[[...args, "--standard-certificates", "--version", "0.95.0"], /handle no release/u],
				[[...args, "--standard-certificates", "--check-platform"], /exclude each other/u],
			] as const;
			for (const [refused, message] of refusals) {
				const outcome = runInstaller(fixture.directory, ...refused);
				assert.equal(outcome.status, 1, outcome.stderr);
				assert.match(outcome.stderr, message);
			}
		} finally {
			fixture.done();
		}
	},
);

interface RunningNode {
	/** The node names that the running k3s reports. */
	nodes: string;
	args?: string[];
	version?: string;
	active?: boolean;
	/** Files of /etc/rancher/k3s/config.yaml.d, by name. */
	dropIns?: Record<string, string>;
	env?: Record<string, string>;
}

/**
 * Runs --platform-only on a host with the host name Host-1, where k3s runs `nodes`, through a sudo
 * that permits only reads and maps the host paths into a folder. The run stops at the swap check.
 */
function onRunningNode({
	nodes,
	args = [],
	version = "v1.0.0+k3s1",
	active = true,
	dropIns = {},
	env = {},
}: RunningNode) {
	const root = mkdtempSync(path.join(tmpdir(), "hephaestus-node-"));
	const directory = path.join(root, "etc/rancher/k3s/config.yaml.d");
	mkdirSync(directory, { recursive: true });
	for (const [name, contents] of Object.entries(dropIns)) {
		writeFileSync(path.join(directory, name), contents);
	}
	const fixture = platformWith({
		sudo: `#!/bin/sh
case "$1" in
-v) exit 0 ;;
k3s) shift; exec "$(dirname "$0")/k3s" "$@" ;;
find | cat | sed | test) ;;
*) echo "unexpected host mutation: $*" >&2; exit 97 ;;
esac
command=$1
shift
for argument; do
	case $argument in /etc/*) argument=$HOST_ROOT$argument ;; esac
	set -- "$@" "$argument"
	shift
done
if [ "$command" = find ]; then find "$@" | sed "s|^$HOST_ROOT||"; else exec "$command" "$@"; fi
`,
		k3s: `#!/bin/sh
case "$*" in
--version) printf 'k3s version ${version} (0123abcd)\\n' ;;
"kubectl get nodes -o jsonpath={.items[*].metadata.name}") printf '${nodes}' ;;
esac
`,
		systemctl: `#!/bin/sh\nexit ${active ? 0 : 3}\n`,
		hostname: "#!/bin/sh\nprintf 'Host-1\\n'\n",
		sysctl: "#!/bin/sh\nprintf '1\\n'\n",
		helm: "#!/bin/sh\nexit 97\n",
		awk: "#!/bin/sh\nprintf '1'\n",
		ip: "#!/bin/sh\nprintf '2: eth0    inet 192.0.2.10/24 brd 192.0.2.255 scope global eth0\\n'\n",
		getent: "#!/bin/sh\nexit 97\n",
		ss: "#!/bin/sh\nexit 97\n",
	});
	try {
		const result = spawnSync(
			"sh",
			[
				path.join(fixture.directory, "k3s-install.sh"),
				"--platform-only",
				"--host",
				"heph.example.org",
				"--email",
				"ops@example.org",
				"--standard-certificates",
				...args,
			],
			{
				encoding: "utf8",
				timeout: 30_000,
				env: {
					...process.env,
					...env,
					HOST_ROOT: root,
					PATH: `${path.join(fixture.directory, "bin")}${path.delimiter}${process.env.PATH ?? ""}`,
				},
			},
		);
		return { status: result.status, stderr: result.stderr };
	} finally {
		fixture.done();
		rmSync(root, { recursive: true, force: true });
	}
}

const SWAP = /swap is active/u;
const renamed = (from: string, to: string) =>
	new RegExp(`k3s runs the node ${from}, and this run would rename it to ${to}\\.`, "u");

await test(
	"a run keeps the name of the running k3s node",
	{ skip: process.platform === "win32" },
	() => {
		assert.match(onRunningNode({ nodes: "host-1" }).stderr, SWAP);
		const rename = onRunningNode({ nodes: "node-1" });
		assert.equal(rename.status, 1);
		assert.match(rename.stderr, renamed("node-1", "host-1"));
		assert.doesNotMatch(rename.stderr, /swap is active|unexpected/u);
		// The last node-name of the drop-ins in byte order, as k3s reads them, also from a .yml file.
		assert.match(
			onRunningNode({ nodes: "node-1", dropIns: { "99-name.yml": "node-name: node-1\n" } }).stderr,
			SWAP,
		);
		const byteOrder = { "50-Z.yaml": "node-name: node-z\n", "50-a.yaml": 'node-name: "node-a"\n' };
		for (const LC_ALL of ["C", "en_US.UTF-8"]) {
			assert.match(
				onRunningNode({ nodes: "node-a", dropIns: byteOrder, env: { LC_ALL } }).stderr,
				SWAP,
			);
			assert.match(
				onRunningNode({ nodes: "node-z", dropIns: byteOrder, env: { LC_ALL } }).stderr,
				renamed("node-z", "node-a"),
			);
		}
		const twoNodes = onRunningNode({ nodes: "host-1 agent-1" });
		assert.match(twoNodes.stderr, /runs exactly one node, and k3s has 2: host-1 agent-1/u);
		const stopped = onRunningNode({ nodes: "host-1", active: false });
		assert.equal(stopped.status, 1);
		assert.match(stopped.stderr, /k3s is installed but does not run.*journalctl -u k3s/u);
		assert.doesNotMatch(stopped.stderr, /remove/u);
		const newer = onRunningNode({ nodes: "host-1", version: "v9.0.0+k3s1" });
		assert.equal(newer.status, 1);
		assert.match(newer.stderr, /k3s v9\.0\.0\+k3s1 runs, which is newer than the pin/u);
		for (const variable of ["INSTALL_K3S_EXEC", "K3S_NODE_NAME", "K3S_CONFIG_FILE"]) {
			const inherited = onRunningNode({
				nodes: "host-1",
				env: { [variable]: "--node-name other" },
			});
			assert.equal(inherited.status, 1);
			assert.match(
				inherited.stderr,
				new RegExp(`unset ${variable}: the platform files configure k3s`, "u"),
			);
		}
		// The node options decide the name, also when they leave it out.
		const node = { "50-node.yaml": 'node-ip: "192.0.2.10"\nnode-name: "node-1"\n' };
		assert.match(onRunningNode({ nodes: "node-1", dropIns: node }).stderr, SWAP);
		assert.match(
			onRunningNode({ nodes: "node-1", dropIns: node, args: ["--node-name", "node-1"] }).stderr,
			SWAP,
		);
		assert.match(
			onRunningNode({ nodes: "node-1", dropIns: node, args: ["--node-ip", "192.0.2.10"] }).stderr,
			renamed("node-1", "host-1"),
		);
		assert.match(
			onRunningNode({ nodes: "host-1", args: ["--node-ip", "192.0.2.10"] }).stderr,
			SWAP,
		);
		// k3s reads 50-node.yaml after 50-Override.yaml, so --node-name renames the node.
		for (const LC_ALL of ["C", "en_US.UTF-8"]) {
			const override = onRunningNode({
				nodes: "node-1",
				dropIns: { "50-Override.yaml": "node-name: node-1\n" },
				args: ["--node-name", "node-2"],
				env: { LC_ALL },
			});
			assert.match(override.stderr, renamed("node-1", "node-2"));
		}
		assert.match(
			onRunningNode({ nodes: "host-1", args: ["--node-ip", "192.0.2.99"] }).stderr,
			/--node-ip 192\.0\.2\.99 is no address of this host/u,
		);
	},
);

const K3S_PIN =
	/^# pin: k3s (?<version>\S+) /mu.exec(read("k3s-platform.yaml"))?.groups?.version ?? "";

/**
 * Runs --check-platform against a host folder under `root`, through a sudo that permits only
 * reads and maps the host paths into that folder.
 */
/** What `systemctl show --property=ExecStart --value k3s` prints for a unit that runs these arguments. */
const execStart = (serviceArguments: string) =>
	`printf '{ path=/usr/local/bin/k3s ; argv[]=/usr/local/bin/k3s ${serviceArguments} ; ignore_errors=no ; start_time=[n/a] ; stop_time=[n/a] ; pid=0 ; code=(null) ; status=0/0 }\\n'`;

function checkPlatform(
	root: string,
	k3sVersion: string,
	args: string[],
	/** The body of the systemctl stub: by default, a service that starts `k3s server`. */
	systemctl = execStart("server"),
	/** What `sysctl -n kernel.yama.ptrace_scope` prints. */
	ptraceScope = "1",
) {
	const fixture = platformWith({
		sudo: `#!/bin/sh
case "$1" in
-v) exit 0 ;;
test | cmp | sed | grep) ;;
find) shift; find "$HOST_ROOT$1" "$@" | sed "s|^$HOST_ROOT||"; exit ;;
*) echo "unexpected host mutation: $*" >&2; exit 97 ;;
esac
command=$1
shift
for argument; do
	case $argument in /etc/* | /var/lib/*) argument=$HOST_ROOT$argument ;; esac
	set -- "$@" "$argument"
	shift
done
exec "$command" "$@"
`,
		k3s: `#!/bin/sh\nprintf 'k3s version ${k3sVersion} (0123abcd)\\ngo version go1.25\\n'\n`,
		systemctl: `#!/bin/sh\n${systemctl}\n`,
		sysctl: `#!/bin/sh\nprintf '%s\\n' '${ptraceScope}'\n`,
	});
	try {
		const result = spawnSync(
			"sh",
			[path.join(fixture.directory, "k3s-install.sh"), "--check-platform", ...args],
			{
				encoding: "utf8",
				timeout: 30_000,
				env: {
					...process.env,
					HOST_ROOT: root,
					PATH: `${path.join(fixture.directory, "bin")}${path.delimiter}${process.env.PATH ?? ""}`,
				},
			},
		);
		return { status: result.status, stdout: result.stdout, stderr: result.stderr };
	} finally {
		fixture.done();
	}
}

await test(
	"--check-platform names each installed platform file that differs from the source",
	{ skip: process.platform === "win32" },
	() => {
		const root = mkdtempSync(path.join(tmpdir(), "hephaestus-host-"));
		try {
			const args = ["--host", "heph.example.org", "--email", "ops@example.org"];
			const certificates = spawnSync(
				"sh",
				[
					path.join(PLATFORM, "k3s-install.sh"),
					"--version",
					"0.95.0",
					...args,
					"--render-certificates",
				],
				{ encoding: "utf8" },
			);
			assert.equal(certificates.status, 0, certificates.stderr);
			const manifests = "var/lib/rancher/k3s/server/manifests";
			const installed: Record<string, string> = {
				"etc/systemd/logind.conf.d/zz-hephaestus.conf": read("k3s-logind.conf"),
				"etc/systemd/journald.conf.d/zz-hephaestus.conf": read("k3s-journald.conf"),
				"etc/sysctl.d/99-hephaestus-ptrace-scope.conf": read("k3s-sysctl.conf"),
				"etc/rancher/k3s/config.yaml": read("k3s-config.yaml"),
				"etc/rancher/k3s/kubelet.yaml": read("k3s-kubelet.yaml"),
				"var/lib/rancher/k3s/agent/etc/containerd/config-v3.toml.tmpl": read(
					"k3s-containerd.toml.tmpl",
				),
				[`${manifests}/k3s-runtimeclass.yaml`]: read("k3s-runtimeclass.yaml"),
				[`${manifests}/k3s-platform.yaml`]: read("k3s-platform.yaml"),
				[`${manifests}/k3s-agent-sandbox.yaml`]: read("k3s-agent-sandbox.yaml"),
				[`${manifests}/hephaestus-certificates.yaml`]: certificates.stdout,
			};
			for (const [file, contents] of Object.entries(installed)) {
				mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
				writeFileSync(path.join(root, file), contents);
			}
			const equal = checkPlatform(root, K3S_PIN, args);
			assert.equal(equal.status, 0, equal.stderr);
			assert.match(equal.stdout, /Every platform file and the k3s release match/u);

			// A host whose ptrace scope drifted below 1 differs, though every file matches.
			const drifted = checkPlatform(root, K3S_PIN, args, execStart("server"), "0");
			assert.equal(drifted.status, 1);
			assert.match(drifted.stderr, /kernel\.yama\.ptrace_scope is 0/u);

			// The node drop-in is the site's own: the check shows its keys. Any other drop-in fails it.
			const dropIns = path.join(root, "etc/rancher/k3s/config.yaml.d");
			mkdirSync(dropIns);
			writeFileSync(
				path.join(dropIns, "50-node.yaml"),
				'node-ip: "192.0.2.10"\nnode-name: "node-1"\n',
			);
			const siteOwned = checkPlatform(root, K3S_PIN, args);
			assert.equal(siteOwned.status, 0, siteOwned.stderr);
			assert.match(
				siteOwned.stdout,
				/50-node\.yaml is the site's own, with the keys: node-ip node-name/u,
			);
			// Any other key in the node drop-in overrides config.yaml, and the check names only the key.
			writeFileSync(
				path.join(dropIns, "50-node.yaml"),
				'node-name: "node-1"\ndisable: [metrics-server]\n"token": s3cret\n',
			);
			const overridden = checkPlatform(root, K3S_PIN, args);
			assert.equal(overridden.status, 1);
			assert.match(
				overridden.stderr,
				/50-node\.yaml sets more than node-ip and node-name \(disable "token" \)/u,
			);
			assert.doesNotMatch(overridden.stderr, /s3cret|metrics-server/u);
			writeFileSync(
				path.join(dropIns, "50-node.yaml"),
				'node-ip: "192.0.2.10"\nnode-name: "node-1"\n',
			);
			// With node options, the check compares the drop-in with what the installer would write.
			const node = ["--node-ip", "192.0.2.10", "--node-name", "node-1"];
			assert.equal(checkPlatform(root, K3S_PIN, [...args, ...node]).status, 0);
			const otherNode = checkPlatform(root, K3S_PIN, [...args, "--node-ip", "192.0.2.10"]);
			assert.equal(otherNode.status, 1);
			assert.match(otherNode.stderr, /config\.yaml\.d\/50-node\.yaml differs/u);
			writeFileSync(path.join(dropIns, "90-flags.yml"), "kubelet-arg+:\n  - pod-max-pids=256\n");
			const override = checkPlatform(root, K3S_PIN, args);
			assert.equal(override.status, 1);
			assert.match(
				override.stderr,
				/90-flags\.yml is no platform file, and it overrides config\.yaml/u,
			);
			rmSync(dropIns, { recursive: true });

			// An extra host renders another platform file and other certificates.
			const extraHost = checkPlatform(root, K3S_PIN, [...args, "--extra-host", "old.example.org"]);
			assert.equal(extraHost.status, 1);
			assert.match(extraHost.stderr, /manifests\/k3s-platform\.yaml differs/u);
			assert.match(extraHost.stderr, /manifests\/hephaestus-certificates\.yaml differs/u);
			// A host that holds what the installer renders for the extra host passes the check.
			const withExtra = [...args, "--extra-host", "old.example.org"];
			const render = (option: string) =>
				spawnSync(
					"sh",
					[path.join(PLATFORM, "k3s-install.sh"), "--version", "0.95.0", ...withExtra, option],
					{ encoding: "utf8" },
				).stdout;
			writeFileSync(path.join(root, manifests, "k3s-platform.yaml"), render("--render-platform"));
			writeFileSync(
				path.join(root, manifests, "hephaestus-certificates.yaml"),
				render("--render-certificates"),
			);
			const extraInstalled = checkPlatform(root, K3S_PIN, withExtra);
			assert.equal(extraInstalled.status, 0, extraInstalled.stderr);
			writeFileSync(path.join(root, manifests, "k3s-platform.yaml"), read("k3s-platform.yaml"));
			writeFileSync(
				path.join(root, manifests, "hephaestus-certificates.yaml"),
				certificates.stdout,
			);

			// The same host with other options renders other certificates.
			const otherHost = checkPlatform(root, K3S_PIN, [
				"--host",
				"other.example.org",
				"--email",
				"ops@example.org",
			]);
			assert.equal(otherHost.status, 1);
			assert.match(otherHost.stderr, /manifests\/hephaestus-certificates\.yaml differs/u);
			assert.equal(otherHost.stderr.match(/warning:/gu)?.length, 1, otherHost.stderr);

			writeFileSync(
				path.join(root, "etc/rancher/k3s/config.yaml"),
				`${read("k3s-config.yaml")}node-name: edited\n`,
			);
			rmSync(path.join(root, manifests, "k3s-agent-sandbox.yaml"));
			const edited = checkPlatform(root, "v1.0.0+k3s1", args);
			assert.equal(edited.status, 1);
			assert.match(edited.stderr, /\/etc\/rancher\/k3s\/config\.yaml differs from its source/u);
			assert.match(edited.stderr, /manifests\/k3s-agent-sandbox\.yaml is missing/u);
			assert.match(edited.stderr, /k3s is not the pinned v\S+: k3s version v1\.0\.0\+k3s1/u);
			assert.equal(edited.stderr.match(/warning:/gu)?.length, 3, edited.stderr);
			assert.match(edited.stderr, /the installed platform differs from /u);
			assert.doesNotMatch(
				edited.stderr,
				/kubelet\.yaml|logind|journald|k3s-platform\.yaml|unexpected/u,
			);

			// The gVisor runtime: its containerd template and its RuntimeClass are platform files too.
			const template = path.join(
				root,
				"var/lib/rancher/k3s/agent/etc/containerd/config-v3.toml.tmpl",
			);
			writeFileSync(template, `${read("k3s-containerd.toml.tmpl")}# edited\n`);
			rmSync(path.join(root, manifests, "k3s-runtimeclass.yaml"));
			const gvisor = checkPlatform(root, K3S_PIN, args);
			assert.equal(gvisor.status, 1);
			assert.match(gvisor.stderr, /containerd\/config-v3\.toml\.tmpl differs from its source/u);
			assert.match(gvisor.stderr, /manifests\/k3s-runtimeclass\.yaml is missing/u);
			writeFileSync(template, read("k3s-containerd.toml.tmpl"));
			writeFileSync(
				path.join(root, manifests, "k3s-runtimeclass.yaml"),
				read("k3s-runtimeclass.yaml"),
			);

			// A service flag overrides config.yaml. The check names the flag and never its value.
			writeFileSync(path.join(root, "etc/rancher/k3s/config.yaml"), read("k3s-config.yaml"));
			writeFileSync(
				path.join(root, manifests, "k3s-agent-sandbox.yaml"),
				read("k3s-agent-sandbox.yaml"),
			);
			const flagged = checkPlatform(
				root,
				K3S_PIN,
				args,
				execStart("server --token=s3cret --node-ip 192.0.2.10"),
			);
			assert.equal(flagged.status, 1);
			assert.match(flagged.stderr, /the k3s service starts with the flags --token --node-ip /u);
			assert.doesNotMatch(flagged.stderr, /s3cret|192\.0\.2\.10/u);
			// A service that the check cannot read stops it, and never counts as a service without flags.
			const unreadable = checkPlatform(root, K3S_PIN, args, "exit 1");
			assert.equal(unreadable.status, 1);
			assert.match(unreadable.stderr, /systemctl cannot show the k3s service/u);
			assert.doesNotMatch(unreadable.stdout, /match/u);
			for (const shape of [
				String.raw`printf 'ExecStart=/usr/local/bin/k3s server\n'`,
				`${execStart("server")}; ${execStart("agent")}`,
			]) {
				const unknown = checkPlatform(root, K3S_PIN, args, shape);
				assert.equal(unknown.status, 1, shape);
				assert.match(
					unknown.stderr,
					/the k3s service has an ExecStart that this check cannot read/u,
				);
			}
			const noService = checkPlatform(root, K3S_PIN, args, "exit 0");
			assert.equal(noService.status, 1);
			assert.match(noService.stderr, /the k3s service has no ExecStart/u);
		} finally {
			rmSync(root, { recursive: true, force: true });
		}
	},
);

await test("repeat installs require an explicit certificate choice before changing the host", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const directory = mkdtempSync(path.join(tmpdir(), "hephaestus-repeat-install-"));
	try {
		cpSync(PLATFORM, directory, { recursive: true });
		mkdirSync(path.join(directory, "bin"));
		// A regressed guard must never reach a real sudo during a unit test.
		writeFileSync(path.join(directory, "bin", "sudo"), "#!/bin/sh\nexit 97\n", { mode: 0o755 });
		for (const enabled of [true, false]) {
			writeFileSync(
				path.join(directory, "site.yaml"),
				`publicWorkspaceHosts:\n  enabled: ${String(enabled)}\n`,
			);
			const args = ["--host", "heph.example.org", "--email", "ops@example.org"];
			const implicit = installerAt(directory, ...args);
			assert.notEqual(implicit.status, 0);
			assert.match(implicit.stderr, /site.yaml exists: choose/u);
			assert.deepEqual(implicit.resources, []);
			const wildcard = renderedAt(
				directory,
				...args,
				"--public-workspace-hosts",
				"--dns01-issuer",
				"zone-dns",
			);
			assert.equal(wildcard.status, 0, wildcard.stderr);
			assert.deepEqual(
				named(wildcard.resources, "Certificate", "hephaestus-tls")?.spec,
				named(
					rendered(...args, "--public-workspace-hosts", "--dns01-issuer", "zone-dns").resources,
					"Certificate",
					"hephaestus-tls",
				)?.spec,
			);
			const customFile = path.join(directory, "saved-certificates.yaml");
			writeFileSync(
				customFile,
				wildcard.resources.map((resource) => JSON.stringify(resource)).join("\n---\n"),
				{ mode: 0o600 },
			);
			const custom = renderedAt(directory, ...args, "--certificates", customFile);
			assert.equal(custom.status, 0, custom.stderr);
			assert.deepEqual(custom.resources, wildcard.resources);
			const standard = renderedAt(directory, ...args, "--standard-certificates");
			assert.equal(standard.status, 0, standard.stderr);
			const issuer = named(standard.resources, "ClusterIssuer", "gateway");
			assert.ok(issuer && isRecord(issuer.spec) && isRecord(issuer.spec.acme));
			assert.equal(issuer.spec.acme.server, "https://acme-v02.api.letsencrypt.org/directory");
			const preview = renderedAt(directory, ...args);
			assert.equal(preview.status, 0, preview.stderr);
			assert.deepEqual(preview.resources, standard.resources);
			assert.notEqual(
				renderedAt(directory, ...args, "--standard-certificates", "--certificates", customFile)
					.status,
				0,
			);
		}
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
});

await test("the installer ends with the command that backs up the keys a restore needs", () => {
	const installer = read("k3s-install.sh");
	const keysScript = read("hephaestus-keys.sh");
	const custody = readFileSync(
		fileURLToPath(new URL("../docs/admin/secret-custody.mdx", import.meta.url)),
		"utf8",
	);
	const message = installer.slice(installer.lastIndexOf('say "Hephaestus $VERSION runs at'));
	// The installer and the custody page give one command; the key rule lives in the script alone.
	// Quoted, so that a bundle folder with a space in its path still gives one argument.
	assert.match(message, /sh "\$HERE\/hephaestus-keys\.sh" --export-keys /u);
	assert.match(message, /export KUBECONFIG="\$KUBECONFIG"$/mu);
	assert.match(custody, /sh hephaestus-keys\.sh --export-keys /u);
	assert.match(custody, /sh hephaestus-keys\.sh --check-keys /u);
	const selection = /^RESTORE_KEYS='(?<keys>[^']+)'$/mu.exec(keysScript)?.groups?.keys ?? "";
	assert.notEqual(selection, "", "the script names the keys that a restore needs");
	const generated = [...keysScript.matchAll(/has (?<key>\w+) \|\| add /gu)].map(
		(match) => match.groups?.key ?? "",
	);
	const keys = new Set([
		...generated,
		"GITHUB_OAUTH_CLIENT_SECRET",
		"HEPHAESTUS_SECURITY_PRIOR_CREDENTIAL_ENCRYPTION_KEY",
		"HEPHAESTUS_SECURITY_PRIOR_ENCRYPTION_KEY",
		"BACKUP_CIPHER_PASS",
		"BACKUP_S3_KEY_SECRET",
	]);
	const copied = new RegExp(selection, "u");
	assert.deepEqual(
		[...keys].filter((key) => copied.test(key)).toSorted((a, b) => a.localeCompare(b)),
		[
			"BACKUP_CIPHER_PASS",
			"DATABASE_ADMIN_USERNAME",
			"HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY",
			"HEPHAESTUS_SECURITY_ENCRYPTION_KEY",
			"HEPHAESTUS_SECURITY_PRIOR_CREDENTIAL_ENCRYPTION_KEY",
			"HEPHAESTUS_SECURITY_PRIOR_ENCRYPTION_KEY",
		],
	);
});

/** A copy of the platform folder with stub commands, so that no test reaches the network or sudo. */
function platformWith(stubs: Record<string, string>): { directory: string; done: () => void } {
	const directory = mkdtempSync(path.join(tmpdir(), "hephaestus-prompts-"));
	cpSync(PLATFORM, directory, { recursive: true });
	mkdirSync(path.join(directory, "bin"));
	writeFileSync(path.join(directory, "bin", "sudo"), "#!/bin/sh\nexit 97\n", { mode: 0o755 });
	for (const [name, body] of Object.entries(stubs)) {
		writeFileSync(path.join(directory, "bin", name), body, { mode: 0o755 });
	}
	return { directory, done: () => rmSync(directory, { recursive: true, force: true }) };
}

/**
 * Runs the installer on a pseudo-terminal and types each answer only after its prompt appears, as a
 * person does. Typed text that arrives before `stty -echo` would be echoed, so the order matters for
 * the check that the client secret is not shown.
 */
const TERMINAL_DRIVER = `
import json, os, pty, select, sys
steps = json.loads(sys.argv[1])
pid, fd = pty.fork()
if pid == 0:
    os.execvp(sys.argv[2], sys.argv[2:])
out, seen, step = b"", 0, 0
while True:
    ready, _, _ = select.select([fd], [], [], 20)
    if not ready:
        break
    try:
        chunk = os.read(fd, 4096)
    except OSError:
        break
    if not chunk:
        break
    out += chunk
    while step < len(steps) and steps[step][0].encode() in out[seen:]:
        seen = len(out)
        os.write(fd, (steps[step][1] + "\\n").encode())
        step += 1
_, status = os.waitpid(pid, 0)
sys.stdout.write(out.decode(errors="replace"))
sys.exit(os.waitstatus_to_exitcode(status))
`;
const hasPty = spawnSync("python3", ["-c", "import pty, select"]).status === 0;

function onTerminal(directory: string, steps: [string, string][], ...args: string[]) {
	const result = spawnSync(
		"python3",
		[
			"-c",
			TERMINAL_DRIVER,
			JSON.stringify(steps),
			"sh",
			path.join(directory, "k3s-install.sh"),
			...args,
		],
		{
			encoding: "utf8",
			timeout: 60_000,
			env: {
				...process.env,
				PATH: `${path.join(directory, "bin")}${path.delimiter}${process.env.PATH ?? ""}`,
			},
		},
	);
	return { status: result.status, output: result.stdout };
}

// --render-site writes no Secret, so it asks for no client secret.
const FIRST_INSTALL_ANSWERS: [string, string][] = [
	["Release of these files", "1.0.0"],
	["Host name of this instance", "heph.example.org"],
	["E-mail address", "ops@example.org"],
	["Client ID of the OAuth app", "Iv1.client"],
	["Your GitHub login", "octo"],
];

await test("--render-site omits config when a rerun supplies no optional settings", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const platform = platformWith({});
	try {
		writeFileSync(path.join(platform.directory, "site.yaml"), "host: heph.example.org\n");
		const result = installerAt(
			platform.directory,
			"--host",
			"heph.example.org",
			"--email",
			"ops@example.org",
			"--render-site",
		);
		assert.equal(result.status, 0, result.stderr);
		const [site] = result.resources;
		assert.ok(isRecord(site));
		assert.equal(site.host, "heph.example.org");
		assert.equal(Object.hasOwn(site, "config"), false);
	} finally {
		platform.done();
	}
});

await test("--render-site prints the site values of a scripted install, and asks nothing", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const result = installerAt(
		PLATFORM,
		"--host",
		"heph.example.org",
		"--email",
		"ops@example.org",
		"--github-client-id",
		"Iv1.client",
		"--bootstrap-admins",
		"github:1234567,gitlab:@example",
		"--render-site",
	);
	assert.equal(result.status, 0, result.stderr);
	const [site] = result.resources;
	assert.ok(isRecord(site) && isRecord(site.config));
	assert.equal(site.host, "heph.example.org");
	assert.deepEqual(site.config.github, { oauthClientId: "Iv1.client" });
	assert.deepEqual(site.config.auth, { bootstrapAdmins: ["github:1234567", "gitlab:@example"] });
	assert.equal(site.config.gitCheckoutEnabled, undefined);
	assert.doesNotMatch(result.stderr, /Host name of this instance/u);
	// Helm validates the site that the installer writes against the chart's schema. This run found
	// no API endpoint on the fake host, and a real install writes the one that it finds.
	renderOneHost(
		{},
		{ ...site, networkPolicy: { kubernetesApi: { cidr: "192.168.5.15/32", port: 6443 } } },
	);

	// Without a terminal, a missing value still stops the run with the flag that it lacks.
	const scripted = installerAt(PLATFORM, "--email", "ops@example.org", "--render-site");
	assert.notEqual(scripted.status, 0);
	assert.match(scripted.stderr, /--host takes a lowercase DNS name/u);
});

await test(
	"on a terminal, a first install asks for each missing value and stores the admin's numeric ID",
	{ skip: hasPty ? false : "needs python3 with pty" },
	() => {
		const platform = platformWith({
			curl: '#!/bin/sh\nprintf \'{"id": 4242, "login": "octo", "type": "User"}\'\n',
		});
		try {
			const result = onTerminal(platform.directory, FIRST_INSTALL_ANSWERS, "--render-site");
			assert.equal(result.status, 0, result.output);
			assert.match(result.output, /Homepage URL: +https:\/\/heph\.example\.org/u);
			assert.match(
				result.output,
				/Authorization callback URL: https:\/\/heph\.example\.org\/api\/login\/oauth2\/code\/github/u,
			);
			assert.match(result.output, /^host: heph\.example\.org/mu);
			assert.match(result.output, /oauthClientId: Iv1\.client/u);
			assert.match(result.output, /bootstrapAdmins:\s+- "github:4242"/u);
			assert.doesNotMatch(result.output, /Client secret of the OAuth app/u);
		} finally {
			platform.done();
		}
	},
);

await test(
	"on a terminal, a login that cannot be looked up is kept as the login, with a warning",
	{ skip: hasPty ? false : "needs python3 with pty" },
	() => {
		const platform = platformWith({ curl: "#!/bin/sh\nexit 22\n" });
		try {
			const result = onTerminal(platform.directory, FIRST_INSTALL_ANSWERS, "--render-site");
			assert.equal(result.status, 0, result.output);
			assert.match(result.output, /bootstrapAdmins:\s+- "github:@octo"/u);
			assert.match(result.output, /could not look up the numeric ID of octo/u);
		} finally {
			platform.done();
		}
	},
);

await test("no install writes or keeps a site.yaml without a login provider", (t) => {
	if (skipsOnWindows(t)) {
		return;
	}
	const firstInstall = installerAt(
		PLATFORM,
		"--host",
		"heph.example.org",
		"--email",
		"ops@example.org",
		"--render-site",
	);
	assert.notEqual(firstInstall.status, 0);
	assert.match(firstInstall.stderr, /a first install needs --github-client-id/u);

	const platform = platformWith({});
	try {
		const args = ["--host", "heph.example.org", "--email", "ops@example.org"];
		const withoutSecret = installerAt(
			platform.directory,
			...args,
			"--github-client-id",
			"Iv1.client",
		);
		assert.notEqual(withoutSecret.status, 0);
		assert.match(withoutSecret.stderr, /needs the client secret of the GitHub OAuth app/u);

		const site = path.join(platform.directory, "site.yaml");
		const kept = (contents: string) => {
			writeFileSync(site, contents);
			return installerAt(platform.directory, ...args, "--standard-certificates");
		};
		for (const contents of [
			"host: heph.example.org\n",
			// Outline links accounts; it is no sign-in.
			"host: heph.example.org\nconfig:\n  outline:\n    oauthClientId: outline-client\n",
			// A GitLab client that is not enabled signs nobody in.
			"config:\n  gitlab:\n    enabled: false\n    oauthClientId: gitlab-client\n",
			"config:\n  figma:\n    oauthClientId: figma-client\n",
		]) {
			const refused = kept(contents);
			assert.notEqual(refused.status, 0);
			assert.match(refused.stderr, /site\.yaml names no login provider/u);
		}
		for (const contents of [
			"host: heph.example.org\nconfig:\n  github:\n    oauthClientId: Iv1.client\n",
			'config:\n  gitlab:\n    enabled: true\n    oauthClientId: "gitlab-client"\n',
			"config:\n  figma:\n    oauthClientId: figma-client\n    allowAccountCreation: true\n",
			// A comment after a key and Windows line ends, as an editor may leave them.
			"config:\r\n  github: # the sign-in app\r\n    oauthClientId: Iv1.client\r\n",
			// Flow style: valid YAML that Helm reads like the block style above.
			"config: {github: {oauthClientId: Iv1.client}}\n",
		]) {
			assert.doesNotMatch(kept(contents).stderr, /names no login provider|cannot read/u);
		}
		// A file that Helm cannot read gets the error of Helm, not a wrong claim about the provider.
		const unreadable = kept("config: [unclosed\n");
		assert.notEqual(unreadable.status, 0);
		assert.match(unreadable.stderr, /Helm cannot read .*site\.yaml/u);
	} finally {
		platform.done();
	}
});

await test(
	"on a terminal, the client secret prompt does not show what is typed",
	{ skip: hasPty ? false : "needs python3 with pty" },
	() => {
		// The real path, which stops at a later host check: the stub sudo fails, so nothing changes.
		const platform = platformWith({ curl: '#!/bin/sh\nprintf \'{"id": 4242, "type": "User"}\'\n' });
		try {
			const result = onTerminal(platform.directory, [
				["Release of these files", "1.0.0"],
				["Host name of this instance", "heph.example.org"],
				["E-mail address", "ops@example.org"],
				["Client ID of the OAuth app", "Iv1.client"],
				["Client secret of the OAuth app", "client-secret-typed-here"],
				["Your GitHub login", "octo"],
			]);
			assert.match(
				result.output,
				/Client secret of the OAuth app \(the terminal does not show it\)/u,
			);
			assert.ok(
				!result.output.includes("client-secret-typed-here"),
				"the terminal did not show the secret",
			);
		} finally {
			platform.done();
		}
	},
);

/**
 * Runs the installer's condition wait against a kubectl stub that gives one answer per call. The
 * answer `error` is what kubectl printed for a Certificate that had no status yet. The clock is a
 * file that only `sleep` moves, so the wait takes no time and each call has a certain second.
 */
function waitCondition(answers: string[], seconds: string) {
	const directory = mkdtempSync(path.join(tmpdir(), "hephaestus-wait-"));
	try {
		const calls = path.join(directory, "calls");
		const script = path.join(directory, "answers");
		writeFileSync(script, `${answers.join("\n")}\n`);
		writeFileSync(
			path.join(directory, "kubectl"),
			`#!/bin/sh
echo "$*" >> "${calls}"
answer=$(sed -n "$(wc -l < "${calls}")p" "${script}")
if [ "$answer" = error ]; then
	echo 'error: .status.conditions accessor error: <nil> is of the type <nil>, expected []interface{}' >&2
	exit 1
fi
printf '%s' "$answer"
`,
			{ mode: 0o755 },
		);
		const clock = path.join(directory, "clock");
		writeFileSync(clock, "1000\n");
		writeFileSync(path.join(directory, "date"), `#!/bin/sh\ncat "${clock}"\n`, { mode: 0o755 });
		writeFileSync(
			path.join(directory, "sleep"),
			`#!/bin/sh\nread -r now < "${clock}"\necho "$((now + $1))" > "${clock}"\n`,
			{ mode: 0o755 },
		);
		const result = spawnSync(
			"sh",
			[
				path.join(PLATFORM, "k3s-wait-condition.sh"),
				"hephaestus",
				"certificate/hephaestus-postgresql-tls",
				"Ready",
				seconds,
			],
			{
				encoding: "utf8",
				timeout: 30_000,
				env: { ...process.env, PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}` },
			},
		);
		return {
			status: result.status,
			stderr: result.stderr,
			calls: readFileSync(calls, "utf8").trim().split("\n"),
		};
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
}

await test("a certificate without a status yet is waited for, not a failure", () => {
	const waited = waitCondition(["error", "", "False", "True"], "60");
	assert.equal(waited.status, 0, waited.stderr);
	assert.equal(waited.calls.length, 4);
	assert.match(
		waited.calls[0] ?? "",
		/^--request-timeout=10s -n hephaestus get certificate\/hephaestus-postgresql-tls -o jsonpath=/u,
	);
});

await test("a certificate that never becomes ready fails the wait after its timeout, saying which", () => {
	const waited = waitCondition(["", "error", "error", "error"], "3");
	assert.equal(waited.status, 1);
	assert.match(
		waited.stderr,
		/certificate\/hephaestus-postgresql-tls is not Ready after 3 seconds/u,
	);
	assert.equal(waited.calls.length, 3, "it asks at once, after 2 seconds, and after the deadline");
});

await test("the installer waits for every cert-manager condition through the wait that tolerates a missing status", () => {
	const installer = read("k3s-install.sh");
	assert.doesNotMatch(installer, /wait --for=condition=\S+ "?(?:crd|certificate|clusterissuer)\//u);
	assert.match(installer, /for file in [^\n]*k3s-wait-condition\.sh/u);
});

await test("the one-host sandboxes run on gVisor from one pinned release, which containerd and the RuntimeClass name alike", () => {
	const template = read("k3s-containerd.toml.tmpl");
	gvisorPin(template);
	// k3s renders its own configuration first; the file only adds a runtime.
	assert.match(template, /^\{\{ template "base" \. \}\}$/mu);
	const handler =
		/containerd\.runtimes\.(?<name>[a-z]+)\]\n\s+runtime_type = "io\.containerd\.runsc\.v1"/u.exec(
			template,
		)?.groups?.name;
	const [runtimeClass] = documents(read("k3s-runtimeclass.yaml"));
	assert.ok(runtimeClass && isRecord(runtimeClass.metadata));
	assert.equal(runtimeClass.handler, handler);
	const values: unknown = parse(read("k3s-values.yaml"));
	assert.ok(isRecord(values) && isRecord(values.sandbox) && isRecord(values.sandbox.templates));
	assert.equal(values.sandbox.templates.runtimeClassName, runtimeClass.metadata.name);
});
