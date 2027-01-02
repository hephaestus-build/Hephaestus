import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { URL } from "node:url";
import { reason } from "#src/platform/runtime/schema.ts";

const server = new URL(
	"../../server/application/src/main/java/de/tum/cit/aet/hephaestus/reviews/runs/RuntimeProtocol.java",
	import.meta.url,
);

await test("the server takes each reason that a run can give, and no other", () => {
	const list = /REASONS = Set\.of\((?<names>[^)]*)\)/u.exec(readFileSync(server, "utf8"));
	const names = (list?.groups?.names ?? "").match(/\w+/gu);
	// The server refuses the whole message of a run that gives an unknown reason.
	assert.deepEqual(new Set(names), new Set(reason.options));
});
