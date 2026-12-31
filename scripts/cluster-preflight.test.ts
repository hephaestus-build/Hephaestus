import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import {
	canIArgs,
	documents,
	mergeValues,
	preflight,
	readFailure,
	type Cluster,
	type Read,
	type Resource,
	type Served,
} from "./cluster-preflight.ts";
import { mapImages, operatorValues } from "./kubernetes-cluster.ts";
import { asString } from "./lib/json.ts";

const ROOT = path.join(import.meta.dirname, "..");
const CHART = path.join(ROOT, "deploy", "chart", "hephaestus");
const NAMESPACE = "hephaestus";

const images = mapImages((name) => `ghcr.io/hephaestus-build/${name}@sha256:${"0".repeat(64)}`);
/** An operator's values for the managed cluster, as the admin guide asks for them. */
const operator = operatorValues({
	images,
	commit: "0".repeat(40),
	api: { address: "192.168.10.11", port: 6443 },
});

/** The release as helm renders it from the cluster profile and `layers`, and the values that it merged. */
function release(...layers: Record<string, unknown>[]) {
	const directory = mkdtempSync(path.join(tmpdir(), "cluster-preflight-"));
	try {
		const files = [
			path.join(CHART, "profiles", "cluster.yaml"),
			...[operator, ...layers].map((layer, index) => {
				const file = path.join(directory, `values-${String(index)}.yaml`);
				writeFileSync(file, JSON.stringify(layer));
				return file;
			}),
		];
		const rendered = spawnSync(
			"helm",
			[
				"template",
				"heph",
				CHART,
				"--namespace",
				NAMESPACE,
				...files.flatMap((file) => ["--values", file]),
			],
			{ encoding: "utf8" },
		);
		assert.equal(rendered.status, 0, rendered.stderr);
		return { manifests: documents(rendered.stdout), values: mergeValues(files) };
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
}

function plural(kind: string) {
	const lower = kind.toLowerCase();
	if (lower.endsWith("y")) {
		return `${lower.slice(0, -1)}ies`;
	}
	return lower.endsWith("s") ? `${lower}es` : `${lower}s`;
}
const CLUSTER_KINDS = new Set(["PriorityClass", "ClusterRole", "ClusterRoleBinding", "Namespace"]);

interface Fake {
	/** Group versions that the cluster does not serve. */
	unserved?: string[];
	/** `verb resource namespace` triples that the operator lacks. */
	denied?: string[];
	/** Reads by `resource/name`, overriding the healthy cluster. */
	reads?: Record<string, Read>;
}

/** What a cluster that the admins prepared answers to a read. */
function healthy(resource: string, name: string): Read {
	switch (resource) {
		case "namespaces": {
			return {
				found: {
					metadata: { name, labels: { "pod-security.kubernetes.io/enforce": "restricted" } },
				},
			};
		}
		case "priorityclasses.scheduling.k8s.io": {
			return { found: { metadata: { name } } };
		}
		case "gateways.gateway.networking.k8s.io": {
			return gateway("All");
		}
		case "storageclasses.storage.k8s.io": {
			return {
				found: {
					items: [
						{
							metadata: {
								name: "longhorn",
								annotations: { "storageclass.kubernetes.io/is-default-class": "true" },
							},
						},
					],
				},
			};
		}
		default: {
			return "absent";
		}
	}
}

/** A Gateway with one listener `https` that admits routes `from` these namespaces. */
function gateway(from: string): Read {
	return {
		found: { spec: { listeners: [{ name: "https", allowedRoutes: { namespaces: { from } } }] } },
	};
}

/** A cluster that serves every API of the release, and lets the operator do all of it. */
function fakeCluster(manifests: readonly Resource[], fake: Fake = {}): Cluster {
	const served = new Map<string, Served[]>();
	const add = (apiVersion: string, entry: Served) => {
		const entries = served.get(apiVersion) ?? [];
		if (!entries.some((existing) => existing.kind === entry.kind)) {
			entries.push(entry);
		}
		served.set(apiVersion, entries);
	};
	for (const object of manifests) {
		const kind = asString(object.kind, "kind");
		add(asString(object.apiVersion, "apiVersion"), {
			name: plural(kind),
			kind,
			namespaced: !CLUSTER_KINDS.has(kind),
		});
	}
	return {
		discover: async (apiVersion) =>
			(fake.unserved ?? []).includes(apiVersion) ? null : (served.get(apiVersion) ?? null),
		canI: async (verb, resource, namespace) =>
			!(fake.denied ?? []).includes(`${verb} ${resource} ${String(namespace)}`),
		read: async (resource, name) => fake.reads?.[`${resource}/${name}`] ?? healthy(resource, name),
	};
}

const run = async (fake: Fake = {}, ...layers: Record<string, unknown>[]) => {
	const { manifests, values } = release(...layers);
	return preflight({ manifests, values, namespace: NAMESPACE }, fakeCluster(manifests, fake));
};
const lines = (findings: Awaited<ReturnType<typeof run>>) =>
	findings.map((finding) => `${finding.kind}: ${finding.text}`);

void test("a cluster that the admins prepared passes with no finding", async () => {
	assert.deepEqual(lines(await run()), []);
});

void test("each permission that the operator lacks is one line that names the object", async () => {
	const findings = lines(
		await run({
			denied: [`create services ${NAMESPACE}`, `patch deployments.apps ${NAMESPACE}`],
		}),
	);
	assert.equal(findings.length, 2, findings.join("\n"));
	assert.match(
		findings[0] ?? "",
		/^missing: The operator may not create services in the namespace hephaestus \(Service /u,
	);
	assert.match(
		findings[1] ?? "",
		/^missing: The operator may not patch deployments\.apps in the namespace hephaestus \(Deployment /u,
	);
});

void test("a namespace without the Restricted level, a missing PriorityClass and no default StorageClass each fail", async () => {
	const findings = lines(
		await run({
			reads: {
				[`namespaces/${NAMESPACE}`]: { found: { metadata: { labels: {} } } },
				"priorityclasses.scheduling.k8s.io/hephaestus-backups": "absent",
				"storageclasses.storage.k8s.io/": { found: { items: [{ metadata: { name: "slow" } }] } },
			},
		}),
	);
	assert.deepEqual(findings, [
		`missing: The namespace ${NAMESPACE} lacks the label pod-security.kubernetes.io/enforce=restricted. The admins add it.`,
		"missing: The PriorityClass hephaestus-backups does not exist. The admins apply the admin bundle of this release (hephaestus-cluster-admin.yaml).",
		"missing: The cluster has no default StorageClass. The admins mark one as default, or the operator names one in the values.",
	]);
});

void test("a Gateway listener that admits only its own namespace fails, and one that selects by label is unverified", async () => {
	const same = lines(
		await run({ reads: { "gateways.gateway.networking.k8s.io/cluster": gateway("Same") } }),
	);
	assert.equal(same.length, 1, same.join("\n"));
	assert.match(
		same[0] ?? "",
		/^missing: The listener https of the Gateway gateway\/cluster accepts routes from its own namespace only/u,
	);
	const selector = lines(
		await run({ reads: { "gateways.gateway.networking.k8s.io/cluster": gateway("Selector") } }),
	);
	assert.match(selector[0] ?? "", /^unverified: /u);
});

void test("a release that renders its own PriorityClasses fails: the profile leaves them to the admins", async () => {
	const findings = lines(
		await run({}, { priorityClasses: { create: true, roles: "", backups: "" } }),
	);
	assert.ok(findings.length >= 2, findings.join("\n"));
	for (const line of findings) {
		assert.match(line, /^missing: The release renders the cluster-scoped PriorityClass /u);
	}
});

void test("a subresource goes to kubectl's --subresource, because a slash in the resource names an object", () => {
	assert.deepEqual(canIArgs("get", "pods/log"), [
		"auth",
		"can-i",
		"get",
		"pods",
		"--subresource=log",
	]);
	assert.deepEqual(canIArgs("patch", "deployments/status.apps"), [
		"auth",
		"can-i",
		"patch",
		"deployments.apps",
		"--subresource=status",
	]);
	assert.deepEqual(canIArgs("create", "jobs.batch"), ["auth", "can-i", "create", "jobs.batch"]);
});

void test("a kind that the cluster does not serve reads as absent, a refusal as forbidden, anything else fails", () => {
	assert.equal(
		readFailure(
			`error: the server doesn't have a resource type "gateways"`,
			"kubectl get gateways",
		),
		"absent",
	);
	assert.equal(
		readFailure(
			`Error from server (NotFound): gateways.gateway.networking.k8s.io "x" not found`,
			"get",
		),
		"absent",
	);
	assert.equal(
		readFailure(
			`Error from server (Forbidden): namespaces "x" is forbidden: User "u" cannot get`,
			"get",
		),
		"forbidden",
	);
	assert.throws(
		() => readFailure("Unable to connect to the server: dial tcp: i/o timeout", "get"),
		/i\/o timeout/u,
	);
});
