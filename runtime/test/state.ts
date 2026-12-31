/**
 * Runs the scenarios that lose an engine or erase data against a real bucket: each engine starts on an
 * empty disk, so only the bucket carries state from one to the next. `workerd.ts` runs all scenarios on a disk.
 */
import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { once } from "node:events";
import path from "node:path";
import { env, execPath } from "node:process";
import { after, test } from "node:test";

const cwd = path.resolve(import.meta.dirname, "..");
// The image that `JournalMinio.java` pins. CI loads it before the job.
const image =
	"bitnamilegacy/minio:2025.7.23-debian-12-r5@sha256:6dabb4a2088c9a79908de3bc05f4586c23ad2182c8908e7e3acbf61c1467fb20";
const user = `test-${randomBytes(6).toString("hex")}`;
const password = randomBytes(24).toString("hex");
const docker = (args: string[], shared: NodeJS.ProcessEnv = {}) =>
	execFileSync("docker", args, { env: { ...env, ...shared }, encoding: "utf8" }).trim();

const container = docker(
	[
		"run",
		"--detach",
		"--rm",
		"--publish=127.0.0.1::9000",
		// The engine leaves its cluster when a write takes more than a second or so.
		"--tmpfs=/state:mode=1777,size=512m",
		"--env=MINIO_ROOT_USER",
		"--env=MINIO_ROOT_PASSWORD",
		"--entrypoint=minio",
		image,
		"server",
		"--address=:9000",
		"/state",
	],
	{ MINIO_ROOT_USER: user, MINIO_ROOT_PASSWORD: password },
);
after(() => {
	docker(["rm", "--force", "--volumes", container]);
});
const endpoint = `http://${docker(["port", container, "9000/tcp"])}`;
execFileSync(
	"curl",
	[
		"--silent",
		"--show-error",
		"--fail",
		"--retry=30",
		"--retry-all-errors",
		"--retry-delay=1",
		"--request=PUT",
		"--config=-",
		`${endpoint}/state`,
	],
	{ input: `aws-sigv4 = "aws:amz:us-east-1:s3"\nuser = "${user}:${password}"\n` },
);
execFileSync(execPath, ["build.ts"], { cwd });

await test("durable state in a bucket", { concurrency: 4 }, async (t) => {
	await Promise.all(
		[
			["session-absorption"],
			["session-workerd"],
			["session-retention"],
			["session-stop"],
			["calibration-session"],
			...[
				"wait",
				"timeout",
				"expired",
				"stop",
				"parts",
				"continues",
				"after-dispatch",
				"before-settle",
			].map((scenario) => ["smoke", scenario]),
		].map(async ([file = "", ...args]) =>
			t.test([file, ...args].join(" "), { timeout: 300_000 }, async ({ signal }) => {
				const scenario = spawn(execPath, [`test/${file}.ts`, ...args], {
					cwd,
					stdio: ["ignore", "ignore", "inherit"],
					signal,
					env: {
						...env,
						WORKERD_CLUSTER_BUCKET: "s3://state",
						...(file === "session-stop" && { WORKERD_CLUSTER_STOP_TIMEOUT_MS: "60000" }),
						AWS_ENDPOINT_URL_S3: endpoint,
						AWS_REGION: "us-east-1",
						AWS_ACCESS_KEY_ID: user,
						AWS_SECRET_ACCESS_KEY: password,
					},
				});
				assert.deepEqual(await once(scenario, "exit"), [0, null]);
			}),
		),
	);
});
