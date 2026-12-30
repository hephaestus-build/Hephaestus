import { Client } from "pg";
import { transferConversations } from "#src/mentor/convert.ts";
import { apply, inspect, transaction } from "./apply.ts";
import { release } from "./release.ts";

export async function run(args: string[]) {
	const [action, digest] = args;
	if (args.length === 1 && action === "--check-release") {
		return { packages: release.length };
	}
	const conversations = args.length === 1 && action === "--transfer-conversations";
	if (
		!conversations &&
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
		if (conversations) {
			return await Promise.race([
				transaction(client, "BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY", async () =>
					transferConversations(client),
				),
				disconnected,
			]);
		}
		return await Promise.race([
			digest === undefined ? inspect(client) : apply(client, digest),
			disconnected,
		]);
	} finally {
		await client.end();
	}
}
