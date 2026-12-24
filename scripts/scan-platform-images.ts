import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";

import { parse, parseAllDocuments } from "yaml";

import { artifactFailure, type ArtifactPolicy, requestArtifact } from "./lib/artifact-http.ts";
import { gvisorPin } from "./lib/gvisor-pin.ts";
import {
	isImageIndex,
	manifestDigest,
	resolvePlatformDigest,
	scanAll,
	type Subject,
	type ScanOutcome,
} from "./lib/image-scan.ts";
import { asArray, asRecord, asString, isRecord, parseJson } from "./lib/json.ts";
import { output, run } from "./lib/process.ts";
import { readImageIndex, retryRegistryRead } from "./lib/registry.ts";
import { PLATFORMS } from "./scan-upstream-images.ts";

export function platformPins(source: string) {
	const pin = /^# pin: k3s (?<version>v\d+\.\d+\.\d+\+k3s\d+) (?<checksum>[a-f0-9]{64})$/mu.exec(
		source,
	)?.groups;
	if (pin?.version === undefined || pin.checksum === undefined) {
		throw new Error("The platform must pin k3s and its installer checksum");
	}
	const subjects: Subject[] = [];
	function images(value: unknown): void {
		if (!isRecord(value)) {
			return;
		}
		for (const [key, child] of Object.entries(value)) {
			if (key !== "image") {
				images(child);
				continue;
			}
			const image = asRecord(child, "platform image");
			const nameInRegistry = asString(image.repository, "image.repository");
			const repository =
				image.registry === undefined
					? nameInRegistry
					: `${asString(image.registry, "image.registry")}/${nameInRegistry}`;
			const digest = asString(image.digest, "image.digest");
			asString(image.tag, "image.tag");
			if (!/^[a-z0-9./-]+$/u.test(repository) || !/^sha256:[a-f0-9]{64}$/u.test(digest)) {
				throw new Error("The platform image must have a repository and an immutable digest");
			}
			const name = repository.split("/").at(-1);
			if (name === undefined || name === "") {
				throw new Error("The platform image has no name");
			}
			// The v0.95.1 Compose release named its Traefik subject `traefik`, and its archived evidence keeps it.
			subjects.push({
				image: name === "traefik" ? "platform-traefik" : name,
				repository,
				reference: `${repository}@${digest}`,
			});
		}
	}
	for (const document of parseAllDocuments(source)) {
		const resource: unknown = document.toJS();
		if (document.errors.length > 0) {
			throw new Error("Invalid platform YAML");
		}
		const spec = asRecord(asRecord(resource, "HelmChart").spec, "HelmChart.spec");
		images(parse(asString(spec.valuesContent, "HelmChart.spec.valuesContent")) as unknown);
	}
	if (subjects.length === 0) {
		throw new Error("The platform has no pinned images");
	}
	const repository = "docker.io/rancher/k3s";
	subjects.push({
		image: "k3s",
		repository,
		reference: `${repository}:${pin.version.replace("+", "-")}`,
	});
	return { version: pin.version, installerSha256: pin.checksum, subjects };
}

/** Both pinned archive checksums are the ones in the release's own `SHA512SUMS`. */
export function verifyGvisorSums(sums: string, template: string): void {
	const { sha512 } = gvisorPin(template);
	const published = new Map(
		sums
			.split("\n")
			.map((line) => line.trim().split(/\s+/u))
			.filter((fields) => fields.length === 2)
			.map(([sum, file]) => [file, sum]),
	);
	if (
		published.get("gvisor-x86_64.tar.bz2") !== sha512.x64 ||
		published.get("gvisor-aarch64.tar.bz2") !== sha512.arm64
	) {
		throw new Error("The pinned gVisor checksums are not those of its release");
	}
}

/** The agent-sandbox release that k3s-agent-sandbox.yaml carries, and its controller image. */
export function agentSandboxPin(source: string) {
	const pin = /^# pin: agent-sandbox (?<version>v\d+\.\d+\.\d+) (?<checksum>[a-f0-9]{64})$/mu.exec(
		source,
	)?.groups;
	if (pin?.version === undefined || pin.checksum === undefined) {
		throw new Error("The platform must pin agent-sandbox and its release manifest checksum");
	}
	const [reference, ...others] = renderedSubjects(source);
	if (reference === undefined || others.length > 0) {
		throw new Error("The agent-sandbox manifest must run exactly one image");
	}
	const repository = reference.split("@")[0] ?? "";
	const subject: Subject = { image: "agent-sandbox-controller", repository, reference };
	return { version: pin.version, manifestSha256: pin.checksum, subject };
}

/**
 * The manifest without the changes that k3s-agent-sandbox.yaml makes to the controller's Deployment
 * (docs/contributor/release-management.mdx § Platform pins lists them). Anything else must be upstream's.
 */
function controllerManifest(source: string, origin: "platform" | "upstream"): unknown[] {
	return parseAllDocuments(source).map((document) => {
		if (document.errors.length > 0) {
			throw new Error("Invalid agent-sandbox YAML");
		}
		const resource = document.toJS() as unknown;
		if (!isRecord(resource) || resource.kind !== "Deployment") {
			return resource;
		}
		const spec = asRecord(resource.spec, "spec");
		if (origin === "platform") {
			// Keep the default strategy type for server-side upgrades and prevent surge replicas.
			assert.deepEqual(spec.strategy, {
				type: "RollingUpdate",
				rollingUpdate: { maxSurge: 0, maxUnavailable: 1 },
			});
			delete spec.strategy;
		}
		const pod = asRecord(asRecord(spec.template, "template").spec, "pod");
		delete pod.priorityClassName;
		delete pod.securityContext;
		for (const container of asArray(pod.containers, "containers")) {
			const entry = asRecord(container, "container");
			delete entry.resources;
			delete entry.securityContext;
			entry.image = asString(entry.image, "image").replace(/@sha256:[a-f0-9]{64}$/u, "");
		}
		return resource;
	});
}

/** The release manifest matches its pin, and the platform's copy differs from it only as stated. */
export function verifyAgentSandbox(upstream: Uint8Array, source: string): void {
	const { manifestSha256 } = agentSandboxPin(source);
	if (createHash("sha256").update(upstream).digest("hex") !== manifestSha256) {
		throw new Error("The pinned agent-sandbox manifest checksum does not match its release");
	}
	// assert's own message names the first field that differs.
	assert.deepEqual(
		controllerManifest(source, "platform"),
		controllerManifest(Buffer.from(upstream).toString("utf8"), "upstream"),
	);
}

/** The pinned digest is the multi-platform index that the release tag names, not one platform's manifest. */
export function verifyIndexDigest(raw: unknown, resolved: string, pinned: string): void {
	if (!isImageIndex(raw)) {
		throw new Error("The agent-sandbox release tag names no multi-platform image index");
	}
	if (resolved !== pinned) {
		throw new Error(
			"The pinned agent-sandbox controller digest is not the index of its release tag",
		);
	}
}

export function verifyInstaller(installer: Uint8Array, expected: string): void {
	if (createHash("sha256").update(installer).digest("hex") !== expected) {
		throw new Error("The pinned k3s installer checksum does not match its release");
	}
}

/** GitHub requires a stable, distinct category for each SARIF subject in one workflow. */
export function sarifForCategory(value: unknown, category: string) {
	const sarif = asRecord(value, "SARIF");
	const runs = asArray(sarif.runs, "SARIF.runs");
	if (runs.length === 0) {
		throw new Error("The scanner produced no SARIF runs");
	}
	return {
		...sarif,
		runs: runs.map((entry, index) => ({
			...asRecord(entry, "SARIF run"),
			automationDetails: { id: `scheduled-${category}/${index}/` },
		})),
	};
}

async function scanSarif(args: string[], file: string, category: string) {
	await run("trivy", [
		...args,
		"--quiet",
		"--skip-db-update",
		"--scanners",
		"vuln",
		"--format",
		"sarif",
		"--output",
		file,
	]);
	await writeFile(
		file,
		JSON.stringify(sarifForCategory(parseJson(await readFile(file, "utf8")), category)),
	);
}

export function bundledSubjects(source: string): Subject[] {
	const lines = source.trim().split(/\r?\n/u);
	if (lines.length === 0 || lines.length > 64) {
		throw new Error("Invalid k3s image inventory");
	}
	return lines.map((reference) => {
		const match =
			/^(?<repository>docker\.io\/rancher\/(?<name>[a-z0-9.-]+)):[A-Za-z0-9._+-]+$/u.exec(
				reference,
			)?.groups;
		if (match?.repository === undefined || match.name === undefined) {
			throw new Error("Invalid k3s image reference");
		}
		return { image: `k3s-${match.name}`, reference, repository: match.repository };
	});
}

/** The images of each packaged k3s component that `disable` in k3s-config.yaml can turn off. */
const PACKAGED_COMPONENT_IMAGES: Record<string, readonly string[]> = {
	coredns: ["mirrored-coredns-coredns"],
	"local-storage": ["local-path-provisioner", "mirrored-library-busybox"],
	"metrics-server": ["mirrored-metrics-server"],
	servicelb: ["klipper-lb"],
	traefik: ["mirrored-library-traefik"],
};

/** The bundled images that the host runs: k3s-config.yaml disables the others, so they are never pulled. */
export function runningBundledSubjects(bundled: Subject[], config: string): Subject[] {
	const disable = asArray(asRecord(parse(config) as unknown, "k3s config").disable, "disable");
	const skipped = new Set(
		disable.flatMap((entry) => {
			const images = PACKAGED_COMPONENT_IMAGES[asString(entry, "disabled component")];
			if (images === undefined) {
				throw new Error("k3s-config.yaml disables a component that the rescan does not know");
			}
			return images;
		}),
	);
	return bundled.filter((subject) => !skipped.has(subject.repository.split("/").at(-1) ?? ""));
}

const RELEASE_ASSET_POLICY: ArtifactPolicy = { attempts: 4, delayMs: 5000 };

/** A release asset as text. A 5xx, 429 or network failure is tried again, four attempts in all, 5 s, 10 s and 15 s apart. */
export async function releaseText(
	url: string,
	policy: ArtifactPolicy = RELEASE_ASSET_POLICY,
): Promise<string> {
	try {
		const { bytes } = await requestArtifact(url, { accept: "*/*" }, policy);
		return new TextDecoder().decode(bytes);
	} catch (error) {
		throw new Error(`Platform asset download failed: ${artifactFailure(error)}`, { cause: error });
	}
}

/** Every rendered Pod image and controller image argument must be immutable. */
export function renderedSubjects(source: string): string[] {
	const references = new Set<string>();
	function remember(reference: string) {
		const match =
			/^(?<repository>[a-z0-9./-]+)(?::[A-Za-z0-9._+-]+)?@(?<digest>sha256:[a-f0-9]{64})$/u.exec(
				reference,
			)?.groups;
		if (match?.repository === undefined || match.digest === undefined) {
			throw new Error("The platform chart renders an image without an immutable digest");
		}
		references.add(`${match.repository}@${match.digest}`);
	}
	function visit(value: unknown): void {
		if (typeof value === "string") {
			const argument = /^--[\w-]*image=(?<image>\S+)$/u.exec(value)?.groups?.image;
			if (argument !== undefined) {
				remember(argument);
			}
		} else if (Array.isArray(value)) {
			for (const item of asArray(value, "rendered list")) {
				visit(item);
			}
		} else if (isRecord(value)) {
			for (const [key, child] of Object.entries(value)) {
				if (
					["containers", "initContainers", "ephemeralContainers"].includes(key) &&
					Array.isArray(child)
				) {
					for (const container of asArray(child, "containers")) {
						remember(asString(asRecord(container, "container").image, "container.image"));
					}
				}
				visit(child);
			}
		}
	}
	for (const document of parseAllDocuments(source)) {
		visit(document.toJS() as unknown);
	}
	return [...references];
}

/** The index that a tag names now and its digest. A registry that keeps refusing a read fails the check. */
export async function readTaggedIndex(
	tagged: string,
	readRaw?: (reference: string) => Promise<string>,
	readDigest: (reference: string) => Promise<string> = async (reference) =>
		manifestDigest(reference, AbortSignal.timeout(120_000)),
	wait?: (milliseconds: number) => Promise<unknown>,
): Promise<{ index: unknown; digest: string }> {
	return {
		index: await readImageIndex(tagged, readRaw, wait),
		digest: await retryRegistryRead(tagged, async () => readDigest(tagged), wait),
	};
}

/** Network proof used only for platform-pin pull requests and scheduled rescans. */
export async function checkPlatformPins(
	source: string,
	agentSandbox: string,
	containerd: string,
): Promise<void> {
	verifyGvisorSums(
		await releaseText(
			`https://github.com/google/gvisor/releases/download/release-${gvisorPin(containerd).release}/SHA512SUMS`,
		),
		containerd,
	);
	const { version, subject: controller } = agentSandboxPin(agentSandbox);
	const tagged = `${controller.repository}:${version}`;
	const { index, digest } = await readTaggedIndex(tagged);
	verifyIndexDigest(index, digest, controller.reference.split("@")[1] ?? "");
	verifyAgentSandbox(
		Buffer.from(
			await releaseText(
				`https://github.com/kubernetes-sigs/agent-sandbox/releases/download/${encodeURIComponent(version)}/sandbox-with-extensions.yaml`,
			),
		),
		agentSandbox,
	);
	const pins = platformPins(source);
	verifyInstaller(
		Buffer.from(
			await releaseText(
				`https://raw.githubusercontent.com/k3s-io/k3s/${encodeURIComponent(pins.version)}/install.sh`,
			),
		),
		pins.installerSha256,
	);
	const directory = await mkdtemp(path.join(tmpdir(), "platform-pins-"));
	try {
		const rendered: string[] = [];
		for (const document of parseAllDocuments(source)) {
			const chart = asRecord(document.toJS() as unknown, "HelmChart");
			const spec = asRecord(chart.spec, "HelmChart.spec");
			const name = asString(spec.chart, "chart name");
			const file = path.join(directory, "values.yaml");
			await writeFile(file, asString(spec.valuesContent, "chart values"));
			const text = await output(
				"helm",
				[
					"template",
					name,
					name,
					"--repo",
					asString(spec.repo, "chart repo"),
					"--version",
					asString(spec.version, "chart version"),
					"--values",
					file,
				],
				{
					env: {
						HELM_REPOSITORY_CONFIG: path.join(directory, "repositories.yaml"),
						HELM_REPOSITORY_CACHE: path.join(directory, "repository"),
					},
					signal: AbortSignal.timeout(120_000),
				},
			);
			rendered.push(...renderedSubjects(text));
		}
		const expected = pins.subjects
			.filter((subject) => subject.image !== "k3s")
			.map((subject) => subject.reference);
		const actual = new Set(rendered);
		if (actual.size !== expected.length || expected.some((reference) => !actual.has(reference))) {
			throw new Error("The platform charts and rescan must select the same immutable images");
		}
	} finally {
		await rm(directory, { recursive: true, force: true });
	}
}

/** The images that a host runs from the platform pins on disk, after checking the pins against their releases. */
export async function verifiedPlatformSubjects(): Promise<Subject[]> {
	const source = await readFile("deploy/platform/k3s-platform.yaml", "utf8");
	const agentSandbox = await readFile("deploy/platform/k3s-agent-sandbox.yaml", "utf8");
	const containerd = await readFile("deploy/platform/k3s-containerd.toml.tmpl", "utf8");
	await checkPlatformPins(source, agentSandbox, containerd);
	const pins = platformPins(source);
	// The complete upstream list less the add-ons that the host disables. A config change that turns one on scans it again.
	const bundled = runningBundledSubjects(
		bundledSubjects(
			await releaseText(
				`https://github.com/k3s-io/k3s/releases/download/${encodeURIComponent(pins.version)}/k3s-images.txt`,
			),
		),
		await readFile("deploy/platform/k3s-config.yaml", "utf8"),
	);
	return [...pins.subjects, agentSandboxPin(agentSandbox).subject, ...bundled];
}

/** The directory of the policy reports of one platform. */
export const policyDirectory = (platform: string) =>
	path.join("tmp/platform-policy", platform.replace("/", "-"));

/**
 * The scans that could not run, each with its own error, or `undefined`. The message is what an issue and a
 * person read first, so it names the cause, not only the image.
 */
export function unavailableScans(outcomes: readonly ScanOutcome[]): string | undefined {
	const failed = outcomes.flatMap((outcome) =>
		outcome.error === undefined ? [] : [`${outcome.image} (${outcome.platform}): ${outcome.error}`],
	);
	return failed.length === 0 ? undefined : `Platform scans unavailable: ${failed.join("; ")}`;
}

/**
 * The release vulnerability policy on both platforms of every platform image. The one-host installer
 * ships these images, so a fixable HIGH or CRITICAL passes only through a named exception
 * (scripts/write-platform-exceptions.ts).
 */
async function enforcePlatformPolicy(subjects: readonly Subject[]): Promise<void> {
	const outcomes: ScanOutcome[] = [];
	for (const platform of PLATFORMS) {
		outcomes.push(
			...(await scanAll(subjects, policyDirectory(platform), {
				platform,
				annotate: true,
				continueOnError: true,
			})),
		);
	}
	const unavailable = unavailableScans(outcomes);
	if (unavailable !== undefined) {
		throw new Error(unavailable);
	}
	const refused = outcomes
		.filter((outcome) => !outcome.passed)
		.map((outcome) => `${outcome.image} (${outcome.platform})`);
	if (refused.length > 0) {
		throw new Error(
			`Platform images do not satisfy the vulnerability policy: ${refused.join(", ")}`,
		);
	}
}

/**
 * The platform subjects as the release evidence reads them: only image, repository and reference. The evidence job
 * runs with no installed packages, so a job with an install writes this plan and hands it over by artifact and sha256.
 * Registry resolution and the per-platform binding stay in the evidence job.
 */
export function platformPlan(subjects: readonly Subject[]): {
	schemaVersion: 1;
	subjects: { image: string; repository: string; reference: string }[];
} {
	return {
		schemaVersion: 1,
		subjects: subjects.map(({ image, repository, reference }) => ({
			image,
			repository,
			reference,
		})),
	};
}

if (import.meta.main) {
	const mode = process.argv[2];
	if (mode === "--plan") {
		const file = process.argv[3];
		if (file === undefined || file === "") {
			throw new Error("Usage: scan-platform-images.ts --plan <file>");
		}
		await writeFile(
			file,
			`${JSON.stringify(platformPlan(await verifiedPlatformSubjects()), null, 2)}\n`,
		);
		process.exit(0);
	}
	if (mode !== undefined && mode !== "--check-pins" && mode !== "--policy") {
		throw new Error("Usage: scan-platform-images.ts [--check-pins | --policy | --plan <file>]");
	}
	if (mode === "--policy") {
		// Clear both platforms before any acquisition can fail and leave an old scan behind.
		for (const platform of PLATFORMS) {
			await rm(policyDirectory(platform), { recursive: true, force: true });
		}
	}
	const subjects = await verifiedPlatformSubjects();
	if (mode === "--check-pins") {
		process.exit(0);
	}
	if (mode === "--policy") {
		await enforcePlatformPolicy(subjects);
		process.exit(0);
	}
	// One SARIF upload has at most 20 runs. Each architecture has its own upload, plus dependencies on amd64.
	if (subjects.length >= 20) {
		throw new Error("The platform inventory exceeds one SARIF upload per architecture");
	}
	const failures: string[] = [];
	for (const platform of PLATFORMS) {
		const directory = path.join("tmp/platform-rescan", platform.replace("/", "-"));
		await mkdir(directory, { recursive: true });
		if (platform === "linux/amd64") {
			try {
				await scanSarif(
					[
						"fs",
						".",
						"--skip-dirs",
						"**/node_modules",
						"--skip-dirs",
						".git",
						"--skip-dirs",
						"tmp",
					],
					path.join(directory, "dependencies.sarif"),
					"dependencies",
				);
			} catch {
				failures.push("dependency locks");
			}
		}
		for (const subject of subjects) {
			const category = `${subject.image}-${platform.replace("/", "-")}`;
			try {
				const digest = await resolvePlatformDigest(subject.reference, platform);
				await scanSarif(
					["image", `${subject.repository}@${digest}`],
					path.join(directory, `${category}.sarif`),
					category,
				);
			} catch {
				failures.push(category);
			}
		}
	}
	if (failures.length > 0) {
		throw new Error(`Scans unavailable: ${failures.join(", ")}`);
	}
	await enforcePlatformPolicy(subjects);
}
