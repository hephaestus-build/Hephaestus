import { execFileSync, spawnSync } from "node:child_process";
import { appendFileSync } from "node:fs";
import process from "node:process";

import { currentReleaseIdentity, releaseIdentityFor } from "./lib/release-identities.ts";

import { parseInventory } from "./commit-image-lock.ts";
import { builtImages } from "./lib/built-images.ts";
import { isSet, requiredEnv } from "./lib/env.ts";
import { latestReleaseOf, upgradeFromOf } from "./lib/previous-release.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";
import { parseVersion } from "./lib/release-version.ts";

// The candidate is built by this repository's CI, so it lives in the current
// namespace. The previous release keeps the namespace it was published under —
// GHCR packages do not transfer between organizations — so its
// repository is resolved per version from security/release-identities.json.
const currentNamespace = currentReleaseIdentity().namespace;
const applicationRepository = `${currentNamespace}/server`;
const postgresRepository = `${currentNamespace}/postgres`;

function command(executable: string, args: string[]): string {
	const result = spawnSync(executable, args, { encoding: "utf8", maxBuffer: CAPTURE_LIMIT_BYTES });
	if (result.status !== 0) {
		throw new Error(`${executable} ${args.join(" ")} failed:\n${result.stdout}${result.stderr}`);
	}
	return result.stdout.trim();
}

function nonEmpty(value: string | undefined): string | undefined {
	return isSet(value) ? value : undefined;
}

function immutable(reference: string, repository: string): string {
	if (!reference.startsWith(`${repository}:`) && !reference.startsWith(`${repository}@sha256:`)) {
		throw new Error(`Unexpected image repository: ${reference}`);
	}
	const manifest = command("docker", [
		"buildx",
		"imagetools",
		"inspect",
		reference,
		"--format",
		"{{json .Manifest}}",
	]);
	const parsed: unknown = JSON.parse(manifest);
	if (
		typeof parsed !== "object" ||
		parsed === null ||
		!("digest" in parsed) ||
		typeof parsed.digest !== "string" ||
		!/^sha256:[a-f0-9]{64}$/u.test(parsed.digest)
	) {
		throw new Error(`Registry returned an invalid digest for ${reference}`);
	}
	return `${repository}@${parsed.digest}`;
}

/**
 * The 1.0 names of two images, and the names under which every release before them published them. A
 * release keeps its published packages, so the upgrade pulls each one under the name that its own tagged
 * inventory lists.
 */
const formerNames = { server: "application-server", agent: "agent-pi" } as const;

function releasedName(version: string, image: keyof typeof formerNames): string {
	const inventory = parseInventory(
		JSON.parse(
			execFileSync("git", ["show", `v${version}:security/release-images.json`], {
				encoding: "utf8",
				maxBuffer: CAPTURE_LIMIT_BYTES,
			}),
		),
	);
	return inventory.images.includes(image) ? image : formerNames[image];
}

function previousApplicationReference(version: string): {
	reference: string;
	repository: string;
	version: string;
	agentRepository: string;
	postgresRepository: string;
} {
	const { namespace } = releaseIdentityFor(version);
	const repository = `${namespace}/${releasedName(version, "server")}`;
	return {
		reference: `${repository}:${version}`,
		repository,
		version,
		agentRepository: `${namespace}/${releasedName(version, "agent")}`,
		postgresRepository: `${namespace}/postgres`,
	};
}

const supplied = [
	process.env.INPUT_PREVIOUS_VERSION,
	process.env.INPUT_CANDIDATE_APP,
	process.env.INPUT_POSTGRES,
];
if (supplied.some(Boolean) && !supplied.every(Boolean)) {
	throw new Error(
		"Reusable workflow callers must provide the previous version and both image references",
	);
}

let previousApplication: ReturnType<typeof previousApplicationReference>;
const suppliedPreviousVersion = nonEmpty(supplied[0]);
let candidateApplication = nonEmpty(supplied[1]);
let postgres = nonEmpty(supplied[2]);
if (
	suppliedPreviousVersion !== undefined &&
	candidateApplication !== undefined &&
	postgres !== undefined
) {
	const parsedPrevious = parseVersion(suppliedPreviousVersion);
	if (parsedPrevious === undefined) {
		throw new Error("Previous version must be X.Y.Z or X.Y.Z-rc.N");
	}
	// Before 1.0.0, a release names an older release for its notes than the upgrade floor, and the migrate run
	// refuses a database from that release. The upgrade then starts where upgradeFromOf chooses.
	const start =
		parsedPrevious.major === 0 || parsedPrevious.rc !== undefined
			? upgradeFromOf("HEAD")?.slice(1)
			: suppliedPreviousVersion;
	if (start === undefined) {
		throw new Error("No release to upgrade from");
	}
	previousApplication = previousApplicationReference(start);
} else {
	const requestedPrevious = nonEmpty(process.env.REQUESTED_PREVIOUS);
	const previous = requestedPrevious ?? upgradeFromOf("HEAD") ?? "";
	if (!previous.startsWith("v") || parseVersion(previous.slice(1)) === undefined) {
		throw new Error("Previous release must be a vX.Y.Z or vX.Y.Z-rc.N tag");
	}
	const candidate = nonEmpty(process.env.REQUESTED_CANDIDATE) ?? nonEmpty(process.env.GITHUB_SHA);
	if (candidate === undefined || !/^[a-f0-9]{40}$/u.test(candidate)) {
		throw new Error("Candidate must be a full commit SHA");
	}
	previousApplication = previousApplicationReference(previous.slice(1));
	const built = builtImages(process.env.BUILT_IMAGES);
	const reference = (repository: string, digest: string | undefined) =>
		digest === undefined ? `${repository}:${candidate}` : `${repository}@${digest}`;
	candidateApplication = reference(applicationRepository, built.get("server"));
	postgres = reference(postgresRepository, built.get("postgres"));
}

// The supported path starts at the previous stable release, or at the upgrade floor. Installations that follow the
// candidates run the latest published release, so its rows are seeded too when it is a different release.
const latest = latestReleaseOf("HEAD")?.slice(1);
const latestApplication =
	latest !== undefined && latest !== previousApplication.version
		? previousApplicationReference(latest)
		: undefined;

const output = requiredEnv(process.env, "GITHUB_OUTPUT");
appendFileSync(
	output,
	[
		`previous-app=${immutable(previousApplication.reference, previousApplication.repository)}`,
		`previous-version=${previousApplication.version}`,
		`previous-agent=${immutable(`${previousApplication.agentRepository}:${previousApplication.version}`, previousApplication.agentRepository)}`,
		`previous-postgres=${immutable(`${previousApplication.postgresRepository}:${previousApplication.version}`, previousApplication.postgresRepository)}`,
		...(latestApplication === undefined
			? ["latest-app=", "latest-version=", "latest-agent=", "latest-postgres="]
			: [
					`latest-app=${immutable(latestApplication.reference, latestApplication.repository)}`,
					`latest-version=${latestApplication.version}`,
					`latest-agent=${immutable(`${latestApplication.agentRepository}:${latestApplication.version}`, latestApplication.agentRepository)}`,
					`latest-postgres=${immutable(`${latestApplication.postgresRepository}:${latestApplication.version}`, latestApplication.postgresRepository)}`,
				]),
		`candidate-app=${immutable(candidateApplication, applicationRepository)}`,
		`postgres=${immutable(postgres, postgresRepository)}`,
		"",
	].join("\n"),
);
