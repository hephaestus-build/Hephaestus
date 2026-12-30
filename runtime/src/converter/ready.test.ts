import assert from "node:assert/strict";
import test from "node:test";
import { Client } from "pg";
import { run } from "./operator.ts";

await test("the check before the stop names each kind of open work and skips a table that the release lacks", async (t) => {
	const sql: string[] = [];
	const open = new Map<string, string>();
	let visible = true;
	t.mock.method(Client.prototype, "connect", async () => undefined);
	t.mock.method(Client.prototype, "end", async () => undefined);
	t.mock.method(Client.prototype, "query", async (statement: string, params: string[] = []) => {
		sql.push(statement);
		if (statement.includes("row_security_active")) {
			return { rows: [{ all: visible }] };
		}
		if (statement.includes("to_regclass")) {
			return { rows: [{ exists: params[0] !== "public.mentor_request" }] };
		}
		const table = /FROM public\.(?<table>[a-z_]+) WHERE/u.exec(statement)?.groups?.table;
		return { rows: table === undefined ? [] : [{ count: open.get(table) ?? "0" }] };
	});
	assert.deepEqual(await run(["--ready"]), {
		ready: true,
		open: {
			turns: 0,
			runs: 0,
			settlements: 0,
			actions: 0,
			boardRequests: 0,
			modelCalls: 0,
			publications: 0,
		},
		waiting: { reviews: 0 },
	});
	assert.equal(sql[0], "BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY");
	assert.equal(sql.at(-1), "COMMIT");
	assert.ok(!sql.some((statement) => statement.includes("FROM public.mentor_request")));

	open.set("agent_action", "2");
	open.set("review_job", "2");
	open.set("review", "3");
	const report = await run(["--ready"]);
	assert.deepEqual(report, {
		ready: false,
		open: {
			turns: 0,
			runs: 0,
			settlements: 2,
			actions: 2,
			boardRequests: 0,
			modelCalls: 0,
			publications: 0,
		},
		waiting: { reviews: 3 },
	});

	visible = false;
	await assert.rejects(run(["--ready"]), /all workspaces/u);
	assert.equal(sql.at(-1), "ROLLBACK");
});
