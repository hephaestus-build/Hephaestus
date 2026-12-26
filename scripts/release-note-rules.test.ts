import assert from "node:assert/strict";
import { test } from "node:test";

import { changeIsLinkOnly } from "./release-note-rules.ts";

const before = [
	"### v1.0.0-rc.8",
	"",
	"- Stop every role. See [Stopped schema upgrades](https://docs.hephaestus.build/admin/kubernetes#stopped-schema-upgrades).",
	"- Set `server.replicas` to 2.",
].join("\n");

void test("a change that only rewrites docs URLs keeps released upgrade steps", () => {
	const after = before.replace(
		"https://docs.hephaestus.build/admin/kubernetes#stopped-schema-upgrades",
		"https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades",
	);
	assert.equal(changeIsLinkOnly(before, after), true);
});

void test("a changed upgrade step fails, even with the same docs URLs", () => {
	assert.equal(changeIsLinkOnly(before, before.replace("to 2.", "to 3.")), false);
});

void test("an added line fails", () => {
	assert.equal(changeIsLinkOnly(before, `${before}\n- Restart the server.`), false);
});

void test("a released decision link can pin the same record without changing its text", () => {
	const path = "docs/decisions/0025-agent-job-queue-on-postgresql.md";
	const url = "https://github.com/hephaestus-build/Hephaestus/blob";
	const link = `[ADR 0025](${url}/main/${path})`;
	const pinned = link.replace("/main/", `/${"a".repeat(40)}/`);
	assert.equal(changeIsLinkOnly(link, pinned), true);
	assert.equal(changeIsLinkOnly(link.replace("hephaestus-build", "ls1intum"), pinned), true);
	assert.equal(changeIsLinkOnly(link, pinned.replace("0025-", "0026-")), false);
	assert.equal(changeIsLinkOnly(link, pinned.replace("ADR 0025", "ADR 0026")), false);
	assert.equal(changeIsLinkOnly(link, pinned.replace("hephaestus-build", "other")), false);
	assert.equal(changeIsLinkOnly(pinned, link), false);
});
