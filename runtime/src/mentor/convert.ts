import type { Client } from "pg";
import { z } from "zod";
import { checksum, record, slackPlace, slackQuestion } from "./import.ts";

const scope = z.strictObject({
	workspace: z.string().regex(/^[1-9]\d*$/u),
	person: z.string().regex(/^[1-9]\d*$/u),
	// The person left the workspace. Their history stays readable, and nothing wakes it.
	left: z.boolean(),
});
const accepted = z.object({ ok: z.literal(true), value: z.unknown() });
const receipt = z.object({ count: z.int(), digest: z.string() });
// The direct message of a question from Slack, as team and channel in one text. An early question recorded neither,
// so it takes both from the main conversation, as the migration does for the place of its answer.
const place = (
	entry: string,
) => `(SELECT CASE WHEN ${entry}.slack_post_team_id IS NOT NULL AND ${entry}.slack_post_channel_id IS NOT NULL
	        THEN ${entry}.slack_post_team_id || ':' || ${entry}.slack_post_channel_id
	        ELSE m.slack_team_id || ':' || m.slack_channel_id END
	    FROM public.conversation c
	    JOIN public.conversation m ON m.id = COALESCE(c.parent_conversation_id, c.id) AND m.workspace_id = c.workspace_id
	    WHERE c.id = ${entry}.conversation_id AND c.workspace_id = ${entry}.workspace_id)`;
const question = (entry: string) =>
	`${entry}.kind = 'USER' AND ${entry}.surface = 'SLACK' AND ${entry}.redacted_at IS NULL AND ${entry}.slack_ts IS NOT NULL`;
// Run on a drained database. PostgreSQL renders timestamps so the transfer retains microseconds.
const queries = [
	{
		order: "created_at,id",
		sql: `SELECT 'room' AS type, id, created_at AS at, parent_conversation_id AS parent, parent_entry_id AS fork,
	scope_epoch::text AS epoch, last_read_at AS read, cleared_through AS cleared, last_activity_at AS active,
	slack_team_id AS team, slack_user_id AS "user", slack_channel_id AS channel FROM public.conversation`,
	},
	{
		order: "conversation_id,seq",
		sql: `SELECT 'entry' AS type, id, created_at AS at, conversation_id AS conversation, surface, request_id AS request,
	basis_id AS basis, kind, seq::text, revision::text, edited_at AS edited, redacted_at AS redacted, vote,
	turn_id AS turn, slack_ts AS native,
	CASE WHEN ${question("e")} THEN split_part(asked.place, ':', 2) ELSE slack_post_channel_id END AS channel,
	CASE WHEN ${question("e")} THEN split_part(asked.place, ':', 1) ELSE slack_post_team_id END AS team,
	CASE WHEN redacted_at IS NULL THEN text ELSE '' END AS words,
	CASE WHEN redacted_at IS NULL THEN payload END AS payload,
	-- Compare at PostgreSQL precision. A visible reply still needs its parent.
	redacted_at IS NOT NULL AND redacted_at <= COALESCE((
	    SELECT m.cleared_through FROM public.conversation c
	    JOIN public.conversation m ON m.id = COALESCE(c.parent_conversation_id, c.id) AND m.workspace_id = c.workspace_id
	    WHERE c.id = e.conversation_id AND c.workspace_id = e.workspace_id
	), '-infinity'::timestamptz) AND NOT EXISTS (
	    SELECT 1 FROM public.conversation child JOIN public.conversation_entry reply
	      ON reply.conversation_id = child.id AND reply.workspace_id = child.workspace_id
	    WHERE child.parent_entry_id = e.id AND child.workspace_id = e.workspace_id AND reply.redacted_at IS NULL
	) AS cleared FROM public.conversation_entry e
	-- A place that the question recorded stays. A place taken from the main conversation is a guess: when another
	-- question of the person has the same place and time, nothing says which one Slack means, so the guess gets none.
	LEFT JOIN LATERAL (SELECT p.place FROM (SELECT ${place("e")} AS place) p
	  WHERE (e.slack_post_team_id IS NOT NULL AND e.slack_post_channel_id IS NOT NULL) OR NOT EXISTS (
	    SELECT 1 FROM public.conversation_entry o
	    WHERE o.workspace_id = e.workspace_id AND o.account_id = e.account_id AND o.id <> e.id
	      AND ${question("o")} AND o.slack_ts = e.slack_ts AND ${place("o")} = p.place)) asked ON true`,
	},
	{
		order: "created_at,id",
		sql: `SELECT 'turn' AS type, id, created_at AS at, conversation_id AS conversation, surface, request_id AS request,
	basis_id AS basis, status, run_id AS run, started_at AS started, finished_at AS finished, error,
 jsonb_build_object('attempt',attempt,'admission',admission,'page',page_context,'failedCall',failed_call,'status',failed_call_status,
 'failure',failure_cause,'queued',queued_at,'loads',tools_loads,'outline',outline_context,
 'withFile',to_jsonb(t)->'with_file','recordedBasis',to_jsonb(t)->'recorded_basis_id') AS details FROM public.conversation_turn t`,
	},
];
export async function transferConversations(client: Client) {
	const url = process.env.HEPHAESTUS_RUNTIME_URL;
	const token = process.env.HEPHAESTUS_RUNTIME_TOKEN;
	if (url === undefined || url.length === 0 || token === undefined || token.length < 32) {
		throw new Error("Runtime connection required");
	}
	await client.query("SET LOCAL TIME ZONE 'UTC'");
	const source = await client.query<{ ready: boolean; records: string }>(`
		SELECT pg_try_advisory_xact_lock(hashtext('hephaestus'), hashtext('database-migration'))
			AND pg_has_role(current_user, 'hephaestus_app', 'USAGE')
			AND NOT row_security_active('public.conversation')
			AND NOT row_security_active('public.conversation_entry')
			AND NOT row_security_active('public.conversation_turn')
			AND NOT row_security_active('public.membership')
			AND NOT EXISTS (SELECT 1 FROM public.conversation_turn WHERE status IN ('QUEUED','RUNNING')) AS ready,
			((SELECT count(*) FROM public.conversation) + (SELECT count(*) FROM public.conversation_entry)
				+ (SELECT count(*) FROM public.conversation_turn))::text AS records`);
	if (source.rows[0]?.ready !== true) {
		throw new Error("Conversation source incomplete, active or locked");
	}
	const { rows } = await client.query(`
		SELECT workspace_id::text AS workspace, account_id::text AS person, NOT EXISTS (
			SELECT FROM public.membership m
			WHERE m.workspace_id = c.workspace_id AND m.account_id = c.account_id AND m.left_at IS NULL) AS "left"
		FROM (SELECT DISTINCT workspace_id, account_id FROM public.conversation) c ORDER BY 1,2`);
	let total = 0;
	const unplaced = { questions: 0 };
	for (const item of rows) {
		const { workspace, person, left } = scope.parse(item);
		const address = `mentor:${workspace}/${person}`;
		let count = 0;
		let digest = "";
		const send = async (key: string, operation: Record<string, unknown>) => {
			const body = { owner: { kind: "session", address }, generation: 1, ...operation };
			const response = await fetch(new URL("/internal/runtime/control", url), {
				method: "POST",
				redirect: "error",
				signal: AbortSignal.timeout(30_000),
				headers: {
					"content-type": "application/json",
					authorization: `Bearer ${token}`,
					"x-runtime-workspace": workspace,
					"x-runtime-principal": "system",
					"x-runtime-owner": `session:${address}`,
					"x-runtime-generation": "1",
					"x-runtime-audience": "PERSONAL",
				},
				body: JSON.stringify({ op: "control", workspace, key, body }),
			});
			if (!response.ok) {
				throw new Error("Transfer unavailable");
			}
			return accepted.parse(await response.json()).value;
		};
		const copy = async (input: unknown) => {
			const row = input === null ? null : record.parse(input);
			const ack = receipt.parse(
				await send(String(count), { op: "import", ordinal: count, previous: digest, row }),
			);
			if (row) {
				digest = await checksum(digest, row);
				count += 1;
				if (row.type === "entry" && slackQuestion(row) && slackPlace(row) === null) {
					unplaced.questions += 1;
				}
			}
			if (count !== ack.count || digest !== ack.digest) {
				throw new Error("History checksum mismatch");
			}
		};
		for (const { sql, order } of queries) {
			await client.query(
				`DECLARE history NO SCROLL CURSOR FOR SELECT row_to_json(s) AS value FROM (${sql} WHERE workspace_id=$1 AND account_id=$2 ORDER BY ${order}) s`,
				[workspace, person],
			);
			for (;;) {
				const page = await client.query("FETCH FORWARD 128 FROM history");
				for (const { value } of page.rows) {
					await copy({ ...value, workspace, person });
				}
				if (page.rows.length < 128) {
					break;
				}
			}
			await client.query("CLOSE history");
		}
		await copy(null);
		if (left) {
			await send("close", { op: "close" });
		}
		total += count;
	}
	if (source.rows[0].records !== String(total)) {
		throw new Error("Conversation record count mismatch");
	}
	// A question from Slack without a place can be changed or deleted only in Hephaestus itself, and a disconnect of
	// Slack does not remove it.
	return { owners: rows.length, records: total, slackQuestionsWithoutPlace: unplaced.questions };
}
