import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { URL } from "node:url";
import { isDeepStrictEqual } from "node:util";
import type { Client } from "pg";

import { catalog } from "./conversion.ts";
import { migrate } from "./migrate.ts";
import { release } from "./release.ts";

type Report = ReturnType<typeof migrate>;
interface Saved {
	key: string;
	id: string;
}
interface Replacement {
	key: string;
	version: number;
	original: string | null;
	standard: boolean;
	pkg: Report["packages"][number];
}

// Versions are immutable. Keep the reason for an old version with its workflow,
// including when no active practice or proposal currently selects that version.
export function heads(report: Report) {
	type Head = Report["heads"][number] & { refusals: Record<string, string> };
	const byKey = new Map<string, Head>();
	for (const head of report.heads) {
		byKey.set(head.key, { ...head, refusals: {} });
	}
	for (const version of report.versions) {
		if (version.state === "readOnly") {
			const head: Head = byKey.get(version.key) ?? { key: version.key, refusals: {} };
			head.refusals[version.id] = version.reason;
			byKey.set(version.key, head);
		}
	}
	return [...byKey.values()];
}

export function successors(report: Report) {
	const latest = new Map<string, number>();
	for (const { key, version } of report.versions) {
		latest.set(key, Math.max(latest.get(key) ?? 0, version));
	}
	const records: Replacement[] = [];
	const digests = new Set(report.versions.map((row) => `${row.key}:${row.digest}`));
	function append(key: string, workflow: string, original: string | null) {
		const pkg = report.packages.find((candidate) => candidate.workflow === workflow);
		if (!pkg) {
			throw new Error("Missing replacement for a converted workflow.");
		}
		const version = (latest.get(key) ?? 0) + 1;
		if (version > 2_147_483_647 || digests.has(`${key}:${pkg.digest}`)) {
			throw new Error("Cannot allocate the successor version.");
		}
		digests.add(`${key}:${pkg.digest}`);
		latest.set(key, version);
		records.push({
			key,
			version,
			original,
			standard: key === "default" && workflow === "default",
			pkg,
		});
	}
	for (const version of report.versions) {
		if (version.state === "converted") {
			append(version.key, version.workflow, version.id);
		}
	}
	if (
		report.heads.some((head) => head.active === "DEFAULT" || head.draft === "DEFAULT") &&
		!records.some((row) => row.standard)
	) {
		append("default", "default", null);
	}
	return records;
}

export function selection(
	key: string,
	original: string | undefined,
	saved: ReadonlyMap<string, Saved>,
) {
	if (original === undefined) {
		return { id: null, reason: null };
	}
	if (original === "CONFLICT" || original === "READ_ONLY") {
		return { id: null, reason: original };
	}
	const row = saved.get(original);
	if (row?.key !== key) {
		throw new Error("Missing successor for the selected workflow.");
	}
	return { id: row.id, reason: null };
}

function remember(saved: Map<string, Saved>, item: Replacement, id: string) {
	const { key, original, standard } = item;
	if (original !== null) {
		saved.set(original, { id, key });
	}
	if (standard) {
		saved.set("DEFAULT", { id, key });
	}
}

function resolved(report: Report, saved: ReadonlyMap<string, Saved>) {
	return heads(report).map((head) => {
		const active = selection(head.key, head.active, saved);
		const draft = selection(head.key, head.draft, saved);
		return {
			workspace: report.workspace,
			key: head.key,
			active: active.id,
			draft: draft.id,
			activeReason: active.reason,
			draftReason: draft.reason,
			refusals: head.refusals,
			revision: "0",
		};
	});
}

function expectedVersion(workspace: string, item: Replacement) {
	const { key, version: number, original, pkg } = item;
	return {
		workspace,
		key,
		version: number,
		digest: pkg.digest,
		files: pkg.files,
		published: { ...pkg.runtimePackage, convertedFrom: original },
		commit: null,
	};
}

async function insert(client: Client, report: Report) {
	const { workspace } = report;
	const saved = new Map<string, Saved>();
	for (const item of successors(report)) {
		const row = expectedVersion(workspace, item);
		const result = await client.query<{ id: string }>(
			`
            INSERT INTO public.workflow_version
            (workspace_id,workflow_key,version,digest,files,runtime_package,created_at)
            VALUES ($1,$2,$3,$4,$5,$6,current_timestamp)
            RETURNING id::text`,
			[workspace, row.key, row.version, row.digest, row.files, row.published],
		);
		const id = result.rows[0]?.id;
		if (id === undefined) {
			throw new Error("The new version was not saved.");
		}
		remember(saved, item, id);
	}
	for (const head of resolved(report, saved)) {
		const result = await client.query(
			`
            INSERT INTO public.workflow_head
            (workspace_id,workflow_key,setting_revision,active_version_id,draft_version_id,
            active_blocked_reason,draft_blocked_reason,conversion_refusals)
            VALUES ($1,$2,0,$3,$4,$5,$6,$7)`,
			[
				workspace,
				head.key,
				head.active,
				head.draft,
				head.activeReason,
				head.draftReason,
				head.refusals,
			],
		);
		if (result.rowCount !== 1) {
			throw new Error("The selected workflow was not saved.");
		}
	}
}

// A workspace transaction leaves either no output or every expected row. Compare the
// complete packages and resolved IDs, including orphan refusals, before skipping a retry.
async function complete(client: Client, report: Report) {
	const { workspace } = report;
	const expected = successors(report);
	const versions = await client.query<{ id: string; key: string; version: number }>(
		`
            SELECT workspace_id::text AS workspace,id::text,workflow_key AS key,version,digest,files,
            runtime_package AS published,source_commit AS "commit"
            FROM public.workflow_version WHERE workspace_id=$1 AND runtime_package IS NOT NULL`,
		[workspace],
	);
	const selections = await client.query<{ key: string }>(
		`
            SELECT workspace_id::text AS workspace,workflow_key AS key,active_version_id::text AS active,
            draft_version_id::text AS draft,active_blocked_reason AS "activeReason",
            draft_blocked_reason AS "draftReason",conversion_refusals AS refusals,setting_revision::text AS revision
            FROM public.workflow_head WHERE workspace_id=$1`,
		[workspace],
	);
	if (versions.rows.length === 0 && selections.rows.length === 0) {
		return expected.length === 0 && heads(report).length === 0;
	}
	const saved = new Map<string, Saved>();
	const actual = new Map(versions.rows.map((row) => [`${row.key}:${row.version}`, row]));
	if (versions.rows.length !== expected.length) {
		throw new Error("Incomplete workflow conversion.");
	}
	for (const item of expected) {
		const stored = actual.get(`${item.key}:${item.version}`);
		if (
			!stored ||
			!isDeepStrictEqual(stored, { id: stored.id, ...expectedVersion(workspace, item) })
		) {
			throw new Error("The converted version changed.");
		}
		remember(saved, item, stored.id);
	}
	const byKey = new Map(selections.rows.map((row) => [row.key, row]));
	const planned = resolved(report, saved);
	if (
		selections.rows.length !== planned.length ||
		planned.some((row) => !isDeepStrictEqual(byKey.get(row.key), row))
	) {
		throw new Error("The converted selections changed.");
	}
	return true;
}

const inventory = readFileSync(new URL("inventory.sql", import.meta.url), "utf8");
async function snapshot(client: Client, workspace: string) {
	await client.query("SELECT set_config('hephaestus.owner_workspace',$1,true)", [workspace]);
	const result = await client.query<{ inventory: unknown }>(inventory, [workspace]);
	const input = result.rows[0]?.inventory;
	const report = migrate(input);
	if (report.workspace !== workspace || report.packages.length !== catalog.size) {
		throw new Error("Incomplete workflow inventory or release.");
	}
	const fingerprint = createHash("sha256")
		.update(JSON.stringify([input, report.versions, heads(report)]))
		.digest("hex");
	return { report, fingerprint, done: await complete(client, report) };
}

export async function transaction<T>(client: Client, begin: string, body: () => Promise<T>) {
	await client.query(begin);
	try {
		const result = await body();
		await client.query("COMMIT");
		return result;
	} catch (error) {
		await client.query("ROLLBACK");
		throw error;
	}
}

async function plan(client: Client) {
	return transaction(client, "BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY", async () => {
		const list = await client.query<{ workspaces: string[] }>(`
            SELECT ARRAY(SELECT w.id::text FROM public.workspace w ORDER BY w.id) AS workspaces
            WHERE NOT row_security_active('public.workspace')
            AND pg_has_role(current_user,'hephaestus_app','USAGE')`);
		const ids = list.rows[0]?.workspaces;
		if (!ids) {
			throw new Error("Cannot inspect all workspaces.");
		}
		const hash = createHash("sha256").update(JSON.stringify(release));
		const pending = new Map<string, string>();
		const refusals: Record<string, number> = {};
		function refuse(reason: string) {
			refusals[reason] = (refusals[reason] ?? 0) + 1;
		}
		let originals = 0;
		let replacements = 0;
		let pins = 0;
		let drafts = 0;
		for (const id of ids) {
			const { report, fingerprint, done } = await snapshot(client, id);
			hash.update(fingerprint);
			if (!done) {
				pending.set(id, fingerprint);
			}
			originals += report.versions.length;
			replacements += successors(report).length;
			pins += report.pins.length;
			drafts += report.pins.filter((pin) => pin.state === "DRAFT").length;
			for (const row of report.versions) {
				if (row.state === "readOnly") {
					refuse(row.reason);
				}
			}
			for (const pin of report.pins) {
				if (pin.reason !== undefined) {
					refuse(pin.reason);
				}
			}
			for (const head of report.heads) {
				if (head.active === "CONFLICT") {
					refuse("ACTIVE_CONFLICT");
				}
				if (head.draft === "CONFLICT") {
					refuse("DRAFT_CONFLICT");
				}
			}
		}
		const summary = {
			digest: hash.digest("hex"),
			workspaces: ids.length,
			pending: pending.size,
			originals,
			successors: replacements,
			pins,
			drafts,
			refusals,
		};
		return { summary, pending };
	});
}

export async function inspect(client: Client) {
	const { summary } = await plan(client);
	return summary;
}

async function write(client: Client, workspace: string, expected: string) {
	await transaction(client, "BEGIN", async () => {
		await client.query("SET LOCAL lock_timeout = '5s'");
		// A transaction pool can give us a different backend after preflight. It cannot
		// acquire the exclusive lock while the inspection session holds the barrier.
		const lock = await client.query(
			`
            SELECT id FROM public.workspace
            WHERE id=$1 AND pg_try_advisory_xact_lock(hashtext('hephaestus'), hashtext('database-migration'))
            FOR UPDATE`,
			[workspace],
		);
		if (lock.rowCount !== 1) {
			throw new Error("Missing workspace or migration lock.");
		}
		const { report, fingerprint, done } = await snapshot(client, workspace);
		if (fingerprint !== expected) {
			throw new Error("The inspection is stale.");
		}
		if (!done) {
			await insert(client, report);
			if (!(await complete(client, report))) {
				throw new Error("Incomplete workflow conversion.");
			}
		}
	});
}

// Session locks cover the read-only preflight and the boundaries between workspace commits.
async function exclusive<T>(
	client: Client,
	key: "database-migration" | "practice-catalog",
	body: () => Promise<T>,
) {
	const lock = await client.query<{ locked: boolean }>(
		`SELECT pg_try_advisory_lock(hashtext('hephaestus'), hashtext('${key}')) AS locked`,
	);
	if (lock.rows[0]?.locked !== true) {
		throw new Error("Could not acquire the database migration lock or catalog lock.");
	}
	try {
		return await body();
	} finally {
		await client.query(`SELECT pg_advisory_unlock(hashtext('hephaestus'), hashtext('${key}'))`);
	}
}

export async function apply(client: Client, digest: string) {
	return exclusive(client, "database-migration", async () =>
		exclusive(client, "practice-catalog", async () => {
			const { summary, pending } = await plan(client);
			if (summary.digest !== digest) {
				throw new Error("The inspection is stale.");
			}
			for (const [workspace, expected] of pending) {
				await write(client, workspace, expected);
			}
			const verified = await inspect(client);
			if (verified.digest !== digest || verified.pending !== 0) {
				throw new Error("Incomplete workflow conversion.");
			}
			return verified;
		}),
	);
}
