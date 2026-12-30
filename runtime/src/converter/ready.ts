import type { Client } from "pg";

// Work that must end before the stop. Each condition names only columns that 1.0.0-rc.31 and the
// current schema both have, because this check runs while the previous release still serves.
const open = {
	turns: ["conversation_turn", "status IN ('QUEUED','RUNNING')"],
	runs: ["agent_run", "state <> 'ENDED'"],
	settlements: [
		"review_job",
		"status NOT IN ('QUEUED','RUNNING') AND processing_status IN ('NONE','PENDING')",
	],
	// rc.31 also has PROPOSED. An action without an end has no receipt.
	actions: ["agent_action", "ended_at IS NULL"],
	boardRequests: ["mentor_request", "state IN ('OPEN','RUNNING')"],
	modelCalls: ["llm_usage_event", "call_state = 'OPEN'"],
	publications: ["event_publication", "completion_date IS NULL"],
} as const;
// An open review with a job also has an open run above. The upgrade ends an open review, and nothing asks for it again:
// the next event of the work or a request does.
const waiting = { reviews: ["review", "status IN ('QUEUED','RUNNING')"] } as const;

async function count(client: Client, [table, condition]: readonly [string, string]) {
	const exists = await client.query<{ exists: boolean }>(
		"SELECT to_regclass($1) IS NOT NULL AS exists",
		[`public.${table}`],
	);
	if (exists.rows[0]?.exists !== true) {
		return 0;
	}
	const result = await client.query<{ count: string }>(
		`SELECT count(*)::text AS count FROM public.${table} WHERE ${condition}`,
	);
	const value = Number(result.rows[0]?.count);
	if (!Number.isSafeInteger(value)) {
		throw new Error("Cannot count open work.");
	}
	return value;
}

export async function ready(client: Client) {
	const seen = await client.query<{ all: boolean }>(`
		SELECT NOT row_security_active('public.conversation_turn')
			AND NOT row_security_active('public.agent_action')
			AND NOT row_security_active('public.llm_usage_event') AS "all"`);
	if (seen.rows[0]?.all !== true) {
		throw new Error("Cannot inspect all workspaces.");
	}
	const counted = async (checks: Record<string, readonly [string, string]>) => {
		const result: Record<string, number> = {};
		for (const [name, check] of Object.entries(checks)) {
			result[name] = await count(client, check);
		}
		return result;
	};
	const mustEnd = await counted(open);
	return {
		ready: Object.values(mustEnd).every((value) => value === 0),
		open: mustEnd,
		waiting: await counted(waiting),
	};
}
