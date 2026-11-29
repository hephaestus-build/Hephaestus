import assert from "node:assert/strict";
import { ChildProcess, spawnSync } from "node:child_process";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";
// oxlint-disable-next-line no-restricted-imports -- the regression is a call that outlives its timeout.
import { setTimeout as sleep } from "node:timers/promises";

import { createBashTool, createGrepTool } from "@earendil-works/pi-coding-agent";

function deniedSignal() {
	return Object.assign(new Error("kill EPERM"), { code: "EPERM", syscall: "kill" });
}

await test(
	"Pi bash reports its timeout even when the stop is denied",
	{ skip: process.platform === "win32", timeout: 5000 },
	async (context) => {
		const kill = process.kill.bind(process);
		const denied = Promise.withResolvers<number>();
		context.mock.method(process, "kill", (pid: number, signal?: NodeJS.Signals | number) => {
			if (pid < 0 && signal === "SIGKILL") {
				denied.resolve(pid);
			}
			throw deniedSignal();
		});
		const bash = createBashTool(process.cwd());
		const completed = assert.rejects(
			bash.execute("test", { command: "exec sleep 4", timeout: 0.05 }),
			/Command timed out after 0\.05 seconds/u,
		);
		const group = await denied.promise;
		try {
			assert.equal(
				await Promise.race([completed, sleep(1000, "still waiting", { ref: false })]),
				undefined,
			);
		} finally {
			kill(group, "SIGKILL");
			await completed;
		}
	},
);

await test(
	"Pi grep keeps the capped matches when its stop is denied",
	{ skip: spawnSync("rg", ["--version"]).status !== 0 },
	async (context) => {
		const root = await mkdtemp(path.join(tmpdir(), "pi-grep-stop-"));
		context.after(async () => rm(root, { recursive: true, force: true }));
		await writeFile(path.join(root, "fixture.txt"), "sample\nsample\nsample\n");
		let stops = 0;
		// oxlint-disable-next-line typescript/unbound-method -- call with the original receiver.
		const { kill } = ChildProcess.prototype;
		context.mock.method(
			ChildProcess.prototype,
			"kill",
			function (this: ChildProcess, signal?: NodeJS.Signals | number) {
				if (!this.spawnargs.includes("sample")) {
					return kill.call(this, signal);
				}
				stops += 1;
				context.after(() => {
					kill.call(this, "SIGKILL");
				});
				this.emit("error", deniedSignal());
				return false;
			},
		);
		const grep = createGrepTool(root);
		const result = await grep.execute("test", { pattern: "sample", limit: 2 });
		assert.equal(stops, 1);
		assert.deepEqual(result.details, { matchLimitReached: 2 });
		assert.deepEqual(result.content, [
			{
				type: "text",
				text: "fixture.txt:1: sample\nfixture.txt:2: sample\n\n[2 matches limit reached. Use limit=4 for more, or refine pattern]",
			},
		]);
	},
);
