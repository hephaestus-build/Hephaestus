// Read only the test worker's closed storage. The test keeps the original files with the summary.
import { globSync, writeFileSync } from "node:fs";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";
import { deserialize } from "node:v8";
import { z } from "zod";

const root = z.string().min(1).parse(process.argv[2]);
const identity = z.object({ workspace: z.string(), address: z.string() });
const turn = z.object({
	id: z.string(),
	requestId: z.string(),
	createdAt: z.string(),
	finishedAt: z.string().optional(),
	status: z.string(),
	attempt: z.number(),
});
const bytes = z.instanceof(Uint8Array);
const sessions: object[] = [];
for (const file of globSync("**/*.sqlite", { cwd: path.join(root, "workerd") })) {
	const db = new DatabaseSync(path.join(root, "workerd", file), { readOnly: true });
	try {
		if (!db.prepare("SELECT 1 FROM sqlite_master WHERE name='_cf_KV'").get()) {
			continue;
		}
		const row = db.prepare("SELECT value FROM _cf_KV WHERE key='identity'").get();
		if (!row) {
			continue;
		}
		const owner = identity.parse(deserialize(bytes.parse(row.value)));
		const turns = db
			.prepare("SELECT value FROM _cf_KV WHERE key GLOB 'status:*'")
			.all()
			.map(({ value }) => turn.parse(deserialize(bytes.parse(value))))
			.toSorted((a, b) => a.createdAt.localeCompare(b.createdAt));
		sessions.push({ ...owner, file, last: turns.at(-1) ?? null });
	} catch (error) {
		sessions.push({ file, error: error instanceof Error ? error.name : "unreadable" });
	} finally {
		db.close();
	}
}
writeFileSync(path.join(root, "last-turns.json"), JSON.stringify(sessions, null, 2));
