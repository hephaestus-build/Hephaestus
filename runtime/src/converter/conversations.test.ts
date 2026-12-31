import assert from "node:assert/strict";
import test from "node:test";
import { Client } from "pg";
import { z } from "zod";
import { transferConversations } from "#src/mentor/convert.ts";
import { checksum, transfer } from "#src/mentor/import.ts";
import { control } from "#src/session/wire.ts";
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
	assert.deepEqual(await run(["--transfer-conversations"]), {
		owners: 0,
		records: 0,
		slackQuestionsWithoutPlace: 0,
	});
	assert.equal(sql.at(-1), "COMMIT");
	assert.deepEqual(
		receipts.map((receipt) => receipt.kind),
		["moved:conversations"],
	);
	assert.equal(send.mock.callCount(), 0);
});

await test("the engine accepts what the converter sends, and only the history of a person who left is closed", async (t) => {
	const room = {
		type: "room",
		id: "00000000-0000-4000-8000-000000000001",
		at: "2026-12-01T09:00:00Z",
		parent: null,
		fork: null,
		epoch: "1",
		read: null,
		cleared: null,
		active: "2026-12-01T09:00:00Z",
		team: null,
		user: null,
		channel: null,
	};
	let rooms = false;
	t.mock.method(Client.prototype, "query", async (statement: string) => {
		if (statement.includes("AS records")) {
			return { rows: [{ ready: true, records: "2" }] };
		}
		if (statement.includes("public.membership")) {
			return {
				rows: [
					{ workspace: "3", person: "7", left: false },
					{ workspace: "3", person: "8", left: true },
				],
			};
		}
		if (statement.startsWith("DECLARE")) {
			rooms = statement.includes("'room' AS type");
		}
		return { rows: rooms && statement.startsWith("FETCH") ? [{ value: room }] : [] };
	});
	const sent: string[] = [];
	t.mock.method(globalThis, "fetch", async (...[, init]: [URL, RequestInit]) => {
		const { body } = z
			.object({ body: z.union([control, transfer]) })
			.parse(JSON.parse(z.string().parse(init.body)));
		const { address } = body.owner;
		assert.equal(new Headers(init.headers).get("x-runtime-owner"), `session:${address}`);
		sent.push(`${address} ${body.op}`);
		if (body.op !== "import") {
			return Response.json({ ok: true, value: { state: "canceled" } });
		}
		const { ordinal, previous, row } = body;
		return Response.json({
			ok: true,
			value: row
				? { count: ordinal + 1, digest: await checksum(previous, row) }
				: { count: ordinal, digest: previous },
		});
	});
	process.env.HEPHAESTUS_RUNTIME_URL = "http://127.0.0.1:8787";
	process.env.HEPHAESTUS_RUNTIME_TOKEN = "x".repeat(32);
	assert.deepEqual(await transferConversations(new Client()), {
		owners: 2,
		records: 2,
		slackQuestionsWithoutPlace: 0,
	});
	assert.deepEqual(sent, [
		"mentor:3/7 import",
		"mentor:3/7 import",
		"mentor:3/8 import",
		"mentor:3/8 import",
		"mentor:3/8 close",
	]);
});
