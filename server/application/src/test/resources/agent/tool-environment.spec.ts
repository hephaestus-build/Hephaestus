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
