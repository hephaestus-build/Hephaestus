import { execFileSync } from "node:child_process";
import path from "node:path";
import { execPath } from "node:process";
import { test } from "node:test";

const cwd = path.resolve(import.meta.dirname, "..");
execFileSync(execPath, ["build.ts"], { cwd });
for (const scenario of [
	"success",
	"wide",
	"parts",
	"overlap",
	"notify",
	"isolated",
	"trial",
	"sibling",
	"child",
	"child-unbound",
	"child-missing",
	"wait",
	"timeout",
	"known",
	"truncated",
	"throttled",
	"throttled-correction",
	"rounds",
	"stuck",
	"continues",
	"limit",
	"reject",
	"conflict",
	"before-reserve",
	"after-reserve",
	"before-dispatch",
	"after-dispatch",
	"provider",
	"before-settle",
	"after-settle",
	"before-close",
	"after-close",
]) {
	await test(scenario, () => {
		const args = scenario === "success" ? [] : [scenario];
		execFileSync(execPath, ["test/smoke.ts", ...args], { cwd });
	});
}
await test("text run", () => {
	execFileSync(execPath, ["test/text.ts"], { cwd });
});
await test("calibration session", () => {
	execFileSync(execPath, ["test/calibration-session.ts"], { cwd });
});
await test("mentor session", () => {
	execFileSync(execPath, ["test/mentor-workerd.ts"], { cwd });
});
await test("mentor account absorption", () => {
	execFileSync(execPath, ["test/mentor-absorption.ts"], { cwd });
});
