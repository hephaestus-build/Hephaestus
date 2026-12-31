import assert from "node:assert/strict";
import { chmod, mkdtemp, readdir, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { describe, test } from "node:test";
import { isMap, isSeq } from "yaml";
import {
	job,
	jobRuns,
	namedStep,
	parseDocument,
	pathFilter,
	posixGlob,
	runnerStepsOnly,
	runScript,
	runStep,
	step,
	workflowSources,
} from "./ci-contract-support.ts";
import {
	addedModules,
	buildEnvironment,
	JRE_FLOOR,
	objectHeaders,
	versionBelow,
} from "./lib/buildpack-descriptor.ts";
import { ciToolPin } from "./lib/ci-tool-catalog.ts";
import { asArray, asRecord, isRecord } from "./lib/json.ts";

void describe("ci-contract: images", () => {
	void test("every release Dockerfile build refreshes OS packages through its exported runtime", async () => {
		const reusable = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
		const build = namedStep(reusable, ["jobs", "build"], "Build and push the Dockerfile images");
		assert.equal(build.getIn(["with", "files"]), "./docker/docker-bake.hcl");
		// Only trusted runs write the shared cache: main, and the merge group whose images main reuses.
		assert.equal(
			build.getIn(["env", "WRITE_CACHE"]),
			`\${{ github.ref == 'refs/heads/main' || github.event_name == 'merge_group' }}`,
		);
		const bake = await readFile("docker/docker-bake.hcl", "utf8");
		assert.match(
			bake,
			/target "image" \{\n(?:\s*#.*\n)*\s*no-cache-filter = \["os-packages", "runtime"\]/u,
		);
		// The publish step reads this label to keep the branch tag from moving back to an older commit.
		assert.match(bake, /"org\.opencontainers\.image\.revision" = COMMIT$/mu);
		const targets = [...bake.matchAll(/^target "(?<name>[a-z-]+)" \{\n(?<body>(?:.*\n)*?)\}/gmu)]
			.map(({ groups }) => ({ name: groups?.name ?? "", body: groups?.body ?? "" }))
			.filter(({ name }) => name !== "image");
		assert.deepEqual(
			targets.map(({ name }) => name),
			["runtime", "postgres"],
		);
		const dockerfiles = new Set(await posixGlob("{runtime,docker/**}/Dockerfile"));
		for (const { name, body } of targets) {
			assert.match(body, /inherits\s*= \["image"\]/u);
			assert.ok(
				body.includes(
					`cache-from = ["type=registry,ref=\${repository("${name}")}:cache-main-\${PLATFORM_PAIR}"]`,
				),
				name,
			);
			assert.ok(
				body.includes(
					`cache-to   = WRITE_CACHE == "true" ? ["type=registry,ref=\${repository("${name}")}:cache-main-\${PLATFORM_PAIR},mode=max"] : []`,
				),
				name,
			);
			const context = /context\s*= "(?<path>[^"]+)"/u.exec(body)?.groups?.path;
			const dockerfilePath = /dockerfile = "(?<path>[^"]+)"/u.exec(body)?.groups?.path;
			assert.ok(context !== undefined && dockerfilePath !== undefined, name);
			const file = path.posix.join(context, dockerfilePath);
			dockerfiles.delete(file);
			const dockerfile = await readFile(file, "utf8");
			if (name === "runtime") {
				assert.equal(context, ".");
				assert.equal(file, "runtime/Dockerfile");
				assert.match(dockerfile, /^FROM node:.*@sha256:[a-f0-9]{64} AS os-packages$/mu);
			}
			const stages = dockerfile.split(/^FROM /mu);
			const packages = stages.find((stage) => /^.* AS os-packages$/mu.test(stage));
			assert.ok(packages !== undefined, `${file} must have the stage named by no-cache-filter`);
			assert.match(stages.at(-1) ?? "", /^os-packages AS runtime$/mu);
			assert.match(packages, /^RUN .*?(?:apt-get|apk)/msu);
			assert.doesNotMatch(packages, /^COPY |^ARG SOURCE_COMMIT/mu);
			if (packages.includes("apt-get")) {
				assert.match(packages, /apt-get update -o APT::Update::Error-Mode=any/u);
			}
			for (const stage of stages.filter((candidate) => candidate !== packages)) {
				assert.doesNotMatch(stage, /\b(?:apt-get|apk) (?:update|upgrade|install|add)\b/u);
			}
		}
		assert.deepEqual(
			[...dockerfiles],
			[],
			"every release Dockerfile must be a target of docker/docker-bake.hcl",
		);
		// The bake file decides how every Dockerfile image builds, so a change to it rebuilds them all.
		const orchestrator = await readFile(".github/workflows/cicd.yml", "utf8");
		assert.match(
			pathFilter(orchestrator, "docker-config"),
			/^ {14}- 'docker\/docker-bake\.hcl'$/mu,
		);
		for (const input of ["runtime_image_changed", "postgres_image_changed"]) {
			assert.match(
				job(orchestrator, "Image-build"),
				new RegExp(`${input}: .*docker-config == 'true'`, "u"),
			);
		}
	});

	void test("path exclusions cannot select unrelated files for server tests or images", async () => {
		const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const steps = workflow.getIn(["jobs", "detect-changes", "steps"]);
		assert.ok(isSeq(steps));
		const filters = steps.items.filter(
			(item) => isMap(item) && String(item.get("uses")).startsWith("dorny/paths-filter@"),
		);
		assert.equal(filters.length, 1);
		const filter = filters[0];
		assert.ok(isMap(filter));
		assert.equal(filter.getIn(["with", "predicate-quantifier"]), "some-with-excludes");
	});

	void test("buildpack reporting changes exercise the image pipeline", async () => {
		const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const filter = step(workflow, ["jobs", "detect-changes"], "dorny/paths-filter");
		const filters = asRecord(parseDocument(String(filter.get("filters"))).toJSON(), "CI filters");
		assert.ok(
			asArray(filters["server-image"], "image paths").includes(
				"scripts/summarize-buildpack-log.ts",
			),
		);
	});

	void test("a failed image build still lets every other image build and report, but hands over nothing", async () => {
		const workflow = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
		const build = ["jobs", "build"];
		for (const name of [
			"Resolve the pinned pack",
			"Set up pack",
			"Resolve the buildpack dependencies",
			"Pull the builder and the health checker",
			"Start the download of the executable JAR",
			"Finish the download of the executable JAR",
			"Build with Buildpacks and CDS",
			"Export digests",
		]) {
			assert.match(
				String(namedStep(workflow, build, name).get("if")),
				/^\$\{\{ !cancelled\(\) && steps\.prep\.outcome == 'success' && /u,
				name,
			);
		}
		// The export reads each image's digest, never the whole bake metadata: its provenance records
		// exceed what a process environment can hold.
		const exported = namedStep(workflow, build, "Export digests");
		assert.equal(exported.hasIn(["env", "BAKE_METADATA"]), false);
		for (const [variable, target] of [
			["RUNTIME_DIGEST", "['runtime']"],
			["POSTGRES_DIGEST", ".postgres"],
		] as const) {
			assert.equal(
				exported.getIn(["env", variable]),
				`\${{ steps.bake.outputs.metadata && fromJSON(steps.bake.outputs.metadata)${target}['containerimage.digest'] || '' }}`,
			);
		}
		// A build that failed is a failed `Image-build`, and `Docker` publishes only what a successful one built.
		const run = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const publishes = (result: string, publishable = "true") =>
			jobRuns(run, "Docker", "merge_group", {
				"detect-changes": {
					result: "success",
					outputs: { publishable, should_skip: "false", "queue-images": "[]" },
				},
				"vulnerability-database": { result: "success" },
				"server-package": { result: "success" },
				Security: { result: "success" },
				"Image-build": { result },
			});
		assert.ok(publishes("success"));
		// A fork builds too, but it has no right to push, so nothing is there to scan or sign.
		assert.ok(!publishes("success", "false"));
		for (const result of ["failure", "cancelled", "skipped"]) {
			assert.ok(!publishes(result), result);
		}
	});

	void test("a filter that names one image workflow names the other", async () => {
		const cicd = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const selection = step(cicd, ["jobs", "detect-changes"], "dorny/paths-filter").get("filters");
		const filters = asRecord(parseDocument(String(selection)).toJSON(), "filters");
		const naming = (file: string) =>
			Object.entries(filters)
				.filter(([, paths]) => asArray(paths, "paths").includes(`.github/workflows/${file}`))
				.map(([name]) => name);
		assert.deepEqual(naming("ci-images.yml"), naming("reusable-docker-build.yml"));
		assert.ok(naming("ci-images.yml").includes("release-evidence"));
	});

	void test("the background work of an image build ends before a step reads its result", async () => {
		const workflow = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
		const steps = workflow.getIn(["jobs", "build", "steps"]);
		assert.ok(isSeq(steps));
		const background = steps.items.filter(isMap).filter((item) => item.get("background") === true);
		assert.deepEqual(
			background.map((item) => item.get("name")),
			["Pull the builder and the health checker", "Build with Buildpacks and CDS"],
		);
		// Concurrent action starts can expose incomplete event data, so only shell steps run in the background.
		assert.ok(background.every((item) => item.has("run")));
		const join = steps.items.findIndex((item) => isMap(item) && item.get("wait-all") === true);
		const joinStep = steps.items[join];
		assert.ok(isMap(joinStep));
		// `continue-on-error` on the join would accept a failed background step.
		assert.deepEqual(joinStep.toJSON(), { "wait-all": true });
		const at = (name: string) =>
			steps.items.findIndex((item) => isMap(item) && item.get("name") === name);
		for (const item of background) {
			assert.ok(steps.items.indexOf(item) < join);
			assert.equal(item.has("continue-on-error"), false);
		}
		for (const name of ["Retain complete buildpack diagnostics", "Export digests"]) {
			assert.ok(at(name) > join, name);
		}
	});

	void test(
		"the early pull takes the digests of the project descriptor, and its failure leaves the pull to pack",
		{ skip: process.platform === "win32" },
		async () => {
			const workflow = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
			const steps = workflow.getIn(["jobs", "build", "steps"]);
			assert.ok(isSeq(steps));
			const at = (name: string) =>
				steps.items.findIndex((item) => isMap(item) && item.get("name") === name);
			const pull = at("Pull the builder and the health checker");
			const mirror = steps.items.findIndex(
				(item) => isMap(item) && String(item.get("uses")).includes("docker-hub-mirror"),
			);
			assert.ok(mirror !== -1 && mirror < pull, "the mirror serves the early pull");
			assert.ok(pull < at("Start the download of the executable JAR"));
			assert.ok(
				at("Finish the download of the executable JAR") < at("Build with Buildpacks and CDS"),
			);
			const script = runScript(
				workflow,
				["jobs", "build"],
				"Pull the builder and the health checker",
			);
			const descriptor = await readFile("server/application/project.toml", "utf8");
			for (const status of [0, 1]) {
				const run = await runStep(
					`timeout() { echo "PULLED $*" >&2; return ${status}; }\n${script}`,
					{ PROJECT_DESCRIPTOR: "server/application/project.toml" },
				);
				assert.equal(run.failed, false, run.diagnosis);
				const pulled = [
					...run.diagnosis.matchAll(/PULLED 3m docker pull --quiet (?<image>\S+)/gu),
				].map(({ groups }) => String(groups?.image));
				assert.equal(pulled.length, 2, run.diagnosis);
				for (const image of pulled) {
					assert.match(image, /@sha256:[a-f0-9]{64}$/u);
					assert.ok(descriptor.includes(image), image);
				}
			}
			// `if-not-present` accepts a stored image by its name, so each name must fix the content.
			const caller = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
			const runImage = caller.getIn(["jobs", "Image-build", "with", "run-image"]);
			assert.match(String(runImage), /@sha256:[a-f0-9]{64}$/u);
		},
	);

	void test("validates extension patch changes", async () => {
		const source = await readFile(".github/workflows/cicd.yml", "utf8");
		const detection = job(source, "detect-changes");
		for (const filter of ["extension", "extension-e2e"]) {
			assert.match(pathFilter(detection, filter), /- 'patches\/\*\*'/u);
		}
	});

	void test("decides an image's architectures once, for every image the run builds", async () => {
		const source = await readFile(".github/workflows/cicd.yml", "utf8");

		const docker = await readFile(".github/workflows/ci-images.yml", "utf8");
		// The platform list is one decision, taken in cicd.yml and handed to every image build, so
		// a run cannot evidence one image on both platforms and its sibling on one. The test below
		// owns what that decision is; this owns that nothing decides it locally.
		const images = job(docker, "build");
		assert.match(images, /contains\(fromJSON\(inputs\.platforms\), 'linux\/amd64'\)/u);
		assert.equal(parseDocument(images).getIn(["build", "strategy"]), undefined);
		// Required, and with no default: a caller that forgets it fails to start, rather than
		// silently publishing one architecture where a release needs two.
		assert.match(docker, /^ {6}platforms:\n(?: {8}.*\n)*? {8}required: true$/mu);
		for (const stage of ["Image-build", "Docker"]) {
			assert.match(
				job(source, stage),
				/platforms: \$\{\{ needs\.detect-changes\.outputs\.platforms \}\}/u,
			);
		}
		for (const text of [source, docker]) {
			assert.doesNotMatch(text, /single[-_]arch/u);
		}
		const inherited = job(docker, "tag-unchanged-images");
		assert.match(inherited, /HEAD_SHA/u);
		assert.match(inherited, /pr-\$PR_NUMBER/u);

		const publication = await readFile(".github/workflows/reusable-docker-build.yml", "utf8");
		// The web app uploads no source maps anywhere, so no build is handed an upload credential.
		for (const text of [source, docker, publication]) {
			assert.doesNotMatch(text, /sentry/iu);
		}
		assert.doesNotMatch(publication, /single[-_]arch/u);
		const parsed = parseDocument(docker);
		const published = parseDocument(publication);
		for (const workflow of [parsed, published]) {
			const declaration = workflow.getIn(["on", "workflow_call", "inputs", "platforms"]);
			assert.ok(isMap(declaration));
			assert.equal(declaration.get("required"), true);
			assert.equal(declaration.get("default"), undefined);
		}
		// One code path for every platform list: the builds, the scan and the merge read it.
		for (const [key, platform] of [
			["build", "linux/amd64"],
			["build-arm64", "linux/arm64"],
		] as const) {
			assert.match(
				String(parsed.getIn(["jobs", key, "if"])),
				new RegExp(`contains\\(fromJSON\\(inputs\\.platforms\\), '${platform}'\\)`, "u"),
			);
		}

		for (const [name, stepName] of [
			["scan", "Enforce the release vulnerability policy"],
			["merge", "Create manifests and push"],
		] as const) {
			assert.equal(
				namedStep(published, ["jobs", name], stepName).getIn(["env", "PLATFORMS"]),
				`\${{ inputs.platforms }}`,
			);
		}
		// Each platform builds natively on its own runner; no emulation.
		assert.equal(parsed.getIn(["jobs", "build", "runs-on"]), "ubuntu-24.04");
		assert.doesNotMatch(docker, /qemu/iu);
	});

	void test("builds fork pull-request images without registry writes", async () => {
		const orchestrator = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		// One decision, taken where the run can see whose repository the head branch is on. A fork's
		// GITHUB_TOKEN is read-only, so a publishing build there fails on its first write.
		assert.match(
			String(orchestrator.getIn(["jobs", "detect-changes", "outputs", "publishable"])),
			/^\$\{\{ github\.event_name != 'pull_request' \|\| github\.event\.pull_request\.head\.repo\.full_name == github\.repository \}\}$/u,
		);
		for (const stage of ["Image-build", "Docker"]) {
			assert.match(
				String(orchestrator.getIn(["jobs", stage, "with", "publish"])),
				/^\$\{\{ needs\.detect-changes\.outputs\.publishable == 'true' \}\}$/u,
			);
		}

		const reusable = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
		const publication = parseDocument(
			await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
		);
		for (const workflow of [reusable, publication]) {
			const declaration = workflow.getIn(["on", "workflow_call", "inputs", "publish"]);
			assert.ok(isMap(declaration));
			assert.equal(declaration.get("type"), "boolean");
			// No default: a caller that forgets it fails to start, rather than silently writing to the
			// registry on behalf of a run that may not be allowed to.
			assert.equal(declaration.get("required"), true);
			assert.equal(declaration.get("default"), undefined);
		}

		const build = ["jobs", "build"];
		for (const name of ["Log in to Container Registry", "Export digests"]) {
			assert.match(
				String(namedStep(reusable, build, name).get("if")),
				/inputs\.publish/u,
				`${name} writes to the registry and must be gated on publish`,
			);
		}
		// BuildKit builds the Dockerfile images in a container; Buildpacks use the daemon directly.
		assert.equal(
			namedStep(reusable, build, "Set up Docker Buildx").getIn(["with", "driver"]),
			"docker-container",
		);
		assert.equal(
			namedStep(publication, ["jobs", "merge"], "Set up Docker Buildx").getIn(["with", "driver"]),
			"docker",
		);
		const bake = namedStep(reusable, build, "Build and push the Dockerfile images");
		const inputs = bake.get("with");
		assert.ok(isMap(inputs));
		// An untagged local image is one nothing can name, so a fork loads nothing into the daemon.
		for (const input of ["push", "load", "tags"]) {
			assert.equal(inputs.has(input), false, input);
		}
		assert.equal(bake.getIn(["env", "PUBLISH"]), `\${{ inputs.publish }}`);
		// Without publication each target exports to the build cache only.
		const definition = await readFile("docker/docker-bake.hcl", "utf8");
		assert.equal((definition.match(/: \["type=cacheonly"\]/gu) ?? []).length, 2);
		for (const name of ["scan", "merge"]) {
			assert.match(String(publication.getIn(["jobs", name, "if"])), /inputs\.publish/u, name);
		}
		assert.match(
			String(reusable.getIn(["jobs", "tag-unchanged-images", "if"])),
			/inputs\.publish/u,
		);
	});

	void test(
		"a fork's buildpack build produces an image without contacting the registry",
		runnerStepsOnly,
		async (t) => {
			const reusable = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
			const shell = runScript(reusable, ["jobs", "build"], "Build with Buildpacks and CDS");
			const directory = await mkdtemp(path.join(tmpdir(), "buildpacks-"));
			t.after(async () => rm(directory, { recursive: true, force: true }));
			await writeFile(path.join(directory, "hephaestus-application-1.0.0.jar"), "");
			const calls = path.join(directory, "calls");
			// The summary fails a build whose log names no Liberica JRE of the .java-version line.
			const javaVersion = await readFile(".java-version", "utf8");
			const javaLine = javaVersion.trim();
			for (const tool of ["pack", "docker"]) {
				const stub = path.join(directory, tool);
				await writeFile(
					stub,
					`#!/bin/sh\necho "${tool} $*" >> "${calls}"\n[ "$1" = image ] && echo sha256:stub\n[ "$1" = build ] && echo "BellSoft Liberica JRE ${javaLine}.0.5: Contributing to layer"\nexit 0\n`,
				);
				await chmod(stub, 0o755);
			}
			const environment = {
				APPLICATION_DIRECTORY: directory,
				BUILDPACK_DEPENDENCIES: path.join(directory, "buildpack-dependencies"),
				RUNNER_TEMP: directory,
				GITHUB_RUN_ID: "1",
				INPUT_IMAGE_NAME: "hephaestus-build/server",
				INPUT_REGISTRY: "ghcr.io",
				MATRIX_PLATFORM: "linux/amd64",
				PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
				PLATFORM_PAIR: "linux-amd64",
				PROJECT_DESCRIPTOR: "project.toml",
				RUN_IMAGE: "paketobuildpacks/run",
			};

			const local = await runStep(shell, { ...environment, PUBLISH: "false" });
			assert.equal(local.failed, false, local.diagnosis);
			// Nothing downstream of a build without registry writes reads a digest, so it reports none.
			assert.equal(local.outputs.digest, undefined);
			const invoked = await readFile(calls, "utf8");
			assert.doesNotMatch(invoked, /--publish/u);
			assert.doesNotMatch(invoked, /^docker /mu);
			assert.match(invoked, /^pack build .*--trust-builder/mu);
			assert.match(
				invoked,
				/--volume \S+\/buildpack-dependencies\/bindings:\/platform\/bindings:ro/u,
			);
			// A reporting pipe must never turn a failed archive build into a successful image.
			await writeFile(
				path.join(directory, "pack"),
				"#!/bin/sh\necho archive failed >&2\nexit 23\n",
			);
			const failedBuild = await runStep(shell, { ...environment, PUBLISH: "false" });
			assert.equal(failedBuild.failed, true);
			assert.match(
				await readFile(path.join(directory, "buildpacks.log"), "utf8"),
				/archive failed/u,
			);
		},
	);

	void test("every image a consumer resolves is one the build published for that event", async () => {
		const reusable = parseDocument(
			await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
		);
		const declared = reusable.getIn(["env", "EVENT_IMAGE_TAGS"]);
		assert.equal(typeof declared, "string");
		const build = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
		for (const workflow of [reusable, build]) {
			assert.equal(
				workflow.getIn(["env", "IMAGE_COMMIT"]),
				`\${{ github.event.pull_request.head.sha || github.sha }}`,
			);
		}
		// Each line keeps the event guard alongside the value. A tag names the artifact, not a run
		// attempt that a re-run could never resolve.
		const guard = /^\$\{\{ github\.event_name == '(?<event>\w+)' && (?<value>.+) \|\| '' \}\}$/u;
		const lines = String(declared)
			.split("\n")
			.filter((line) => line.length > 0);
		const publishedOn = (event: string): string[] => [
			...lines.flatMap((line) => {
				const parsed = guard.exec(line);
				assert.ok(parsed, `image tag "${line}" is published under every event`);
				return parsed.groups?.event === event ? [String(parsed.groups.value)] : [];
			}),
			// The commit: only a pull request event has a pull request.
			event === "pull_request" ? "github.event.pull_request.head.sha" : "github.sha",
		];

		assert.deepEqual(publishedOn("push"), [
			"github.ref_name",
			"format('ci-{0}', github.run_number)",
			"github.sha",
		]);
		assert.deepEqual(publishedOn("pull_request"), [
			"format('pr-{0}', github.event.number)",
			"github.event.pull_request.head.sha",
		]);
		for (const event of ["merge_group", "workflow_dispatch"]) {
			assert.deepEqual(publishedOn(event), ["github.sha"]);
		}
		// Only the merge job tags: a platform build pushes by digest alone, and its labels name the commit.
		assert.match(
			String(namedStep(reusable, ["jobs", "merge"], "Publish verified image tags").get("run")),
			/for tag in \$EVENT_IMAGE_TAGS "\$IMAGE_COMMIT"; do/u,
		);
		assert.equal(
			namedStep(build, ["jobs", "build"], "Build and push the Dockerfile images").getIn([
				"env",
				"COMMIT",
			]),
			`\${{ env.IMAGE_COMMIT }}`,
		);
		assert.doesNotMatch(String(reusable), /steps\.tags\.outputs|Prepare tag configuration/u);

		const source = await readFile(".github/workflows/cicd.yml", "utf8");
		const triggers = /^on:\n(?<body>[\s\S]*?)^\S/mu.exec(source)?.groups?.body ?? "";
		const events = [...triggers.matchAll(/^ {2}(?<event>\w+):/gmu)].map(({ groups }) =>
			String(groups?.event),
		);
		assert.ok(events.includes("workflow_dispatch") && events.includes("merge_group"));
		for (const event of events) {
			// A pull request resolves its own head: `github.sha` there is a merge commit no image
			// carries. Every other event resolves the commit it ran on.
			const resolved =
				event === "pull_request" ? "github.event.pull_request.head.sha" : "github.sha";
			assert.ok(
				publishedOn(event).includes(resolved),
				`a ${event} run resolves images by ${resolved}, which the image build does not publish`,
			);
		}

		// The consumers, and the commit each resolves through. The scan resolves a digest its own
		// producer job emitted, so it needs no tag at all.
		const preflight = job(source, "Release-preflight");
		assert.match(
			preflight,
			/COMMIT: \$\{\{ github\.event\.pull_request\.head\.sha \|\| github\.sha \}\}/u,
		);
		// A pull request builds its images from the merge commit `github.sha` and only tags them with its
		// head. A job that runs them checks out the same tree: a head checkout tests other chart and scripts,
		// and reads CI files that can predate the workflow that runs it.
		assert.equal(checkoutRef(String(build), ["jobs", "build"]), undefined);
		for (const consumer of ["Release-preflight", "Runtime-qualification"]) {
			assert.equal(
				checkoutRef(source, ["jobs", consumer]),
				undefined,
				`${consumer} checks out github.sha`,
			);
		}
		// The source evidence reads `COMMIT` with git. On a pull request that is a parent of the checked-out
		// merge commit, which a clone of depth 1 does not contain.
		assert.match(preflight, /\n {10}fetch-depth: 2\n/u);
		const upgrade = await readFile(".github/workflows/chart-upgrade.yml", "utf8");
		assert.equal(checkoutRef(upgrade, ["jobs", "upgrade"]), `\${{ env.CHECKOUT }}`);
		// A pull request checks out its merge commit. Every other caller passes the commit that its images
		// were built from: CI/CD its own `github.sha`, the nightly run the newest green commit of main.
		assert.match(
			upgrade,
			/CHECKOUT: \$\{\{ github\.event_name == 'pull_request' && github\.sha \|\| inputs\.commit \|\| github\.sha \}\}/u,
		);
		assert.match(
			job(source, "Chart-upgrade"),
			/commit: \$\{\{ github\.event\.pull_request\.head\.sha \|\| github\.sha \}\}/u,
		);
		const nightly = await readFile(".github/workflows/kubernetes-nightly.yml", "utf8");
		const nightlyUpgrade = parseDocument(nightly).getIn(["jobs", "chart-upgrade"]);
		assert.ok(isMap(nightlyUpgrade));
		assert.equal(nightlyUpgrade.get("uses"), "./.github/workflows/chart-upgrade.yml");
		assert.equal(nightlyUpgrade.getIn(["with", "commit"]), `\${{ needs.build.outputs.commit }}`);
		const nightlyCluster = parseDocument(nightly).getIn(["jobs", "Kubernetes"]);
		assert.ok(isMap(nightlyCluster));
		for (const input of ["commit", "ref"]) {
			assert.equal(
				nightlyCluster.getIn(["with", input]),
				`\${{ needs.build.outputs.commit }}`,
				`the nightly run checks out the commit whose images it resolves (${input})`,
			);
		}
		assert.doesNotMatch(job(source, "Kubernetes"), /^\s+ref:/mu);
		assert.match(preflight, /resolve-release-images\.ts "\$COMMIT"/u);
		assert.match(preflight, /--commit "\$COMMIT"/u);
		const cluster = job(source, "Kubernetes");
		assert.match(
			cluster,
			/commit: \$\{\{ github\.event\.pull_request\.head\.sha \|\| github\.sha \}\}/u,
		);
		// `workflow_run.head_sha` is the producing push run's own `github.sha`.
		const release = await readFile(".github/workflows/release.yml", "utf8");
		assert.match(
			job(release, "tag-images"),
			/SOURCE_TAG: \$\{\{ needs\.release\.outputs\.sha \}\}/u,
		);

		for (const [file, workflow] of await workflowSources()) {
			assert.doesNotMatch(
				workflow,
				/:run-\$/u,
				`${file} must not resolve an image by the run that happened to build it`,
			);
		}
	});
});

void test("the image build installs pack from its pin through the CI tool resolver", async () => {
	const pack = asRecord(
		JSON.parse(await readFile(".github/ci-tools/pack.json", "utf8")),
		"pack pin",
	);
	const pin = await ciToolPin("pack", "linux-x64");
	assert.equal(
		pin.url,
		`https://github.com/buildpacks/pack/releases/download/v${pin.version}/${pin.name}`,
	);
	const assets = asRecord(pack.assets, "pack assets");
	assert.deepEqual(Object.keys(assets).toSorted(), ["linux-arm64", "linux-x64"]);
	for (const [platform, suffix] of [
		["linux-x64", "linux"],
		["linux-arm64", "linux-arm64"],
	] as const) {
		const asset = await ciToolPin("pack", platform);
		assert.equal(asset.name, `pack-v${pin.version}-${suffix}.tgz`);
	}
	const workflow = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
	const build = ["jobs", "build"];
	const resolve = namedStep(workflow, build, "Resolve the pinned pack");
	assert.equal(resolve.get("uses"), "./.github/actions/setup-ci-tool");
	assert.equal(resolve.getIn(["with", "tool"]), "pack");
	const steps = workflow.getIn([...build, "steps"]);
	assert.ok(isSeq(steps));
	// The resolver is a Node script, so the pinned Node.js comes first.
	const toolchain = steps.items.findIndex(
		(item) => isMap(item) && item.get("uses") === "./.github/actions/setup-toolchain",
	);
	assert.ok(toolchain !== -1 && toolchain < steps.items.indexOf(resolve));
	const script = runScript(workflow, build, "Set up pack");
	assert.equal(
		namedStep(workflow, build, "Set up pack").getIn(["env", "PACK_VERSION"]),
		`\${{ steps.pack.outputs.version }}`,
	);
	const fetched = script.indexOf('CI_TOOL=pack node scripts/ci-tool.ts file "$work/pack.tgz"');
	assert.ok(fetched > 0, "pack must come from the resolver");
	assert.ok(script.indexOf('tar -xzf "$work/pack.tgz" -C "$install_dir" pack') > fetched);
	assert.match(script, /"\$PACK_VERSION"\+\*\) ;;/u);
	for (const file of await posixGlob(".github/{actions,workflows}/**/*.{yml,yaml}")) {
		assert.doesNotMatch(
			await readFile(file, "utf8"),
			/buildpacks\/github-actions|buildpacks\/pack\/releases/u,
			file,
		);
	}
});

void test("the App Server image build reads every buildpack dependency from a pinned binding", async () => {
	const pins = await readdir(".github/ci-tools");
	const ids = pins
		.filter((name) => name.startsWith("buildpack-"))
		.map((name) => name.slice(0, -".json".length));
	assert.deepEqual(ids.toSorted(), [
		"buildpack-liberica-jre",
		"buildpack-spring-cloud-bindings",
		"buildpack-syft",
		"buildpack-tiny-health-checker",
	]);
	// Each image platform has its own file, or one file serves both.
	for (const id of ids) {
		for (const platform of ["linux-x64", "linux-arm64"]) {
			await ciToolPin(id, platform);
		}
	}
	const workflow = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
	const build = ["jobs", "build"];
	const steps = workflow.getIn([...build, "steps"]);
	assert.ok(isSeq(steps));
	const resolve = namedStep(workflow, build, "Resolve the buildpack dependencies");
	assert.equal(resolve.get("id"), "buildpack-dependencies");
	assert.equal(resolve.get("run"), "node scripts/buildpack-dependencies.ts");
	const packBuild = namedStep(workflow, build, "Build with Buildpacks and CDS");
	assert.ok(steps.items.indexOf(resolve) < steps.items.indexOf(packBuild));
	assert.equal(
		packBuild.getIn(["env", "BUILDPACK_DEPENDENCIES"]),
		`\${{ steps.buildpack-dependencies.outputs.directory }}`,
	);
	const script = runScript(workflow, build, "Build with Buildpacks and CDS");
	assert.ok(
		script.includes('--volume "$BUILDPACK_DEPENDENCIES/files:$BUILDPACK_DEPENDENCIES/files:ro"'),
		"the files mount at the host path that the binding names",
	);
});

void test("the AOT cache's training run and every launch of the server image share modules and object headers", async () => {
	const environment = buildEnvironment(await readFile("server/application/project.toml", "utf8"));
	const trainingOptions = environment.get("TRAINING_RUN_JAVA_TOOL_OPTIONS") ?? "";
	const launchOptions = environment.get("BPE_APPEND_JAVA_TOOL_OPTIONS") ?? "";
	const training = addedModules(trainingOptions);
	// The chart's flight recording adds jdk.jfr, and the cache loads only with the training run's modules.
	assert.ok(training.includes("jdk.jfr"), "the training run adds jdk.jfr");
	assert.deepEqual(addedModules(launchOptions), training);
	// The cache records the object-header layout, so every launch must use the training run's layout.
	assert.equal(objectHeaders(trainingOptions), "compact");
	assert.equal(objectHeaders(launchOptions), objectHeaders(trainingOptions));
	assert.equal(environment.get("BPE_DELIM_JAVA_TOOL_OPTIONS"), " ");
	// The buildpack starts the training run with only TRAINING_RUN_JAVA_TOOL_OPTIONS as its environment.
	assert.match(
		environment.get("TRAINING_RUN_JAVA_TOOL_OPTIONS") ?? "",
		/(?:^|\s)-Dspring\.profiles\.active=cds-training(?:\s|$)/u,
	);
});

void test("a descriptor's build environment is each table's name and value", () => {
	const environment = buildEnvironment(
		'[[io.buildpacks.build.env]]\nname = "A"\nvalue = "--add-modules=jdk.jfr,jdk.net x"\n\n[[io.buildpacks.build.env]]\nname = "B"\nvalue = " "\n',
	);
	assert.deepEqual(
		[...environment],
		[
			["A", "--add-modules=jdk.jfr,jdk.net x"],
			["B", " "],
		],
	);
	assert.deepEqual(addedModules(environment.get("A") ?? ""), ["jdk.jfr", "jdk.net"]);
	assert.equal(objectHeaders("-XX:+UseCompactObjectHeaders"), "compact");
	assert.equal(
		objectHeaders("-XX:+UseCompactObjectHeaders -XX:-UseCompactObjectHeaders"),
		"legacy",
	);
	assert.equal(objectHeaders("-XX:+UseCompactObjectHeadersX"), undefined);
	assert.throws(
		() => buildEnvironment('[[io.buildpacks.build.env]]\nname = "A"\n'),
		/no name or value/u,
	);
});

void test("a JRE pin below the fix of the 2026-11-17 OpenJDK advisory is refused", () => {
	assert.equal(versionBelow("25.0.5.0.3_5", JRE_FLOOR), true);
	assert.equal(versionBelow("25.0.4.1_1", JRE_FLOOR), true);
	assert.equal(versionBelow("25.0.5.1_5", JRE_FLOOR), false);
	assert.equal(versionBelow("25.0.6_8", JRE_FLOOR), false);
	assert.equal(versionBelow("25.0.10_1", JRE_FLOOR), false);
	// A pin that the floor cannot judge fails the gate instead of passing it.
	assert.throws(() => versionBelow("25.0.4+7", JRE_FLOOR), /not <numbers>_<build>/u);
	assert.throws(() => versionBelow("27.0.1_1", JRE_FLOOR), /not on the Java 25 line/u);
});

/** The ref that a job's workspace checkout takes, or undefined for the run's own commit. */
function checkoutRef(document: string, at: string[]): unknown {
	const node = parseDocument(document).getIn(at);
	assert.ok(isMap(node), `${at.join(".")} is a job`);
	const steps = asArray(asRecord(node.toJSON(), "job").steps, "steps").map((entry) =>
		asRecord(entry, "step"),
	);
	const checkout = steps.find(
		(entry) => typeof entry.uses === "string" && entry.uses.startsWith("actions/checkout@"),
	);
	assert.ok(checkout, `${at.join(".")} checks out the repository`);
	return isRecord(checkout.with) ? checkout.with.ref : undefined;
}

/** A first component without a dot or a port names a Docker Hub namespace, not a registry. */
function dockerHub(image: string): boolean {
	const head = image.includes("/") ? (image.split("/")[0] ?? "") : "";
	return head === "" || head === "docker.io" || (!/[.:]/u.test(head) && head !== "localhost");
}

await test(
	"a database job pulls the published PostgreSQL image, or builds it on the mirror's base",
	runnerStepsOnly,
	async (t) => {
		const action = parseDocument(
			await readFile(".github/actions/postgres-image/action.yml", "utf8"),
		);
		const start = action.getIn(["runs", "steps", 0, "run"]);
		const wait = action.getIn(["runs", "steps", 1, "run"]);
		assert.ok(typeof start === "string" && typeof wait === "string");
		const dockerfile = await readFile("docker/postgres/Dockerfile", "utf8");
		const base = /^FROM (?<base>\S+@sha256:[a-f0-9]{64}) AS /mu.exec(dockerfile)?.groups?.base;
		assert.ok(base !== undefined);
		const published = "pull ghcr.io/hephaestus-build/postgres:base";
		const mirrored = `mirror.gcr.io/library/${base}`;
		const build = "-t postgres:ci docker/postgres";
		// `served` is what the stub registry answers a pull for.
		for (const [served, changed, expected] of [
			["ghcr.io", "false", [published, "tag ghcr.io/hephaestus-build/postgres:base postgres:ci"]],
			[
				"mirror.gcr.io",
				"false",
				[
					published,
					`pull ${mirrored}`,
					`build --build-context ${base}=docker-image://${mirrored} ${build}`,
				],
			],
			[
				"ghcr.io mirror.gcr.io",
				"true",
				[`pull ${mirrored}`, `build --build-context ${base}=docker-image://${mirrored} ${build}`],
			],
			["none", "false", [published, `pull ${mirrored}`, `build ${build}`]],
		] as const) {
			const directory = await mkdtemp(path.join(tmpdir(), "postgres-image-"));
			t.after(async () => rm(directory, { recursive: true, force: true }));
			const calls = path.join(directory, "calls");
			for (const [tool, body] of [
				[
					"docker",
					`echo "$*" >> "$CALLS"\n[ "$1" != pull ] && exit 0\ncase " $SERVED " in *" \${2%%/*} "*) exit 0;; esac\nexit 1`,
				],
				["timeout", 'shift\nexec "$@"'],
				// macOS has no flock. The wait step then runs after the status is there.
				[
					"flock",
					`[ "$1" = 9 ] || until [ -e "$RUNNER_TEMP/postgres-image/status" ]; do sleep 0.05; done`,
				],
			] as const) {
				await writeFile(path.join(directory, tool), `#!/bin/sh\n${body}\n`);
				await chmod(path.join(directory, tool), 0o755);
			}
			const environment = {
				BASE_SHA: "base",
				CALLS: calls,
				IMAGE_CHANGED: changed,
				PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
				RUNNER_TEMP: directory,
				SERVED: served,
				TAG: "postgres:ci",
			};
			const started = await runStep(start, environment);
			assert.equal(started.failed, false, started.diagnosis);
			const waited = await runStep(wait, environment);
			assert.equal(waited.failed, false, waited.diagnosis);
			const recorded = await readFile(calls, "utf8");
			assert.deepEqual(recorded.trim().split("\n"), expected, served);
		}
		// A group behind another one has a parent that is not on main and has no published image.
		const caller = await readFile(".github/workflows/cicd.yml", "utf8");
		const bases = [...caller.matchAll(/^ +postgres_base_sha: (?<base>.+)$/gmu)];
		assert.equal(bases.length, 3);
		for (const match of bases) {
			assert.match(
				String(match.groups?.base),
				/needs\.detect-changes\.outputs\.merge-group-base \|\| github\.sha/u,
			);
		}
		// The other database jobs pull, so only this one runs the build when the action changes.
		const drills = parseDocument(await readFile(".github/workflows/ci-build.yml", "utf8"));
		assert.match(
			String(
				step(drills, ["jobs", "postgres-drill"], "./.github/actions/postgres-image").get(
					"image-changed",
				),
			),
			/inputs\.drill_inputs_changed == 'true' && 'true' \|\| inputs\.postgres_image_changed/u,
		);
		assert.match(pathFilter(caller, "postgres-drill"), /\.github\/actions\/postgres-image\/\*\*/u);
	},
);

// docs/contributor/ci-cd.mdx § Docker Hub images: Docker Hub refuses anonymous reads in bursts.
await test("CI reads Docker Hub images from the cache or through the mirror", async () => {
	const toolchain = parseDocument(
		await readFile(".github/actions/setup-toolchain/action.yml", "utf8"),
	);
	assert.equal(
		toolchain.getIn(["runs", "steps", 0, "uses"]),
		"./.github/actions/docker-hub-mirror",
		"setup-toolchain sets up the mirror before a job reads Docker Hub",
	);
	const mirrorAction = await readFile(".github/actions/docker-hub-mirror/action.yml", "utf8");
	// `docker logout docker.io` leaves the runner's https://index.docker.io/v1/ credential in place.
	assert.match(mirrorAction, /^\s*(?:run: )?docker logout\s*$/mu);
	// A reload of dockerd's configuration empties its host-gateway address, which k3d needs.
	assert.doesNotMatch(mirrorAction, /systemctl (?:reload|restart) docker|daemon\.json/u);
	const sources = await workflowSources();
	const build = parseDocument(sources.get(".github/workflows/ci-images.yml") ?? "");
	const steps = build.getIn(["jobs", "build", "steps"]);
	assert.ok(isSeq(steps));
	const uses = steps.items.map((item) => (isMap(item) ? String(item.get("uses")) : ""));
	const mirror = uses.indexOf("./.github/actions/docker-hub-mirror");
	const buildx = uses.findIndex((value) => value.startsWith("docker/setup-buildx-action@"));
	assert.ok(mirror !== -1 && mirror < buildx, "dockerd pulls the BuildKit image anonymously");
	assert.equal(
		step(build, ["jobs", "build"], "docker/setup-buildx-action").get("buildkitd-config"),
		".github/actions/docker-hub-mirror/buildkitd.toml",
	);
	for (const [file, source] of sources) {
		// The runner pulls a job or service container before any step can set up the mirror.
		const jobs = parseDocument(source).get("jobs");
		for (const definition of isMap(jobs) ? jobs.items.map((item) => item.value) : []) {
			if (!isMap(definition)) {
				continue;
			}
			const services = definition.get("services");
			for (const container of [
				definition.get("container"),
				...(isMap(services) ? services.items.map((item) => item.value) : []),
			]) {
				const image = isMap(container) ? container.get("image") : container;
				if (typeof image === "string") {
					assert.equal(dockerHub(image), false, `${file}: ${image}`);
				}
			}
		}
	}
	// A k3d node image comes from the cache, and k3s's containerd reads Docker Hub through the mirror.
	const registries = asRecord(
		parseDocument(
			await readFile(".github/actions/docker-hub-mirror/k3s-registries.yaml", "utf8"),
		).toJSON(),
		"k3s registries",
	);
	assert.deepEqual(registries, {
		mirrors: { "docker.io": { endpoint: ["https://mirror.gcr.io"] } },
	});
	let clusters = 0;
	for (const [file, source] of sources) {
		const { jobs } = asRecord(parseDocument(source).toJS(), file);
		for (const [name, definition] of Object.entries(isRecord(jobs) ? jobs : {})) {
			const sequence = asArray(asRecord(definition, name).steps ?? [], name).map((item) =>
				asRecord(item, name),
			);
			const create = sequence.findIndex(
				(item) => typeof item.run === "string" && item.run.includes("k3d cluster create"),
			);
			if (create === -1) {
				continue;
			}
			clusters += 1;
			const run = String(sequence[create]?.run);
			assert.match(
				run,
				/--registry-config \.github\/actions\/docker-hub-mirror\/k3s-registries\.yaml/u,
				`${file} ${name}`,
			);
			assert.match(run, /--image "\$NODE_IMAGE"/u, `${file} ${name}`);
			assert.doesNotMatch(run, /pull-images\.ts [^\n]*\$NODE_IMAGE/u, `${file} ${name}`);
			assert.ok(
				sequence
					.slice(0, create)
					.some(
						(item) =>
							item.uses === "./.github/actions/pinned-images" &&
							asRecord(item.with, name).images === `\${{ env.NODE_IMAGE }}`,
					),
				`${file} ${name} loads its node image from the cache`,
			);
		}
	}
	assert.ok(clusters >= 2, "the k3d legs and the chart upgrade create clusters");
	// The workflow loads the image that the script runs.
	for (const [script, pattern, workflow] of [
		[
			"scripts/check-alert-rules.ts",
			/prom\/prometheus:[^@\s]+@sha256:[a-f0-9]{64}/u,
			"ci-quality-gates.yml",
		],
		[
			"scripts/check-client-generators.ts",
			/swift:[^@\s"]+@sha256:[a-f0-9]{64}/u,
			"ci-quality-gates.yml",
		],
		["scripts/postgres-init-test.ts", /postgres:18-bookworm@sha256:[a-f0-9]{64}/u, "ci-build.yml"],
		[
			"scripts/release-upgrade-test.ts",
			/node:[^@\s"]+-trixie-slim@sha256:[a-f0-9]{64}/u,
			"release-upgrade.yml",
		],
	] as const) {
		const pinned = pattern.exec(await readFile(script, "utf8"))?.[0];
		assert.ok(pinned !== undefined, script);
		const source = sources.get(`.github/workflows/${workflow}`) ?? "";
		assert.ok(source.includes(`images: ${pinned}`), `${workflow} loads ${pinned}`);
	}
});

// A Testcontainers fixture that pulls from Docker Hub at test time can stall past the test's timeout.
await test("The integration jobs load every Docker Hub image that a test fixture starts", async () => {
	const tests = parseDocument(await readFile(".github/workflows/ci-tests.yml", "utf8"));
	const loaded = new Set(
		String(
			step(tests, ["jobs", "server-integration"], "./.github/actions/pinned-images").get("images"),
		)
			.split("\n")
			.map((image) => image.trim()),
	);
	const pinned = new Set<string>();
	for (const file of await posixGlob("server/application/src/test/java/**/*.java")) {
		const source = await readFile(file, "utf8");
		if (!source.includes("org.testcontainers")) {
			continue;
		}
		for (const { groups } of source.matchAll(/"(?<image>[^"\s]+@sha256:[a-f0-9]{64})"/gu)) {
			const image = groups?.image ?? "";
			if (dockerHub(image)) {
				pinned.add(image);
			}
		}
	}
	assert.ok(pinned.size > 0);
	assert.deepEqual(
		[...pinned].filter((image) => !loaded.has(image)),
		[],
		"ci-tests.yml loads these fixture images",
	);
});

function envValue(scope: unknown, name: string): unknown {
	return isMap(scope) && isMap(scope.get("env")) ? scope.getIn(["env", name]) : undefined;
}

// The image list names the cache entry, so a job finds the entry only if the warm job wrote that list.
await test("The warm job writes every image list that a job reads from the cache", async () => {
	const warmer = ".github/workflows/cache-images.yml";
	const lists = new Map<string, Set<string>>();
	for (const [file, source] of await workflowSources()) {
		const workflow = parseDocument(source);
		const jobs = workflow.get("jobs");
		for (const definition of isMap(jobs) ? jobs.items.map((item) => item.value) : []) {
			const steps = isMap(definition) ? definition.get("steps") : undefined;
			for (const item of isSeq(steps) ? steps.items : []) {
				const inputs = isMap(item) ? item.get("with") : undefined;
				if (
					!isMap(item) ||
					item.get("uses") !== "./.github/actions/pinned-images" ||
					!isMap(inputs) ||
					inputs.get("cache") === "false"
				) {
					continue;
				}
				const images = String(inputs.get("images")).replaceAll(
					/\$\{\{\s*env\.(?<name>\w+)\s*\}\}/gu,
					(_, name: string) => String(envValue(definition, name) ?? envValue(workflow, name)),
				);
				const list = images
					.split("\n")
					.map((image) => image.trim())
					.filter((image) => image !== "")
					.toSorted()
					.join("\n");
				for (const image of list.split("\n")) {
					// `docker save` of a name without a tag would write every local tag of that name.
					assert.match(image, /^\S+:[^\s:@/]+@sha256:[a-f0-9]{64}$/u, file);
				}
				lists.set(list, (lists.get(list) ?? new Set()).add(file));
			}
		}
	}
	const read = [...lists].filter(([, files]) => !files.has(warmer)).map(([list]) => list);
	assert.deepEqual(read, [], `${warmer} writes no entry for these lists`);
	const unread = [...lists].filter(([, files]) => files.size === 1 && files.has(warmer));
	assert.deepEqual(unread, [], `${warmer} writes an entry that no job reads`);
});

// Ryuk is a Docker Hub image that each test JVM would pull, and a discarded runner needs no reaper.
await test("The integration and database jobs start no Ryuk", async () => {
	const tests = parseDocument(await readFile(".github/workflows/ci-tests.yml", "utf8"));
	const run = namedStep(tests, ["jobs", "server-integration"], "Run integration tests");
	assert.equal(run.getIn(["env", "TESTCONTAINERS_RYUK_DISABLED"]), "true");
	assert.equal(tests.getIn(["jobs", "server-integration", "runs-on"]), "ubuntu-latest");
	const build = parseDocument(await readFile(".github/workflows/ci-build.yml", "utf8"));
	const database = namedStep(build, ["jobs", "server-database-1"], "Run database contract tests");
	assert.equal(database.getIn(["env", "TESTCONTAINERS_RYUK_DISABLED"]), "true");
	assert.equal(build.getIn(["jobs", "server-database-1", "runs-on"]), "ubuntu-latest");
});
