import { createHash } from "node:crypto";
import type { Client } from "pg";

import { inspect } from "./apply.ts";

// The first change set of the conversion counts each stored kind as `before:<table>`.
// A transfer adds `moved:<what>`, and the check adds `verified`. Only `verified` lets the migration drop a table,
// and the drop counts the rows once more.
interface Receipt {
	kind: string;
	records: string;
	digest: string;
}
// What each transfer copies out. StoppedReviewTransfer writes the receipt of the review history by the same rule.
const sources = {
	"moved:conversations": ["conversation", "conversation_entry", "conversation_turn"],
	"moved:review-history": [
		"person_evidence_copy",
		"review_attempt_input",
		"review_job",
		"review_step",
	],
} as const;

/** An installation without old rows drops the old tables in its first pass, and so has nothing to move or compare. */
export async function dropped(client: Client) {
	const { rows } = await client.query<{ dropped: boolean }>(
		"SELECT COALESCE(to_regclass('public.conversion_receipt'), to_regclass('public.conversation_entry')) IS NULL AS dropped",
	);
	return rows[0]?.dropped === true;
}

async function baseline(client: Client) {
	const { rows } = await client.query<Receipt>(
		"SELECT kind, records::text, digest FROM public.conversion_receipt ORDER BY kind",
	);
	return new Map(rows.map((row) => [row.kind, row]));
}

// Names each source that no longer holds the rows that the migration counted, and each new shape that differs from
// its source. A role that ran meanwhile shows here.
async function differences(client: Client) {
	const { rows } = await client.query<{ name: string }>(
		"SELECT name FROM public.conversion_differences() AS name",
	);
	return rows.map((row) => row.name);
}

async function lock(client: Client) {
	const { rows } = await client.query<{ ready: boolean }>(`
		SELECT pg_try_advisory_xact_lock(hashtext('hephaestus'), hashtext('database-migration'))
			AND NOT row_security_active('public.conversation') AS ready`);
	if (rows[0]?.ready !== true) {
		throw new Error("Migration locked or not all workspaces are visible.");
	}
}

// A repeat gives the same receipt. A different one means that the source or the store changed.
async function record(client: Client, kind: string, records: string, digest: string) {
	await client.query(
		"INSERT INTO public.conversion_receipt (kind, records, digest) VALUES ($1,$2,$3) ON CONFLICT (kind) DO NOTHING",
		[kind, records, digest],
	);
	const { rows } = await client.query<Receipt>(
		"SELECT kind, records::text, digest FROM public.conversion_receipt WHERE kind = $1",
		[kind],
	);
	if (rows[0]?.records !== records || rows[0].digest !== digest) {
		throw new Error(`Another receipt exists for ${kind}.`);
	}
}

const hash = (parts: readonly string[]) =>
	createHash("sha256").update(parts.join(",")).digest("hex");

/** The receipt that a transfer of the counted rows gives. The names of its tables are in alphabetical order. */
function expected(receipts: Map<string, Receipt>, transfer: keyof typeof sources) {
	const rows = sources[transfer].map((table) => receipts.get(`before:${table}`));
	return {
		records: rows.reduce((sum, row) => sum + BigInt(row?.records ?? 0), 0n).toString(),
		digest: hash(rows.map((row) => row?.digest ?? "")),
	};
}

/** Records that the engine acknowledged every conversation record of the unchanged source. */
export async function conversationsMoved(client: Client, records: number) {
	await lock(client);
	const { records: counted, digest } = expected(await baseline(client), "moved:conversations");
	const different = new Set(await differences(client));
	if (
		sources["moved:conversations"].some((table) => different.has(table)) ||
		counted !== String(records)
	) {
		throw new Error("Conversation source changed since the migration.");
	}
	await record(client, "moved:conversations", counted, digest);
}

/** Compares the new shapes with the baseline while the old tables still exist. */
export async function verify(client: Client) {
	await lock(client);
	const receipts = await baseline(client);
	const different = await differences(client);
	const problems = different.map((name) => `DIFFERENT:${name}`);
	const before = [...receipts.values()].filter((row) => row.kind.startsWith("before:"));
	if (before.length === 0) {
		throw new Error("Missing baseline. Run the migration first.");
	}
	for (const transfer of ["moved:conversations", "moved:review-history"] as const) {
		const source = expected(receipts, transfer);
		const moved = receipts.get(transfer);
		if (
			source.records !== "0" &&
			(moved?.records !== source.records || moved.digest !== source.digest)
		) {
			problems.push(`NOT_MOVED:${transfer.slice("moved:".length)}`);
		}
	}
	return {
		problems,
		compared: before.length,
		conversations: expected(receipts, "moved:conversations").records,
	};
}

/** The migration may now drop what it kept. */
export async function verified(client: Client) {
	const receipts = await baseline(client);
	const kept = [...receipts.values()].filter((row) => row.kind !== "verified");
	const digest = hash(kept.map((row) => `${row.kind}:${row.records}:${row.digest}`));
	await record(client, "verified", String(kept.length), digest);
}

export async function workflowsConverted(client: Client) {
	const { pending } = await inspect(client);
	return pending === 0;
}
