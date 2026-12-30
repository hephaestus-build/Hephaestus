import assert from "node:assert/strict";
import test from "node:test";
import { Client } from "pg";
import { run } from "./operator.ts";

await test("the release refuses an incomplete or active conversation source before sending any rows", async (t) => {
	const sql: string[] = [];
	t.mock.method(Client.prototype, "connect", async () => undefined);
	t.mock.method(Client.prototype, "end", async () => undefined);
	let ready = false;
	let records = "0";
	let different: string[] = [];
	const receipts: Record<string, string | undefined>[] = [];
	t.mock.method(Client.prototype, "query", async (statement: string, params: string[] = []) => {
		sql.push(statement);
		if (statement.includes("to_regclass")) {
			return { rows: [{ dropped: false }] };
		}
		if (statement.includes("conversion_receipt")) {
			if (statement.startsWith("INSERT")) {
				const [kind, count, digest] = params;
				receipts.push({ kind, records: count, digest });
			}
			return { rows: statement.includes("WHERE kind") ? receipts : [] };
		}
		if (statement.includes("conversion_differences")) {
			return { rows: different.map((name) => ({ name })) };
		}
		if (statement.includes("row_security_active") && !statement.includes("AS records")) {
			return { rows: [{ ready }] };
		}
		if (statement.includes("row_security_active")) {
			assert.match(statement, /conversation_entry/u);
			assert.match(statement, /conversation_turn/u);
			assert.match(statement, /QUEUED/u);
			assert.match(statement, /RUNNING/u);
			assert.match(statement, /pg_try_advisory_xact_lock/u);
			return { rows: [{ ready, records }] };
		}
		return { rows: [] };
	});
	const send = t.mock.method(globalThis, "fetch", async () => assert.fail("unexpected transfer"));
	process.env.HEPHAESTUS_RUNTIME_URL = "http://127.0.0.1:8787";
	process.env.HEPHAESTUS_RUNTIME_TOKEN = "x".repeat(32);
	await assert.rejects(run(["--transfer-conversations"]), /incomplete|active/u);
	assert.equal(sql.at(-1), "ROLLBACK");
	ready = true;
	records = "1";
	await assert.rejects(run(["--transfer-conversations"]), /record count/u);
	assert.equal(sql.at(-1), "ROLLBACK");
	records = "0";
	different = ["conversation_entry"];
	await assert.rejects(run(["--transfer-conversations"]), /source changed/u);
	assert.ok(!sql.some((statement) => statement.startsWith("INSERT")));
	different = [];
	assert.deepEqual(await run(["--transfer-conversations"]), { owners: 0, records: 0 });
	assert.equal(sql.at(-1), "COMMIT");
	assert.deepEqual(
		receipts.map((receipt) => receipt.kind),
		["moved:conversations"],
	);
	assert.equal(send.mock.callCount(), 0);
});
