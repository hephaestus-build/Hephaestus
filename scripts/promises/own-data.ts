/** What the server holds about a person: the two ways in which they get it, and the end of it. */
import { strict as assert } from "node:assert";

import { asArray, asRecord } from "../lib/json.ts";
import { eventually, type Person } from "./server.ts";
import { accountOf, stored } from "./state.ts";

/** The text of the export that the person makes. */
export async function exportOf(person: Person): Promise<string> {
	const { id } = asRecord(await person.json("POST", "/user/exports"), "export");
	await eventually("the export", async () => {
		const now = asRecord(await person.json("GET", `/user/exports/${String(id)}`), "export");
		return now.status === "READY" ? true : undefined;
	});
	const { status, text } = await person.request("GET", `/user/exports/${String(id)}/download`);
	assert.equal(status, 200);
	return text;
}

/** The records that `admin` sends to the person, and what `admin` saw of them. */
export async function recordsOf(
	person: Person,
	admin: Person,
): Promise<{ text: string; seen: string }> {
	const preview = await admin.json("POST", "/admin/person-data/preview", {
		accountId: Number(await accountOf(person)),
		identities: [],
	});
	const { id } = asRecord(preview, "preview");
	const sent = await admin.json("POST", `/admin/person-data/${String(id)}/delivery`);
	const [delivery] = asArray(
		await person.json("GET", "/user/person-data-deliveries"),
		"deliveries",
	);
	const { text } = await person.request(
		"GET",
		`/user/person-data-deliveries/${String(asRecord(delivery, "delivery").id)}/download`,
	);
	return { text, seen: JSON.stringify([preview, sent]) };
}

/** Waits until no table has one of the texts, or fails with the tables that still have one. */
export async function nothingStored(texts: Readonly<Record<string, string>>): Promise<void> {
	try {
		await eventually("the end of the texts", async () => {
			const { length } = await stored(texts);
			return length === 0 ? true : undefined;
		});
	} catch (error) {
		// Only the end of the wait says that a text is left. A search that failed says nothing about the texts.
		if (!(error instanceof assert.AssertionError)) {
			throw error;
		}
		assert.deepEqual(await stored(texts), []);
	}
}

/**
 * The person deletes their account. While the server makes or erases a copy for anybody, it asks them to try again. It
 * lets one person try three times in an hour.
 */
export async function deleteAccount(person: Person): Promise<void> {
	const account = await accountOf(person);
	await eventually(
		`the deletion of ${person.name}`,
		async () => {
			const { status, text } = await person.request("DELETE", "/user", undefined, {
				"x-confirm-delete": account,
			});
			assert.ok(status < 300 || status === 409, `the deletion answered ${status}: ${text}`);
			return status < 300 ? true : undefined;
		},
		{ seconds: 9, pause: 5000 },
	);
}
