import assert from "node:assert/strict";
import { test } from "node:test";

import { inventory } from "./verticals/persistence.ts";
import {
	application,
	main,
	packageName,
	plan,
	root,
	type Sources,
	typeName,
} from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";
import { migration } from "./verticals/publication-migration.ts";
import { publications } from "./verticals/publications.ts";

const directory = `${main}core/auth/export/`;
const worker = `${directory}ExportGenerationWorker.java`;
const request = `${directory}AccountExportRequested.java`;
const batch = `${directory}Batch.java`;
const handler = typeName(worker);
const event = typeName(request);
const nested = `${typeName(batch)}$Requested`;
const source = `package ${packageName(worker)};
class ExportGenerationWorker {
 @ApplicationModuleListener void on(AccountExportRequested request) {}
 @ApplicationModuleListener void on(Batch.Requested request) {}
 @ApplicationModuleListener(id = "stable") void fixed(Batch.Requested request) {}
}`;
const files = new Map([
	[worker, source],
	[request, `package ${packageName(request)};\nrecord AccountExportRequested() {}`],
	[batch, `package ${packageName(batch)};\nclass Batch { record Requested() {} }`],
	[`${main}notification/Notice.java`, `package ${root}.notification;\nrecord Notice() {}`],
	[
		`${main}notification/Send.java`,
		`package ${root}.notification;\nclass Send { @ApplicationModuleListener void send(Notice event) {} }`,
	],
]);

function project(scope: string, before: Sources) {
	const move = plan(scope, before);
	const report = inventory(before, move);
	assert.deepEqual(report.blocked, []);
	const { change, changes } = report.registry;
	assert.ok(change);
	const after = new Map(move.create);
	for (const [file, body] of before) {
		const target = move.paths.get(file) ?? file;
		after.set(
			target,
			target === file ? body : body.replace(packageName(file), packageName(target)),
		);
	}
	after.set(change.file, change.xml);
	const proof = prove(before, after, move);
	assert.ok(proof.ok, proof.remainder.join("\n"));
	return { move, after, change, changes };
}

void test("a second top-level listener cannot borrow the file's class name", () => {
	const file = `${main}account/Worker.java`;
	const input = new Map([
		[
			`${main}core/event/Requested.java`,
			`package ${root}.core.event;
public record Requested() {}`,
		],
		[
			file,
			`package ${root}.account;
import ${root}.core.event.Requested;
public class Worker {}
@Component class Handler {
 @ApplicationModuleListener public void on(Requested event) {}
}`,
		],
	]);
	const report = inventory(input, plan("pilot", input));
	assert.match(report.blocked.join("\n"), /unresolved listener/u);
	assert.equal(report.registry.change, undefined);
});

void test("pilot and remaining migrations match their sources and skip previous deltas", () => {
	const pilot = project("pilot", files);
	assert.ok(pilot.change.file.endsWith("/20261218090000-move-pilot.xml"));
	assert.match(pilot.change.xml, /<changeSet id="1797584400000-1" author="hephaestus">/u);
	const next = project("all", pilot.after);
	assert.ok(next.change.file.endsWith("/20261218090001-move-all.xml"));
	assert.match(next.change.xml, /<changeSet id="1797584401000-1" author="hephaestus">/u);
	assert.doesNotMatch(next.change.xml, /ExportGenerationWorker|AccountExportRequested|Batch/u);
	assert.equal(pilot.changes.length, 4);
	assert.equal(next.changes.length, 2);
	assert.deepEqual([...pilot.changes, ...next.changes].toSorted(), project("all", files).changes);
	assert.equal(publications(next.after, plan("all", next.after)).change, undefined);
	assert.deepEqual(project("pilot", new Map([...files].toReversed())).change, pilot.change);
});

void test("the proof refuses a missing or edited pair, a changed rollback and a second file", () => {
	const { move, after, change } = project("pilot", files);
	const check = () => prove(files, after, move).ok;
	after.delete(change.file);
	assert.equal(check(), false);
	for (const mutant of [
		change.xml.replace(/^ +\('[^']+Batch\$Requested', .*\n/mu, ""),
		change.xml.replace("UPDATE event_publication", "UPDATE other"),
		change.xml.replace("<rollback>", "<rollback>other"),
	]) {
		assert.notEqual(mutant, change.xml);
		after.set(change.file, mutant);
		assert.equal(check(), false);
	}
	after.set(change.file.replace("20261218", "20261219"), change.xml);
	assert.equal(check(), false);
	after.delete(change.file);
	assert.equal(check(), true);
});

void test("the guard needs a class pair for both ends, including previously unseen consumers", () => {
	const extra = `${directory}Later.java`;
	const more = new Map([
		...files,
		[
			extra,
			`package ${packageName(extra)};\nclass Later { @ApplicationModuleListener void on(Batch.Requested e) {} }`,
		] as const,
	]);
	for (const file of [extra, worker, batch, request]) {
		const move = plan("pilot", more);
		move.types.delete(typeName(file));
		assert.match(inventory(more, move).blocked.join("\n"), /event_publication.*unpaired/u);
	}
	for (const changed of [
		source.replace("Batch.Requested", "Batch.Unknown"),
		source.replace("AccountExportRequested request", "Unknown request"),
		source.replace('id = "stable"', "id = DYNAMIC"),
		source.replace("Batch.Requested request", "Batch.Requested request, String other"),
		source.replace("void on", "void invalid$on"),
		source.replace('id = "stable"', `id = "${handler}.on(${event})"`),
		`${source.replace(
			"class ExportGenerationWorker {",
			"class ExportGenerationWorker { class Inner {",
		)}}`,
	]) {
		const input = new Map([...files, [worker, changed] as const]);
		assert.ok(inventory(input, plan("pilot", input)).blocked.length > 0, changed);
	}
	const lower = new Map([
		...files,
		[`${directory}lower.java`, source.replaceAll("ExportGenerationWorker", "lower")] as const,
	]);
	assert.match(inventory(lower, plan("pilot", lower)).blocked.join("\n"), /listener_id unpaired/u);
	const move = plan("pilot", files);
	move.types.set(handler, `${root}.accounts.wrong.ExportGenerationWorker`);
	assert.match(inventory(files, move).blocked.join("\n"), /listener_id unpaired/u);
	assert.throws(
		() =>
			migration(
				"pilot",
				new Map([
					[event, handler],
					[handler, nested],
				]),
				new Set(),
			),
		/Ambiguous/u,
	);
});

// Exercise the pattern and class rows from the emitted SQL, including the inverse.
function rewrite(sql: string) {
	const pattern = /regexp_matches\(ids.listener_id, '(?<pattern>[^']+)', 'g'\)/u.exec(sql)?.groups
		?.pattern;
	assert.ok(pattern !== undefined);
	const pairs = new Map<string, string>();
	for (const match of sql.matchAll(/\('(?<from>[^']+)', '(?<to>[^']+)'\)/gu)) {
		const { from, to } = match.groups ?? {};
		assert.ok(from !== undefined && to !== undefined);
		pairs.set(from, to);
	}
	assert.equal(pairs.size, 3);
	const tokens = new RegExp(pattern, "gu");
	return (id: string) => id.replaceAll(tokens, (part) => pairs.get(part) ?? part);
}

void test("the SQL recognizes only whole binary names in overloaded and repeated parameter positions", () => {
	const { change, changes } = project("pilot", files);
	const [up, down] = change.xml.split("<rollback>");
	assert.ok(up !== undefined && down !== undefined);
	assert.match(up, /c.old_name = p.event_type/u);
	assert.match(up, /NOT IN \('stable'\)/u);
	assert.doesNotMatch(up, /completion_date|serialized_event|status/u);
	const apply = rewrite(up);
	const undo = rewrite(down);
	for (const line of changes) {
		const [, from, to] = line.split("\t");
		assert.ok(from !== undefined && to !== undefined);
		assert.equal(apply(from), to);
		assert.equal(apply(to), to);
		assert.equal(undo(to), from);
		assert.equal(undo(from), from);
	}
	const id = `${handler}.on(${event},${nested},${event})`;
	const target = id.replaceAll(".core.auth.", ".accounts.core.auth.");
	assert.equal(apply(id), target);
	assert.equal(undo(target), id);
	for (const left of ["", ".", "(", ",", ")"]) {
		for (const right of ["", ".", "(", ",", ")"]) {
			assert.equal(
				apply(left + event + right),
				left + event.replace(".core.", ".accounts.core.") + right,
			);
		}
	}
	for (const unknown of [
		`${event}Extra`,
		`${event}$Other`,
		`x${event}`,
		`:${event}`,
		`${event} `,
		`${event}-`,
		typeName(batch),
		event.replaceAll(".", "_"),
	]) {
		assert.equal(apply(unknown), unknown);
	}
});

void test("the proof names a plain after-commit listener only with the shipped trigger", () => {
	const config = `${application}src/main/resources/application.yml`;
	const trigger = "org.springframework.modulith.events.ApplicationModuleListener";
	const yaml = `spring:\n  modulith:\n    events:\n      registry-trigger-annotation: ${trigger}\n`;
	const body = `package ${packageName(worker)};
import org.springframework.transaction.event.TransactionalEventListener;
class ExportGenerationWorker {
 @TransactionalEventListener void on(AccountExportRequested event) {}
}`;
	const input = new Map([
		[worker, body],
		[request, files.get(request) ?? ""],
		[config, yaml],
	]);
	const move = plan("pilot", input);
	const after = new Map(move.create);
	for (const [file, text] of input) {
		after.set(move.paths.get(file) ?? file, text.replace(".core.auth.", ".accounts.core.auth."));
	}
	const proof = prove(input, after, move);
	assert.equal(proof.ok, true);
	assert.deepEqual(proof.excluded, [
		`${handler}.on(${event}) outside registry because application.yml selects ApplicationModuleListener`,
	]);
	assert.equal(publications(input, move).change, undefined);
	for (const value of [
		"",
		yaml.replace(trigger, "other"),
		yaml.replace("modulith:", "wrong:"),
		`${yaml}---\n${yaml}`,
		`${yaml}spring.config.activate.on-profile: dev\n`,
		`${yaml}invalid: [`,
	]) {
		input.set(config, value);
		assert.ok(inventory(input, move).blocked.length > 0);
	}
	input.set(config, yaml);
	input.set(
		config.replace(".yml", "-prod.properties"),
		"spring.modulith.events.registryTriggerAnnotation=other",
	);
	assert.ok(inventory(input, move).blocked.length > 0);
});
