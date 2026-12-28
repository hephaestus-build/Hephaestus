/**
 * Release publication and preflight share this generator so they verify the same evidence contract.
 * docs/contributor/release-management.mdx owns the bundle and its release-only signature checks.
 */
import { copyFile, mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";

import {
	assertBundledNpmInventory,
	assertBundledNpmScan,
	SERVER_WEB_APP_BUNDLE,
} from "./check-release-sbom.ts";
import {
	advisoryFile,
	componentAdvisories,
	fetchGoAdvisory,
} from "./check-release-vulnerabilities.ts";
import { isSet } from "./lib/env.ts";
import {
	isImageIndex,
	manifestDigest,
	selectPlatformDigest,
	type Subject as ScanSubject,
} from "./lib/image-scan.ts";
import { asArray, asRecord, asString, readJsonFile } from "./lib/json.ts";
import { scanJvmRuntime } from "./lib/jvm-runtime.ts";
import { output, run } from "./lib/process.ts";
import { readImageIndex, retryRegistryRead } from "./lib/registry.ts";
import { SYFT_CONFIG, syftImageArguments } from "./lib/syft.ts";
import {
	extractWebApp,
	RUNNER_JAR,
	webAppSyftArguments,
	webAppTrivyArguments,
	WEB_APP_IMAGE,
	WEB_APP_STEM,
} from "./lib/web-app-scan.ts";
import { captureReleaseSourceSbom } from "./release-source-sbom.ts";
import { parseResolvedImages, type ResolvedImage } from "./resolve-release-images.ts";
import { planUpstreamSubjects } from "./scan-upstream-images.ts";
import { PLATFORM_INVENTORY, type Subject } from "./verify-release-evidence.ts";

/**
 * The platforms every release image is evidenced on, in the order the manifest must list them.
 * `validateManifest` rejects any other order, so the generator and the gate share this constant
 * rather than each spelling the pair out.
 */
export const PLATFORMS = ["linux/amd64", "linux/arm64"] as const;

export type Platform = (typeof PLATFORMS)[number];

/** One image the release ships, resolved to the multi-architecture index that carries it. */
export interface EvidenceImage {
	readonly image: string;
	readonly indexDigest: string;
	readonly provenance: Subject["provenance"];
	readonly repository: string;
}

/** One installer platform image, as `platform-images.json` records it. */
export interface PlatformImage {
	readonly image: string;
	readonly indexDigest: string;
	readonly repository: string;
	/** The tag a k3s-bundled image was resolved from, so a reviewer sees what the run resolved. */
	readonly tag?: string;
}

export interface ManifestMetadata {
	readonly commit: string;
	readonly durationSeconds: number;
	readonly generatedAt: string;
	readonly release: string;
}

export interface EvidenceManifest extends ManifestMetadata {
	readonly schemaVersion: 1;
	readonly bundledNpmSbom: 2;
	readonly platformEvidence: 1;
	readonly sourceSbom: 1;
	readonly subjects: readonly Subject[];
	readonly platformSubjects: readonly Subject[];
}

const DIGEST = /^sha256:[a-f0-9]{64}$/u;

/**
 * Every image the bundle must cover: the first-party half as the resolver read it out of the
 * registry, then the upstream half as `security/release-images.json` pins it. Both halves come from
 * the planners the pre-release scans already use, so no third definition of "what the release ships"
 * exists to drift.
 */
export function planEvidenceImages(
	firstParty: readonly ResolvedImage[],
	inventory: unknown,
): EvidenceImage[] {
	return [
		...firstParty.map((image) => ({ ...image, provenance: "first-party" as const })),
		...planUpstreamSubjects(inventory).map(({ image, indexDigest, repository }) => ({
			image,
			indexDigest,
			provenance: "upstream" as const,
			repository,
		})),
	];
}

/** Each image expanded into its per-platform subjects, in the manifest's canonical order. */
export function planEvidenceSubjects(
	images: readonly EvidenceImage[],
	platformDigest: (image: EvidenceImage, platform: Platform) => string,
): Subject[] {
	return images.flatMap((image) =>
		PLATFORMS.map((platform) => {
			const digest = platformDigest(image, platform);
			if (!DIGEST.test(digest)) {
				throw new Error(`${image.image} ${platform} digest is malformed: ${digest || "<empty>"}`);
			}
			return {
				digest,
				image: image.image,
				indexDigest: image.indexDigest,
				platform,
				provenance: image.provenance,
				repository: image.repository,
			};
		}),
	);
}

/**
 * The manifest as it is written to disk, signed over and published as a release asset. The key order
 * is the published one — what the document names, then when it was made, then what it covers — and
 * is kept deliberately, because a released manifest is read by people as well as by the verifier.
 */
export function buildManifest(
	subjects: readonly Subject[],
	metadata: ManifestMetadata,
	platformSubjects: readonly Subject[],
): EvidenceManifest {
	return {
		schemaVersion: 1,
		release: metadata.release,
		commit: metadata.commit,
		sourceSbom: 1,
		generatedAt: metadata.generatedAt,
		durationSeconds: metadata.durationSeconds,
		bundledNpmSbom: 2,
		platformEvidence: 1,
		subjects,
		platformSubjects,
	};
}

/**
 * The installer's platform images that the chart images do not already cover: an image whose index digest
 * a chart image has is evidenced once, under the chart.
 */
export function planPlatformImages(
	platform: readonly PlatformImage[],
	chart: readonly EvidenceImage[],
): PlatformImage[] {
	const covered = new Set(chart.map(({ indexDigest }) => indexDigest));
	const names = new Set(chart.map(({ image }) => image));
	return platform.filter(({ image, indexDigest }) => {
		if (covered.has(indexDigest)) {
			return false;
		}
		if (names.has(image)) {
			throw new Error(`${image} names both a chart image and a different platform image`);
		}
		return true;
	});
}

/**
 * The platform plan that `scan-platform-images.ts --plan` wrote in a job with an install: this job loads no package,
 * so it reads the plan, not the YAML pins. An empty plan, or one without the k3s subjects, is refused.
 */
export function readPlatformPlan(value: unknown): ScanSubject[] {
	const plan = asRecord(value, "platform plan");
	if (plan.schemaVersion !== 1) {
		throw new Error("platform plan must use schema version 1");
	}
	const subjects = asArray(plan.subjects, "platform plan subjects").map((item, index) => {
		const subject = asRecord(item, `platform plan subject ${index}`);
		const image = asString(subject.image, `platform plan subject ${index} image`);
		const repository = asString(subject.repository, `platform plan subject ${index} repository`);
		const reference = asString(subject.reference, `platform plan subject ${index} reference`);
		if (
			!/^[a-z0-9][a-z0-9-]*$/u.test(image) ||
			!/^[a-z0-9./-]+$/u.test(repository) ||
			!(reference.startsWith(`${repository}@sha256:`) || reference.startsWith(`${repository}:`))
		) {
			throw new Error(`platform plan subject ${index} is malformed`);
		}
		return { image, reference, repository };
	});
	if (!subjects.some(({ image }) => image === "k3s" || image.startsWith("k3s-"))) {
		throw new Error("the platform plan is empty or has no k3s subjects");
	}
	if (new Set(subjects.map(({ image }) => image)).size !== subjects.length) {
		throw new Error("the platform plan names an image twice");
	}
	return subjects;
}

/** Each platform subject bound to its index digest; a k3s-bundled image is resolved from its tag. */
async function resolvePlatformImages(subjects: readonly ScanSubject[]): Promise<PlatformImage[]> {
	const images: PlatformImage[] = [];
	for (const subject of subjects) {
		const pinned = /@(?<digest>sha256:[a-f0-9]{64})$/u.exec(subject.reference)?.groups?.digest;
		if (pinned !== undefined) {
			images.push({ image: subject.image, indexDigest: pinned, repository: subject.repository });
			continue;
		}
		const tag = subject.reference.slice(subject.repository.length + 1);
		const indexDigest = await retryRegistryRead(subject.reference, async () =>
			manifestDigest(subject.reference, AbortSignal.timeout(120_000)),
		);
		if (!DIGEST.test(indexDigest)) {
			throw new Error(`${subject.reference} resolved to no index digest`);
		}
		images.push({ image: subject.image, indexDigest, repository: subject.repository, tag });
	}
	return images;
}

/** `webapp-linux-amd64`, the stem every evidence document for one subject is named by. */
export function evidenceStem(subject: Pick<Subject, "image" | "platform">): string {
	return `${subject.image}-${subject.platform.replaceAll("/", "-")}`;
}

async function resolvePlatformDigests(
	images: readonly EvidenceImage[],
): Promise<Map<string, string>> {
	const digests = new Map<string, string>();
	for (const image of images) {
		const reference = `${image.repository}@${image.indexDigest}`;
		const index = await readImageIndex(reference);
		// Every release subject is a multi-platform index. `image-scan.ts` tolerates a single manifest
		// because it is handed references that may be one; here a single manifest means the image was
		// not built for both architectures, which blocks a release rather than licensing a fallback to
		// the index digest — Trivy resolves such a reference against the host it runs on, so the scan
		// would quietly be `linux/amd64` while being filed as this platform's evidence.
		if (!isImageIndex(index)) {
			throw new Error(`${reference} is a single manifest, not a multi-platform index`);
		}
		for (const platform of PLATFORMS) {
			const digest = selectPlatformDigest(index, platform);
			if (digest === undefined) {
				throw new Error(`${reference} publishes no ${platform} manifest`);
			}
			digests.set(`${image.image}\0${platform}`, digest);
		}
	}
	return digests;
}

const CAPTURE_CONCURRENCY = 3;

export async function captureSubjects(
	subjects: readonly Subject[],
	capture: (subject: Subject) => Promise<void>,
): Promise<void> {
	let next = 0;
	const failures = new Map<number, Error>();
	await Promise.all(
		Array.from({ length: Math.min(CAPTURE_CONCURRENCY, subjects.length) }, async () => {
			while (failures.size === 0) {
				const index = next;
				next += 1;
				const subject = subjects[index];
				if (subject === undefined) {
					return;
				}
				try {
					await capture(subject);
				} catch (error) {
					failures.set(
						index,
						new Error(`${evidenceStem(subject)}: ${String(error)}`, { cause: error }),
					);
				}
			}
		}),
	);
	if (failures.size > 0) {
		const errors = [...failures.entries()].toSorted(([left], [right]) => left - right);
		throw new AggregateError(
			errors.map(([, error]) => error),
			"Release evidence capture failed",
		);
	}
}

/**
 * The web app inside the server image's jar, which no image scan can see (`lib/web-app-scan.ts`, ADR 0100): its npm
 * inventory and its vulnerability scan, from the same image digest.
 */
async function captureWebApp(
	subject: Subject,
	reference: string,
	stem: string,
	scan: (tool: string, args: string[], cwd: string) => Promise<void>,
	wait?: (milliseconds: number) => Promise<unknown>,
): Promise<void> {
	const directory = await mkdtemp(path.join(tmpdir(), "web-app-"));
	// The scans run in the scratch directory, so the reports name the image the web app came from.
	const web = path.resolve(`${stem}.${WEB_APP_STEM}`);
	try {
		const webApp = await extractWebApp(reference, subject.platform, directory, wait);
		if (webApp === undefined) {
			throw new Error(`${reference} carries no web app in ${RUNNER_JAR}`);
		}
		await scan(
			"syft",
			[
				...webAppSyftArguments(webApp, SYFT_CONFIG),
				"-o",
				`syft-json=${web}.syft.json`,
				"-o",
				`spdx-json=${web}.spdx.json`,
				"-o",
				`cyclonedx-json=${web}.cdx.json`,
			],
			directory,
		);
		const inventory = await readJsonFile(`${web}.syft.json`);
		assertBundledNpmInventory(inventory, SERVER_WEB_APP_BUNDLE);
		await scan(
			"trivy",
			webAppTrivyArguments(webApp, `${web}.trivy.json`, [
				"--skip-db-update",
				"--skip-java-db-update",
				"--cache-backend",
				"memory",
				"--scanners",
				"vuln,license",
				"--list-all-pkgs",
			]),
			directory,
		);
		assertBundledNpmScan(inventory, await readJsonFile(`${web}.trivy.json`), SERVER_WEB_APP_BUNDLE);
	} finally {
		await rm(directory, { recursive: true, force: true });
	}
}

export async function captureSubject(
	subject: Subject,
	directory: string,
	wait?: (milliseconds: number) => Promise<unknown>,
): Promise<void> {
	const reference = `${subject.repository}@${subject.digest}`;
	const stem = path.join(directory, evidenceStem(subject));
	const timings: { tool: string; durationSeconds: number; success: boolean }[] = [];
	const timed = async (tool: string, work: () => Promise<unknown>): Promise<void> => {
		const startedAt = performance.now();
		let success = false;
		try {
			await work();
			success = true;
		} finally {
			const durationSeconds = Math.round((performance.now() - startedAt) / 10) / 100;
			timings.push({ tool, durationSeconds, success });
			console.info(
				`${evidenceStem(subject)}: ${tool} ${success ? "completed" : "failed"} in ${durationSeconds}s`,
			);
		}
	};
	const scan = async (tool: string, args: string[], cwd: string): Promise<void> =>
		timed(tool, async () => run(tool, args, { cwd }));
	// The scanner reads the image from its registry. Each attempt is a new process that keeps no layer of the last one
	// and writes its reports anew.
	const scanImage = async (tool: string, args: string[]): Promise<void> =>
		timed(tool, async () =>
			retryRegistryRead(`${tool} ${evidenceStem(subject)}`, async () => output(tool, args), wait),
		);
	try {
		// Every default package cataloguer, plus the file digests component-bound exceptions read.
		await scanImage("syft", [
			...syftImageArguments(reference, subject.platform),
			"-o",
			`syft-json=${stem}.syft.json`,
			"-o",
			`spdx-json=${stem}.spdx.json`,
			"-o",
			`cyclonedx-json=${stem}.cdx.json`,
		]);
		await scanImage("trivy", [
			"image",
			// Trivy would first report "not found" for each local image store, which hides why the registry refused.
			"--image-src",
			"remote",
			"--skip-db-update",
			"--skip-java-db-update",
			"--cache-backend",
			"memory",
			"--scanners",
			"vuln,license",
			"--list-all-pkgs",
			"--format",
			"json",
			"--output",
			`${stem}.trivy.json`,
			reference,
		]);
		// The same JVM findings the build gate added, so the archived report is what the policy judged.
		await timed("jvm-runtime", async () =>
			scanJvmRuntime({
				image: subject.image,
				platform: subject.platform,
				reference,
				report: `${stem}.trivy.json`,
				pinned: subject.provenance === "first-party",
				wait,
			}),
		);
		if (subject.image === WEB_APP_IMAGE) {
			await captureWebApp(subject, reference, stem, scan, wait);
		}
		// Both evidence consumers receive the same digest-bound scan, in the bundle's report paths.
		await copyFile(`${stem}.trivy.json`, `${stem}.license.json`);
	} finally {
		try {
			await writeFile(`${stem}.timings.json`, `${JSON.stringify({ subject, timings }, null, 2)}\n`);
		} catch (error) {
			console.warn(
				`Could not save advisory timings for ${evidenceStem(subject)}: ${String(error)}`,
			);
		}
	}
}

/**
 * The scanner builds the bundle was produced by, recorded so a finding can be attributed to a
 * scanner version rather than argued about.
 */
export async function toolVersions(): Promise<Record<string, string>> {
	return {
		syft: await toolVersion("syft", ["version", "-o", "json"], "version"),
		trivy: await toolVersion("trivy", ["version", "--format", "json"], "Version"),
		cosign: await toolVersion("cosign", ["version", "--json"], "gitVersion"),
	};
}

async function toolVersion(command: string, args: string[], field: string): Promise<string> {
	const version: unknown = JSON.parse(await output(command, args));
	return asString(asRecord(version, `${command} version`)[field], field);
}

export async function generateReleaseEvidence(options: {
	commit: string;
	digestsPath: string;
	directory: string;
	platformPlanPath: string;
	release: string;
}): Promise<EvidenceManifest> {
	const startedAt = Date.now();
	const { commit, digestsPath, directory, platformPlanPath, release } = options;
	await mkdir(directory, { recursive: true });
	await captureReleaseSourceSbom(directory, commit, release);
	await writeFile(
		path.join(directory, "tool-versions.json"),
		`${JSON.stringify(await toolVersions(), null, 2)}\n`,
	);
	const inventoryPath = "security/release-images.json";
	const images = planEvidenceImages(
		parseResolvedImages(await readFile(digestsPath, "utf8")),
		await readJsonFile(inventoryPath),
	);
	// The installer's platform images, judged in this run with the same vulnerability database as the chart
	// images: an earlier CI verdict does not count at release (docs/contributor/vulnerability-remediation.mdx).
	const platformImages = planPlatformImages(
		await resolvePlatformImages(readPlatformPlan(await readJsonFile(platformPlanPath))),
		images,
	);
	const platformEvidenceImages = platformImages.map(({ image, indexDigest, repository }) => ({
		image,
		indexDigest,
		provenance: "platform" as const,
		repository,
	}));
	const digests = await resolvePlatformDigests([...images, ...platformEvidenceImages]);
	const digestOf = (image: EvidenceImage, platform: Platform) =>
		digests.get(`${image.image}\0${platform}`) ?? "";
	const subjects = planEvidenceSubjects(images, digestOf);
	const platformSubjects = planEvidenceSubjects(platformEvidenceImages, digestOf);
	await captureSubjects([...subjects, ...platformSubjects], async (subject) =>
		captureSubject(subject, directory),
	);
	const manifest = buildManifest(
		subjects,
		{
			commit,
			durationSeconds: Math.round((Date.now() - startedAt) / 1000),
			generatedAt: new Date().toISOString().replace(/\.\d{3}Z$/u, "Z"),
			release,
		},
		platformSubjects,
	);
	await writeFile(
		path.join(directory, PLATFORM_INVENTORY),
		`${JSON.stringify({ schemaVersion: 1, images: platformImages }, null, 2)}\n`,
	);
	await writeFile(path.join(directory, "manifest.json"), `${JSON.stringify(manifest, null, 2)}\n`);
	// The policy and the inventory the bundle was judged against travel with it: an evidence bundle
	// that cannot be re-evaluated is a claim, not evidence.
	await copyFile(
		"security/vulnerability-policy.json",
		path.join(directory, "vulnerability-policy.json"),
	);
	await copyFile(inventoryPath, path.join(directory, "release-images.json"));
	// Each official Go advisory a component-bound exception names is fetched once for the whole release
	// and archived, so every subject is judged against the same bytes the bundle keeps.
	for (const id of componentAdvisories(await readJsonFile("security/vulnerability-policy.json"))) {
		await writeFile(path.join(directory, advisoryFile(id)), await fetchGoAdvisory(id));
	}
	return manifest;
}

const USAGE =
	"usage: generate-release-evidence <directory> --release <tag> --commit <sha> --digests <tsv> --platform-subjects <plan>";

if (import.meta.main) {
	const [directory, ...rest] = process.argv.slice(2);
	const flags = new Map<string, string>();
	for (let index = 0; index < rest.length; index += 2) {
		const flag = rest[index];
		const value = rest[index + 1];
		if (flag === undefined || value === undefined || !flag.startsWith("--")) {
			throw new Error(USAGE);
		}
		flags.set(flag.slice(2), value);
	}
	const release = flags.get("release");
	const commit = flags.get("commit");
	const digestsPath = flags.get("digests");
	const platformPlanPath = flags.get("platform-subjects");
	if (
		!isSet(directory) ||
		!isSet(release) ||
		!isSet(commit) ||
		!isSet(digestsPath) ||
		!isSet(platformPlanPath)
	) {
		throw new Error(USAGE);
	}
	const manifest = await generateReleaseEvidence({
		commit,
		digestsPath,
		directory,
		platformPlanPath,
		release,
	});
	process.stdout.write(
		`Evidenced ${manifest.subjects.length} subjects for ${release} in ${manifest.durationSeconds}s\n`,
	);
}
