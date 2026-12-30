import { Client } from "pg";
import { apply, inspect } from "./apply.ts";
import { release } from "./migrate.ts";

export async function run(args: string[]) {
	const [action, digest] = args;
	if (args.length === 1 && action === "--check-release") {
		return { packages: release.length };
	}
	if (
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
		return await Promise.race([
			digest === undefined ? inspect(client) : apply(client, digest),
			disconnected,
		]);
	} finally {
		await client.end();
	}
}
