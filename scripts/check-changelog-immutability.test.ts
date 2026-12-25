import assert from "node:assert/strict";
import { test } from "node:test";

import {
	type ChangelogSnapshot,
	LEGACY_OWNER_POLICIES,
	REPLACED_HISTORY,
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
const current = (): ChangelogSnapshot => ({
	...original(),
	master: xml(include("old.xml") + automatic),
});

function original(): ChangelogSnapshot {
	return {
		blobs: new Map([
			[master, "released-master-blob"],
			[`${directory}old.xml`, "old-blob"],
		]),
		master: xml(include("old.xml")),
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
	assert.deepEqual(violations(original(), current()), []);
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
		violations(original(), {
			...current(),
			master: xml(include("old.xml") + automatic + automatic),
		}),
		[],
	);
	assert.notDeepEqual(
		violations(original(), {
			...current(),
			master: xml(include("old.xml") + include("new.xml") + automatic),
		}),
		[],
	);
});

void test("rejects ordinary edits, deletion, and reordering of released migrations", () => {
	assert.notDeepEqual(
		violations(original(), changed(original(), `${directory}old.xml`, "modified")),
		[],
	);
	assert.notDeepEqual(violations(original(), changed(original(), `${directory}old.xml`)), []);
	assert.notDeepEqual(
		violations(original(), {
			...original(),
			master: xml(`${include("next.xml")}${include("old.xml")}`),
		}),
		[],
	);
});

const withBlobs = (base: ChangelogSnapshot, blobs: Record<string, string>) => ({
	...base,
	blobs: new Map([...base.blobs, ...Object.entries(blobs)]),
});
const refused = (path: string) => [`Released migration changed: ${path}`];

void test("accepts the one replacement of the history up to the starting schema, and no other", () => {
	const { startingSchema, released, through, inlined } = REPLACED_HISTORY;
	const schema = startingSchema.replace(/xml$/u, "sql");
	const audit = startingSchema.replace(/\.xml$/u, "-audit.sql");
	const old = `${directory}next/20261101000000-old.xml`;
	const later = `${directory}next/20261219000000-later.xml`;
	const before = withBlobs(current(), {
		[startingSchema]: released,
		[schema]: "rc.1 schema",
		[audit]: "audit triggers",
		[old]: "old",
		[through]: "newest",
		[later]: "later",
		[inlined.path]: "names a replaced change set",
	});
	const after = withBlobs(changed(changed(before, old), through), {
		[startingSchema]: "rc.31",
		[schema]: "rc.31 schema",
		[inlined.path]: inlined.blob,
	});
	assert.deepEqual(violations(before, after), []);

	assert.deepEqual(violations(before, changed(after, later)), refused(later));
	assert.deepEqual(violations(before, changed(after, old, "edited")), refused(old));
	assert.deepEqual(violations(before, changed(after, schema)), refused(schema));
	assert.deepEqual(violations(before, changed(after, audit, "edited")), refused(audit));
	assert.deepEqual(
		violations(before, changed(after, inlined.path, "edited")),
		refused(inlined.path),
	);
	assert.deepEqual(violations(before, changed(after, inlined.path)), refused(inlined.path));
	// Without the new starting schema, nothing may go.
	assert.deepEqual(violations(before, changed(before, old)), refused(old));
	// From then on, the starting schema is released history too.
	assert.deepEqual(violations(after, changed(after, schema, "edited")), refused(schema));
	assert.deepEqual(
		violations(after, changed(after, startingSchema, "edited")),
		refused(startingSchema),
	);
});

void test("commenting out an include cannot retire migrations or remove the baseline", () => {
	const commented = { ...original(), master: xml(`<!-- ${include("old.xml")} -->`) };
	assert.notDeepEqual(violations(original(), commented), []);
});

void test("include attributes remain immutable but their XML ordering is irrelevant", () => {
	for (const attribute of ['contextFilter="dev"', 'ignore="true"', 'labels="skip"']) {
		const altered = xml(include("old.xml").replace("/>", ` ${attribute}/>`));
		assert.notDeepEqual(violations(original(), { ...original(), master: altered }), []);
	}
	assert.deepEqual(
		violations(original(), {
			...original(),
			master: xml(
				`<include relativeToChangelogFile="true" file="./changelog/old.xml"/>${automatic}`,
			),
		}),
		[],
	);
});

void test("malformed XML and the wrong root fail closed", () => {
	for (const content of ["<databaseChangeLog>", "<other/>"]) {
		assert.notDeepEqual(violations(original(), { ...original(), master: content }), []);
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
