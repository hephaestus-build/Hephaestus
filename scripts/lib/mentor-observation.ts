import { asArray, asRecord, asString, parseJson } from "./json.ts";

/** Read only the signed-in member's public conversation. */
export async function ownerPage(url: string, token: string, signal?: AbortSignal) {
	const rows: Record<string, unknown>[] = [];
	const page = new URL(url);
	const cursors = new Set<string>();
	for (;;) {
		const response = await fetch(page, {
			headers: { authorization: `Bearer ${token}` },
			redirect: "error",
			signal: signal ?? AbortSignal.timeout(15_000),
		});
		if (!response.ok) {
			throw new Error(`Owner API returned HTTP ${response.status}`);
		}
		const body = asRecord(parseJson(await response.text()), "page");
		rows.push(...asArray(body.content, "content").map((row) => asRecord(row, "entry")));
		if (body.nextCursor == null) {
			return rows;
		}
		const cursor = asString(body.nextCursor, "cursor");
		if (!cursor || cursors.has(cursor) || cursors.size >= 100) {
			throw new Error("Invalid or excessive owner API pagination");
		}
		cursors.add(cursor);
		page.searchParams.set("cursor", cursor);
	}
}
/** The turn of a removed question goes with it, so the page shows the question without a status. */
function statusOf(question: Record<string, unknown> | undefined): string {
	if (question === undefined) {
		return "MISSING";
	}
	return question.deleted === true && question.turnStatus == null
		? "REMOVED"
		: asString(question.turnStatus, "turn status");
}
export function history(rows: readonly Record<string, unknown>[], id: string) {
	const entries = rows.filter((row) => row.turnId === id);
	const question = entries.find((row) => row.kind === "USER");
	const answers = entries.filter((row) => row.kind === "ANSWER" && row.deleted !== true);
	return {
		question,
		status: statusOf(question),
		entries: entries.length,
		answers: answers.length,
		answer: answers[0],
	};
}
