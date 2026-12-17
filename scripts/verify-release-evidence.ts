import { spawnSync } from "node:child_process";
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import path from "node:path";
import { isDeepStrictEqual } from "node:util";

import {
	assertBundledNpmInventory,
	assertBundledNpmScan,
	assertDirectoryFormatsCover,
	SERVER_WEB_APP_BUNDLE,
	WEBAPP_IMAGE_BUNDLE,
	componentEvidence,
	validateReleaseSbom,
} from "./check-release-sbom.ts";
import {
	advisoryFile,
	componentAdvisories,
	evaluate,
	exactUtcTime,
	needsComponentEvidence,
	validatedTrivyReport,
} from "./check-release-vulnerabilities.ts";
import { isCommit } from "./commit-image-lock.ts";
import { asString, readJsonFileSync } from "./lib/json.ts";
import { CAPTURE_LIMIT_BYTES, output } from "./lib/process.ts";
import { retryRegistryRead } from "./lib/registry.ts";
import {
	releaseAtLeast,
	releaseCertificateIdentity,
	releaseIdentityFor,
	releaseOwner,
	releaseRepository,
} from "./lib/release-identities.ts";
import { sbomInventoryVersion } from "./lib/release-sbom-contract.ts";
import { compareVersions, parseVersion, type Version } from "./lib/release-version.ts";
import { webAppArtifact, WEB_APP_IMAGE, WEB_APP_STEM } from "./lib/web-app-scan.ts";
import { assertOwnedCoverage } from "./owned-code-sbom.ts";
import { scanOwnedSource } from "./owned-source-sbom.ts";
import { isRelease } from "./release-image-lock.ts";
import { SOURCE_SBOM_FORMATS, validateReleaseSourceBundle } from "./release-source-sbom.ts";

/** One platform of one image, as the manifest records it. `generate-release-evidence.ts` emits
 * these and this file is the only thing that decides whether they are acceptable. */
export interface Subject {
	digest: string;
	image: string;
	indexDigest: string;
	platform: "linux/amd64" | "linux/arm64";
	provenance: "first-party" | "upstream" | "platform";
	repository: string;
}

interface Manifest {
	schemaVersion: 1;
	subjects: Subject[];
	/** The installer's platform images, when the manifest declares `platformEvidence`; empty otherwise. */
	platformSubjects: Subject[];
}
type JsonObject = Record<string, unknown>;
interface ExpectedImage {
	indexDigest?: string;
	provenance: Subject["provenance"];
	repository: string;
}
/** The platform image inventory a bundle carries when its manifest declares `platformEvidence`. */
export const PLATFORM_INVENTORY = "platform-images.json";
/** This release must include the checksum signature before its version is published. */
export function requiresSignedEvidence(release: string): boolean {
	return releaseAtLeast(release, "v0.86.2");
}

/** The first release whose evidence carries the installer's platform images. */
const FIRST_PLATFORM_EVIDENCE = { major: 1, minor: 0, patch: 0, rc: 29 } satisfies Version;

/** This release must declare its platform images: evidence that does not is changed, not historical. */
export function requiresPlatformEvidence(release: string): boolean {
	const version = parseVersion(release.replace(/^v/u, ""));
	return version !== undefined && compareVersions(version, FIRST_PLATFORM_EVIDENCE) >= 0;
}

/** Enforce the inventory and scan that the signed manifest requires. */
export function validateImageBundleInventory(
	syft: unknown,
	trivy: unknown,
	image: string,
	version: number,
): void {
	if (image === "webapp" && version === 1) {
		assertBundledNpmInventory(syft, WEBAPP_IMAGE_BUNDLE);
		assertBundledNpmScan(syft, trivy, WEBAPP_IMAGE_BUNDLE);
	}
}

/**
 * From `bundledNpmSbom: 2`, the server subject carries the web app's own inventory and scan, which no image scan sees
 * (ADR 0100). They must name the packages that every build bundles.
 */
export function validateWebAppInventory(syft: unknown, trivy: unknown): void {
	assertBundledNpmInventory(syft, SERVER_WEB_APP_BUNDLE);
	assertBundledNpmScan(syft, trivy, SERVER_WEB_APP_BUNDLE);
}

/**
 * The web app documents of a server subject, checked and judged. Its findings are the server image's findings: the same
 * image and digest under the same policy. No component exception applies to them, so they need no component evidence.
 */
function judgeWebApp(
	prefix: string,
	subject: Subject,
	carriesWebApp: boolean,
	policy: unknown,
	evaluatedAt: Date,
	historical: boolean,
): ReturnType<typeof evaluate> | undefined {
	if (!carriesWebApp) {
		return undefined;
	}
	const trivy = readJsonFileSync(`${prefix}.${WEB_APP_STEM}.trivy.json`);
	const syft = readJsonFileSync(`${prefix}.${WEB_APP_STEM}.syft.json`);
	const artifact = webAppArtifact(`${subject.repository}@${subject.digest}`);
	validateWebAppInventory(syft, trivy);
	assertDirectoryFormatsCover(
		syft,
		readJsonFileSync(`${prefix}.${WEB_APP_STEM}.spdx.json`),
		readJsonFileSync(`${prefix}.${WEB_APP_STEM}.cdx.json`),
	);
	// The scan ran with the license scanner too, so the report is the web app's license report.
	validateLicenseReport(trivy, artifact);
	return evaluate(
		subject.image,
		trivy,
		policy,
		evaluatedAt,
		{
			digest: subject.digest,
			platform: subject.platform,
			reference: artifact,
		},
		{ historical, advisories: new Map(), evidence: undefined },
	);
}

/** The web app documents of a server subject, by the file kind that the checksums cover. */
const WEB_APP_KINDS = ["syft", "spdx", "cdx", "trivy"] as const;

/** The evidence files of one subject that the signed checksums must cover. */
function subjectEvidenceFiles(subject: Subject, carriesWebApp: boolean): string[] {
	const stem = `${subject.image}-${subject.platform.replace("/", "-")}`;
	return [
		...["syft", "spdx", "cdx", "license", "trivy", "sbom-validation", "policy"].map(
			(kind) => `${stem}.${kind}.json`,
		),
		...(carriesWebApp ? WEB_APP_KINDS.map((kind) => `${stem}.${WEB_APP_STEM}.${kind}.json`) : []),
	];
}

type VerificationMode = "verify" | "verify-signatures" | "write-validation" | "verify-capture";

const digestPattern = /^sha256:[a-f0-9]{64}$/u;
const imagePattern = /^[a-z0-9-]+$/u;

function record(value: unknown): value is JsonObject {
	return typeof value === "object" && value !== null && !Array.isArray(value);
}

function serialized(value: unknown): string {
	return `${JSON.stringify(value, null, 2)}\n`;
}

function persistOrVerify(file: string, value: unknown, writeValidation: boolean): void {
	if (writeValidation) {
		writeFileSync(file, serialized(value));
		return;
	}
	if (readFileSync(file, "utf8") !== serialized(value)) {
		throw new Error(`${file} changed when re-derived`);
	}
}

export function validateLicenseReport(value: unknown, reference: string): void {
	if (!record(value) || value.ArtifactName !== reference) {
		throw new Error(`license report is not bound to ${reference}`);
	}
	// The license report is the vulnerability scan's own report, so it is complete in the same way.
	validatedTrivyReport(value);
}

export function indexContainsSubject(value: unknown, subject: Subject): boolean {
	if (!record(value) || !Array.isArray(value.manifests)) {
		throw new Error("OCI index is malformed");
	}
	const architecture = subject.platform.slice("linux/".length);
	return value.manifests.some((entry) => {
		if (!record(entry) || !record(entry.platform)) {
			return false;
		}
		return (
			entry.digest === subject.digest &&
			entry.platform.os === "linux" &&
			entry.platform.architecture === architecture
		);
	});
}

/**
 * Cosign writes its verification banner to stderr and its result to stdout as a *stream* of JSON
 * documents rather than as one document. `verify-attestation` prints one DSSE envelope per verified
 * attestation, newline-delimited and unwrapped, so a subject carrying a single SBOM attestation
 * yields a bare object — reading that as an array is what failed the v0.75.0 release. `verify`
 * prints an array of claims instead. Cosign documents neither framing, so read all three shapes: a
 * cosign upgrade that reframes its output must not be able to fail a release.
 */
function parseCosignDocuments(stdout: string): unknown[] {
	const text = stdout.trim();
	// A pretty-printed document spans lines and a stream of documents does not, so neither framing
	// can be told from the text alone — parse it whole, then per line. The fallback throws on its
	// own failure, so a capture that is genuinely unreadable still stops the release.
	let documents: unknown[];
	try {
		documents = [JSON.parse(text) as unknown];
	} catch {
		documents = text
			.split("\n")
			.filter((line) => line.trim())
			.map((line) => JSON.parse(line) as unknown);
	}
	const [only] = documents;
	const result = documents.length === 1 && Array.isArray(only) ? only : documents;
	if (result.length === 0) {
		throw new Error("cosign verified nothing: it wrote no result");
	}
	return result;
}

/**
 * The in-toto statement one DSSE envelope carries. Cosign prints only envelopes it has already
 * verified cryptographically, so one it prints that cannot be decoded is a broken capture rather
 * than a failed attestation, and stops the release instead of being skipped past.
 */
function attestedStatement(envelope: unknown): JsonObject {
	if (!record(envelope) || typeof envelope.payload !== "string") {
		throw new Error("cosign attestation is not a DSSE envelope");
	}
	const statement: unknown = JSON.parse(Buffer.from(envelope.payload, "base64").toString("utf8"));
	if (!record(statement)) {
		throw new Error("cosign attestation payload is not an in-toto statement");
	}
	return statement;
}

/**
 * Whether the attestations cosign verified for one subject carry exactly the SBOM this release
 * recorded. `cosign attest --type spdxjson` stores the predicate file verbatim — the predicate
 * published for `ghcr.io/hephaestus-build/webapp` is the syft document in the bundle, key for key —
 * so the two are compared whole. Cosign re-serializes the predicate with its keys sorted, which is
 * why this is a deep equality and not a string comparison.
 */
export function attestationContainsSbom(stdout: string, sbom: unknown): boolean {
	return parseCosignDocuments(stdout).some((envelope) =>
		isDeepStrictEqual(attestedStatement(envelope).predicate, sbom),
	);
}

/** Every image the inventory names, first-party and upstream, with what its subjects must record. */
function expectedImagesOf(
	inventoryValue: unknown,
	firstPartyNamespace: string,
): Map<string, ExpectedImage> {
	if (
		!record(inventoryValue) ||
		inventoryValue.schemaVersion !== 1 ||
		!Array.isArray(inventoryValue.images) ||
		!Array.isArray(inventoryValue.upstream)
	) {
		throw new Error("release image inventory is malformed");
	}
	if (
		!inventoryValue.images.every((image) => typeof image === "string" && imagePattern.test(image))
	) {
		throw new Error("release image inventory contains an invalid image");
	}
	const images = inventoryValue.images.filter(
		(image): image is string => typeof image === "string",
	);
	if (new Set(images).size !== images.length) {
		throw new Error("duplicate release image");
	}
	const expectedImages = new Map<string, ExpectedImage>();
	for (const image of images) {
		expectedImages.set(image, {
			provenance: "first-party",
			repository: `${firstPartyNamespace}/${image}`,
		});
	}
	for (const item of inventoryValue.upstream) {
		if (
			!record(item) ||
			typeof item.name !== "string" ||
			!imagePattern.test(item.name) ||
			typeof item.repository !== "string" ||
			!item.repository ||
			typeof item.digest !== "string" ||
			!digestPattern.test(item.digest)
		) {
			throw new Error("release image inventory contains an invalid upstream image");
		}
		if (expectedImages.has(item.name)) {
			throw new Error(`duplicate release image: ${item.name}`);
		}
		expectedImages.set(item.name, {
			indexDigest: item.digest,
			provenance: "upstream",
			repository: item.repository,
		});
	}
	return expectedImages;
}

function parseSubject(
	item: unknown,
	index: number,
	expectedImages: ReadonlyMap<string, ExpectedImage>,
): Subject {
	if (
		!record(item) ||
		typeof item.image !== "string" ||
		!imagePattern.test(item.image) ||
		(item.platform !== "linux/amd64" && item.platform !== "linux/arm64") ||
		typeof item.digest !== "string" ||
		!digestPattern.test(item.digest) ||
		typeof item.indexDigest !== "string" ||
		!digestPattern.test(item.indexDigest) ||
		typeof item.repository !== "string" ||
		(item.provenance !== "first-party" &&
			item.provenance !== "upstream" &&
			item.provenance !== "platform")
	) {
		throw new Error(`release manifest subject ${index} is malformed`);
	}
	const expected = expectedImages.get(item.image);
	if (
		!expected ||
		expected.repository !== item.repository ||
		expected.provenance !== item.provenance ||
		(expected.indexDigest !== undefined && expected.indexDigest !== item.indexDigest)
	) {
		throw new Error(`release manifest subject ${item.image} does not match its inventory`);
	}
	return {
		digest: item.digest,
		image: item.image,
		indexDigest: item.indexDigest,
		platform: item.platform,
		provenance: item.provenance,
		repository: item.repository,
	};
}

/** Every platform image of `platform-images.json`, with what its subjects must record. */
function expectedPlatformImagesOf(value: unknown): Map<string, ExpectedImage> {
	if (!record(value) || value.schemaVersion !== 1 || !Array.isArray(value.images)) {
		throw new Error("platform image inventory is malformed");
	}
	const expected = new Map<string, ExpectedImage>();
	for (const item of value.images) {
		if (
			!record(item) ||
			typeof item.image !== "string" ||
			!imagePattern.test(item.image) ||
			typeof item.repository !== "string" ||
			!item.repository ||
			typeof item.indexDigest !== "string" ||
			!digestPattern.test(item.indexDigest) ||
			(item.tag !== undefined && typeof item.tag !== "string")
		) {
			throw new Error("platform image inventory contains an invalid image");
		}
		if (expected.has(item.image)) {
			throw new Error(`duplicate platform image: ${item.image}`);
		}
		expected.set(item.image, {
			indexDigest: item.indexDigest,
			provenance: "platform",
			repository: item.repository,
		});
	}
	return expected;
}

/** The subjects of `items`: exactly amd64 and arm64 for each expected image, sharing one index digest. */
function parseSubjects(
	items: readonly unknown[],
	expectedImages: ReadonlyMap<string, ExpectedImage>,
	kind: "" | "platform ",
): Subject[] {
	const subjects = items.map((item, index) => parseSubject(item, index, expectedImages));
	if (
		new Set(subjects.map(({ image, platform }) => `${image}\0${platform}`)).size !== subjects.length
	) {
		throw new Error(`release manifest contains duplicate ${kind}image platforms`);
	}
	if (new Set(subjects.map(({ image }) => image)).size !== expectedImages.size) {
		throw new Error(`release manifest does not match the ${kind}image inventory`);
	}
	for (const image of expectedImages.keys()) {
		const imageSubjects = subjects.filter((subject) => subject.image === image);
		const platforms = imageSubjects.map(({ platform }) => platform);
		if (!isDeepStrictEqual(platforms, ["linux/amd64", "linux/arm64"])) {
			throw new Error(`${image} must have exactly amd64 and arm64 evidence in canonical order`);
		}
		if (new Set(imageSubjects.map(({ indexDigest }) => indexDigest)).size !== 1) {
			throw new Error(`${image} subjects must share one index digest`);
		}
	}
	return subjects;
}

/**
 * The manifest's subjects, checked against the inventories. A manifest that declares `platformEvidence`
 * carries the installer's platform images in `platformSubjects`, checked against `platform-images.json`;
 * they stay out of `subjects`, which the joint lock and the chart read. A manifest without the key has no
 * platform subjects, and an older verifier ignores both keys.
 */
export function validateManifest(
	value: unknown,
	inventoryValue: unknown,
	firstPartyNamespace: string,
	platformInventoryValue?: unknown,
): Manifest {
	if (!record(value) || value.schemaVersion !== 1 || !Array.isArray(value.subjects)) {
		throw new Error("release manifest must use schema version 1 and contain subjects");
	}
	const expectedImages = expectedImagesOf(inventoryValue, firstPartyNamespace);
	const subjects = parseSubjects(value.subjects, expectedImages, "");
	if (subjects.some(({ provenance }) => provenance === "platform")) {
		throw new Error("platform images belong in platformSubjects, not subjects");
	}
	if (sbomInventoryVersion(value, "platformEvidence", false) === 0) {
		if (value.platformSubjects !== undefined || platformInventoryValue !== undefined) {
			throw new Error("platform evidence is present, but the manifest does not declare it");
		}
		return { schemaVersion: 1, subjects, platformSubjects: [] };
	}
	if (!Array.isArray(value.platformSubjects) || platformInventoryValue === undefined) {
		throw new Error(
			"a manifest that declares platformEvidence needs platformSubjects and platform-images.json",
		);
	}
	const expectedPlatform = expectedPlatformImagesOf(platformInventoryValue);
	const chartDigests = new Set(subjects.map(({ indexDigest }) => indexDigest));
	for (const [image, expected] of expectedPlatform) {
		if (expectedImages.has(image) || chartDigests.has(expected.indexDigest ?? "")) {
			throw new Error(`${image} is a chart image; it is listed once, under the chart`);
		}
	}
	const platformSubjects = parseSubjects(value.platformSubjects, expectedPlatform, "platform ");
	return { schemaVersion: 1, subjects, platformSubjects };
}

function command(commandName: string, args: string[], capture = false, cwd?: string): string {
	const result = spawnSync(commandName, args, {
		encoding: "utf8",
		cwd,
		stdio: capture ? "pipe" : "inherit",
		maxBuffer: CAPTURE_LIMIT_BYTES,
	});
	if (result.error) {
		throw result.error;
	}
	if (result.status !== 0) {
		const detail = capture && result.stderr.trim() ? `: ${result.stderr.trim()}` : "";
		throw new Error(`${commandName} failed with exit code ${result.status ?? "unknown"}${detail}`);
	}
	return result.stdout;
}

/** Authenticate the evidence bytes before archived policy, advisory or native file identities are read. */
export function verifyEvidenceChecksums(directory: string, release: string): Set<string> {
	const checksums = path.resolve(directory, "SHA256SUMS");
	const bundle = `${checksums}.sigstore.json`;
	if (!existsSync(bundle)) {
		throw new Error("archived evidence has no SHA256SUMS signature");
	}
	command(
		"cosign",
		[
			"verify-blob",
			"--bundle",
			bundle,
			"--certificate-identity",
			releaseCertificateIdentity(release, process.env),
			"--certificate-oidc-issuer",
			"https://token.actions.githubusercontent.com",
			checksums,
		],
		true,
	);
	command("sha256sum", ["-c", "SHA256SUMS"], true, directory);
	const files = new Set<string>();
	for (const line of readFileSync(checksums, "utf8").trimEnd().split("\n")) {
		const file = /^[a-f0-9]{64} [ *](?<file>[A-Za-z0-9][A-Za-z0-9._-]*)$/u.exec(line)?.groups?.file;
		if (file === undefined || files.has(file)) {
			throw new Error(
				"SHA256SUMS must contain unique native checksum records for evidence basenames",
			);
		}
		files.add(file);
	}
	return files;
}

export function requireChecksumCoverage(
	files: ReadonlySet<string> | undefined,
	names: readonly string[],
): void {
	if (files === undefined) {
		// Only explicit trusted capture modes have no authenticated archive.
		return;
	}
	for (const name of names) {
		if (!files.has(name)) {
			throw new Error(`SHA256SUMS does not cover ${name}`);
		}
	}
}

function verifyOwnedCapture(cycloneDx: unknown, commit: unknown, capture: boolean): void {
	if (capture) {
		assertOwnedCoverage(cycloneDx, scanOwnedSource(asString(commit, "release commit")));
	}
}

/** When the bundle was generated. In a signed bundle, SHA256SUMS covers the manifest that records it. */
export function generationTime(manifest: JsonObject, now = new Date()): Date {
	const time =
		typeof manifest.generatedAt === "string" ? exactUtcTime(manifest.generatedAt) : undefined;
	if (time === undefined || time > now) {
		throw new Error("release manifest has no valid generation time");
	}
	return time;
}

/**
 * The time at which to evaluate the stored policy. Verification asks whether the release satisfied that policy
 * when it was signed; a fresh scan answers for today, under the current policy. Thus, an exception that lapsed
 * after signing does not fail the archive. Every mode reads the value, so a preflight finds a bad one first.
 */
function evaluationTime(manifest: JsonObject, historical: boolean): Date {
	const generatedAt = generationTime(manifest);
	return historical ? generatedAt : new Date();
}

/**
 * The platform image inventory that the bundle carries, or `undefined` when the manifest declares no platform
 * evidence and the bundle has no inventory. A capture must evidence the platform images; a historical bundle
 * carries them only when it declares them, and a stray inventory fails in `validateManifest`.
 */
function platformInventoryOf(
	directory: string,
	manifestValue: JsonObject,
	covered: ReadonlySet<string> | undefined,
): unknown {
	const declared =
		sbomInventoryVersion(manifestValue, "platformEvidence", covered === undefined) >= 1;
	const file = path.join(directory, PLATFORM_INVENTORY);
	if (declared) {
		requireChecksumCoverage(covered, [PLATFORM_INVENTORY]);
	}
	return declared || existsSync(file) ? readJsonFileSync(file) : undefined;
}

export async function verifyReleaseEvidence(
	directory: string,
	mode: VerificationMode = "verify",
): Promise<Manifest> {
	const manifestValue = readJsonFileSync(path.join(directory, "manifest.json"));
	if (
		!record(manifestValue) ||
		typeof manifestValue.release !== "string" ||
		!isRelease(manifestValue.release)
	) {
		throw new Error("release manifest must name the release it evidences");
	}
	// The evidence may belong to a release published under a pre-transfer namespace and
	// signed by the pre-transfer repository, both of which it keeps forever — resolve
	// namespace *and* signer per version, never from the run context.
	const { release } = manifestValue;
	const covered =
		mode === "write-validation" || mode === "verify-capture"
			? undefined
			: verifyEvidenceChecksums(directory, release);
	const bundledNpm = sbomInventoryVersion(manifestValue, "bundledNpmSbom", covered === undefined);
	const carriesWebApp = (subject: Subject) => bundledNpm === 2 && subject.image === WEB_APP_IMAGE;

	if (sbomInventoryVersion(manifestValue, "sourceSbom", covered === undefined) >= 1) {
		requireChecksumCoverage(
			covered,
			SOURCE_SBOM_FORMATS.map(([, file]) => file),
		);
		const [syft, spdx, cycloneDx] = SOURCE_SBOM_FORMATS.map(([, file]) =>
			readJsonFileSync(path.join(directory, file)),
		);
		validateReleaseSourceBundle(
			syft,
			spdx,
			cycloneDx,
			manifestValue.commit,
			releaseRepository(release, process.env),
		);
		verifyOwnedCapture(cycloneDx, manifestValue.commit, covered === undefined);
	}
	requireChecksumCoverage(covered, [
		"manifest.json",
		"release-images.json",
		"vulnerability-policy.json",
	]);
	const manifest = validateManifest(
		manifestValue,
		readJsonFileSync(path.join(directory, "release-images.json")),
		releaseIdentityFor(release).namespace,
		platformInventoryOf(directory, manifestValue, covered),
	);
	const evidenced = [...manifest.subjects, ...manifest.platformSubjects];
	const policy = readJsonFileSync(path.join(directory, "vulnerability-policy.json"));
	// A stored schema 2 policy is read only to verify this signed bundle, each exception bound to its own
	// digest; writing a validation always holds the bundle to the current schema.
	const historical = mode === "verify" || mode === "verify-signatures";
	requireChecksumCoverage(covered, [
		...evidenced.flatMap((subject) => subjectEvidenceFiles(subject, carriesWebApp(subject))),
		...componentAdvisories(policy, undefined, historical).map(advisoryFile),
	]);
	const evaluatedAt = evaluationTime(manifestValue, historical);
	for (const subject of evidenced) {
		const suffix = subject.platform.replace("/", "-");
		const prefix = path.join(directory, `${subject.image}-${suffix}`);
		const syft = readJsonFileSync(`${prefix}.syft.json`);
		const trivy = readJsonFileSync(`${prefix}.trivy.json`);
		validateImageBundleInventory(syft, trivy, subject.image, bundledNpm);
		const sbom = validateReleaseSbom(
			syft,
			readJsonFileSync(`${prefix}.spdx.json`),
			readJsonFileSync(`${prefix}.cdx.json`),
			subject,
		);
		persistOrVerify(`${prefix}.sbom-validation.json`, sbom, mode === "write-validation");
		const reference = `${subject.repository}@${subject.digest}`;
		validateLicenseReport(readJsonFileSync(`${prefix}.license.json`), reference);
		// The bundle carries the advisory bytes the release was judged against; verification never fetches.
		const advisoryIds = componentAdvisories(policy, subject, historical);
		const result = evaluate(
			subject.image,
			trivy,
			policy,
			evaluatedAt,
			{
				digest: subject.digest,
				platform: subject.platform,
				reference,
			},
			{
				historical,
				advisories: new Map(
					advisoryIds.map((id) => [id, readFileSync(path.join(directory, advisoryFile(id)))]),
				),
				evidence: needsComponentEvidence(policy, subject, historical)
					? componentEvidence(syft, subject)
					: undefined,
			},
		);
		const webApp = judgeWebApp(
			prefix,
			subject,
			carriesWebApp(subject),
			policy,
			evaluatedAt,
			historical,
		);
		const failed = [result, webApp].some(
			(outcome) =>
				outcome !== undefined && (outcome.errors.length > 0 || outcome.rejected.length > 0),
		);
		const policyResult = {
			image: subject.image,
			platform: subject.platform,
			digest: subject.digest,
			status: failed ? "fail" : "pass",
			...result,
			...(webApp === undefined ? {} : { webApp }),
		};
		persistOrVerify(`${prefix}.policy.json`, policyResult, mode === "write-validation");
		if (failed) {
			throw new Error(`${subject.image} does not satisfy vulnerability policy`);
		}
		const index = await readImageIndex(`${subject.repository}@${subject.indexDigest}`);
		if (!indexContainsSubject(index, subject)) {
			throw new Error(`${subject.image} index does not contain ${subject.platform} digest`);
		}
		if (mode === "verify-signatures" && subject.provenance === "first-party") {
			const attestations = command(
				"cosign",
				[
					"verify-attestation",
					"--type",
					"spdxjson",
					"--certificate-identity",
					releaseCertificateIdentity(release, process.env),
					"--certificate-oidc-issuer",
					"https://token.actions.githubusercontent.com",
					reference,
				],
				true,
			);
			if (!attestationContainsSbom(attestations, readJsonFileSync(`${prefix}.spdx.json`))) {
				throw new Error(`${subject.image} SBOM attestation does not match its durable evidence`);
			}
		}
	}
	if (mode === "verify-signatures") {
		verifyIndexSignatures(manifest, release, asString(manifestValue.commit, "release commit"));
	}
	return manifest;
}

/**
 * The raw index of `reference`, read from the registry that publishes it. An upstream image is read
 * from its own registry, not from a mirror: the check is that the publisher's index still holds the
 * released digest. A transient registry failure, such as a 502, is read again. A refusal or a digest
 * mismatch fails at once (`retryRegistryRead`).
 */
export async function readImageIndex(
	reference: string,
	read: (reference: string) => Promise<string> = inspectIndex,
	wait?: (milliseconds: number) => Promise<unknown>,
): Promise<unknown> {
	return JSON.parse(
		await retryRegistryRead(reference, async () => read(reference), wait),
	) as unknown;
}

async function inspectIndex(reference: string): Promise<string> {
	return output("docker", ["buildx", "imagetools", "inspect", reference, "--raw"], {
		signal: AbortSignal.timeout(120_000),
	});
}

function verifyIndexSignatures(manifest: Manifest, release: string, commit: string): void {
	if (!isCommit(commit)) {
		throw new Error("release manifest must name a full source commit");
	}
	// The image indexes are signed by reusable-docker-build.yml in the repository that
	// built them, which for a pre-transfer release is the pre-transfer slug.
	const repository = releaseRepository(release, process.env);
	const owner = releaseOwner(release, process.env);
	const indexes = new Map(
		manifest.subjects
			.filter(({ provenance }) => provenance === "first-party")
			.map(({ repository: imageRepository, indexDigest }) => [
				`${imageRepository}@${indexDigest}`,
				true,
			]),
	);
	for (const reference of indexes.keys()) {
		command(
			"cosign",
			[
				"verify",
				reference,
				"--certificate-identity",
				releaseCertificateIdentity(release, process.env, undefined, "reusable-docker-build.yml"),
				"--certificate-oidc-issuer",
				"https://token.actions.githubusercontent.com",
				"--certificate-github-workflow-repository",
				repository,
			],
			true,
		);
		command(
			"gh",
			[
				"attestation",
				"verify",
				`oci://${reference}`,
				"--bundle-from-oci",
				"--owner",
				owner,
				"--signer-workflow",
				`${repository}/.github/workflows/reusable-docker-build.yml`,
				"--deny-self-hosted-runners",
				"--source-digest",
				commit,
				"--predicate-type",
				"https://slsa.dev/provenance/v1",
			],
			true,
		);
	}
}

if (import.meta.main) {
	const [directory = "", option] = process.argv.slice(2);
	if (directory === "") {
		throw new Error(
			"usage: verify-release-evidence <evidence-directory> [--verify-signatures|--write-validation|--verify-capture]",
		);
	}
	let mode: VerificationMode;
	switch (option) {
		case undefined: {
			mode = "verify";
			break;
		}
		case "--verify-signatures": {
			mode = "verify-signatures";
			break;
		}
		case "--verify-capture": {
			mode = "verify-capture";
			break;
		}
		case "--write-validation": {
			mode = "write-validation";
			break;
		}
		default: {
			throw new Error(
				"usage: verify-release-evidence <evidence-directory> [--verify-signatures|--write-validation|--verify-capture]",
			);
		}
	}
	await verifyReleaseEvidence(directory, mode);
}
