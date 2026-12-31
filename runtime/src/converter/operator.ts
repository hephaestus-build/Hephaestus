import { Client } from "pg";
import { transferConversations } from "#src/mentor/convert.ts";
import { apply, inspect, transaction } from "./apply.ts";
import { ready } from "./ready.ts";
import { conversationsMoved, dropped, verified, verify, workflowsConverted } from "./receipts.ts";
import { release } from "./release.ts";

export async function run(args: string[]) {
	const [action, digest] = args;
	if (args.length === 1 && action === "--check-release") {
		return { packages: release.length };
	}
	const conversations = args.length === 1 && action === "--transfer-conversations";
	const beforeStop = args.length === 1 && action === "--ready";
	const check = args.length === 1 && action === "--verify";
	if (
		!conversations &&
		!beforeStop &&
		!check &&
		!(args.length === 1 && action === "--inspect") &&
		!(
			args.length === 2 &&
			action === "--apply" &&
			digest !== undefined &&
			/^[a-f0-9]{64}$/u.test(digest)
		)
	) {
		throw new Error("Invalid arguments.");
	}
	const client = new Client({ connectionTimeoutMillis: 10_000 });
	// pg emits an error outside query promises if the connection ends between statements.
	const { promise: disconnected, reject } = Promise.withResolvers<never>();
	client.on("error", () => reject(new Error("Database connection lost.")));
	try {
		await Promise.race([client.connect(), disconnected]);
		if (beforeStop) {
			return await Promise.race([
				transaction(client, "BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY", async () =>
					ready(client),
				),
				disconnected,
			]);
		}
		if (conversations) {
			const transfer = async () => {
				if (await dropped(client)) {
					return { owners: 0, records: 0, slackQuestionsWithoutPlace: 0 };
				}
				const moved = await transaction(
					client,
					"BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY",
					async () => transferConversations(client),
				);
				await transaction(client, "BEGIN ISOLATION LEVEL REPEATABLE READ", async () =>
					conversationsMoved(client, moved.records),
				);
				return moved;
			};
			return await Promise.race([transfer(), disconnected]);
		}
		if (check) {
			const compare = async () => {
				const converted = await workflowsConverted(client);
				if (await dropped(client)) {
					return {
						problems: converted ? [] : ["PENDING:workflows"],
						compared: 0,
						conversations: "0",
						verified: converted,
					};
				}
				return transaction(client, "BEGIN ISOLATION LEVEL REPEATABLE READ", async () => {
					const report = await verify(client);
					const problems = [...report.problems, ...(converted ? [] : ["PENDING:workflows"])];
					if (problems.length === 0) {
						await verified(client);
					}
					return { ...report, problems, verified: problems.length === 0 };
				});
			};
			return await Promise.race([compare(), disconnected]);
		}
		return await Promise.race([
			digest === undefined ? inspect(client) : apply(client, digest),
			disconnected,
		]);
	} finally {
		await client.end();
	}
}
