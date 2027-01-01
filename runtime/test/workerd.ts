import { execFileSync } from "node:child_process";
import path from "node:path";
import { execPath } from "node:process";
import { test } from "node:test";

const cwd = path.resolve(import.meta.dirname, "..");
execFileSync(execPath, ["build.ts"], { cwd });
for (const scenario of [
	"success",
	"image",
	"late-start",
	"stopped-start",
	"read-outage",
	"wide",
	"parts",
	"overlap",
	"isolated",
	"trial",
	"sibling",
	"child",
	"child-unbound",
	"child-missing",
	"wait",
	"early",
	"timeout",
	"expired",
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
	"busy",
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
await test("a run that answers criteria", () => {
	execFileSync(execPath, ["test/criteria.ts"], { cwd });
});
await test("workflow conversation", () => {
	execFileSync(execPath, ["test/calibration-session.ts"], { cwd });
});
for (const [name, file] of [
	["Pi recovers an interrupted action and completion on disk", "recovery"],
	["one pull request, two people and a stop at each step", "session-workerd"],
	["Pi sends images only to the admitted model", "session-images"],
	["what a session shows and accepts", "session-door"],
	["a request without a review", "session-requests"],
	["how a person wants feedback", "session-preferences"],
	["a conversation that is too long for the model", "session-context"],
	["server erasure of a closed session", "session-retention"],
	["one personal session from two accounts", "session-absorption"],
]) {
	await test(String(name), () => {
		execFileSync(execPath, [`test/${String(file)}.ts`], { cwd });
	});
}
