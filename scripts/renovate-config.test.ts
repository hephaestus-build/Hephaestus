import assert from "node:assert/strict";
import { readdir, readFile } from "node:fs/promises";
import { matchesGlob } from "node:path/posix";
import { test } from "node:test";

import { parse } from "yaml";

import { selectCiToolPin } from "./lib/ci-tool-catalog.ts";
import { isSet } from "./lib/env.ts";
import { isRecord, parseJson } from "./lib/json.ts";
import { BUNDLED_PINS } from "./lib/toolchain-pins.ts";

const parsedConfig: unknown = parseJson(await readFile(".github/renovate.json", "utf8"));
assert.ok(isRecord(parsedConfig));
const config = parsedConfig;
assert.ok(Array.isArray(config.extends));
assert.ok(config.extends.every((entry) => typeof entry === "string"));
const extensions = config.extends;

void test("CI tool updates pair every release tag with its asset digest and derive release URLs", async () => {
	assert.ok(Array.isArray(config.customManagers));
	const manager = config.customManagers
		.filter(isRecord)
		.find((entry) => entry.datasourceTemplate === "github-release-attachments");
	assert.ok(manager);
	assert.equal(manager.matchStringsStrategy, "recursive");
	assert.equal(
		manager.extractVersionTemplate,
		undefined,
		"asset lookup needs the full release tag",
	);
	assert.ok(Array.isArray(manager.matchStrings));
	const patterns = manager.matchStrings;
	assert.ok(patterns.every((pattern): pattern is string => typeof pattern === "string"));
	assert.ok(Array.isArray(manager.managerFilePatterns));
	const filePatterns = manager.managerFilePatterns;
	assert.ok(filePatterns.every((pattern): pattern is string => typeof pattern === "string"));
	const files = await readdir(".github/ci-tools");
	for (const name of files.filter((file) => file.endsWith(".json"))) {
		const file = `.github/ci-tools/${name}`;
		const spec = parseJson(await readFile(file, "utf8"));
		assert.ok(isRecord(spec));
		const tracked = filePatterns.some((pattern) =>
			new RegExp(pattern.slice(1, -1), "u").test(file),
		);
		assert.equal(
			spec.githubRelease !== undefined,
			tracked,
			`${file}: audit automatic and fixed pins`,
		);
	}

	for (const id of [
		"cosign",
		"gateway-api",
		"grype",
		"jscpd",
		"k3d",
		"kind",
		"kubeconform",
		"oasdiff",
		"pack",
		"ripgrep",
		"shellcheck",
		"syft",
		"trivy",
	]) {
		const content = await readFile(`.github/ci-tools/${id}.json`, "utf8");
		let matches: { content: string; groups: Record<string, string> }[] = [{ content, groups: {} }];
		for (const pattern of patterns) {
			matches = matches.flatMap((parent) =>
				[...parent.content.matchAll(new RegExp(pattern, "gu"))].map((match) => ({
					content: match[0],
					groups: { ...parent.groups, ...match.groups },
				})),
			);
		}
		const parsed = parseJson(content);
		assert.ok(isRecord(parsed) && isRecord(parsed.assets));
		assert.equal(
			matches.length,
			Object.keys(parsed.assets).length,
			`${id}: every asset is tracked`,
		);
		let updated = content;
		for (const match of matches) {
			const { currentValue, currentDigest, depName, depType } = match.groups;
			assert.equal(depName, parsed.githubRelease);
			assert.ok(isSet(currentValue) && isSet(currentDigest) && isSet(depType));
			assert.match(currentValue, /^v?\d+\.\d+\.\d+$/u);
			const prefix = currentValue.startsWith("v") ? "v" : "";
			const before = selectCiToolPin(id, parsed, depType);
			assert.equal(currentDigest, before.sha256);
			updated = updated.replace(
				match.content,
				match.content
					.replace(currentValue, `${prefix}99.2.3`)
					.replace(currentDigest, "a".repeat(64)),
			);
		}
		const next = parseJson(updated);
		assert.ok(isRecord(next));
		for (const match of matches) {
			const platform = match.groups.depType;
			assert.ok(isSet(platform));
			const pin = selectCiToolPin(id, next, platform);
			const prefix = match.groups.currentValue?.startsWith("v") === true ? "v" : "";
			assert.equal(pin.version, "99.2.3");
			assert.equal(pin.sha256, "a".repeat(64));
			assert.equal(
				pin.url,
				`https://github.com/${String(parsed.githubRelease)}/releases/download/${prefix}99.2.3/${pin.name}`,
			);
			assert.ok(!pin.name.includes("{version}"));
			assert.ok(!(pin.member ?? "").includes("{version}"));
		}
	}
});

void test("Renovate tracks every CI tool pin except the ones that follow another pin", async () => {
	assert.ok(Array.isArray(config.customManagers));
	const patterns = config.customManagers
		.filter(isRecord)
		.flatMap((manager) => strings(manager.managerFilePatterns) ?? []);
	const files = await readdir(".github/ci-tools");
	const untracked = files.filter(
		(name) =>
			!patterns.some((pattern) =>
				new RegExp(pattern.slice(1, -1), "u").test(`.github/ci-tools/${name}`),
			),
	);
	// The buildpack names its downloads, and the bootstrap Cosign must not move with the Cosign it verifies.
	assert.deepEqual(
		untracked.filter((name) => !name.startsWith("buildpack-")),
		["cosign-bootstrap.json"],
	);
});

void test("a tool whose checksum a maintainer moves does not hold the other CI updates", () => {
	assert.ok(Array.isArray(config.packageRules));
	const rules = config.packageRules.filter(isRecord);
	const index = rules.findIndex(
		(rule) => strings(rule.matchFileNames)?.includes(".github/ci-tools/helm.json") === true,
	);
	assert.equal(rules[index]?.groupName, null);
	assert.ok(index > rules.findIndex((rule) => rule.groupName === "CI and build tooling"));
	assert.match(String(rules[index].prBodyNotes), /Replace each SHA-256/u);
});

void test("automated CI tool digests retain independent verification before merge", () => {
	assert.ok(Array.isArray(config.packageRules));
	const rule = config.packageRules
		.filter(isRecord)
		.find(
			(candidate) =>
				Array.isArray(candidate.matchDatasources) &&
				candidate.matchDatasources.includes("github-release-attachments"),
		);
	assert.ok(rule);
	assert.deepEqual(rule.matchManagers, ["custom.regex"]);
	assert.ok(Array.isArray(rule.prBodyNotes));
	assert.match(
		String(rule.prBodyNotes),
		/Independently verify every changed CI tool asset checksum/u,
	);
	assert.match(String(rule.prBodyNotes), /same upstream release/u);
});

// Not a release, so a bump of the pin cannot reach it and leave these tests without an update to check.
const NEXT_TRIVY = "v999.0.0";

void test("a partial CI tool update fails closed on every platform", async () => {
	const parsed = parseJson(await readFile(".github/ci-tools/trivy.json", "utf8"));
	assert.ok(isRecord(parsed) && isRecord(parsed.assets));
	assert.ok(isRecord(parsed.assets["linux-x64"]));
	parsed.assets["linux-x64"].version = NEXT_TRIVY;
	assert.throws(() => selectCiToolPin("trivy", parsed, "linux-arm64"), /same release tag/u);
});

void test("an asset update moves Trivy's URL, archive name and SHA-256 together", async () => {
	const parsed = parseJson(await readFile(".github/ci-tools/trivy.json", "utf8"));
	assert.ok(isRecord(parsed) && isRecord(parsed.assets));
	const digests: Record<string, string> = {
		"linux-x64": "a".repeat(64),
		"linux-arm64": "b".repeat(64),
	};
	for (const [platform, asset] of Object.entries(parsed.assets)) {
		assert.ok(isRecord(asset));
		asset.version = NEXT_TRIVY;
		asset.sha256 = digests[platform];
	}
	const pin = selectCiToolPin("trivy", parsed, "linux-x64");
	assert.equal(pin.name, "trivy_999.0.0_Linux-64bit.tar.gz");
	assert.equal(
		pin.url,
		"https://github.com/aquasecurity/trivy/releases/download/v999.0.0/trivy_999.0.0_Linux-64bit.tar.gz",
	);
	assert.equal(pin.sha256, "a".repeat(64));
});

void test("Gradle artifact updates use the repository JDK and retain human checksum review", async () => {
	assert.ok(isRecord(config.constraints));
	const javaVersion = await readFile(".java-version", "utf8");
	assert.equal(config.constraints.java, javaVersion.trim());
	assert.ok(Array.isArray(config.enabledManagers));
	assert.ok(config.enabledManagers.includes("gradle"));
	assert.ok(config.enabledManagers.includes("gradle-wrapper"));
	assert.ok(!config.enabledManagers.includes("maven"));
	assert.ok(Array.isArray(config.packageRules));
	for (const manager of ["gradle", "gradle-wrapper"]) {
		const rule: Record<string, unknown> | undefined = config.packageRules
			.filter(isRecord)
			.find(
				(candidate) =>
					Array.isArray(candidate.matchManagers) &&
					candidate.matchManagers.includes(manager) &&
					Array.isArray(candidate.prBodyNotes),
			);
		assert.ok(rule, `${manager} updates must explain artifact verification`);
		assert.match(String(rule.prBodyNotes), /local-development#updating-java-dependencies/u);
	}
});

void test("an update does not deduplicate the tree; only the weekly lock refresh does", () => {
	// A dedupe after each update also moved unrelated transitive packages, so a one-package update
	// failed the dependency baseline. The lock refresh, whose purpose is the whole tree, keeps it.
	assert.equal(config.postUpdateOptions, undefined);
	assert.ok(Array.isArray(config.packageRules));
	assert.deepEqual(
		config.packageRules.filter(isRecord).filter((rule) => rule.postUpdateOptions !== undefined),
		[],
	);
	assert.ok(isRecord(config.lockFileMaintenance));
	assert.deepEqual(config.lockFileMaintenance.postUpdateOptions, ["pnpmDedupe"]);
});

/**
 * Datasources whose versions are release tags, which upstreams prefix with `v` while the pins here
 * are bare. Unless a manager strips the prefix, the version Renovate resolves for a pin is the tag
 * rather than the pin, so every rule that reads a version — `matchCurrentVersion` included — is
 * matched against a string the file does not contain.
 */
const RELEASE_TAG_DATASOURCES = new Set(["github-releases", "github-tags"]);

void test("Renovate creates bounded update PRs without a manual dispatch queue", () => {
	assert.ok(extensions.includes("config:best-practices"));
	assert.ok(!extensions.includes(":dependencyDashboardApproval"));
	// The hosted app starts jobs at its own times, so a window of a few hours can pass without a job.
	assert.equal(config.timezone, "UTC");
	assert.deepEqual(config.schedule, ["* * * * 1"]);
	assert.ok(isRecord(config.lockFileMaintenance));
	assert.deepEqual(config.lockFileMaintenance.schedule, config.schedule);
	assert.equal(config.prHourlyLimit, 2);
	assert.equal(config.prConcurrentLimit, 4);
	assert.equal(config.branchConcurrentLimit, 4);
	assert.ok(Array.isArray(config.packageRules));
	const rules = config.packageRules.filter(isRecord);
	for (const [updateType, currentVersion] of [
		["major", undefined],
		["minor", String.raw`/^v?0\./`],
	]) {
		const rule = rules.find(
			(candidate) =>
				candidate.matchCurrentVersion === currentVersion &&
				Array.isArray(candidate.matchUpdateTypes) &&
				candidate.matchUpdateTypes.includes(updateType),
		);
		assert.ok(rule);
		assert.equal(rule.minimumReleaseAge, "7 days");
		assert.equal(rule.dependencyDashboardApproval, true);
		assert.equal(rule.groupName, null);
		assert.ok(Array.isArray(rule.addLabels) && rule.addLabels.includes("breaking"));
	}
});

void test("dependency pull requests explain the human-review requirement", () => {
	assert.ok(Array.isArray(config.prBodyNotes));
	assert.ok(
		config.prBodyNotes.some(
			(note) =>
				typeof note === "string" &&
				note.includes("Human review required") &&
				note.includes("https://docs.hephaestus.build/contributor/ci-cd#merge-policy"),
		),
	);
});

void test("compatibility overrides receive same-major fixes without restricting direct dependencies", async () => {
	const workspace: unknown = parse(await readFile("pnpm-workspace.yaml", "utf8"));
	assert.ok(isRecord(workspace) && isRecord(workspace.overrides));
	const { overrides } = workspace;
	assert.ok(Array.isArray(config.packageRules));
	const rules = config.packageRules.filter(isRecord);
	for (const name of ["cross-spawn", "glob", "js-yaml", "postcss-selector-parser", "uuid"]) {
		const selectors = Object.keys(overrides).filter(
			(selector) => selector === name || selector.startsWith(`${name}@`),
		);
		assert.equal(selectors.length, 1, `${name} must have one compatibility override`);
		const [selector] = selectors;
		assert.ok(selector !== undefined);
		const version = overrides[selector];
		assert.ok(typeof version === "string");
		const [major] = version.split(".");
		assert.ok(major !== undefined);
		const versions = `${major}.x`;
		const rule = rules.find(
			(candidate) =>
				Array.isArray(candidate.matchDepNames) && candidate.matchDepNames.includes(selector),
		);
		assert.ok(rule);
		// The npm extractor retains the whole override selector as depName, not packageName.
		assert.deepEqual(rule.matchDepNames, [selector]);
		assert.deepEqual(rule.matchManagers, ["npm"]);
		assert.deepEqual(rule.matchDepTypes, ["pnpm-workspace.overrides"]);
		assert.equal(rule.allowedVersions, versions);
		assert.equal(rule.enabled, undefined);
		assert.equal(rule.matchUpdateTypes, undefined);
	}
});

void test("every pin of one toolchain version moves in a single pull request", () => {
	assert.ok(Array.isArray(config.packageRules));
	const rules = config.packageRules.filter(isRecord);
	const lastUngroupedRule = rules.findLastIndex((rule) => rule.groupName === null);
	assert.ok(
		lastUngroupedRule !== -1,
		"high-risk updates must be ungrouped before toolchain groups reinstate them",
	);
	for (const [depName, groupName] of [
		["node", "Node.js toolchain"],
		["pnpm", "pnpm toolchain"],
		["ghcr.io/pnpm/pnpm", "pnpm toolchain"],
	] as const) {
		const index = rules.findLastIndex(
			(rule) => Array.isArray(rule.matchDepNames) && rule.matchDepNames.includes(depName),
		);
		assert.equal(rules[index]?.groupName, groupName, `${depName} must be grouped as ${groupName}`);
		assert.equal(rules[index].matchUpdateTypes, undefined, `${depName} groups every update type`);
		assert.ok(index > lastUngroupedRule, `${depName} must follow the high-risk update rules`);
	}
	// The Pi SDK and the overrides that hold its own packages at its version are one update.
	const pi = rules.findLastIndex((rule) => rule.groupName === "Pi SDK");
	assert.deepEqual(rules[pi]?.matchPackageNames, ["@earendil-works/**"]);
	assert.equal(rules[pi].matchUpdateTypes, undefined, "the Pi SDK groups every update type");
	assert.ok(pi > lastUngroupedRule, "the Pi SDK must follow the high-risk update rules");
});

void test("routine update groups preserve repository boundaries", () => {
	assert.ok(Array.isArray(config.packageRules));
	const rules = config.packageRules.filter(isRecord);
	const groups = [
		["repository tooling dependencies", ["npm"], ["package.json"]],
		[
			"webapp and extension dependencies",
			["npm"],
			["webapp/package.json", "extension/package.json"],
		],
		["server dependencies", ["gradle", "gradle-wrapper"], undefined],
		["Practice runtime", ["npm"], ["docker/agents/practice-scripts/package.json"]],
		["CI and build tooling", undefined, [".github/**"]],
	] as const;
	for (const [groupName, managers, fileNames] of groups) {
		const rule = rules.find((candidate) => candidate.groupName === groupName);
		assert.ok(rule, `${groupName} must be a group`);
		assert.deepEqual(rule.matchManagers, managers);
		assert.deepEqual(rule.matchFileNames, fileNames);
		assert.equal(rule.matchDepTypes, undefined);
		assert.ok(Array.isArray(rule.matchUpdateTypes));
		assert.deepEqual(
			new Set(rule.matchUpdateTypes),
			new Set(["minor", "patch", "digest", "pin", "pinDigest"]),
		);
	}
});

for (const [groupName, packages] of [
	["Node.js types", ["@types/node"]],
	["Playwright", ["playwright", "@playwright/test"]],
] as const) {
	void test(`one pull request moves ${packages.join(" and ")} in every package`, () => {
		assert.ok(Array.isArray(config.packageRules));
		const rules = config.packageRules.filter(isRecord);
		const index = rules.findIndex((rule) => rule.groupName === groupName);
		const rule = rules[index];
		assert.ok(rule);
		assert.deepEqual(rule.matchDepNames, packages);
		assert.deepEqual(rule.matchUpdateTypes, ["minor", "patch"]);
		assert.equal(rule.matchFileNames, undefined, "the group spans every package");
		// Renovate applies the rules in order, so a later rule can take a package back or hold it.
		const files = [
			"package.json",
			"pnpm-workspace.yaml",
			...["webapp", "extension", "docs", "figma-plugin"].map((dir) => `${dir}/package.json`),
		];
		const effects = [
			"groupName",
			"groupSlug",
			"additionalBranchPrefix",
			"enabled",
			"allowedVersions",
			"dependencyDashboardApproval",
		];
		const overriding = rules.slice(index + 1).filter((later) => {
			const names = strings(later.matchDepNames) ?? strings(later.matchPackageNames);
			const globs = strings(later.matchFileNames);
			return (
				(names === undefined || anyName(names, [...packages])) &&
				(globs === undefined || anyName(globs, files)) &&
				effects.some((key) => key in later)
			);
		});
		assert.deepEqual(overriding, [], `a later rule overrides the ${groupName} rule`);
	});
}

void test("what the chart and the release image set ship moves as its own group", () => {
	assert.ok(Array.isArray(config.packageRules));
	const rule = config.packageRules
		.filter(isRecord)
		.find(
			(candidate) =>
				candidate.groupName === "runtime images" && Array.isArray(candidate.matchFileNames),
		);
	assert.ok(rule);
	assert.deepEqual(rule.matchDatasources, ["docker"]);
	assert.ok(
		Array.isArray(rule.matchFileNames) &&
			rule.matchFileNames.includes("security/release-images.json"),
	);
});

void test("the advisory snapshot moves alone, at once and only to new digests of its databases", () => {
	assert.ok(Array.isArray(config.packageRules));
	const rules = config.packageRules.filter(isRecord);
	// Renovate merges every matching rule in order, so the last one that sets a field wins.
	const effective = (updateType: string) => {
		const merged: Record<string, unknown> = {};
		for (const rule of rules) {
			if (
				strings(rule.matchFileNames)?.includes("security/advisory-database.json") === true &&
				(rule.matchUpdateTypes === undefined ||
					strings(rule.matchUpdateTypes)?.includes(updateType) === true)
			) {
				Object.assign(merged, rule);
			}
		}
		return merged;
	};
	const digest = effective("digest");
	assert.equal(digest.minimumReleaseAge, "0 days");
	// Both databases move in one pull request, so the images are judged once.
	assert.equal(digest.groupName, "advisory snapshot");
	assert.equal(rules.filter((rule) => rule.groupName === "advisory snapshot").length, 1);
	assert.notEqual(digest.enabled, false);
	// Red pull requests that fill the limits do not hold the snapshot.
	for (const limit of ["prConcurrentLimit", "branchConcurrentLimit", "prHourlyLimit"]) {
		assert.equal(digest[limit], 0, limit);
	}
	for (const updateType of ["major", "minor", "patch"]) {
		assert.equal(effective(updateType).enabled, false, updateType);
	}
});

void test("updates that need a port or a workflow decision wait for a maintainer on the dashboard", () => {
	assert.ok(Array.isArray(config.packageRules));
	const rules = config.packageRules.filter(isRecord);
	const gated = (match: (rule: Record<string, unknown>) => boolean) =>
		rules.some((rule) => rule.dependencyDashboardApproval === true && match(rule));
	// Without the dependency types, the approval also holds the pnpm pin's group and the lock refresh.
	assert.ok(
		gated(
			(rule) =>
				strings(rule.matchFileNames)?.includes("docker/agents/practice-scripts/package.json") ===
					true &&
				strings(rule.matchDepTypes)?.toSorted().join(" ") === "dependencies devDependencies",
		),
	);
	assert.ok(
		gated(
			(rule) =>
				Array.isArray(rule.matchDepNames) && rule.matchDepNames.includes("zizmorcore/zizmor"),
		),
	);
});

void test("an update that waits for approval does not hold the CI updates grouped with it", () => {
	assert.ok(Array.isArray(config.packageRules));
	const zizmor = config.packageRules
		.filter(isRecord)
		.find(
			(rule) =>
				Array.isArray(rule.matchDepNames) && rule.matchDepNames.includes("zizmorcore/zizmor"),
		);
	assert.equal(zizmor?.groupName, "zizmor");
});

void test("vulnerability remediation bypasses normal update latency", () => {
	assert.equal(config.osvVulnerabilityAlerts, true);
	assert.ok(isRecord(config.dependencyDashboard));
	assert.equal(config.dependencyDashboard.osvVulnerabilitySummary, "unresolved");
	assert.deepEqual(config.vulnerabilityAlerts, {
		rangeStrategy: "replace",
		enabled: true,
		minimumReleaseAge: null,
		dependencyDashboardApproval: false,
		automerge: false,
		groupName: null,
		// Renovate lifts the pull request limit by default, but not a branch limit that this file sets.
		branchConcurrentLimit: 0,
		labels: ["security", "dependencies"],
	});
});

void test("an image on the Docker Hub mirror is looked up on Docker Hub, which lists every tag", () => {
	assert.deepEqual(config.registryAliases, { "mirror.gcr.io": "docker.io" });
});

void test("a newer gVisor date is a minor update, not a major one", () => {
	assert.ok(Array.isArray(config.customManagers));
	const versioning = config.customManagers
		.filter(isRecord)
		.find((manager) => manager.depNameTemplate === "google/gvisor")?.versioningTemplate;
	assert.ok(typeof versioning === "string" && versioning.startsWith("regex:"));
	const groups = new RegExp(versioning.slice("regex:".length), "u").exec("20261102.0")?.groups;
	assert.deepEqual({ ...groups }, { minor: "20261102", patch: "0" });
});

void test("a Dockerfile version pin can name its package repository", () => {
	assert.ok(Array.isArray(config.customManagers));
	const [pattern] =
		strings(
			config.customManagers
				.filter(isRecord)
				.find((manager) => manager.description === "Track Dockerfile ARG version pins")
				?.matchStrings,
		) ?? [];
	assert.ok(pattern !== undefined);
	const url =
		"https://apt.postgresql.org/pub/repos/apt?suite=trixie-pgdg&components=main&binaryArch=amd64";
	const pin = new RegExp(pattern, "u").exec(
		`# renovate: datasource=deb depName=postgresql-19-partman versioning=deb registryUrl=${url}\nARG PARTMAN_VERSION=5.5.1-1.pgdg13+1`,
	)?.groups;
	assert.equal(pin?.registryUrl, url);
	assert.equal(pin.versioning, "deb");
	assert.equal(pin.currentValue, "5.5.1-1.pgdg13+1");
});

/** The keys a package rule selects on. */
function ruleSelectors(rule: Record<string, unknown>) {
	return Object.keys(rule)
		.filter((key) => key.startsWith("match"))
		.toSorted();
}

/** The string entries of a rule's matcher, or undefined when the rule has no such matcher. */
function strings(value: unknown) {
	return Array.isArray(value)
		? value.filter((entry): entry is string => typeof entry === "string")
		: undefined;
}

/** Whether a Renovate name matcher (glob, `/regex/` or negation) can match one of the names. */
function anyName(patterns: string[], names: string[]) {
	return patterns.some(
		(pattern) =>
			pattern.startsWith("!") ||
			names.some((name) =>
				pattern.startsWith("/")
					? new RegExp(
							pattern.slice(1, pattern.lastIndexOf("/")),
							`${pattern.slice(pattern.lastIndexOf("/") + 1)}u`,
						).test(name)
					: matchesGlob(name, pattern),
			),
	);
}

void test("a Spring Boot patch opens when it is released, outside the weekly batch and the PR limits", async () => {
	const catalog = await readFile("server/gradle/libs.versions.toml", "utf8");
	const plugin = /^spring-boot = \{ id = "(?<id>[^"]+)", version\.ref = "spring-boot" \}$/mu.exec(
		catalog,
	)?.groups?.id;
	const version = /^spring-boot = "(?<version>[^"]+)"$/mu.exec(catalog)?.groups?.version;
	assert.ok(isSet(plugin) && isSet(version));
	const boot = {
		depNames: [plugin, "org.springframework.boot:spring-boot-dependencies"],
		packageNames: [
			`${plugin}:${plugin}.gradle.plugin`,
			"org.springframework.boot:spring-boot-dependencies",
		],
		files: ["server/gradle/libs.versions.toml", "server/build.gradle.kts"],
	};
	// What Renovate matches a Boot patch on. A matcher that this does not model counts as a match.
	const matchesBootPatch = (rule: Record<string, unknown>) => {
		const managers = strings(rule.matchManagers);
		const updateTypes = strings(rule.matchUpdateTypes);
		const depNames = strings(rule.matchDepNames);
		const packageNames = strings(rule.matchPackageNames);
		const files = strings(rule.matchFileNames);
		const datasources = strings(rule.matchDatasources);
		const current =
			typeof rule.matchCurrentVersion === "string" ? rule.matchCurrentVersion : undefined;
		return (
			(managers === undefined || managers.includes("gradle")) &&
			(updateTypes === undefined || updateTypes.includes("patch")) &&
			(depNames === undefined || anyName(depNames, boot.depNames)) &&
			(packageNames === undefined || anyName(packageNames, boot.packageNames)) &&
			(files === undefined ||
				files.some((glob) => boot.files.some((file) => matchesGlob(file, glob)))) &&
			(datasources === undefined ||
				datasources.some((name) => ["maven", "gradle-plugin"].includes(name))) &&
			(current === undefined || !current.startsWith("/") || anyName([current], [version]))
		);
	};
	assert.ok(Array.isArray(config.packageRules));
	const rules = config.packageRules.filter(isRecord);
	const index = rules.findIndex((rule) => rule.groupName === "Spring Boot");
	const rule = rules[index];
	// The rules select on exactly these keys: any other selector could drop the Boot plugin or BOM.
	assert.ok(rule);
	assert.deepEqual(ruleSelectors(rule), ["matchDepNames", "matchManagers", "matchUpdateTypes"]);
	assert.deepEqual(rule.matchManagers, ["gradle"]);
	assert.deepEqual(rule.matchDepNames, boot.depNames);
	assert.deepEqual(rule.matchUpdateTypes, ["patch"]);
	assert.deepEqual(rule.schedule, ["* * * * *"]);
	assert.equal(rule.minimumReleaseAge, null);
	assert.equal(rule.prConcurrentLimit, 0);
	assert.equal(rule.branchConcurrentLimit, 0);
	assert.equal(rule.prHourlyLimit, 0);
	const effects = [
		"groupName",
		"schedule",
		"minimumReleaseAge",
		"dependencyDashboardApproval",
		"enabled",
		"prConcurrentLimit",
		"branchConcurrentLimit",
		"prHourlyLimit",
		"allowedVersions",
		"ignoreVersions",
	];
	const overriding = rules
		.slice(index + 1)
		.filter((later) => matchesBootPatch(later) && effects.some((key) => key in later));
	assert.deepEqual(overriding, [], "a later rule overrides the Spring Boot patch rule");
	// Renovate splits minor and patch releases at lookup, before it knows the update type.
	const separate = rules.filter(
		(candidate) => "separateMinorPatch" in candidate && matchesBootPatch(candidate),
	);
	const split = separate.at(-1);
	assert.ok(split, "a newer Boot minor hides the patch");
	assert.equal(split.separateMinorPatch, true);
	assert.deepEqual(ruleSelectors(split), ["matchDepNames", "matchManagers"]);
	assert.deepEqual(split.matchManagers, ["gradle"]);
	assert.deepEqual(split.matchDepNames, boot.depNames);
});

/** The datasources a manager's match strings extract from a file, through their `datasource` group. */
function extractedDatasources(matchStrings: string[], content: string): string[] {
	const datasources: string[] = [];
	for (const pattern of matchStrings) {
		for (const match of content.matchAll(new RegExp(pattern, "gmu"))) {
			const datasource = match.groups?.datasource;
			if (isSet(datasource)) {
				datasources.push(datasource);
			}
		}
	}
	return datasources;
}

void test("every custom manager reads every file it claims to read", async () => {
	const sources = new Map<string, string[]>([
		[
			"Track the Playwright browser image digest with its package version",
			[".github/playwright-image.json"],
		],
		["Track platform chart versions", ["deploy/platform/k3s-platform.yaml"]],
		["Track platform image tags and digests", ["deploy/platform/k3s-platform.yaml"]],
		["Track the one-host k3s release", ["deploy/platform/k3s-platform.yaml"]],
		["Track the agent-sandbox controller release", ["deploy/platform/k3s-agent-sandbox.yaml"]],
		[
			"Track the gVisor release of the one-host platform",
			["deploy/platform/k3s-containerd.toml.tmpl"],
		],
		["Track Dockerfile ARG version pins", ["docker/agents/pi/Dockerfile"]],
		[
			"Track CI tool release tags and asset checksums together",
			[
				".github/ci-tools/cosign.json",
				".github/ci-tools/gateway-api.json",
				".github/ci-tools/grype.json",
				".github/ci-tools/jscpd.json",
				".github/ci-tools/k3d.json",
				".github/ci-tools/kind.json",
				".github/ci-tools/kubeconform.json",
				".github/ci-tools/oasdiff.json",
				".github/ci-tools/pack.json",
				".github/ci-tools/ripgrep.json",
				".github/ci-tools/shellcheck.json",
				".github/ci-tools/syft.json",
				".github/ci-tools/trivy.json",
			],
		],
		["Track the Helm release", [".github/ci-tools/helm.json"]],
		["Track the OpenAPI Generator release", [".github/ci-tools/openapi-generator-cli.json"]],
		["Track the Zizmor CLI version", [".github/workflows/cicd.yml"]],
		["Track the buildpacks run image", [".github/workflows/cicd.yml"]],
		[
			"Track the builder and buildpack images in the project descriptor",
			["server/application/project.toml"],
		],
		["Track the Node.js pin in devEngines", ["package.json"]],
		["Track the pnpm pin in devEngines", ["package.json"]],
		["Track release image tags and digests", ["security/release-images.json"]],
		[
			"Track the advisory snapshot that pull requests and merge groups scan against",
			["security/advisory-database.json"],
		],
		[
			"Track the Grype database of the advisory snapshot, whose digest is its URL with the checksum",
			["security/advisory-database.json"],
		],
		["Track the isolated Semgrep scanner image", [".github/workflows/semgrep.yml"]],
		["Track the image that the pinned Scorecard action runs", [".github/workflows/scorecard.yml"]],
		["Track the TruffleHog scanner image", [".github/workflows/ci-security-scan.yml"]],
		[
			"Track the Kubernetes node images of the cluster legs",
			[".github/workflows/ci-kubernetes.yml"],
		],
	]);
	assert.ok(Array.isArray(config.customManagers));
	assert.ok(config.customManagers.every(isRecord));
	assert.deepEqual(
		new Set(config.customManagers.map((manager) => manager.description)),
		new Set(sources.keys()),
	);
	for (const manager of config.customManagers) {
		if (typeof manager.description !== "string") {
			throw new TypeError("manager description");
		}
		const { description } = manager;
		assert.ok(Array.isArray(manager.matchStrings), `${description} declares no matchStrings`);
		assert.ok(
			manager.matchStrings.every((pattern) => typeof pattern === "string"),
			`${description} declares a matchStrings entry that is not a string`,
		);
		assert.ok(
			Array.isArray(manager.managerFilePatterns),
			`${description} declares no managerFilePatterns`,
		);
		assert.ok(
			manager.managerFilePatterns.every((pattern) => typeof pattern === "string"),
			`${description} declares a managerFilePatterns entry that is not a string`,
		);
		const files = sources.get(description);
		assert.ok(files);
		const datasources = new Set(
			typeof manager.datasourceTemplate === "string" ? [manager.datasourceTemplate] : [],
		);
		for (const file of files) {
			assert.ok(
				// `managerFilePatterns` accepts a glob as well as a `/`-delimited regex; only the
				// latter survives the slice, so anything else is not a pattern this check can read.
				manager.managerFilePatterns.some(
					(pattern) =>
						pattern.startsWith("/") &&
						pattern.endsWith("/") &&
						new RegExp(pattern.slice(1, -1), "u").test(file),
				),
				`${description} does not select ${file}`,
			);
			const content = await readFile(file, "utf8");
			assert.ok(
				manager.matchStrings.some((pattern) => new RegExp(pattern, "mu").test(content)),
				`${description} no longer extracts a dependency from ${file}`,
			);
			// Only dependencies this manager extracts matter; a file may have several managers.
			for (const datasource of extractedDatasources(manager.matchStrings, content)) {
				datasources.add(datasource);
			}
		}
		if ([...datasources].some((datasource) => RELEASE_TAG_DATASOURCES.has(datasource))) {
			// Most projects tag `v1.2.3`; gVisor tags `release-20261102.0`.
			assert.ok(
				(typeof manager.extractVersionTemplate === "string" &&
					/^\^(?:v|release-)\(\?<version>\.\*\)\$$/u.test(manager.extractVersionTemplate)) ||
					manager.matchStrings.some((pattern) => pattern.includes("(?<extractVersion>")),
				`${description} reads release tags without stripping their prefix`,
			);
		}
	}
});

void test("the tools vite-plus bundles move only with vite-plus", () => {
	assert.ok(Array.isArray(config.packageRules));
	const rules = config.packageRules.filter(isRecord);
	const frozen = rules.find(
		(rule) => Array.isArray(rule.matchDepNames) && rule.matchDepNames.includes("oxlint"),
	);
	assert.ok(frozen, "a rule must disable the bundled tools");
	assert.ok(Array.isArray(frozen.matchDepNames));
	// The set Renovate leaves alone is the set gate:toolchain holds to the bundle, no more, no less.
	assert.deepEqual(new Set(frozen.matchDepNames), new Set(Object.keys(BUNDLED_PINS)));
	const bump = rules.find(
		(rule) => Array.isArray(rule.matchDepNames) && rule.matchDepNames.includes("vite-plus"),
	);
	assert.ok(bump, "the vite-plus bump must say what to run");
	assert.match(String(bump.prBodyNotes), /sync:toolchain-pins/u);
});

void test("each update of a package in the Fumadocs exception row waits for a maintainer to examine the row", async () => {
	const page = await readFile("docs/contributor/dependencies.mdx", "utf8");
	const row = page.split("\n").find((line) => line.startsWith("| `fumadocs-core`"));
	assert.ok(
		row !== undefined,
		"docs/contributor/dependencies.mdx has the Fumadocs row under Exceptions to the bar",
	);
	const packages = [...(row.split("|")[1] ?? "").matchAll(/`(?<name>[^`]+)`/gu)].map(
		(match) => match.groups?.name ?? "",
	);
	assert.ok(packages.length > 1);
	assert.ok(Array.isArray(config.packageRules));
	const rule = config.packageRules
		.filter(isRecord)
		.find(
			(candidate) =>
				Array.isArray(candidate.addLabels) && candidate.addLabels.includes("supply-chain-review"),
		);
	assert.ok(rule, "a package rule adds the supply-chain-review label");
	const names: unknown = rule.matchPackageNames;
	assert.ok(Array.isArray(names) && names.every((name) => typeof name === "string"));
	assert.deepEqual(names.toSorted(), packages.toSorted());
	assert.equal(rule.automerge, false);
	const anchor = "https://docs.hephaestus.build/contributor/dependencies#exceptions-to-the-bar";
	const notes = (value: unknown) =>
		Array.isArray(value) && value.some((note) => typeof note === "string" && note.includes(anchor));
	assert.ok(notes(rule.prBodyNotes));
	// Four of the packages are transitive, so only lockfile maintenance moves them on its own.
	assert.ok(isRecord(config.lockFileMaintenance));
	assert.ok(notes(config.lockFileMaintenance.prBodyNotes));
});

void test("catalog packages keep their batch, the React hold and one TypeScript update", () => {
	assert.ok(Array.isArray(config.packageRules));
	const rules = config.packageRules.filter(isRecord);
	const matching = (predicate: (rule: Record<string, unknown>) => boolean) =>
		rules.findLast(predicate);
	const catalog = matching(
		(rule) =>
			Array.isArray(rule.matchDepTypes) && rule.matchDepTypes.includes("pnpm.catalog.default"),
	);
	assert.equal(catalog?.groupName, "webapp and extension dependencies");
	const react = matching(
		(rule) => Array.isArray(rule.matchPackageNames) && rule.matchPackageNames.includes("react"),
	);
	assert.equal(react?.allowedVersions, "<19.3");
	const typescript = matching(
		(rule) =>
			Array.isArray(rule.matchPackageNames) &&
			rule.matchPackageNames.includes("typescript") &&
			Array.isArray(rule.matchFileNames) &&
			rule.matchFileNames.includes("pnpm-workspace.yaml"),
	);
	assert.deepEqual(typescript?.matchFileNames, [
		"pnpm-workspace.yaml",
		"docker/agents/pi/package.json",
	]);
});

void test("Renovate never moves the Ichnaea pin: only the pin step, after verify-build, does", async () => {
	assert.ok(Array.isArray(config.packageRules));
	const rules = config.packageRules.filter(isRecord);
	// Renovate gives a github: specifier the repository as its package name and keeps the manifest key as its
	// dependency name, so only matchDepNames reaches it.
	const held = rules.find(
		(rule) =>
			Array.isArray(rule.matchDepNames) && rule.matchDepNames.includes("@hephaestus-build/ichnaea"),
	);
	assert.ok(held, "a rule must hold the Ichnaea pin");
	assert.equal(held.enabled, false);
	assert.match(String(held.description), /verify-build/u);
	// The pin is a commit of the build branch, never a range or a branch name that moves by itself.
	const manifest: unknown = parseJson(await readFile("package.json", "utf8"));
	assert.ok(isRecord(manifest) && isRecord(manifest.devDependencies));
	assert.match(
		String(manifest.devDependencies["@hephaestus-build/ichnaea"]),
		/^github:hephaestus-build\/ichnaea#[0-9a-f]{40}$/u,
	);
});

// The merge queue tests every update on the current main, so a rebase on each new commit of main
// only reruns the pull request's CI.
void test("Renovate rebases a pull request only when it conflicts with main", () => {
	assert.equal(config.rebaseWhen, "conflicted");
});
