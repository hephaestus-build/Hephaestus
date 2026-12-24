import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

import Ajv2020 from "ajv/dist/2020.js";

import { definePractices, ensureProviderBudget, replaceScmToken } from "./e2e-setup.ts";
import { asArray, asRecord, parseJson } from "./lib/json.ts";

void test("E2E setup writes complete final definitions and preserves the optimistic version string", async () => {
	const resources = "../server/application/src/main/resources/practices/";
	const schema = asRecord(
		parseJson(
			readFileSync(new URL(`${resources}default-catalog.schema.json`, import.meta.url), "utf8"),
		),
		"Schema",
	);
	const catalog = asRecord(
		parseJson(readFileSync(new URL(`${resources}default-catalog.json`, import.meta.url), "utf8")),
		"Catalog",
	);
	const validate = new Ajv2020({ strict: true, allErrors: true }).compile(schema);
	const writes: { method: string; path: string; body: unknown }[] = [];
	await definePractices(
		async (method, path, body) => {
			if (method === "GET") {
				return [{ slug: "submit-reviewable-work", currentVersion: { id: "9007199254740993" } }];
			}
			writes.push({ method, path, body });
			return {};
		},
		{ workspaceSlug: "test" },
	);
	const definitions = writes.filter(
		(write) => write.method === "POST" || !write.path.endsWith("/feedback-mode"),
	);
	assert.equal(definitions.length, 3);
	for (const write of definitions) {
		const body = asRecord(write.body, "Request");
		const copy = structuredClone(catalog);
		const group = asRecord(asArray(copy.groups, "Groups")[0], "Group");
		const entry = asRecord(asArray(group.practices, "Practices")[0], "Practice");
		entry.kind = "scm.pull_request";
		entry.definition = body.definition;
		assert.equal(validate(copy), true, JSON.stringify(validate.errors));
		assert.equal("bindings" in body, false);
		assert.equal("criteria" in body, false);
	}
	const update = asRecord(definitions[0]?.body, "Update");
	assert.equal(update.expectedVersionId, "9007199254740993");
	const modes = writes
		.filter((write) => write.path.endsWith("/feedback-mode"))
		.map((write) => asRecord(write.body, "Mode").feedbackMode);
	assert.deepEqual(modes, ["OFF", "AUTOMATIC", "AUTOMATIC", "AUTOMATIC"]);
});

void test("E2E setup replaces the token of the active connection to its own provider", async () => {
	const writes: unknown[] = [];
	const connections = [
		{ id: 3, kind: "GITLAB", state: "DISCONNECTED" },
		{ id: 5, kind: "OUTLINE", state: "ACTIVE" },
		{ id: 7, kind: "GITLAB", state: "ACTIVE" },
	];
	await replaceScmToken(
		async (method, path, body) => {
			if (method === "GET") {
				return path === "/workspaces/test/connections" ? connections : [];
			}
			writes.push({ method, path, body });
			return null;
		},
		{ workspaceSlug: "test", provider: "gitlab", pat: "example" },
	);
	assert.deepEqual(writes, [
		{ method: "PUT", path: "/workspaces/test/connections/7/token", body: { token: "example" } },
	]);
});

void test("E2E setup chooses no limit only for an unchosen provider cap", async () => {
	for (const choice of ["NOT_CHOSEN", "LIMIT", "NO_LIMIT", "NO_LIMIT_NOT_CHOSEN_BY_PERSON"]) {
		const writes: unknown[] = [];
		await ensureProviderBudget(async (method, path, body) => {
			if (method === "GET") {
				assert.equal(path, "/workspaces/test/llm/usage");
				return { ownProviderBudgetChoice: choice, instanceBudgetChoice: "NOT_CHOSEN" };
			}
			writes.push({ method, path, body });
			return null;
		}, "test");
		assert.deepEqual(
			writes,
			choice === "NOT_CHOSEN"
				? [{ method: "PUT", path: "/workspaces/test/llm/budget", body: { unlimited: true } }]
				: [],
		);
	}
});
