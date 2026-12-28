import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

import {
	outsideWorkspace,
	redactCredentials,
	toolEnvironment,
} from "../../../main/resources/agent/pi-agent-sandbox.ts";
import { RUNNER_CREDENTIAL, runRunner, stagePractices } from "./program-host-runner.ts";
import { assertToolEnvironment } from "./tool-environment-check.ts";

void test("the tool environment keeps the shell's basics and Git's hardening, and nothing else", () => {
	assert.deepEqual(
		toolEnvironment({
			PATH: "/usr/bin",
			HOME: "/home/agent",
			LANG: "C.UTF-8",
			TMPDIR: "/tmp",
			GIT_CONFIG_COUNT: "1",
			GIT_CONFIG_KEY_0: "core.hooksPath",
			GIT_CONFIG_VALUE_0: "/nonexistent",
			GIT_TOKEN: "git-token",
			HEPHAESTUS_SANDBOX_TOKEN: "sandbox-token",
			LLM_PROXY_TOKEN: "proxy-token",
			LLM_PROXY_CLAIM: "{}",
			NODE_OPTIONS: "--require=x",
		}),
		{
			PATH: "/usr/bin",
			HOME: "/home/agent",
			LANG: "C.UTF-8",
			TMPDIR: "/tmp",
			GIT_CONFIG_COUNT: "1",
			GIT_CONFIG_KEY_0: "core.hooksPath",
			GIT_CONFIG_VALUE_0: "/nonexistent",
		},
	);
});

void test("a review's bash command gets only the tool environment, even where its process holds a stray secret", async (t) => {
	const cwd = mkdtempSync(path.join(tmpdir(), "pi-tool-environment-"));
	t.after(() => rmSync(cwd, { recursive: true, force: true }));
	stagePractices(cwd, [{ slug: "test-practice" }]);

	const exit = await runRunner(
		cwd,
		{},
		{
			PI_HOST_BASH_COMMAND: "env > tool-environment.txt",
			HEPHAESTUS_SANDBOX_TOKEN: "sandbox-token-sentinel",
			SOME_SERVICE_API_KEY: "api-key-sentinel",
		},
	);

	assert.ok(
		exit.stderr.includes("tool.called phase=review practice=0 tool=bash"),
		"the runner called bash",
	);
	// The runner holds the harness's credential, as a review runner holds its own.
	assertToolEnvironment(readFileSync(path.join(cwd, "tool-environment.txt"), "utf8"), [
		RUNNER_CREDENTIAL,
		"sandbox-token-sentinel",
		"api-key-sentinel",
	]);
});

void test("each review session has a folder of its own for temporary files", async (t) => {
	const cwd = mkdtempSync(path.join(tmpdir(), "pi-session-folders-"));
	t.after(() => rmSync(cwd, { recursive: true, force: true }));
	stagePractices(cwd, [{ slug: "first-practice" }, { slug: "second-practice" }]);

	const exit = await runRunner(
		cwd,
		{},
		{ PI_HOST_BASH_COMMAND: 'echo note >> "$TMPDIR/note"; wc -l < "$TMPDIR/note" >> lines.txt' },
	);

	assert.equal(exit.status, 0, exit.stderr);
	const lines = readFileSync(path.join(cwd, "lines.txt"), "utf8").trim().split(/\s+/u);
	assert.deepEqual(lines, ["1", "1"]);
});

void test(
	"no process environment that a review's bash command can read holds the runner's credential",
	{ skip: process.platform === "linux" ? false : "/proc/<pid>/environ is Linux's" },
	async (t) => {
		const cwd = mkdtempSync(path.join(tmpdir(), "pi-process-environments-"));
		t.after(() => rmSync(cwd, { recursive: true, force: true }));
		stagePractices(cwd, [{ slug: "test-practice" }]);

		const exit = await runRunner(
			cwd,
			{},
			{
				PI_HOST_BASH_COMMAND:
					"cat /proc/[0-9]*/environ > process-environments.txt 2>/dev/null; true",
			},
		);

		assert.ok(
			exit.stderr.includes("tool.called phase=review practice=0 tool=bash"),
			"the runner called bash",
		);
		const environments = readFileSync(path.join(cwd, "process-environments.txt"), "utf8");
		assert.ok(environments.includes("PI_RUNNER_CWD="), "the command read the runner's environment");
		assert.equal(environments.includes(RUNNER_CREDENTIAL), false);
	},
);

void test("the sandbox's entrypoint gives the driver the claim's token on standard input, not in its environment", (t) => {
	const bin = mkdtempSync(path.join(tmpdir(), "sandbox-entry-"));
	t.after(() => rmSync(bin, { recursive: true, force: true }));
	// A stand-in for node that records what the driver would start with.
	writeFileSync(
		path.join(bin, "node"),
		'#!/bin/sh\nenv > "$OUT/environment"\nprintf "%s\\n" "$@" > "$OUT/arguments"\ncat > "$OUT/input"\n',
		{ mode: 0o755 },
	);
	const entry = fileURLToPath(
		new URL("../../../../../../docker/agents/pi/sandbox-entry.sh", import.meta.url),
	);

	const started = spawnSync("/bin/sh", [entry], {
		env: {
			PATH: `${bin}:${process.env.PATH ?? ""}`,
			OUT: bin,
			HEPHAESTUS_GATEWAY_URL: "http://10.43.0.12:8081",
			HEPHAESTUS_SANDBOX_TOKEN: "sandbox-token-sentinel",
		},
		encoding: "utf8",
	});

	assert.equal(started.status, 0, started.stderr);
	const environment = readFileSync(path.join(bin, "environment"), "utf8");
	assert.ok(environment.includes("HEPHAESTUS_GATEWAY_URL=http://10.43.0.12:8081"));
	assert.equal(environment.includes("sandbox-token-sentinel"), false);
	assert.equal(readFileSync(path.join(bin, "input"), "utf8").trim(), "sandbox-token-sentinel");
	assert.deepEqual(readFileSync(path.join(bin, "arguments"), "utf8").trim().split("\n"), [
		"--disable-sigusr1",
		"--no-global-search-paths",
		"/opt/pi-sdk/driver.js",
	]);
});

void test(
	"a program that cannot start reports its spawn error to the caller, not a missing input",
	{ skip: process.platform === "win32" ? "ulimit is a POSIX shell's" : false },
	() => {
		const sandbox = new URL("../../../main/resources/agent/pi-agent-sandbox.ts", import.meta.url);
		// Every descriptor is taken, so the spawn fails with EMFILE before the child has streams.
		const program = `
			import { closeSync, openSync } from "node:fs";
			const { spawnWithCredential } = await import(${JSON.stringify(sandbox.href)});
			const held = [];
			try { for (;;) held.push(openSync("/dev/null", "r")); } catch {}
			const child = spawnWithCredential("true", [], {}, "credential");
			for (const descriptor of held) closeSync(descriptor);
			child.on("error", (error) => console.log("error event", error.code));
		`;
		const started = spawnSync(
			"/bin/sh",
			["-c", 'ulimit -n 128; exec "$0" --input-type=module -e "$1"', process.execPath, program],
			{ encoding: "utf8" },
		);
		assert.equal(started.status, 0, started.stderr);
		assert.match(started.stdout, /^error event E[MN]FILE$/mu);
	},
);

void test("the file tools open the workspace and bash's own output files, and a link out of the workspace counts where it leads", (t) => {
	const root = mkdtempSync(path.join(tmpdir(), "pi-workspace-"));
	t.after(() => rmSync(root, { recursive: true, force: true }));
	mkdirSync(path.join(root, "inputs"));
	writeFileSync(path.join(root, "inputs", "INDEX.md"), "index");
	symlinkSync("/etc/hosts", path.join(root, "inputs", "hosts"));
	const bashOutput = path.join(tmpdir(), "pi-bash-0123456789abcdef.log");

	assert.equal(outsideWorkspace("inputs/INDEX.md", root, root), undefined);
	assert.equal(outsideWorkspace("@inputs/INDEX.md", root, root), undefined);
	assert.equal(outsideWorkspace("inputs/not-yet.md", root, root), undefined);
	assert.equal(outsideWorkspace(bashOutput, root, root), undefined);
	for (const refused of [
		"/proc/self/environ",
		"/proc/1/environ",
		"../outside.txt",
		"inputs/hosts",
		"~/.ssh/id_ed25519",
		path.join(tmpdir(), "other.log"),
	]) {
		assert.ok(outsideWorkspace(refused, root, root)?.includes("is outside") === true, refused);
	}
});

void test("what leaves a sandbox to be stored carries no signed token", () => {
	const token = "eyJhbGciOiJFUzI1NiJ9.eyJzYW5kYm94X2lkIjoieCJ9.c2lnbmF0dXJlLXNlbnRpbmVs";
	assert.equal(redactCredentials(`seen ${token} here`), "seen [credential] here");
	assert.equal(
		redactCredentials(JSON.stringify({ text: `Bearer ${token}` })),
		'{"text":"Bearer [credential]"}',
	);
	assert.equal(
		redactCredentials("eyJ is only the start of a word"),
		"eyJ is only the start of a word",
	);
});
