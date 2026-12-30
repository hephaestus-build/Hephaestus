import { readFileSync } from "node:fs";
import { URL } from "node:url";
import { Client } from "pg";

import { catalog } from "./conversion.ts";
import { migrate } from "./migrate.ts";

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
	function append(key: string, workflow: string, original: string | null) {
		const pkg = report.packages.find((candidate) => candidate.workflow === workflow);
		if (!pkg) {
			throw new Error("Missing replacement for a converted workflow.");
		}
		const version = (latest.get(key) ?? 0) + 1;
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

async function insert(client: Client, report: Report) {
	const { workspace } = report;
	const saved = new Map<string, Saved>();
	for (const { key, version, original, standard, pkg } of successors(report)) {
		const published = { ...pkg.runtimePackage, convertedFrom: original };
		const result = await client.query<{ id: string }>(
			`
            INSERT INTO public.workflow_version
                (workspace_id,workflow_key,version,digest,files,runtime_package,created_at)
            VALUES ($1,$2,$3,$4,$5,$6,current_timestamp)
            RETURNING id::text`,
			[workspace, key, version, pkg.digest, pkg.files, published],
		);
		const id = result.rows[0]?.id;
		if (id === undefined) {
			throw new Error("The new version was not saved.");
		}
		if (original !== null) {
			saved.set(original, { id, key });
		}
		if (standard) {
			saved.set("DEFAULT", { id, key });
		}
	}
	for (const head of heads(report)) {
		const active = selection(head.key, head.active, saved);
		const draft = selection(head.key, head.draft, saved);
		const result = await client.query(
			`
            INSERT INTO public.workflow_head
                (workspace_id,workflow_key,setting_revision,active_version_id,draft_version_id,
                active_blocked_reason,draft_blocked_reason,conversion_refusals)
            VALUES ($1,$2,0,$3,$4,$5,$6,$7)`,
			[workspace, head.key, active.id, draft.id, active.reason, draft.reason, head.refusals],
		);
		if (result.rowCount !== 1) {
			throw new Error("The selected workflow was not saved.");
		}
	}
	return report.versions.map((row) => ({ ...row, successor: saved.get(row.id)?.id }));
}

// Hold the same locks in the same order as WorkflowVersionService. Never accept executable
// bytes from an exported report. Read the inventory and publish the reviewed files here.
async function readLocked(client: Client, workspace: string) {
	await client.query("SET LOCAL lock_timeout = '5s'");
	// MaintenanceBarrier uses the shared side of this lock for a start.
	const barrier = await client.query<{ locked: boolean }>(
		"SELECT pg_try_advisory_xact_lock(hashtext('hephaestus'), hashtext('database-migration')) AS locked",
	);
	if (barrier.rows[0]?.locked !== true) {
		throw new Error("Could not acquire the database migration lock.");
	}
	await client.query(
		"SELECT pg_advisory_xact_lock(hashtext('hephaestus'), hashtext('practice-catalog'))",
	);
	const lock = await client.query(
		`
        SELECT id FROM public.workspace WHERE id=$1 FOR UPDATE`,
		[workspace],
	);
	if (lock.rowCount !== 1) {
		throw new Error("Workspace not found.");
	}
	await client.query("SELECT set_config('hephaestus.owner_workspace',$1,true)", [workspace]);
	const prior = await client.query(
		`
        SELECT 1 FROM public.workflow_head WHERE workspace_id=$1
        UNION ALL SELECT 1 FROM public.workflow_version WHERE workspace_id=$1 AND runtime_package IS NOT NULL
        LIMIT 1`,
		[workspace],
	);
	if (prior.rows.length > 0) {
		throw new Error("The workspace already uses the new runtime.");
	}
	const sql = readFileSync(new URL("inventory.sql", import.meta.url), "utf8").replaceAll(
		":'workspace'",
		"$1",
	);
	const inventory = await client.query<{ jsonb_build_object: unknown }>(sql, [workspace]);
	const report = migrate(inventory.rows[0]?.jsonb_build_object);
	if (report.workspace !== workspace || report.packages.length !== catalog.size) {
		throw new Error("Incomplete workflow inventory or release.");
	}
	return report;
}

export async function apply(client: Client, workspace: string) {
	await client.query("BEGIN");
	try {
		const report = await readLocked(client, workspace);
		const versions = await insert(client, report);
		await client.query("COMMIT");
		return { workspace, versions, heads: report.heads, pins: report.pins };
	} catch (error) {
		await client.query("ROLLBACK");
		throw error;
	}
}

if (import.meta.main) {
	const client = new Client();
	try {
		const [action, workspace] = process.argv.slice(2);
		if (
			action !== "--apply" ||
			workspace === undefined ||
			!/^[1-9][0-9]{0,18}$/u.test(workspace) ||
			process.argv.length !== 4
		) {
			throw new Error("Invalid arguments.");
		}
		await client.connect();
		const result = await apply(client, workspace);
		process.stdout.write(`${JSON.stringify(result)}\n`);
	} catch {
		// Driver diagnostics may include source text.
		console.error(
			"Could not confirm conversion. Check the workspace, schema and release before retrying.",
		);
		process.exitCode = 1;
	} finally {
		await client.end();
	}
}
