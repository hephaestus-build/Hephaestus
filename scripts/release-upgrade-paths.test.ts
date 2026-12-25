import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import process from "node:process";
import { test } from "node:test";
import { pathToFileURL } from "node:url";

import { isMap, isSeq, parseDocument } from "yaml";

import { readCutoverSeeds } from "./lib/cutover-seeds.ts";
import { asArray } from "./lib/json.ts";
import { currentReleaseIdentity, releaseIdentityFor } from "./lib/release-identities.ts";
import { parseVersion } from "./lib/release-version.ts";
import { upgradeFloor } from "./lib/upgrade-floor.ts";

const childProcessFixture = new URL("fixtures/stub-child-processes.ts", import.meta.url).href;

/** The names of the settings that a `docker run` passes with `--env`, sorted. */
const settings = (call: readonly unknown[]) =>
	call
		.flatMap((arg, index) => (call[index - 1] === "--env" ? [String(arg).split("=", 1)[0]] : []))
		.toSorted((left, right) => String(left).localeCompare(String(right)))
		.join(" ");

await test("release and weekly runs use the supported seeded upgrade", () => {
	const workflow = parseDocument(readFileSync(".github/workflows/release-upgrade.yml", "utf8"));
	assert.equal(workflow.hasIn(["jobs", "upgrade", "strategy"]), false);
	assert.equal(workflow.hasIn(["on", "schedule"]), true);
	assert.equal(workflow.hasIn(["on", "workflow_call"]), true);
	const steps = workflow.getIn(["jobs", "upgrade", "steps"]);
	assert.ok(isSeq(steps));
	const resolver = steps.items.find((step) => isMap(step) && step.get("id") === "images");
	const driver = steps.items.find(
		(step) => isMap(step) && String(step.get("run")).includes("scripts/release-upgrade-test.ts"),
	);
	assert.ok(isMap(resolver));
	assert.ok(isMap(driver));
	// The latest published release is the second starting point, so a database that follows the candidates is seeded too.
	const latest = steps.items.find(
		(step) =>
			isMap(step) &&
			String(step.get("run")).includes("scripts/release-upgrade-test.ts") &&
			String(step.getIn(["env", "PREVIOUS_VERSION"])).includes("outputs.latest-version"),
	);
	assert.ok(isMap(latest));
	const release = parseDocument(readFileSync(".github/workflows/release.yml", "utf8"));
	assert.equal(
		release.getIn(["jobs", "upgrade-test", "uses"]),
		"./.github/workflows/release-upgrade.yml",
	);
});

// Before 1.0.0, a release names an older release for its notes, but the migrate run refuses a database below the
// upgrade floor, so the upgrade starts at the floor. A dispatch starts where asked. The latest published release of the
// checkout is the second starting point when it differs.
const floor = upgradeFloor().release.slice(1);
const afterFloor = `1.0.0-rc.${(parseVersion(floor)?.rc ?? 0) + 1}`;
const resolutions = [
	{
		source: "release",
		version: "0.95.0",
		tags: `v0.95.0 v1.0.0-rc.1 v${floor} v${afterFloor}`,
		previous: floor,
		latest: afterFloor,
	},
	{
		source: "dispatch",
		version: "0.95.0",
		tags: `v0.95.0 v1.0.0-rc.1 v${floor} v${afterFloor}`,
		previous: "0.95.0",
		latest: afterFloor,
	},
	{
		source: "release",
		version: "1.0.0-rc.1",
		tags: `v1.0.0-rc.1 v${floor}`,
		previous: floor,
		latest: "",
	},
	{
		source: "dispatch",
		version: "1.0.0-rc.1",
		tags: "v0.95.0 v1.0.0-rc.1",
		previous: "1.0.0-rc.1",
		latest: "",
	},
	{
		source: "dispatch",
		version: "1.0.0",
		tags: "v1.0.0-rc.9 v1.0.0",
		previous: "1.0.0",
		latest: "",
	},
] as const;

// In these rows, the candidates and the releases before them publish the server and agent images under their former
// names, and 1.0.0 under the new ones. The resolver reads the names from each tag's inventory, not from its version.
const imagesOf = (version: string) =>
	version.startsWith("1.0.0-") || version.startsWith("0.")
		? { server: "application-server", agent: "agent-pi" }
		: { server: "server", agent: "agent" };
const built = { server: `sha256:${"c".repeat(64)}`, postgres: `sha256:${"d".repeat(64)}` };
for (const { source, version, tags, previous, latest } of resolutions) {
	await test(`${source}: ${version} resolves its immutable image, and ${latest || "no"} latest release`, () => {
		const inventories = Object.fromEntries(
			tags.split(" ").map((tag) => {
				const names = imagesOf(tag.slice(1));
				return [
					tag,
					JSON.stringify({ images: [names.server, names.agent, "postgres"], upstream: [] }),
				];
			}),
		);
		const directory = mkdtempSync(path.join(tmpdir(), "upgrade-images-"));
		try {
			const preload = path.join(directory, "process.mjs");
			const output = path.join(directory, "output");
			const invocations = path.join(directory, "invocations");
			writeFileSync(
				preload,
				`import { appendFileSync } from "node:fs";
import { stubChildProcesses } from ${JSON.stringify(childProcessFixture)};
stubChildProcesses(
  (executable, args) => {
    if (executable !== "docker") throw new Error("Unexpected command: " + executable);
    appendFileSync(${JSON.stringify(invocations)}, args.join(" ") + "\\n");
    const pinned = args.find((arg) => arg.includes("@sha256:"))?.split("@")[1];
    return { status: 0, stdout: JSON.stringify({ digest: pinned ?? "sha256:" + "a".repeat(64) }), stderr: "" };
  },
  (executable, args) => {
    if (executable === "git" && args[0] === "show") {
      const inventory = ${JSON.stringify(inventories)}[args[1].split(":")[0]];
      if (inventory === undefined) throw new Error("Unexpected revision: " + args[1]);
      return inventory;
    }
    if (executable !== "git" || args[0] !== "tag") throw new Error("Unexpected command: " + executable);
    return args.includes("--points-at") ? "" : ${JSON.stringify(tags.split(" ").join("\n"))};
  },
);
`,
			);
			const { namespace } = currentReleaseIdentity();
			const result = spawnSync(
				process.execPath,
				["--import", pathToFileURL(preload).href, "scripts/resolve-release-upgrade-images.ts"],
				{
					encoding: "utf8",
					env: {
						...process.env,
						INPUT_PREVIOUS_VERSION: source === "release" ? version : "",
						INPUT_CANDIDATE_APP: source === "release" ? `${namespace}/server:candidate` : "",
						INPUT_POSTGRES: source === "release" ? `${namespace}/postgres:candidate` : "",
						REQUESTED_PREVIOUS: `v${version}`,
						GITHUB_REPOSITORY: "hephaestus-build/Hephaestus",
						GITHUB_SHA: "b".repeat(40),
						// Without a latest release, this run built only the Server image. PostgreSQL then has its commit tag.
						BUILT_IMAGES:
							source === "dispatch"
								? JSON.stringify(latest === "" ? { server: built.server } : built)
								: "",
						GITHUB_OUTPUT: output,
					},
				},
			);
			assert.equal(result.status, 0, result.stdout + result.stderr);
			const historicalNamespace = releaseIdentityFor(previous).namespace;
			const released = imagesOf(previous);
			assert.ok(
				readFileSync(invocations, "utf8").includes(
					`${historicalNamespace}/${released.server}:${previous} `,
				),
			);
			assert.match(readFileSync(output, "utf8"), /^previous-app=.*@sha256:[a-f0-9]{64}$/mu);
			assert.match(
				readFileSync(output, "utf8"),
				new RegExp(`^previous-version=${previous}$`, "mu"),
			);
			assert.match(
				readFileSync(output, "utf8"),
				new RegExp(`^previous-agent=.*/${released.agent}@sha256:[a-f0-9]{64}$`, "mu"),
			);
			assert.match(readFileSync(output, "utf8"), /^candidate-app=.*@sha256:[a-f0-9]{64}$/mu);
			if (source === "dispatch") {
				const calls = readFileSync(invocations, "utf8");
				assert.ok(
					readFileSync(output, "utf8").includes(
						`\ncandidate-app=${namespace}/server@${built.server}\n`,
					),
				);
				assert.ok(!calls.includes(`${namespace}/server:${"b".repeat(40)} `), calls);
				const tagged = `${namespace}/postgres:${"b".repeat(40)} `;
				assert.equal(calls.includes(tagged), latest === "", calls);
				if (latest !== "") {
					assert.ok(
						readFileSync(output, "utf8").includes(
							`\npostgres=${namespace}/postgres@${built.postgres}\n`,
						),
					);
				}
			}
			assert.match(readFileSync(output, "utf8"), new RegExp(`^latest-version=${latest}$`, "mu"));
			assert.match(
				readFileSync(output, "utf8"),
				latest === "" ? /^latest-app=$/mu : /^latest-app=.*@sha256:[a-f0-9]{64}$/mu,
			);
			if (latest !== "") {
				assert.ok(
					readFileSync(invocations, "utf8").includes(
						`${releaseIdentityFor(latest).namespace}/${imagesOf(latest).agent}:${latest} `,
					),
				);
			}
		} finally {
			rmSync(directory, { recursive: true, force: true });
		}
	});
}

// Both upgrade paths, with and without a stopped-upgrade waiver. These stubs prove orchestration; CI runs the
// PostgreSQL operations. Faults must fail at the check that owns them.
const UPGRADE_FAULTS = {
	"the candidate pull fails": /Could not pull target-image/u,
	"the fresh schema differs": /The upgraded schema differs from a fresh one/u,
	"a repeated migration changes the history": /The migration changed the Liquibase history/u,
	"a repeated migration changes a seeded row":
		/Expected disposition of conversion seed .+ after the repeated migration failed: the seeded row changed/u,
};
for (const scenario of [
	"rolling",
	"stopped",
	"the candidate pull fails",
	"the fresh schema differs",
	"a repeated migration changes the history",
	"a repeated migration changes a seeded row",
] as const) {
	const stopped = scenario !== "rolling";
	// Without a committed conversion seed, no seeded row exists that a migration could change.
	const skip =
		scenario === "a repeated migration changes a seeded row" && readCutoverSeeds().length === 0;
	await test(`upgrade qualification: ${scenario}`, { skip }, () => {
		const directory = mkdtempSync(path.join(tmpdir(), "upgrade-seed-"));
		try {
			const commands = path.join(directory, "commands");
			const fixtures = path.join(directory, "fixtures");
			const preload = path.join(directory, "stubs.mjs");
			writeFileSync(
				preload,
				`import { appendFileSync, writeFileSync } from "node:fs";
import nodePath from "node:path";
import { mock } from "node:test";
import { stubChildProcesses } from ${JSON.stringify(childProcessFixture)};
const commands = ${JSON.stringify(commands)};
const fixtures = ${JSON.stringify(fixtures)};
const stopped = ${JSON.stringify(stopped)};
const scenario = ${JSON.stringify(scenario)};
// The candidate's migration of the seeded database, and the same migration again.
let candidateMigrations = 0;
let partialMigrations = 0;
let copied = false;
{
  const processes = ${JSON.stringify(new URL("lib/process.ts", import.meta.url).href)};
  mock.module(processes, {
    exports: {
      ...await import(processes),
      async output(executable, args) {
        if (executable !== "docker" || args[0] !== "pull") throw new Error("Unexpected pull");
        appendFileSync(commands, JSON.stringify(args) + "\\n");
        await Promise.resolve();
        if (scenario === "the candidate pull fails" && args.at(-1) === "target-image") throw new Error("timeout");
        appendFileSync(commands, JSON.stringify(["pulled", args.at(-1)]) + "\\n");
        return "";
      }
    }
  });
  mock.module(${JSON.stringify(new URL("lib/migration-guide.ts", import.meta.url).href)}, {
    exports: { stopEveryRoleEntries: () => (stopped ? ["#### 🔴 Stop every role for the upgrade"] : []) }
  });
}
// The provider recorder: the planted write twice, then the candidate's GitLab token check once it ran. The stubbed
// \`docker inspect\` names every release's address "running".
const recorded = [1, 2].map((sequence) => ({
  sequence, source: "planted", method: "POST", host: "slack.com", path: "/api/chat.postMessage", body: "planted"
}));
globalThis.fetch = async (input, init) => {
  const url = String(input);
  const after = /\\/calls\\?after=(\\d+)$/u.exec(url)?.[1];
  if (after !== undefined) return Response.json(recorded.filter(({ sequence }) => sequence > Number(after)));
  if (url.endsWith("/readyz")) return Response.json({ status: "UP" });
  // Every release from the upgrade floor on serves its API under /api and requires the CSRF token on a write.
  if (!url.startsWith("http://127.0.0.1:18080/api/")) throw new Error("Unexpected HTTP request: " + url);
  if ((init?.method ?? "GET") !== "GET" && !url.endsWith("/auth/dev-login")
    && new Headers(init?.headers).get("x-xsrf-token") !== "fixture-csrf") {
    return new Response(null, { status: 403 });
  }
  if (url.endsWith("/workspaces/gitlab/token-validation") && init?.method === "POST") {
    recorded.push({ sequence: 3, source: "running", method: "POST", host: "gitlab.com", path: "/api/graphql", body: "{}" });
    return Response.json({ status: 502 }, { status: 502 });
  }
  if (url.endsWith("/auth/dev-login")) {
    return new Response(null, { status: 204, headers: { "set-cookie": "HEPHAESTUS_AT=fixture; Path=/" } });
  }
  if (url.endsWith("/user/consent")) return Response.json({ noticeVersion: "fixture", completed: true });
  if (url.endsWith("/identity-providers")) return Response.json([{}]);
  if (url.endsWith("/workspaces") && init?.method === "POST") return new Response(null, { status: 201 });
  if (url.endsWith("/workspaces")) return Response.json([{ workspaceSlug: "upgrade-fixture" }]);
  if (url.endsWith("/user")) {
    return Response.json({ displayName: "Upgrade alice" }, { headers: { "set-cookie": "XSRF-TOKEN=fixture-csrf; Path=/" } });
  }
  if (url.endsWith("/admin/practice-catalog")) {
    return Response.json({ practices: [{ slug: "fixture", offered: true }] });
  }
  if (url.endsWith("/practices")) return Response.json([{ slug: "fixture" }]);
  // A rolling upgrade first runs the previous release on the candidate's schema and binds a review model there.
  if ((url.includes("/admin/llm/") || url.endsWith("/model-assignments/PRACTICE_REVIEW"))) {
    return Response.json({ id: 1 });
  }
  throw new Error("Unexpected HTTP request: " + url);
};
stubChildProcesses((executable, args, options) => {
  if (executable === "openssl") {
    // The recorder's certificates: each file that a step writes, with no content.
    for (const flag of ["-keyout", "-out"]) {
      const index = args.indexOf(flag);
      if (index >= 0) writeFileSync(nodePath.join(String(options.cwd), args[index + 1]), "");
    }
    return { status: 0, stdout: "", stderr: "" };
  }
  if (executable !== "docker") throw new Error("Unexpected command: " + executable);
  appendFileSync(commands, JSON.stringify(args) + "\\n");
  if (args.includes("--template=hephaestus")) copied = true;
  if (args.includes("--file=-")) {
    appendFileSync(fixtures, JSON.stringify([copied, candidateMigrations, options.input]) + "\\n");
  }
  if (args.at(-1) === "target-image" && args.includes("SPRING_PROFILES_ACTIVE=e2e,migrate")
    && args.some((arg) => arg.endsWith("/hephaestus"))) candidateMigrations += 1;
  if (args.at(-1) === "target-image" && args.includes("SPRING_PROFILES_ACTIVE=e2e,migrate")
    && args.some((arg) => arg.endsWith("/hephaestus_partial")) && ++partialMigrations === 1) {
    return { status: 1, stdout: "", stderr: "the upgrade test stops the migration here" };
  }
  const replayed = candidateMigrations === 2;
  if (replayed && scenario === "a repeated migration changes a seeded row"
    && options?.input?.startsWith("SET TRANSACTION READ ONLY;")) {
    return { status: 1, stdout: "", stderr: "the seeded row changed" };
  }
  let stdout = "", stderr = "", status = 0;
  if (args[0] === "port") stdout = "127.0.0.1:18080";
  else if (args[0] === "inspect") stdout = "running";
  else if (args.includes("--command")) {
    const sql = args.at(-1);
    if (sql.includes("WITH owned_relation AS")) {
      stdout = scenario === "the fresh schema differs" && args.includes("--dbname=hephaestus_fresh") ? "extra" : "same";
    }
    else if (sql.includes("INSERT INTO")) stdout = "7";
    else if (sql.includes("row_to_json(change)")) {
      stdout = replayed && scenario === "a repeated migration changes the history" ? "again" : "once";
    }
    else if (sql.includes("SELECT kind ||")) {
      stdout = "account|1\\nidentity|1\\nuser|1\\nworkspace|1\\nmembership|1\\nconnection|1";
    }
    else if (sql.includes("LEFT JOIN practice_version")) stdout = "0";
    else if (sql === "SELECT count(*) FROM databasechangelog;") {
      stdout = args.includes("--dbname=hephaestus_partial") ? String(1 + partialMigrations) : candidateMigrations ? "3" : "1";
    }
    else if (sql.includes("count(*)")) stdout = "1";
  }
  return { status, stdout, stderr };
});
`,
			);
			const result = spawnSync(
				process.execPath,
				[
					"--experimental-test-module-mocks",
					"--import",
					pathToFileURL(preload).href,
					"scripts/release-upgrade-test.ts",
					"old-image",
					"target-image",
					"postgres-image",
				],
				{
					encoding: "utf8",
					timeout: 15_000,
					env: {
						...process.env,
						PREVIOUS_VERSION: "0.95.1",
						PREVIOUS_AGENT_IMAGE: "agent-image",
					},
				},
			);
			if (scenario !== "rolling" && scenario !== "stopped") {
				assert.equal(result.status, 1, result.stdout + result.stderr);
				assert.match(result.stderr, UPGRADE_FAULTS[scenario]);
				if (scenario === "the candidate pull fails") {
					assert.doesNotMatch(readFileSync(commands, "utf8"), /"run"/u);
				}
				return;
			}
			assert.equal(result.status, 0, result.stdout + result.stderr);
			const checked = readFileSync(fixtures, "utf8").trim().split("\n");
			for (const { name, seed, expect } of readCutoverSeeds()) {
				// The interrupted migration needs the same rows. Two checks after a replay would miss a bad first upgrade.
				assert.ok(checked.includes(JSON.stringify([false, 0, seed])), name);
				for (const migrations of [1, 2]) {
					const check = JSON.stringify([true, migrations, `SET TRANSACTION READ ONLY;\n${expect}`]);
					assert.equal(
						checked.filter((line) => line === check).length,
						1,
						`${name} after migration ${migrations}`,
					);
				}
			}
			const invocations = existsSync(commands) ? readFileSync(commands, "utf8") : "";
			assert.ok(invocations.includes('"target-image"'), invocations);
			{
				assert.equal(
					/Previous application\/schema boot coverage is off/u.test(result.stdout),
					stopped,
				);
				const calls = invocations
					.trim()
					.split("\n")
					.map((line) => asArray(JSON.parse(line), "command"));
				const boots = calls.filter(
					(call) =>
						call[0] === "run" && (call.at(-1) === "old-image" || call.at(-1) === "target-image"),
				);
				const sequence = calls.flatMap((call) => {
					if (boots.includes(call)) {
						const database = String(
							call.find((arg) => String(arg).startsWith("SPRING_DATASOURCE_URL=")),
						)
							.split("/")
							.at(-1);
						const action = call.includes("SPRING_PROFILES_ACTIVE=e2e,migrate")
							? "migrate"
							: "serve";
						return [`${action} ${String(call.at(-1))} ${String(database)}`];
					}
					if (call.includes("--template=hephaestus")) {
						return [`copy to ${String(call.at(-1))}`];
					}
					if (String(call.at(-1)).includes("CREATE EVENT TRIGGER")) {
						return ["install stop"];
					}
					if (String(call.at(-1)).includes("DROP EVENT TRIGGER")) {
						return ["remove stop"];
					}
					if (String(call.at(-1)).includes("WITH owned_relation AS")) {
						return [`compare ${String(call.find((arg) => String(arg).startsWith("--dbname=")))}`];
					}
					return [];
				});
				assert.deepEqual(sequence, [
					"migrate old-image hephaestus",
					"serve old-image hephaestus",
					"copy to hephaestus_partial",
					"migrate target-image hephaestus",
					"serve target-image hephaestus",
					"migrate target-image hephaestus",
					...(stopped ? [] : ["serve old-image hephaestus"]),
					"install stop",
					"migrate target-image hephaestus_partial",
					"remove stop",
					...(stopped ? [] : ["serve old-image hephaestus_partial"]),
					"migrate target-image hephaestus_partial",
					"serve target-image hephaestus_partial",
					"migrate target-image hephaestus_fresh",
					"serve target-image hephaestus_fresh",
					"compare --dbname=hephaestus",
					"compare --dbname=hephaestus_fresh",
				]);
				assert.match(result.stdout, /stopped after 1 of 2 new change sets/u);
				assert.match(result.stdout, /Fresh and upgraded schemas match/u);
				for (const call of boots) {
					assert.ok(call.includes("JDK_JAVA_OPTIONS=-XX:TieredStopAtLevel=1"));
					for (let index = 0; index < call.length; index += 1) {
						if (call[index] === "--env") {
							assert.match(String(call[index + 1]), /^[A-Z_]+=.+/u, JSON.stringify(call));
						}
					}
				}
				// The migration runs again while the candidate is stopped.
				const stop = calls.findIndex(
					(call) => call[0] === "stop" && String(call.at(-1)).endsWith("-candidate"),
				);
				const start = calls.findIndex((call) => call[0] === "start");
				assert.ok(stop !== -1 && start > stop, `stop at ${stop}, start at ${start}`);
				assert.ok(
					calls
						.slice(stop, start)
						.some(
							(call) =>
								call.at(-1) === "target-image" &&
								call.includes("SPRING_PROFILES_ACTIVE=e2e,migrate"),
						),
				);
				// From the upgrade floor on, both releases read the same settings: a migration, and a server without
				// the agent runtime, boot the previous release as they boot the candidate.
				for (const role of ["SPRING_PROFILES_ACTIVE=e2e,migrate", "AGENT_ENABLED=false"]) {
					const shapes = (image: string) =>
						new Set(
							boots.filter((call) => call.at(-1) === image && call.includes(role)).map(settings),
						);
					assert.equal(shapes("old-image").size, 1, role);
					assert.deepEqual(shapes("old-image"), shapes("target-image"), role);
				}
				// The cached recorder needs no pull. Every other pull starts before the first ends.
				const images = [
					"old-image",
					"target-image",
					"postgres-image",
					...(stopped ? [] : ["agent-image"]),
				];
				const pulls = calls.filter(
					(call) => call[0] === "pull" || call[0] === "pulled" || call[0] === "run",
				);
				assert.deepEqual(
					pulls.slice(0, images.length),
					images.map((image) => ["pull", "--quiet", image]),
				);
				assert.deepEqual(
					pulls.slice(images.length, images.length * 2),
					images.map((image) => ["pulled", image]),
				);
			}
		} finally {
			rmSync(directory, { recursive: true, force: true });
		}
	});
}

await test("the upgrade refuses to run without the previous release version", () => {
	const result = spawnSync(
		process.execPath,
		["scripts/release-upgrade-test.ts", "old-image", "target-image", "postgres-image"],
		{ encoding: "utf8", timeout: 15_000, env: { ...process.env, PREVIOUS_VERSION: "" } },
	);
	assert.equal(result.status, 1, result.stdout + result.stderr);
	assert.match(result.stderr, /The upgrade needs PREVIOUS_VERSION/u);
});
