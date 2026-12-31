import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { test } from "node:test";

import { data, Evaluator, Lexer, Parser } from "@actions/expressions";
import { Minimatch } from "minimatch";
import { isMap, isSeq, parseDocument } from "yaml";

import { pathFilters } from "./check-affected.ts";
import {
	bashRunsRunnerSteps,
	expandExpressions,
	jobRuns,
	jobsOf,
	needsOf,
	render,
	runScript,
	runStep,
	databaseWorkers,
} from "./ci-contract-support.ts";

// The Kubernetes legs and the release preflight install every image under the
// run's commit. Jobs put an image there by building it, by reusing the merge group's build on a push,
// or by aliasing it, under conditions that differ per event. A combination where none runs fails only
// in the run that meets it, often a later pull request's merge group, so this test evaluates the
// workflow's own conditions for every combination instead. An alias base here is a published commit;
// resolve-alias-base.test.ts owns whether the resolver returns only such a commit.

const cicd = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
const building = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
const publishing = parseDocument(
	await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
);

const functions = [
	{ name: "cancelled", minArgs: 0, maxArgs: 0, call: () => new data.BooleanData(false) },
];
const parsed = new Map<string, ReturnType<Parser["parse"]>>();

function dictionary(context: Record<string, unknown>): data.Dictionary {
	const converted: unknown = JSON.parse(JSON.stringify(context), data.reviver);
	assert.ok(converted instanceof data.Dictionary);
	return converted;
}

function evaluate(source: unknown, names: string[], context: data.Dictionary): string {
	assert.ok(typeof source === "string", `cannot evaluate ${String(source)}`);
	const key = `${names.join(",")}\n${source}`;
	let expression = parsed.get(key);
	if (expression === undefined) {
		expression = new Parser(
			new Lexer(source.trim().replaceAll(/^\$\{\{\s*|\s*\}\}$/gu, "")).lex().tokens,
			names,
			functions,
		).parse();
		parsed.set(key, expression);
	}
	return new Evaluator(expression, context, new Map(functions.map((entry) => [entry.name, entry])))
		.evaluate()
		.coerceString();
}

const IMAGES = {
	server: "application_server_changed",
	runtime: "runtime_image_changed",
	postgres: "postgres_image_changed",
} as const;

// The filters, as the workflow states them. paths-filter's `some-with-excludes`: a file matches a
// filter when it matches a pattern and no `!` pattern.
const filterStep = (() => {
	const steps = cicd.getIn(["jobs", "detect-changes", "steps"]);
	assert.ok(isSeq(steps));
	const step = steps.items.find((item) => isMap(item) && item.get("id") === "filter");
	assert.ok(isMap(step));
	return step;
})();
assert.equal(filterStep.getIn(["with", "predicate-quantifier"]), "some-with-excludes");

function compile(pattern: string) {
	return new Minimatch(pattern, { dot: true });
}

const MATCHERS = Object.entries(
	pathFilters(await readFile(".github/workflows/cicd.yml", "utf8")),
).map(([name, patterns]) => ({
	name,
	include: patterns.filter((pattern) => !pattern.startsWith("!")).map(compile),
	exclude: patterns
		.filter((pattern) => pattern.startsWith("!"))
		.map((pattern) => compile(pattern.slice(1))),
}));

function filterOutputs(paths: readonly string[]): Record<string, string> {
	return Object.fromEntries(
		MATCHERS.map(({ name, include, exclude }) => [
			name,
			String(
				paths.some(
					(path) =>
						include.some((pattern) => pattern.match(path)) &&
						!exclude.some((pattern) => pattern.match(path)),
				),
			),
		]),
	);
}

// One changed file per kind of change that selects an image or a consumer. A bot's pull request
// carries no changeset, so `.changeset/**` is one of them rather than always present.
const PATHS = [
	"deploy/chart/hephaestus/values.yaml",
	".github/workflows/ci-kubernetes.yml",
	".github/actions/setup-kubernetes-tools/action.yml",
	"scripts/kubernetes-cluster.ts",
	"server/application/src/main/java/de/tum/cit/aet/hephaestus/mentoring/runtime/MentorRuntime.java",
	"server/application/src/main/resources/application.yml",
	"server/application/src/test/java/de/tum/cit/aet/hephaestus/ExampleTest.java",
	"runtime/Dockerfile",
	"docker/postgres/Dockerfile",
	"docker/docker-bake.hcl",
	"webapp/src/main.tsx",
	"webapp/src/main.test.tsx",
	".changeset/example.md",
	"docs/user/index.mdx",
	".github/workflows/cicd.yml",
	// What only the release checks on the change select: the drill, the runtime probe and the SBOM check.
	"scripts/chart-upgrade-drill.ts",
	"scripts/qualify-runtime-image.ts",
	"scripts/check-release-sbom.ts",
];

const VERSION_FILES = ["package.json", "CHANGELOG.md", ".changeset/example.md"];

// Every change of one to three of those files.
function changes(): string[][] {
	const all: string[][] = [];
	for (const [first, a] of PATHS.entries()) {
		all.push([a]);
		for (const [second, b] of PATHS.entries()) {
			if (second <= first) {
				continue;
			}
			all.push([a, b]);
			for (const c of PATHS.slice(second + 1)) {
				all.push([a, b, c]);
			}
		}
	}
	return all;
}

const ALL_IMAGES = JSON.stringify(Object.keys(IMAGES));

interface Case {
	eviction?: boolean;
	event: string;
	paths: string[];
	filters: Record<string, string>;
	aliasBase: string;
	images: string;
	releaseCandidate: string;
	/** On a push, the images that the merge group's run published, as a JSON list. */
	queueImages: string;
	versionBump: string;
	/** A dispatch's `release-preflight` input. */
	preflight: string;
	/** A run that builds no image, a draft that builds because of its label, or a failed image build. */
	skip: "" | "fork" | "draft" | "draft-images" | "should-skip" | "package-fails" | "docker-fails";
}

interface Settings {
	event: string;
	aliasBase: string[];
	images: string[];
	releaseCandidate: string[];
	queue: { queueImages: string; versionBump: string }[];
	preflight: string[];
	/** The runs that put no image under the commit, each tried on its own, with what the run asks for. */
	skips: { skip: Case["skip"]; releaseCandidate?: string; preflight?: string }[];
}

// Only a pull request has an `ci:images` label. A push resolves no alias base; it reuses what its merge
// group published, all of it or a part. A release candidate is the Version PR's branch or a merge
// group that bumps the version; it builds every image itself, so its alias base does not matter, and
// its diff holds the version files. A dispatch may ask for the release preflight. A fork publishes
// nothing, a draft builds only with its `ci:images` label, a skipped run builds nothing, and a failed
// build stops every job that needs it.
const NO_QUEUE = { queueImages: "[]", versionBump: "false" };
const SETTINGS: Settings[] = [
	{
		event: "pull_request",
		aliasBase: ["", "0123abc"],
		images: ["", "true", "false"],
		releaseCandidate: ["false", "true"],
		queue: [NO_QUEUE],
		preflight: ["false"],
		skips: [
			{ skip: "fork" },
			{ skip: "draft" },
			{ skip: "draft-images" },
			{ skip: "should-skip" },
			{ skip: "package-fails" },
			{ skip: "docker-fails" },
			{ skip: "docker-fails", releaseCandidate: "true" },
		],
	},
	{
		event: "merge_group",
		aliasBase: ["", "0123abc"],
		images: [""],
		releaseCandidate: ["false", "true"],
		queue: [NO_QUEUE],
		preflight: ["false"],
		skips: [
			{ skip: "package-fails" },
			{ skip: "docker-fails" },
			{ skip: "docker-fails", releaseCandidate: "true" },
		],
	},
	{
		event: "push",
		aliasBase: [""],
		images: [""],
		releaseCandidate: ["false"],
		queue: [
			NO_QUEUE,
			{ queueImages: JSON.stringify(["server"]), versionBump: "false" },
			{ queueImages: JSON.stringify(["runtime", "postgres"]), versionBump: "false" },
			{ queueImages: ALL_IMAGES, versionBump: "false" },
			{ queueImages: ALL_IMAGES, versionBump: "true" },
		],
		preflight: ["false"],
		skips: [{ skip: "docker-fails" }],
	},
	{
		event: "workflow_dispatch",
		aliasBase: [""],
		images: [""],
		releaseCandidate: ["false"],
		queue: [NO_QUEUE],
		preflight: ["false", "true"],
		skips: [{ skip: "docker-fails" }, { skip: "docker-fails", preflight: "true" }],
	},
];

/**
 * One change for each distinct result of the filters. The workflow and the model read the filters, never
 * the paths, so two changes with the same result are the same case.
 */
function distinctChanges(changed: readonly string[][]): Pick<Case, "paths" | "filters">[] {
	const byFilters = new Map<string, Pick<Case, "paths" | "filters">>();
	for (const paths of changed) {
		const outputs = filterOutputs(paths);
		const key = JSON.stringify(outputs);
		if (!byFilters.has(key)) {
			byFilters.set(key, { paths, filters: outputs });
		}
	}
	return [...byFilters.values()];
}

function* cases(): Generator<Case> {
	const all = changes();
	const changed = distinctChanges(all);
	const released = distinctChanges(all.map((paths) => [...new Set([...paths, ...VERSION_FILES])]));
	for (const { event, aliasBase, images, releaseCandidate, queue, preflight, skips } of SETTINGS) {
		const settings: Omit<Case, "event" | "paths" | "filters">[] = releaseCandidate.flatMap(
			(candidate) =>
				(candidate === "true" ? [""] : aliasBase).flatMap((base) =>
					images.flatMap((label) =>
						queue.flatMap((reuse) =>
							preflight.map((evidence) => ({
								aliasBase: base,
								images: label,
								releaseCandidate: candidate,
								...reuse,
								preflight: evidence,
								skip: "" as const,
							})),
						),
					),
				),
		);
		for (const {
			skip,
			releaseCandidate: candidate = "false",
			preflight: evidence = "false",
		} of skips) {
			settings.push({
				aliasBase: candidate === "true" ? "" : (aliasBase.at(-1) ?? ""),
				images: { "should-skip": "false", "draft-images": "true" }[skip as string] ?? "",
				releaseCandidate: candidate,
				...NO_QUEUE,
				preflight: evidence,
				skip,
			});
		}
		for (const setting of settings) {
			for (const change of setting.releaseCandidate === "true" ? released : changed) {
				yield { event, ...change, ...setting };
			}
		}
	}
}

const CONSUMERS = ["Kubernetes", "Release-preflight", "Chart-upgrade", "Runtime-qualification"];
const buildInputs = cicd.getIn(["jobs", "Build", "with"]);
assert.ok(isMap(buildInputs));

// The detect-changes outputs that these jobs read; evaluating only those keeps the test fast.
const READ = new Set(
	[
		...[
			"server-package",
			"server-test-classes",
			"vulnerability-database",
			"Image-build",
			"Docker",
			"Database-upgrade",
			"Server-image",
			...CONSUMERS,
		].map((name) => String(cicd.getIn(["jobs", name, "if"]))),
		JSON.stringify(buildInputs),
		JSON.stringify(cicd.getIn(["jobs", "Image-build", "with"])),
		JSON.stringify(cicd.getIn(["jobs", "Docker", "with"])),
		JSON.stringify(cicd.getIn(["jobs", "Security", "with"])),
	]
		.join("\n")
		.matchAll(/needs\.detect-changes\.outputs\.(?<name>[\w-]+)/gu)
		.map(({ groups }) => String(groups?.name)),
);

/** The consumers each event needs, stated from the run's facts rather than from the workflow. */
function needed(entry: Case): Record<string, boolean | undefined> {
	// A failed package may or may not leave an image missing, by whether the base is aliased; only the
	// safety assertions judge that run.
	if (entry.skip === "package-fails") {
		return {};
	}
	const fails = entry.skip === "docker-fails";
	const builtAtAll =
		!fails && entry.skip !== "draft" && entry.skip !== "fork" && entry.skip !== "should-skip";
	// A merge group that changes what the evidence reads generates it too (ci-cd.mdx § Release checks on
	// the change).
	const evidence =
		entry.releaseCandidate === "true" ||
		(entry.event === "workflow_dispatch" && entry.preflight === "true") ||
		(entry.event === "merge_group" && entry.filters["release-evidence"] === "true");
	const selects = (filter: string) => entry.event !== "push" && entry.filters[filter] === "true";
	return {
		// A push that a merge group tested runs none: the group tested the same commit. A push with no
		// merge-group run runs them all.
		Kubernetes:
			builtAtAll &&
			(entry.event === "push"
				? entry.queueImages === "[]"
				: entry.filters.kubernetes === "true" ||
					(entry.event === "workflow_dispatch" && entry.eviction === true)),
		"Release-preflight": !fails && evidence,
		"Chart-upgrade": builtAtAll && selects("chart-upgrade"),
		"Runtime-qualification": builtAtAll && (selects("runtime-qualification") || evidence),
	};
}

function run(entry: Case) {
	const github = {
		event_name: entry.event,
		repository: "hephaestus-build/Hephaestus",
		run_attempt: 1,
		event: {
			action: "synchronize",
			pull_request:
				entry.event === "pull_request"
					? {
							draft: entry.skip === "draft" || entry.skip === "draft-images",
							head: {
								sha: "head",
								repo: {
									full_name:
										entry.skip === "fork" ? "someone/Hephaestus" : "hephaestus-build/Hephaestus",
								},
							},
						}
					: undefined,
		},
	};
	const steps = {
		filter: { outputs: entry.filters },
		alias_base: { outputs: { commit: entry.aliasBase } },
		opt_in: { outputs: { images: entry.images, full: "false", light: "false" } },
		queue_run: {
			outputs: {
				complete: String(entry.queueImages === ALL_IMAGES),
				images: entry.queueImages,
				"run-id": entry.queueImages === "[]" ? "" : "1",
			},
		},
		release_candidate: { outputs: { "release-candidate": entry.releaseCandidate } },
		version_bump: { outputs: { changed: entry.versionBump } },
		rename_only: { outputs: { "rename-only": String(entry.skip === "should-skip") } },
	};
	const declared = cicd.getIn(["jobs", "detect-changes", "outputs"]);
	assert.ok(isMap(declared));
	const eventInputs = {
		"release-preflight": entry.preflight === "true",
		"eviction-drill": entry.eviction === true,
	};
	const detection = dictionary({ github, steps, inputs: eventInputs });
	const outputs = Object.fromEntries(
		declared.items
			.filter((item) => READ.has(String(item.key)))
			.map((item) => [
				String(item.key),
				evaluate(String(item.value), ["github", "steps", "inputs"], detection),
			]),
	);

	const needs: Record<string, { result: string; outputs?: Record<string, string> }> = {
		"detect-changes": { result: "success", outputs },
	};
	// A condition without a status function also needs every job it waits for to succeed.
	const job = (name: string) => {
		const condition = String(cicd.getIn(["jobs", name, "if"]));
		const waits = cicd.getIn(["jobs", name, "needs"]);
		assert.ok(isSeq(waits));
		const succeeded = waits.items.every((need) => {
			const result = needs[String(need)]?.result;
			assert.ok(
				result !== undefined,
				`${name} needs ${String(need)}, which this model does not run`,
			);
			return result === "success";
		});
		return (
			(/\b(?:always|cancelled|failure|success)\(/u.test(condition) || succeeded) &&
			evaluate(
				condition,
				["needs", "github", "inputs"],
				dictionary({ needs, github, inputs: eventInputs }),
			) === "true"
		);
	};
	// The image build waits for the Security scan, which passes in this model.
	needs.Security = { result: job("Security") ? "success" : "skipped" };
	let packageResult = "skipped";
	if (job("server-package")) {
		packageResult = entry.skip === "package-fails" ? "failure" : "success";
	}
	needs["server-package"] = { result: packageResult };
	needs["server-test-classes"] = { result: job("server-test-classes") ? "success" : "skipped" };
	needs["vulnerability-database"] = {
		result: job("vulnerability-database") ? "success" : "skipped",
	};
	const { "queue-images": queueImages } = outputs;
	const reuseList: unknown = JSON.parse(queueImages ?? "");
	assert.ok(Array.isArray(reuseList));
	const reused = new Set<unknown>(reuseList);
	const fails = entry.skip === "docker-fails";
	/** Which jobs of a called workflow run, and the inputs that its caller gives it. */
	const calling = (caller: string, workflow: typeof cicd) => {
		const runs = job(caller);
		const given = cicd.getIn(["jobs", caller, "with"]);
		const accepted = workflow.getIn(["on", "workflow_call", "inputs"]);
		assert.ok(isMap(given) && isMap(accepted));
		const context = dictionary({ needs, github });
		const inputs = Object.fromEntries(
			given.items.map(({ key, value }) => {
				const text = /^\$\{\{.*\}\}$/su.test(String(value))
					? evaluate(String(value), ["needs", "github"], context)
					: String(value);
				return [
					String(key),
					accepted.getIn([String(key), "type"]) === "boolean" ? text === "true" : text,
				];
			}),
		);
		const called = (inner: Record<string, { result: string }> = {}) =>
			dictionary({ inputs, github, needs: inner });
		return {
			inputs,
			runs: (name: string, inner?: Record<string, { result: string }>) =>
				runs &&
				evaluate(
					workflow.getIn(["jobs", name, "if"]),
					["inputs", "github", "needs"],
					called(inner),
				) === "true",
		};
	};

	const images = calling("Image-build", building);
	const builds = images.runs("build");
	const aliases = images.runs("tag-unchanged-images");
	const built = Object.fromEntries(
		Object.keys(IMAGES).map((image) => [
			image,
			builds &&
				images.inputs.publish === true &&
				images.inputs[image] === true &&
				!reused.has(image),
		]),
	);
	const aliased = Object.fromEntries(
		Object.entries(IMAGES).map(([image, changed]) => [
			image,
			!fails && aliases && images.inputs[changed] !== "true",
		]),
	);
	// A called workflow whose jobs all skip is skipped too.
	let buildResult = "skipped";
	if (builds || aliases) {
		buildResult = fails ? "failure" : "success";
	}
	const pushed = Object.entries(built).filter(([, produced]) => produced && !fails);
	const digests =
		pushed.length === 0
			? ""
			: JSON.stringify(
					Object.fromEntries(pushed.map(([image]) => [image, `sha256:${"a".repeat(64)}`])),
				);
	needs["Image-build"] = { result: buildResult, outputs: { "amd64-digests": digests } };

	const publication = calling("Docker", publishing);
	const scans = publication.runs("scan");
	const publishes = publication.runs("merge", {
		scan: { result: scans ? "success" : "skipped" },
	});
	const published = Object.fromEntries(
		Object.keys(IMAGES).map((image) => [image, publishes && publication.inputs[image] === true]),
	);
	needs.Docker = {
		result: publishes ? "success" : "skipped",
		outputs: Object.fromEntries(
			Object.keys(IMAGES)
				.filter((image) => published[image] === true)
				.map((image) => [`${image}-digest`, `sha256:${"b".repeat(64)}`]),
		),
	};
	// The images that a consumer finds: the digests of this run, the aliases, and on a push the tags of
	// the merge group.
	const present = Object.fromEntries(
		Object.keys(IMAGES).map((image) => [
			image,
			pushed.some(([name]) => name === image) || aliased[image] === true || reused.has(image),
		]),
	);
	needs.Kubernetes = { result: job("Kubernetes") ? "success" : "skipped" };
	return {
		github,
		needs,
		present,
		published,
		aliased,
		scans,
		built,
		packaged: needs["server-package"].result === "success",
		expected: needed(entry),
		consumers: Object.fromEntries(CONSUMERS.map((name) => [name, job(name)])),
	};
}

let simulated: { entry: Case; result: ReturnType<typeof run> }[] | undefined;
/** Every case with its run, evaluated once for the tests that read them all. */
const everyRun = () =>
	(simulated ??= Array.from(cases(), (entry) => ({ entry, result: run(entry) })));

for (const event of ["pull_request", "merge_group"]) {
	// The container helper also starts the images that the upgrade and startup checks run; the two wait
	// scripts only reach the drills and the database jobs.
	for (const [file, changedHelper, imageChecks] of [
		["scripts/lib/postgres-container.ts", true, true],
		["scripts/postgres-wait-test.ts", true, false],
		["scripts/wait-for-postgres.ts", true, false],
		["docs/contributor/ci-cd.mdx", false, false],
	] as const) {
		void test(`${event} selects PostgreSQL checks for ${file}`, async () => {
			const paths = [file];
			const result = run({
				event,
				paths,
				filters: filterOutputs(paths),
				aliasBase: "0123abc",
				images: "false",
				releaseCandidate: "false",
				...NO_QUEUE,
				preflight: "false",
				skip: "",
			});
			const { github, needs } = result;
			const job = (name: string) => jobRuns(cicd, name, event, needs);
			const inputs = Object.fromEntries(
				buildInputs.items.map(({ key, value }) => [
					String(key),
					expandExpressions(String(value), { github, needs }),
				]),
			);
			const build = parseDocument(await readFile(".github/workflows/ci-build.yml", "utf8"));
			const buildJob = (name: string) =>
				job("Build") && jobRuns(build, name, event, {}, false, inputs);
			const queueProof = changedHelper && event === "merge_group";
			const imageProof = imageChecks && queueProof;
			assert.deepEqual(
				{
					package: result.packaged,
					generatedApi: buildJob("server-api"),
					databaseMigrations: databaseWorkers.every(buildJob),
					postgresDrills: buildJob("postgres-drill"),
					seededUpgrade: job("Database-upgrade"),
					startup: job("Server-image"),
					builtImages: result.built,
					kubernetes: result.consumers.Kubernetes,
				},
				{
					package: changedHelper,
					generatedApi: changedHelper,
					databaseMigrations: queueProof,
					postgresDrills: changedHelper,
					seededUpgrade: imageProof,
					startup: imageProof,
					builtImages: { server: imageProof, runtime: false, postgres: imageProof },
					kubernetes: false,
				},
			);
		});
	}
}

function describeCase(entry: Case): string {
	return `${entry.event} changing [${entry.paths.join(", ")}], alias base '${entry.aliasBase}', images '${entry.images}', release candidate '${entry.releaseCandidate}', queue images ${entry.queueImages}, version bump '${entry.versionBump}', preflight '${entry.preflight}', skip '${entry.skip}'`;
}

void test("the step ids this model sets are the workflow's", () => {
	const steps = cicd.getIn(["jobs", "detect-changes", "steps"]);
	assert.ok(isSeq(steps));
	const ids = new Set(steps.items.map((item) => (isMap(item) ? String(item.get("id")) : "")));
	for (const id of [
		"filter",
		"alias_base",
		"opt_in",
		"queue_run",
		"release_candidate",
		"version_bump",
		"rename_only",
	]) {
		assert.ok(ids.has(id), `detect-changes has no step ${id}`);
	}
});

/** The publish job scans and signs what the build jobs pushed, and what a push reuses, and nothing else. */
function assertPublication(
	entry: Case,
	{ needs, published, aliased, scans, built }: ReturnType<typeof run>,
): void {
	const build = needs["Image-build"]?.result;
	const reused: unknown = JSON.parse(entry.queueImages);
	assert.ok(Array.isArray(reused));
	for (const image of Object.keys(IMAGES)) {
		// An alias would overwrite the tag of the image this run built.
		assert.ok(
			!(published[image] === true && aliased[image] === true),
			`${image} is both built and aliased on ${describeCase(entry)}`,
		);
		assert.equal(
			published[image],
			(built[image] === true && build === "success") ||
				(reused.includes(image) && build !== "failure"),
			`${image} on ${describeCase(entry)}`,
		);
	}
	// Only the release evidence scans the images in place of the publish job.
	assert.equal(
		scans,
		Object.values(built).includes(true) &&
			build === "success" &&
			needs["detect-changes"]?.outputs?.["release-preflight"] !== "true",
		`the scan on ${describeCase(entry)}`,
	);
}

void test("each image consumer runs when selected and has all the images it needs", () => {
	const reached = new Set<string>();
	for (const { entry, result } of everyRun()) {
		assertPublication(entry, result);
		const { present, built, packaged, expected, consumers } = result;
		assert.ok(
			built.server !== true || packaged,
			`the App Server image is built without a packaged server on ${describeCase(entry)}`,
		);
		// A version bump runs the release checks on the push, and they need the packaged server.
		assert.ok(
			entry.event !== "push" || entry.versionBump !== "true" || entry.skip !== "" || packaged,
			`a version-bump push does not package the server: ${describeCase(entry)}`,
		);
		for (const [consumer, runs] of Object.entries(consumers)) {
			if (expected[consumer] !== undefined) {
				assert.equal(
					runs,
					expected[consumer],
					`${consumer} ${runs ? "runs" : "does not run"} on ${describeCase(entry)}`,
				);
			}
			if (!runs) {
				continue;
			}
			if (consumer === "Kubernetes" && entry.filters.kubernetes === "true") {
				assert.ok(
					packaged,
					`Kubernetes adapters have no packaged server on ${describeCase(entry)}`,
				);
			}
			reached.add(`${consumer} on ${entry.event}`);
			// The offline runtime probe can run even if packaging the server failed.
			const missing = Object.entries(present)
				.filter(
					([name, image]) => !image && (consumer !== "Runtime-qualification" || name === "runtime"),
				)
				.map(([image]) => image);
			assert.deepEqual(
				missing,
				[],
				`${consumer} runs on ${describeCase(entry)}, but nothing puts ${missing.join(", ")} under the commit`,
			);
		}
	}
	// Each consumer is reached on every event it serves, or the test proves nothing about it.
	assert.deepEqual([...reached].toSorted(), [
		"Chart-upgrade on merge_group",
		"Chart-upgrade on pull_request",
		"Chart-upgrade on workflow_dispatch",
		"Kubernetes on merge_group",
		"Kubernetes on pull_request",
		"Kubernetes on push",
		"Kubernetes on workflow_dispatch",
		"Release-preflight on merge_group",
		"Release-preflight on pull_request",
		"Release-preflight on workflow_dispatch",
		"Runtime-qualification on merge_group",
		"Runtime-qualification on pull_request",
		"Runtime-qualification on workflow_dispatch",
	]);
});

// What selects these stages in the gate. Every other output is off, so few of the runs differ.
const SELECT_CONSUMERS = [
	"publishable",
	"should_skip",
	"kubernetes",
	"queue-run",
	"release-preflight",
	"chart-upgrade",
	"runtime-qualification",
];

// The gate must know every image stage that a run needs, and accept each one that the event leaves out on
// purpose: on a fork, a draft, a rename-only head, and a push that reuses the images of its merge group.
void test(
	"the gate is green when every selected image stage passed, and red when one of them was skipped",
	{ skip: !bashRunsRunnerSteps() },
	async () => {
		const verdict = runScript(cicd, ["jobs", "all-ci-passed"], "Evaluate CI results");
		const read = verdict
			.matchAll(/needs\.detect-changes\.outputs\.(?<name>[\w-]+)/gu)
			.map(({ groups }) => [String(groups?.name), "false"] as const);
		const off = Object.fromEntries(read);
		const gated = needsOf(cicd, "all-ci-passed");
		interface Judged {
			event: string;
			outputs: Record<string, string>;
			results: Record<string, string>;
			digests: string;
		}
		const runs = new Map<string, Judged & { label: string }>();
		for (const { entry, result } of everyRun()) {
			if (entry.skip === "package-fails" || entry.skip === "docker-fails") {
				continue;
			}
			const { needs, consumers } = result;
			const detected = needs["detect-changes"]?.outputs ?? {};
			const judged = {
				event: entry.event,
				outputs: Object.fromEntries(
					SELECT_CONSUMERS.map((name) => {
						assert.ok(detected[name] !== undefined, `${name} is a detect-changes output`);
						return [name, detected[name]];
					}),
				),
				results: Object.fromEntries(
					["Image-build", "Docker", ...CONSUMERS].map((name) => [
						name,
						needs[name]?.result ?? (consumers[name] === true ? "success" : "skipped"),
					]),
				),
				digests: needs["Image-build"]?.outputs?.["amd64-digests"] === "" ? "" : "digests",
			};
			runs.set(JSON.stringify(judged), { ...judged, label: describeCase(entry) });
		}
		const fails = async ({ event, outputs, results, digests }: Judged) => {
			const all = { ...Object.fromEntries(gated.map((name) => [name, "success"])), ...results };
			const shell = render(verdict, all, { ...off, ...outputs }, { event, digests });
			const gate = await runStep(shell, {
				NEEDS: JSON.stringify(jobsOf(all)),
				MERGE_GROUP: String(event === "merge_group"),
			});
			return gate.failed;
		};
		const demanded = new Set<string>();
		for (const { label, ...judged } of runs.values()) {
			assert.equal(await fails(judged), false, label);
			for (const stage of CONSUMERS.filter((name) => judged.results[name] === "success")) {
				demanded.add(`${stage} on ${judged.event}`);
				const skipped = { ...judged, results: { ...judged.results, [stage]: "skipped" } };
				assert.equal(await fails(skipped), true, `${stage} skipped on ${label}`);
			}
		}
		// Each of the four stages on a pull request, in a merge group and in a manual run, and Kubernetes on a
		// push that no merge group tested.
		assert.equal(demanded.size, 13, [...demanded].join(", "));
		assert.ok(demanded.has("Kubernetes on push"));
	},
);

// The Kubernetes stage skips itself without a digest of the server image. So the gate may ask a direct push for
// the stage only if such a push builds that image for every change, also for a change to docs or to another image.
void test("a push that no merge group tested builds the server image and runs Kubernetes for every change", () => {
	const pushes = everyRun().filter(
		({ entry }) => entry.event === "push" && entry.queueImages === "[]" && entry.skip === "",
	);
	for (const only of ["docs/user/index.mdx", "runtime/Dockerfile"]) {
		// One case stands for every change with the same filter results.
		const filtered = JSON.stringify(filterOutputs([only]));
		assert.ok(
			pushes.some(({ entry }) => JSON.stringify(entry.filters) === filtered),
			only,
		);
	}
	for (const { entry, result } of pushes) {
		assert.equal(result.needs["detect-changes"]?.outputs?.["queue-run"], "", describeCase(entry));
		assert.match(
			result.needs["Image-build"]?.outputs?.["amd64-digests"] ?? "",
			/"server":"sha256:/u,
			describeCase(entry),
		);
		assert.equal(result.consumers.Kubernetes, true, describeCase(entry));
	}
});

void test("a new advisory snapshot builds every image on both platforms before it merges, and none after", () => {
	const paths = ["security/advisory-database.json"];
	const snapshot = (event: string, overrides: Partial<Case> = {}) => {
		const { built, needs } = run({
			event,
			paths,
			filters: filterOutputs(paths),
			aliasBase: "0123abc",
			images: "false",
			releaseCandidate: "false",
			...NO_QUEUE,
			preflight: "false",
			skip: "",
			...overrides,
		});
		const outputs = needs["detect-changes"]?.outputs;
		return { built, platforms: outputs?.platforms, snapshot: outputs?.["advisory-snapshot"] };
	};
	const everyImage = {
		// The status gate and the whole-tree dependency scan read this output, not the filter.
		snapshot: "true",
		built: { server: true, runtime: true, postgres: true },
		platforms: '["linux/amd64","linux/arm64"]',
	};
	const noImage = { server: false, runtime: false, postgres: false };
	// The label is absent, as on Renovate's pull request.
	assert.deepEqual(snapshot("pull_request"), everyImage);
	assert.deepEqual(snapshot("merge_group"), everyImage);
	assert.deepEqual(snapshot("pull_request", { skip: "draft" }).built, noImage);
	assert.deepEqual(
		snapshot("push", { aliasBase: "", images: "", queueImages: ALL_IMAGES }).built,
		noImage,
	);
});

void test("a docs-only eviction dispatch still has every image and its packaged server", () => {
	const paths = ["docs/user/index.mdx"];
	const entry: Case = {
		event: "workflow_dispatch",
		paths,
		filters: filterOutputs(paths),
		aliasBase: "",
		images: "",
		releaseCandidate: "false",
		queueImages: "[]",
		versionBump: "false",
		preflight: "false",
		skip: "",
		eviction: true,
	};
	assert.equal(entry.filters.kubernetes, "false");
	const result = run(entry);
	assert.equal(result.consumers.Kubernetes, true);
	assert.equal(result.packaged, true);
	assert.ok(Object.values(result.present).every(Boolean));
});

// The scan reads the run's advisory snapshot, and fails without one. So `Image advisories` must run
// whenever `Image-build` builds an image that `Docker` scans, whatever
// the detect-changes outputs and the package job's result. A rename-only head packages the server
// but skips the snapshot, and the server image used to build anyway.
void test("an image build scans only with the run's advisory snapshot", () => {
	const declared = cicd.getIn(["jobs", "detect-changes", "outputs"]);
	assert.ok(isMap(declared));
	const names = declared.items.map((item) => String(item.key));
	const varied = [
		"should_skip",
		"draft",
		"images",
		"publishable",
		"queue-images-complete",
		"release-preflight",
		"release-images",
		"all-images",
		"server-image",
		"kubernetes",
		"runtime-image",
		"postgres-image",
		"docker-config",
		"any-code",
		"head-images",
		"unfiltered",
		"ci-config",
		"seeded-upgrade",
		"queue-server-image",
	];
	for (const name of varied) {
		assert.ok(names.includes(name), `${name} is a detect-changes output`);
	}
	const images = ["server", "runtime", "postgres"];
	for (const image of images) {
		assert.ok(cicd.hasIn(["jobs", "Image-build", "with", image]), image);
	}
	let seed = 5075;
	const coin = () => {
		seed = (seed * 1_103_515_245 + 12_345) % 2_147_483_648;
		return seed / 2_147_483_648 < 0.5 ? "true" : "false";
	};
	let scans = 0;
	const check = (event: string, chosen: Record<string, string>, packaged: string) => {
		const outputs = { ...Object.fromEntries(names.map((name) => [name, "false"])), ...chosen };
		const detection = { result: "success", outputs };
		const advisories = jobRuns(cicd, "vulnerability-database", event, {
			"detect-changes": detection,
		});
		const needs = {
			"detect-changes": detection,
			"vulnerability-database": { result: advisories ? "success" : "skipped" },
			"server-package": { result: packaged },
			Security: { result: "success" },
		};
		if (!jobRuns(cicd, "Image-build", event, needs)) {
			return false;
		}
		const built = images.filter(
			(image) =>
				expandExpressions(cicd.getIn(["jobs", "Image-build", "with", image]), {
					github: { event_name: event },
					needs,
				}) === "true",
		);
		// A complete queue run supplies every image, a release preflight scans in its own job, and a fork
		// publishes nothing that a scan could read.
		const scanned =
			built.length > 0 &&
			outputs.publishable === "true" &&
			outputs["queue-images-complete"] !== "true" &&
			outputs["release-preflight"] !== "true";
		if (scanned) {
			scans += 1;
		}
		assert.ok(
			!scanned || advisories,
			`${event}, server package ${packaged}, ${JSON.stringify(chosen)}: Images scans ${built.join(", ")} without Image advisories`,
		);
		return true;
	};
	// #5075: a rename-only push to a server pull request packages the server and skips the snapshot.
	assert.equal(
		check(
			"pull_request",
			{ should_skip: "true", images: "true", publishable: "true", "server-image": "true" },
			"success",
		),
		false,
		"a rename-only head builds no image",
	);
	// Free outputs are drawn; the others follow the event as their definitions in detect-changes do.
	const pullRequest = (chosen: Record<string, string>) => {
		const sameRepository = coin();
		const head = sameRepository === "true" ? coin() : "false";
		return {
			...chosen,
			publishable: sameRepository,
			"head-images": head,
			images:
				head === "true" || (sameRepository === "true" && coin() === "true") ? "true" : "false",
			draft: coin(),
			should_skip: coin(),
			unfiltered: "false",
			"queue-images-complete": "false",
			"seeded-upgrade": "false",
			"queue-server-image": "false",
		};
	};
	const otherEvent = (event: string, chosen: Record<string, string>) => ({
		...chosen,
		publishable: "true",
		images: "true",
		"head-images": "false",
		draft: "false",
		should_skip: "false",
		unfiltered: event === "push" || event === "workflow_dispatch" ? "true" : "false",
		"queue-images-complete": event === "push" ? coin() : "false",
		// A merge group that selects the upgrade also selects the server image.
		"seeded-upgrade":
			event === "push" || (event === "merge_group" && chosen["server-image"] === "true")
				? coin()
				: "false",
		"queue-server-image":
			event === "merge_group" && (chosen["server-image"] === "true" || chosen.kubernetes === "true")
				? coin()
				: "false",
	});
	for (let index = 0; index < 1500; index += 1) {
		const chosen = Object.fromEntries(varied.map((name) => [name, coin()]));
		for (const event of ["pull_request", "merge_group", "push", "workflow_dispatch"]) {
			const outputs = event === "pull_request" ? pullRequest(chosen) : otherEvent(event, chosen);
			for (const packaged of ["success", "skipped"]) {
				check(event, outputs, packaged);
			}
		}
	}
	assert.ok(scans > 0, "the sample reaches image builds that scan");
});
