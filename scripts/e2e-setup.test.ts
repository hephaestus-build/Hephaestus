import assert from "node:assert/strict";

import { test } from "node:test";

import {
	definePractices,
	ensureProviderBudget,
	includeTarget,
	replaceScmToken,
} from "./e2e-setup.ts";
import { asRecord } from "./lib/json.ts";

void test("E2E setup writes complete final definitions and preserves the optimistic version string", async () => {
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
		const definition = asRecord(body.definition, "Definition");
		assert.equal(typeof definition.criteria, "string");
		for (const field of ["name", "reviewOn", "reads", "reviewedBy", "commentAtPlace", "guidance"]) {
			assert.ok(field in definition, field);
		}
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

void test("E2E setup leaves a GitHub App credential in place", async () => {
	await replaceScmToken(
		async () => assert.fail("GitHub setup must not replace the connection credential"),
		{ workspaceSlug: "test", provider: "github", pat: "example" },
	);
});

void test("E2E setup includes the target project unless the connection reads it already", async () => {
	const target = { nativeId: "42", path: "group/project" };
	const connection = "/workspaces/test/connections/7";
	for (const [state, refusal] of [
		["reading"],
		["paused"],
		[undefined],
		[undefined, "Not shown."],
	]) {
		const writes: unknown[] = [];
		const included = includeTarget(
			async (method, path, body) => {
				if (method === "POST") {
					writes.push({ path, body });
					return { results: [{ nativeId: "42", refusal }] };
				}
				return path === `${connection}/projects`
					? { projects: state === undefined ? [] : [{ nativeId: "42", state }] }
					: [{ id: 7, kind: "GITLAB", state: "ACTIVE" }];
			},
			{ workspaceSlug: "test", provider: "gitlab" },
			target,
		);
		await (refusal === undefined ? included : assert.rejects(included, /Not shown\./u));
		assert.deepEqual(
			writes,
			state === "reading" ? [] : [{ path: `${connection}/projects`, body: { projects: [target] } }],
		);
	}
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
