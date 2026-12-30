import { Client } from "pg";
import { z } from "zod";
import { checksum, record } from "./transfer.ts";

const scope = z.strictObject({
	workspace: z.string().regex(/^[1-9]\d*$/u),
	person: z.string().regex(/^[1-9]\d*$/u),
});
const receipt = z.object({
	ok: z.literal(true),
	value: z.object({ count: z.int(), digest: z.string() }),
});
// Run on a drained database. PostgreSQL renders timestamps so the transfer retains microseconds.
const queries = [
	`SELECT 'room' AS type, id, created_at AS at, parent_conversation_id AS parent, parent_entry_id AS fork,
	scope_epoch::text AS epoch, last_read_at AS read, cleared_through AS cleared, last_activity_at AS active,
	slack_team_id AS team, slack_user_id AS "user", slack_channel_id AS channel FROM conversation`,
	`SELECT 'entry' AS type, id, created_at AS at, conversation_id AS conversation, surface, request_id AS request,
	basis_id AS basis, kind, seq::text, revision::text, edited_at AS edited, redacted_at AS redacted, vote,
	turn_id AS turn, slack_ts AS native, slack_post_channel_id AS channel, slack_post_team_id AS team,
	CASE WHEN redacted_at IS NULL THEN text ELSE '' END AS words,
	CASE WHEN redacted_at IS NULL THEN payload END AS payload FROM conversation_entry`,
	`SELECT 'turn' AS type, id, created_at AS at, conversation_id AS conversation, surface, request_id AS request,
	basis_id AS basis, status, run_id AS run, started_at AS started, finished_at AS finished, error,
 jsonb_build_object('attempt',attempt,'admission',admission,'page',page_context,'failedCall',failed_call,'status',failed_call_status,
 'failure',failure_cause,'queued',queued_at,'loads',tools_loads,'outline',outline_context,'withFile',with_file,'recordedBasis',recorded_basis_id) AS details FROM conversation_turn`,
];
export async function convert(client: Client, url: string, token: string) {
	const { rows } = await client.query(
		"SELECT DISTINCT workspace_id::text AS workspace, account_id::text AS person FROM conversation ORDER BY 1,2",
	);
	let total = 0;
	for (const item of rows) {
		const { workspace, person } = scope.parse(item);
		let count = 0;
		let digest = "";
		const copy = async (input: unknown) => {
			const row = input === null ? null : record.parse(input);
			const body = {
				owner: { kind: "mentor", person },
				generation: 1,
				op: "import",
				ordinal: count,
				previous: digest,
				row,
			};
			const response = await fetch(new URL("/internal/runtime/control", url), {
				method: "POST",
				redirect: "error",
				signal: AbortSignal.timeout(30_000),
				headers: {
					"content-type": "application/json",
					authorization: `Bearer ${token}`,
					"x-runtime-workspace": workspace,
					"x-runtime-principal": "system",
					"x-runtime-owner": `mentor:${person}`,
					"x-runtime-generation": "1",
					"x-runtime-audience": "PERSONAL",
				},
				body: JSON.stringify({ op: "control", workspace, key: String(count), body }),
			});
			if (!response.ok) {
				throw new Error("Transfer unavailable");
			}
			const ack = receipt.parse(await response.json()).value;
			if (row) {
				digest = await checksum(digest, row);
				count += 1;
			}
			if (count !== ack.count || digest !== ack.digest) {
				throw new Error("History checksum mismatch");
			}
		};
		for (const sql of queries) {
			const cursor = await client.query(
				`SELECT row_to_json(s) AS value FROM (${sql} WHERE workspace_id=$1 AND account_id=$2 ORDER BY ${sql.includes("FROM conversation_entry") ? "conversation_id,seq" : "created_at,id"}) s`,
				[workspace, person],
			);
			for (const { value } of cursor.rows) {
				await copy({ ...value, workspace, person });
			}
		}
		await copy(null);
		total += count;
	}
	return { owners: rows.length, records: total };
}

if (import.meta.main) {
	const url = process.env.HEPHAESTUS_RUNTIME_URL;
	const token = process.env.HEPHAESTUS_RUNTIME_TOKEN;
	if (url === undefined || token === undefined || url.length === 0 || token.length === 0) {
		throw new Error("Runtime connection required");
	}
	const client = new Client();
	await client.connect();
	try {
		await client.query("BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY");
		const result = await convert(client, url, token);
		await client.query("COMMIT");
		process.stdout.write(`${JSON.stringify(result)}\n`);
	} catch {
		throw new Error("Conversation transfer failed");
	} finally {
		await client.end();
	}
}
