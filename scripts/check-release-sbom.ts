import { isSet } from "./lib/env.ts";
import { KNOWN_BUNDLED_PACKAGES, WEB_APP_PACKAGES } from "./lib/web-app-scan.ts";

type JsonObject = Record<string, unknown>;

function isJsonObject(value: unknown): value is JsonObject {
	return typeof value === "object" && value !== null && !Array.isArray(value);
}

function object(value: unknown, label: string): JsonObject {
	if (!isJsonObject(value)) {
		throw new Error(`${label} must be an object`);
	}
	return value;
}

function array(value: unknown, label: string): unknown[] {
	if (!Array.isArray(value)) {
		throw new TypeError(`${label} must be an array`);
	}
	return value;
}

function text(value: unknown, label: string): string {
	if (typeof value !== "string" || value.length === 0) {
		throw new Error(`${label} must be a string`);
	}
	return value;
}

function packageKey(value: unknown, label: string): string {
	const item = object(value, label);
	return `${text(item.name, `${label}.name`)}\u0000${text(item.version, `${label}.version`)}`;
}

function purl(value: unknown): string | undefined {
	const item = object(value, "package");
	return typeof item.purl === "string" && item.purl.length > 0 ? item.purl : undefined;
}

/**
 * The media types of a *single* image manifest. An index (`…image.index.v1+json`,
 * `…manifest.list.v2+json`) describes several artifacts at once, so it can never be
 * the subject of a per-platform SBOM. Both single-manifest types stay valid: the
 * release publishes OCI manifests, upstream registries may still serve schema 2.
 */
const manifestMediaTypes = new Set([
	"application/vnd.oci.image.manifest.v1+json",
	"application/vnd.docker.distribution.manifest.v2+json",
]);

/**
 * Docker Hub's one form: `docker.io`, with the implicit `library/` of an official image. Syft records the
 * resolved digest as `index.docker.io/library/traefik` while its source and the subject say `docker.io/traefik`.
 */
function canonicalRepository(repository: string): string {
	const hub = repository.startsWith("index.docker.io/")
		? `docker.io/${repository.slice("index.docker.io/".length)}`
		: repository;
	const path = hub.startsWith("docker.io/") ? hub.slice("docker.io/".length) : undefined;
	return path === undefined || path.includes("/") ? hub : `docker.io/library/${path}`;
}

/** The subject an SBOM triple must describe: one image, one platform, one digest. */
export interface ReleaseSbomSubject {
	repository: string;
	digest: string;
	platform: string;
}

/** The packages one SBOM rendering names, by purl where it has one and by name@version otherwise. */
interface PackageInventory {
	purls: Set<string>;
	keys: Set<string>;
}

/** The image or source that a standard rendering must describe. A directory scan has none. */
interface SbomBinding {
	repository: string;
	version: string;
	type: "container" | "file";
}

function spdxInventory(spdxInput: unknown, binding: SbomBinding | undefined): PackageInventory {
	const spdx = object(spdxInput, "SPDX SBOM");
	if (spdx.spdxVersion !== "SPDX-2.3" || spdx.dataLicense !== "CC0-1.0") {
		throw new Error("invalid SPDX document metadata");
	}
	text(spdx.documentNamespace, "SPDX document namespace");
	const purls = new Set<string>();
	const keys = new Set<string>();
	const containers: JsonObject[] = [];
	for (const [index, value] of array(spdx.packages, "SPDX packages").entries()) {
		const item = object(value, `SPDX package ${index}`);
		if (binding !== undefined && item.primaryPackagePurpose === binding.type.toUpperCase()) {
			containers.push(item);
		}
		if (typeof item.name === "string" && typeof item.versionInfo === "string") {
			keys.add(`${item.name}\u0000${item.versionInfo}`);
		}
		for (const ref of Array.isArray(item.externalRefs) ? item.externalRefs : []) {
			const external = object(ref, "SPDX external reference");
			if (external.referenceType === "purl" && typeof external.referenceLocator === "string") {
				purls.add(external.referenceLocator);
			}
		}
	}

	// Package parity alone would accept an SPDX rendering of a different source or image that
	// installs the same packages, so bind each document to the subject as well.
	if (binding === undefined) {
		return { purls, keys };
	}
	const { repository, version, type } = binding;
	const [container, ...extraContainers] = containers;
	if (container === undefined || extraContainers.length > 0) {
		throw new Error(`SPDX document must describe exactly one ${type}`);
	}
	if (
		canonicalRepository(text(container.name, `SPDX ${type} name`)) !== repository ||
		container.versionInfo !== version
	) {
		throw new Error(`SPDX document is not bound to ${imageReference(repository, version)}`);
	}
	return { purls, keys };
}

function cycloneDxInventory(
	cycloneDxInput: unknown,
	binding: SbomBinding | undefined,
): PackageInventory {
	const cycloneDx = object(cycloneDxInput, "CycloneDX SBOM");
	if (cycloneDx.bomFormat !== "CycloneDX") {
		throw new Error("invalid CycloneDX format");
	}
	text(cycloneDx.specVersion, "CycloneDX spec version");
	if (binding !== undefined) {
		const { repository, version, type } = binding;
		const subject = object(
			object(cycloneDx.metadata, "CycloneDX metadata").component,
			"CycloneDX metadata component",
		);
		if (
			subject.type !== type ||
			canonicalRepository(text(subject.name, "CycloneDX component name")) !== repository ||
			subject.version !== version
		) {
			throw new Error(`CycloneDX document is not bound to ${imageReference(repository, version)}`);
		}
	}
	const purls = new Set<string>();
	const keys = new Set<string>();
	for (const [index, value] of array(cycloneDx.components, "CycloneDX components").entries()) {
		const component = object(value, `CycloneDX component ${index}`);
		if (typeof component.name === "string" && typeof component.version === "string") {
			keys.add(`${component.name}\u0000${component.version}`);
		}
		if (typeof component.purl === "string") {
			purls.add(component.purl);
		}
	}
	return { purls, keys };
}

/** The form a Syft `repoDigests` entry takes, which every binding is checked against. */
function imageReference(repository: string, digest: string): string {
	return `${repository}@${digest}`;
}

interface SyftBinding {
	repository: string;
	digest: string;
	os: string;
	architecture: string;
}

function assertSyftSource(syft: JsonObject, binding: SyftBinding): void {
	const { repository, digest, os, architecture } = binding;
	const reference = imageReference(repository, digest);
	const source = object(syft.source, "Syft source");
	const metadata = object(source.metadata, "Syft source metadata");
	if (source.type !== "image") {
		throw new Error("Syft source is not an image");
	}
	if (canonicalRepository(text(source.name, "Syft source name")) !== repository) {
		throw new Error("Syft SBOM is bound to the wrong repository");
	}
	if (!manifestMediaTypes.has(text(metadata.mediaType, "Syft source media type"))) {
		throw new Error("Syft SBOM does not describe a single-platform image manifest");
	}
	// Only a registry scan digests the manifest the registry serves. Pulled through a
	// Docker daemon the same artifact is re-serialized as a schema-2 manifest whose
	// digest is a local accident, so the release scans with `syft --from registry`.
	if (metadata.manifestDigest !== digest) {
		throw new Error("Syft SBOM is bound to the wrong manifest");
	}
	if (metadata.os !== os || metadata.architecture !== architecture) {
		throw new Error("Syft SBOM is bound to the wrong platform");
	}
	// `manifestDigest` alone cannot tell a scan of `repository@<index digest>` — which
	// resolves to this platform's manifest — from a scan of the platform digest the
	// release records. `repoDigests` carries the reference Syft actually resolved.
	const repoDigests = array(metadata.repoDigests, "Syft source repository digests").map(
		(value, index) => canonicalRepository(text(value, `Syft repository digest ${index}`)),
	);
	if (!repoDigests.includes(reference)) {
		throw new Error(`Syft SBOM was not resolved from ${reference}`);
	}
	if (!repoDigests.every((entry) => entry.endsWith(`@${digest}`))) {
		throw new Error("Syft SBOM also resolves a digest the subject does not name");
	}
}

function syftArtifactInventory(artifacts: readonly unknown[]): {
	expectedPurls: Set<string>;
	missingLicenses: JsonObject[];
} {
	const expectedPurls = new Set<string>();
	const missingLicenses: JsonObject[] = [];
	for (const [index, value] of artifacts.entries()) {
		const artifact = object(value, `Syft artifact ${index}`);
		text(artifact.type, `Syft artifact ${index}.type`);
		packageKey(artifact, `Syft artifact ${index}`);
		const artifactPurl = purl(artifact);
		if (artifactPurl !== undefined) {
			expectedPurls.add(artifactPurl);
		}
		if (array(artifact.locations, `Syft artifact ${index}.locations`).length === 0) {
			throw new Error(`Syft artifact ${index} has no location evidence`);
		}
		if (array(artifact.licenses, `Syft artifact ${index}.licenses`).length === 0) {
			missingLicenses.push({
				name: text(artifact.name, "artifact.name"),
				version: text(artifact.version, "artifact.version"),
			});
		}
	}
	return { expectedPurls, missingLicenses };
}

function assertDerivedInventoriesCover(
	artifacts: readonly unknown[],
	spdx: PackageInventory,
	cycloneDx: PackageInventory,
): void {
	for (const value of artifacts) {
		const artifactPurl = purl(value);
		const key = packageKey(value, "Syft artifact");
		if (!(artifactPurl === undefined ? spdx.keys.has(key) : spdx.purls.has(artifactPurl))) {
			throw new Error(`SPDX output omitted ${key.replace("\u0000", "@")} from the Syft inventory`);
		}
		if (
			!(artifactPurl === undefined ? cycloneDx.keys.has(key) : cycloneDx.purls.has(artifactPurl))
		) {
			throw new Error(
				`CycloneDX output omitted ${key.replace("\u0000", "@")} from the Syft inventory`,
			);
		}
	}
}

/** Check standard renderings against the native inventory and the same source or image identity. */
export function assertSbomFormatsCover(
	syftInput: unknown,
	spdxInput: unknown,
	cycloneDxInput: unknown,
	repository: string,
	version: string,
	type: "container" | "file",
): void {
	const artifacts = array(object(syftInput, "Syft inventory").artifacts, "Syft artifacts");
	assertDerivedInventoriesCover(
		artifacts,
		spdxInventory(spdxInput, { repository, version, type }),
		cycloneDxInventory(cycloneDxInput, { repository, version, type }),
	);
}

/**
 * The standard renderings of a directory scan, such as the web app taken from the server image's jar, against its
 * native inventory. The scan names a scratch path, not an image: the caller binds it to the image digest it came from
 * (`lib/web-app-scan.ts`).
 */
export function assertDirectoryFormatsCover(
	syftInput: unknown,
	spdxInput: unknown,
	cycloneDxInput: unknown,
): void {
	const artifacts = array(object(syftInput, "Syft inventory").artifacts, "Syft artifacts");
	assertDerivedInventoriesCover(
		artifacts,
		spdxInventory(spdxInput, undefined),
		cycloneDxInventory(cycloneDxInput, undefined),
	);
}

/** Where an image or a scanned web app keeps one `package.json` per bundled npm package, and which must be there. */
export interface NpmBundle {
	readonly packages: string;
	readonly known: readonly string[];
}

/** The nginx `webapp` image that releases before the server served the web app published (ADR 0100). */
export const WEBAPP_IMAGE_BUNDLE: NpmBundle = {
	packages: "/usr/share/nginx/html/.vite/packages/",
	known: [],
};

export const RUNTIME_BUNDLE: NpmBundle = {
	packages: "/app/dist/packages/",
	known: ["zod", "pg", "pg-types", "@typescript/typescript6"],
};

/** The web app taken from the server image's own jar (`lib/web-app-scan.ts`). */
export const SERVER_WEB_APP_BUNDLE: NpmBundle = {
	packages: WEB_APP_PACKAGES,
	known: KNOWN_BUNDLED_PACKAGES,
};

function bundledNpmManifests(syft: JsonObject, bundle: NpmBundle): string[] {
	return array(syft.files ?? [], "Syft files")
		.flatMap((file) => {
			const filePath = object(object(file, "Syft file").location, "Syft location").path;
			// A `dir:` scan lists its root directory with the empty path. It is no file, so no manifest.
			if (filePath === "") {
				return [];
			}
			return [text(filePath, "file path")];
		})
		.filter((file) => file.startsWith(bundle.packages) && file.endsWith("/package.json"));
}

/** `react@19.2.0` from `/…/packages/react%4019.2.0/package.json`. */
function manifestIdentity(file: string, bundle: NpmBundle): string {
	return decodeURIComponent(file.slice(bundle.packages.length, -"/package.json".length));
}

/**
 * Each package manifest emitted from the bundle must survive the scan as its own npm identity, and the packages that
 * every build bundles must be among them: an inventory that lost the bundle fails rather than listing fewer packages.
 */
export function assertBundledNpmInventory(syftInput: unknown, bundle: NpmBundle): void {
	const syft = object(syftInput, "Syft SBOM");
	const manifests = bundledNpmManifests(syft, bundle);
	if (manifests.length === 0) {
		throw new Error(`the scan has no bundled npm package manifests under ${bundle.packages}`);
	}
	const names = new Set(
		manifests.map((file) => manifestIdentity(file, bundle).replace(/@[^@]+$/u, "")),
	);
	for (const name of bundle.known) {
		if (!names.has(name)) {
			throw new Error(`the inventory has no bundled ${name}`);
		}
	}
	const covered = new Set<string>();
	for (const value of array(syft.artifacts, "Syft artifacts")) {
		const artifact = object(value, "Syft artifact");
		if (artifact.type !== "npm" || artifact.foundBy !== "javascript-package-cataloger") {
			continue;
		}
		const identity = `${text(artifact.name, "npm name")}@${text(artifact.version, "npm version")}`;
		const expected = `${bundle.packages}${encodeURIComponent(identity)}/package.json`;
		for (const location of array(artifact.locations, "npm locations")) {
			if (object(location, "npm location").path === expected) {
				covered.add(expected);
			}
		}
	}
	for (const manifest of manifests) {
		if (!covered.has(manifest)) {
			throw new Error(`Syft omitted the bundled npm identity from ${manifest}`);
		}
	}
}

/** Prove that the vulnerability scanner read the same emitted identities as the SBOM scanner. */
export function assertBundledNpmScan(
	syftInput: unknown,
	trivyInput: unknown,
	bundle: NpmBundle,
): void {
	const manifests = bundledNpmManifests(object(syftInput, "Syft SBOM"), bundle);
	const covered = new Set<string>();
	for (const value of array(object(trivyInput, "Trivy report").Results ?? [], "Trivy results")) {
		const result = object(value, "Trivy result");
		if (result.Type !== "node-pkg") {
			continue;
		}
		for (const item of array(result.Packages ?? [], "Trivy packages")) {
			const pkg = object(item, "Trivy package");
			if (typeof pkg.FilePath !== "string") {
				continue;
			}
			const file = imagePath(pkg.FilePath);
			if (file === undefined || !file.startsWith(bundle.packages)) {
				continue;
			}
			covered.add(
				`${file}\0${text(pkg.Name, "Trivy package name")}@${text(pkg.Version, "Trivy package version")}`,
			);
		}
	}
	for (const file of manifests) {
		const identity = manifestIdentity(file, bundle);
		if (!covered.has(`${file}\0${identity}`)) {
			throw new Error(`Trivy omitted bundled npm package ${identity} at ${file}`);
		}
	}
}

/** Only what component identity reads: Go binaries, and every file's metadata and SHA-256. */
export const SYFT_COMPONENT_CATALOGERS = [
	"--override-default-catalogers",
	"go-module-binary-cataloger",
	"--select-catalogers",
	"+file-metadata-cataloger",
	"--select-catalogers",
	"+file-digest-cataloger",
	"--select-catalogers=-file-content-cataloger",
	"--select-catalogers=-file-executable-cataloger",
];

/** A Syft document bound to exactly this repository, platform manifest digest and platform. */
export function assertSyftSubject(syftInput: unknown, subject: ReleaseSbomSubject): JsonObject {
	const { digest, platform } = subject;
	if (!/^sha256:[a-f0-9]{64}$/u.test(digest)) {
		throw new Error("subject digest is malformed");
	}
	const [os, architecture] = platform.split("/");
	if (os !== "linux" || !isSet(architecture)) {
		throw new Error("platform must be linux/<architecture>");
	}
	const repository = canonicalRepository(text(subject.repository, "subject repository"));
	const syft = object(syftInput, "Syft SBOM");
	assertSyftSource(syft, { repository, digest, os, architecture });
	return syft;
}

/**
 * One absolute image path with a single leading slash, or undefined when the value is empty, contains a
 * backslash, or has an empty, `.` or `..` segment. Trivy names a target relative to the image root.
 */
export function imagePath(value: string): string | undefined {
	if (value === "" || value.includes("\\")) {
		return undefined;
	}
	const absolute = value.startsWith("/") ? value : `/${value}`;
	return absolute
		.slice(1)
		.split("/")
		.every((segment) => segment !== "" && segment !== "." && segment !== "..")
		? absolute
		: undefined;
}

/** The Go executables one Syft scan of a subject catalogued, and the SHA-256 it recorded for each file. */
export interface ComponentEvidence {
	digest: string;
	platform: string;
	goBinaries: ReadonlySet<string>;
	/** Null where Syft recorded no SHA-256, several, or different ones for the same path. */
	sha256: ReadonlyMap<string, string | null>;
}

function canonicalSyftPath(value: unknown, label: string): string {
	const raw = text(value, label);
	if (imagePath(raw) !== raw) {
		throw new Error(`${label} is not a canonical absolute image path`);
	}
	return raw;
}

/** Read the component identity of a subject from Syft's native Go cataloguer and file digests. */
export function componentEvidence(
	syftInput: unknown,
	subject: ReleaseSbomSubject,
): ComponentEvidence {
	const syft = assertSyftSubject(syftInput, subject);
	// An inventory is complete only if Syft ran the Go binary, file metadata and file digest catalogers
	// over the squashed image: a scan without them would report no Go and no digests, not their absence.
	const configuration = object(
		object(syft.descriptor, "Syft descriptor").configuration,
		"Syft configuration",
	);
	const used = array(
		object(configuration.catalogers, "Syft catalogers").used,
		"Syft catalogers used",
	);
	for (const cataloger of [
		"go-module-binary-cataloger",
		"file-metadata-cataloger",
		"file-digest-cataloger",
	]) {
		if (!used.includes(cataloger)) {
			throw new Error(`Syft did not run the ${cataloger}`);
		}
	}
	if (object(configuration.search, "Syft search configuration").scope !== "squashed") {
		throw new Error("Syft did not read the squashed image");
	}
	const goBinaries = new Set<string>();
	for (const [index, value] of array(syft.artifacts, "Syft artifacts").entries()) {
		const artifact = object(value, `Syft artifact ${index}`);
		// The native Go binary cataloger names the executable each module was read from as primary.
		if (artifact.type !== "go-module" || artifact.foundBy !== "go-module-binary-cataloger") {
			continue;
		}
		let primary = 0;
		for (const [at, location] of array(
			artifact.locations,
			`Syft artifact ${index}.locations`,
		).entries()) {
			const item = object(location, `Syft artifact ${index} location ${at}`);
			const annotations =
				item.annotations === undefined ? {} : object(item.annotations, "Syft location annotations");
			if (annotations.evidence === "primary") {
				goBinaries.add(canonicalSyftPath(item.path, `Syft artifact ${index} location ${at} path`));
				primary += 1;
			}
		}
		if (primary === 0) {
			throw new Error(`Syft Go artifact ${index} names no primary location`);
		}
	}
	if (goBinaries.size === 0) {
		throw new Error("Syft catalogued no Go binary");
	}
	const sha256 = new Map<string, string | null>();
	for (const [index, value] of array(syft.files, "Syft files").entries()) {
		const file = object(value, `Syft file ${index}`);
		const filePath = canonicalSyftPath(
			object(file.location, `Syft file ${index} location`).path,
			`Syft file ${index} path`,
		);
		const digests = (
			file.digests === undefined ? [] : array(file.digests, `Syft file ${index} digests`)
		)
			.map((digest) => object(digest, `Syft file ${index} digest`))
			.filter((digest) => digest.algorithm === "sha256")
			.map((digest) => digest.value);
		const [only, ...more] = digests;
		const hash =
			typeof only === "string" && more.length === 0 && /^[a-f0-9]{64}$/u.test(only) ? only : null;
		sha256.set(filePath, sha256.has(filePath) && sha256.get(filePath) !== hash ? null : hash);
	}
	return { digest: subject.digest, platform: subject.platform, goBinaries, sha256 };
}

export function validateReleaseSbom(
	syftInput: unknown,
	spdxInput: unknown,
	cycloneDxInput: unknown,
	subject: ReleaseSbomSubject,
): JsonObject {
	const { digest, platform } = subject;
	const syft = assertSyftSubject(syftInput, subject);
	const repository = canonicalRepository(text(subject.repository, "subject repository"));

	const artifacts = array(syft.artifacts, "Syft artifacts");
	// A static image such as pause holds one binary and no package. Its SBOM is complete only when Syft also
	// found no operating system and read the image's files: an OS without packages is a scan that missed them.
	const distro = syft.distro === undefined ? {} : object(syft.distro, "Syft distro");
	const noOperatingSystem = Object.keys(distro).length === 0;
	if (
		artifacts.length === 0 &&
		!(noOperatingSystem && array(syft.files ?? [], "Syft files").length > 0)
	) {
		throw new Error("Syft SBOM contains no packages");
	}
	const { expectedPurls, missingLicenses } = syftArtifactInventory(artifacts);
	// Standalone image validation has no manifest, so it checks bundle metadata when present. Only the archived nginx
	// image keeps a bundle in its file system; the server's web app has its own inventory (lib/web-app-scan.ts).
	if (bundledNpmManifests(syft, WEBAPP_IMAGE_BUNDLE).length > 0) {
		assertBundledNpmInventory(syft, WEBAPP_IMAGE_BUNDLE);
	}

	assertSbomFormatsCover(syft, spdxInput, cycloneDxInput, repository, digest, "container");

	return {
		schemaVersion: 1,
		digest,
		platform,
		packageCount: artifacts.length,
		packagesWithPurl: expectedPurls.size,
		packagesWithLicense: artifacts.length - missingLicenses.length,
		packagesWithoutLicense: missingLicenses,
	};
}
