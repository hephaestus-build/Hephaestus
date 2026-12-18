/**
 * Judges the supported release's archived Trivy reports under a vulnerability policy. A policy change that drops an
 * exception the supported release still needs then fails on its pull request, not in the nightly release rescan.
 * The archived reports hold what the release had when it was signed. The nightly rescan adds what was found later.
 */
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import { componentEvidence } from "./check-release-sbom.ts";
import {
	componentAdvisories,
	evaluate,
	fetchGoAdvisory,
	needsComponentEvidence,
} from "./check-release-vulnerabilities.ts";
import { isSet, requiredEnv } from "./lib/env.ts";
import { isRecord, readJsonFileSync } from "./lib/json.ts";
import { run } from "./lib/process.ts";
import { releaseIdentityFor } from "./lib/release-identities.ts";
import { sbomInventoryVersion } from "./lib/release-sbom-contract.ts";
import { webAppArtifact, WEB_APP_IMAGE, WEB_APP_STEM } from "./lib/web-app-scan.ts";
import { listReleases } from "./plan-release.ts";
import { isRelease } from "./release-image-lock.ts";
import { supportedPublishedRelease } from "./supported-release.ts";
import {
	PLATFORM_INVENTORY,
	requireChecksumCoverage,
	validateManifest,
	verifyEvidenceChecksums,
} from "./verify-release-evidence.ts";

/** The evidence files the judgment reads: never the SBOMs, except the Syft inventory a component exception needs. */
export function evidencePatterns(policy: unknown): string[] {
	const images = new Set(componentImages(policy).map((image) => `${image}-linux-*.syft.json`));
	return [
		"SHA256SUMS",
		"SHA256SUMS.sigstore.json",
		"manifest.json",
		"release-images.json",
		PLATFORM_INVENTORY,
		"*.trivy.json",
		...[...images].toSorted(),
	];
}

function componentImages(policy: unknown): string[] {
	const exceptions = isRecord(policy) && Array.isArray(policy.exceptions) ? policy.exceptions : [];
	return exceptions.flatMap((exception) =>
		isRecord(exception) &&
		typeof exception.image === "string" &&
		(exception.componentInventory !== undefined || exception.jarInventory !== undefined)
			? [exception.image]
			: [],
	);
}

export async function judgeArchivedRelease(
	directory: string,
	release: string,
	policy: unknown,
	now: Date,
	fetchAdvisory: (id: string) => Promise<Uint8Array> = fetchGoAdvisory,
) {
	if (!isRelease(release)) {
		throw new Error(`malformed release: ${release}`);
	}
	// The signer identity comes from the release that the caller selected, never from unverified bytes.
	// Only the downloaded files are checked against the signed list; each file read below must be on it.
	const covered = verifyEvidenceChecksums(directory, release, true);
	requireChecksumCoverage(covered, ["manifest.json"]);
	const manifestValue = readJsonFileSync(path.join(directory, "manifest.json"));
	if (!isRecord(manifestValue) || manifestValue.release !== release) {
		throw new Error(`the release manifest does not evidence ${release}`);
	}
	const platformEvidence = sbomInventoryVersion(manifestValue, "platformEvidence", false) >= 1;
	requireChecksumCoverage(covered, [
		"release-images.json",
		...(platformEvidence ? [PLATFORM_INVENTORY] : []),
	]);
	const manifest = validateManifest(
		manifestValue,
		readJsonFileSync(path.join(directory, "release-images.json")),
		releaseIdentityFor(release).namespace,
		platformEvidence ? readJsonFileSync(path.join(directory, PLATFORM_INVENTORY)) : undefined,
	);
	const carriesWebApp = sbomInventoryVersion(manifestValue, "bundledNpmSbom", false) === 2;
	const advisories = new Map<string, Uint8Array>();
	for (const id of componentAdvisories(policy)) {
		advisories.set(id, await fetchAdvisory(id));
	}
	const errors = new Set<string>();
	const refusals = new Set<string>();
	const subjects = [...manifest.subjects, ...manifest.platformSubjects];
	for (const subject of subjects) {
		const stem = `${subject.image}-${subject.platform.replace("/", "-")}`;
		const reference = `${subject.repository}@${subject.digest}`;
		const evidence = needsComponentEvidence(policy, subject);
		const reports: [string, string][] = [[`${stem}.trivy.json`, reference]];
		if (carriesWebApp && subject.image === WEB_APP_IMAGE) {
			reports.push([`${stem}.${WEB_APP_STEM}.trivy.json`, webAppArtifact(reference)]);
		}
		requireChecksumCoverage(covered, [
			...reports.map(([file]) => file),
			...(evidence ? [`${stem}.syft.json`] : []),
		]);
		for (const [file, artifact] of reports) {
			const webApp = artifact !== reference;
			const result = evaluate(
				subject.image,
				readJsonFileSync(path.join(directory, file)),
				policy,
				now,
				{ digest: subject.digest, platform: subject.platform, reference: artifact },
				{
					advisories,
					// Component exceptions name binaries of the image; no web app finding can match one.
					evidence:
						evidence && !webApp
							? componentEvidence(
									readJsonFileSync(path.join(directory, `${stem}.syft.json`)),
									subject,
								)
							: undefined,
				},
			);
			for (const error of result.errors) {
				errors.add(error);
			}
			for (const finding of result.rejected) {
				refusals.add(`${subject.platform} ${finding}`);
			}
		}
	}
	return { release, subjects: subjects.length, errors: [...errors], refusals: [...refusals] };
}

if (import.meta.main) {
	const [policyPath] = process.argv.slice(2);
	if (!isSet(policyPath)) {
		throw new Error("usage: check-policy-against-release <vulnerability-policy.json>");
	}
	const policy = readJsonFileSync(policyPath);
	const repository = requiredEnv(process.env, "GITHUB_REPOSITORY");
	const release = supportedPublishedRelease(await listReleases(repository));
	const directory = mkdtempSync(path.join(tmpdir(), "supported-release-"));
	// The assets of the published release, without a registry pull. GH_TOKEN authenticates gh. A second attempt,
	// 15 s later, absorbs one transient download failure; --clobber overwrites the partial files of the first.
	const download = [
		"release",
		"download",
		release,
		"--repo",
		repository,
		"--dir",
		directory,
		"--clobber",
		...evidencePatterns(policy).flatMap((pattern) => ["--pattern", pattern]),
	];
	try {
		await run("gh", download);
	} catch (error) {
		process.stderr.write(
			`::warning::the download of ${release} failed; retrying once: ${String(error)}\n`,
		);
		await sleep(15_000);
		await run("gh", download);
	}
	const result = await judgeArchivedRelease(directory, release, policy, new Date());
	if (result.errors.length > 0 || result.refusals.length > 0) {
		process.stderr.write(
			[
				`::error::the policy refuses findings in the images of ${result.release}, the supported release. Keep each exception that it still needs: docs/contributor/vulnerability-remediation.mdx § Image exceptions.`,
				...result.errors,
				...result.refusals,
				"",
			].join("\n"),
		);
		process.exitCode = 1;
	} else {
		process.stdout.write(
			`The policy accepts the archived reports of all ${result.subjects} subjects of ${result.release}.\n`,
		);
	}
}
