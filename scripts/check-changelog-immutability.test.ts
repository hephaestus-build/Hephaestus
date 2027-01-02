import assert from "node:assert/strict";
import { test } from "node:test";

import {
	type ChangelogSnapshot,
	LEGACY_OWNER_POLICIES,
	violations,
} from "./check-changelog-immutability.ts";

const directory = "server/application/src/main/resources/db/changelog/";
const master = "server/application/src/main/resources/db/master.xml";
const include = (file: string): string =>
	`<include file="./changelog/${file}" relativeToChangelogFile="true"/>`;

const automatic =
	'<includeAll path="./changelog/next" relativeToChangelogFile="true" errorIfMissingOrEmpty="false" endsWithFilter=".xml" maxDepth="1"/>';
const xml = (content: string): string => `<databaseChangeLog>${content}</databaseChangeLog>`;
const readEmpty = (): string => xml("");
const baseline = "1.0.0/baseline.xml";

function current(): ChangelogSnapshot {
	return {
		blobs: new Map([
			[master, "released-master-blob"],
			[`${directory}${baseline}`, "old-blob"],
		]),
		master: xml(include(baseline) + automatic),
		read: readEmpty,
	};
}

function changed(snapshot: ChangelogSnapshot, path: string, blob?: string): ChangelogSnapshot {
	const blobs = new Map(snapshot.blobs);
	if (blob === undefined) {
		blobs.delete(path);
	} else {
		blobs.set(path, blob);
	}
	return { ...snapshot, blobs };
}

void test("preserves the released prefix and adds timestamped files through includeAll", () => {
	assert.deepEqual(violations(current(), current()), []);
	assert.deepEqual(
		violations(
			current(),
			changed(current(), `${directory}next/20261031003000-add-index.xml`, "new"),
		),
		[],
	);
});

void test("rejects malformed, nested, legacy and out-of-order new migration filenames", () => {
	const before = changed(current(), `${directory}next/20261031003000-existing.xml`, "existing");
	for (const file of [
		"next/plain.xml",
		"next/20260230000000-invalid-date.xml",
		"next/nested/20261031004000-new.xml",
		"1793394316000_changelog.xml",
		"next/20261031002900-older.xml",
	]) {
		assert.notDeepEqual(violations(before, changed(before, directory + file, "new")), [], file);
	}
	assert.deepEqual(
		violations(before, changed(before, `${directory}next/20261031003100-new.xml`, "new")),
		[],
	);
});

void test("refuses a second automatic directory and explicit includes after the prefix", () => {
	assert.notDeepEqual(
		violations(current(), {
			...current(),
			master: xml(include(baseline) + automatic + automatic),
		}),
		[],
	);
	assert.notDeepEqual(
		violations(current(), {
			...current(),
			master: xml(include(baseline) + include("new.xml") + automatic),
		}),
		[],
	);
});

void test("refuses changes to the starting schema and deletion of a migration together", () => {
	const schema = directory + baseline;
	const sql = `${directory}1.0.0/baseline.sql`;
	const migration = `${directory}next/20261101000000-old.xml`;
	// The starting schema before the one replacement in ADR 0195.
	const released = changed(current(), schema, "d329de9af04978559b9204ae16d812f15adf907e");
	const before = changed(changed(released, sql, "schema"), migration, "migration");
	const after = changed(changed(changed(before, schema, "new"), sql, "new"), migration);
	assert.deepEqual(
		violations(before, after),
		[schema, sql, migration].map((file) => `Released migration changed: ${file}`),
	);
});

void test("requires the automatic directory on both sides of the comparison", () => {
	const missing = { ...current(), master: xml(include(baseline)) };
	for (const errors of [violations(missing, current()), violations(current(), missing)]) {
		assert.match(errors.join("\n"), /includeAll/u);
	}
});

void test("commenting out an include cannot retire migrations or remove the baseline", () => {
	const commented = { ...current(), master: xml(`<!-- ${include(baseline)} -->${automatic}`) };
	assert.notDeepEqual(violations(current(), commented), []);
});

void test("include attributes remain immutable but their XML ordering is irrelevant", () => {
	for (const attribute of ['contextFilter="dev"', 'ignore="true"', 'labels="skip"']) {
		const altered = xml(include(baseline).replace("/>", ` ${attribute}/>`) + automatic);
		assert.notDeepEqual(violations(current(), { ...current(), master: altered }), []);
	}
	assert.deepEqual(
		violations(current(), {
			...current(),
			master: xml(
				`<include relativeToChangelogFile="true" file="./changelog/${baseline}"/>${automatic}`,
			),
		}),
		[],
	);
});

void test("malformed XML and the wrong root fail closed", () => {
	for (const content of ["<databaseChangeLog>", "<other/>"]) {
		assert.notDeepEqual(violations(current(), { ...current(), master: content }), []);
	}
});

const changeSet = (body: string): string =>
	xml(`<changeSet id="1794580948952-1" author="hephaestus">${body}</changeSet>`);
const stop = "<rollback><stop>Restore the backup taken before the upgrade.</stop></rollback>";

void test("a new change set with raw SQL or a custom change states its rollback", () => {
	const file = `${directory}next/20261115000000-new.xml`;
	const added = (content: string) =>
		violations(current(), { ...changed(current(), file, "new"), read: () => content });
	for (const raw of [
		"<sql>CREATE INDEX i ON t (c);</sql>",
		'<sql splitStatements="false"><![CDATA[UPDATE t SET c = 1;]]></sql>',
		'<sqlFile path="x.sql"/>',
		'<customChange class="x.Backfill"/>',
	]) {
		assert.match(added(changeSet(raw)).join("\n"), /without a rollback/u, raw);
		assert.match(added(changeSet(`${raw}<rollback/>`)).join("\n"), /without a rollback/u, raw);
		assert.match(
			added(changeSet(`${raw}<rollback><stop/></rollback>`)).join("\n"),
			/without a rollback/u,
			raw,
		);
		assert.deepEqual(added(changeSet(`${raw}${stop}`)), [], raw);
		assert.deepEqual(
			added(
				changeSet(`${raw}<rollback><stop message="Restore the pre-upgrade backup."/></rollback>`),
			),
			[],
			raw,
		);
	}
	assert.deepEqual(added(changeSet('<createIndex tableName="t" indexName="i"/>')), []);
	assert.deepEqual(
		added(changeSet("<sql>CREATE INDEX i ON t (c);</sql><rollback>DROP INDEX i;</rollback>")),
		[],
	);
	assert.deepEqual(
		added(
			changeSet(
				'<sql>CREATE INDEX i ON t (c);</sql><rollback changeSetId="1794580948952-0" changeSetAuthor="hephaestus"/>',
			),
		),
		[],
	);
});

const forward = (sql: string) =>
	`<sql><![CDATA[\nSET LOCAL lock_timeout = '5s';\n${sql}\n]]></sql><rollback>SELECT 1;</rollback>`;

void test("the exception of a table follows only a real rename of that table", () => {
	const migration = `${directory}next/20261222210100-rename.xml`;
	const withList = (tables: string, sql = ""): ChangelogSnapshot => {
		const listed = changed(current(), LEGACY_OWNER_POLICIES, tables);
		return {
			...(sql === "" ? listed : changed(listed, migration, sql)),
			read: (path) =>
				path === migration ? xml(`<changeSet id="1" author="test">${sql}</changeSet>`) : tables,
		};
	};
	const base = withList("notes\nreplies\n");
	const rename = "ALTER TABLE public.replies RENAME TO answers;";
	assert.deepEqual(violations(base, withList("notes\nanswers\n", forward(rename))), []);
	const move = "ALTER TABLE public.replies SET SCHEMA chat;";
	assert.deepEqual(violations(base, withList("notes\nchat.replies\n", forward(move))), []);
	assert.deepEqual(
		violations(
			base,
			withList(
				"notes\nchat.answers\n",
				forward(`${move}\nALTER TABLE chat.replies RENAME TO answers;`),
			),
		),
		[],
	);
	for (const [name, tables, sql] of [
		["no rename", "notes\nanswers\n", forward("SELECT 1;")],
		["the old name stays", "notes\nreplies\nanswers\n", forward(rename)],
		["another new name", "notes\nmessages\n", forward(rename)],
		["a new table beside the rename", "notes\nanswers\nmessages\n", forward(rename)],
		[
			"two new names for one old name",
			"notes\nanswers\nmessages\n",
			forward(`${rename}\nALTER TABLE public.replies RENAME TO messages;`),
		],
		[
			"a table that was not excepted",
			"notes\nanswers\n",
			forward("ALTER TABLE public.drafts RENAME TO answers;"),
		],
		[
			"a renamed column",
			"notes\nanswers\n",
			forward("ALTER TABLE public.replies RENAME COLUMN a TO b;"),
		],
		["a comment", "notes\nanswers\n", forward(`-- ${rename}\n/*\n${rename}\n*/`)],
		["a move without its schema in the list", "notes\nanswers\n", forward(move)],
		[
			"a move that keeps the name of public",
			"notes\nchat.answers\n",
			forward(`${move}\nALTER TABLE public.replies RENAME TO answers;`),
		],
		[
			"only the rollback",
			"notes\nanswers\n",
			`<sql>SELECT 1;</sql><rollback><sql>\n${rename}\n</sql></rollback>`,
		],
	] as const) {
		assert.match(
			violations(base, withList(tables, sql)).join("\n"),
			/must include its owner policy/u,
			name,
		);
	}
	const released = withList("notes\nreplies\n", forward(rename));
	assert.match(
		violations(released, withList("notes\nanswers\n", forward(rename))).join("\n"),
		/must include its owner policy/u,
		"a migration that is not new",
	);
});

void test("the list of tables without owner policies can shrink but cannot trade one table for another", () => {
	const withExceptions = (tables: string) => ({
		...changed(current(), LEGACY_OWNER_POLICIES, tables),
		read: () => tables,
	});
	const base = withExceptions("notes\nreplies\n");
	assert.deepEqual(violations(base, withExceptions("notes\n")), []);
	assert.deepEqual(violations(base, withExceptions("")), []);
	assert.match(violations(base, current()).join("\n"), /Keep the owner policy exception list/u);
	assert.match(
		violations(base, withExceptions("notes\nmessages\n")).join("\n"),
		/messages must include its owner policy/u,
	);
});

void test("only the pre-release master permits the replacement of the starting schema", () => {
	const before = changed(current(), master, "01bfc0ace16e12593e676e09191c309cc1360cf1");
	const installed = changed(
		changed(current(), directory + baseline, "installed"),
		master,
		"17cbc79c469bf047ea20936b82cfcea0554126f7",
	);
	assert.ok(violations(before, changed(installed, master, "other")).length > 0);
	assert.deepEqual(violations(before, installed), []);
	const withPolicies = (snapshot: ChangelogSnapshot, tables: string) => ({
		...changed(snapshot, LEGACY_OWNER_POLICIES, tables),
		read: () => tables,
	});
	const from = withPolicies(before, "slack_monitored_channel");
	assert.deepEqual(violations(from, withPolicies(installed, "slack.channel")), []);
	const outbox = withPolicies(before, "agent_action");
	assert.match(
		violations(from, withPolicies(installed, "outbox_entry")).join(" "),
		/outbox_entry must include its owner policy/u,
		"a renamed table that was not excepted",
	);
	assert.deepEqual(violations(outbox, withPolicies(installed, "outbox_entry")), []);
	assert.match(
		violations(outbox, withPolicies(installed, "agent_action\noutbox_entry")).join(" "),
		/must include its owner policy/u,
	);
	assert.match(
		violations(from, withPolicies(installed, "slack.message")).join(" "),
		/must include its owner policy/u,
	);
	assert.deepEqual(violations(installed, before), [
		`Released migration changed: ${master}`,
		`Released migration changed: ${directory}${baseline}`,
	]);
	assert.deepEqual(violations(installed, changed(installed, directory + baseline)), [
		`Released migration changed: ${directory}${baseline}`,
	]);
});
