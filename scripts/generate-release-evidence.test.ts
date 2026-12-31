import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { describe, test } from "node:test";
import { setImmediate } from "node:timers/promises";

import {
	buildManifest,
	captureSubjects,
	evidenceStem,
	PLATFORMS,
	planEvidenceImages,
	planEvidenceSubjects,
	planPlatformImages,
	type PlatformImage,
	readPlatformPlan,
} from "./generate-release-evidence.ts";
import { asArray, asRecord, asString, readJsonFile } from "./lib/json.ts";
import { planSubjects } from "./scan-main-images.ts";
import { bundledSubjects, platformPins, platformPlan } from "./scan-platform-images.ts";
import { validateManifest } from "./verify-release-evidence.ts";

const NAMESPACE = "ghcr.io/hephaestus-build";
const INDEX = `sha256:${"a".repeat(64)}`;
const platformDigest = (image: { image: string }, platform: string): string =>
	`sha256:${Buffer.from(`${image.image}${platform}`).toString("hex").padEnd(64, "0").slice(0, 64)}`;

async function inventory(): Promise<unknown> {
	return JSON.parse(await readFile("security/release-images.json", "utf8"));
}

/** Two installer platform images: one pinned by digest, one k3s-bundled image resolved from its tag. */
const PLATFORM_IMAGES: PlatformImage[] = [
	{
		image: "platform-traefik",
		indexDigest: `sha256:${"b".repeat(64)}`,
		repository: "docker.io/library/traefik",
	},
	{
		image: "k3s-klipper-helm",
		indexDigest: `sha256:${"c".repeat(64)}`,
		repository: "docker.io/rancher/klipper-helm",
		tag: "v0.13.3-build20261021",
	},
];
const platformInventory = (images: readonly PlatformImage[] = PLATFORM_IMAGES) => ({
	schemaVersion: 1,
	images,
});
const platformSubjects = (images: readonly PlatformImage[] = PLATFORM_IMAGES) =>
	planEvidenceSubjects(
		images.map(({ image, indexDigest, repository }) => ({
			image,
			indexDigest,
			provenance: "platform" as const,
			repository,
		})),
		platformDigest,
	);

async function evidenceImages(): Promise<ReturnType<typeof planEvidenceImages>> {
	const document = await inventory();
	return planEvidenceImages(
		planSubjects(document, NAMESPACE, "run-1-1").map(({ image, repository }) => ({
			image,
			indexDigest: INDEX,
			repository,
		})),
		document,
	);
}

void describe("the release evidence generator", () => {
	void test("emits a manifest the release evidence gate accepts, for the committed inventory", async () => {
		// The parity that matters is not that two lists agree, but that the only generator the
		// release and the pre-merge preflight have produces exactly the subject set the gate demands.
		// validateManifest rejects a manifest whose subjects are not exactly the inventory, on exactly
		// the two platforms, in canonical order — so an image added to security/release-images.json
		// and not to the generator, or the reverse, fails here rather than mid-release.
		const document = await inventory();
		const manifest = buildManifest(
			planEvidenceSubjects(await evidenceImages(), platformDigest),
			{
				commit: "f".repeat(40),
				durationSeconds: 12,
				generatedAt: "2026-09-02T00:00:00Z",
				release: "v0.75.0",
			},
			platformSubjects(),
		);
		const validated = validateManifest(manifest, document, NAMESPACE, platformInventory());
		assert.equal(validated.platformSubjects.length, 4);
		assert.ok(validated.subjects.every(({ provenance }) => provenance !== "platform"));
		// The schema stays 1, so the verifier of each release that hosts run accepts the new keys.
		assert.equal(manifest.schemaVersion, 1);
		assert.equal(manifest.bundledNpmSbom, 2);
		assert.equal(manifest.platformEvidence, 1);
		assert.equal(manifest.sourceSbom, 1);
	});

	void test("a manifest that declares platform evidence carries all of it, and one without carries none", async () => {
		const document = await inventory();
		const chart = planEvidenceSubjects(await evidenceImages(), platformDigest);
		const metadata = {
			commit: "f".repeat(40),
			durationSeconds: 12,
			generatedAt: "2026-09-02T00:00:00Z",
			release: "v0.75.0",
		};
		const full = buildManifest(chart, metadata, platformSubjects());
		const refused = (value: unknown, platform?: unknown) =>
			assert.throws(() => validateManifest(value, document, NAMESPACE, platform));
		// A partial set fails: no platform inventory, no platform subjects, or one platform missing.
		refused(full);
		refused({ ...full, platformSubjects: undefined }, platformInventory());
		refused(
			{
				...full,
				platformSubjects: full.platformSubjects.filter(
					({ platform }) => platform !== "linux/arm64",
				),
			},
			platformInventory(),
		);
		// A platform image that the inventory does not list, or one moved into the chart subjects, fails.
		refused(full, platformInventory(PLATFORM_IMAGES.slice(0, 1)));
		refused(
			{ ...full, subjects: [...full.subjects, ...full.platformSubjects], platformSubjects: [] },
			platformInventory(),
		);
		// Without the key, platform evidence is absent: stray subjects or a stray inventory fail.
		const {
			platformEvidence: _platformEvidence,
			platformSubjects: _platformSubjects,
			...historical
		} = full;
		assert.deepEqual(validateManifest(historical, document, NAMESPACE).platformSubjects, []);
		refused({ ...historical, platformSubjects: full.platformSubjects });
		refused(historical, platformInventory());
	});

	void test("a platform image that a chart image already covers is evidenced once, under the chart", async () => {
		const chart = await evidenceImages();
		const [first] = chart;
		assert.ok(first !== undefined);
		const shared = {
			image: "platform-shared",
			indexDigest: first.indexDigest,
			repository: first.repository,
		};
		assert.deepEqual(planPlatformImages([shared, ...PLATFORM_IMAGES], chart), PLATFORM_IMAGES);
		// A platform image that reuses a chart image's name for different content is refused, not merged.
		assert.throws(
			() =>
				planPlatformImages(
					[
						{
							image: first.image,
							indexDigest: `sha256:${"d".repeat(64)}`,
							repository: "docker.io/other/image",
						},
					],
					chart,
				),
			/names both a chart image and a different platform image/u,
		);
	});

	void test("evidences both platforms of every image, first-party and upstream alike", async () => {
		const images = await evidenceImages();
		assert.deepEqual(images.map(({ image }) => image).toSorted(), [
			"alertmanager",
			"postgres",
			"postgres-exporter",
			"runtime",
			"server",
			"victoria-metrics",
			"vmalert",
		]);
		// The upstream half keeps the digest the inventory pins rather than one resolved from a tag:
		// the release promotes that artefact, and a tag names whatever it points at today.
		const upstream = images.filter(({ provenance }) => provenance === "upstream");
		assert.equal(upstream.length, 4);
		for (const image of upstream) {
			assert.match(image.indexDigest, /^sha256:[a-f0-9]{64}$/u);
		}

		const subjects = planEvidenceSubjects(images, platformDigest);
		assert.equal(subjects.length, images.length * 2);
		assert.deepEqual([...PLATFORMS], ["linux/amd64", "linux/arm64"]);
		for (const platform of PLATFORMS) {
			assert.equal(
				subjects.filter((subject) => subject.platform === platform).length,
				images.length,
			);
		}
	});

	void test("refuses a subject whose platform digest the registry did not answer for", async () => {
		const images = await evidenceImages();
		assert.throws(() => planEvidenceSubjects(images, () => ""), /digest is malformed: <empty>/u);
		assert.throws(() => planEvidenceSubjects(images, () => "sha256:nope"), /digest is malformed/u);
	});

	void test("names each subject's documents the way the verifier reads them back", () => {
		assert.equal(evidenceStem({ image: "server", platform: "linux/amd64" }), "server-linux-amd64");
		assert.equal(
			evidenceStem({ image: "vmalert", platform: "linux/arm64" }),
			"vmalert-linux-arm64",
		);
	});
});

/** Where the web app keeps the `package.json` of one bundled package at 19.2.0. */
const bundled = (name: string) => `.vite/packages/${name}%4019.2.0/package.json`;

/**
 * The start of a stub tool: it logs the call, and the call that FAIL names, as `trivy 1` for the first Trivy call, ends
 * with FAIL_STDERR.
 */
const call = (tool: string) => `#!/bin/sh
printf '%s\\n' ${tool} >> "$CALLS"
if [ "$FAIL" = "${tool} $(grep -c '^${tool}$' "$CALLS")" ]; then printf '%s\\n' "$FAIL_STDERR" >&2; exit 1; fi
`;

void test(
	"one combined scan supplies both evidence reports, the server's web app is evidenced, and scanner failures stay fatal",
	{ skip: process.platform === "win32" },
	async (context) => {
		const directory = await mkdtemp(path.join(tmpdir(), "combined-evidence-"));
		context.after(async () => rm(directory, { recursive: true, force: true }));
		// An image scan writes SYFT_JSON; the scan of the extracted web app, a directory, writes WEB_APP_JSON.
		const syftScript = `${call("syft")}case "$1" in dir:*) inventory=$WEB_APP_JSON ;; *) inventory=$SYFT_JSON ;; esac
for argument in "$@"; do
  case "$argument" in
    syft-json=*) printf '%s' "$inventory" > "\${argument#syft-json=}" ;;
  esac
done
`;
		await writeFile(path.join(directory, "syft"), syftScript, { mode: 0o755 });
		// The server image runs the pinned JRE; Grype matches nothing against it.
		await writeFile(
			path.join(directory, "grype"),
			`#!/bin/sh\nif [ "$1" = db ]; then printf '[]'; else printf '{"matches":[]}'; fi\n`,
			{
				mode: 0o755,
			},
		);
		const pin = asRecord(
			await readJsonFile(".github/ci-tools/buildpack-liberica-jre.json"),
			"JRE pin",
		);
		const pinnedJre = asString(pin.version, "JRE pin version").replace("_", "+");
		const imageInventory = {
			files: [],
			artifacts: [
				{
					name: "openjdk",
					version: `${pinnedJre}-LTS`,
					foundBy: "java-jvm-cataloger",
					locations: [{ path: "/layers/paketo-buildpacks_bellsoft-liberica/jre/release" }],
					cpes: [
						{
							cpe: `cpe:2.3:a:oracle:openjdk:${pinnedJre.slice(0, pinnedJre.indexOf("+"))}:*:*:*:*:*:*:*`,
						},
					],
				},
			],
		};
		await writeFile(
			path.join(directory, "trivy"),
			`${call("trivy")}kind=$1
[ "$kind" = image ] || [ "$kind" = rootfs ] || exit 89
if [ "$kind" = image ]; then [ "$2" = --image-src ] && [ "$3" = remote ] || exit 88; shift 2; fi
[ "$2" = --skip-db-update ] && [ "$3" = --skip-java-db-update ] && [ "$4" = --cache-backend ] && [ "$5" = memory ] || exit 90
shift 5
[ "$1" = --scanners ] && [ "$2" = vuln,license ] && [ "$3" = --list-all-pkgs ] && [ "$4" = --format ] && [ "$5" = json ] && [ "$6" = --output ] || exit 91
printf '%s\\n' "$kind" >> "$SCAN_LOG"
[ "$SCAN_EXIT" = 0 ] || exit "$SCAN_EXIT"
if [ "$kind" = image ]; then
  printf '%s' '{"Results":[{"Type":"jar","Packages":[{"Name":"example","Version":"1.2.3"}],"Vulnerabilities":[{"VulnerabilityID":"CVE-example"}],"Licenses":[{"Name":"MIT"}]}]}' > "$7"
else
  printf '%s' '{"Results":[{"Type":"node-pkg","Packages":[{"Name":"react","Version":"19.2.0","FilePath":"${bundled("react")}"},{"Name":"react-dom","Version":"19.2.0","FilePath":"${bundled("react-dom")}"}]}]}' > "$7"
fi
`,
			{ mode: 0o755 },
		);
		// The image holds a jar; the jar holds the web app unless NO_WEB_APP is set.
		await writeFile(
			path.join(directory, "docker"),
			`${call("docker")}case "$1" in create) printf '%s\\n' container ;; cp) : > "$3" ;; esac
`,
			{ mode: 0o755 },
		);
		await writeFile(
			path.join(directory, "unzip"),
			`#!/bin/sh
# As unzip does, create only the last directory of the destination.
mkdir "$5" 2>/dev/null || [ -d "$5" ] || { echo "checkdir: cannot create extraction directory: $5" >&2; exit 3; }
[ "$NO_WEB_APP" = true ] || { mkdir -p "$5/web-app"; : > "$5/web-app/index.html"; }
`,
			{ mode: 0o755 },
		);
		const subjects = planEvidenceSubjects(await evidenceImages(), platformDigest);
		const subject = subjects.find((entry) => entry.image === "server");
		assert.ok(subject);
		const webAppInventory = (names: readonly string[]) => ({
			files: names.map((name) => ({ location: { path: `/${bundled(name)}` } })),
			artifacts: names.map((name) => ({
				name,
				version: "19.2.0",
				type: "npm",
				foundBy: "javascript-package-cataloger",
				locations: [{ path: `/${bundled(name)}` }],
			})),
		});
		const scanLog = path.join(directory, "scans");
		const calls = path.join(directory, "calls");
		const invoke = (
			exit: string,
			webApp: unknown = webAppInventory(["react", "react-dom"]),
			environment: Record<string, string> = {},
		) =>
			spawnSync(
				process.execPath,
				[
					"--input-type=module",
					"-e",
					`
import { captureSubject } from ${JSON.stringify(new URL("generate-release-evidence.ts", import.meta.url).href)};
await captureSubject(${JSON.stringify(subject)}, ${JSON.stringify(directory)}, async (milliseconds) => console.info("waited", milliseconds));
`,
				],
				{
					env: {
						...process.env,
						PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
						CALLS: calls,
						SCAN_LOG: scanLog,
						SCAN_EXIT: exit,
						SYFT_JSON: JSON.stringify(imageInventory),
						WEB_APP_JSON: JSON.stringify(webApp),
						...environment,
					},
					encoding: "utf8",
				},
			);
		const success = invoke("0");
		assert.equal(success.status, 0, success.stderr);
		assert.equal(await readFile(scanLog, "utf8"), "image\nrootfs\n");
		const prefix = path.join(directory, evidenceStem(subject));
		const readTimings = async () => {
			const profile = asRecord(await readJsonFile(`${prefix}.timings.json`), "profile");
			assert.deepEqual(profile.subject, subject);
			assert.ok(Array.isArray(profile.timings));
			return profile.timings.map((entry: unknown) => {
				const timing = asRecord(entry, "timing");
				assert.equal(typeof timing.durationSeconds, "number");
				assert.ok(Number.isFinite(timing.durationSeconds));
				assert.ok(Number(timing.durationSeconds) >= 0);
				return { tool: timing.tool, success: timing.success };
			});
		};
		assert.deepEqual(await readTimings(), [
			{ tool: "syft", success: true },
			{ tool: "trivy", success: true },
			{ tool: "jvm-runtime", success: true },
			{ tool: "syft", success: true },
			{ tool: "trivy", success: true },
		]);
		assert.equal(
			await readFile(`${prefix}.license.json`, "utf8"),
			await readFile(`${prefix}.trivy.json`, "utf8"),
		);
		assert.match(await readFile(`${prefix}.license.json`, "utf8"), /CVE-example/u);
		assert.match(await readFile(`${prefix}.license.json`, "utf8"), /MIT/u);
		// The web app's inventory and scan sit beside the image's, under the same stem.
		assert.deepEqual(
			await readJsonFile(`${prefix}.web-app.syft.json`),
			webAppInventory(["react", "react-dom"]),
		);
		assert.match(await readFile(`${prefix}.web-app.trivy.json`, "utf8"), /react-dom/u);
		// The server's evidence names both: its Java runtime in the image's report, and its web app beside it.
		const imageReport = asRecord(await readJsonFile(`${prefix}.trivy.json`), "Trivy report");
		assert.ok(
			asArray(imageReport.Results, "Trivy results").some(
				(result) => asRecord(result, "Trivy result").Type === "jvm",
			),
		);
		// A web app inventory without the bundle, or without a package that every build bundles, fails before its scan.
		for (const [webApp, reason] of [
			[{ files: [], artifacts: [] }, /no bundled npm/u],
			[webAppInventory(["react-dom"]), /has no bundled react/u],
		] as const) {
			await writeFile(scanLog, "");
			const missingBundle = invoke("0", webApp);
			assert.notEqual(missingBundle.status, 0);
			assert.match(missingBundle.stderr, reason);
			assert.equal(
				await readFile(scanLog, "utf8"),
				"image\n",
				"Trivy must not scan the web app after missing bundle evidence",
			);
		}
		// A server image whose jar carries no web app cannot be evidenced.
		const noWebApp = invoke("0", undefined, { NO_WEB_APP: "true" });
		assert.notEqual(noWebApp.status, 0);
		assert.match(noWebApp.stderr, /carries no web app in \/workspace\/runner\.jar/u);
		// Each read of the image from its registry is repeated after a dropped connection, and only then.
		const dropped = `2026-12-19T08:07:13Z	INFO	[vuln] Vulnerability scanning is enabled
2026-12-19T08:07:14Z	FATAL	Fatal error	run error: image scan error: scan error: scan failed: failed analysis: analyze error: pipeline error: failed to analyze layer (sha256:10): walk error: failed to extract the archive: unexpected EOF`;
		// The count is no HTTP 5xx.
		const refused = `2026-12-19T08:07:13Z	INFO	Number of language-specific files	num=512
2026-12-19T08:07:14Z	FATAL	Fatal error	run error: image scan error: unable to find the specified image "ghcr.io/o/server" in ["remote"]: 1 error occurred:
	* remote error: GET https://ghcr.io/v2/o/server/manifests/sha256:10: UNAUTHORIZED: authentication required`;
		for (const [read, stderr, repeated] of [
			["syft 1", dropped, true],
			["trivy 1", dropped, true],
			["syft 2", dropped, true],
			["docker 1", dropped, true],
			["syft 1", refused, false],
			["trivy 1", refused, false],
			["syft 2", refused, false],
			["docker 1", refused, false],
			// The scans of the extracted web app read local files.
			["syft 3", dropped, false],
			["trivy 2", dropped, false],
		] as const) {
			await writeFile(calls, "");
			const attempt = invoke("0", undefined, { FAIL: read, FAIL_STDERR: stderr });
			const label = `${read}: ${stderr}\n${attempt.stderr}`;
			const [tool = "", nth] = read.split(" ");
			const called = await readFile(calls, "utf8");
			const made = called.split("\n").filter((name) => name === tool);
			const waits = attempt.stdout.split("\n").filter((line) => line.startsWith("waited"));
			if (repeated) {
				assert.equal(attempt.status, 0, label);
				assert.deepEqual(waits, ["waited 30000"], label);
			} else {
				assert.notEqual(attempt.status, 0, label);
				assert.deepEqual(waits, [], label);
				assert.equal(made.length, Number(nth), label);
			}
		}
		await writeFile(scanLog, "");
		const failed = invoke("17");
		assert.notEqual(failed.status, 0);
		assert.match(failed.stderr, /Command failed: trivy image/u);
		assert.deepEqual(await readTimings(), [
			{ tool: "syft", success: true },
			{ tool: "trivy", success: false },
		]);
		await writeFile(path.join(directory, "syft"), "#!/bin/sh\nexit 23\n", { mode: 0o755 });
		const failedInventory = invoke("0");
		assert.notEqual(failedInventory.status, 0);
		assert.match(failedInventory.stderr, /Command failed: syft/u);
		assert.deepEqual(await readTimings(), [{ tool: "syft", success: false }]);
		assert.equal(await readFile(scanLog, "utf8"), "image\n");
		await writeFile(path.join(directory, "syft"), syftScript, { mode: 0o755 });
		await rm(`${prefix}.timings.json`);
		await mkdir(`${prefix}.timings.json`);
		const unavailableProfile = invoke("0");
		assert.equal(unavailableProfile.status, 0, unavailableProfile.stderr);
		assert.match(unavailableProfile.stderr, /Could not save advisory timings/u);
		assert.notEqual(invoke("17").status, 0, "Profiling must not mask a scanner failure");
		await rm(`${prefix}.trivy.json`);
		await writeFile(path.join(directory, "trivy"), "#!/bin/sh\nexit 0\n", { mode: 0o755 });
		assert.notEqual(invoke("0").status, 0, "A successful scanner without a report must fail");
	},
);

void test("captures every subject with at most three in flight", async () => {
	const subjects = planEvidenceSubjects(await evidenceImages(), platformDigest);
	const completed: string[] = [];
	let active = 0;
	let peak = 0;
	await captureSubjects(subjects, async (subject) => {
		active += 1;
		peak = Math.max(peak, active);
		await Promise.resolve();
		completed.push(evidenceStem(subject));
		active -= 1;
	});
	assert.equal(peak, 3);
	assert.deepEqual(completed.toSorted(), subjects.map(evidenceStem).toSorted());
});

void test("fills free slots while an earlier subject is still running", async () => {
	const subjects = planEvidenceSubjects(await evidenceImages(), platformDigest);
	const first = Promise.withResolvers<undefined>();
	const started: string[] = [];
	const capture = captureSubjects(subjects, async (subject) => {
		started.push(evidenceStem(subject));
		if (subject === subjects[0]) {
			await first.promise;
		}
	});
	try {
		await setImmediate();
		assert.deepEqual(started, subjects.map(evidenceStem));
	} finally {
		first.resolve(undefined);
		await capture;
	}
});

void test("stops starting subjects after a failure, waits for running captures and names their errors", async () => {
	const subjects = planEvidenceSubjects(await evidenceImages(), platformDigest);
	const first = Promise.withResolvers<undefined>();
	const second = Promise.withResolvers<undefined>();
	const third = Promise.withResolvers<undefined>();
	const pending = [first, second, third];
	const firstSubject = subjects[0];
	const thirdSubject = subjects[2];
	assert.ok(firstSubject !== undefined && thirdSubject !== undefined);
	const failedFirst = new Error("first scanner failed");
	const failedThird = new Error("third scanner failed");
	let captures = 0;
	let settled = false;
	const capture = captureSubjects(subjects, async () => {
		const gate = pending[captures];
		captures += 1;
		await gate?.promise;
	});
	async function outcome(): Promise<unknown> {
		try {
			await capture;
			return undefined;
		} catch (error) {
			return error;
		} finally {
			settled = true;
		}
	}
	const finished = outcome();
	try {
		assert.equal(captures, 3);
		first.reject(failedFirst);
		await setImmediate();
		second.resolve(undefined);
		await setImmediate();
		assert.equal(settled, false);
		assert.equal(captures, 3);
	} finally {
		first.resolve(undefined);
		second.resolve(undefined);
		third.reject(failedThird);
		await finished;
	}
	const reason = await finished;
	assert.ok(reason instanceof AggregateError);
	const errors: unknown[] = reason.errors;
	const named = errors.map((error) => {
		assert.ok(error instanceof Error);
		return { message: error.message, cause: error.cause };
	});
	assert.deepEqual(named, [
		{ message: `${evidenceStem(firstSubject)}: ${String(failedFirst)}`, cause: failedFirst },
		{ message: `${evidenceStem(thirdSubject)}: ${String(failedThird)}`, cause: failedThird },
	]);
});

void test("the evidence reads the platform plan that the planner writes, and refuses a malformed one", async () => {
	const pins = platformPins(await readFile("deploy/platform/k3s-platform.yaml", "utf8"));
	const subjects = [
		...pins.subjects,
		...bundledSubjects("docker.io/rancher/mirrored-pause:3.10.2\n"),
	];
	// The plan crosses jobs as a file, so it is read back from its JSON text.
	const text = JSON.stringify(platformPlan(subjects));
	const plan: unknown = JSON.parse(text);
	assert.deepEqual(
		readPlatformPlan(plan),
		subjects.map(({ image, repository, reference }) => ({ image, repository, reference })),
	);

	const k3s = {
		image: "k3s",
		repository: "docker.io/rancher/k3s",
		reference: "docker.io/rancher/k3s:v1.37.2-k3s1",
	};
	const refused: [unknown, RegExp][] = [
		[{ schemaVersion: 2, subjects: [k3s] }, /schema version 1/u],
		[{ schemaVersion: 1, subjects: [] }, /empty or has no k3s subjects/u],
		[
			{
				schemaVersion: 1,
				subjects: [
					{
						...k3s,
						image: "traefik",
						repository: "docker.io/traefik",
						reference: "docker.io/traefik:v3",
					},
				],
			},
			/no k3s subjects/u,
		],
		[{ schemaVersion: 1, subjects: [k3s, k3s] }, /names an image twice/u],
		// A reference must name the subject's own repository, by digest or by tag.
		[
			{ schemaVersion: 1, subjects: [{ ...k3s, reference: "evil.example/k3s:v1" }] },
			/is malformed/u,
		],
		[{ schemaVersion: 1, subjects: [{ ...k3s, image: "K3s" }] }, /is malformed/u],
	];
	for (const [value, message] of refused) {
		assert.throws(() => readPlatformPlan(value), message);
	}
});
