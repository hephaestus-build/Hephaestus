import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { Client } from "pg";
import { apply, inspect } from "./apply.ts";
import { packageDigest } from "./conversion.ts";

const rows = (...values: unknown[]) => ({ rows: values, rowCount: values.length });
function fixture(t: TestContext) {
	const client = new Client();
	const workspaces = ["1", "2"];
	const source = { "workflow.ts": "throw new Error('private-source')" };
	const inventories = workspaces.map((workspace) => ({
		workspace,
		versions: [
			{
				workspace,
				id: workspace,
				key: "private-key",
				version: 1,
				digest: packageDigest(source),
				files: { ...source },
			},
		],
		pins: [
			{ workspace, practiceVersion: workspace, state: "DRAFT", workflow: null, script: false },
		],
	}));
	const versions: Record<string, unknown>[] = [];
	const saved: Record<string, unknown>[] = [];
	const calls: string[] = [];
	let owner: string | undefined;
	let previous = [0, 0];
	let writes = 0;
	const options = { failAt: "", barrier: true, limited: false, lostLock: false };
	t.mock.method(client, "query", async (sql: string, params: unknown[] = []) => {
		const statement = sql.trim();
		calls.push(statement);

		if (statement.startsWith("BEGIN")) {
			previous = [versions.length, saved.length];
			return rows();
		}
		if (statement === "ROLLBACK") {
			versions.length = previous[0] ?? 0;
			saved.length = previous[1] ?? 0;
			return rows();
		}
		if (
			statement === "COMMIT" ||
			statement.startsWith("SET LOCAL") ||
			statement.includes("pg_advisory_unlock")
		) {
			return rows();
		}
		if (statement.includes("pg_try_advisory_lock(")) {
			return rows({ locked: options.barrier });
		}
		if (statement.includes("row_security_active")) {
			return options.limited ? rows() : rows({ workspaces });
		}
		if (statement.includes("FOR UPDATE")) {
			return guarded(statement, params);
		}
		if (statement.includes("set_config")) {
			owner = String(params[0]);
			return rows();
		}
		assert.equal(params[0], owner);
		if (statement.includes("WITH selected AS")) {
			const current = inventories.find((item) => item.workspace === owner);
			return current ? rows({ inventory: current }) : rows();
		}
		if (statement.startsWith("SELECT") && statement.includes("public.workflow_version")) {
			return rows(...versions.filter((v) => v.workspace === owner));
		}
		if (statement.startsWith("SELECT") && statement.includes("public.workflow_head")) {
			return rows(...saved.filter((h) => h.workspace === owner));
		}
		return insert(statement, params);
	});
	function guarded(statement: string, params: unknown[]) {
		if (options.lostLock && statement.includes("pg_try_advisory_xact_lock")) {
			return rows();
		}
		return rows({ id: params[0] });
	}
	function insert(statement: string, params: unknown[]) {
		if (statement.startsWith("INSERT INTO public.workflow_version")) {
			writes += 1;
			const [workspace, key, version, digest, files, published] = params;
			const id = String(100 + versions.length);
			versions.push({ workspace, key, version, digest, files, published, id, commit: null });
			return rows({ id });
		}
		if (statement.startsWith("INSERT INTO public.workflow_head")) {
			if (owner === options.failAt) {
				throw new Error("forced late failure");
			}
			const [workspace, key, active, draft, activeReason, draftReason, refusals] = params;
			saved.push({
				workspace,
				key,
				active,
				draft,
				activeReason,
				draftReason,
				refusals,
				revision: "0",
			});
			return rows({});
		}
		throw new Error("Unexpected query.");
	}
	return { client, workspaces, options, inventories, versions, saved, calls, writes: () => writes };
}

await test("inspection binds all workspaces, omits private data and stops a stale plan before any write", async (t) => {
	const db = fixture(t);
	const summary = await inspect(db.client);
	assert.equal(summary.workspaces, 2);
	assert.equal(summary.drafts, 2);
	assert.equal(summary.successors, 2);
	assert.deepEqual(summary.refusals, { NO_EQUIVALENT: 2 });
	assert.doesNotMatch(JSON.stringify(summary), /private-key|private-source|workflow\.ts/u);
	assert.match(summary.digest, /^[0-9a-f]{64}$/u);
	assert.ok(db.calls[0]?.includes("READ ONLY") === true);
	assert.ok(
		db.calls.every((call) => !call.includes("FOR UPDATE") && !call.includes("INSERT INTO")),
	);
	const last = db.inventories.at(-1)?.versions[0];
	assert.ok(last);
	last.files["workflow.ts"] = "changed";
	await assert.rejects(apply(db.client, summary.digest), /inspection/u);
	assert.equal(db.writes(), 0);
	db.inventories.pop();
	await assert.rejects(apply(db.client, summary.digest));
	assert.equal(db.writes(), 0);
	db.options.limited = true;
	await assert.rejects(inspect(db.client));
});

await test("resume only exact committed workspaces and roll back a failed workspace", async (t) => {
	const db = fixture(t);
	const { digest } = await inspect(db.client);
	db.options.failAt = "2";
	await assert.rejects(apply(db.client, digest), /forced late failure/u);
	assert.equal(db.versions.length, 1);
	assert.equal(db.saved.length, 2);
	assert.ok(db.calls.some((call) => call.includes("pg_advisory_unlock")));
	const status = await inspect(db.client);
	assert.equal(status.digest, digest);
	assert.equal(status.pending, 1);
	db.options.failAt = "";
	const result = await apply(db.client, digest);
	assert.equal(result.pending, 0);
	assert.equal(db.versions.length, 2);
	assert.equal(db.writes(), 3);
	await apply(db.client, digest);
	assert.equal(db.writes(), 3);
});

await test("reject missing or changed conversion output in a later workspace before writing an earlier one", async (t) => {
	const db = fixture(t);
	const { digest } = await inspect(db.client);
	await apply(db.client, digest);
	db.versions.shift();
	db.saved.splice(0, 2);
	const row = db.versions[0];
	const head = db.saved.find((h) => h.key === "default");
	assert.ok(row && head);
	for (const [item, key, value] of [
		[row, "published", {}],
		[row, "files", {}],
		[row, "digest", "bad"],
		[head, "draft", "4"],
		[head, "revision", "1"],
		[head, "refusals", { "5": "READ_ONLY" }],
	] as const) {
		const original = item[key];
		item[key] = value;
		await assert.rejects(apply(db.client, digest));
		assert.equal(db.writes(), 2);
		item[key] = original;
	}
	db.saved.pop();
	await assert.rejects(inspect(db.client));
});

await test("recheck the migration barrier in each workspace transaction", async (t) => {
	const db = fixture(t);
	const { digest } = await inspect(db.client);
	db.options.lostLock = true;
	await assert.rejects(apply(db.client, digest), /migration lock/u);
	assert.equal(db.writes(), 0);
});
