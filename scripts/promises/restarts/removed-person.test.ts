/**
 * Who is removed is gone everywhere, and the person next to them keeps all that names them or their account. Two people
 * leave the same traces in one workspace, and one of them deletes their account. The server is killed in the middle of
 * the removal and starts again. Then the database is lost, and a backup from before the removal comes back with the
 * documented recovery:
 * docs/admin/erasure-recovery.mdx.
 *
 * It stops the server, so no other test may run on it.
 */
import { strict as assert } from "node:assert";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { everyRecord } from "../every-record.ts";
import { deleteAccount } from "../own-data.ts";
import { eventually, marker } from "../server.ts";
import {
	accountOf,
	columnsOfBytes,
	databaseTime,
	endReservations,
	holdMemberships,
	journalAfter,
	nextTransaction,
	places,
	pointersTo,
	writtenSince,
} from "../state.ts";
import {
	KEPT,
	personalTables,
	SHORT_LIVED,
	UNREADABLE,
	WITHOUT_A_ROW,
	WRITTEN_LATER,
} from "./personal-tables.ts";
import { backUp, restore, startServer, stopServer } from "./server-process.ts";
import { type Traces, twoPeople } from "./traces.ts";

const listed = (lists: Readonly<Record<string, readonly string[]>>) =>
	Object.values(lists).flat().toSorted();

/** Every personal table has a row of this run, or a reason why it has none, and the search reads what it holds. */
async function everyTableIsLookedAt(start: string, found: Map<string, number>): Promise<void> {
	const written = await writtenSince(start);
	const tables = await personalTables([...written.keys()]);
	const missing = tables.filter((table) => written.get(table) === false);
	const reasons = listed(WITHOUT_A_ROW);
	assert.deepEqual(
		missing.filter((table) => !reasons.includes(table) && !SHORT_LIVED.includes(table)),
		[],
		"make a row of the table, or list the reason why this run has none",
	);
	assert.deepEqual(
		[...reasons, ...SHORT_LIVED].filter((table) => !tables.includes(table)),
		[],
		"the list names a table that the personal data map does not have",
	);
	assert.deepEqual(
		reasons.filter((table) => written.get(table) === true),
		[],
		"the run has a row of the table now, so take it off the list",
	);
	const read = new Set([...found.keys()].map((place) => place.split("public.")[1]));
	const withRows = new Set(tables.filter((table) => !reasons.includes(table)));
	const bytes = await columnsOfBytes();
	assert.deepEqual(
		bytes.filter((column) => withRows.has(column.split(".")[0] ?? "") && !read.has(column)),
		listed(UNREADABLE),
		"put a text of the person into the column, or list the reason why the search cannot find one there",
	);
}

/** What is left of the person, except what `KEPT` lists: the places of their texts, and the columns with their IDs. */
async function left(person: Traces, account: string): Promise<string[]> {
	const kept = new Set(listed(KEPT));
	const found = await places(person);
	const pointers = await pointersTo(account, person.number ?? "");
	return [...found.keys(), ...pointers.keys()].filter((place) => !kept.has(place));
}

/** Waits until nothing of the person is left. */
async function isGone(person: Traces, account: string): Promise<void> {
	await eventually("the end of the removal", async () => {
		const { length } = await left(person, account);
		return length === 0 ? true : undefined;
	}).catch(async (error: unknown) => {
		// Only the end of the wait says that something is left. A search that failed says nothing about it.
		if (!(error instanceof assert.AssertionError)) {
			throw error;
		}
		assert.deepEqual(await left(person, account), []);
	});
}

/** The texts that have a place. */
const names = (found: Map<string, number>) =>
	new Set([...found.keys()].map((place) => place.split(":")[0]));

/** These rows end by themselves: the tokens of a session. */
const TEMPORARY = "account: issued_jwt.account_id";

/** The places that lost something. */
const lost = (before: Map<string, number>, after: Map<string, number>) =>
	[...before]
		.filter(([place, rows]) => (after.get(place) ?? 0) < rows)
		.map(([place]) => place)
		.filter((place) => place !== TEMPORARY);

void test("who is removed is gone, also after a stop and after a restore", async (context) => {
	let server = Number(process.env.E2E_SERVER_PID);
	let running = true;
	const stop = async (signal: "SIGTERM" | "SIGKILL" = "SIGTERM") => {
		await stopServer(server, signal);
		running = false;
	};
	const start = async (changes?: Record<string, string>) => {
		server = await startServer(changes);
		running = true;
	};
	const folder = await mkdtemp(path.join(tmpdir(), "removed-person-"));
	context.after(async () => {
		await rm(folder, { recursive: true });
		if (running) {
			await stop();
		}
	});

	const first = await nextTransaction();
	const base = await everyRecord();
	const { removed, other, sendAgain } = await twoPeople(base);
	const { developer, colleague } = base.people;
	await eventually(`rows in ${WRITTEN_LATER.join(", ")}`, async () => {
		const written = await writtenSince(first);
		return WRITTEN_LATER.every((table) => written.get(table) === true) ? true : undefined;
	});
	const before = await places(removed);
	const others = await places(other);
	const removedAccount = await accountOf(developer);
	const removedPointers = await pointersTo(removedAccount, removed.number ?? "");
	for (const column of [
		"account: identity.account_id",
		"account: membership.account_id",
		"provider_user: gitlab.group_member.user_id",
	]) {
		assert.ok(removedPointers.has(column), `the removed person has no row in ${column}`);
	}
	const account = await accountOf(colleague);
	const pointers = await pointersTo(account, other.number ?? "");
	assert.deepEqual(names(before), new Set(Object.keys(removed)), "a search would not find all");
	assert.ok(pointers.size > 0, "no row points at the account of the other person");
	assert.deepEqual(names(others), new Set(Object.keys(other)), "a search would not find all");
	await everyTableIsLookedAt(first, before);
	const othersKeepAll = async () => {
		assert.deepEqual(
			[
				...lost(others, await places(other)),
				...lost(pointers, await pointersTo(account, other.number ?? "")),
			],
			[],
			"somebody else lost something",
		);
		await colleague.json("GET", base.place);
	};

	const restorePoint = await databaseTime();
	const backup = backUp();

	await context.test("a stop in the middle does not end the removal", async () => {
		const release = await holdMemberships();
		try {
			await deleteAccount(developer);
			await eventually("the first part of the removal", async () => {
				// The answer to the feedback goes before the membership.
				const now = await places({ answer: removed.answer ?? "" });
				return now.size === 0 ? true : undefined;
			});
			await stop("SIGKILL");
			const half = await pointersTo(removedAccount, removed.number ?? "");
			assert.ok(
				half.has("account: membership.account_id"),
				"the removal had ended before the stop",
			);
		} finally {
			await release();
		}
		await endReservations();
		await start();
		await isGone(removed, removedAccount);
		await othersKeepAll();
	});

	await context.test("a restore of an older backup does not bring them back", async () => {
		await stop();
		const facts = await journalAfter(restorePoint);
		restore(backup);
		assert.deepEqual(
			// The backup is one of the database. The erased session does not come back with it.
			lost(before, await places(removed)).filter((place) => !place.includes(": session.")),
			[],
			"the backup does not have the person",
		);

		const manifest = path.join(folder, "manifest.json");
		await writeFile(
			manifest,
			JSON.stringify({ version: 1, restorePoint, noLaterFacts: false, facts }),
			{ mode: 0o600 },
		);
		await start({
			SPRING_PROFILES_ACTIVE: `${process.env.SPRING_PROFILES_ACTIVE ?? ""},erasure-recovery`,
			HEPHAESTUS_PRIVACY_RECOVERY_MANIFEST: manifest,
		});
		await stop();
		// The recovery itself removes the person. A normal server would end a removal that is only recorded.
		assert.deepEqual(await left(removed, removedAccount), [], "the recovery left something");
		await start();
		await othersKeepAll();

		const again = marker("again");
		await sendAgain(again);
		await isGone({ ...removed, again }, removedAccount);
		await othersKeepAll();
	});
});
