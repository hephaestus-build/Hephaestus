// Rehearses the conversion on invented rows in a throwaway PostgreSQL. Never point it at a real database:
// it creates and drops databases. The environment names the server, a template database that holds the seed and the
// schema before the conversion, and a command that applies the change sets to the database in PGDATABASE.
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import { readFileSync } from "node:fs";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import path from "node:path";
import { json } from "node:stream/consumers";
import test from "node:test";
import { URL } from "node:url";
import { Client } from "pg";
import { z } from "zod";

import { packageDigest, shipped } from "#src/converter/conversion.ts";
import { checksum, transfer } from "#src/mentor/import.ts";
import { control } from "#src/session/wire.ts";

const environment = z
	.object({
		REHEARSAL_ADMIN_URL: z.url({ hostname: /^(?:localhost|127\.0\.0\.1)$/u }),
		REHEARSAL_TEMPLATE: z.string().regex(/^[a-z0-9_]+$/u),
		// The rows and the schema of 1.0.0-rc.31, before the chain.
		REHEARSAL_RELEASE: z.string().regex(/^[a-z0-9_]+$/u),
		REHEARSAL_MIGRATE: z.string().min(1),
	})
	.parse(process.env);
const cli = path.join(import.meta.dirname, "../cli.ts");

async function command(file: string, args: string[], env: Record<string, string>) {
	const child = spawn(file, args, { env: { ...process.env, ...env } });
	let stdout = "";
	child.stdout.on("data", (text: Buffer) => {
		stdout += text.toString();
	});
	child.stderr.resume();
	const { promise, resolve } = Promise.withResolvers<number | null>();
	child.on("close", resolve);
	return { code: await promise, stdout };
}

const admin = async <T>(database: string, body: (client: Client) => Promise<T>) => {
	const url = new URL(environment.REHEARSAL_ADMIN_URL);
	url.pathname = `/${database}`;
	const client = new Client({ connectionString: url.href });
	try {
		await client.connect();
		return await body(client);
	} finally {
		await client.end();
	}
};

const message = z.object({ body: z.union([control, transfer]) });
// Acknowledges as the session store does: a repeated record must be the same, and no record may be skipped.
// The store itself is tested in test/session-workerd.ts.
async function engine(stopAfter = Number.POSITIVE_INFINITY) {
	const stores = new Map<
		string,
		{ digests: string[]; rows: NonNullable<z.infer<typeof transfer>["row"]>[]; closed: boolean }
	>();
	const state = { stopAfter, received: 0 };
	const answer = async (request: IncomingMessage, response: ServerResponse) => {
		state.received += 1;
		const { body } = message.parse(await json(request));
		const { address } = body.owner;
		assert.equal(request.headers["x-runtime-owner"], `session:${address}`);
		const store = stores.get(address) ?? { digests: [], rows: [], closed: false };
		stores.set(address, store);
		if (body.op !== "import") {
			assert.equal(body.op, "close");
			store.closed = true;
			response.writeHead(200, { "content-type": "application/json" });
			response.end(JSON.stringify({ ok: true, value: { state: "canceled" } }));
			return;
		}
		if (state.received > state.stopAfter || body.ordinal > store.digests.length) {
			response.writeHead(503).end();
			return;
		}
		let count = body.ordinal;
		let digest = body.previous;
		if (body.row !== null) {
			const { row } = body;
			digest = await checksum(body.previous, row);
			if (body.ordinal < store.digests.length && store.digests[body.ordinal] !== digest) {
				response.writeHead(409).end();
				return;
			}
			if (body.ordinal === store.digests.length) {
				store.digests.push(digest);
				store.rows.push(row);
			}
			count += 1;
		}
		response.writeHead(200, { "content-type": "application/json" });
		response.end(JSON.stringify({ ok: true, value: { count, digest } }));
	};
	const server = createServer((request, response) => {
		void (async () => {
			try {
				await answer(request, response);
			} catch {
				response.writeHead(500).end();
			}
		})();
	});
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const address = server.address();
	assert.ok(address !== null && typeof address === "object");
	const { port } = address;
	return { stores, state, server, url: `http://127.0.0.1:${port}` };
}

async function scenario(
	name: string,
	stopAfter?: number,
	template = environment.REHEARSAL_TEMPLATE,
) {
	const database = `rehearsal_${name}`;
	await admin("postgres", async (client) => {
		await client.query(`DROP DATABASE IF EXISTS ${database}`);
		// Another scenario can copy the template at the same moment.
		await client.query("SELECT pg_advisory_lock(9801)");
		await client.query(`CREATE DATABASE ${database} TEMPLATE ${template}`);
		// database-roles.sql takes this right from the owner too. A copied database does not keep the rights of its template.
		await client.query(`REVOKE TEMPORARY ON DATABASE ${database} FROM PUBLIC, hephaestus_owner`);
	});
	const store = await engine(stopAfter);
	const env = {
		PGDATABASE: database,
		HEPHAESTUS_RUNTIME_URL: store.url,
		HEPHAESTUS_RUNTIME_TOKEN: "x".repeat(32),
	};
	const convert = async (...args: string[]) => {
		const { code, stdout } = await command(process.execPath, [cli, ...args], env);
		return { code, report: stdout === "" ? undefined : (JSON.parse(stdout) as unknown) };
	};
	return {
		store,
		query: async (sql: string) =>
			admin(database, async (client) => {
				const { rows } = await client.query<Record<string, unknown>>(sql);
				return rows;
			}),
		// The converter's role, which the caller's environment names (PGUSER).
		app: async (sql: string) => {
			const client = new Client({ database });
			try {
				await client.connect();
				const { rows } = await client.query<Record<string, unknown>>(sql);
				return rows;
			} finally {
				await client.end();
			}
		},
		migrate: async (expected: "done" | "stopped" = "done") => {
			const result = await command("bash", ["-c", environment.REHEARSAL_MIGRATE], env);
			assert.equal(result.code === 0, expected === "done");
		},
		convert,
		code: async (...args: string[]) => {
			const { code } = await convert(...args);
			return code;
		},
		// What the check before the drop still finds.
		problems: async () => {
			const { report } = await convert("--verify");
			return z.object({ problems: z.array(z.string()) }).parse(report).problems;
		},
		close: async () => {
			store.server.close();
			await admin("postgres", async (client) =>
				client.query(`DROP DATABASE IF EXISTS ${database}`),
			);
		},
	};
}
type Scenario = Awaited<ReturnType<typeof scenario>>;
const quoted = (value: unknown) =>
	`'${(typeof value === "string" ? value : JSON.stringify(value)).replaceAll("'", "''")}'`;
const stored = (key: string) =>
	readFileSync(
		path.join(
			import.meta.dirname,
			`../../../../server/application/src/main/resources/workflows/bundled/${key}/workflow.ts`,
		),
		"utf8",
	);
// Three proposals wait beside the first practice: one with the shipped workflow, one with a workflow of its own, and one
// with the shipped workflow that was published.
// Five practices of one workspace. Two are copies from the catalog with the shipped workflow, and one of them is stopped.
// One has no workflow, so the default applies. The last two have a workflow that an admin wrote, and one of these is a
// copy from the catalog too.
function workflows() {
	const [changed, stopped, own] = [
		"merges-only-after-approval",
		"links-the-change-to-its-issue",
		"asks-answerable-questions",
	] as const;
	const definition = {
		name: "Invented",
		criteria: "Explain the purpose of the change.",
		about: "AUTHOR",
		reviewOn: { state: { state: ["OPEN"] }, events: ["scm.pull_request.opened"] },
		reads: { sources: [{ need: "REQUIRED", source: "scm.pull-request.core" }] },
		reviewedBy: { by: "HEPHAESTUS", limits: [], humanReason: null },
		guidance: {
			guide: null,
			visual: null,
			goingWell: null,
			whyItMatters: null,
			whatGoodLooksLike: null,
		},
		script: null,
		lineNotes: false,
		appliesWhen: null,
	};
	const base = (key: string) =>
		quoted({
			kind: "scm.pull_request",
			groupSlug: null,
			definition,
			workflow: { key, practiceKey: key, files: { "workflow.ts": stored(key) } },
		});
	const versions = [
		{ id: 9841, key: changed, text: stored(changed) },
		{ id: 9842, key: "our-own-check", text: "export default 'invented';\n" },
		{ id: 9843, key: stopped, text: stored(stopped) },
	].map(({ id, key, text }) => {
		const files = { "workflow.ts": text };
		return `(${id}, 9801, '${key}', 1, '${packageDigest(files)}', ${quoted(files)}, now())`;
	});
	return `INSERT INTO workflow_version (id, workspace_id, workflow_key, version, digest, files, created_at) VALUES ${versions.join(",")};
		INSERT INTO practice (id, workspace_id, slug, kind, current_version_id, state, stopped_at, feedback_mode, catalog_slug, catalog_base) VALUES
			(9851, 9801, 'shipped', 'scm.pull_request', 9861, 'ACTIVE', NULL, 'ON_REQUEST', '${changed}', ${base(changed)}),
			(9852, 9801, 'own', 'scm.pull_request', 9862, 'ACTIVE', NULL, NULL, NULL, NULL),
			(9853, 9801, 'default', 'scm.pull_request', 9863, 'ACTIVE', NULL, NULL, NULL, NULL),
			(9854, 9801, 'stopped', 'scm.pull_request', 9864, 'STOPPED', now(), NULL, '${stopped}', ${base(stopped)}),
			(9855, 9801, 'changed', 'scm.pull_request', 9865, 'ACTIVE', NULL, NULL, '${own}', ${base(own)});
		INSERT INTO catalog_entry (entry_type, slug, kind, definition, base) VALUES
			('PRACTICE', '${own}', 'scm.pull_request', ${base(own)}::jsonb - 'kind', ${base(own)});
		INSERT INTO practice_version (id, workspace_id, practice_id, number, definition, workflow_version_id, workflow_practice_key) VALUES
			(9861, 9801, 9851, 1, ${quoted(definition)}, 9841, '${changed}'), (9862, 9801, 9852, 1, ${quoted(definition)}, 9842, 'own'),
			(9863, 9801, 9853, 1, ${quoted(definition)}, NULL, NULL), (9864, 9801, 9854, 1, ${quoted(definition)}, 9843, '${stopped}'),
			(9865, 9801, 9855, 1, ${quoted(definition)}, 9842, 'our-own-check');
		INSERT INTO practice_version (id, workspace_id, practice_id, number, definition, workflow_version_id, workflow_practice_key, tried) VALUES
			(9866, 9801, 9851, 2, ${quoted({ ...definition, criteria: "Explain why the change is needed." })}, 9841, '${changed}', true),
			(9867, 9801, 9851, 3, ${quoted({ ...definition, criteria: "Explain the risk." })}, 9842, '${changed}', true),
			(9868, 9801, 9851, 4, ${quoted({ ...definition, criteria: "Explain the test." })}, 9841, '${changed}', true);
		INSERT INTO practice_version_publication (practice_version_id, workspace_id, practice_id, compared_version_id, published_at, channel, test_state)
			VALUES (9868, 9801, 9851, 9861, now(), 'ADMIN', 'NOT_NEEDED');`;
}
// The step that moves the unchanged copies of shipped practices writes only these tables.
const rewritten = [
	"practice",
	"practice_version",
	"practice_version_publication",
	"practice_version_use",
	"config_audit_event",
	"catalog_entry",
];
// A checksum of each other table, without the two columns that the drop removes. An unchanged table gives an equal one.
async function untouched(run: Scenario) {
	const names =
		await run.query(`SELECT relname AS name FROM pg_class WHERE relnamespace = 'public'::regnamespace AND relkind IN ('r', 'p')
		AND relname <> ALL (${quoted(`{${[...rewritten, ...dropped, "databasechangelog", "databasechangeloglock"].join(",")}}`)}) ORDER BY 1`);
	const sums = names.map(({ name }) => {
		const table = z.string().parse(name);
		return `SELECT '${table}' AS name, count(*)::int AS rows, md5(string_agg(h, ',' ORDER BY h)) AS sum
			FROM (SELECT md5((to_jsonb(t) - 'conversation_entry_id' - 'conversation_turn_id')::text) AS h FROM public."${table}" t) hashed`;
	});
	assert.ok(sums.length > 100);
	return run.query(sums.join(" UNION ALL "));
}
const convertWorkflows = async (run: Scenario) => {
	const { report } = await run.convert("--inspect");
	const { digest } = z.object({ digest: z.string() }).parse(report);
	assert.equal(await run.code("--apply", digest), 0);
};
const applied = async (run: Scenario) => {
	const [row] = await run.query(
		"SELECT count(*)::int AS applied FROM databasechangelog WHERE id = '1798604671463-20'",
	);
	return row?.applied;
};
async function practicesMoved(run: Scenario) {
	const practices = async () =>
		run.query(`SELECT p.id::int, to_jsonb(p) - 'current_version_id' - 'catalog_base' AS kept, v.number, v.definition,
				v.meaning_key::text AS meaning, w.workflow_key AS workflow, w.runtime_package IS NOT NULL AS converted,
				p.catalog_base #- '{workflow,files}' AS base, p.catalog_base #> '{workflow,files}' = w.files AS same_as_base
			FROM practice p JOIN practice_version v ON v.id = p.current_version_id
			LEFT JOIN workflow_version w ON w.id = v.workflow_version_id ORDER BY p.id`);
	const versions = async () =>
		run.query("SELECT * FROM practice_version WHERE id BETWEEN 9861 AND 9868 ORDER BY id");
	const successor = async () => {
		const [row] = await run.query(
			"SELECT id FROM workflow_version WHERE runtime_package ->> 'convertedFrom' = '9841'",
		);
		return row?.id;
	};
	const all = async () => ({
		others: await untouched(run),
		tables: await Promise.all(
			rewritten.map(async (table) =>
				run.query(`SELECT to_jsonb(t) AS row FROM ${table} t ORDER BY 1`),
			),
		),
	});
	const before = {
		practices: await practices(),
		versions: await versions(),
		others: await untouched(run),
	};
	assert.equal(await applied(run), 0);
	await run.migrate();
	assert.equal(await applied(run), 1);
	const moved = await successor();
	assert.ok(moved !== undefined);

	// Only the version, its package and the files of the base differ, and only for the two unchanged copies.
	assert.deepEqual(
		await practices(),
		before.practices.map((row) => {
			const number = new Map([
				[9851, 5],
				[9854, 2],
			]).get(Number(row.id));
			return number === undefined ? row : { ...row, number, converted: true };
		}),
	);
	assert.deepEqual(
		before.practices.map((row) => [row.id, row.same_as_base]),
		[
			[9851, true],
			[9852, null],
			[9853, null],
			[9854, true],
			[9855, false],
		],
	);
	// The proposal with the shipped workflow has the converted one now. Nothing else of any earlier version changed.
	assert.deepEqual(
		await versions(),
		before.versions.map((row) =>
			row.id === "9866" ? { ...row, workflow_version_id: moved } : row,
		),
	);
	// So no review, no occasion, no feedback and no setting came into being, ended or changed.
	assert.deepEqual(await untouched(run), before.others);
	assert.deepEqual(
		await run.query(`SELECT q.practice_id::int, q.compared_version_id::int AS compared, q.channel, q.test_state, q.expectation,
				(SELECT count(*)::int FROM practice_version_use u WHERE u.practice_version_id = q.practice_version_id) AS uses,
				(SELECT array_agg(a.changed_keys::text) FROM config_audit_event a WHERE a.entity_id = q.practice_id::text) AS audit
			FROM practice_version_publication q ORDER BY 1`),
		[
			[9851, 9861],
			[9854, 9864],
		].map(([practice_id, compared]) => ({
			practice_id,
			compared,
			channel: "UPGRADE",
			test_state: "NOT_NEEDED",
			expectation: null,
			uses: 1,
			audit: ["{versionId,catalogBaseDigest}"],
		})),
	);
	// The entry has a shipped package that no workspace stores.
	const { files } =
		shipped.get("asks-answerable-questions") ?? assert.fail("The release lacks a workflow.");
	assert.deepEqual(
		await run.query(
			"SELECT definition #> '{workflow,files}' AS definition, base #> '{workflow,files}' AS base FROM catalog_entry",
		),
		[{ definition: files, base: files }],
	);

	const done = await all();
	// When an owner accepts the moved proposal, it becomes the current version. Its workflow is the one of the base, so
	// the practice shows no change of the package. The published proposal would still bring the earlier workflow back.
	assert.deepEqual(
		await run.query(`SELECT v.id::int, p.catalog_base #> '{workflow,files}' = w.files AS same_as_base
			FROM practice p JOIN practice_version v ON v.practice_id = p.id AND v.tried
			JOIN workflow_version w ON w.id = v.workflow_version_id WHERE p.id = 9851 ORDER BY v.id`),
		[
			{ id: 9866, same_as_base: true },
			{ id: 9867, same_as_base: false },
			{ id: 9868, same_as_base: false },
		],
	);
	await run.query("DELETE FROM databasechangelog WHERE id = '1798604671463-20'");
	await run.migrate();
	assert.equal(await applied(run), 1);
	assert.deepEqual(await all(), done);
}
const told = readFileSync(new URL("told.seed.sql", import.meta.url), "utf8");
const results = readFileSync(new URL("results.seed.sql", import.meta.url), "utf8");
const planned = readFileSync(new URL("plan.seed.sql", import.meta.url), "utf8");
// The open review of the results seed, as a server left it that ran the chain of 28 December before the switch.
const opened = `SET session_replication_role = replica;
	UPDATE review_practice SET status = 'RUNNING' WHERE review_id = '00000000-0000-4000-8000-0000000097e6';
	INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch, leased_until, started_at)
		VALUES ('00000000-0000-4000-8000-0000000097c1', 9801, 'REVIEW', 'BATCH', 'review:9871', 'LEASED', 1, 1, now(), now());
	INSERT INTO review_job (id, review_id, workspace_id, submitted_at, status, trace_id, input, config_snapshot, run_id)
		VALUES ('00000000-0000-4000-8000-0000000097c2', '00000000-0000-4000-8000-0000000097e6', 9801, now(), 'RUNNING', 'invented',
			'{}', '{}', '00000000-0000-4000-8000-0000000097c1');
	INSERT INTO review_step (id, workspace_id, job_id, kind, evidence_copy_id, job_attempt, run_id, lease_epoch, status, content_bytes, call_key, asked_at)
		VALUES ('00000000-0000-4000-8000-0000000097c3', 9801, '00000000-0000-4000-8000-0000000097c2', 'WORKFLOW',
			'00000000-0000-4000-8000-0000000097c4', 1, '00000000-0000-4000-8000-0000000097c1', 1, 'RUNNING', 0, repeat('a', 64), now());
	INSERT INTO llm_usage_event (id, workspace_id, job_type, source_type, source_id, review_id, occurred_at, started_at, model_kind,
		pricing_state, initial_pricing_state, cost_usd, funding_source, call_state, run_id, lease_epoch)
		VALUES ('00000000-0000-4000-8000-0000000097c5', 9801, 'PRACTICE_REVIEW', 'REVIEW_JOB', '00000000-0000-4000-8000-0000000097c2',
			'00000000-0000-4000-8000-0000000097e6', now(), now(), 'CHAT', 'PRICED', 'PRICED', 0.25, 'INSTANCE', 'OPEN',
			'00000000-0000-4000-8000-0000000097c1', 1);
	INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch, stop_reason, started_at, ended_at)
		VALUES ('00000000-0000-4000-8000-0000000097c6', 9801, 'REVIEW', 'BATCH', 'review:9871', 'ENDED', 1, 1, 'COMPLETED', now(), now());
	INSERT INTO review_job (id, review_id, workspace_id, submitted_at, status, processing_status, completed_at, trace_id, input, config_snapshot, run_id, capture)
		VALUES ('00000000-0000-4000-8000-0000000097c7', '00000000-0000-4000-8000-0000000097e1', 9801, now(), 'COMPLETED', 'PENDING',
			now(), 'invented', '{}', '{}', '00000000-0000-4000-8000-0000000097c6',
			'{"copiesExpireAt": "2027-01-13T00:00:00Z", "unreadIssues": [{"reference": "invented/work#1", "reason": "NO_ACCESS"}]}');
	INSERT INTO review_step (id, workspace_id, job_id, kind, evidence_copy_id, job_attempt, run_id, lease_epoch, status, content_bytes, call_key, asked_at)
		VALUES ('00000000-0000-4000-8000-0000000097c8', 9801, '00000000-0000-4000-8000-0000000097c7', 'WORKFLOW',
			'00000000-0000-4000-8000-0000000097c9', 1, '00000000-0000-4000-8000-0000000097c6', 1, 'RUNNING', 0, repeat('b', 64), now());
	RESET session_replication_role`;
// Every table that the last change set drops. PostgreSQL checks no function body at a drop, so the rehearsal does.
const dropped = [
	"conversation",
	"conversation_entry",
	"conversation_turn",
	"personal_goal",
	"mentor_check_in",
	"problem_lineage",
	"review_job",
	"review_step",
	"review_attempt_input",
	"person_evidence_copy",
	"agent_run",
	"agent_sandbox",
	"attempt_public_key",
	"mentor_request",
	"mentor_event",
	"mentor_attempt",
	"mentor_attempt_basis",
	"mentor_attempt_basis_edge",
	"mentor_board_owner",
	"conversion_receipt",
];
// The sweep admits only its caller in Java, which signs the call with this key.
const sweep = (rule: string, subject: number, other: number | null) => `DO $$ BEGIN
	PERFORM set_config('hephaestus.sweep_admission', (SELECT encode(sha256(k.outer_pad || sha256(k.inner_pad || convert_to(
		concat_ws(':', 'person_row_sweep', '${rule}', ${subject}, '${other ?? "-"}', pg_current_xact_id(), pg_backend_pid(),
			extract(epoch FROM transaction_timestamp())), 'UTF8'))), 'hex') FROM lifecycle_private.sweep_key k), true);
	PERFORM public.person_row_sweep('${rule}', ${subject}, ${other ?? "NULL"}, NULL);
END $$`;
const receipts = "SELECT kind, records, digest, recorded_at FROM conversion_receipt ORDER BY kind";
const kept = async (run: Scenario) => {
	const [row] = await run.query(
		"SELECT to_regclass('public.personal_goal') IS NOT NULL AS kept, (SELECT count(*)::int FROM databasechangelog WHERE id = '1798604671463-17') AS applied",
	);
	return row;
};

const id = (end: string) => `00000000-0000-4000-8000-0000000098${end}`;

async function afterDrop(run: Scenario) {
	const names = dropped.join("|");
	assert.deepEqual(
		await run.query(`SELECT relname AS name FROM pg_class WHERE relnamespace = 'public'::regnamespace AND relname ~ '^(${names})$'
			UNION ALL SELECT p.oid::regprocedure::text FROM pg_proc p WHERE p.pronamespace = 'public'::regnamespace
				AND p.prosrc ~* '\\m(from|join|into|update|only|table)\\s+(public\\.)?(${names})\\M'`),
		[],
	);
	// PostgreSQL parses a SQL function against the catalog when it is created again.
	await run.query(`DO $$ DECLARE body text; BEGIN
		FOR body IN SELECT pg_get_functiondef(p.oid) FROM pg_proc p JOIN pg_language l ON l.oid = p.prolang
			WHERE p.pronamespace = 'public'::regnamespace AND l.lanname = 'sql' AND p.prokind = 'f'
				AND NOT EXISTS (SELECT FROM pg_depend d WHERE d.objid = p.oid AND d.deptype = 'e')
		LOOP EXECUTE body; END LOOP; END $$`);

	assert.deepEqual(
		await run.query("SELECT id, conversation_id, message_id FROM feedback_copy ORDER BY id"),
		[
			{ id: id("e4"), conversation_id: id("a3"), message_id: id("da") },
			{ id: id("e5"), conversation_id: id("a3"), message_id: null },
			{ id: id("e6"), conversation_id: null, message_id: null },
		],
	);
	assert.deepEqual(await run.query("SELECT address, state FROM session ORDER BY address"), [
		{ address: "mentor:9801/9811", state: "OPEN" },
		{ address: "mentor:9801/9812", state: "CLOSED" },
		{ address: "mentor:9802/9811", state: "OPEN" },
	]);
	// The two checks that named the dropped columns still hold.
	await assert.rejects(
		run.query(`UPDATE feedback_copy SET message_id = id WHERE id = '${id("e6")}'`),
		/ck_feedback_copy_chat/u,
	);
	await assert.rejects(
		run.query(`UPDATE feedback_copy SET body = 'Words.' WHERE id = '${id("e4")}'`),
		/immutable|keeps_no_words/u,
	);
	// One normal write on each table whose trigger or key read a dropped table.
	await run.query(`UPDATE feedback_copy SET stop_reason = 'NOTHING_NEW' WHERE id = '${id("e6")}'`);
	await run.query(`INSERT INTO llm_usage_event (id, workspace_id, job_type, source_type, source_id, occurred_at, started_at,
		model_kind, pricing_state, initial_pricing_state, cost_usd, funding_source, call_state)
		SELECT gen_random_uuid(), workspace_id, job_type, source_type, source_id, now(), now(), model_kind, pricing_state,
			initial_pricing_state, cost_usd, funding_source, call_state FROM llm_usage_event`);
	assert.deepEqual(
		await run.query(
			`SELECT * FROM erasure_export_owners('{"feedback_copy":{"rows":[{"columns":{"id":"${id("e4")}"}}]}}')`,
		),
		[{ erasure_export_owners: "9812" }],
	);
	// The sweep that this change set writes again still moves the profile to the account that stays.
	await run.query(`INSERT INTO learning_goal (id, account_id, words, started_by, state)
		VALUES ('${id("f1")}', 9814, 'Test the edge cases.', 'PERSON', 'ACTIVE');
		INSERT INTO own_note (id, account_id, text, revision)
		VALUES ('${id("f2")}', 9811, 'Kept.', 1), ('${id("f3")}', 9814, 'Joined.', 1);
		INSERT INTO feedback_preference (id, account_id, words)
		VALUES ('${id("f4")}', 9811, 'Short.'), ('${id("f5")}', 9814, 'Long.')`);
	await run.query(sweep("ACCOUNT_ABSORB", 9814, 9811));
	assert.deepEqual(
		await run.query(`DELETE FROM learning_goal WHERE id = '${id("f1")}' RETURNING account_id`),
		[{ account_id: "9811" }],
	);
	assert.deepEqual(await run.query("SELECT account_id, text, joined_ids FROM own_note"), [
		{ account_id: "9811", text: "Kept.\n\nJoined.", joined_ids: [id("f3")] },
	]);
	assert.deepEqual(
		await run.query("SELECT account_id, words, joined_ids FROM feedback_preference"),
		[{ account_id: "9811", words: "Short.", joined_ids: [id("f5")] }],
	);
	await run.query(`DELETE FROM feedback WHERE id = '${id("e2")}'`);
	await run.query(sweep("WORKSPACE_PURGE", 9801, null));
}

await test("conversion", { concurrency: 4 }, async (t) => {
	const steps = [
		t.test("a stopped transfer continues, and a repeated step changes no receipt", async () => {
			const run = await scenario("steps", 7);
			try {
				await run.migrate();
				const first = await run.query(receipts);
				await run.migrate();
				assert.deepEqual(await run.query(receipts), first);
				// The last change set stays out of the history, so MigratedSchemaWait holds every role.
				assert.deepEqual(await kept(run), { kept: true, applied: 0 });

				// The engine stops in the middle of the transfer.
				assert.equal(await run.code("--transfer-conversations"), 1);
				assert.deepEqual(await run.query(receipts), first);
				const { report } = await run.convert("--verify");
				assert.deepEqual(report, {
					problems: ["NOT_MOVED:conversations"],
					compared: first.length,
					conversations: "20",
					verified: false,
				});
				await run.migrate();
				assert.deepEqual(await kept(run), { kept: true, applied: 0 });

				run.store.state.stopAfter = Number.POSITIVE_INFINITY;
				const moved = {
					code: 0,
					report: { owners: 3, records: 20, slackQuestionsWithoutPlace: 0 },
				};
				assert.deepEqual(await run.convert("--transfer-conversations"), moved);
				const second = await run.query(receipts);
				assert.equal(second.length, first.length + 1);
				assert.deepEqual(await run.convert("--transfer-conversations"), moved);
				assert.deepEqual(await run.query(receipts), second);
				// A receipt of the transfer alone does not let the tables go.
				await run.migrate();
				assert.deepEqual(await kept(run), { kept: true, applied: 0 });
			} finally {
				await run.close();
			}
		}),
		t.test(
			"the check lets the old tables go once, and the goal and the messages stay",
			async () => {
				const run = await scenario("done");
				try {
					await run.query(told);
					await run.migrate();
					const { length: compared } = await run.query(receipts);
					assert.equal(await run.code("--transfer-conversations"), 0);
					const done = {
						code: 0,
						report: { problems: [], compared, conversations: "20", verified: true },
					};
					assert.deepEqual(await run.convert("--verify"), done);
					assert.deepEqual(await run.convert("--verify"), done);
					await run.migrate();
					assert.deepEqual(await kept(run), { kept: false, applied: 1 });
					await run.migrate();
					assert.deepEqual(await kept(run), { kept: false, applied: 1 });
					// An operator who repeats the two steps after the drop finds nothing to do.
					assert.deepEqual(await run.convert("--transfer-conversations"), {
						code: 0,
						report: { owners: 0, records: 0, slackQuestionsWithoutPlace: 0 },
					});
					assert.deepEqual(await run.convert("--verify"), {
						code: 0,
						report: { problems: [], compared: 0, conversations: "0", verified: true },
					});
					await afterDrop(run);
					assert.deepEqual(
						await run.query("SELECT id, account_id, state, words FROM learning_goal"),
						[
							{
								id: "00000000-0000-4000-8000-000000009811",
								account_id: "9811",
								state: "ENDED",
								words: "Write smaller pull requests.",
							},
						],
					);

					const rows = [...run.store.stores.values()].flatMap((store) => store.rows);
					assert.equal(rows.length, 20);
					// The store of a person who left is closed, as their session row is.
					assert.deepEqual(
						[...run.store.stores].flatMap(([address, store]) => (store.closed ? [address] : [])),
						["mentor:9801/9812"],
					);
					assert.equal(new Set(rows.map((row) => row.id)).size, 20);
					const sent = JSON.stringify(rows);
					assert.ok(!sent.includes("INVENTED-PAYLOAD-MUST-NOT-ARRIVE"));
					assert.ok(!sent.includes("weekly_digest.json"));
					assert.ok(sent.includes("Weekly digest for 30 November."));
				} finally {
					await run.close();
				}
			},
		),
		t.test(
			"an early question from Slack takes the direct message of its main conversation",
			async () => {
				const run = await scenario("slack");
				try {
					// Beside the seeded question without a place: one in a channel that is no direct message, two with one time, and
					// one with the time of a question that recorded the same direct message.
					await run.query(`SET session_replication_role = replica;
					INSERT INTO conversation_entry (id, conversation_id, workspace_id, account_id, created_at, kind, surface, seq, text,
						search_text, slack_ts, slack_post_team_id, slack_post_channel_id)
					SELECT ('00000000-0000-4000-8000-0000000098f' || q.n)::uuid, '${id("a3")}', 9801, 9812, '2026-12-05T10:00:00Z', 'USER', 'SLACK',
						10 + q.n, 'Invented.', 'Invented.', q.native, q.team, q.channel
					FROM (VALUES (1, '1700000000.000300', 'T0INVENTED', 'C0INVENTED'), (2, '1700000000.000400', NULL, NULL),
						(3, '1700000000.000400', NULL, NULL), (4, '1700000000.000500', 'T0INVENTED', 'D0INVENTED'),
						(5, '1700000000.000500', NULL, NULL)) q(n, native, team, channel);
					RESET session_replication_role`);
					await run.migrate();
					assert.deepEqual(await run.convert("--transfer-conversations"), {
						code: 0,
						report: { owners: 3, records: 25, slackQuestionsWithoutPlace: 4 },
					});
					const sent = run.store.stores.get("mentor:9801/9812")?.rows ?? [];
					assert.deepEqual(
						sent
							.filter((row) => row.type === "entry" && row.kind === "USER")
							.map((row) => (row.type === "entry" ? [row.native, row.team, row.channel] : [])),
						[
							["1700000000.000100", "T0INVENTED", "D0INVENTED"],
							["1700000000.000300", "T0INVENTED", "C0INVENTED"],
							["1700000000.000400", null, null],
							["1700000000.000400", null, null],
							["1700000000.000500", "T0INVENTED", "D0INVENTED"],
							["1700000000.000500", null, null],
						],
					);
					// The answer keeps what it recorded itself.
					assert.deepEqual(
						sent
							.filter((row) => row.type === "entry" && row.kind === "ANSWER")
							.map((row) => (row.type === "entry" ? [row.native, row.team, row.channel] : [])),
						[["1700000000.000200", null, null]],
					);
				} finally {
					await run.close();
				}
			},
		),
		t.test("a source that changed after the count gets no receipt", async () => {
			const run = await scenario("changed");
			try {
				await run.migrate();
				await run.query(
					"UPDATE conversation_entry SET vote = 'HELPFUL' WHERE slack_ts = '1700000000.000200'",
				);
				await run.query("UPDATE learning_goal SET state = 'ACTIVE'");
				assert.equal(await run.code("--transfer-conversations"), 1);
				assert.deepEqual(await run.problems(), [
					"DIFFERENT:conversation_entry",
					"DIFFERENT:learning_goal",
					"NOT_MOVED:conversations",
				]);
				await run.migrate();
				assert.deepEqual(await kept(run), { kept: true, applied: 0 });
			} finally {
				await run.close();
			}
		}),
		t.test(
			"an open comment edit that would stop the upgrade is open before the stop too",
			async () => {
				const run = await scenario("ready", undefined, environment.REHEARSAL_RELEASE);
				// The condition of the change set, read from its source.
				const { condition } =
					/<sqlCheck expectedResult="0"><!\[CDATA\[(?<condition>.*?)\]\]>/su.exec(
						readFileSync(
							path.join(
								import.meta.dirname,
								"../../../../server/application/src/main/resources/db/changelog/next/20261230145028-refactor-delivery-from-one-release.xml",
							),
							"utf8",
						),
					)?.groups ?? {};
				assert.ok(condition !== undefined);
				const stops = async () => {
					const [row] = await run.query(condition);
					return Object.values(row ?? {})[0] !== "0";
				};
				const open = async () => {
					const { report } = await run.convert("--ready");
					return z.object({ open: z.object({ actions: z.int() }) }).parse(report).open.actions;
				};
				try {
					assert.deepEqual([await stops(), await open()], [false, 0]);
					for (const [kind, key] of [
						["EDIT_FEEDBACK", "invented:EDIT"],
						["DELIVER_FEEDBACK", "invented:READBACK"],
					] as const) {
						await run.query(`INSERT INTO agent_action (id, created_at, updated_at, next_attempt_at, idempotency_key, delivery_key,
						kind, lane_key, max_attempts, payload, state, workspace_id)
						VALUES (gen_random_uuid(), now(), now(), now(), '${key}', '${key}', '${kind}', 'invented', 1, '{}', 'ADMITTED', 9801)`);
						assert.deepEqual([await stops(), await open()], [true, 1], kind);
						await run.query("DELETE FROM agent_action");
						assert.deepEqual([await stops(), await open()], [false, 0], kind);
					}
				} finally {
					await run.close();
				}
			},
		),
		t.test("a goal stays active only with the workspace that its last save chose", async () => {
			const run = await scenario("goals");
			try {
				await run.query(
					`UPDATE personal_goal SET words = 'Ask earlier.', workspace_id = 9801, workspace_revision = revision WHERE account_id = 9812`,
				);
				await run.query(`INSERT INTO personal_goal (account_id, goal_id, words, revision, workspace_id, workspace_revision)
					VALUES (9813, '00000000-0000-4000-8000-000000009813', E'\t\n', 5, 9801, 4)`);
				// Only NULL means a forgotten goal, so blank words stop the upgrade before it changes a row.
				await run.migrate("stopped");
				assert.deepEqual(
					await run.query("SELECT to_regclass('public.conversion_receipt') AS receipts"),
					[{ receipts: null }],
				);
				await run.query(
					"UPDATE personal_goal SET words = 'Read more tests.' WHERE account_id = 9813",
				);
				await run.migrate();
				assert.deepEqual(
					await run.query("SELECT account_id, state FROM learning_goal ORDER BY 1"),
					[
						{ account_id: "9811", state: "ENDED" },
						{ account_id: "9812", state: "ACTIVE" },
						{ account_id: "9813", state: "ENDED" },
					],
				);
			} finally {
				await run.close();
			}
		}),
		t.test("a workflow converts once, and one without an equivalent keeps its source", async () => {
			const run = await scenario("workflows");
			try {
				await run.query(workflows());
				await run.migrate();
				assert.equal(await run.code("--transfer-conversations"), 0);
				const inspected = await run.convert("--inspect");
				const summary = z
					.object({
						digest: z.string(),
						pending: z.int(),
						originals: z.int(),
						successors: z.int(),
						pins: z.int(),
						refusals: z.record(z.string(), z.int()),
					})
					.parse(inspected.report);
				assert.deepEqual(
					{ ...summary, digest: "" },
					{
						digest: "",
						pending: 1,
						originals: 3,
						successors: 3,
						pins: 8,
						refusals: { NO_EQUIVALENT: 1 },
					},
				);
				assert.deepEqual(await run.problems(), ["PENDING:workflows"]);
				const heads = `SELECT workflow_key, active_version_id IS NOT NULL AS active, active_blocked_reason AS reason, conversion_refusals AS refusals
					FROM workflow_head ORDER BY 1`;
				const originals =
					"SELECT * FROM workflow_version WHERE runtime_package IS NULL ORDER BY id";
				const before = await run.query(originals);
				assert.equal(await run.code("--apply", summary.digest), 0);
				const converted = await run.query(heads);
				assert.deepEqual(converted, [
					{ workflow_key: "default", active: true, reason: null, refusals: {} },
					{
						workflow_key: "links-the-change-to-its-issue",
						active: true,
						reason: null,
						refusals: {},
					},
					{ workflow_key: "merges-only-after-approval", active: true, reason: null, refusals: {} },
					{
						workflow_key: "our-own-check",
						active: false,
						reason: "READ_ONLY",
						refusals: { "9842": "NO_EQUIVALENT" },
					},
				]);
				assert.equal(await run.code("--apply", summary.digest), 0);
				assert.deepEqual(await run.query(heads), converted);
				assert.deepEqual(await run.query(originals), before);
				// The practices wait for the drop, because the check compares them with the count.
				await run.migrate();
				assert.equal(await applied(run), 0);
				assert.deepEqual(await run.problems(), []);
				await practicesMoved(run);
				assert.deepEqual(await run.query(heads), converted);
				assert.deepEqual(await run.query(originals), before);
				assert.deepEqual(await run.problems(), []);
			} finally {
				await run.close();
			}
		}),
		t.test("a review that was open at the stop ends and keeps its rows", async () => {
			const run = await scenario("open");
			const states = async () =>
				run.query(`SELECT r.status AS review, r.stop_reason, p.status AS practice, m.state AS item, m.reason,
						j.status AS job, a.state AS run, s.status AS step, u.call_state AS call, u.cost_usd::text AS cost
					FROM review r JOIN review_practice p ON p.review_id = r.id JOIN review_item m ON m.review_id = r.id
						JOIN review_job j ON j.review_id = r.id JOIN agent_run a ON a.id = j.run_id
						JOIN review_step s ON s.job_id = j.id JOIN llm_usage_event u ON u.source_id = j.id
					WHERE r.id = '00000000-0000-4000-8000-0000000097e6'`);
			try {
				await run.query(results);
				await run.query(opened);
				await run.migrate();
				const ended = [
					{
						review: "CANCELLED",
						stop_reason: "ENGINE_CHANGED",
						practice: "WITHHELD",
						item: "WITHHELD",
						reason: "ENGINE_CHANGED",
						job: "CANCELLED",
						run: "ENDED",
						step: "STOPPED",
						call: "SETTLED",
						cost: null,
					},
				];
				assert.deepEqual(await states(), ended);
				// The move of the review history refuses a job that nobody settled and a step that is still open.
				assert.deepEqual(
					await run.query(`SELECT j.status AS job, j.processing_status AS settled, s.status AS step
						FROM review_job j JOIN review_step s ON s.job_id = j.id ORDER BY j.id`),
					[
						{ job: "CANCELLED", settled: "DONE", step: "STOPPED" },
						{ job: "COMPLETED", settled: "FAILED", step: "STOPPED" },
					],
				);
				// The move would copy the capture to the archive. The rest of it stays.
				assert.deepEqual(
					await run.query("SELECT capture FROM review_job WHERE capture IS NOT NULL"),
					[{ capture: { copiesExpireAt: "2027-01-13T00:00:00Z" } }],
				);
				await run.migrate();
				assert.deepEqual(await states(), ended);
			} finally {
				await run.close();
			}
		}),
		t.test("no session tells a person again what they were told before", async () => {
			const run = await scenario("plan");
			try {
				await run.query(results);
				await run.query(planned);
				await run.migrate();
				const entry = {
					held: null,
					receipt: null,
					owes: false,
					unsure: false,
					elsewhere: false,
					reason: null,
				};
				const there = {
					...entry,
					place: "PRIVATE",
					state: "CLOSED",
					elsewhere: true,
					reason: "told on the work",
				};
				const send = "before:9872:00000000-0000-4000-8000-0000000097f5";
				assert.deepEqual(
					await run.query(`SELECT right(problem_id::text, 2) AS problem, place, state, held, receipt, owes, unsure, elsewhere, reason
						FROM feedback_plan WHERE item_id IN (9871, 9872) AND (person, account_id) = ('9812', 9812) ORDER BY problem_id, place DESC`),
					[
						{ problem: "b1", ...entry, place: "WORK", state: "SAID", receipt: "native-f2" },
						{ problem: "b1", ...there },
						{
							problem: "b2",
							...entry,
							place: "WORK",
							state: "CLOSED",
							elsewhere: true,
							reason: "told in private",
						},
						{
							problem: "b2",
							...entry,
							place: "PRIVATE",
							state: "SAID",
							receipt: "00000000-0000-4000-8000-0000000097f3",
						},
						{ problem: "b7", ...entry, place: "WORK", state: "PLANNED" },
						{ problem: "b7", ...entry, place: "PRIVATE", state: "PLANNED" },
						{ problem: "b8", ...entry, place: "WORK", state: "SAYING", held: send, unsure: true },
						{ problem: "b8", ...there },
						{
							problem: "b9",
							...entry,
							place: "WORK",
							state: "SAID",
							receipt: "native-f7",
							owes: true,
						},
						{ problem: "b9", ...there },
					],
				);
				assert.deepEqual(
					await run.query(`SELECT right(problem_id::text, 2) AS problem, state, revision, serious, personal, places
						FROM feedback_plan_problem WHERE item_id IN (9871, 9872) ORDER BY problem_id`),
					[
						{
							problem: "b1",
							state: "REPAIRED",
							revision: "r3",
							serious: true,
							personal: false,
							places: [],
						},
						{
							problem: "b2",
							state: "REPAIRED",
							revision: "r3",
							serious: false,
							personal: false,
							places: [],
						},
						{
							problem: "b7",
							state: "OPEN",
							revision: "r1",
							serious: true,
							personal: false,
							places: ["4::src/a.ts"],
						},
						{
							problem: "b8",
							state: "OPEN",
							revision: "r1",
							serious: false,
							personal: false,
							places: ["8:9:src/a.ts"],
						},
						{
							problem: "b9",
							state: "WITHDRAWN",
							revision: "r2",
							serious: false,
							personal: false,
							places: ["9::src/a.ts"],
						},
					],
				);
				// Only an active account has a Mentor, a deleted one is told nothing, and only the author is told on the work.
				assert.deepEqual(
					await run.query(
						"SELECT person, account_id::text AS account, place, state, receipt, reason FROM feedback_plan WHERE item_id = 9873 ORDER BY problem_id",
					),
					[
						{
							person: "tool:9815",
							account: null,
							place: "WORK",
							state: "SAID",
							receipt: "native-fa",
							reason: null,
						},
						{
							person: "tool:9816",
							account: null,
							place: "WORK",
							state: "CLOSED",
							receipt: null,
							reason: "told in private",
						},
						{
							person: "9812",
							account: "9812",
							place: "PRIVATE",
							state: "CLOSED",
							receipt: null,
							reason: "told on the work",
						},
					],
				);
				assert.deepEqual(
					await run.query(
						"SELECT records::int AS n FROM conversion_receipt WHERE kind = 'plan:comment-about-another-role'",
					),
					[{ n: 1 }],
				);
				// A person who looks at the work can settle the send that nobody could prove.
				assert.deepEqual(
					await run.query("SELECT intent_key, by_session, state, covers FROM send_intent"),
					[
						{
							intent_key: send,
							by_session: "work:9872",
							state: "UNCERTAIN",
							covers: ["00000000-0000-4000-8000-0000000097b8|9812|work"],
						},
					],
				);
				assert.deepEqual(
					await run.query(
						"SELECT item_id::text AS item, n::text, revision FROM item_news_head ORDER BY item_id",
					),
					[
						{ item: "9871", n: "0", revision: "" },
						{ item: "9872", n: "0", revision: "r2" },
						{ item: "9873", n: "0", revision: "r1" },
					],
				);
				const plan = "SELECT * FROM feedback_plan ORDER BY item_id, problem_id, person, place";
				const first = await run.query(plan);
				await run.migrate();
				assert.deepEqual(await run.query(plan), first);
			} finally {
				await run.close();
			}
		}),
		t.test("every stored result, problem and quote is there after the conversion", async () => {
			const run = await scenario("results");
			const converted = async () => ({
				// b4 was b2 in other words, so the two are one problem under the later identity.
				problems: await run.query(
					"SELECT right(id::text, 2) AS id, key, about_account_id AS about FROM problem ORDER BY id",
				),
				sightings:
					await run.query(`SELECT right(result_id::text, 2) AS result, right(problem_id::text, 2) AS problem,
					severity, statement, explanation FROM sighting ORDER BY result_id, problem_id`),
				quotes:
					await run.query(`SELECT right(result_id::text, 2) AS result, use, right(problem_id::text, 2) AS problem, quote
					FROM evidence WHERE digest = encode(sha256(convert_to(quote, 'UTF8')), 'hex') ORDER BY result_id, ordinal`),
				trials: await run.query("SELECT report FROM review WHERE kind = 'TRIAL'"),
				roles: await run.query(
					"SELECT right(id::text, 2) AS result, about_role AS role FROM result WHERE about_account_id IS NOT NULL ORDER BY id",
				),
				sources: await run.query(
					"SELECT right(problem_id::text, 2) AS problem FROM text_source WHERE feedback_id = '00000000-0000-4000-8000-0000000097d1'",
				),
			});
			const absent = { severity: null, statement: null, explanation: null };
			try {
				await run.query(results);
				await run.migrate();
				const first = await converted();
				assert.deepEqual(first, {
					problems: [
						{ id: "b1", key: "no-test", about: "9812" },
						{ id: "b2", key: "name-is-long", about: "9812" },
						{ id: "b5", key: "row:00000000-0000-4000-8000-0000000097b5", about: null },
						{ id: "b6", key: "row:00000000-0000-4000-8000-0000000097b6", about: null },
					],
					sightings: [
						{
							result: "a1",
							problem: "b1",
							severity: "MAJOR",
							statement: "No test.",
							explanation: "It has none.",
						},
						{
							result: "a1",
							problem: "b2",
							severity: "MINOR",
							statement: "Long name.",
							explanation: "It is long.",
						},
						{
							result: "a2",
							problem: "b1",
							severity: "MAJOR",
							statement: "Still no test.",
							explanation: "None yet.",
						},
						{
							result: "a2",
							problem: "b2",
							severity: "MINOR",
							statement: "The name is long.",
							explanation: "Still long.",
						},
						{ result: "a3", problem: "b1", ...absent },
						{ result: "a3", problem: "b2", ...absent },
						// The placeholder of erased words becomes no words. Old words stay.
						{ result: "a4", problem: "b5", ...absent, severity: "MINOR" },
						{
							result: "a4",
							problem: "b6",
							severity: "MINOR",
							statement: "An old problem.",
							explanation: "Its old words.",
						},
					],
					quotes: [
						{ result: "a1", use: "CLAIM", problem: null, quote: "one" },
						{ result: "a1", use: "QUESTION", problem: null, quote: "two" },
						{ result: "a1", use: "EXAMPLE", problem: null, quote: "three" },
						{ result: "a1", use: "CLAIM", problem: "b1", quote: "four" },
						{ result: "a1", use: "CLAIM", problem: "b2", quote: "five" },
						{ result: "a2", use: "CLAIM", problem: "b1", quote: "six" },
						{ result: "a2", use: "CLAIM", problem: "b2", quote: "seven" },
					],
					trials: [
						{
							report: {
								note: "Beside.",
								candidates: [
									{
										practiceId: 9851,
										revision: "r1",
										about: { accountId: 9812, role: "AUTHOR" },
										outcome: "MET",
									},
									{
										practiceId: 9851,
										revision: "r2",
										about: { accountId: null, role: null },
										outcome: "NOT_MET",
									},
									{
										practiceId: 9852,
										practiceVersionId: 9861,
										revision: "r3",
										about: { accountId: 9812, role: "AUTHOR" },
										outcome: "MET",
									},
									{
										practiceId: 9852,
										practiceVersionId: 9862,
										revision: "r4",
										about: { accountId: 9812, role: "UNKNOWN" },
										outcome: "MET",
									},
								],
							},
						},
					],
					// No version and no review recorded the role of a5, so it joins no history of an author.
					roles: [
						{ result: "a1", role: "AUTHOR" },
						{ result: "a2", role: "AUTHOR" },
						{ result: "a3", role: "AUTHOR" },
						{ result: "a5", role: "UNKNOWN" },
					],
					sources: [{ problem: "b1" }],
				});
				await run.migrate();
				assert.deepEqual(await converted(), first);
				// PostgreSQL checks no function body at a migration, so the first new result shows a guard that is out of date.
				await run.query(`SET session_replication_role = replica;
					INSERT INTO review (id, workspace_id, item_id, item_kind, item_version, origin, audience, version_kind, status, ordered_at)
						VALUES ('00000000-0000-4000-8000-0000000097e8', 9801, 9871, 'scm.pull_request', 'r9', 'EVENT', 'OPERATIONAL',
							'ITEM_REVISION', 'RUNNING', now());
					INSERT INTO review_item (workspace_id, review_id, practice_id, item_id, item_version, item_kind)
						VALUES (9801, '00000000-0000-4000-8000-0000000097e8', 9851, 9871, 'r9', 'scm.pull_request');
					INSERT INTO review_practice (review_id, practice_id, workspace_id, status, about, practice_version_id)
						VALUES ('00000000-0000-4000-8000-0000000097e8', 9851, 9801, 'DONE', 'AUTHOR', 9861);
					RESET session_replication_role`);
				await run.query(`INSERT INTO result (id, workspace_id, review_id, practice_id, practice_version_id, item_id, revision,
					about_account_id, about_role, outcome, evidence_version, recorded_at, source_kinds, item_kind)
					VALUES (gen_random_uuid(), 9801, '00000000-0000-4000-8000-0000000097e8', 9851, 9861, 9871, 'r9', 9812, 'AUTHOR',
						'MET', 1, now(), '{scm.pull-request.core}', 'scm.pull_request')`);
				await run.query("DELETE FROM result WHERE revision = 'r9'");
				// The rows of the results that keep their columns still have the checksum of the first step.
				assert.deepEqual(await run.problems(), ["NOT_MOVED:conversations"]);
			} finally {
				await run.close();
			}
		}),
		t.test("the converter's role adds its receipts and changes no count", async () => {
			const run = await scenario("role");
			try {
				await run.migrate();
				// database-roles.sql grants every table again before each migration.
				await run.query(
					"GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO hephaestus_app",
				);
				const before = await run.query(receipts);
				await run.app("UPDATE conversion_receipt SET records = 0");
				await run.app("DELETE FROM conversion_receipt");
				assert.deepEqual(await run.query(receipts), before);
				await assert.rejects(
					run.app(
						"INSERT INTO conversion_receipt (kind, records, digest, source_columns) VALUES ('before:account', 0, repeat('0', 64), '{id}')",
					),
					/row-level security/u,
				);
				// The word alone drops nothing when a counted row changed.
				await run.app(
					"INSERT INTO conversion_receipt (kind, records, digest) VALUES ('verified', 0, repeat('0', 64))",
				);
				await run.query("UPDATE mentor_check_in SET revision = revision + 1");
				await run.migrate("stopped");
				assert.deepEqual(await kept(run), { kept: true, applied: 0 });
			} finally {
				await run.close();
			}
		}),
		t.test("a stored review needs the receipt that its own transfer writes", async () => {
			const run = await scenario("review");
			// The statement of StoppedReviewTransfer, read from its source. The transfer itself needs an object store.
			const { statement } =
				/RECEIPT = """(?<statement>.*?)"""/su.exec(
					readFileSync(
						path.join(
							import.meta.dirname,
							"../../../../server/application/src/migrations/java/de/tum/cit/aet/hephaestus/StoppedReviewTransfer.java",
						),
						"utf8",
					),
				)?.groups ?? {};
			assert.ok(statement !== undefined);
			const moved =
				"SELECT kind, records, digest FROM conversion_receipt WHERE kind LIKE 'moved:%'";
			try {
				await run.query(`SET session_replication_role = replica;
					INSERT INTO review_job (id, review_id, workspace_id, submitted_at, completed_at, status, trace_id, input, config_snapshot, run_id)
					VALUES ('00000000-0000-4000-8000-0000000098a9', '00000000-0000-4000-8000-0000000098e1', 9801, now(), now(), 'COMPLETED',
						repeat('0', 32), '{}', '{}', '00000000-0000-4000-8000-0000000098b9')`);
				await run.query("TRUNCATE conversation CASCADE");
				await run.migrate();
				assert.deepEqual(await run.problems(), ["NOT_MOVED:review-history"]);
				await run.query(statement);
				const first = await run.query(moved);
				assert.equal(first.length, 1);
				await run.query(statement);
				assert.deepEqual(await run.query(moved), first);
				assert.deepEqual(await run.problems(), []);
			} finally {
				await run.close();
			}
		}),
		t.test("an installation without old rows needs no receipt and repeats every step", async () => {
			const run = await scenario("empty");
			try {
				await run.query(
					"TRUNCATE conversation, personal_goal, mentor_check_in, agent_run, review_job CASCADE",
				);
				await run.query(workflows());
				await run.migrate();
				assert.deepEqual(await kept(run), { kept: false, applied: 1 });
				// Its workflows still wait for the converter, and no role starts before the practices moved.
				assert.equal(await applied(run), 0);
				assert.deepEqual(await run.problems(), ["PENDING:workflows"]);
				await convertWorkflows(run);
				await run.migrate();
				assert.equal(await applied(run), 1);
				assert.deepEqual(await run.convert("--transfer-conversations"), {
					code: 0,
					report: { owners: 0, records: 0, slackQuestionsWithoutPlace: 0 },
				});
				assert.deepEqual(await run.convert("--verify"), {
					code: 0,
					report: { problems: [], compared: 0, conversations: "0", verified: true },
				});
				await run.migrate();
			} finally {
				await run.close();
			}
		}),
	];
	await Promise.all(steps);
});
