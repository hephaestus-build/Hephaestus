/**
 * Installs the chart on a disposable cluster and checks that it runs: the CI cluster jobs and
 * `vp run dev:kubernetes` both use it, so that a developer runs what CI runs.
 *
 *   prepare  the agent-sandbox controller of the platform manifest, namespaces, Secrets, certificates
 *            and the operator's values for the images in a file; a second run keeps every value.
 *            --gateway routes the release through k3s's Traefik
 *   gateway  Traefik's Gateway provider and the Gateway `cluster`, on a k3d cluster that publishes 443
 *   install  `helm upgrade --install` with the dev profile, or each --profile in order, and the
 *            prepared values, until ready
 *   upgrade  install, and check that PostgreSQL kept its Pods
 *   verify   every workload ready, and a sandbox of each SandboxTemplate passed the isolation
 *            gate (scripts/sandbox-isolation.ts)
 *   request  one HTTPS request to the web app and the API through that Gateway
 *   backup-drill  installs the release, then pgBackRest to a throwaway S3 server and a point-in-time
 *            restore on a fresh node
 *   turn-roll  a TURN run in its conversation sandbox through a server rollout, with the capacity
 *            bench's fake model provider, then a Slack message that gets its answer, with a Slack Web API
 *            fake. --pod-cidr opens both fakes to the release
 *   turn-removal  with the same fakes: deleting a question fences the reply that runs on it, and the
 *            next model request holds none of a removed thread anchor's text. "No AI" and a leave
 *            stop the answer that their person waits for, and a deleted account leaves no text behind.
 *            `turn-roll turn-removal` runs both on one install
 *   team-proof  with the same fakes, the model scripted by --script: the #5411 proof's two workspaces, only
 *            lf-proof permitted for team AI, then --journey runs against the release (learning-fund/TEAM-PROOF.md).
 *            With --live-journey, --live-base-url, --live-key-file and --live-model, --live-passes LIVE passes follow,
 *            each on a fresh release of the same images: the workspaces' model becomes that gateway's, through a
 *            forwarder that records each request.
 *   gvisor   the pinned gVisor of k3s-containerd.toml.tmpl, unpacked into --work, for k3s nodes to mount
 *   sandbox-icmp  the host firewall's sandbox ICMP table, loaded into each node of the k3d cluster
 *   render   the manifests of those values for synthetic images, with backups on and with an external
 *            PostgreSQL, for a schema check without a cluster
 *   release-smoke  the one-host install of docs/admin/k3s.mdx on
 *            this machine: the release's k3s-install.sh, then every role ready, reviews on, the
 *            shutdown budget, requests through the Gateway, a second run and an upgrade
 *   dev      a local k3d cluster with a registry, this checkout's images built and pushed, the three
 *            steps above, and a Gateway on https://hephaestus.localhost; a second run reuses the cluster
 *   down     removes the qualification release and keeps its data and the shared cluster
 *   reset    deletes the dev cluster, its data, its registry and the work directory
 *
 * The cluster is the caller's: the script creates none, except `dev` and `release-smoke`. Every
 * generated value stays in the work directory, which only the user can read; the script prints no
 * secret value.
 */
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { once } from "node:events";
import { createWriteStream } from "node:fs";
import {
	access,
	chmod,
	mkdir,
	mkdtemp,
	readdir,
	readFile,
	rename,
	rm,
	stat,
	writeFile,
} from "node:fs/promises";
import { BlockList, connect, createServer, isIP } from "node:net";
import { homedir, tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";
import { isDeepStrictEqual, parseArgs, parseEnv } from "node:util";

import { readInventory } from "./commit-image-lock.ts";
import { clusterSandboxIcmpTable, sandboxIcmpScript } from "./host-firewall.ts";
import type { ChartImage } from "./kubernetes-chart.ts";
import { submitTurn } from "./lib/capacity-chat.ts";
import { ROLL_BRIEF, ROLL_ECHO, ROLL_HOLD, rollOutput } from "./lib/capacity-replay.ts";
import {
	bindLiveModel,
	bindReplayModel,
	releaseSilentMode,
	syntheticApi,
	syntheticSession,
} from "./lib/capacity-seed.ts";
import { ciToolPin } from "./lib/ci-tool-catalog.ts";
import { resolveCiTool } from "./lib/ci-tool-resolver.ts";
import { claimDevNamespace, DEV_OWNER, ownsDevNamespace } from "./lib/dev-namespace.ts";
import { gvisorPin } from "./lib/gvisor-pin.ts";
import { asArray, asRecord, asString, isRecord, parseJson } from "./lib/json.ts";
import { exitStatus, output, run, succeeds } from "./lib/process.ts";
import {
	directMessageEvent,
	installCookie,
	installState,
	type ReceivedCall,
	receivedCalls,
	awaitSlackReply,
	slackFailureEvidence,
	slackSignature,
	slackTs,
	slackTurnState,
	type SlackTurnState,
} from "./lib/slack-turn.ts";
import { parseResolvedImages } from "./resolve-release-images.ts";
import { isolationGate, type Target } from "./sandbox-isolation.ts";
import { FAKE_INSTALL_CODE, FAKE_MEMBER, FAKE_TEAM } from "./slack-fake.ts";
import { liveUpstream } from "./team-proof-live-proxy.ts";

const ROOT = path.join(import.meta.dirname, "..");
const CHART = path.join(ROOT, "deploy", "chart", "hephaestus");
const AGENT_SANDBOX = path.join(ROOT, "deploy", "platform", "k3s-agent-sandbox.yaml");
const CONTAINERD_TEMPLATE = path.join(ROOT, "deploy", "platform", "k3s-containerd.toml.tmpl");
const RUNTIME_CLASS = path.join(ROOT, "deploy", "platform", "k3s-runtimeclass.yaml");

export const RELEASE = "heph";
export const NAMESPACE = "hephaestus";
export const SANDBOXES = "hephaestus-sandboxes";
/** The kinds of the chart's SandboxTemplates (templates/sandbox-templates.yaml). */
const SANDBOX_KINDS = ["review", "conversation"] as const;
/** The port of the application API on the server's Pods. */
const APPLICATION_PORT = 8080;
const GATEWAY_NAMESPACE = "gateway";
const EXTERNAL_POSTGRESQL = "external-postgresql";
const HOST = "hephaestus.cluster.test";
/** The cluster and the host of `dev`. Browsers resolve every `*.localhost` name to the loopback address. */
export const DEV_CLUSTER = "hephaestus";
export const DEV_HOST = "hephaestus.localhost";
const DEV_WORK = path.join(homedir(), ".hephaestus", "kubernetes-cluster");

export type ChartImages = Record<ChartImage, string>;

/**
 * The chart's images: the first-party ones that a run resolved, by index digest, and the upstream
 * ones at the inventory's pins.
 */
export function chartImagesFrom(
	resolved: readonly { image: string; repository: string; indexDigest: string }[],
	upstream: readonly { name: string; repository: string; digest: string }[],
): ChartImages {
	const references = new Map<string, string>();
	for (const image of resolved) {
		references.set(image.image, `${image.repository}@${image.indexDigest}`);
	}
	for (const image of upstream) {
		references.set(image.name, `${image.repository}@${image.digest}`);
	}
	return mapImages((name) => {
		const reference = references.get(name);
		if (reference === undefined) {
			throw new Error(`no image for ${name}: the image file and the inventory name none`);
		}
		return reference;
	});
}

/** One reference for each chart image. */
export function mapImages(reference: (name: ChartImage) => string): ChartImages {
	return {
		agent: reference("agent"),
		alertmanager: reference("alertmanager"),
		postgres: reference("postgres"),
		"postgres-exporter": reference("postgres-exporter"),
		server: reference("server"),
		"victoria-metrics": reference("victoria-metrics"),
		vmalert: reference("vmalert"),
	};
}

export interface Endpoint {
	address: string;
	port: number;
}

/** The Kubernetes API as the network plugin sees it: the endpoint of the default `kubernetes` Service. */
export function apiEndpoint(slices: unknown): Endpoint {
	const { items } = asRecord(slices, "EndpointSlice list");
	if (!Array.isArray(items) || items.length === 0) {
		throw new Error("the kubernetes Service has no EndpointSlice");
	}
	const slice = asRecord(items[0], "EndpointSlice");
	const { endpoints, ports } = slice;
	if (
		!Array.isArray(endpoints) ||
		!Array.isArray(ports) ||
		endpoints.length === 0 ||
		ports.length === 0
	) {
		throw new Error("the kubernetes EndpointSlice names no address or port");
	}
	const { addresses } = asRecord(endpoints[0], "endpoint");
	if (!Array.isArray(addresses) || addresses.length === 0) {
		throw new Error("the kubernetes endpoint has no address");
	}
	const { port } = asRecord(ports[0], "endpoint port");
	if (typeof port !== "number") {
		throw new Error("the kubernetes endpoint port is not a number");
	}
	return { address: asString(addresses[0], "endpoint address"), port };
}

export interface ValuesOptions {
	images: ChartImages;
	commit: string;
	api: Endpoint;
	/** The host and CIDR of an operator's PostgreSQL; the bundled one when absent. */
	externalPostgresql?: { host: string; cidr: string };
	/** The Gateway that serves the route; a placeholder that no request reaches when absent. */
	gateway?: Gateway;
	/** A GitHub OAuth app's client ID and the first admins, for a cluster that someone signs in to. */
	signIn?: { clientId: string; bootstrapAdmins: string };
}

/** The host that a Gateway serves, and the namespace and labels of its data plane's Pods. */
export interface Gateway {
	host: string;
	namespace: string;
	podLabels: Record<string, string>;
}

/** The operator's values for a test install: every required value, and the sandboxes enabled. */
export function operatorValues(options: ValuesOptions): Record<string, unknown> {
	const cidr = options.api.address.includes(":")
		? `${options.api.address}/128`
		: `${options.api.address}/32`;
	return {
		release: { version: "v0.0.0-cluster", commit: options.commit },
		images: options.images,
		host: options.gateway?.host ?? HOST,
		trustedProxies: String.raw`10\.\d{1,3}\.\d{1,3}\.\d{1,3}`,
		secret: { name: `${RELEASE}-app` },
		route: { parentRefs: [{ name: "cluster", namespace: GATEWAY_NAMESPACE }] },
		networkPolicy: {
			gateway: {
				namespace: options.gateway?.namespace ?? GATEWAY_NAMESPACE,
				podLabels: options.gateway?.podLabels ?? { app: "gateway" },
			},
			kubernetesApi: { cidr, port: options.api.port },
		},
		postgresql: {
			tls: { existingSecret: `${RELEASE}-postgresql-tls` },
			...(options.externalPostgresql === undefined
				? {}
				: { bundled: false, external: options.externalPostgresql }),
		},
		sandbox: { enabled: true, namespace: SANDBOXES },
		...(options.signIn === undefined
			? {}
			: {
					config: {
						github: { oauthClientId: options.signIn.clientId },
						auth: { bootstrapAdmins: options.signIn.bootstrapAdmins.split(",").filter(Boolean) },
					},
				}),
	};
}

const secretValue = (bytes: number) => randomBytes(bytes).toString("hex");

/** The release Secret: every required key, generated, and nothing that reaches a provider. */
export function applicationSecret(): Record<string, string> {
	const key = secretValue(16);
	return {
		DATABASE_ADMIN_USERNAME: "postgres",
		DATABASE_ADMIN_PASSWORD: secretValue(16),
		DATABASE_OWNER_PASSWORD: secretValue(16),
		DATABASE_APP_PASSWORD: secretValue(16),
		HEPHAESTUS_SECURITY_ENCRYPTION_KEY: key,
		HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY: key,
		HEPHAESTUS_AUTH_STATE_COOKIE_KEY: randomBytes(32).toString("base64"),
		GITHUB_WEBHOOK_SECRET: secretValue(32),
		HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY: secretValue(32),
		HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY: secretValue(32),
	};
}

/**
 * The kubectl command line: the binary on PATH, or a stand-in that a test installs. A stand-in is a
 * command line, such as `process.execPath` and a script, because process creation without a shell
 * runs neither a script nor a `.cmd` shim on Windows.
 */
let kubectlCommand: readonly [string, ...string[]] = ["kubectl"];

/** Runs kubectl as `command` until the returned function restores the default. */
export function useKubectl(command: readonly [string, ...string[]]): () => void {
	kubectlCommand = command;
	return () => {
		kubectlCommand = ["kubectl"];
	};
}

async function kubectl(args: string[], input?: string, signal?: AbortSignal): Promise<string> {
	const [command, ...prefix] = kubectlCommand;
	return output(command, [...prefix, ...args], {
		...(input === undefined ? {} : { input }),
		signal,
	});
}

async function kubectlSucceeds(args: string[]): Promise<boolean> {
	const [command, ...prefix] = kubectlCommand;
	return succeeds(command, [...prefix, ...args]);
}

/** Applies a manifest from standard input, so that no generated value appears in an argument list. */
async function apply(manifest: unknown): Promise<void> {
	await kubectl(
		["apply", "--server-side", "--force-conflicts", "-f", "-"],
		JSON.stringify(manifest),
	);
}

const restricted = { "pod-security.kubernetes.io/enforce": "restricted" };

async function namespace(name: string, labels: Record<string, string> = restricted): Promise<void> {
	await apply({ apiVersion: "v1", kind: "Namespace", metadata: { name, labels } });
}

async function secret(
	name: string,
	namespaceName: string,
	data: Record<string, string>,
	type = "Opaque",
): Promise<void> {
	await apply({
		apiVersion: "v1",
		kind: "Secret",
		metadata: { name, namespace: namespaceName },
		type,
		stringData: data,
	});
}

/** Runs the key script of the release bundle on the release Secret. */
export async function releaseKeys(mode: "--rename-keys" | "--remove-old-keys"): Promise<void> {
	await run("sh", [
		path.join(ROOT, "deploy", "platform", "hephaestus-keys.sh"),
		"--namespace",
		NAMESPACE,
		"--secret",
		`${RELEASE}-app`,
		mode,
	]);
}

/** A Secret's values, decoded; empty when it does not exist. A failed kubectl call throws. */
export async function secretData(
	name: string,
	namespaceName: string,
): Promise<Record<string, string>> {
	const found = await kubectl([
		"-n",
		namespaceName,
		"get",
		"secret",
		name,
		"--ignore-not-found",
		"-o",
		"json",
	]);
	if (found.trim() === "") {
		return {};
	}
	const { data } = asRecord(parseJson(found), "Secret");
	return Object.fromEntries(
		Object.entries(data === undefined ? {} : asRecord(data, "Secret data")).map(([key, value]) => [
			key,
			Buffer.from(asString(value, key), "base64").toString("utf8"),
		]),
	);
}

/**
 * The existing values, and a generated value for each missing key: a run never rotates a value,
 * because the database and the sessions keep the first ones. Only `reset` starts over.
 */
export function mergeSecret(
	existing: Readonly<Record<string, string>>,
	generated: Readonly<Record<string, string>>,
): { data: Record<string, string>; added: string[] } {
	return {
		data: { ...generated, ...existing },
		added: Object.keys(generated).filter((key) => !(key in existing)),
	};
}

async function openssl(work: string, args: string[]): Promise<void> {
	await run("openssl", args, { cwd: work, stdout: "ignore", stderr: "ignore" });
}

/** Below this many days of validity left, a run issues a certificate again. */
const RENEW_DAYS = 30;

/** Whether the work directory holds the certificate, valid for more than `RENEW_DAYS`. */
async function fresh(work: string, name: string): Promise<boolean> {
	return succeeds(
		"openssl",
		["x509", "-checkend", String(RENEW_DAYS * 86_400), "-noout", "-in", `${name}.crt`],
		{ cwd: work },
	);
}

/** The work directory's CA, made once: every certificate of the cluster and the browser trust it. */
async function certificateAuthority(work: string): Promise<void> {
	if (await fresh(work, "ca")) {
		return;
	}
	// A new CA signs every certificate again.
	for (const name of ["tls", "backup", "gateway"]) {
		await rm(path.join(work, `${name}.crt`), { force: true });
	}
	await openssl(work, [
		"req",
		"-x509",
		"-newkey",
		"rsa:3072",
		"-nodes",
		"-days",
		"3650",
		"-subj",
		"/CN=Hephaestus cluster test CA",
		"-keyout",
		"ca.key",
		"-out",
		"ca.crt",
	]);
}

/**
 * A certificate and key that the work directory's CA signs, issued again when it is missing or near
 * its end. 397 days is the longest validity that browsers accept.
 */
async function certificate(
	work: string,
	name: string,
	subject: string,
	extension: string,
): Promise<void> {
	if (await fresh(work, name)) {
		return;
	}
	await writeFile(path.join(work, `${name}.ext`), `${extension}\n`);
	await openssl(work, [
		"req",
		"-newkey",
		"rsa:3072",
		"-nodes",
		"-subj",
		subject,
		"-keyout",
		`${name}.key`,
		"-out",
		`${name}.csr`,
	]);
	await openssl(work, [
		"x509",
		"-req",
		"-in",
		`${name}.csr`,
		"-CA",
		"ca.crt",
		"-CAkey",
		"ca.key",
		"-CAcreateserial",
		"-days",
		"397",
		"-extfile",
		`${name}.ext`,
		"-out",
		`${name}.crt`,
	]);
}

/** The CA, a server certificate for each of the hosts, and the backup client certificate. */
async function certificates(
	work: string,
	hosts: readonly string[],
): Promise<Record<string, string>> {
	await certificateAuthority(work);
	const [primary] = hosts;
	if (primary === undefined) {
		throw new Error("the PostgreSQL certificate needs a host name");
	}
	await certificate(
		work,
		"tls",
		`/CN=${primary}`,
		`subjectAltName=${hosts.map((host) => `DNS:${host}`).join(",")}`,
	);
	await certificate(work, "backup", "/CN=hephaestus-backup", "extendedKeyUsage=clientAuth");
	const read = async (file: string) => readFile(path.join(work, file), "utf8");
	return {
		"ca.crt": await read("ca.crt"),
		"tls.crt": await read("tls.crt"),
		"tls.key": await read("tls.key"),
		"backup.crt": await read("backup.crt"),
		"backup.key": await read("backup.key"),
	};
}

/** Whether the cluster holds certificates of a CA that the work directory no longer has. */
export async function lostCa(work: string): Promise<boolean> {
	const hasCa = await access(path.join(work, "ca.key"))
		.then(() => true)
		.catch(() => false);
	return !hasCa && Object.keys(await secretData(`${RELEASE}-postgresql-tls`, NAMESPACE)).length > 0;
}

const HTTPROUTES =
	"customresourcedefinition.apiextensions.k8s.io/httproutes.gateway.networking.k8s.io";

/**
 * Installs the pinned Gateway API definitions on a cluster that has none; a cluster's own stay as they are.
 *
 * k3s installs them through its bundled HelmChart `kube-system/gateway-api-crd`. Its Job can finish
 * between a check for the definitions and an apply of ours. Helm's field manager then owns them, and
 * the server-side apply fails with a conflict. So on k3s this waits for them and applies nothing.
 * The server version tells k3s apart from the moment the API answers; the HelmChart object comes later,
 * so a check for it can still race.
 */
export async function gatewayApi(work: string, pause = 10_000): Promise<void> {
	const { gitVersion } = asRecord(
		parseJson(await kubectl(["get", "--raw", "/version"])),
		"Kubernetes server version",
	);
	if (asString(gitVersion, "Kubernetes server version").includes("+k3s")) {
		// `kubectl wait` fails at once while the definition does not exist yet, so a loop waits for it.
		for (let attempt = 1; attempt <= 30; attempt += 1) {
			if (
				await kubectlSucceeds(["wait", "--for=condition=Established", HTTPROUTES, "--timeout=1s"])
			) {
				return;
			}
			await sleep(pause);
		}
		throw new Error(
			"k3s installed no Gateway API definitions in 5 minutes. See kubectl -n kube-system get helmchart gateway-api-crd and the Job it names",
		);
	}
	const installed = await kubectl(["get", "crd", "-o", "name"]);
	if (installed.split("\n").includes(HTTPROUTES)) {
		return;
	}
	const { bytes: body } = await resolveCiTool(await ciToolPin("gateway-api"));
	const file = path.join(work, "gateway-api.yaml");
	await writeFile(file, body);
	await kubectl(["apply", "--server-side", "-f", file]);
}

/** The Pod and Service networks of k3s's defaults: of a k3d cluster, and of the one-host install. */
const K3D_POD_CIDRS = ["10.42.0.0/16"];
const K3D_SERVICE_CIDRS = ["10.43.0.0/16"];

/**
 * Loads the host firewall's sandbox ICMP table (scripts/host-firewall.ts) into each node of the k3d
 * cluster `cluster`. A sandbox node must drop ICMP echo from the Pod networks to outside the cluster
 * (docs/admin/sandboxes.mdx § Sandbox prerequisites), and in k3d each node container is a node.
 * The k3s image ships nft in /bin/aux.
 */
async function sandboxIcmp(cluster: string): Promise<void> {
	const script = sandboxIcmpScript(clusterSandboxIcmpTable(K3D_POD_CIDRS, K3D_SERVICE_CIDRS));
	const listed = await output("docker", [
		"ps",
		"--filter",
		`label=k3d.cluster=${cluster}`,
		"--format",
		'{{.Names}}\t{{.Label "k3d.role"}}',
	]);
	const nodes = listed
		.split("\n")
		.map((line) => line.split("\t"))
		.filter(([, role]) => role === "server" || role === "agent")
		.map(([name]) => name ?? "");
	if (nodes.length === 0) {
		throw new Error(`k3d cluster ${cluster} has no server or agent node`);
	}
	for (const node of nodes) {
		await output("docker", ["exec", "-i", node, "/bin/aux/nft", "--file", "-"], { input: script });
		process.stdout.write(`${node}: the sandbox ICMP table is loaded\n`);
	}
}

/**
 * The operator step of the one-host install that the gate depends on: the host firewall's sandbox ICMP
 * table, on this host. The smoke does not apply the whole host firewall policy, whose UFW rules would cut a
 * hosted runner off. A runner may have no nft of its own, so the table loads with the nft of k3s.
 */
async function hostSandboxIcmp(): Promise<void> {
	await output("sudo", ["/var/lib/rancher/k3s/data/current/bin/aux/nft", "--file", "-"], {
		input: sandboxIcmpScript(clusterSandboxIcmpTable(K3D_POD_CIDRS, K3D_SERVICE_CIDRS)),
	});
	process.stdout.write("this host: the sandbox ICMP table is loaded\n");
}

/**
 * The pinned gVisor for this machine's architecture, unpacked into `directory` as the one-host
 * installer unpacks it into /usr/local/bin: `runsc`, its containerd shim and `gvisor-bin/`. A CI
 * cluster mounts them into its k3s nodes.
 */
async function gvisor(directory: string): Promise<void> {
	const { release, sha512 } = gvisorPin(await readFile(CONTAINERD_TEMPLATE, "utf8"));
	if (process.arch !== "x64" && process.arch !== "arm64") {
		throw new Error(`gVisor has no release for ${process.arch}`);
	}
	const expected = sha512[process.arch];
	const arch = process.arch === "x64" ? "x86_64" : "aarch64";
	const response = await fetch(
		`https://storage.googleapis.com/gvisor/releases/release/${release}/${arch}/gvisor.tar.bz2`,
		{ signal: AbortSignal.timeout(300_000) },
	);
	if (!response.ok) {
		throw new Error(`the gVisor download failed: HTTP ${response.status}`);
	}
	const archive = Buffer.from(await response.arrayBuffer());
	if (createHash("sha512").update(archive).digest("hex") !== expected) {
		throw new Error("the gVisor archive does not match the pinned SHA-512");
	}
	await mkdir(directory, { recursive: true });
	const file = path.join(directory, "gvisor.tar.bz2");
	await writeFile(file, archive);
	await run("tar", ["-xjf", file, "-C", directory]);
	await rm(file);
}

/**
 * The agent-sandbox controller of the platform manifest, as the one-host installer gives k3s, and its
 * resource definitions ready. A second run applies the same file again.
 */
async function agentSandbox(): Promise<void> {
	await kubectl(["apply", "--server-side", "-f", AGENT_SANDBOX]);
	// The one-host platform's RuntimeClass. Only a cluster whose nodes have runsc can run its Pods.
	await kubectl(["apply", "--server-side", "-f", RUNTIME_CLASS]);
	const definitions = [
		"crd/sandboxes.agents.x-k8s.io",
		"crd/sandboxtemplates.extensions.agents.x-k8s.io",
		"crd/sandboxclaims.extensions.agents.x-k8s.io",
		"crd/sandboxwarmpools.extensions.agents.x-k8s.io",
	];
	// A new definition's .status.conditions is null until the API server first writes its status. A condition wait
	// fails on a null list rather than waiting, but a JSONPath index into it waits. Once the list exists, the
	// condition wait waits for Established.
	await kubectl([
		"wait",
		"--for=jsonpath={.status.conditions[0].type}",
		...definitions,
		"--timeout=2m",
	]);
	await kubectl(["wait", "--for=condition=Established", ...definitions, "--timeout=2m"]);
	await kubectl([
		"-n",
		"agent-sandbox-system",
		"rollout",
		"status",
		"deployment/agent-sandbox-controller",
		"--timeout=5m",
	]);
}

/** An operator's PostgreSQL in a namespace of its own, from the release image, with TLS. */
async function externalPostgresql(
	image: string,
	tls: Record<string, string>,
	password: string,
): Promise<void> {
	await namespace(EXTERNAL_POSTGRESQL);
	await secret("postgresql", EXTERNAL_POSTGRESQL, {
		"tls.crt": tls["tls.crt"] ?? "",
		"tls.key": tls["tls.key"] ?? "",
		POSTGRES_PASSWORD: password,
	});
	const labels = { app: "postgresql" };
	const restrictedContainer = {
		runAsNonRoot: true,
		allowPrivilegeEscalation: false,
		readOnlyRootFilesystem: true,
		capabilities: { drop: ["ALL"] },
	};
	await apply({
		apiVersion: "v1",
		kind: "Service",
		metadata: { name: "postgresql", namespace: EXTERNAL_POSTGRESQL },
		spec: { selector: labels, ports: [{ port: 5432, targetPort: 5432 }] },
	});
	await apply({
		apiVersion: "apps/v1",
		kind: "StatefulSet",
		metadata: { name: "postgresql", namespace: EXTERNAL_POSTGRESQL },
		spec: {
			serviceName: "postgresql",
			replicas: 1,
			selector: { matchLabels: labels },
			template: {
				metadata: { labels },
				spec: {
					automountServiceAccountToken: false,
					securityContext: {
						runAsUser: 999,
						runAsGroup: 999,
						fsGroup: 999,
						seccompProfile: { type: "RuntimeDefault" },
					},
					containers: [
						{
							name: "postgresql",
							image,
							args: [
								"-c",
								"ssl=on",
								"-c",
								"ssl_cert_file=/etc/postgresql/tls/tls.crt",
								"-c",
								"ssl_key_file=/etc/postgresql/tls/tls.key",
							],
							env: [
								{ name: "POSTGRES_USER", value: "hephaestus" },
								{ name: "POSTGRES_DB", value: "hephaestus" },
								{
									name: "POSTGRES_PASSWORD",
									valueFrom: { secretKeyRef: { name: "postgresql", key: "POSTGRES_PASSWORD" } },
								},
							],
							ports: [{ containerPort: 5432 }],
							securityContext: restrictedContainer,
							readinessProbe: {
								exec: { command: ["pg_isready", "-h", "127.0.0.1", "-U", "hephaestus"] },
								periodSeconds: 5,
							},
							resources: {
								requests: { cpu: "100m", memory: "256Mi" },
								limits: { cpu: "1", memory: "1Gi" },
							},
							volumeMounts: [
								{ name: "data", mountPath: "/var/lib/postgresql" },
								{ name: "run", mountPath: "/var/run/postgresql" },
								{ name: "tmp", mountPath: "/tmp" },
								{ name: "tls", mountPath: "/etc/postgresql/tls", readOnly: true },
							],
						},
					],
					volumes: [
						{ name: "data", emptyDir: {} },
						{ name: "run", emptyDir: {} },
						{ name: "tmp", emptyDir: {} },
						{
							name: "tls",
							secret: {
								secretName: "postgresql",
								items: [
									{ key: "tls.crt", path: "tls.crt" },
									{ key: "tls.key", path: "tls.key" },
								],
								defaultMode: 0o440,
							},
						},
					],
				},
			},
		},
	});
	await kubectl([
		"-n",
		EXTERNAL_POSTGRESQL,
		"rollout",
		"status",
		"statefulset/postgresql",
		"--timeout=10m",
	]);
}

/** A file of the chart's `files/` folder. */
async function chartFile(file: string): Promise<string> {
	return readFile(path.join(CHART, "files", file), "utf8");
}

/**
 * The operator's step for an external PostgreSQL: the chart's roles, as docs/admin/external-database.mdx § Set up the database roles
 * runs them. The passwords travel on standard input, never in an argument list.
 */
async function externalDatabaseRoles(data: Readonly<Record<string, string>>): Promise<void> {
	const owner = data.DATABASE_OWNER_PASSWORD ?? "";
	const app = data.DATABASE_APP_PASSWORD ?? "";
	// As the operator runs it: database-roles.sh with the chart's files beside it, and the passwords in its
	// environment, so that psql sends only their verifiers.
	const directory = "/tmp/hephaestus-database";
	const lines = [`mkdir -p ${directory}`];
	for (const file of [
		"database-quiet.sql",
		"database-roles.sql",
		"scram-sha-256.pl",
		"database-roles.sh",
	]) {
		lines.push(
			`cat > ${directory}/${file} <<'HEPHAESTUS_FILE'`,
			await chartFile(file),
			"HEPHAESTUS_FILE",
		);
	}
	lines.push(
		`export DATABASE_OWNER_PASSWORD='${owner}' DATABASE_APP_PASSWORD='${app}'`,
		`sh ${directory}/database-roles.sh -U hephaestus -d hephaestus`,
		"",
	);
	const shell = lines.join("\n");
	await kubectl(
		[
			"-n",
			EXTERNAL_POSTGRESQL,
			"exec",
			"-i",
			"postgresql-0",
			"-c",
			"postgresql",
			"--",
			"sh",
			"-es",
		],
		shell,
	);
}

interface PrepareOptions {
	work: string;
	images: ChartImages;
	commit: string;
	/** The pod CIDR that holds an external PostgreSQL; the bundled one when absent. */
	externalCidr?: string;
	gateway?: Gateway;
	signIn?: ValuesOptions["signIn"];
	/** The GitHub OAuth app's client secret; the release Secret keeps an earlier one when absent. */
	clientSecret?: string;
}

/** The Secret of the Gateway's certificate, in the Gateway's namespace. */
const GATEWAY_TLS = "gateway-tls";

/**
 * The namespaces, the Secrets and the values of a release. A second run on the same cluster keeps
 * every value and renews only a certificate near its end. It returns whether the client secret
 * changed, which the server reads only at start.
 */
export async function prepare(options: PrepareOptions): Promise<{ rotated: boolean }> {
	await mkdir(options.work, { recursive: true, mode: 0o700 });
	await chmod(options.work, 0o700);
	// With a Gateway of its own, the cluster brings the definitions, and `gateway` waits for them.
	if (options.gateway === undefined) {
		await gatewayApi(options.work);
	}
	await agentSandbox();
	await namespace(NAMESPACE);
	await namespace(SANDBOXES);
	await namespace(GATEWAY_NAMESPACE, {});
	if (await lostCa(options.work)) {
		throw new Error(
			`the cluster keeps its certificates, but ${options.work} lost the CA. Run vp run dev:kubernetes:reset`,
		);
	}
	const externalHost = `postgresql.${EXTERNAL_POSTGRESQL}.svc`;
	const hosts =
		options.externalCidr === undefined
			? [`${RELEASE}-postgresql.${NAMESPACE}.svc`]
			: [externalHost];
	const tls = await certificates(options.work, hosts);
	const tlsName = `${RELEASE}-postgresql-tls`;
	const currentTls = await secretData(tlsName, NAMESPACE);
	const renewed =
		Object.keys(currentTls).length > 0 &&
		Object.entries(tls).some(([key, value]) => currentTls[key] !== value);
	await secret(tlsName, NAMESPACE, tls);
	await secret("hephaestus-postgresql-backup-tls", NAMESPACE, {
		"ca.crt": asString(tls["ca.crt"], "PostgreSQL CA"),
		"tls.crt": asString(tls["backup.crt"], "backup certificate"),
		"tls.key": asString(tls["backup.key"], "backup key"),
	});
	const statefulSet = `statefulset/${RELEASE}-postgresql`;
	if (renewed && (await succeeds("kubectl", ["-n", NAMESPACE, "get", statefulSet]))) {
		// PostgreSQL reads its certificate at start.
		await kubectl(["-n", NAMESPACE, "rollout", "restart", statefulSet]);
	}
	if (Object.keys(await secretData(`${RELEASE}-app`, NAMESPACE)).length > 0) {
		// As an operator does before an upgrade: without it, a renamed key would get a new random value.
		await releaseKeys("--rename-keys");
	}
	const current = await secretData(`${RELEASE}-app`, NAMESPACE);
	const { data } = mergeSecret(current, applicationSecret());
	const previous = current.GITHUB_OAUTH_CLIENT_SECRET ?? "";
	if (options.clientSecret !== undefined) {
		data.GITHUB_OAUTH_CLIENT_SECRET = options.clientSecret;
	} else if (options.signIn !== undefined && previous === "") {
		throw new Error(
			"the cluster has no GitHub client secret: set GITHUB_OAUTH_CLIENT_ID and GITHUB_OAUTH_CLIENT_SECRET",
		);
	}
	await secret(`${RELEASE}-app`, NAMESPACE, data);
	if (options.externalCidr !== undefined) {
		await externalPostgresql(options.images.postgres, tls, data.DATABASE_ADMIN_PASSWORD ?? "");
		await externalDatabaseRoles(data);
	}
	if (options.gateway !== undefined) {
		const { host } = options.gateway;
		await certificate(
			options.work,
			"gateway",
			`/CN=${host}`,
			`subjectAltName=DNS:${host}\nextendedKeyUsage=serverAuth`,
		);
		const read = async (file: string) => readFile(path.join(options.work, file), "utf8");
		// Traefik reads a changed certificate without a restart.
		await secret(
			GATEWAY_TLS,
			GATEWAY_NAMESPACE,
			{ "tls.crt": await read("gateway.crt"), "tls.key": await read("gateway.key") },
			"kubernetes.io/tls",
		);
	}
	const slices = parseJson(
		await kubectl([
			"get",
			"endpointslices",
			"-n",
			"default",
			"-l",
			"kubernetes.io/service-name=kubernetes",
			"-o",
			"json",
		]),
	);
	const values = operatorValues({
		images: options.images,
		commit: options.commit,
		api: apiEndpoint(slices),
		...(options.gateway === undefined ? {} : { gateway: options.gateway }),
		...(options.signIn === undefined ? {} : { signIn: options.signIn }),
		...(options.externalCidr === undefined
			? {}
			: { externalPostgresql: { host: externalHost, cidr: options.externalCidr } }),
	});
	await writeFile(path.join(options.work, "values.yaml"), `${JSON.stringify(values, null, 2)}\n`, {
		mode: 0o600,
	});
	return {
		rotated:
			options.clientSecret !== undefined && previous !== "" && previous !== options.clientSecret,
	};
}

export async function install(
	work: string,
	extra: readonly string[] = [],
	profiles: readonly string[] = ["dev"],
): Promise<void> {
	await run("helm", [
		"upgrade",
		"--install",
		RELEASE,
		CHART,
		"--namespace",
		NAMESPACE,
		...profiles.flatMap((profile) => ["--values", path.join(CHART, "profiles", `${profile}.yaml`)]),
		"--values",
		path.join(work, "values.yaml"),
		...extra,
		// The documented upgrade (docs/admin/upgrade.mdx § Upgrade a schema-compatible release), without --rollback-on-failure:
		// a failed run keeps its objects for the failure record.
		"--wait=watcher",
		"--wait-for-jobs",
		"--timeout",
		"20m",
	]);
}

/** The UID of each qualification PostgreSQL Pod, by namespace/name, from `kubectl get pods -A -o json`. */
export function statefulPods(listed: unknown): Map<string, string> {
	const pods = asArray(asRecord(listed, "Pod list").items, "Pods")
		.map((pod) => asRecord(asRecord(pod, "Pod").metadata, "Pod metadata"))
		.filter(
			(metadata) =>
				metadata.deletionTimestamp === undefined &&
				isRecord(metadata.labels) &&
				((metadata.namespace === NAMESPACE &&
					metadata.labels["app.kubernetes.io/component"] === "postgresql") ||
					(metadata.namespace === EXTERNAL_POSTGRESQL && metadata.labels.app === "postgresql")),
		);
	return new Map(
		pods.map((metadata) => [
			`${asString(metadata.namespace, "Pod namespace")}/${asString(metadata.name, "Pod name")}`,
			asString(metadata.uid, "Pod UID"),
		]),
	);
}

/** The Pods of `before` that `after` replaced or lost. */
export function restartedPods(
	before: ReadonlyMap<string, string>,
	after: ReadonlyMap<string, string>,
): string[] {
	return [...before].filter(([name, uid]) => after.get(name) !== uid).map(([name]) => name);
}

async function listStatefulPods(): Promise<Map<string, string>> {
	return statefulPods(parseJson(await kubectl(["get", "pods", "--all-namespaces", "-o", "json"])));
}

/**
 * Runs an upgrade and fails if it restarted PostgreSQL. A Pod template that changes on every
 * release, such as a version label, would cut the database on each upgrade.
 */
export async function keepsStatefulPods(upgrade: () => Promise<void>): Promise<void> {
	const before = await listStatefulPods();
	if (before.size === 0) {
		throw new Error("no PostgreSQL Pod runs before the upgrade");
	}
	await upgrade();
	const restarted = restartedPods(before, await listStatefulPods());
	if (restarted.length > 0) {
		throw new Error(`the upgrade restarted ${restarted.join(", ")}`);
	}
	process.stdout.write(`the upgrade kept ${[...before.keys()].join(", ")}\n`);
}

/** Every workload ready and each SandboxTemplate passes the isolation gate; the number of servers. */
/**
 * Verifies the installed release. The release name defaults to the dev cluster's; the one-host release smoke
 * installs the release name that the platform files name.
 */
export async function verify(release = RELEASE): Promise<number> {
	for (const kind of ["deployment", "statefulset", "daemonset"]) {
		const listed = await kubectl(["-n", NAMESPACE, "get", kind, "-o", "name"]);
		const names = listed.split("\n").filter(Boolean);
		for (const name of names) {
			await kubectl(["-n", NAMESPACE, "rollout", "status", name, "--timeout=15m"]);
		}
	}
	// The Pods of the current servers: a rollout's old Pods can still be terminating.
	const listed = asRecord(
		parseJson(
			await kubectl([
				"-n",
				NAMESPACE,
				"get",
				"pods",
				"-l",
				"app.kubernetes.io/component=server",
				"-o",
				"json",
			]),
		),
		"Pod list",
	).items;
	const servers = (Array.isArray(listed) ? listed : [])
		.map((pod) => asRecord(asRecord(pod, "Pod").metadata, "Pod metadata"))
		.filter((metadata) => metadata.deletionTimestamp === undefined)
		.map((metadata) => `pod/${asString(metadata.name, "Pod name")}`);
	if (servers.length === 0) {
		throw new Error("no server pod runs");
	}
	// A sandbox of each template kind reaches the server's gateway and nothing else: not the
	// management port of the server that serves it.
	const service = asRecord(
		parseJson(
			await kubectl([
				"-n",
				NAMESPACE,
				"get",
				"service",
				`${release}-sandbox-gateway`,
				"-o",
				"json",
			]),
		),
		"gateway Service",
	);
	const sandboxGateway = {
		host: asString(asRecord(service.spec, "spec").clusterIP, "gateway"),
		port: 8081,
	};
	const serverPod = asRecord(
		parseJson(await kubectl(["-n", NAMESPACE, "get", servers[0] ?? "", "-o", "json"])),
		"server Pod",
	);
	const management = asArray(asRecord(serverPod.spec, "spec").containers, "containers")
		.flatMap((container) => asArray(asRecord(container, "container").ports ?? [], "ports"))
		.map((port) => asRecord(port, "port"))
		.find((port) => port.name === "management")?.containerPort;
	const serverIp = asString(asRecord(serverPod.status, "status").podIP, "server address");
	// The gateway port is the only port of the server's Pods that a sandbox reaches: never the
	// application port, by its Service or by any Pod.
	const server = asRecord(
		parseJson(
			await kubectl(["-n", NAMESPACE, "get", "service", `${release}-server`, "-o", "json"]),
		),
		"server Service",
	);
	const applicationPorts: Target[] = [
		{
			name: "the server Service's application port",
			host: asString(asRecord(server.spec, "spec").clusterIP, "server address"),
			port: APPLICATION_PORT,
			reachable: false,
		},
	];
	const gatewayPorts: Target[] = [];
	for (const pod of await runningPods("server", release)) {
		applicationPorts.push({
			name: `the application port of server ${pod.name}`,
			host: pod.ip,
			port: APPLICATION_PORT,
			reachable: false,
		});
		gatewayPorts.push({
			name: `the gateway port of server ${pod.name}`,
			host: pod.ip,
			port: sandboxGateway.port,
			reachable: true,
		});
	}
	const gates = await Promise.allSettled(
		SANDBOX_KINDS.map(async (kind) =>
			isolationGate({
				namespace: SANDBOXES,
				template: `${release}-sandbox-${kind}`,
				gateway: sandboxGateway,
				reach: gatewayPorts,
				forbid: [
					{
						name: "the server's management port",
						host: serverIp,
						port: Number(management),
						reachable: false,
					},
					...applicationPorts,
				],
			}),
		),
	);
	// Each gate has deleted its sandboxes by now, also when the other one failed.
	const failed = gates
		.filter((gate) => gate.status === "rejected")
		.map((gate): unknown => gate.reason);
	if (failed.length > 0) {
		throw new AggregateError(failed, "a template failed the sandbox isolation gate");
	}
	// It opens the boundary for a minute, so only the disposable CI cluster runs it, and never beside a gate.
	const controlled = process.env.CI === "true";
	if (controlled) {
		await negativeControl(sandboxGateway, release);
	}
	process.stdout.write(
		`${servers.length} servers run; the ${SANDBOX_KINDS.join(", ")} templates passed the sandbox isolation gate${controlled ? ", and failed it without the sandbox namespace's policies" : ""}; every workload is ready\n`,
	);
	return servers.length;
}

/** The name and address of each running, not terminating Pod of one component of the release. */
async function runningPods(
	component: string,
	release: string,
): Promise<{ name: string; ip: string }[]> {
	const { items } = asRecord(
		parseJson(
			await kubectl([
				"-n",
				NAMESPACE,
				"get",
				"pods",
				"-l",
				`app.kubernetes.io/instance=${release},app.kubernetes.io/component=${component}`,
				"-o",
				"json",
			]),
		),
		"Pod list",
	);
	return (Array.isArray(items) ? items : [])
		.map((item) => asRecord(item, "Pod"))
		.filter(
			(pod) =>
				asRecord(pod.metadata, "Pod metadata").deletionTimestamp === undefined &&
				asRecord(pod.status, "Pod status").phase === "Running",
		)
		.map((pod) => ({
			name: asString(asRecord(pod.metadata, "Pod metadata").name, "Pod name"),
			ip: asString(asRecord(pod.status, "Pod status").podIP, "Pod address"),
		}));
}

/**
 * The gate's negative control: without the sandbox namespace's NetworkPolicies, the gate must fail,
 * and a sandbox must reach its peer. A gate that passes without the policies proves nothing about
 * them, as on a network plugin that does not enforce NetworkPolicy. The policies come back whatever
 * the gate answers, applied server-side by the field manager that owned them before, which is Helm's:
 * a client-side apply would take their fields from Helm, and the next upgrade would conflict.
 */
async function negativeControl(
	sandboxGateway: { host: string; port: number },
	release: string,
): Promise<void> {
	// kubectl leaves managedFields out of its output unless asked, and both the restore and its check read them.
	const policiesWithOwners = [
		"-n",
		SANDBOXES,
		"get",
		"networkpolicies",
		"--show-managed-fields",
		"-o",
		"json",
	];
	const saved = asRecord(parseJson(await kubectl(policiesWithOwners)), "NetworkPolicy list").items;
	const items = Array.isArray(saved) ? saved : [];
	if (items.length === 0) {
		throw new Error(`${SANDBOXES} has no NetworkPolicy, so the gate has nothing to control`);
	}
	const manager = soleManager(items);
	const policies = items.map((item) => restorable(item));
	let answer: unknown;
	try {
		// Inside the try: a delete that fails half way still restores every policy.
		await kubectl(["-n", SANDBOXES, "delete", "networkpolicies", "--all", "--wait=true"]);
		await isolationGate({
			namespace: SANDBOXES,
			template: `${release}-sandbox-${SANDBOX_KINDS[0]}`,
			gateway: sandboxGateway,
		});
	} catch (error) {
		answer = error;
	} finally {
		await kubectl(
			["apply", "--server-side", `--field-manager=${manager}`, "--force-conflicts", "-f", "-"],
			JSON.stringify({ apiVersion: "v1", kind: "List", items: policies }),
		);
	}
	const restored = asRecord(
		parseJson(await kubectl(policiesWithOwners)),
		"NetworkPolicy list",
	).items;
	const failures = restoreFailures(Array.isArray(restored) ? restored : [], manager);
	if (failures.length > 0) {
		throw new Error(
			`the restored NetworkPolicies are not as ${manager} left them: ${failures.join("; ")}`,
		);
	}
	const message = answer instanceof Error ? answer.message : "";
	if (!message.includes("reaches another sandbox")) {
		throw new Error(
			answer === undefined
				? "the sandbox isolation gate passed without the sandbox namespace's NetworkPolicies, so it cannot show that they hold"
				: `the sandbox isolation gate failed without the policies, but not by reaching the peer sandbox: ${message}`,
		);
	}
}

/** The managers that own fields of these objects, in the order they appear. */
function managersOf(items: readonly unknown[]): { manager: string }[] {
	return items.flatMap((item) =>
		managedFieldsOf(item).map((field) => ({
			manager: String(asRecord(field, "managedFields entry").manager),
		})),
	);
}

function managedFieldsOf(item: unknown): unknown[] {
	const fields = asRecord(asRecord(item, "object").metadata, "metadata").managedFields;
	return Array.isArray(fields) ? fields : [];
}

/** The objects that name no field manager at all: a read without `--show-managed-fields` shows them so. */
function withoutOwners(items: readonly unknown[]): string[] {
	return items
		.filter((item) => managedFieldsOf(item).length === 0)
		.map((item) => String(asRecord(asRecord(item, "object").metadata, "metadata").name));
}

/**
 * The one field manager that owns every field of these objects: Helm's, by an update after an install and by a
 * server-side apply after an upgrade. An object without owners, or another owner beside it, is no state that the
 * control can copy, so it fails closed.
 */
export function soleManager(items: readonly unknown[]): string {
	const unowned = withoutOwners(items);
	if (unowned.length > 0) {
		throw new Error(
			`the NetworkPolicies ${unowned.join(", ")} name no field manager, so the control cannot restore them as they were`,
		);
	}
	const managers = new Set(managersOf(items).map((entry) => entry.manager));
	if (managers.size !== 1) {
		throw new Error(
			`the NetworkPolicies have ${String(managers.size)} field managers, not one, so the control cannot restore them as they were`,
		);
	}
	return [...managers][0] ?? "";
}

/**
 * Why the restored objects are not as `manager` left them: an object that names no owner, which proves nothing,
 * or another manager that owns a field of one.
 */
export function restoreFailures(items: readonly unknown[], manager: string): string[] {
	const foreign = [...new Set(managersOf(items).map((entry) => entry.manager))].filter(
		(name) => name !== manager,
	);
	return [
		...withoutOwners(items).map((name) => `${name} names no field manager`),
		...foreign.map((name) => `${name} owns fields beside ${manager}`),
	];
}

/** A listed object as its applier wrote it: without the fields that the API server owns. */
function restorable(item: unknown): Record<string, unknown> {
	const { metadata, spec, apiVersion, kind } = asRecord(item, "NetworkPolicy");
	const owned = asRecord(metadata, "metadata");
	return {
		apiVersion,
		kind,
		metadata: {
			name: owned.name,
			namespace: owned.namespace,
			labels: owned.labels,
			annotations: owned.annotations,
		},
		spec,
	};
}

const STORAGE_NAMESPACE = "backup-storage";
const BUCKET = "hephaestus-backups";
// The Service and Pod use the same port because NetworkPolicy can see the translated destination.
const S3_PORT = 443;
/** Use the same checksum-capable MinIO image as the journal integration test. */
const S3_IMAGE =
	"docker.io/bitnamilegacy/minio:2025.7.23-debian-12-r5@sha256:6dabb4a2088c9a79908de3bc05f4586c23ad2182c8908e7e3acbf61c1467fb20";

export async function psql(sql: string, signal?: AbortSignal): Promise<string> {
	return kubectl(
		[
			"-n",
			NAMESPACE,
			"exec",
			`${RELEASE}-postgresql-0`,
			"-c",
			"postgresql",
			"--",
			"psql",
			"-U",
			"postgres",
			"-d",
			"hephaestus",
			"-v",
			"ON_ERROR_STOP=1",
			"-At",
			"-c",
			sql,
		],
		undefined,
		signal,
	);
}

/** Waits until the Job completed; a Job that failed ends the wait at once. */
async function waitForJob(job: string, timeout = "15m"): Promise<void> {
	const ended = new AbortController();
	const wait = async (condition: "complete" | "failed") =>
		output(
			"kubectl",
			[
				"-n",
				NAMESPACE,
				"wait",
				`--for=condition=${condition}`,
				`job/${job}`,
				`--timeout=${timeout}`,
			],
			{ signal: ended.signal },
		);
	// A wait for the failed condition that ends without it, at its timeout or aborted, leaves the outcome to the other.
	const failed = (async () => {
		try {
			await wait("failed");
		} catch {
			return;
		}
		throw new Error(`job/${job} failed: kubectl -n ${NAMESPACE} logs job/${job}`);
	})();
	try {
		await Promise.race([wait("complete"), failed]);
	} finally {
		// The losing wait would otherwise hold its kubectl, and this process, until its timeout.
		ended.abort();
	}
}

/** The release's current Helm revision, which names the Jobs of that revision. */
export async function revision(): Promise<number> {
	const history = parseJson(
		await output("helm", ["-n", NAMESPACE, "history", RELEASE, "--max", "1", "-o", "json"]),
	);
	const latest = Array.isArray(history) ? asRecord(history[0], "revision").revision : undefined;
	if (typeof latest !== "number") {
		throw new Error("helm reports no revision of the release");
	}
	return latest;
}

/** An S3-compatible endpoint with TLS from the work directory's CA, and its bucket, empty and with new keys. */
async function s3Storage(work: string): Promise<{
	key: string;
	secret: string;
	journal: { accessKeyId: string; secretAccessKey: string };
}> {
	// A server of an earlier drill holds its own keys and backups.
	await kubectl(["delete", "namespace", STORAGE_NAMESPACE, "--ignore-not-found", "--wait=true"]);
	await namespace(STORAGE_NAMESPACE, {});
	await certificate(
		work,
		"s3",
		`/CN=s3.${STORAGE_NAMESPACE}.svc`,
		`subjectAltName=DNS:s3.${STORAGE_NAMESPACE}.svc`,
	);
	const credentials = {
		key: secretValue(10),
		secret: secretValue(20),
		journal: { accessKeyId: secretValue(10), secretAccessKey: secretValue(20) },
	};
	const settings = {
		MINIO_ROOT_USER: credentials.key,
		MINIO_ROOT_PASSWORD: credentials.secret,
		JOURNAL_KEY: credentials.journal.accessKeyId,
		JOURNAL_SECRET: credentials.journal.secretAccessKey,
	};
	await secret("s3", STORAGE_NAMESPACE, {
		"tls.crt": await readFile(path.join(work, "s3.crt"), "utf8"),
		"tls.key": await readFile(path.join(work, "s3.key"), "utf8"),
		"ca.crt": await readFile(path.join(work, "ca.crt"), "utf8"),
		...settings,
	});
	const labels = { app: "s3" };
	await apply({
		apiVersion: "v1",
		kind: "Service",
		metadata: { name: "s3", namespace: STORAGE_NAMESPACE },
		spec: { selector: labels, ports: [{ port: S3_PORT, targetPort: S3_PORT }] },
	});
	await apply({
		apiVersion: "apps/v1",
		kind: "Deployment",
		metadata: { name: "s3", namespace: STORAGE_NAMESPACE },
		spec: {
			selector: { matchLabels: labels },
			template: {
				metadata: { labels },
				spec: {
					automountServiceAccountToken: false,
					securityContext: { runAsNonRoot: true, runAsUser: 1001, fsGroup: 1001 },
					containers: [
						{
							name: "s3",
							image: S3_IMAGE,
							command: ["minio"],
							args: ["server", "--address", `:${S3_PORT}`, "--certs-dir", "/tls", "/data"],
							securityContext: {
								capabilities: { drop: ["ALL"], add: ["NET_BIND_SERVICE"] },
							},
							env: Object.keys(settings).map((name) => ({
								name,
								valueFrom: { secretKeyRef: { name: "s3", key: name } },
							})),
							ports: [{ containerPort: S3_PORT }],
							readinessProbe: {
								httpGet: { path: "/minio/health/ready", port: S3_PORT, scheme: "HTTPS" },
								periodSeconds: 2,
							},
							volumeMounts: [
								{ name: "data", mountPath: "/data" },
								{ name: "tls", mountPath: "/tls", readOnly: true },
							],
						},
					],
					volumes: [
						{ name: "data", emptyDir: {} },
						{
							name: "tls",
							secret: {
								secretName: "s3",
								items: [
									{ key: "tls.crt", path: "public.crt" },
									{ key: "tls.key", path: "private.key" },
									{ key: "ca.crt", path: "ca.crt" },
								],
							},
						},
					],
				},
			},
		},
	});
	await kubectl(["-n", STORAGE_NAMESPACE, "rollout", "status", "deployment/s3", "--timeout=5m"]);
	await kubectl(
		[
			"-n",
			STORAGE_NAMESPACE,
			"exec",
			"-i",
			"deployment/s3",
			"--",
			"sh",
			"-eu",
			"-c",
			`
export MC_CONFIG_DIR=/tmp/drill-mc
mkdir -p "$MC_CONFIG_DIR/certs/CAs"
cp /tls/ca.crt "$MC_CONFIG_DIR/certs/CAs/ca.crt"
cat > /tmp/journal-policy.json
mc alias set drill "https://s3.${STORAGE_NAMESPACE}.svc" "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD"
mc mb "drill/${BUCKET}"
mc admin user add drill "$JOURNAL_KEY" "$JOURNAL_SECRET"
mc admin policy create drill journal-prefix /tmp/journal-policy.json
mc admin policy attach drill journal-prefix --user "$JOURNAL_KEY"
`,
		],
		JSON.stringify({
			Version: "2012-10-17",
			Statement: [
				{
					Effect: "Allow",
					Action: ["s3:PutObject", "s3:GetObject"],
					Resource: [`arn:aws:s3:::${BUCKET}/privacy-journal/*`],
				},
			],
		}),
	);
	return credentials;
}

/** A values file in the work directory, as the Helm arguments that add it to an install. */
async function layer(work: string, name: string, values: object): Promise<string[]> {
	const file = path.join(work, `${name}.yaml`);
	await writeFile(file, `${JSON.stringify(values, null, 2)}\n`, { mode: 0o600 });
	return ["--values", file];
}

/** The values that the installed release runs with: its profile, prepared values and every `--set` of its install. */
async function installedValues(): Promise<object> {
	return asRecord(
		parseJson(
			await output("helm", [
				"get",
				"values",
				RELEASE,
				"--namespace",
				NAMESPACE,
				"--output",
				"json",
			]),
		),
		"release values",
	);
}

/**
 * A drill install's values: the installed release's own values first, then the drill's overrides.
 * Helm drops what an earlier install set on its command line, such as the runtime class and pod overhead of
 * CI's gVisor run. Without the source layer, an install derives its capacity from the plain chart, whose
 * connection budget can exceed the `max_connections` that the running database holds.
 */
export async function drillLayer(
	work: string,
	source: object,
	name: string,
	overrides: object,
): Promise<string[]> {
	return [...(await layer(work, "source", source)), ...(await layer(work, name, overrides))];
}

/** The major version of the bundled PostgreSQL, which names its data directory. */
async function postgresMajorVersion(): Promise<number> {
	const major = Math.trunc(Number(await psql("SHOW server_version_num")) / 10_000);
	if (![18, 19].includes(major)) {
		throw new Error("the source database returned an unsupported PostgreSQL version");
	}
	return major;
}

/** Adds the restore's node to the cluster. The source volume is bound to an older node, so PostgreSQL stays there. */
async function replacementNode(): Promise<void> {
	const nodeName = `${DEV_CLUSTER}-restore-${process.pid}`;
	await run("k3d", [
		"node",
		"create",
		nodeName,
		"--cluster",
		DEV_CLUSTER,
		"--role",
		"agent",
		"--k3s-arg",
		"--kubelet-arg=pod-max-pids=4096",
		"--k3s-node-label",
		`hephaestus.build/restore-drill=${process.pid}`,
		"--wait",
		"--timeout",
		"120s",
	]);
	// The new node is a sandbox node too, with a firewall of its own. Loading replaces the table on the others.
	await sandboxIcmp(DEV_CLUSTER);
}

/** Waits until the restored PostgreSQL has replayed the WAL archive and accepts writes. */
async function recoveryEnds(): Promise<void> {
	let recovered = false;
	let recoveryFailure: unknown;
	for (let attempt = 0; attempt < 150; attempt += 1) {
		try {
			const recovery = await psql("SELECT pg_is_in_recovery()");
			if (recovery.trim() === "f") {
				recovered = true;
				break;
			}
		} catch (error) {
			recoveryFailure = error;
		}
		await sleep(2000);
	}
	if (!recovered) {
		throw new Error("PostgreSQL did not finish recovery before clone lockdown", {
			cause: recoveryFailure,
		});
	}
}

/**
 * The backup and restore drill of docs/admin/backup-restore.mdx, on the bundled
 * PostgreSQL: a database without backups that turns them on, a full backup, a row that only the WAL
 * archive holds, a dropped table, and then a point-in-time restore on a replacement node and volume
 * that brings both rows back.
 */
export async function backupDrill(
	work: string,
	podCidr: string,
	extra: readonly string[] = [],
	profiles: readonly string[] = ["dev"],
): Promise<void> {
	const context =
		process.env.CI === "true" ? await output("kubectl", ["config", "current-context"]) : "";
	if (context.trim() !== `k3d-${DEV_CLUSTER}`) {
		throw new Error("the destructive replacement-node drill requires the disposable CI cluster");
	}
	// An installation without backups, with its servers running. An operator turns backups on in that state.
	const [credentials] = await Promise.all([s3Storage(work), install(work, extra, profiles)]);
	// Other field managers than `prepare`'s, so that these keys join the Secrets' existing ones.
	const join = async (name: string, data: Record<string, string>) => {
		await kubectl(
			["apply", "--server-side", "--field-manager=hephaestus-backup-drill", "-f", "-"],
			JSON.stringify({
				apiVersion: "v1",
				kind: "Secret",
				metadata: { name, namespace: NAMESPACE },
				stringData: data,
			}),
		);
	};
	await join(`${RELEASE}-app`, {
		BACKUP_S3_KEY: credentials.key,
		BACKUP_S3_KEY_SECRET: credentials.secret,
		BACKUP_CIPHER_PASS: randomBytes(48).toString("base64"),
		DATABASE_BACKUP_REPORTER_PASSWORD: randomBytes(48).toString("base64"),
	});
	await join(`${RELEASE}-postgresql-tls`, {
		"s3-ca.crt": await readFile(path.join(work, "ca.crt"), "utf8"),
	});
	await join(`${RELEASE}-journal-s3`, credentials.journal);
	// Manual backup Jobs exercise recovery. Future schedules keep CronJobs idle while Helm owns suspend.
	const scheduled = new Date(Date.now() + 24 * 60 * 60 * 1000);
	const schedule = [
		scheduled.getUTCMinutes(),
		scheduled.getUTCHours(),
		scheduled.getUTCDate(),
		scheduled.getUTCMonth() + 1,
		"*",
	].join(" ");
	const source = await installedValues();
	// Pausing application replicas lowers the automatic budget, but WAL replay needs the source setting.
	const maxConnections = Number(await psql("SHOW max_connections"));
	if (!Number.isSafeInteger(maxConnections)) {
		throw new Error("the source database returned an invalid max_connections setting");
	}
	// pgBackRest reads the data directory of the cluster's major version.
	const majorVersion = await postgresMajorVersion();
	const backup = (restore: { enabled: boolean; time: string }) => ({
		postgresql: {
			parameters: { max_connections: maxConnections },
			majorVersion,
			backup: {
				clientTlsSecret: "hephaestus-postgresql-backup-tls",
				enabled: true,
				schedule: { full: schedule, differential: schedule },
				s3: {
					bucket: BUCKET,
					endpoint: `s3.${STORAGE_NAMESPACE}.svc`,
					region: "us-east-1",
					uriStyle: "path",
					cidr: podCidr,
					// pgBackRest signs for the host name without a port when the port is 443.
					port: S3_PORT,
					privateCa: true,
				},
				// The drill recovers the installation that owns the backups, so it keeps writing to them.
				readOnly: false,
				restore,
			},
		},
	});
	const backupOn = await drillLayer(work, source, "backup", backup({ enabled: false, time: "" }));
	const nodes = asArray(
		asRecord(parseJson(await kubectl(["get", "nodes", "-o", "json"])), "nodes").items,
		"nodes.items",
	)
		.filter((node) => asRecord(asRecord(node, "node").spec, "node spec").unschedulable !== true)
		.map((node) =>
			asString(asRecord(asRecord(node, "node").metadata, "node metadata").name, "node name"),
		);
	// A node takes a while to pull what each node runs, and the roll of the servers takes longer.
	await Promise.all([install(work, backupOn), replacementNode()]);
	// PostgreSQL reads the bucket's keys at its start, and an install that changes no value of its Pod keeps it.
	await kubectl(["-n", NAMESPACE, "rollout", "restart", `statefulset/${RELEASE}-postgresql`]);
	await kubectl([
		"-n",
		NAMESPACE,
		"rollout",
		"status",
		`statefulset/${RELEASE}-postgresql`,
		"--timeout=10m",
	]);
	await waitForJob(`${RELEASE}-postgresql-backup-stanza-${await revision()}`);
	process.stdout.write("backup drill: the stanza exists and the WAL archive works\n");

	await psql(
		"DROP TABLE IF EXISTS drill_marker; CREATE TABLE drill_marker (note text); INSERT INTO drill_marker VALUES ('in the full backup')",
	);
	await kubectl([
		"-n",
		NAMESPACE,
		"delete",
		"job",
		"drill-full",
		"--ignore-not-found",
		"--wait=true",
	]);
	await kubectl([
		"-n",
		NAMESPACE,
		"create",
		"job",
		"drill-full",
		`--from=cronjob/${RELEASE}-postgresql-backup-full`,
	]);
	await waitForJob("drill-full");
	const horizon = await psql(
		"SELECT oldest_backup_at IS NOT NULL AND oldest_backup_at <= observed_at " +
			"FROM privacy_journal_backup_horizon WHERE id = 1",
	);
	assert.equal(horizon.trim(), "t", "the full backup Job published its recovery point");
	process.stdout.write("backup drill: a full backup completed and published its recovery point\n");
	await psql("INSERT INTO drill_marker VALUES ('only in the WAL archive')");
	const now = await psql(
		"SELECT to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS.US') || '+00'",
	);
	const target = now.trim();
	await psql("SELECT pg_sleep(2); DROP TABLE drill_marker");
	// `check` switches the WAL segment and waits until the archive holds it.
	await kubectl([
		"-n",
		NAMESPACE,
		"exec",
		`${RELEASE}-postgresql-0`,
		"-c",
		"pgbackrest",
		"--",
		"pgbackrest",
		"--stanza=hephaestus",
		"check",
	]);

	const paused = ["--set", "migration.enabled=false,server.stopped=true"];
	await install(work, [...backupOn, ...paused]);
	await kubectl(["-n", NAMESPACE, "scale", `statefulset/${RELEASE}-postgresql`, "--replicas=0"]);
	await kubectl([
		"-n",
		NAMESPACE,
		"wait",
		"--for=delete",
		"pod",
		"-l",
		"app.kubernetes.io/component in (postgresql,server)",
		"--timeout=5m",
	]);
	const claim = `data-${RELEASE}-postgresql-0`;
	const before = asRecord(
		parseJson(await kubectl(["-n", NAMESPACE, "get", "pvc", claim, "-o", "json"])),
		"source claim",
	);
	const originalVolume = asString(asRecord(before.spec, "claim spec").volumeName, "source volume");
	const template = asRecord(
		parseJson(
			await kubectl(["-n", NAMESPACE, "get", "statefulset", `${RELEASE}-postgresql`, "-o", "json"]),
		),
		"StatefulSet",
	);
	const claimTemplate = asRecord(
		asArray(asRecord(template.spec, "StatefulSet spec").volumeClaimTemplates, "claims")[0],
		"claim template",
	);
	const replacement = asArray(
		asRecord(
			parseJson(
				await kubectl([
					"get",
					"nodes",
					"-l",
					`hephaestus.build/restore-drill=${process.pid}`,
					"-o",
					"json",
				]),
			),
			"replacement nodes",
		).items,
		"replacement nodes.items",
	);
	if (replacement.length !== 1) {
		throw new Error("the drill needs exactly one replacement node");
	}
	const replacementName = asString(
		asRecord(asRecord(replacement[0], "node").metadata, "node metadata").name,
		"replacement node name",
	);
	const cordoned: string[] = [];
	let failure: Error | undefined;
	try {
		await kubectl(["-n", NAMESPACE, "delete", "pvc", claim, "--wait=true", "--timeout=5m"]);
		await kubectl(["wait", "--for=delete", `pv/${originalVolume}`, "--timeout=5m"]);
		// Existing Pods, including the S3 repository, keep running; only fresh storage must land elsewhere.
		for (const node of nodes) {
			await kubectl(["cordon", node]);
			cordoned.push(node);
		}
		await kubectl(
			["apply", "-f", "-"],
			JSON.stringify({
				apiVersion: "v1",
				kind: "PersistentVolumeClaim",
				metadata: { name: claim, namespace: NAMESPACE },
				spec: claimTemplate.spec,
			}),
		);
		await install(work, [
			...(await drillLayer(work, source, "restore", backup({ enabled: true, time: target }))),
			...paused,
		]);
		const job = `${RELEASE}-postgresql-backup-restore-${await revision()}`;
		await waitForJob(job, "20m");
		const pods = asArray(
			asRecord(
				parseJson(
					await kubectl(["-n", NAMESPACE, "get", "pods", "-l", `job-name=${job}`, "-o", "json"]),
				),
				"restore Pods",
			).items,
			"restore Pods.items",
		);
		if (
			pods.length === 0 ||
			pods.some(
				(pod) =>
					asRecord(asRecord(pod, "restore Pod").spec, "Pod spec").nodeName !== replacementName,
			)
		) {
			throw new Error("the restore did not run exclusively on the replacement node");
		}
		process.stdout.write(`backup drill: restored to ${target} on a new node, claim and volume\n`);
	} catch (error) {
		failure =
			error instanceof Error ? error : new Error("the restore drill failed", { cause: error });
	} finally {
		const cleanup = await Promise.allSettled(
			cordoned.map(async (node) => kubectl(["uncordon", node])),
		);
		for (const result of cleanup) {
			if (result.status === "rejected") {
				failure ??= new Error("could not uncordon a source node", { cause: result.reason });
			}
		}
	}
	if (failure !== undefined) {
		throw failure;
	}
	await install(work, [...backupOn, ...paused]);
	await recoveryEnds();
	const restoredPod = asRecord(
		parseJson(
			await kubectl(["-n", NAMESPACE, "get", "pod", `${RELEASE}-postgresql-0`, "-o", "json"]),
		),
		"restored PostgreSQL Pod",
	);
	if (asRecord(restoredPod.spec, "Pod spec").nodeName !== replacementName) {
		throw new Error("PostgreSQL did not start on the replacement node");
	}
	const rows = await psql("SELECT note FROM drill_marker ORDER BY note");
	const notes = rows.trim().split("\n");
	if (notes.join("|") !== "in the full backup|only in the WAL archive") {
		throw new Error(`the restored table holds ${JSON.stringify(notes)}, not both rows`);
	}
	process.stdout.write("backup drill: both rows are back, and the dropped table is restored\n");
	await psql(await readFile(path.join(CHART, "files", "restore-clone-lockdown.sql"), "utf8"));
	await install(work, backupOn);
	await verify();
}

/** The fake model provider's namespace: the capacity fixture renders only `capacity-bench-*` names. */
const ROLL_PROVIDER = "capacity-bench-turn-roll";
/** The fake model provider's Service. docs/admin/private-network.mdx § Admit a model endpoint on a private network. */
const REPLAY_HOST = `replay.${ROLL_PROVIDER}.svc.cluster.local`;
/** The team proof's recording forwarder to the live gateway (scripts/team-proof-live-proxy.ts), beside the fake. */
const LIVE_HOST = `live.${ROLL_PROVIDER}.svc.cluster.local`;
/** The synthetic workspace and admin that `scripts/capacity-bench/seed-identities.sql` links. */
const ROLL_WORKSPACE = "capacity-bench-course";
/** That workspace's id and slug, as `scripts/capacity-bench/seed-identities.sql` seeds it. */
const ROLL_WORKSPACE_REF = { id: 986_600, slug: ROLL_WORKSPACE } as const;
const ROLL_ADMIN = "capacity-bench-000";
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/u;
const DNS_LABEL = /^[a-z0-9](?:[-a-z0-9]{0,61}[a-z0-9])?$/u;

/**
 * A one-shot Pod from the chart's server template with the e2e sign-in, for the drill's synthetic
 * admin. The production profile refuses that sign-in, so the Pod runs the e2e profile on the
 * release's database and secrets. It listens on loopback, and a readiness gate that nothing sets
 * keeps it out of every Service: only `kubectl port-forward` reaches it. `extraEnv` replaces
 * variables of the template, so this server and the release's own reach the same fakes.
 */
export function signInPod(
	deployment: unknown,
	name: string,
	extraEnv: Readonly<Record<string, string>> = {},
): Record<string, unknown> {
	const root = asRecord(deployment, "server Deployment");
	const metadata = asRecord(root.metadata, "server metadata");
	const template = asRecord(asRecord(root.spec, "server spec").template, "server template");
	const spec = asRecord(template.spec, "server Pod spec");
	const containers = asArray(spec.containers, "server containers");
	if (containers.length !== 1) {
		throw new Error("the sign-in Pod needs the chart's single-container server template");
	}
	const container = asRecord(containers[0], "server container");
	const overrides: Record<string, string> = {
		SPRING_PROFILES_ACTIVE: "e2e",
		// The production profile's database settings. Kubernetes expands the chart's variables above.
		SPRING_DATASOURCE_URL: "jdbc:$(DATABASE_URL)",
		SPRING_DATASOURCE_USERNAME: "$(DATABASE_USERNAME)",
		SPRING_DATASOURCE_PASSWORD: "$(DATABASE_PASSWORD)",
		// The migration Job owns the schema; the release's server dispatches the inbox.
		SPRING_LIQUIBASE_ENABLED: "false",
		SPRING_DOCKER_COMPOSE_ENABLED: "false",
		HEPHAESTUS_SYNC_RUN_ON_STARTUP: "false",
		// The e2e profile turns GitLab on; keep the release's choice.
		HEPHAESTUS_INTEGRATION_GITLAB_ENABLED: "$(GITLAB_ENABLED)",
		// The synthetic admin has no passkey.
		HEPHAESTUS_AUTH_ASSURANCE_ENFORCED: "false",
		SERVER_ADDRESS: "127.0.0.1",
		// The release's issuer and passkey origins are HTTPS, which refuse the e2e profile's insecure cookies. The
		// drill reads its session token from the response header, so a secure cookie is no obstacle over the port-forward.
		HEPHAESTUS_AUTH_COOKIE_SECURE: "true",
		...extraEnv,
	};
	const env = asArray(container.env ?? [], "server env")
		.map((variable) => asRecord(variable, "server env variable"))
		.filter((variable) => !Object.hasOwn(overrides, String(variable.name)));
	return {
		apiVersion: "v1",
		kind: "Pod",
		metadata: {
			...asRecord(template.metadata, "server template metadata"),
			name,
			namespace: metadata.namespace,
		},
		spec: {
			...spec,
			restartPolicy: "Never",
			readinessGates: [{ conditionType: "hephaestus.build/never-ready" }],
			containers: [
				{
					...container,
					env: [...env, ...Object.entries(overrides).map(([key, value]) => ({ name: key, value }))],
				},
			],
		},
	};
}

/** The local port that `kubectl port-forward` reports: `Forwarding from 127.0.0.1:<port> -> <port>`. */
export function forwardedPort(text: string): number | undefined {
	const port = /^Forwarding from 127\.0\.0\.1:(?<port>\d+) -> \d+$/mu.exec(text)?.groups?.port;
	return port === undefined ? undefined : Number(port);
}

/** A local port to `port` of the Pod, or of a `kind/name` resource such as `deployment/replay`, until `stop`. */
export async function portForward(
	pod: string,
	port: number,
	namespaceName = NAMESPACE,
): Promise<{ port: number; stop: () => void }> {
	const child = spawn(
		"kubectl",
		[
			"-n",
			namespaceName,
			"port-forward",
			"--address",
			"127.0.0.1",
			pod.includes("/") ? pod : `pod/${pod}`,
			`:${port}`,
		],
		{ stdio: ["ignore", "pipe", "inherit"] },
	);
	const stop = () => {
		child.kill("SIGTERM");
	};
	const local = Promise.withResolvers<number>();
	let seen = "";
	child.stdout.on("data", (chunk: Buffer) => {
		seen += chunk.toString();
		const found = forwardedPort(seen);
		if (found !== undefined) {
			local.resolve(found);
		}
	});
	child.once("error", local.reject);
	child.once("exit", (code, signal) => {
		local.reject(new Error(`kubectl port-forward ended with ${exitStatus(code, signal)}`));
	});
	const timer = setTimeout(() => {
		local.reject(new Error(`kubectl port-forward to ${pod} opened no port in 60 seconds`));
	}, 60_000);
	try {
		return { port: await local.promise, stop };
	} catch (error) {
		stop();
		throw error;
	} finally {
		clearTimeout(timer);
	}
}

/** The drill turn's run fence and physical conversation sandbox, from the database. */
export interface TurnState {
	status: string;
	attempt: number;
	runId: string;
	epoch: number;
	sandboxId: string | null;
	claim: string | null;
}

export function turnState(text: string): TurnState {
	const row = asRecord(parseJson(text), "turn state");
	const { status, attempt, runId, epoch, sandboxId, claim } = row;
	if (
		typeof status !== "string" ||
		typeof attempt !== "number" ||
		!Number.isInteger(attempt) ||
		attempt < 0
	) {
		throw new TypeError(`the turn state has no status or attempt: ${text}`);
	}
	if (
		typeof runId !== "string" ||
		!UUID.test(runId) ||
		typeof epoch !== "number" ||
		!Number.isInteger(epoch) ||
		epoch < 0
	) {
		throw new TypeError(`the turn state has no run fence: ${text}`);
	}
	if (sandboxId !== null && (typeof sandboxId !== "string" || !UUID.test(sandboxId))) {
		throw new TypeError(`the conversation sandbox has no valid id: ${text}`);
	}
	if (claim !== null && (typeof claim !== "string" || !DNS_LABEL.test(claim))) {
		throw new TypeError(`the conversation sandbox claim has no valid name: ${text}`);
	}
	if ((sandboxId === null) !== (claim === null)) {
		throw new TypeError(`the conversation sandbox and its claim disagree: ${text}`);
	}
	return { status, attempt, runId, epoch, sandboxId, claim };
}

/** What the drill turn left: its status and attempt, its answer, and each `bash` result in order. */
export interface TurnOutcome {
	status: string;
	attempt: number;
	answer: string;
	bash: readonly { isError: boolean; text: string }[];
}

export function turnOutcome(text: string): TurnOutcome {
	const row = asRecord(parseJson(text), "turn outcome");
	const { status, attempt, answer } = row;
	if (typeof status !== "string" || typeof attempt !== "number" || typeof answer !== "string") {
		throw new TypeError("the turn outcome has no status, attempt or answer");
	}
	const bash = asArray(row.bash, "bash results").map((entry) => {
		const result = asRecord(entry, "bash result");
		return { isError: result.isError === true, text: asString(result.text, "bash result text") };
	});
	return { status, attempt, answer, bash };
}

/** One check of the drill: its claim, and why it failed when it did. */
export interface RollCheck {
	claim: string;
	failure: string | undefined;
}

/** The checks that the turn still holds its run fence and physical conversation sandbox. */
export function heldChecks(
	after: string,
	recorded: { attempt: number; runId: string; epoch: number; sandboxId: string; claim: string },
	observed: TurnState,
): RollCheck[] {
	return [
		{
			claim: `${after}, the turn is RUNNING`,
			failure: observed.status === "RUNNING" ? undefined : `the turn is ${observed.status}`,
		},
		{
			claim: `${after}, the turn runs attempt ${recorded.attempt}`,
			failure:
				observed.attempt === recorded.attempt ? undefined : `it runs attempt ${observed.attempt}`,
		},
		{
			claim: `${after}, the turn holds run ${recorded.runId}`,
			failure: observed.runId === recorded.runId ? undefined : `it holds run ${observed.runId}`,
		},
		{
			claim: `${after}, the turn holds epoch ${recorded.epoch}`,
			failure: observed.epoch === recorded.epoch ? undefined : `it holds epoch ${observed.epoch}`,
		},
		{
			claim: `${after}, the turn holds sandbox ${recorded.sandboxId}`,
			failure:
				observed.sandboxId === recorded.sandboxId
					? undefined
					: `it holds sandbox ${observed.sandboxId ?? "none"}`,
		},
		{
			claim: `${after}, the turn holds claim ${recorded.claim}`,
			failure:
				observed.claim === recorded.claim
					? undefined
					: `it holds claim ${observed.claim ?? "none"}`,
		},
	];
}

/** The checks of the ended turn: DONE on its first attempt, every `bash` call succeeded, and the answer has their output. */
export function outcomeChecks(outcome: TurnOutcome): RollCheck[] {
	const outputs = outcome.bash.map((_, index) => rollOutput(index + 1));
	const failed = outcome.bash.findIndex(
		(result, index) => result.isError || !result.text.includes(outputs[index] ?? ""),
	);
	let bashFailure: string | undefined;
	if (outcome.bash.length === 0) {
		bashFailure = "the turn stored no bash result";
	} else if (failed !== -1) {
		bashFailure = `bash call ${failed + 1} returned ${JSON.stringify(outcome.bash[failed]?.text.slice(0, 200))}`;
	}
	const missing = outputs.filter((printed) => !outcome.answer.includes(printed));
	return [
		{
			claim: "the turn ended DONE",
			failure: outcome.status === "DONE" ? undefined : `it ended ${outcome.status}`,
		},
		{
			claim: "the turn ran one attempt",
			failure: outcome.attempt === 1 ? undefined : `it ran ${outcome.attempt} attempts`,
		},
		{
			claim: `each of the ${outcome.bash.length} bash calls succeeded in the conversation sandbox`,
			failure: bashFailure,
		},
		{
			claim: "the answer contains the output of each bash call",
			failure:
				missing.length === 0
					? undefined
					: `the answer lacks ${missing.join(", ")}: ${outcome.answer}`,
		},
	];
}

function report(checks: readonly RollCheck[], drill = "turn roll"): void {
	for (const { claim, failure } of checks) {
		if (failure !== undefined) {
			throw new Error(`${drill}: ${claim}: no, ${failure}`);
		}
		process.stdout.write(`${drill}: ${claim}\n`);
	}
}

/** Reads `read` twice a second until `done`, for up to `minutes`. */
async function until<T>(
	what: string,
	minutes: number,
	read: () => Promise<T>,
	done: (value: T) => boolean,
	drill = "turn roll",
): Promise<T> {
	const deadline = Date.now() + minutes * 60_000;
	for (;;) {
		const value = await read();
		if (done(value)) {
			return value;
		}
		if (Date.now() > deadline) {
			throw new Error(`${drill}: ${what} in ${minutes} minutes; last ${JSON.stringify(value)}`);
		}
		await sleep(500);
	}
}

/** The claim's Kubernetes identity; its DB sandbox label prevents an unrelated claim from passing. */
async function sandboxClaimIdentity(name: string, sandboxId: string): Promise<string | null> {
	const text = await kubectl([
		"-n",
		SANDBOXES,
		"get",
		"sandboxclaim",
		name,
		"--ignore-not-found",
		"-o",
		"json",
	]);
	if (text.trim() === "") {
		return null;
	}
	const metadata = asRecord(asRecord(parseJson(text), "SandboxClaim").metadata, "claim metadata");
	const labels = asRecord(metadata.labels, "claim labels");
	if (labels["hephaestus.build/sandbox-id"] !== sandboxId || metadata.deletionTimestamp != null) {
		throw new Error(`the conversation sandbox claim ${name} is unrelated or is being deleted`);
	}
	const pod = asRecord(
		parseJson(await kubectl(["-n", SANDBOXES, "get", "pod", name, "-o", "json"])),
		"sandbox Pod",
	);
	const podMetadata = asRecord(pod.metadata, "sandbox Pod metadata");
	const owner = asArray(podMetadata.ownerReferences, "sandbox Pod owners")
		.map((reference) => asRecord(reference, "Pod owner"))
		.find((reference) => reference.kind === "Sandbox" && reference.controller === true);
	assert.equal(
		asRecord(podMetadata.labels, "sandbox Pod labels")["agents.x-k8s.io/sandbox-uid"],
		asString(owner?.uid, "owning Sandbox UID"),
		"the controller must label the Pod with the UID used for Service routing",
	);
	return `${asString(metadata.uid, "claim uid")}/${asString(podMetadata.uid, "sandbox Pod uid")}`;
}

/**
 * The Slack Web API that the servers of the drill call, and the member's Slack identity (`scripts/slack-fake.ts`).
 * The fake is the Service `slack` of the provider's namespace, on the port that `networkPolicy.modelEndpoints` opens.
 */
export const SLACK_API_BASE = `http://slack.${ROLL_PROVIDER}.svc.cluster.local:8080`;
const SLACK_DM = "D0TURNROLL";
export const SLACK_API_BASE_ENV = "SLACK_API_BASE_URL";
/** What the fake model says once the drill released it and no `bash` result is left to repeat. */
const SLACK_ANSWER = "The commands printed";

/** The calls from the `after`th on; the fake holds the request until there is one, or `timeoutMs` passes. */
async function slackReceived(
	after: number,
	timeoutMs: number,
	signal: AbortSignal,
): Promise<ReceivedCall[]> {
	return receivedCalls(
		await kubectl(
			[
				"-n",
				ROLL_PROVIDER,
				"exec",
				"deployment/slack",
				"--",
				"node",
				"-e",
				`fetch('http://127.0.0.1:8080/received?after=${after}&timeoutMs=${Math.floor(timeoutMs)}').then((r)=>r.text()).then((t)=>process.stdout.write(t))`,
			],
			undefined,
			signal,
		),
	);
}

/** Installs Slack in the workspace through the server's OAuth callback, and links the member's Slack identity. */
async function installSlack(
	base: string,
	token: string,
	workspace: { id: number; slug: string } = ROLL_WORKSPACE_REF,
): Promise<void> {
	const started = asRecord(
		await syntheticApi(base, token)("POST", `/workspaces/${workspace.slug}/connections`, {
			kind: "SLACK",
		}),
		"install",
	);
	const state = installState(
		asString(asRecord(started.nextAction, "install next action").url, "install page"),
	);
	const callback = await fetch(
		`${base}/oauth/callback/slack?${new URLSearchParams({ code: FAKE_INSTALL_CODE, state })}`,
		{ headers: { cookie: installCookie(state), accept: "application/json" }, redirect: "manual" },
	);
	const callbackBody = await callback.text();
	const installed = await psql(
		`SELECT state FROM connection WHERE workspace_id = ${workspace.id} AND kind = 'SLACK'`,
	);
	const connection = installed.trim();
	report([
		{
			claim:
				"the Slack install ended through the server's OAuth callback with an ACTIVE connection",
			failure:
				connection === "ACTIVE"
					? undefined
					: `the callback answered ${String(callback.status)} ${callbackBody.slice(0, 200)}; the connection is '${connection}'`,
		},
	]);
	await psql(
		`INSERT INTO identity (account_id, provider_id, provider_user_key, provider_team_id, linked_via, linked_at, last_login_at) SELECT a.id, p.id, '${FAKE_MEMBER}', '${FAKE_TEAM.id}', 'MANUAL', now(), now() FROM account a JOIN identity_provider p ON p.type = 'SLACK' AND p.server_url = 'https://slack.com' WHERE a.display_name = '${ROLL_ADMIN}' ON CONFLICT DO NOTHING`,
	);
}

/** Sends the member's direct message as a signed Events API request, which the server stores for its workspace. */
async function sendSlackMessage(base: string, signingSecret: string): Promise<string> {
	const now = Date.now();
	const sent = Math.floor(now / 1000);
	const ts = slackTs(now);
	const event = directMessageEvent({
		team: FAKE_TEAM.id,
		user: FAKE_MEMBER,
		channel: SLACK_DM,
		text: "Which commands did you run?",
		ts,
		eventId: `Ev${randomUUID().replaceAll("-", "").slice(0, 16)}`,
	});
	// Provider webhooks stay at the server root, outside `/api`.
	const delivery = await fetch(new URL("/webhooks/slack", base), {
		method: "POST",
		headers: {
			"content-type": "application/json",
			"x-slack-request-timestamp": String(sent),
			"x-slack-signature": slackSignature(signingSecret, sent, event),
		},
		body: event,
	});
	const deliveryBody = await delivery.text();
	report([
		{
			claim: "the signed Slack event was stored for its workspace",
			failure:
				delivery.status === 202
					? undefined
					: `the webhook answered ${String(delivery.status)} ${deliveryBody.slice(0, 200)}`,
		},
	]);
	return ts;
}

/** The whole wait for the Slack reply, after the event was stored. */
const SLACK_REPLY_MINUTES = 5;

/** The request id of a Slack direct message: team, channel and message `ts` (`SlackConversationService.requestId`). */
function slackRequestId(ts: string): string {
	return `slack:${FAKE_TEAM.id}:${SLACK_DM}:${ts}`;
}

/**
 * What the server records of every Slack turn of the workspace and of the outbox post of its reply. The post is the
 * action whose key names the turn's own question, so another turn's reply is never this turn's.
 */
async function slackSnapshot(ts: string, signal: AbortSignal): Promise<SlackTurnState | null> {
	return slackTurnState(
		await psql(
			`SELECT coalesce(json_agg(json_build_object('requestId', q.request_id, 'status', t.status, 'entries', coalesce((SELECT json_agg(json_build_object('text', e.text, 'slackTs', e.slack_ts) ORDER BY e.seq) FROM conversation_entry e WHERE e.turn_id = t.id AND e.kind = 'ANSWER'), '[]'::json), 'post', (SELECT a.state || coalesce(':' || a.stop_reason, '') FROM agent_action a WHERE a.workspace_id = t.workspace_id AND a.kind = 'SLACK_POST' AND a.idempotency_key = 'slack_reply:' || q.id))), '[]'::json) FROM conversation_entry q JOIN conversation_turn t ON t.id = q.turn_id AND t.workspace_id = q.workspace_id WHERE q.workspace_id = 986600 AND q.kind = 'USER' AND q.surface = 'SLACK'`,
			signal,
		),
		slackRequestId(ts),
	);
}

/** The outbox row of the reply to the message `ts`, as JSON, without its payload. */
async function slackAction(ts: string, signal: AbortSignal): Promise<string> {
	return psql(
		`SELECT coalesce(json_agg(json_build_object('state', a.state, 'stop_reason', a.stop_reason, 'attempts', a.attempts, 'max_attempts', a.max_attempts, 'write_started_at', a.write_started_at, 'created_at', a.created_at, 'next_attempt_at', a.next_attempt_at, 'updated_at', a.updated_at, 'ended_at', a.ended_at)), '[]'::json) FROM conversation_entry q JOIN agent_action a ON a.workspace_id = q.workspace_id AND a.kind = 'SLACK_POST' AND a.idempotency_key = 'slack_reply:' || q.id WHERE q.workspace_id = ${ROLL_WORKSPACE_REF.id} AND q.kind = 'USER' AND q.surface = 'SLACK' AND q.request_id = '${slackRequestId(ts)}'`,
		signal,
	);
}

/** How long each read of the evidence may take after the Slack reply failed. */
const SLACK_EVIDENCE_MS = 30_000;

/** The checks on the Slack turn and on what the fake received for it. */
export function slackTurnChecks(reply: ReceivedCall, turn: SlackTurnState | null): RollCheck[] {
	return [
		{
			claim: "the Slack turn ended DONE",
			failure: turn?.status === "DONE" ? undefined : `it ended ${String(turn?.status)}`,
		},
		{
			claim: "the answer is the model's, not a refusal",
			failure:
				turn?.answer.includes(SLACK_ANSWER) === true
					? undefined
					: `the answer is ${JSON.stringify(turn?.answer)}`,
		},
		{
			claim: "the fake Slack received the answer as chat.postMessage in the member's DM",
			failure: reply.channel === SLACK_DM ? undefined : `it went to ${String(reply.channel)}`,
		},
		{
			claim:
				"the reader sees the answer in the posted blocks, and the notification text has it too",
			failure:
				reply.blocksText?.includes(SLACK_ANSWER) === true &&
				reply.text?.includes(SLACK_ANSWER) === true
					? undefined
					: `the blocks say ${JSON.stringify(reply.blocksText)}, the text ${JSON.stringify(reply.text)}`,
		},
		{
			claim: "the reply carried the bot token that the install stored",
			failure: reply.authorized ? undefined : "its token is not the install's",
		},
		{
			claim: "the server recorded the reply's Slack ts on the answer",
			failure:
				reply.ts !== null && reply.ts === turn?.replyTs
					? undefined
					: `the answer's ts is ${String(turn?.replyTs)}, the fake's ${String(reply.ts)}`,
		},
	];
}

/**
 * A Slack message from a member's linked Slack identity reaches a turn, and the answer comes back to Slack. The
 * install runs through the server's own OAuth callback against the fake, and the message is a signed Events API
 * request, so the server verifies what it verifies for Slack. The turn runs in the member's conversation sandbox.
 */
async function slackTurn(base: string, token: string, signingSecret: string): Promise<void> {
	// A release starts with Silent Mode on, which suppresses every outbound post. The instance admin releases it through
	// the API, as an operator does. This release has no real provider: its only outbound targets are the two fakes.
	// Silent Mode stays on for the app turn, which posts nothing outward, and a regression that silences the reply
	// again still ends the wait at once (`CANCELLED:SILENCED`).
	const engaged = await releaseSilentMode(base, token);
	report([
		{
			claim: "Silent Mode is released before the Slack message",
			failure: engaged ? "the instance settings still show it engaged" : undefined,
		},
	]);
	await installSlack(base, token);
	const ts = await sendSlackMessage(base, signingSecret);
	const { reply, turn } = await awaitSlackReply(Date.now() + SLACK_REPLY_MINUTES * 60_000, {
		now: Date.now,
		receive: slackReceived,
		snapshot: async (signal) => slackSnapshot(ts, signal),
	}).catch(async (error: unknown) => {
		// Read here: the drill deletes the fake and its list when it ends.
		const evidence = await slackFailureEvidence({
			calls: async () => slackReceived(0, 0, AbortSignal.timeout(SLACK_EVIDENCE_MS)),
			action: async () => slackAction(ts, AbortSignal.timeout(SLACK_EVIDENCE_MS)),
		});
		process.stderr.write(`${evidence.join("\n")}\n`);
		throw error;
	});
	report(slackTurnChecks(reply, turn));
}

async function rollRestart(
	deployment: string,
	env: Readonly<Record<string, string>> = {},
): Promise<void> {
	// A changed Pod template rolls a Deployment as a restart does, so the roll that the drill needs can carry `env`.
	await kubectl(
		Object.keys(env).length === 0
			? ["-n", NAMESPACE, "rollout", "restart", `deployment/${deployment}`]
			: [
					"-n",
					NAMESPACE,
					"set",
					"env",
					`deployment/${deployment}`,
					...Object.entries(env).map(([name, value]) => `${name}=${value}`),
				],
	);
	// The sandbox keeps running while server replicas are replaced.
	await kubectl([
		"-n",
		NAMESPACE,
		"rollout",
		"status",
		`deployment/${deployment}`,
		"--timeout=15m",
	]);
}

/** What both turn drills start from: the sign-in server's API, the synthetic admin's token and the Slack secret. */
interface TurnDrill {
	base: string;
	/** The sign-in server's Pod. */
	signIn: string;
	token: string;
	slackSigningSecret: string;
}

/** What a drill adds to the turn drills' release: the model's scripted replies, and server settings. */
interface TurnDrillOptions {
	/** The fake provider answers from this script (scripts/lib/capacity-script.ts) instead of roll mode. */
	script?: string;
	/**
	 * Server variables for settings that the chart has no value for. They are set before the sign-in server starts,
	 * which copies the Deployment's environment, so both servers decide alike.
	 */
	serverEnv?: Readonly<Record<string, string>>;
	/** Also serve the recording forwarder to this gateway, and admit it as a model host. */
	liveUpstream?: string;
}

/** Starts the sign-in Pod `name` from the release's server Deployment and waits until it is ready. */
async function startSignIn(name: string): Promise<void> {
	const server = parseJson(
		await kubectl(["-n", NAMESPACE, "get", "deployment", `${RELEASE}-server`, "-o", "json"]),
	);
	await kubectl(["-n", NAMESPACE, "delete", "pod", name, "--ignore-not-found", "--wait=true"]);
	await apply(signInPod(server, name, { [SLACK_API_BASE_ENV]: SLACK_API_BASE }));
	try {
		await kubectl([
			"-n",
			NAMESPACE,
			"wait",
			"--for=jsonpath={.status.phase}=Running",
			`pod/${name}`,
			"--timeout=5m",
		]);
		// The container's readiness probe passes; the Pod's readiness gate keeps it out of the Service.
		await kubectl([
			"-n",
			NAMESPACE,
			"wait",
			"--for=jsonpath={.status.containerStatuses[0].ready}=true",
			`pod/${name}`,
			"--timeout=10m",
		]);
	} catch (error) {
		// `withTurnDrill` deletes the Pod when it fails, so what it shows must be printed now.
		for (const args of [
			["describe", "pod", name],
			["logs", name, "--tail=200"],
		]) {
			const shown = await kubectl(["-n", NAMESPACE, ...args]).catch(String);
			process.stdout.write(`${name}: kubectl ${args.join(" ")}\n${shown}\n`);
		}
		throw error;
	}
}

/**
 * Installs the release beside the fake model provider in roll mode and the Slack fake, starts the sign-in server,
 * signs in the synthetic admin and binds the fake model to its workspace, then runs `body` on that release.
 */
async function withTurnDrill(
	name: string,
	work: string,
	podCidr: string,
	extra: readonly string[],
	profiles: readonly string[],
	body: (drill: TurnDrill) => Promise<void>,
	options: TurnDrillOptions = {},
): Promise<void> {
	const replay = path.join(work, `${name}-replay.json`);
	const manifest = path.join(work, `${name}-provider.json`);
	await writeFile(
		replay,
		JSON.stringify({
			provenance: "assumed",
			source: `${name} drill: a fast fake, so the commands set the turn's length`,
			samples: [{ ttftMs: 100, durationMs: 500, inputTokens: 100, outputTokens: 20, status: 200 }],
		}),
	);
	await rm(manifest, { force: true });
	await run(process.execPath, [
		path.join(ROOT, "scripts", "capacity-fixture.ts"),
		"--namespace",
		ROLL_PROVIDER,
		"--replay",
		replay,
		"--out",
		manifest,
		"--tool-mode",
		options.script === undefined ? "roll" : "script",
		...(options.script === undefined ? [] : ["--script", options.script]),
		"--client",
		NAMESPACE,
		"--slack",
		...(options.liveUpstream === undefined ? [] : ["--live-upstream", options.liveUpstream]),
	]);
	// A provider of an earlier drill holds its release.
	await kubectl(["delete", "namespace", ROLL_PROVIDER, "--ignore-not-found", "--wait=true"]);
	await kubectl(["apply", "-f", manifest]);
	const signIn = `${RELEASE}-${name}-sign-in`;
	let forward: { port: number; stop: () => void } | undefined;
	try {
		// New for this run and kept in the release's Secret, which the Pods of the install read. Each run writes
		// them under one field manager, so a later run on a release replaces the secrets of an earlier one.
		const slackSecrets = {
			SLACK_SIGNING_SECRET: randomBytes(32).toString("hex"),
			SLACK_CLIENT_SECRET: randomBytes(32).toString("hex"),
		};
		await kubectl(
			["apply", "--server-side", "--field-manager=hephaestus-turn-roll", "-f", "-"],
			JSON.stringify({
				apiVersion: "v1",
				kind: "Secret",
				metadata: { name: `${RELEASE}-app`, namespace: NAMESPACE },
				stringData: slackSecrets,
			}),
		);
		// docs/admin/private-network.mdx § Admit a model endpoint on a private network, with the Pod network as that network.
		const host = REPLAY_HOST;
		const settings = [
			...extra,
			...(await layer(work, name, {
				config: {
					llmPrivateHosts: [host, ...(options.liveUpstream === undefined ? [] : [LIVE_HOST])],
					llmPrivateHostsAllowHttp: true,
					slack: { enabled: true, clientId: "turn-roll-slack-client" },
				},
				// Both fakes, and the team proof's forwarder, serve on 8080 in the Pod network.
				networkPolicy: { modelEndpoints: [{ cidr: podCidr, ports: [8080] }] },
			})),
		];
		const fakes = ["replay", "slack", ...(options.liveUpstream === undefined ? [] : ["live"])];
		const deployment = `deployment/${RELEASE}-server`;
		const installed = await kubectl([
			"-n",
			NAMESPACE,
			"get",
			deployment,
			"--ignore-not-found",
			"-o",
			"name",
		]);
		// On a first install the sign-in server starts beside the release's own, and all of them wait for the schema.
		// Otherwise the Deployment holds the settings of an earlier run until this one has changed it.
		const early = installed.trim() === "" && options.serverEnv === undefined;
		// The install takes longer, and no server calls a fake before the first request below.
		await Promise.all([
			install(work, settings, profiles),
			...(early
				? [
						kubectl(["-n", NAMESPACE, "wait", "--for=create", deployment, "--timeout=5m"]).then(
							async () => startSignIn(signIn),
						),
					]
				: []),
			...fakes.map(async (fake) =>
				kubectl(["-n", ROLL_PROVIDER, "rollout", "status", `deployment/${fake}`, "--timeout=5m"]),
			),
		]);
		if (options.serverEnv !== undefined) {
			await rollRestart(`${RELEASE}-server`, options.serverEnv);
		}
		if (!early) {
			await startSignIn(signIn);
		}
		forward = await portForward(signIn, 8080);
		const base = `http://127.0.0.1:${forward.port}/api`;
		const token = await syntheticSession(base, ROLL_ADMIN, true);
		await psql(
			await readFile(path.join(ROOT, "scripts", "capacity-bench", "seed-identities.sql"), "utf8"),
		);
		await bindReplayModel(
			syntheticApi(base, token),
			ROLL_WORKSPACE,
			`http://${host}:8080/v1`,
			// The longest turn: ModelAssignmentLimits.MAX_CONVERSATION_TURN_SECONDS.
			900,
		);
		await body({
			base,
			signIn,
			token,
			slackSigningSecret: slackSecrets.SLACK_SIGNING_SECRET,
		});
	} finally {
		forward?.stop();
		await kubectl(["-n", NAMESPACE, "delete", "pod", signIn, "--ignore-not-found", "--wait=false"]);
		// Without its provider, a turn that a failed drill left fails at its next model call.
		await kubectl(["delete", "namespace", ROLL_PROVIDER, "--ignore-not-found", "--wait=false"]);
	}
}

/**
 * Uninstalls the release and deletes its sandboxes; `prepare`'s namespaces, Secrets and values stay, so `install` can run
 * the same images again. Without `keepData`, the database volume goes too, and the sandbox namespace is made again, as
 * `prepare` makes it: the next install starts on an empty database.
 */
async function removeRelease({ keepData }: { keepData: boolean }): Promise<void> {
	// Keep the database available until the server's drain has ended.
	const server = await kubectl([
		"-n",
		NAMESPACE,
		"get",
		"deployment",
		`${RELEASE}-server`,
		"--ignore-not-found",
		"-o",
		"name",
	]);
	if (server.trim() !== "") {
		await kubectl(["-n", NAMESPACE, "scale", `deployment/${RELEASE}-server`, "--replicas=0"]);
		const listed = await kubectl([
			"-n",
			NAMESPACE,
			"get",
			"pods",
			"-l",
			`app.kubernetes.io/instance=${RELEASE},app.kubernetes.io/component=server`,
			"-o",
			"name",
		]);
		const pods = listed.trim().split("\n").filter(Boolean);
		if (pods.length > 0) {
			await kubectl(["-n", NAMESPACE, "wait", "--for=delete", ...pods, "--timeout=15m"]);
		}
	}
	await kubectl([
		"delete",
		"namespace",
		SANDBOXES,
		"--ignore-not-found",
		"--wait=true",
		"--timeout=5m",
	]);
	await run("helm", [
		"uninstall",
		RELEASE,
		"-n",
		NAMESPACE,
		"--ignore-not-found",
		"--wait",
		"--timeout=5m",
	]);
	if (!keepData) {
		await kubectl([
			"-n",
			NAMESPACE,
			"delete",
			"pvc",
			`data-${RELEASE}-postgresql-0`,
			"--ignore-not-found",
			"--wait=true",
			"--timeout=5m",
		]);
		await namespace(SANDBOXES);
	}
}

/** A free local port, for a forward that keeps its port across restarts. */
async function freeLocalPort(): Promise<number> {
	const server = createServer();
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const address = server.address();
	server.close();
	if (address === null || typeof address === "string") {
		throw new Error("no free local port");
	}
	return address.port;
}

/** Waits until something listens on the local port, for up to a minute. */
async function listening(port: number): Promise<void> {
	for (let attempt = 0; attempt < 300; attempt += 1) {
		const socket = connect(port, "127.0.0.1");
		const opened = await Promise.race([
			once(socket, "connect")
				.then(() => true)
				.catch(() => false),
			once(socket, "error").then(() => false),
		]);
		socket.destroy();
		if (opened) {
			return;
		}
		await sleep(200);
	}
	throw new Error(`nothing listens on local port ${port}`);
}

/**
 * A kubectl process that the drill starts again whenever it ends, on the same local port, until `stop`. A port
 * forward ends on a broken stream and never reconnects, and the team proof's journey runs for more than an hour.
 */
function lasting(args: readonly string[]): () => void {
	let stopped = false;
	let child = spawn("kubectl", args, { stdio: ["ignore", "ignore", "inherit"] });
	const restart = () => {
		if (!stopped) {
			setTimeout(() => {
				if (!stopped) {
					child = spawn("kubectl", args, { stdio: ["ignore", "ignore", "inherit"] });
					child.once("exit", restart);
				}
			}, 1000);
		}
	};
	child.once("exit", restart);
	return () => {
		stopped = true;
		child.kill("SIGTERM");
	};
}

/** A lasting forward to `port` of `target` (a Pod, or `kind/name`), as a local base URL. */
async function lastingForward(
	stops: (() => void)[],
	target: string,
	port: number,
	namespaceName = NAMESPACE,
): Promise<string> {
	const local = await freeLocalPort();
	const resource = target.includes("/") ? target : `pod/${target}`;
	stops.push(
		lasting([
			"-n",
			namespaceName,
			"port-forward",
			"--address",
			"127.0.0.1",
			resource,
			`${local}:${port}`,
		]),
	);
	await listening(local);
	return `http://127.0.0.1:${local}`;
}

/**
 * Follows the log of every Pod of the release and of its sandboxes into `store`, one file per Pod, from the time the
 * Pod appears; an ended Pod keeps its file. A follow that fails, such as one of a container that has not started,
 * is tried again at the next look.
 */
function collectLogs(store: string): () => void {
	const followed = new Map<string, ReturnType<typeof spawn>>();
	let stopped = false;
	const look = async () => {
		for (const namespaceName of [NAMESPACE, SANDBOXES]) {
			const names = await kubectl(["-n", namespaceName, "get", "pods", "-o", "name"]).catch(
				() => "",
			);
			for (const name of names.split("\n").filter((line) => line.startsWith("pod/"))) {
				const key = `${namespaceName}_${name.slice("pod/".length)}`;
				if (stopped || followed.has(key)) {
					continue;
				}
				const child = spawn(
					"kubectl",
					["-n", namespaceName, "logs", "-f", "--all-containers", "--prefix", name],
					{
						stdio: ["ignore", "pipe", "ignore"],
					},
				);
				child.stdout.pipe(createWriteStream(path.join(store, `${key}.log`)));
				child.once("exit", (code) => {
					if (code !== 0) {
						followed.delete(key);
					}
				});
				followed.set(key, child);
			}
		}
	};
	const timer = setInterval(() => {
		void look();
	}, 2000);
	void look();
	return () => {
		stopped = true;
		clearInterval(timer);
		for (const child of followed.values()) {
			child.kill("SIGTERM");
		}
	};
}

/** The checks that each evidence path of the journey answers before the journey starts. */
export function evidenceChecks(
	sql: string,
	metrics: ReadonlyMap<string, string>,
	logFiles: number,
): RollCheck[] {
	return [
		{
			claim: "TEAM_PROOF_SQL answers a read-only query",
			failure: sql.trim() === '[{"one":1}]' ? undefined : `it answered ${sql.trim().slice(0, 80)}`,
		},
		...[...metrics].map(([url, body]) => ({
			claim: `TEAM_PROOF_METRICS serves ${url}`,
			// The Prometheus text format writes `# HELP` only for a meter with a description, and `# TYPE` for every one.
			failure: /^# TYPE /mu.test(body) ? undefined : `no Prometheus text: ${body.slice(0, 120)}`,
		})),
		{
			claim: "TEAM_PROOF_LOGS holds a log for each Pod so far",
			failure: logFiles > 0 ? undefined : "no Pod log was collected",
		},
	];
}

/**
 * The #5411 proof's workspaces (scripts/team-proof/seed-workspaces.sql). Only lf-proof may use team AI (A7): the seed
 * turns the team mentor on for it alone and refuses a database where another workspace has it on.
 */
export const PROOF_WORKSPACE = { id: 987_100, slug: "lf-proof" } as const;
export const REFUSED_WORKSPACE = { id: 987_101, slug: "lf-refused" } as const;
/**
 * The course staff of the proof: an owner of both workspaces without instance administration. An instance admin's
 * workspace administration needs a passkey sign-in (`instanceAdminRequired`), which no synthetic account has; a
 * workspace owner's does not.
 */
export const PROOF_STAFF = "capacity-bench-001";
/** A and B of the proof's cast: current members of lf-proof whom the staff can add to a team project. */
export const PROOF_MEMBERS = ["capacity-bench-002", "capacity-bench-003"] as const;

/** Row 9 means something only if every server calls the Slack fake: a silent fake proves nothing otherwise. */
export function slackFakeChecks(pods: readonly unknown[]): RollCheck[] {
	return pods.map((pod) => {
		const record = asRecord(pod, "server Pod");
		const name = asString(asRecord(record.metadata, "server Pod metadata").name, "server Pod name");
		const [container] = asArray(
			asRecord(record.spec, "server Pod spec").containers,
			"server containers",
		);
		const base = asArray(asRecord(container, "server container").env ?? [], "server env")
			.map((variable) => asRecord(variable, "server env variable"))
			.find((variable) => variable.name === SLACK_API_BASE_ENV)?.value;
		return {
			claim: `${name} calls the Slack fake`,
			failure:
				base === SLACK_API_BASE
					? undefined
					: `its ${SLACK_API_BASE_ENV} is ${typeof base === "string" ? base : "unset"}`,
		};
	});
}

/** The Slack Web API methods that only read; any other call that the fake received is a write. */
const SLACK_READS = new Set([
	"auth.test",
	"conversations.history",
	"conversations.info",
	"conversations.members",
	"conversations.replies",
	"team.info",
	"users.info",
	"users.list",
]);

/** Row 9 of the team proof: the release, which points at the Slack fake, wrote nothing to Slack during the run. */
export function slackWriteChecks(calls: readonly ReceivedCall[]): RollCheck[] {
	const writes = calls.filter((call) => !SLACK_READS.has(call.method));
	return [
		{
			claim: "the Slack fake received no write during the run (row 9)",
			failure: writes.length === 0 ? undefined : writes.map((call) => call.method).join(", "),
		},
	];
}

/** The fake provider's account of the script: every turn used, and no request that the script did not answer. */
export function scriptChecks(state: unknown): RollCheck[] {
	const root = asRecord(state, "script state");
	const unused = asArray(root.unused, "unused turns");
	const { unscripted } = root;
	return [
		{
			claim: "the model answered only from the script",
			failure: unscripted === 0 ? undefined : `${String(unscripted)} request(s) matched no turn`,
		},
		{
			claim: "the run used every scripted turn",
			failure: unused.length === 0 ? undefined : `unused: ${unused.map(String).join(", ")}`,
		},
	];
}

/** The team proof's LIVE passes through a real model gateway (TEAM-PROOF.md § Harness, "Live passes"). */
export interface LivePass {
	journey: string;
	/** How many times the live journey runs, one after another, on the same release. */
	passes: number;
	/** The gateway's OpenAI-compatible base URL, ending in `/v1`. */
	baseUrl: string;
	/** A file that holds only the gateway's key; the drill reads it and never prints it. */
	keyFile: string;
	model: string;
}

/** The LIVE passes of the team-proof options: all four, or none for a REPLAY-only run; `--live-passes` is optional. */
export function livePass(values: {
	"live-journey"?: string | undefined;
	"live-base-url"?: string | undefined;
	"live-key-file"?: string | undefined;
	"live-model"?: string | undefined;
	"live-passes"?: string | undefined;
}): LivePass | undefined {
	const {
		"live-journey": journey,
		"live-base-url": baseUrl,
		"live-key-file": keyFile,
		"live-model": model,
		"live-passes": count = "1",
	} = values;
	if (
		[journey, baseUrl, keyFile, model, values["live-passes"]].every((value) => value === undefined)
	) {
		return undefined;
	}
	if (
		journey === undefined ||
		baseUrl === undefined ||
		keyFile === undefined ||
		model === undefined ||
		journey.trim() === "" ||
		keyFile === ""
	) {
		throw new Error(
			"a live pass needs --live-journey, --live-base-url, --live-key-file and --live-model together",
		);
	}
	liveUpstream(baseUrl);
	if (!/^[\w.:/@-]+$/u.test(model)) {
		throw new Error("--live-model must be the gateway's model id");
	}
	const passes = Number(count);
	if (!/^[1-9]\d*$/u.test(count) || passes > 20) {
		throw new Error("--live-passes must be 1..20");
	}
	return { journey, passes, baseUrl, keyFile: path.resolve(keyFile), model };
}

/** The gateway's key, from a file that only its owner can read. No error names it. */
export async function readLiveKey(file: string): Promise<string> {
	const { mode } = await stat(file);
	// The low six bits of the mode are the group's and the others' permissions.
	if (mode % 0o100 !== 0) {
		throw new Error("--live-key-file must be readable by its owner only (mode 0600)");
	}
	const text = await readFile(file, "utf8");
	const key = text.trim();
	if (key === "" || /\s/u.test(key)) {
		throw new Error("--live-key-file must hold one key on one line");
	}
	return key;
}

/**
 * One pass's journey environment: every pass gets the same, apart from the pass, the model route it reads and, for a
 * LIVE pass, its index from 1.
 */
export function journeyEnv(
	shared: Readonly<Record<string, string>>,
	model: string,
	liveIndex?: number,
): Record<string, string> {
	return {
		...shared,
		TEAM_PROOF_MODEL: model,
		...(liveIndex === undefined
			? { TEAM_PROOF_PASS: "REPLAY" }
			: { TEAM_PROOF_PASS: "LIVE", TEAM_PROOF_PASS_INDEX: String(liveIndex) }),
	};
}

/**
 * One LIVE pass's checks after its journey: model calls went through the forwarder, the forwarder refused none, the
 * gateway answered each with 2xx, and Slack received no write (row 9). The script's checks do not apply.
 */
export function liveChecks(records: unknown, slackAfter: readonly ReceivedCall[]): RollCheck[] {
	const entries = asArray(records, "live requests").map((entry) => asRecord(entry, "live request"));
	const refused = entries.filter((entry) => entry.refused !== null);
	// A refused call already fails the check above; a missing status means the answer never arrived.
	const unanswered = entries
		.filter((entry) => entry.refused === null)
		.filter((entry) => typeof entry.status !== "number" || entry.status < 200 || entry.status > 299)
		.map(
			(entry) =>
				`call ${String(entry.call)}: ${typeof entry.status === "number" ? String(entry.status) : "no answer"}`,
		);
	return [
		{
			claim: `${entries.length} model call(s) went through the forwarder`,
			failure: entries.length > 0 ? undefined : "no model call went through the forwarder",
		},
		{
			claim: "the forwarder refused no model call",
			failure:
				refused.length === 0
					? undefined
					: refused
							.map((entry) => `call ${String(entry.call)}: ${String(entry.refused)}`)
							.join(", "),
		},
		{
			claim: "the gateway answered every model call with 2xx",
			failure: unanswered.length === 0 ? undefined : unanswered.join(", "),
		},
		...slackWriteChecks(slackAfter),
	];
}

/** The distinct image digests that a pass's `team-proof-*-images.tsv` lists, sorted. */
export function imageIds(listing: string): string[] {
	const ids = listing
		.split("\n")
		.flatMap((line) => line.split("\t").slice(1).join(" ").split(" "))
		.filter((id) => id !== "");
	return [...new Set(ids)].toSorted();
}

/** Every pass runs the images of the first: a later pass on other images would prove another build. */
export function sameImageChecks(first: readonly string[], current: readonly string[]): RollCheck[] {
	const changed = [
		...first.filter((id) => !current.includes(id)).map((id) => `-${id}`),
		...current.filter((id) => !first.includes(id)).map((id) => `+${id}`),
	];
	return [
		{
			claim: "the release runs the first pass's images",
			failure: changed.length === 0 ? undefined : changed.join(", "),
		},
	];
}

/** Prints each check of a pass that may fail without stopping the next one, and returns whether all held. */
function printChecks(checks: readonly RollCheck[], drill: string): boolean {
	for (const { claim, failure } of checks) {
		process.stdout.write(`${drill}: ${claim}${failure === undefined ? "" : `: no, ${failure}`}\n`);
	}
	return checks.every(({ failure }) => failure === undefined);
}

/**
 * The #5411 team proof (learning-fund/TEAM-PROOF.md). It seeds the two proof workspaces, with the team mentor on for
 * lf-proof alone, binds the model to both, and runs the journey with the release's API and the fakes on local ports.
 * The journey itself is the command's: the runner class over `TeamReviewDriver`.
 *
 * The REPLAY pass binds the scripted fake and runs `journey`; afterwards the script must be used up. With `live`,
 * `live.passes` LIVE passes follow: each binds the gateway's model through the recording forwarder and runs
 * `live.journey`. Each pass runs on a fresh release of the images that `prepare` set, on an empty database: passes on
 * one release would share its rows, totals, metrics and hourly cleanup. Every pass keeps its own evidence, and the Slack
 * fake must receive no write (row 9). A failed pass does not stop the next; the run fails after the last.
 */
export async function teamProof(
	work: string,
	podCidr: string,
	extra: readonly string[],
	profiles: readonly string[],
	script: string,
	journey: string,
	live?: LivePass,
): Promise<void> {
	// A bad key file fails the run before anything is installed.
	const liveKey = live === undefined ? undefined : await readLiveKey(live.keyFile);
	const passes = [
		{ name: "REPLAY", prefix: "team-proof-replay", index: undefined },
		...Array.from({ length: live?.passes ?? 0 }, (_, offset) => ({
			name: `LIVE ${offset + 1}`,
			prefix: `team-proof-live-${offset + 1}`,
			index: offset + 1,
		})),
	];
	// Set by the first pass that lists its images, also when that pass fails later.
	const reference: { images?: string[] } = {};
	const failed: string[] = [];
	for (const pass of passes) {
		let held = false;
		try {
			const result = await teamProofPass(
				{ work, podCidr, extra, profiles, script, journey },
				pass,
				pass.index === undefined || live === undefined || liveKey === undefined
					? undefined
					: { ...live, key: liveKey },
				reference,
			);
			({ held } = result);
			process.stdout.write(
				`team proof: ${pass.name}, ${result.calls} model call(s), ${held ? "passed" : "failed"}\n`,
			);
		} catch (error) {
			process.stdout.write(
				`team proof: ${pass.name}, failed: ${error instanceof Error ? error.message : String(error)}\n`,
			);
		}
		if (!held) {
			failed.push(pass.name);
		}
	}
	if (failed.length > 0) {
		throw new Error(`team proof: ${failed.join(", ")} failed`);
	}
}

/**
 * One pass of the team proof on a fresh release: whether its checks held, its model calls, and the image digests it
 * ran. A check that fails before the journey throws.
 */
async function teamProofPass(
	setup: {
		work: string;
		podCidr: string;
		extra: readonly string[];
		profiles: readonly string[];
		script: string;
		journey: string;
	},
	pass: { name: string; prefix: string; index: number | undefined },
	passLive: (LivePass & { key: string }) | undefined,
	reference: { images?: string[] },
): Promise<{ held: boolean; calls: number; images: string[] }> {
	const { work, podCidr, extra, profiles, script, journey } = setup;
	const drill = `team proof ${pass.name}`;
	const evidenceFile = (suffix: string) => path.join(work, `${pass.prefix}-${suffix}`);
	const result: { held: boolean; calls: number; images: string[] } = {
		held: false,
		calls: 0,
		images: [],
	};
	await removeRelease({ keepData: false });
	await withTurnDrill(
		"team-proof",
		work,
		podCidr,
		extra,
		profiles,
		async ({ base, signIn, token }) => {
			// The seed makes the staff an owner and the cast members, so their accounts exist first.
			const staff = await syntheticSession(base, PROOF_STAFF, false);
			for (const member of PROOF_MEMBERS) {
				await syntheticSession(base, member, false);
			}
			await psql(
				await readFile(path.join(ROOT, "scripts", "team-proof", "seed-workspaces.sql"), "utf8"),
			);
			const api = syntheticApi(base, token);
			for (const workspace of [PROOF_WORKSPACE, REFUSED_WORKSPACE]) {
				await (passLive === undefined
					? bindReplayModel(api, workspace.slug, `http://${REPLAY_HOST}:8080/v1`, 900)
					: bindLiveModel(
							api,
							workspace.slug,
							`http://${LIVE_HOST}:8080/v1`,
							passLive.model,
							passLive.key,
						));
			}
			// The release's servers and the sign-in server, which carries their labels; not those a roll is removing.
			const running = asArray(
				asRecord(
					parseJson(
						await kubectl([
							"-n",
							NAMESPACE,
							"get",
							"pods",
							"-l",
							`app.kubernetes.io/instance=${RELEASE},app.kubernetes.io/component=server`,
							"-o",
							"json",
						]),
					),
					"server Pods",
				).items,
				"server Pods",
			).filter(
				(pod) =>
					asRecord(asRecord(pod, "server Pod").metadata, "server Pod metadata")
						.deletionTimestamp === undefined,
			);
			const pods = running.map((pod) =>
				asString(
					asRecord(asRecord(pod, "server Pod").metadata, "server Pod metadata").name,
					"server Pod name",
				),
			);
			report(
				[
					{
						claim: "a server serves the proof",
						failure: pods.length === 0 ? "no server Pod is running" : undefined,
					},
					...slackFakeChecks(running),
				],
				drill,
			);
			const images = await kubectl([
				"-n",
				NAMESPACE,
				"get",
				"pods",
				"-o",
				String.raw`jsonpath={range .items[*]}{.metadata.name}{"\t"}{.status.containerStatuses[*].imageID}{"\n"}{end}`,
			]);
			await writeFile(evidenceFile("images.tsv"), images, { mode: 0o600 });
			process.stdout.write(`${drill}: images\n${images}`);
			result.images = imageIds(images);
			reference.images ??= result.images;
			report(sameImageChecks(reference.images, result.images), drill);
			const stops: (() => void)[] = [];
			try {
				const store = evidenceFile("logs");
				await mkdir(store, { recursive: true, mode: 0o700 });
				stops.push(collectLogs(store));
				const signInApi = await lastingForward(stops, signIn, 8080);
				// A release server by name: a Deployment forward could pick the sign-in Pod, which carries the same labels.
				const [releasePod] = pods.filter((pod) => pod !== signIn).toSorted();
				if (releasePod === undefined) {
					throw new Error(`${drill}: no release server Pod`);
				}
				const release = await lastingForward(stops, releasePod, 8080);
				const model = await lastingForward(
					stops,
					passLive === undefined ? "deployment/replay" : "deployment/live",
					8080,
					ROLL_PROVIDER,
				);
				const slack = await lastingForward(stops, "deployment/slack", 8080, ROLL_PROVIDER);
				// The management port listens on the Pod IP, where the kubelet's probes reach it and metrics answer only
				// on that address (SecurityConfig.managementListener). The API server's Pod proxy reaches it there from
				// its own node, as the probes do, so the proof runs on a one-node cluster; a port forward arrives on the
				// loopback.
				const proxy = await freeLocalPort();
				// The proxy serves only reads of the servers' metrics, not the rest of the API to every local process.
				stops.push(
					lasting([
						"proxy",
						"--address",
						"127.0.0.1",
						`--port=${proxy}`,
						`--accept-paths=^/api/v1/namespaces/${NAMESPACE}/pods/[^/]+:9090/proxy/actuator/prometheus$`,
						"--reject-methods=^(POST|PUT|PATCH|DELETE)$",
					]),
				);
				await listening(proxy);
				const metricsUrls = pods.map(
					(pod) =>
						`http://127.0.0.1:${proxy}/api/v1/namespaces/${NAMESPACE}/pods/${pod}:9090/proxy/actuator/prometheus`,
				);
				const sqlTool = path.join(ROOT, "scripts", "team-proof-sql.ts");
				const logsTool = path.join(ROOT, "scripts", "team-proof-logs.ts");
				const evidence = {
					TEAM_PROOF_SQL: sqlTool,
					TEAM_PROOF_LOGS: logsTool,
					TEAM_PROOF_LOG_STORE: store,
					TEAM_PROOF_METRICS: metricsUrls.join(","),
				};
				const metrics = new Map<string, string>();
				for (const url of metricsUrls) {
					const scraped = await fetch(url);
					metrics.set(url, `${scraped.ok ? "" : `HTTP ${scraped.status} `}${await scraped.text()}`);
				}
				const probe = evidenceFile("logs-probe");
				await run(logsTool, [probe], { env: evidence });
				const probed = await readdir(probe);
				report(
					evidenceChecks(
						await output(sqlTool, [], { input: "SELECT 1 AS one" }),
						metrics,
						probed.length,
					),
					drill,
				);
				const slackCalls = async (after: number) => {
					const listed = await fetch(`${slack}/received?after=${after}&timeoutMs=0`);
					return receivedCalls(await listed.text());
				};
				// Row 9 needs a path that could write: Slack installed for lf-proof, and Silent Mode, which a release
				// starts with and which refuses every outbound post, released as an operator does.
				const engaged = await releaseSilentMode(base, token);
				report(
					[
						{
							claim: "Silent Mode is released",
							failure: engaged ? "it is still engaged" : undefined,
						},
					],
					drill,
				);
				await installSlack(base, token, PROOF_WORKSPACE);
				// Row 9 counts from here: the install above calls Slack, the journey may not write.
				const before = await slackCalls(0);
				const shared = {
					...evidence,
					TEAM_PROOF_API: `${release}/api`,
					TEAM_PROOF_SIGN_IN_API: `${signInApi}/api`,
					TEAM_PROOF_ADMIN_TOKEN: token,
					TEAM_PROOF_STAFF_TOKEN: staff,
					TEAM_PROOF_WORKSPACE: PROOF_WORKSPACE.slug,
					TEAM_PROOF_REFUSED_WORKSPACE: REFUSED_WORKSPACE.slug,
					TEAM_PROOF_SLACK: slack,
					TEAM_PROOF_IMAGES: evidenceFile("images.tsv"),
				};
				let journeyFailure: string | undefined;
				try {
					await run("sh", ["-c", passLive?.journey ?? journey], {
						env: journeyEnv(shared, model, pass.index),
					});
				} catch (error) {
					journeyFailure = error instanceof Error ? error.message : String(error);
				}
				// The evidence leaves the cluster before the teardown deletes the fakes, above all when the journey failed.
				const listed = await fetch(`${model}/requests?after=0`);
				const requests = await listed.text();
				const slackAfter = await slackCalls(before.length);
				await writeFile(evidenceFile("requests.json"), requests, { mode: 0o600 });
				await writeFile(evidenceFile("slack.json"), JSON.stringify(slackAfter), {
					mode: 0o600,
				});
				const journeyCheck = { claim: "the journey passed", failure: journeyFailure };
				if (passLive === undefined) {
					const scriptState = await fetch(`${model}/script`);
					const state = await scriptState.text();
					await writeFile(evidenceFile("script.json"), state, { mode: 0o600 });
					const scripted = asRecord(parseJson(state), "script state");
					result.calls = Number(scripted.requests);
					result.held = printChecks(
						[journeyCheck, ...scriptChecks(scripted), ...slackWriteChecks(slackAfter)],
						drill,
					);
				} else {
					const records = parseJson(requests);
					result.calls = asArray(records, "live requests").length;
					result.held = printChecks([journeyCheck, ...liveChecks(records, slackAfter)], drill);
				}
			} finally {
				for (const stop of stops) {
					stop();
				}
			}
		},
		{
			script,
			// The release's own servers call the Slack fake, as the sign-in server does, so row 9 sees any write.
			serverEnv: {
				[SLACK_API_BASE_ENV]: SLACK_API_BASE,
			},
			...(passLive === undefined ? {} : { liveUpstream: passLive.baseUrl }),
		},
	);
	return result;
}

/** The drill turn's run fence and physical conversation sandbox, from the database. */
async function drillTurnState(turnId: string): Promise<TurnState> {
	return turnState(
		await psql(
			`SELECT json_build_object('status', t.status, 'attempt', t.attempt, 'runId', t.run_id, 'epoch', r.lease_epoch, 'sandboxId', s.id, 'claim', s.claim_name) FROM conversation_turn t JOIN agent_run r ON r.id = t.run_id AND r.workspace_id = t.workspace_id LEFT JOIN agent_sandbox s ON s.workspace_id = t.workspace_id AND s.subject_key = 'conversation:' || t.conversation_id AND s.kind = 'CONVERSATION' AND s.state = 'READY' WHERE t.id = '${turnId}'`,
		),
	);
}

/** Whether the conversation sandbox runs a command of the fake. */
async function bashRunning(claim: string): Promise<boolean> {
	const observed = await kubectl([
		"-n",
		SANDBOXES,
		"exec",
		`pod/${claim}`,
		"--",
		"node",
		"-e",
		String.raw`const fs=require('node:fs');const running=fs.readdirSync('/proc').filter((p)=>/^\d+$/.test(p)).some((p)=>{try{const [name,seconds]=fs.readFileSync('/proc/'+p+'/cmdline','utf8').split('\0');return /(?:^|\/)sleep$/.test(name)&&['30','12'].includes(seconds);}catch{return false;}});process.stdout.write(running?'running':'waiting');`,
	]);
	return observed.trim() === "running";
}

/** Whether the fake's command has ended in the conversation sandbox, by itself or with its Pod. */
async function bashEnded(claim: string): Promise<boolean> {
	const pod = await kubectl([
		"-n",
		SANDBOXES,
		"get",
		`pod/${claim}`,
		"--ignore-not-found",
		"-o",
		"name",
	]);
	if (pod.trim() === "") {
		return true;
	}
	try {
		return !(await bashRunning(claim));
	} catch {
		// A Pod that ends between the two calls refuses the exec. The next read finds it gone.
		return false;
	}
}

/**
 * After `release`, the fake answers each model call instead of asking for another command, except for a `ROLL_HOLD`
 * question. After `hold`, it asks for commands again, as from its start.
 */
async function switchRollProvider(to: "release" | "hold"): Promise<void> {
	await kubectl([
		"-n",
		ROLL_PROVIDER,
		"exec",
		"deployment/replay",
		"--",
		"node",
		"-e",
		`fetch('http://127.0.0.1:8080/${to}',{method:'POST'}).then((r)=>process.exit(r.status===204?0:1))`,
	]);
}

/**
 * A conversation sandbox's TURN run keeps its bash command and run fence while the server rolls.
 * The fake model repeats a 30 s command until the drill releases it, then answers with each output.
 */
async function turnRoll({ base, token, slackSigningSecret }: TurnDrill): Promise<void> {
	const submitted = await submitTurn(`${base}/workspaces/${ROLL_WORKSPACE}/conversation`, token, {
		requestId: randomUUID(),
		text: "Run the turn-roll command.",
	});
	if ("status" in submitted || !UUID.test(submitted.id)) {
		throw new Error(`turn roll: the question was refused: ${JSON.stringify(submitted)}`);
	}
	process.stdout.write(`turn roll: asked turn ${submitted.id}\n`);
	const state = async () => drillTurnState(submitted.id);
	const running = await until(
		"the turn did not start in its conversation sandbox",
		5,
		state,
		(observed) =>
			observed.status !== "QUEUED" &&
			(observed.status !== "RUNNING" || observed.sandboxId !== null),
	);
	const { sandboxId, claim } = running;
	if (running.status !== "RUNNING" || sandboxId === null || claim === null || running.epoch < 1) {
		throw new Error(
			`turn roll: the turn ended ${running.status} before it held its conversation sandbox`,
		);
	}
	const recorded = {
		attempt: running.attempt,
		runId: running.runId,
		epoch: running.epoch,
		sandboxId,
		claim,
	};
	await until(
		"the conversation sandbox did not start its bash command",
		5,
		async () => bashRunning(claim),
		(observed) => observed,
	);
	const claimUid = await sandboxClaimIdentity(claim, sandboxId);
	report([
		{
			claim: `the physical conversation sandbox claim ${claim} exists`,
			failure: claimUid === null ? "it does not" : undefined,
		},
	]);
	process.stdout.write(
		`turn roll: run ${recorded.runId} epoch ${recorded.epoch} runs in sandbox ${sandboxId} claim ${claim}\n`,
	);

	// This roll carries the Slack fake's address to the release's own server, as the sign-in Pod has it from its start.
	await rollRestart(`${RELEASE}-server`, { [SLACK_API_BASE_ENV]: SLACK_API_BASE });
	report([
		...heldChecks("after the server roll", recorded, await state()),
		{
			claim: `after the server roll, the physical claim and Pod ${claim} are unchanged`,
			failure:
				(await sandboxClaimIdentity(claim, sandboxId)) === claimUid
					? undefined
					: "the claim is gone or was replaced",
		},
	]);

	// The fake answers at the next model call, after the command that runs now.
	await switchRollProvider("release");
	await until(
		"the turn did not end",
		5,
		state,
		(observed) => !["QUEUED", "RUNNING"].includes(observed.status),
	);
	const outcome = turnOutcome(
		await psql(
			`SELECT json_build_object('status', t.status, 'attempt', t.attempt, 'answer', coalesce((SELECT string_agg(e.text, E'\\n' ORDER BY e.seq) FROM conversation_entry e WHERE e.turn_id = t.id AND e.kind = 'ANSWER'), ''), 'bash', coalesce((SELECT json_agg(json_build_object('isError', coalesce((e.payload->'message'->>'isError')::boolean, false), 'text', coalesce((SELECT string_agg(c->>'text', '') FROM jsonb_array_elements(CASE WHEN jsonb_typeof(e.payload->'message'->'content') = 'array' THEN e.payload->'message'->'content' ELSE '[]'::jsonb END) c), '')) ORDER BY e.seq) FROM conversation_entry e WHERE e.turn_id = t.id AND e.kind = 'TOOL_RESULT' AND e.payload->'message'->>'toolName' = 'bash'), '[]'::json)) FROM conversation_turn t WHERE t.id = '${submitted.id}'`,
		),
	);
	report(outcomeChecks(outcome));
	// A conversation can switch surfaces. Even a turn that only ran bash can leave files outside its folder.
	await until(
		"the app turn's sandbox was not retired before the Slack turn",
		5,
		state,
		(ended) => ended.sandboxId !== sandboxId && ended.claim !== claim,
	);
	await until(
		"the app turn's physical sandbox claim was not deleted",
		5,
		async () =>
			kubectl(["-n", SANDBOXES, "get", "sandboxclaim", claim, "--ignore-not-found", "-o", "name"]),
		(name) => name.trim() === "",
	);
	await slackTurn(base, token, slackSigningSecret);
}

/** How many completion requests the fake kept, and how many of them contained a text. */
export interface Seen {
	requests: number;
	containing: number;
}

export function seenResult(text: string): Seen {
	const { requests, containing } = asRecord(parseJson(text), "seen counts");
	if (
		typeof requests !== "number" ||
		!Number.isInteger(requests) ||
		typeof containing !== "number" ||
		!Number.isInteger(containing) ||
		containing < 0 ||
		containing > requests
	) {
		throw new TypeError(`the fake's seen counts are not two counts: ${text}`);
	}
	return { requests, containing };
}

/** A removed turn's state: its status, and its stored entries and answers. */
export interface RemovedTurn {
	status: string;
	entries: number;
	answers: number;
}

export function removedTurn(text: string): RemovedTurn {
	const { status, entries, answers } = asRecord(parseJson(text), "removed turn");
	if (typeof status !== "string" || typeof entries !== "number" || typeof answers !== "number") {
		throw new TypeError(`the removed turn has no status or entry counts: ${text}`);
	}
	return { status, entries, answers };
}

/** The checks that a removal fenced the reply it overtook: stopped at once, and nothing stored after it. */
export function fencedChecks(atRemoval: RemovedTurn, later: RemovedTurn): RollCheck[] {
	return [
		{
			claim: "deleting the running turn's question stopped the turn in the same request",
			failure: atRemoval.status === "STOPPED" ? undefined : `the turn was ${atRemoval.status}`,
		},
		{
			claim: "the stopped turn stays STOPPED after the fake model would have answered",
			failure: later.status === "STOPPED" ? undefined : `it is ${later.status}`,
		},
		{
			claim: "the stopped turn stored no answer",
			failure: later.answers === 0 ? undefined : `it stored ${later.answers}`,
		},
		{
			claim: "the stopped turn stored nothing after the removal",
			failure:
				later.entries === atRemoval.entries
					? undefined
					: `it stored ${later.entries - atRemoval.entries} more entries`,
		},
	];
}

/** One held turn after a change by a person: how it ended, and the model requests with its text. */
export interface HeldTurn {
	turn: RemovedTurn;
	atChange: Seen;
	later: Seen;
}

/**
 * A member leaves the workspace while two people wait for an answer. The leaver's turn must end without one, and the
 * other person's turn must go on in its sandbox: a turn that starts again has another attempt or another claim.
 */
export function leaveChecks(
	left: HeldTurn,
	stayed: { before: TurnState; after: TurnState; requests: number },
): RollCheck[] {
	const { before, after, requests } = stayed;
	return [
		...endedChecks("who left the workspace", "the leave", left),
		{
			claim: "the turn of a person who stayed goes on in its sandbox",
			failure:
				after.status === "RUNNING" &&
				after.attempt === before.attempt &&
				after.claim === before.claim &&
				requests > 0
					? undefined
					: `it is ${after.status} on attempt ${after.attempt} in ${after.claim ?? "no sandbox"} after ${requests} more requests; it was on attempt ${before.attempt} in ${before.claim ?? "no sandbox"}`,
		},
	];
}

/** What had the texts of a person before they deleted their account, and what has them after it. */
export interface Copies {
	/** The tables with a row that holds a text. */
	tables: string[];
	/** The conversation sandbox with a file that holds a text, or null when that Pod is gone. */
	sandbox: string | null;
	seen: Seen;
}

/**
 * A search that finds nothing before the deletion proves nothing, so each place must hold a text first. `later` is read
 * after another person got an answer, so the model had requests after the deletion.
 */
export function deletionChecks(before: Copies, later: Copies): RollCheck[] {
	let tables: string | undefined;
	if (before.tables.length === 0) {
		tables = "no table held it before the deletion";
	} else if (later.tables.length > 0) {
		tables = `these tables hold it: ${later.tables.join(", ")}`;
	}
	let sandbox: string | undefined;
	if (before.sandbox === null) {
		sandbox = "no file held a text before the deletion";
	} else if (later.sandbox !== null) {
		sandbox = `the sandbox ${later.sandbox} is still there`;
	}
	return [
		{
			claim:
				"no table holds what a person who deleted their account wrote, or the model's answer to it",
			failure: tables,
		},
		{ claim: "the sandbox with a file that holds their text is gone", failure: sandbox },
		{
			claim: "no model request after the deletion holds their texts",
			failure:
				before.seen.containing > 0 &&
				later.seen.containing === before.seen.containing &&
				later.seen.requests > before.seen.requests
					? undefined
					: `${before.seen.containing} of ${before.seen.requests} requests held them before the deletion, ${later.seen.containing} of ${later.seen.requests} after it`,
		},
	];
}

/** The turn ended without an answer, and the model got its question before the change and never after it. */
function endedChecks(
	person: string,
	change: string,
	{ turn, atChange, later }: HeldTurn,
): RollCheck[] {
	return [
		{
			claim: `the running turn of a person ${person} ended without an answer`,
			failure:
				turn.answers === 0 && ["FAILED", "STOPPED"].includes(turn.status)
					? undefined
					: `it is ${turn.status} with ${turn.answers} answers`,
		},
		{
			claim: `no model request after ${change} holds the question`,
			failure:
				atChange.containing > 0 && later.containing === atChange.containing
					? undefined
					: `${atChange.containing} requests held it before ${change}, ${later.containing} after it`,
		},
	];
}

/**
 * The checks that "No AI" stopped the answer that was being written. `kept` is a turn that ran at the same time, of
 * a person who changed nothing. The choice interrupts it too, because it ends the workspace's conversation sandboxes.
 * It must still be answered, or the silence of the other proves nothing.
 */
export function choiceChecks(chosen: HeldTurn, kept: HeldTurn): RollCheck[] {
	return [
		...endedChecks('who chose "No AI"', "the choice", chosen),
		{
			claim: "the turn of a person who changed nothing is answered",
			failure:
				kept.turn.status === "DONE" &&
				kept.turn.answers > 0 &&
				kept.later.containing > kept.atChange.containing
					? undefined
					: `it is ${kept.turn.status} after ${kept.later.containing - kept.atChange.containing} more requests`,
		},
	];
}

/** The fake's counts of the removed question's text around each step. */
export interface AnchorCounts {
	beforeReply: Seen;
	afterQuestionReply: Seen;
	afterAnswerReply: Seen;
	beforeNext: Seen;
	afterNext: Seen;
}

/**
 * The checks that the text reached the model through each thread while its source existed, and no request after
 * the source's removal: each positive control must see the text, or the text's later absence proves nothing.
 */
export function anchorChecks(counts: AnchorCounts): RollCheck[] {
	const { beforeReply, afterQuestionReply, afterAnswerReply, beforeNext, afterNext } = counts;
	return [
		{
			claim: "while the question exists, a reply in its thread sends its text to the model",
			failure:
				afterQuestionReply.containing > beforeReply.containing
					? undefined
					: "no request of the reply held it",
		},
		{
			claim:
				"while the question exists, a reply in the thread on its quoting answer sends the quote to the model",
			failure:
				afterAnswerReply.containing > afterQuestionReply.containing
					? undefined
					: "no request of the reply held it",
		},
		{
			claim: "the turns after the removal called the model",
			failure: afterNext.requests > beforeNext.requests ? undefined : "they made no model request",
		},
		{
			claim: "no model request after the removal holds the removed question's text",
			failure:
				afterNext.containing === beforeNext.containing
					? undefined
					: `${afterNext.containing - beforeNext.containing} requests held it`,
		},
	];
}

/** Asks a question, in the thread on `parentEntryId` when one is given, and refuses a refusal. */
async function ask(
	conversation: string,
	token: string,
	text: string,
	parentEntryId?: string,
): Promise<{ id: string; questionId: string }> {
	const submitted = await submitTurn(conversation, token, {
		requestId: randomUUID(),
		text,
		...(parentEntryId === undefined ? {} : { parentEntryId }),
	});
	if ("status" in submitted || !UUID.test(submitted.id) || !UUID.test(submitted.questionId)) {
		throw new Error(`turn removal: the question was refused: ${JSON.stringify(submitted)}`);
	}
	process.stdout.write(`turn removal: asked turn ${submitted.id}\n`);
	return submitted;
}

/** Deletes the developer's own message, as the app's delete does. */
async function deleteEntry(conversation: string, token: string, entryId: string): Promise<void> {
	const response = await fetch(`${conversation}/entries/${entryId}`, {
		method: "DELETE",
		headers: { authorization: `Bearer ${token}` },
	});
	await response.arrayBuffer();
	if (!response.ok) {
		throw new Error(`turn removal: deleting message ${entryId} answered ${response.status}`);
	}
}

async function removedTurnState(turnId: string): Promise<RemovedTurn> {
	return removedTurn(
		await psql(
			`SELECT json_build_object('status', t.status, 'entries', (SELECT count(*) FROM conversation_entry e WHERE e.turn_id = t.id), 'answers', (SELECT count(*) FROM conversation_entry e WHERE e.turn_id = t.id AND e.kind = 'ANSWER')) FROM conversation_turn t WHERE t.id = '${turnId}'`,
		),
	);
}

/** Waits for a turn to end. */
async function endedTurn(turnId: string): Promise<RemovedTurn> {
	return until(
		`turn ${turnId} did not end`,
		10,
		async () => removedTurnState(turnId),
		(observed) => !["QUEUED", "RUNNING"].includes(observed.status),
		"turn removal",
	);
}

/** Waits for a turn to end, and checks that it ended DONE. */
async function answered(turnId: string): Promise<void> {
	const { status } = await endedTurn(turnId);
	report(
		[
			{
				claim: `turn ${turnId} ended DONE`,
				failure: status === "DONE" ? undefined : `it ended ${status}`,
			},
		],
		"turn removal",
	);
}

/** Waits until the turn's bash command runs in its conversation sandbox, and gives the sandbox's claim. */
async function holdsItsCommand(turnId: string): Promise<string> {
	const running = await until(
		"the turn did not start in its conversation sandbox",
		5,
		async () => drillTurnState(turnId),
		(observed) =>
			observed.status !== "QUEUED" &&
			(observed.status !== "RUNNING" || observed.sandboxId !== null),
		"turn removal",
	);
	const { claim } = running;
	if (running.status !== "RUNNING" || claim === null) {
		throw new Error(`turn removal: the turn ended ${running.status} before it held its sandbox`);
	}
	await until(
		"the conversation sandbox did not start its bash command",
		5,
		async () => bashRunning(claim),
		(observed) => observed,
		"turn removal",
	);
	return claim;
}

/** The id of the turn's answer, which must quote `marker`. */
async function quotingAnswer(turnId: string, marker: string): Promise<string> {
	const row = await psql(
		`SELECT e.id FROM conversation_entry e WHERE e.turn_id = '${turnId}' AND e.kind = 'ANSWER' AND e.text LIKE '%${marker}%' ORDER BY e.seq DESC LIMIT 1`,
	);
	const id = row.trim();
	if (!UUID.test(id)) {
		throw new Error(`turn removal: turn ${turnId} has no answer that quotes ${marker}`);
	}
	return id;
}

/** The tables with a row that holds one of the texts, in any column. A text in `bytea` is found by its bytes. */
async function tablesWith(texts: readonly string[]): Promise<string[]> {
	const pattern = texts.flatMap((text) => [text, Buffer.from(text).toString("hex")]).join("|");
	const found = await psql(
		`SELECT coalesce(json_agg(name ORDER BY name), '[]') FROM (SELECT format('%I.%I', schemaname, tablename) AS name FROM pg_tables WHERE schemaname NOT IN ('pg_catalog', 'information_schema')) AS t WHERE (xpath('/row/n/text()', query_to_xml(format('SELECT count(*) AS n FROM %s AS r WHERE to_jsonb(r)::text ~* %L', name, '${pattern}'), false, true, '')))[1]::text::bigint > 0`,
	);
	return asArray(parseJson(found), "tables").map((name) => asString(name, "table"));
}

/** Whether a file on the sandbox's volumes holds the text. */
async function sandboxHolds(claim: string, text: string): Promise<boolean> {
	const found = await kubectl([
		"-n",
		SANDBOXES,
		"exec",
		`pod/${claim}`,
		"--",
		"node",
		"-e",
		String.raw`const fs=require('node:fs');const found=['/workspace','/tmp'].some((d)=>fs.readdirSync(d,{recursive:true,withFileTypes:true}).some((f)=>{try{return f.isFile()&&fs.readFileSync(f.parentPath+'/'+f.name).includes(process.argv[1]);}catch{return false;}}));process.stdout.write(found?'found':'none');`,
		text,
	]);
	return found.trim() === "found";
}

/** The name of the sandbox's Pod, or null when it is gone. */
async function sandboxPod(claim: string): Promise<string | null> {
	const pod = await kubectl([
		"-n",
		SANDBOXES,
		"get",
		`pod/${claim}`,
		"--ignore-not-found",
		"-o",
		"name",
	]);
	return pod.trim() === "" ? null : claim;
}

async function accountOf(person: string): Promise<string> {
	const id = await psql(`SELECT id FROM account WHERE display_name = '${person}'`);
	return id.trim();
}

/** The person deletes their account. An answer of 409 asks for another try. */
async function deleteAccount(base: string, person: string, account: string): Promise<void> {
	const status = await until(
		"the account was not deleted",
		1,
		async () => {
			const response = await fetch(`${base}/user`, {
				method: "DELETE",
				headers: { authorization: `Bearer ${person}`, "x-confirm-delete": account },
			});
			await response.arrayBuffer();
			return response.status;
		},
		(observed) => observed !== 409,
		"turn removal",
	);
	if (status >= 300) {
		throw new Error(`turn removal: the deletion of the account answered ${status}`);
	}
}

async function redacted(entryId: string): Promise<boolean> {
	const value = await psql(
		`SELECT (redacted_at IS NOT NULL)::text FROM conversation_entry WHERE id = '${entryId}'`,
	);
	return value.trim() === "true";
}

/** The fake's counts of `marker`, a drill-made text of letters, digits and hyphens. */
async function seenByFake(marker: string): Promise<Seen> {
	return seenResult(
		await kubectl([
			"-n",
			ROLL_PROVIDER,
			"exec",
			"deployment/replay",
			"--",
			"node",
			"-e",
			`fetch('http://127.0.0.1:8080/seen?text=${encodeURIComponent(marker)}').then((r)=>r.text()).then((t)=>process.stdout.write(t))`,
		]),
	);
}

/**
 * A developer's removal fences the reply that is running on it and keeps the removed text out of later model
 * requests (#5271, #5279). Two server replicas serve the turns, and the sign-in server takes the drill's
 * requests, so each removal reaches the turn through another server process. A person's choice of "No AI" and
 * their leave each stop the answer that they wait for. A deleted account leaves its texts in no table, sandbox or later
 * model request.
 */
async function turnRemoval({ base, token }: TurnDrill): Promise<void> {
	const conversation = `${base}/workspaces/${ROLL_WORKSPACE}/conversation`;
	const readyReplicas = await kubectl([
		"-n",
		NAMESPACE,
		"get",
		"deployment",
		`${RELEASE}-server`,
		"-o",
		"jsonpath={.status.readyReplicas}",
	]);
	// A Deployment with no ready replica omits the field, so the read is empty.
	const ready = readyReplicas.trim() === "" ? 0 : Number(readyReplicas.trim());
	report(
		[
			{
				claim:
					"two server replicas serve the turns, and the sign-in server takes the drill's requests",
				failure: ready >= 2 ? undefined : `${ready} server replicas are ready`,
			},
		],
		"turn removal",
	);

	// Until the release, the fake gives each turn one short command after the other. Three people wait for an answer.
	// One of them leaves the workspace, and then another one chooses "No AI".
	// A fourth person deletes their account later.
	const [chooser, keeper, leaver, deleter] = await Promise.all([
		syntheticSession(base, "capacity-bench-001", false),
		syntheticSession(base, "capacity-bench-002", false),
		syntheticSession(base, "capacity-bench-003", false),
		syntheticSession(base, "capacity-bench-004", false),
	]);
	// The seed again: it makes members of the accounts that signed in since.
	await psql(
		await readFile(path.join(ROOT, "scripts", "capacity-bench", "seed-identities.sql"), "utf8"),
	);
	const hold = async (person: string) => {
		const marker = `held-drill-${randomUUID().slice(0, 8)}`;
		const { id } = await ask(
			conversation,
			person,
			`${ROLL_BRIEF}Run the turn-roll command. ${marker}`,
		);
		await holdsItsCommand(id);
		return { id, marker };
	};
	const [chosen, kept, left] = await Promise.all([hold(chooser), hold(keeper), hold(leaver)]);
	// First the leave: the choice below ends the sandboxes of the workspace, so after it no turn can go on in one.
	const beforeLeave = await drillTurnState(kept.id);
	await syntheticApi(base, leaver)("DELETE", `/workspaces/${ROLL_WORKSPACE}/members/me`);
	const [leftAtChange, keptAtLeave] = await Promise.all([
		seenByFake(left.marker),
		seenByFake(kept.marker),
	]);
	const leftEnded = await endedTurn(left.id);
	const keptAfterLeave = await until(
		"the other person's turn made no model request after the leave",
		2,
		async () => seenByFake(kept.marker),
		(observed) => observed.containing > keptAtLeave.containing,
		"turn removal",
	);
	report(
		leaveChecks(
			{ turn: leftEnded, atChange: leftAtChange, later: await seenByFake(left.marker) },
			{
				before: beforeLeave,
				after: await drillTurnState(kept.id),
				requests: keptAfterLeave.containing - keptAtLeave.containing,
			},
		),
		"turn removal",
	);

	await syntheticApi(base, chooser)("PUT", "/user/ai-choice", { choice: "NO_AI" });
	const [chosenAtChange, keptAtChange] = await Promise.all([
		seenByFake(chosen.marker),
		seenByFake(kept.marker),
	]);

	// A removal overtakes a running reply. Its turn starts after the choice, which ends the sandboxes of the
	// workspace: only the removal stops this one.
	const held = await ask(conversation, token, `${ROLL_BRIEF}Run the turn-roll command.`);
	const claim = await holdsItsCommand(held.id);
	await deleteEntry(conversation, token, held.questionId);
	const atRemoval = await removedTurnState(held.id);
	await switchRollProvider("release");
	// A reply that outlived the removal would answer at its next model call, once the command has ended. The
	// turns below then each run from question to answer before the last check of this drill reads the stopped turn.
	await until(
		"the stopped turn's bash command did not end",
		5,
		async () => bashEnded(claim),
		(observed) => observed,
		"turn removal",
	);

	// These two parts need nothing of each other, so they run at the same time.
	const quoted = async () => {
		// A removed question's text, quoted by an answer that anchors its own thread (#5279). A reply in each thread
		// reads the text while its source exists; after the source's removal no model request may hold it.
		const marker = `removal-drill-${randomUUID().slice(0, 8)}`;
		const anchor = await ask(conversation, token, `${ROLL_ECHO}Pin the image by ${marker}.`);
		await answered(anchor.id);
		const quoting = await quotingAnswer(anchor.id, marker);
		const beforeReply = await seenByFake(marker);
		const onQuestion = await ask(
			conversation,
			token,
			"What should I check next?",
			anchor.questionId,
		);
		await answered(onQuestion.id);
		const afterQuestionReply = await seenByFake(marker);
		const onAnswer = await ask(conversation, token, "Which tag was it?", quoting);
		await answered(onAnswer.id);
		const afterAnswerReply = await seenByFake(marker);
		await deleteEntry(conversation, token, anchor.questionId);
		const beforeNext = await seenByFake(marker);
		// Erasing the quoting answer with its source also leaves its thread without a parent to reply to.
		if (await redacted(quoting)) {
			process.stdout.write(
				"turn removal: the quoting answer was erased with its question, so its thread takes no reply\n",
			);
		} else {
			process.stdout.write(
				"turn removal: the quoting answer stays; a reply in its thread must not carry the quote\n",
			);
			const inThread = await ask(conversation, token, "What should I check next?", quoting);
			await answered(inThread.id);
		}
		const next = await ask(conversation, token, "What threads are open?");
		await answered(next.id);
		const afterNext = await seenByFake(marker);
		report(
			anchorChecks({ beforeReply, afterQuestionReply, afterAnswerReply, beforeNext, afterNext }),
			"turn removal",
		);
	};
	// A person who will delete their account waits for an answer again. The fake answered their first question with its
	// text, so an answer holds the marker too. A sandbox that received context ends with its turn, so only a running
	// turn has one.
	const waits = async () => {
		const marker = `account-drill-${randomUUID().slice(0, 8)}`;
		const first = await ask(conversation, deleter, `${ROLL_ECHO}Pin the image by ${marker}.`);
		await answered(first.id);
		await quotingAnswer(first.id, marker);
		const running = await ask(conversation, deleter, `${ROLL_HOLD}Is ${marker} the right tag?`);
		return { marker, claim: await holdsItsCommand(running.id) };
	};
	const [deleted] = await Promise.all([waits(), quoted()]);

	const [chosenEnded, keptEnded] = await Promise.all([endedTurn(chosen.id), endedTurn(kept.id)]);
	report(
		choiceChecks(
			{
				turn: chosenEnded,
				atChange: chosenAtChange,
				later: await seenByFake(chosen.marker),
			},
			{ turn: keptEnded, atChange: keptAtChange, later: await seenByFake(kept.marker) },
		),
		"turn removal",
	);

	// Only now, because the deletion ends the sandboxes of the workspace, and a turn has two attempts.
	const before = {
		tables: await tablesWith([deleted.marker]),
		sandbox: (await sandboxHolds(deleted.claim, deleted.marker)) ? deleted.claim : null,
	};
	await deleteAccount(base, deleter, await accountOf("capacity-bench-004"));
	const seen = await seenByFake(deleted.marker);
	await until(
		"the deletion did not complete",
		3,
		async () => psql("SELECT count(*) FROM person_data_request WHERE completed_at IS NOT NULL"),
		(observed) => observed.trim() === "1",
		"turn removal",
	);
	// The deletion also erases the answers of other people that read the workspace's data, but never their questions
	// (docs/admin/dsms/personal-data-map.mdx § Shared source content and Hephaestus tool results).
	const question = await psql(
		`SELECT count(*) FROM conversation_entry WHERE turn_id = '${kept.id}' AND kind = 'USER' AND text LIKE '%${kept.marker}%'`,
	);
	report(
		[
			{
				claim: "the question of another person is still there",
				failure: question.trim() === "1" ? undefined : `${question.trim()} questions have its text`,
			},
		],
		"turn removal",
	);

	// The model answers once more, so it gets requests after the deletion.
	const afterwards = await ask(conversation, token, "What should I check next?");
	await answered(afterwards.id);
	report(fencedChecks(atRemoval, await removedTurnState(held.id)), "turn removal");
	report(
		deletionChecks(
			{ ...before, seen },
			{
				tables: await tablesWith([deleted.marker]),
				sandbox: await sandboxPod(deleted.claim),
				seen: await seenByFake(deleted.marker),
			},
		),
		"turn removal",
	);
}

const TURN_DRILLS = { "turn-roll": turnRoll, "turn-removal": turnRemoval };
type TurnDrillName = keyof typeof TURN_DRILLS;

const isTurnDrill = (name: string): name is TurnDrillName => Object.hasOwn(TURN_DRILLS, name);

/** Runs the named drills one after the other on one install, with one fake provider and one sign-in server. */
async function turnDrills(
	names: readonly TurnDrillName[],
	work: string,
	podCidr: string,
	extra: readonly string[],
	profiles: readonly string[],
): Promise<void> {
	await withTurnDrill("turn-drills", work, podCidr, extra, profiles, async (drill) => {
		for (const name of names) {
			// The drill before this one released the fake.
			await switchRollProvider("hold");
			await TURN_DRILLS[name](drill);
		}
	});
}

/** The release and host of the release smoke. The release name is the one the platform files name. */
const ONE_HOST_RELEASE = "hephaestus";
export const SMOKE_HOST = "hephaestus-smoke.invalid";

/**
 * The namespace and Secret of the Gateway's certificate, as the certificates asset names them: the
 * smoke reads the CA of its local issuer from there.
 */
export async function gatewayCertificate(
	source: string,
): Promise<{ namespace: string; secretName: string }> {
	const { parseAllDocuments } = await import("yaml");
	for (const document of parseAllDocuments(source)) {
		const resource: unknown = document.toJS();
		if (
			isRecord(resource) &&
			resource.kind === "Certificate" &&
			isRecord(resource.metadata) &&
			resource.metadata.name === "hephaestus-tls" &&
			isRecord(resource.spec)
		) {
			return {
				namespace: asString(resource.metadata.namespace, "Certificate namespace"),
				secretName: asString(resource.spec.secretName, "Certificate secretName"),
			};
		}
	}
	throw new Error("the certificates file has no Certificate hephaestus-tls");
}

/** A YAML document that starts with its own `---` marker, so that documents can be concatenated. */
const marked = (text: string) => (text.startsWith("---") ? text : `---\n${text}`);

/**
 * The certificates asset as the release smoke installs it: the smoke's host name, and a local CA as
 * the issuer `gateway`, because Let's Encrypt cannot reach a runner. Every other document stays as
 * the operator's copy has it.
 */
export async function smokeCertificates(source: string, host: string): Promise<string> {
	// Imported here: only the release smoke installs the repository's packages. The cluster jobs run
	// the other commands of this script with Node alone.
	const { parseAllDocuments, stringify } = await import("yaml");
	const documents = parseAllDocuments(source.replaceAll("hephaestus.example.com", host));
	if (!Array.isArray(documents) || documents.some((document) => document.errors.length > 0)) {
		throw new Error("the certificates file is not valid YAML");
	}
	const kept = documents.filter((document) => document.get("kind") !== "ClusterIssuer");
	if (kept.length !== documents.length - 1) {
		throw new Error("the certificates file names more or less than one ClusterIssuer");
	}
	const root = {
		apiVersion: "cert-manager.io/v1",
		kind: "ClusterIssuer",
		metadata: { name: "smoke-root" },
		spec: { selfSigned: {} },
	};
	const ca = {
		apiVersion: "cert-manager.io/v1",
		kind: "Certificate",
		metadata: { name: "smoke-ca", namespace: "cert-manager" },
		spec: {
			isCA: true,
			commonName: "Hephaestus release smoke CA",
			secretName: "smoke-ca",
			issuerRef: { kind: "ClusterIssuer", name: "smoke-root" },
		},
	};
	const issuer = {
		apiVersion: "cert-manager.io/v1",
		kind: "ClusterIssuer",
		metadata: { name: "gateway" },
		spec: { ca: { secretName: "smoke-ca" } },
	};
	return [
		...[root, ca, issuer].map((document) => marked(stringify(document))),
		...kept.map((document) => marked(document.toString())),
	].join("");
}

const UNIT_SECONDS: Readonly<Record<string, number>> = { h: 3600, m: 60, s: 1 };

/** Seconds of a Go duration such as `5m`, `5m0s` or `1h2m3s`. */
export function durationSeconds(duration: string): number {
	const parts = [...duration.matchAll(/(?<value>\d+)(?<unit>[hms])/gu)];
	if (parts.length === 0 || parts.map((part) => part[0]).join("") !== duration) {
		throw new Error(`not a duration of hours, minutes and seconds: ${duration}`);
	}
	return parts.reduce(
		(sum, { groups }) => sum + Number(groups?.value) * (UNIT_SECONDS[groups?.unit ?? ""] ?? 0),
		0,
	);
}

/**
 * The shutdown budget and the reservations that the kubelet and logind run with, against the assets:
 * the kubelet's live configuration has the asset's grace periods, reservations and eviction
 * thresholds, and logind lets a shutdown wait at least that long. No reboot happens here.
 */
async function shutdownBudget(node: string, assets: string): Promise<void> {
	const { parse } = await import("yaml");
	const wanted = asRecord(
		parse(await readFile(path.join(assets, "k3s-kubelet.yaml"), "utf8")),
		"kubelet asset",
	);
	const live = asRecord(
		asRecord(
			parseJson(await kubectl(["get", "--raw", `/api/v1/nodes/${node}/proxy/configz`])),
			"configz",
		).kubeletconfig,
		"kubelet configuration",
	);
	for (const key of ["shutdownGracePeriod", "shutdownGracePeriodCriticalPods"]) {
		const configured = durationSeconds(asString(wanted[key], key));
		const running = durationSeconds(asString(live[key], key));
		if (configured !== running) {
			throw new Error(
				`the kubelet runs with ${key} ${running}s, not the configured ${configured}s`,
			);
		}
	}
	if (live.podPidsLimit !== wanted.podPidsLimit) {
		throw new Error(`the kubelet runs with podPidsLimit ${String(live.podPidsLimit)}`);
	}
	for (const key of ["kubeReserved", "systemReserved", "evictionHard"]) {
		if (!isDeepStrictEqual(live[key], wanted[key])) {
			throw new Error(`the kubelet runs with ${key} ${JSON.stringify(live[key])}`);
		}
	}
	const delay = await output("busctl", [
		"get-property",
		"org.freedesktop.login1",
		"/org/freedesktop/login1",
		"org.freedesktop.login1.Manager",
		"InhibitDelayMaxUSec",
	]);
	const seconds = Number(/^t (?<usec>\d+)$/u.exec(delay.trim())?.groups?.usec) / 1_000_000;
	const grace = durationSeconds(asString(wanted.shutdownGracePeriod, "shutdownGracePeriod"));
	if (!(seconds >= grace)) {
		throw new Error(
			`logind lets a shutdown wait ${seconds}s, less than the ${grace}s grace period`,
		);
	}
	process.stdout.write(
		`the kubelet holds a shutdown for ${grace}s, and logind allows ${seconds}s\n`,
	);
}

/** One request through the Gateway at the node's address: the status code and the redirect target. */
async function gatewayAnswer(
	url: string,
	node: string,
	ca: string,
): Promise<{ code: number; location: string }> {
	const written = await output("curl", [
		"--silent",
		"--show-error",
		"--max-time",
		"10",
		"--noproxy",
		"*",
		"--cacert",
		ca,
		"--resolve",
		`${SMOKE_HOST}:80:${node}`,
		"--resolve",
		`${SMOKE_HOST}:443:${node}`,
		"--output",
		"/dev/null",
		"--write-out",
		"%{http_code} %{redirect_url}",
		url,
	]);
	const [code = "", location = ""] = written.trim().split(" ");
	return { code: Number(code), location };
}

/**
 * The routes of docs/admin/helm-chart.mdx § Gateway routes, through Traefik: the redirect to HTTPS,
 * the web app, the server's `/api` routes, and the webhook path, over TLS that the
 * certificate of the Gateway's listener carries.
 */
async function gatewayRequests(
	work: string,
	node: string,
	tlsSecret: { namespace: string; secretName: string },
): Promise<void> {
	const tls = asRecord(
		asRecord(
			parseJson(
				await kubectl([
					"-n",
					tlsSecret.namespace,
					"get",
					"secret",
					tlsSecret.secretName,
					"-o",
					"json",
				]),
			),
			"Secret",
		).data,
		"Secret data",
	);
	const ca = path.join(work, "gateway-ca.crt");
	await writeFile(ca, Buffer.from(asString(tls["ca.crt"], "ca.crt"), "base64"));
	const origin = `https://${SMOKE_HOST}`;
	const checks = [
		{
			url: `http://${SMOKE_HOST}/`,
			passes: (answer: { code: number; location: string }) =>
				answer.code === 301 && [`${origin}/`, `${origin}:443/`].includes(answer.location),
		},
		{ url: `${origin}/`, passes: (answer: { code: number }) => answer.code === 200 },
		{
			url: `${origin}/api/auth/client/configuration?clientId=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa`,
			passes: (answer: { code: number }) => answer.code === 200,
		},
		// The receiver answers a GET without a delivery; a status of 500 or more is the Gateway's.
		{
			url: `${origin}/webhooks/github`,
			passes: (answer: { code: number }) => answer.code > 0 && answer.code < 500,
		},
	];
	for (const check of checks) {
		let last = "no answer";
		// Traefik applies a route a few seconds after the Gateway accepts it.
		for (let attempt = 0; attempt < 30; attempt += 1) {
			try {
				const answer = await gatewayAnswer(check.url, node, ca);
				if (check.passes(answer)) {
					process.stdout.write(`${check.url}: ${answer.code}\n`);
					last = "";
					break;
				}
				last = `${answer.code} ${answer.location}`.trim();
			} catch (error) {
				last = error instanceof Error ? error.message : String(error);
			}
			await sleep(2000);
		}
		if (last !== "") {
			throw new Error(`${check.url} through the Gateway: ${last}`);
		}
	}
}

interface SmokeOptions {
	work: string;
	/** The directory of the unpacked k3s bundle of the release, after its signature check. */
	assets: string;
	/** The joint lock of the release, downloaded: a draft release's assets need a token. */
	lock: string;
	release: string;
	/** The architecture of this runner, which the node must report: amd64 or arm64. */
	architecture: string;
	/** Public qualification evidence, written only after every install/upgrade check passes. */
	receipt?: string;
}

/** A digest of the release Secret's data, so that two runs compare it without printing a value. */
async function secretDigest(): Promise<string> {
	const data = asRecord(
		asRecord(
			parseJson(
				await kubectl(["-n", NAMESPACE, "get", "secret", `${ONE_HOST_RELEASE}-app`, "-o", "json"]),
			),
			"Secret",
		).data,
		"Secret data",
	);
	const sorted = Object.keys(data)
		.toSorted()
		.map((key) => [key, data[key]]);
	return createHash("sha256").update(JSON.stringify(sorted)).digest("hex");
}

/** Every current server is Ready and runs reviews with repository checkouts. */
async function reviewsOn(): Promise<void> {
	const pods = asArray(
		asRecord(
			parseJson(
				await kubectl([
					"-n",
					NAMESPACE,
					"get",
					"pods",
					"-l",
					"app.kubernetes.io/component=server",
					"-o",
					"json",
				]),
			),
			"Pod list",
		).items,
		"Pods",
	)
		.map((pod) => asRecord(pod, "Pod"))
		.filter(
			(pod) =>
				asRecord(pod.metadata, "Pod metadata").deletionTimestamp === undefined &&
				asRecord(pod.status, "Pod status").phase === "Running",
		);
	for (const pod of pods) {
		const name = asString(asRecord(pod.metadata, "Pod metadata").name, "Pod name");
		const ready = asArray(asRecord(pod.status, "Pod status").conditions, "conditions")
			.map((condition) => asRecord(condition, "condition"))
			.some((condition) => condition.type === "Ready" && condition.status === "True");
		const env = asArray(asRecord(pod.spec, "Pod spec").containers, "containers")
			.flatMap((container) => asArray(asRecord(container, "container").env ?? [], "env"))
			.map((variable) => asRecord(variable, "env variable"));
		const checkout = env.find((variable) => variable.name === "GIT_CHECKOUT_ENABLED")?.value;
		if (!ready || checkout !== "true") {
			throw new Error(
				`server ${name}: Ready ${String(ready)}, GIT_CHECKOUT_ENABLED ${String(checkout)}`,
			);
		}
	}
	process.stdout.write(`${pods.length} servers are Ready and check out repositories for reviews\n`);
}

/**
 * The one-host install as docs/admin/k3s.mdx runs it: the
 * release's k3s-install.sh from its unpacked bundle, with a local CA in place of Let's Encrypt, and without the DNS and
 * clock checks that a runner cannot pass. A runner of 16 GiB installs with the small profile. Then the checks around it, a second run that must change
 * nothing, and an upgrade that rolls every role except PostgreSQL.
 */
export async function releaseSmoke(options: SmokeOptions): Promise<void> {
	const lock = asRecord(parseJson(await readFile(options.lock, "utf8")), "release lock");
	const commit = asString(lock.commit, "release commit");
	const source = await output("git", ["rev-parse", "HEAD"], { cwd: ROOT });
	if (source.trim() !== commit || lock.release !== options.release) {
		throw new Error("The k3s qualification source and release must match the locked artifact");
	}
	await mkdir(options.work, { recursive: true, mode: 0o700 });
	await chmod(options.work, 0o700);
	const version = options.release.replace(/^v/u, "");
	const certificatesSource = await readFile(
		path.join(options.assets, "k3s-certificates.yaml"),
		"utf8",
	);
	const gatewayTls = await gatewayCertificate(certificatesSource);
	const certificatesFile = path.join(options.work, "smoke-certificates.yaml");
	await writeFile(certificatesFile, await smokeCertificates(certificatesSource, SMOKE_HOST));
	const installer = [
		path.join(options.assets, "k3s-install.sh"),
		// Hosted runner labels do not pin a kernel. This smoke explicitly qualifies its host;
		// the installer still verifies the effective policy and allocatable before startup.
		"--allow-unqualified-host",
		"--version",
		version,
		"--host",
		SMOKE_HOST,
		// A first install needs a login provider. The smoke never signs in, so any client ID will do.
		"--github-client-id",
		"release-smoke",
		"--certificates",
		certificatesFile,
		"--lock",
		options.lock,
		"--skip-check",
		"dns",
		// Hosted runners take their time from the hypervisor and may not report an NTP sync. The
		// check stays strict for operators.
		"--skip-check",
		"clock",
	];
	// No terminal: the installer asks nothing, and every value comes from its flags.
	await run("sh", installer, {
		env: { GITHUB_OAUTH_CLIENT_SECRET: "release-smoke-secret" },
		stdin: "ignore",
	});
	process.env.KUBECONFIG = path.join(options.assets, "kubeconfig");
	await hostSandboxIcmp();
	const servers = await verify(ONE_HOST_RELEASE);
	await reviewsOn();

	const node = asRecord(
		asArray(
			asRecord(parseJson(await kubectl(["get", "nodes", "-o", "json"])), "Node list").items,
			"nodes",
		)[0],
		"Node",
	);
	const status = asRecord(node.status, "Node status");
	const info = asRecord(status.nodeInfo, "Node info");
	const architecture = asString(info.architecture, "Node architecture");
	if (architecture !== options.architecture) {
		throw new Error(`expected a native ${options.architecture} node, not ${architecture}`);
	}
	await shutdownBudget(
		asString(asRecord(node.metadata, "Node metadata").name, "Node name"),
		options.assets,
	);
	const address = asArray(status.addresses, "Node addresses")
		.map((entry) => asRecord(entry, "Node address"))
		.find((entry) => entry.type === "InternalIP");
	const nodeAddress = asString(address?.address, "Node InternalIP");
	await gatewayRequests(options.work, nodeAddress, gatewayTls);

	// The same command again: it keeps every key of the Secret, and the release stays ready.
	const secretBefore = await secretDigest();
	await run("sh", installer, {
		env: { GITHUB_OAUTH_CLIENT_SECRET: "release-smoke-secret" },
		stdin: "ignore",
	});
	if ((await secretDigest()) !== secretBefore) {
		throw new Error("a second run of k3s-install.sh changed the release Secret");
	}
	await verify(ONE_HOST_RELEASE);
	process.stdout.write("a second run of k3s-install.sh kept the Secret and every workload\n");

	// An upgrade that rolls every role but PostgreSQL, with a new migration Job: the new server
	// proves the cluster with the sandbox isolation gate.
	await keepsStatefulPods(async () =>
		run("helm", [
			"upgrade",
			ONE_HOST_RELEASE,
			path.join(options.assets, `chart-${version}`, "hephaestus"),
			"--namespace",
			NAMESPACE,
			"--reuse-values",
			"--set",
			`release.version=${options.release}-smoke`,
			"--wait=watcher",
			"--wait-for-jobs",
			"--timeout",
			"20m",
		]),
	);
	await verify(ONE_HOST_RELEASE);
	await reviewsOn();
	await gatewayRequests(options.work, nodeAddress, gatewayTls);

	if (options.receipt !== undefined) {
		const host = parseEnv(await readFile("/etc/os-release", "utf8"));
		await writeFile(
			options.receipt,
			`${JSON.stringify(
				{
					schemaVersion: 2,
					release: options.release,
					commit,
					testedAt: new Date().toISOString(),
					host: {
						architecture,
						os: `${asString(host.NAME, "host OS")} ${asString(host.VERSION_ID, "host OS version")}`,
						kernel: asString(info.kernelVersion, "node kernel"),
						kubeletVersion: asString(info.kubeletVersion, "kubelet version"),
					},
					servers,
					checks: {
						install: true,
						secondInstall: true,
						upgrade: true,
						workloadsReady: true,
						isolation: true,
						reviewsEnabled: true,
						gateway: true,
						shutdownBudget: true,
						statefulPodsPreserved: true,
						secretsPreserved: true,
					},
				},
				null,
				2,
			)}\n`,
		);
	}
	process.stdout.write(
		`k3s ${asString(info.kubeletVersion, "kubelet version")} on ${architecture}: the release ${options.release} serves through the Gateway after an install, a second run and an upgrade; ${servers} servers run\n`,
	);
}

/** Every manifest that the cluster jobs install, for synthetic images: no cluster, no registry. */
export async function render(): Promise<string> {
	const inventory = await readInventory(path.join(ROOT, "security", "release-images.json"));
	const images = chartImagesFrom(
		inventory.images.map((image) => ({
			image,
			repository: `ghcr.io/hephaestus-build/${image}`,
			indexDigest: `sha256:${"0".repeat(64)}`,
		})),
		inventory.upstream,
	);
	const base = { images, commit: "0".repeat(40), api: { address: "172.18.0.2", port: 6443 } };
	// The dev profile with backups and with an external PostgreSQL, and the managed-cluster profile.
	const variants: { profile: string; values: Record<string, unknown> }[] = [
		{
			profile: "dev",
			values: {
				...operatorValues(base),
				postgresql: {
					tls: { existingSecret: `${RELEASE}-postgresql-tls` },
					majorVersion: 19,
					backup: {
						clientTlsSecret: "hephaestus-postgresql-backup-tls",
						enabled: true,
						s3: {
							bucket: "hephaestus-backups",
							endpoint: "s3.example.com",
							region: "eu-central-1",
						},
					},
				},
			},
		},
		{
			profile: "dev",
			values: operatorValues({
				...base,
				externalPostgresql: { host: "postgresql.external.svc", cidr: "192.168.0.0/16" },
			}),
		},
		{ profile: "cluster", values: operatorValues(base) },
	];
	const work = await mkdtemp(path.join(tmpdir(), "hephaestus-render-"));
	try {
		const manifests = [];
		for (const [index, { profile, values }] of variants.entries()) {
			const file = path.join(work, `values-${index}.yaml`);
			await writeFile(file, JSON.stringify(values));
			const layers = [
				"--namespace",
				NAMESPACE,
				"--values",
				path.join(CHART, "profiles", `${profile}.yaml`),
				"--values",
				file,
			];
			// Helm's own checks first, warnings included. Its report goes to stderr: stdout is the manifests.
			await run("helm", ["lint", "--strict", CHART, ...layers], { stdout: "stderr" });
			manifests.push(await output("helm", ["template", RELEASE, CHART, ...layers]));
		}
		return manifests.join("\n---\n");
	} finally {
		await rm(work, { recursive: true, force: true });
	}
}

/** The first-party images of this checkout, built and pushed to the local registry, by digest. */
async function buildLocal(registry: string): Promise<ChartImages> {
	const push = async (image: string, tag: string) => {
		const repository = `${registry}/hephaestus-build/${image}`;
		await run("docker", ["tag", `hephaestus-local/${image}:${tag}`, `${repository}:${tag}`]);
		await run("docker", ["push", "--quiet", `${repository}:${tag}`], { stdout: "ignore" });
		// The registry's digest, which `docker push` records on the local image.
		const digests = await output("docker", [
			"inspect",
			"--format",
			"{{json .RepoDigests}}",
			`${repository}:${tag}`,
		]);
		const pushed = parseJson(digests.trim());
		const digest = Array.isArray(pushed)
			? pushed
					.map(String)
					.find((entry) => entry.startsWith(`${repository}@`))
					?.split("@")[1]
			: undefined;
		if (digest === undefined) {
			throw new Error(`the registry reported no digest for ${repository}:${tag}`);
		}
		return { image, repository, indexDigest: digest };
	};
	const tag = `dev-${createHash("sha256").update(ROOT).digest("hex").slice(0, 12)}`;
	const build = async (
		image: string,
		context: string,
		dockerfile?: string,
		buildContexts: string[] = [],
	) => {
		await run(
			"docker",
			[
				"build",
				"--quiet",
				"-t",
				`hephaestus-local/${image}:${tag}`,
				...buildContexts.flatMap((named) => ["--build-context", named]),
				...(dockerfile === undefined ? [] : ["-f", dockerfile]),
				context,
			],
			{
				cwd: ROOT,
				stdout: "ignore",
			},
		);
	};
	await build("agent", "docker/agents", "docker/agents/pi/Dockerfile", [
		"agent-runtime=server/application/src/main/resources/agent",
		"practice-folders=server/application/src/main/resources/practices",
	]);
	await build("postgres", "docker/postgres");
	// The server packages the built web app (ADR 0100).
	await run("vp", ["run", "build:webapp"], { cwd: ROOT, stdout: "ignore" });
	await run(
		path.join(ROOT, "server", process.platform === "win32" ? "gradlew.bat" : "gradlew"),
		[":application:bootJar", "-q"],
		{
			cwd: path.join(ROOT, "server"),
		},
	);
	const libs = path.join(ROOT, "server", "application", "build", "libs");
	const built = await readdir(libs);
	const jarName = built.find(
		(name) =>
			name.startsWith("hephaestus-application-") &&
			name.endsWith(".jar") &&
			!name.endsWith("-plain.jar"),
	);
	if (jarName === undefined) {
		throw new Error(`bootJar wrote no application JAR to ${libs}`);
	}
	const jar = path.join(libs, jarName);
	const workflow = await readFile(path.join(ROOT, ".github", "workflows", "cicd.yml"), "utf8");
	const runImage = /paketobuildpacks\/ubuntu-noble-run-tiny@sha256:[a-f0-9]{64}/u.exec(
		workflow,
	)?.[0];
	if (runImage === undefined) {
		throw new Error("cicd.yml pins no run image");
	}
	await run(
		"pack",
		[
			"build",
			`hephaestus-local/server:${tag}`,
			"--path",
			jar,
			"--descriptor",
			path.join(ROOT, "server", "application", "project.toml"),
			"--run-image",
			runImage,
			"--trust-builder",
			"--platform",
			`linux/${process.arch === "arm64" ? "arm64" : "amd64"}`,
		],
		{ stdout: "ignore" },
	);
	const inventory = await readInventory(path.join(ROOT, "security", "release-images.json"));
	const resolved = [];
	for (const image of ["agent", "postgres", "server"]) {
		resolved.push(await push(image, tag));
	}
	return chartImagesFrom(resolved, inventory.upstream);
}

/** Each tool that `dev` runs, the arguments that make it print its version, and where to get it. */
const DEV_TOOLS: readonly (readonly [string, readonly string[], string])[] = [
	["docker", ["--version"], "https://docs.docker.com/get-started/get-docker/"],
	["k3d", ["version"], "https://k3d.io/stable/#installation"],
	["kubectl", ["version", "--client"], "https://kubernetes.io/docs/tasks/tools/"],
	["helm", ["version"], "https://helm.sh/docs/intro/install/"],
	["pack", ["--version"], "https://github.com/buildpacks/pack/releases"],
	["openssl", ["version"], "the system's package manager"],
	["curl", ["--version"], "the system's package manager"],
];

/**
 * The Docker memory that `dev` needs: the roles peak at less than 6 GiB, a review
 * sandbox adds 3. Docker Desktop reports about 97 % of its memory setting, so a setting of 10 GiB
 * passes.
 */
export const DEV_MEMORY = 9.5 * 1024 ** 3;

export interface DevCheck {
	missing: readonly string[];
	/** Docker's memory in bytes; undefined when the daemon does not answer. */
	dockerMemory: number | undefined;
	helmVersion: string | undefined;
	/** The networks that no container uses, when Docker has no address pool left for a new one. */
	unusedNetworks?: number;
	/** Whether another program holds 127.0.0.1:443, which a new cluster publishes. */
	portBusy?: boolean;
}

export type DevProblemKind = "tool" | "docker" | "memory" | "network" | "port" | "helm";

export interface DevProblem {
	kind: DevProblemKind;
	message: string;
}

/** Each reason why `dev` cannot start, in words that say what to do. */
export function devProblems(check: DevCheck): DevProblem[] {
	const problems: DevProblem[] = DEV_TOOLS.filter(([tool]) => check.missing.includes(tool)).map(
		([tool, , source]) => ({
			kind: "tool",
			message: `${tool} is not on PATH. Install it from ${source}.`,
		}),
	);
	if (!check.missing.includes("docker")) {
		if (check.dockerMemory === undefined || !Number.isFinite(check.dockerMemory)) {
			problems.push({
				kind: "docker",
				message: "Docker does not answer. Start Docker Desktop or the Docker daemon.",
			});
		} else if (check.dockerMemory < DEV_MEMORY) {
			const gib = (check.dockerMemory / 1024 ** 3).toFixed(1);
			problems.push({
				kind: "memory",
				message:
					`Docker has ${gib} GiB of memory; the cluster and a practice review need 10 GiB. ` +
					"In Docker Desktop, set Settings > Resources > Memory to 10 GiB or more.",
			});
		}
	}
	if (check.unusedNetworks !== undefined) {
		problems.push({
			kind: "network",
			message:
				`Docker has no address pool left for the cluster network. ${check.unusedNetworks} networks ` +
				"have no container, often from stopped Compose stacks. Run docker network prune to remove them.",
		});
	}
	if (check.portBusy === true) {
		problems.push({
			kind: "port",
			message:
				"Another program listens on 127.0.0.1:443, where the cluster serves. Stop it. On macOS, " +
				"sudo lsof -iTCP:443 -sTCP:LISTEN names it.",
		});
	}
	if (check.helmVersion !== undefined && !check.helmVersion.startsWith("v4.")) {
		problems.push({
			kind: "helm",
			message: `helm is ${check.helmVersion}; the chart needs Helm 4.`,
		});
	}
	return problems;
}

async function preflight(): Promise<void> {
	const missing = [];
	for (const [tool, args] of DEV_TOOLS) {
		if (!(await succeeds(tool, [...args]))) {
			missing.push(tool);
		}
	}
	const dockerMemory = missing.includes("docker")
		? undefined
		: await output("docker", ["info", "--format", "{{.MemTotal}}"])
				.then(Number)
				.catch(() => undefined);
	const helmVersion = missing.includes("helm")
		? undefined
		: await output("helm", ["version", "--template", "{{.Version}}"]).then((version) =>
				version.trim(),
			);
	const newCluster =
		dockerMemory !== undefined &&
		!(await succeeds("docker", ["network", "inspect", `k3d-${DEV_CLUSTER}`]));
	const problems = devProblems({
		missing,
		dockerMemory,
		helmVersion,
		...(newCluster ? { ...(await networkPools()), portBusy: await portBusy(443) } : {}),
	});
	if (problems.length > 0) {
		process.stderr.write(
			`vp run dev:kubernetes cannot start:\n${problems.map((problem) => `  - ${problem.message}\n`).join("")}`,
		);
		process.exit(1);
	}
}

/**
 * The unused networks, when Docker cannot create the cluster network: each Compose project keeps a
 * network until someone removes it, and the default address pools hold about 30.
 */
async function networkPools(): Promise<{ unusedNetworks?: number }> {
	const probe = "hephaestus-preflight";
	try {
		const failure = await output("docker", ["network", "create", probe])
			.then(() => "")
			.catch(String);
		if (!failure.includes("address pools")) {
			return {};
		}
	} finally {
		await succeeds("docker", ["network", "rm", probe]);
	}
	const unused = await output("docker", ["network", "ls", "--filter", "dangling=true", "--quiet"]);
	return { unusedNetworks: unused.split("\n").filter(Boolean).length };
}

/**
 * Whether a program accepts connections on the loopback port. A connection tells for any user; a
 * trial bind does not, because macOS and Linux refuse a non-root bind to a port below 1024.
 */
async function portBusy(port: number): Promise<boolean> {
	const socket = connect({ host: "127.0.0.1", port });
	try {
		await once(socket, "connect");
		return true;
	} catch {
		return false;
	} finally {
		socket.destroy();
	}
}

const LOOPBACK_ADDRESSES = new BlockList();
LOOPBACK_ADDRESSES.addSubnet("127.0.0.0", 8, "ipv4");
LOOPBACK_ADDRESSES.addAddress("::1", "ipv6");

function isLoopbackPublication(binding: unknown): boolean {
	if (!isRecord(binding) || typeof binding.HostIp !== "string") {
		return false;
	}
	const family = isIP(binding.HostIp);
	return family !== 0 && LOOPBACK_ADDRESSES.check(binding.HostIp, family === 4 ? "ipv4" : "ipv6");
}

export type ClusterState = "absent" | "stopped" | "without-port" | "needs-reset" | "running";

/** The state of the `dev` cluster in `k3d cluster list -o json`. */
export function clusterState(listed: unknown): ClusterState {
	const entry = (Array.isArray(listed) ? listed : [])
		.map((item) => asRecord(item, "cluster"))
		.find((item) => item.name === DEV_CLUSTER);
	if (entry === undefined) {
		return "absent";
	}
	const nodes = Array.isArray(entry.nodes) ? entry.nodes : [];
	const published = nodes
		.map((node) => asRecord(node, "node"))
		.some(
			(node) =>
				node.role === "loadbalancer" &&
				isRecord(node.portMappings) &&
				"443/tcp" in node.portMappings,
		);
	if (!published) {
		return "without-port";
	}
	const apiBindings = nodes
		.map((node) => asRecord(node, "node"))
		.map((node) => (isRecord(node.portMappings) ? node.portMappings["6443/tcp"] : undefined))
		.filter((bindings) => bindings !== undefined);
	if (
		apiBindings.length === 0 ||
		!apiBindings.every(
			(bindings) =>
				Array.isArray(bindings) && bindings.length > 0 && bindings.every(isLoopbackPublication),
		)
	) {
		return "needs-reset";
	}
	return entry.serversRunning === 0 ? "stopped" : "running";
}

/** Whether k3d has a registry of the name. */
async function k3dHasRegistry(name: string): Promise<boolean> {
	const listed = parseJson(await output("k3d", ["registry", "list", "-o", "json"]));
	return Array.isArray(listed) && listed.some((entry) => asRecord(entry, "registry").name === name);
}

/** k3s ships Traefik and the Gateway API definitions, with Traefik's Gateway provider off. */
const TRAEFIK = { namespace: "kube-system", podLabels: { "app.kubernetes.io/name": "traefik" } };

/** The Gateway that `dev` and the k3d CI job serve the release through. */
export const TRAEFIK_GATEWAY: Gateway = { host: DEV_HOST, ...TRAEFIK };

/** Traefik's Gateway provider, and the Gateway `cluster` on Traefik's HTTPS entry point. */
export async function gateway(host: string): Promise<void> {
	await apply({
		apiVersion: "helm.cattle.io/v1",
		kind: "HelmChartConfig",
		metadata: { name: "traefik", namespace: TRAEFIK.namespace },
		spec: {
			valuesContent:
				"providers:\n  kubernetesGateway:\n    enabled: true\ngateway:\n  enabled: false\n",
		},
	});
	// `kubectl wait` fails at once while the GatewayClass does not exist yet, so a loop waits for it.
	for (let attempt = 1; ; attempt += 1) {
		if (
			await succeeds("kubectl", [
				"wait",
				"--for=condition=Accepted",
				"gatewayclass/traefik",
				"--timeout=1s",
			])
		) {
			break;
		}
		if (attempt === 30) {
			throw new Error(
				"Traefik accepted no GatewayClass in 5 minutes. See kubectl -n kube-system logs deployment/traefik",
			);
		}
		await sleep(10_000);
	}
	await apply({
		apiVersion: "gateway.networking.k8s.io/v1",
		kind: "Gateway",
		metadata: { name: "cluster", namespace: GATEWAY_NAMESPACE },
		spec: {
			gatewayClassName: "traefik",
			listeners: [
				{
					name: "https",
					protocol: "HTTPS",
					// Traefik's HTTPS entry point; its Service publishes it on 443.
					port: 8443,
					hostname: host,
					tls: { certificateRefs: [{ name: GATEWAY_TLS }] },
					allowedRoutes: { namespaces: { from: "All" } },
				},
			],
		},
	});
}

/** One HTTPS request to the web app and one to the API, through the Gateway on 127.0.0.1:443. */
export async function request(work: string, host: string): Promise<void> {
	for (const route of ["/", "/api/identity-providers"]) {
		await run("curl", [
			"--fail",
			"--silent",
			"--show-error",
			"--output",
			"/dev/null",
			"--retry",
			"10",
			"--retry-all-errors",
			// curl stops retrying a Gateway that never answers after two minutes.
			"--retry-max-time",
			"120",
			"--cacert",
			path.join(work, "ca.crt"),
			"--resolve",
			`${host}:443:127.0.0.1`,
			`https://${host}${route}`,
		]);
	}
	process.stdout.write(`https://${host} answered through the Gateway\n`);
}

/** A GitHub OAuth app and the first admins. A run stores them without the secret, which the release Secret holds. */
export interface DevSignIn {
	clientId: string;
	bootstrapAdmins: string;
	clientSecret?: string;
}

/**
 * The GitHub OAuth app from the shell, or else the app of an earlier run, so that a run without the
 * variables keeps the sign-in.
 */
export function devSignIn(
	environment: NodeJS.ProcessEnv,
	saved: DevSignIn | undefined,
): DevSignIn | undefined {
	const clientId = environment.GITHUB_OAUTH_CLIENT_ID ?? "";
	const clientSecret = environment.GITHUB_OAUTH_CLIENT_SECRET ?? "";
	if (clientId === "" && clientSecret === "") {
		return saved === undefined
			? undefined
			: {
					clientId: saved.clientId,
					bootstrapAdmins: environment.HEPHAESTUS_AUTH_BOOTSTRAP_ADMINS ?? saved.bootstrapAdmins,
				};
	}
	if (clientId === "" || clientSecret === "") {
		throw new Error("set both GITHUB_OAUTH_CLIENT_ID and GITHUB_OAUTH_CLIENT_SECRET, or neither");
	}
	return {
		clientId,
		clientSecret,
		bootstrapAdmins: environment.HEPHAESTUS_AUTH_BOOTSTRAP_ADMINS ?? saved?.bootstrapAdmins ?? "",
	};
}

/** The OAuth app of an earlier run, from the work directory. */
async function savedSignIn(file: string): Promise<DevSignIn | undefined> {
	const text = await readFile(file, "utf8").catch(() => undefined);
	if (text === undefined) {
		return undefined;
	}
	const record = asRecord(parseJson(text), "saved sign-in");
	return {
		clientId: asString(record.clientId, "client ID"),
		bootstrapAdmins: asString(record.bootstrapAdmins, "bootstrap admins"),
	};
}

/** The commands that make a system trust the work directory's CA. */
export function trustSteps(platform: NodeJS.Platform, ca: string): string[] {
	const steps: string[] = [];
	if (platform === "darwin") {
		steps.push(
			`security add-trusted-cert -r trustRoot -k ~/Library/Keychains/login.keychain-db "${ca}"`,
		);
	}
	if (platform === "linux") {
		steps.push(
			`sudo cp "${ca}" /usr/local/share/ca-certificates/hephaestus-dev.crt`,
			"sudo update-ca-certificates",
		);
	}
	// mkcert installs a CA into the system store and into Firefox's and Chrome's own stores.
	steps.push(`Or, with mkcert: CAROOT="${path.dirname(ca)}/mkcert" mkcert -install`);
	return steps;
}

/** What `dev` prints when the release answers: where to open it, how to sign in, how to stop it. */
export function devSummary(options: {
	host: string;
	ca: string;
	signIn: boolean;
	platform: NodeJS.Platform;
}): string {
	const url = `https://${options.host}`;
	const signIn = options.signIn
		? ["Sign in with GitHub."]
		: [
				"Sign-in needs a GitHub OAuth app. Create one with the homepage",
				`${url} and the callback ${url}/api/login/oauth2/code/github, then run`,
				"  GITHUB_OAUTH_CLIENT_ID=... GITHUB_OAUTH_CLIENT_SECRET=... \\",
				"  HEPHAESTUS_AUTH_BOOTSTRAP_ADMINS=github:@<you> vp run dev:kubernetes",
			];
	return [
		"",
		`Hephaestus runs at ${url}`,
		`The local CA ${options.ca} signed its certificate. To trust it once:`,
		...trustSteps(options.platform, options.ca).map((step) => `  ${step}`),
		...signIn,
		"",
		`Logs:        kubectl --context k3d-${DEV_CLUSTER} -n ${NAMESPACE} logs -f deployment/${RELEASE}-server`,
		"Stop:        vp run dev:kubernetes:down    (keeps the data)",
		"Start over:  vp run dev:kubernetes:reset   (deletes the cluster, its data and the CA)",
		"",
	].join("\n");
}

const DEV_REGISTRY = "k3d-hephaestus-registry.localhost";

/** The shared local cluster publishes both entry points only on this machine. */
export function devClusterArguments(mirrors: string): string[] {
	return [
		"cluster",
		"create",
		DEV_CLUSTER,
		"--agents",
		"1",
		"--api-port",
		"127.0.0.1:random",
		"--registry-use",
		`${DEV_REGISTRY}:5000`,
		"--registry-config",
		mirrors,
		"--port",
		"127.0.0.1:443:443@loadbalancer",
		"--k3s-arg",
		"--kubelet-arg=pod-max-pids=4096@all",
	];
}

/** Publish credentials atomically, only when this cluster's identity or endpoint changed. */
async function devKubeconfig(work: string): Promise<string> {
	await mkdir(work, { recursive: true, mode: 0o700 });
	await chmod(work, 0o700);
	const kubeconfig = path.join(work, "kubeconfig");
	const content = await output("k3d", ["kubeconfig", "get", DEV_CLUSTER]).catch(() => {
		throw new Error("The local cluster kubeconfig could not be read");
	});
	const saved = await readFile(kubeconfig, "utf8").catch(() => "");
	if (content !== saved) {
		const pending = path.join(work, `kubeconfig-${randomBytes(8).toString("hex")}`);
		await writeFile(pending, content, { mode: 0o600 });
		await rename(pending, kubeconfig);
	}
	await chmod(kubeconfig, 0o600);
	process.env.KUBECONFIG = kubeconfig;
	return kubeconfig;
}

/** Cleanup never creates or starts a cluster. */
export async function requireDevCluster(work = DEV_WORK): Promise<string> {
	const state = clusterState(parseJson(await output("k3d", ["cluster", "list", "-o", "json"])));
	if (state !== "running") {
		throw new Error(`The shared cluster is ${state}; cleanup requires the running local cluster`);
	}
	return devKubeconfig(work);
}

/** Shared infrastructure only: host edit loops install no chart release. */
export async function ensureDevCluster(work = DEV_WORK): Promise<string> {
	await preflight();
	await mkdir(work, { recursive: true, mode: 0o700 });
	await chmod(work, 0o700);
	if (!(await k3dHasRegistry(DEV_REGISTRY))) {
		try {
			await run("k3d", [
				"registry",
				"create",
				"hephaestus-registry.localhost",
				"--port",
				"127.0.0.1:5111",
			]);
		} catch {
			if (!(await k3dHasRegistry(DEV_REGISTRY))) {
				throw new Error("The shared k3d registry could not be created");
			}
		}
	}
	const state = clusterState(parseJson(await output("k3d", ["cluster", "list", "-o", "json"])));
	if (state === "without-port" || state === "needs-reset") {
		throw new Error(
			`the cluster ${DEV_CLUSTER} needs a loopback API binding and a published HTTPS port. Run vp run dev:kubernetes:reset`,
		);
	}
	if (state === "stopped") {
		await run("k3d", ["cluster", "start", DEV_CLUSTER]);
	}
	if (state === "absent") {
		// All checkouts use the same mirror; a failed concurrent create must never delete the winner's cluster.
		const mirrors = path.join(work, "registries.yaml");
		await writeFile(
			mirrors,
			`mirrors:\n  ghcr.io:\n    endpoint:\n      - http://${DEV_REGISTRY}:5000\n`,
		);
		try {
			await run("k3d", devClusterArguments(mirrors));
		} catch {
			let running = false;
			for (let tries = 0; tries < 60; tries += 1) {
				if (
					clusterState(parseJson(await output("k3d", ["cluster", "list", "-o", "json"]))) ===
					"running"
				) {
					running = true;
					break;
				}
				await sleep(1000);
			}
			if (!running) {
				throw new Error(
					"k3d could not create the shared cluster; check the other dev commands before resetting",
				);
			}
		}
	}
	return devKubeconfig(work);
}

async function dev(work: string): Promise<void> {
	const admin = await ensureDevCluster(work);
	await claimDevNamespace(admin, NAMESPACE, ROOT, restricted);
	const savedFile = path.join(work, "sign-in.json");
	const signIn = devSignIn(process.env, await savedSignIn(savedFile));
	const registryPort = "5111";
	// Before the builds, which take minutes.
	if (await lostCa(work)) {
		throw new Error(
			`the cluster keeps its certificates, but ${work} lost the CA. Run vp run dev:kubernetes:reset`,
		);
	}
	const images = await buildLocal(`localhost:${registryPort}`);
	const inCluster = mapImages((name) =>
		images[name].replace(`localhost:${registryPort}/`, "ghcr.io/"),
	);
	const head = await output("git", ["rev-parse", "HEAD"], { cwd: ROOT });
	const { rotated } = await prepare({
		work,
		images: inCluster,
		commit: head.trim(),
		gateway: TRAEFIK_GATEWAY,
		...(signIn === undefined ? {} : { signIn }),
		...(signIn?.clientSecret === undefined ? {} : { clientSecret: signIn.clientSecret }),
	});
	if (signIn !== undefined) {
		const { clientSecret: _secret, ...stored } = signIn;
		await writeFile(savedFile, `${JSON.stringify(stored)}\n`, { mode: 0o600 });
	}
	const ca = path.join(work, "ca.crt");
	await mkdir(path.join(work, "mkcert"), { recursive: true });
	await writeFile(path.join(work, "mkcert", "rootCA.pem"), await readFile(ca));
	await gateway(DEV_HOST);
	await install(work);
	if (rotated) {
		// The server reads the secret at start, and a changed Secret alone rolls no Pod.
		await kubectl(["-n", NAMESPACE, "rollout", "restart", `deployment/${RELEASE}-server`]);
	}
	await verify();
	await request(work, DEV_HOST);
	process.stdout.write(
		devSummary({ host: DEV_HOST, ca, signIn: signIn !== undefined, platform: process.platform }),
	);
}

/** Deletes the dev cluster, its registry and the work directory, and says what it removed. */
async function reset(work: string): Promise<void> {
	const state = clusterState(parseJson(await output("k3d", ["cluster", "list", "-o", "json"])));
	if (state !== "absent") {
		if (state === "stopped") {
			await run("k3d", ["cluster", "start", DEV_CLUSTER]);
		}
		await mkdir(work, { recursive: true, mode: 0o700 });
		const kubeconfig = path.join(work, "kubeconfig");
		await run("k3d", ["kubeconfig", "write", DEV_CLUSTER, "--output", kubeconfig], {
			stdout: "ignore",
		});
		await chmod(kubeconfig, 0o600);
		process.env.KUBECONFIG = kubeconfig;
		const namespaces = asRecord(
			parseJson(
				await kubectl(["get", "namespaces", "-l", "hephaestus.build/dev-host=true", "-o", "json"]),
			),
			"namespace list",
		);
		if (asArray(namespaces.items, "namespaces").length > 0) {
			throw new Error(
				"Other host edit loops own namespaces in this shared cluster. Stop each JVM and run dev:kubernetes:worktree:reset in each worktree before resetting the cluster.",
			);
		}
	}
	await run("k3d", ["cluster", "delete", DEV_CLUSTER]);
	await run("k3d", ["registry", "delete", DEV_REGISTRY]).catch(() => undefined);
	await rm(work, { recursive: true, force: true });
	process.stdout.write(
		[
			`Removed the cluster ${DEV_CLUSTER} with its data, the registry ${DEV_REGISTRY} with its images,`,
			`and ${work} with the CA, the Secrets' copies and the saved OAuth app.`,
			"A system that trusts the old CA keeps it; the next run makes a new one.",
			"",
		].join("\n"),
	);
}

if (import.meta.main) {
	const { positionals, values } = parseArgs({
		allowPositionals: true,
		options: {
			work: { type: "string", default: DEV_WORK },
			images: { type: "string" },
			commit: { type: "string" },
			"external-postgresql-cidr": { type: "string" },
			"pod-cidr": { type: "string" },
			gateway: { type: "boolean", default: false },
			set: { type: "string", multiple: true, default: [] },
			profile: { type: "string", multiple: true, default: ["dev"] },
			assets: { type: "string" },
			lock: { type: "string" },
			release: { type: "string" },
			architecture: { type: "string" },
			receipt: { type: "string" },
			script: { type: "string" },
			journey: { type: "string" },
			"live-journey": { type: "string" },
			"live-base-url": { type: "string" },
			"live-key-file": { type: "string" },
			"live-model": { type: "string" },
			"live-passes": { type: "string" },
		},
	});
	const [command = ""] = positionals;
	const work = path.resolve(values.work);
	switch (command) {
		case "prepare": {
			if (values.images === undefined || values.commit === undefined) {
				throw new Error("prepare needs --images <resolved images file> and --commit <sha>");
			}
			const inventory = await readInventory(path.join(ROOT, "security", "release-images.json"));
			const images = chartImagesFrom(
				parseResolvedImages(await readFile(values.images, "utf8")),
				inventory.upstream,
			);
			await prepare({
				work,
				images,
				commit: values.commit,
				...(values.gateway ? { gateway: TRAEFIK_GATEWAY } : {}),
				...(values["external-postgresql-cidr"] === undefined
					? {}
					: { externalCidr: values["external-postgresql-cidr"] }),
			});
			break;
		}
		case "install":
		case "upgrade": {
			const settings = values.set.flatMap((setting) => ["--set", setting]);
			const upgrade = async () => install(work, settings, values.profile);
			await (command === "upgrade" ? keepsStatefulPods(upgrade) : upgrade());
			break;
		}
		case "verify": {
			await verify();
			break;
		}
		case "gateway": {
			await gateway(DEV_HOST);
			break;
		}
		case "request": {
			await request(work, DEV_HOST);
			break;
		}
		case "dev": {
			await dev(work);
			break;
		}
		case "down": {
			process.env.KUBECONFIG = await requireDevCluster(work);
			if (!(await ownsDevNamespace(process.env.KUBECONFIG, NAMESPACE, ROOT))) {
				break;
			}
			await removeRelease({ keepData: true });
			await kubectl(["annotate", "namespace", NAMESPACE, `${DEV_OWNER}-`]);
			break;
		}
		case "reset": {
			if (work !== DEV_WORK) {
				throw new Error("reset deletes only the dev work directory; it takes no --work");
			}
			await reset(work);
			break;
		}
		case "backup-drill": {
			const cidr = values["pod-cidr"];
			if (cidr === undefined) {
				throw new Error(
					"backup-drill needs --pod-cidr <the cluster's Pod CIDR>, for the storage egress rule",
				);
			}
			await backupDrill(
				work,
				cidr,
				values.set.flatMap((setting) => ["--set", setting]),
				values.profile,
			);
			break;
		}
		case "turn-roll":
		case "turn-removal": {
			const cidr = values["pod-cidr"];
			if (cidr === undefined) {
				throw new Error(
					`${command} needs --pod-cidr <the cluster's Pod CIDR>, for the fake model provider's egress rule`,
				);
			}
			const unknown = positionals.filter((name) => !isTurnDrill(name));
			if (unknown.length > 0) {
				throw new Error(`${unknown.join(", ")} is no turn drill`);
			}
			await turnDrills(
				positionals.filter(isTurnDrill),
				work,
				cidr,
				values.set.flatMap((setting) => ["--set", setting]),
				values.profile,
			);
			break;
		}
		case "team-proof": {
			const { "pod-cidr": cidr, script, journey } = values;
			if (cidr === undefined || script === undefined || journey === undefined) {
				throw new Error(
					"team-proof needs --pod-cidr <the cluster's Pod CIDR>, --script <the model's replies> and --journey <command>",
				);
			}
			await teamProof(
				work,
				cidr,
				values.set.flatMap((setting) => ["--set", setting]),
				values.profile,
				path.resolve(script),
				journey,
				livePass(values),
			);
			break;
		}
		case "render": {
			process.stdout.write(await render());
			break;
		}
		case "gvisor": {
			await gvisor(work);
			break;
		}
		case "sandbox-icmp": {
			await sandboxIcmp(DEV_CLUSTER);
			break;
		}
		case "release-smoke": {
			const { assets, lock, release, architecture } = values;
			if (
				assets === undefined ||
				lock === undefined ||
				release === undefined ||
				architecture === undefined
			) {
				throw new Error(
					"release-smoke needs --assets <directory of the unpacked k3s bundle> --lock <joint lock> --release <vX.Y.Z> --architecture <amd64|arm64>",
				);
			}
			await releaseSmoke({
				work,
				assets,
				lock,
				release,
				architecture,
				...(values.receipt === undefined ? {} : { receipt: values.receipt }),
			});
			break;
		}
		default: {
			throw new Error(
				"usage: kubernetes-cluster <prepare|gateway|install|upgrade|verify|request|backup-drill|turn-roll|turn-removal|team-proof|render|gvisor|dev|down|reset|release-smoke> [--work dir]",
			);
		}
	}
}
