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

interface Row {
	table: string;
	text: string;
}

/** The rows of a session, or none if an erasure removes its file before or while it is read. */
function rowsOf(file: string): Row[] {
	try {
		return read(file);
	} catch (error) {
		if (existsSync(file)) {
			throw error;
		}
		return [];
	}
}

function read(file: string): Row[] {
	const store = new DatabaseSync(file, { readOnly: true, readBigInts: true });
	try {
		return store
			.prepare("SELECT name FROM sqlite_master WHERE type = 'table'")
			.all()
			.flatMap(({ name }) => {
				const table = String(name);
				return store
					.prepare(`SELECT * FROM "${table}"`)
					.all()
					.map((row) => ({ table, text: Object.values(row).map(textOf).join("\n") }));
			});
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
