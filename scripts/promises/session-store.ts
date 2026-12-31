/**
 * THE PART THAT A CHANGE OF THE RUNTIME REPLACES, like `state.ts` for the server. A durable session keeps what a person
 * and Hephaestus said in a SQLite file of its own, and no table of PostgreSQL has a copy.
 */
import { existsSync, readdirSync } from "node:fs";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";

/** Where `scripts/e2e-runtime.ts` keeps the files. A suite without a runtime sets none. */
const STATE = process.env.HEPHAESTUS_E2E_RUNTIME_STATE;

const textOf = (value: unknown): string =>
	value instanceof Uint8Array ? Buffer.from(value).toString("latin1") : String(value);

function* rowsOf(file: string): Generator<{ table: string; text: string }> {
	let store;
	try {
		store = new DatabaseSync(file, { readOnly: true, readBigInts: true });
	} catch (error) {
		// An erasure removes the file.
		if (existsSync(file)) {
			throw error;
		}
		return;
	}
	try {
		for (const { name } of store
			.prepare("SELECT name FROM sqlite_master WHERE type = 'table'")
			.all()) {
			const table = String(name);
			for (const row of store.prepare(`SELECT * FROM "${table}"`).iterate()) {
				yield { table, text: Object.values(row).map(textOf).join("\n") };
			}
		}
	} finally {
		store.close();
	}
}

/** Where the texts stand in the sessions, as `name: session.table`, each with its number of rows. */
export function placesInSessions(texts: Readonly<Record<string, string>>): Map<string, number> {
	const found = new Map<string, number>();
	const folder = STATE === undefined ? undefined : path.join(STATE, "session");
	const files =
		folder === undefined ? [] : readdirSync(folder).filter((file) => file.endsWith(".sqlite"));
	for (const file of files) {
		for (const { table, text } of rowsOf(path.join(folder ?? "", file))) {
			const row = text.toLowerCase();
			for (const [name, word] of Object.entries(texts)) {
				if (row.includes(word.toLowerCase())) {
					const place = `${name}: session.${table}`;
					found.set(place, (found.get(place) ?? 0) + 1);
				}
			}
		}
	}
	return found;
}
