import assert from "node:assert/strict";
import { test } from "node:test";

import { STOP_EVERY_ROLE_HEADING } from "./lib/migration-guide.ts";
import { moveReport } from "./move-vertical.ts";
import { main, plan, root } from "./verticals/plan.ts";

const fragment = ".migration/rename-publications.md";
const heading = `${STOP_EVERY_ROLE_HEADING} before the package move`;
const body = "Old servers can still write obsolete names to `event_publication`.";
const notice = `${heading}\r\n\r\n${body}\r\n`;

function sources(handler: string, event: string) {
	const id = event === "account" ? '(id = "stable")' : "";
	return new Map([
		[
			`${main}${handler.replaceAll(".", "/")}/Worker.java`,
			`package ${root}.${handler};
import ${root}.${event}.Requested;
class Worker { @ApplicationModuleListener${id} void on(Requested event) {} }`,
		],
		[
			`${main}${event.replaceAll(".", "/")}/Requested.java`,
			`package ${root}.${event};\nrecord Requested() {}`,
		],
	]);
}

for (const [handler, event, column] of [
	["account", "delivery.notification", "listener_id"],
	["delivery.notification", "account", "event_type"],
] as const) {
	void test(`a changed ${column} requires a stopped upgrade on the move branch`, () => {
		const files = sources(handler, event);
		const move = plan(files);
		const missing = moveReport(files, move, "move");
		assert.equal(missing.registry.changes.length, 1);
		assert.equal(missing.registry.changes[0]?.split("\t")[0], column);
		assert.equal(missing.blocked.length, 1);
		assert.match(missing.blocked.join("\n"), /Stop every role.*event_publication/u);
		const historical = moveReport(files, move, "rebase");
		assert.deepEqual(historical.blocked, []);
		assert.ok(historical.registry.change);

		files.set(".migration/README.md", notice);
		files.set(".migration/old/example.md", notice);
		files.set(".migration/other.md", `#### 🔴 Check the database\n${body}`);
		files.set(
			fragment,
			`${heading} for event_publication\nOnly event_publication_archive changes.`,
		);
		assert.deepEqual(moveReport(files, move, "move").blocked, missing.blocked);

		files.set(fragment, notice);
		const ready = moveReport(files, move, "move");
		assert.deepEqual(ready.blocked, []);
		assert.deepEqual(ready.registry.change, historical.registry.change);
	});
}

void test("unchanged publication names need no stopped upgrade", () => {
	const files = sources("delivery.notification", "delivery.notification");
	const report = moveReport(files, plan(files), "move");
	assert.deepEqual(report.registry.changes, []);
	assert.deepEqual(report.blocked, []);
});
