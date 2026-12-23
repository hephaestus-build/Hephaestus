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

function project(before: Sources) {
	const move = plan(before);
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
	const report = inventory(input, plan(input));
	assert.match(report.blocked.join("\n"), /unresolved listener/u);
	assert.equal(report.registry.change, undefined);
});

void test("one migration covers every pair, in any file order, and a moved tree needs none", () => {
	const { change, changes, after } = project(files);
	// The replay generates the same draft before the queue orders the migration.
	const draftStamp = "20261222210001";
	assert.equal(
		change.file,
		`${application}src/main/resources/db/changelog/next/${draftStamp}-move-connections-final-names.xml`,
	);
	assert.match(change.xml, /<changeSet id="1797973201000-1" author="hephaestus">/u);
	assert.equal(changes.length, 6);
	for (const name of ["ExportGenerationWorker", "AccountExportRequested", "Send", "Notice"]) {
		assert.ok(change.xml.includes(`.${name}'`), name);
	}
	assert.ok(change.xml.includes(".Batch$Requested'"));
	assert.equal(publications(after, plan(after)).change, undefined);
	assert.deepEqual(project(new Map([...files].toReversed())).change, change);
});

void test("the proof refuses a missing or edited pair, a changed rollback and a second file", () => {
	const { move, after, change } = project(files);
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
	after.set(change.file.replace("20261222", "20261223"), change.xml);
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
		const move = plan(more);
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
		assert.ok(inventory(input, plan(input)).blocked.length > 0, changed);
	}
	const lower = new Map([
		...files,
		[`${directory}lower.java`, source.replaceAll("ExportGenerationWorker", "lower")] as const,
	]);
	assert.match(inventory(lower, plan(lower)).blocked.join("\n"), /listener_id unpaired/u);
	const move = plan(files);
	move.types.set(handler, `${root}.accounts.wrong.ExportGenerationWorker`);
	assert.match(inventory(files, move).blocked.join("\n"), /listener_id unpaired/u);
	assert.throws(
		() =>
			migration(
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
	assert.equal(pairs.size, 5);
	const tokens = new RegExp(pattern, "gu");
	return (id: string) => id.replaceAll(tokens, (part) => pairs.get(part) ?? part);
}

void test("the SQL recognizes only whole binary names in overloaded and repeated parameter positions", () => {
	const { change, changes } = project(files);
	const [up, down] = change.xml.split("<rollback>");
	assert.ok(up !== undefined && down !== undefined);
	assert.match(up, /c.old_name = p.event_type/u);
	assert.match(up, /NOT IN \('stable'\)/u);
	assert.match(down, /NOT IN \('stable'\)/u);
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
	const target = id.replaceAll(".core.auth.", ".accounts.auth.");
	assert.equal(apply(id), target);
	assert.equal(undo(target), id);
	for (const suffix of ["[]", ":x"]) {
		assert.equal(apply(event + suffix), event + suffix);
		const moved = event.replace(".core.auth.", ".accounts.auth.");
		assert.equal(undo(moved + suffix), moved + suffix);
	}
	for (const left of ["", ".", "(", ",", ")"]) {
		for (const right of ["", ".", "(", ",", ")"]) {
			assert.equal(
				apply(left + event + right),
				left + event.replace(".core.", ".accounts.") + right,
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
	const move = plan(input);
	const after = new Map(move.create);
	for (const [file, text] of input) {
		after.set(move.paths.get(file) ?? file, text.replace(".core.auth.", ".accounts.auth."));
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

const imported = (type: string) => `import ${root}.core.auth.export.${type};`;
const abstractListener = (file: string) =>
	`event_publication inherited listener on abstract ${typeName(file)} in ${file}`;
const extending = (type: string, parent: string, file: string) =>
	`event_publication inherited listener ${type} from ${parent} in ${file}`;

void test("a listener that a subtype can inherit or override stops the move", () => {
	const base = `${directory}ExportWorkerBase.java`;
	const step = `${main}core/auth/ExportStep.java`;
	const contract = `${directory}ExportHandler.java`;
	const notices = `${main}notification/`;
	const cases: [string, [string, string][], string[]][] = [
		[
			"an abstract base and a subclass in another package",
			[
				[
					base,
					`package ${packageName(base)};
public abstract class ExportWorkerBase {
 @ApplicationModuleListener public void on(AccountExportRequested request) {}
}`,
				],
				[
					`${notices}ExportNotice.java`,
					`package ${root}.notification;
${imported("ExportWorkerBase")}
@Component
class ExportNotice extends ExportWorkerBase {}`,
				],
			],
			[
				abstractListener(base),
				extending(
					`${root}.notification.ExportNotice`,
					typeName(base),
					`${notices}ExportNotice.java`,
				),
			],
		],
		[
			"a concrete listener reached through an intervening class",
			[
				[
					step,
					`package ${root}.core.auth;
${imported("ExportGenerationWorker")}
public class ExportStep extends ExportGenerationWorker {}`,
				],
				[
					`${notices}LateExport.java`,
					`package ${root}.notification;
@Component
final class LateExport extends ${root}.core.auth.ExportStep {
 @Override public void on(${root}.core.auth.export.AccountExportRequested request) {}
}`,
				],
			],
			[
				extending(typeName(step), handler, step),
				extending(`${root}.notification.LateExport`, typeName(step), `${notices}LateExport.java`),
			],
		],
		[
			"an interface method through a subinterface and a wildcard import",
			[
				[
					contract,
					`package ${packageName(contract)};
public interface ExportHandler {
 @ApplicationModuleListener void on(AccountExportRequested request);
}`,
				],
				[
					`${notices}NoticeHandler.java`,
					`package ${root}.notification;
import ${root}.core.auth.export.*;
public interface NoticeHandler extends Comparable<NoticeHandler>, ExportHandler {}`,
				],
				[
					`${notices}Mailer.java`,
					`package ${root}.notification;
@Component
record Mailer(@Value("\${mail.from}") String from) implements Runnable, NoticeHandler {
 public void run() {}
 public int compareTo(NoticeHandler other) { return 0; }
 public void on(${root}.core.auth.export.AccountExportRequested request) {}
}`,
				],
			],
			[
				abstractListener(contract),
				extending(
					`${root}.notification.NoticeHandler`,
					typeName(contract),
					`${notices}NoticeHandler.java`,
				),
				extending(
					`${root}.notification.Mailer`,
					`${root}.notification.NoticeHandler`,
					`${notices}Mailer.java`,
				),
			],
		],
		[
			"a nested, generic and anonymous subclass",
			[
				[
					`${notices}ExportBeans.java`,
					`package ${root}.notification;
${imported("ExportGenerationWorker")}
@Configuration
class ExportBeans<T extends Comparable<T>> {
 static class Nested<K> extends ExportGenerationWorker implements java.util.function.Supplier<java.util.Map<K, String>> {
  public java.util.Map<K, String> get() { return java.util.Map.of(); }
 }
 @Bean Object worker(java.util.List<String> names) {
  return new ExportGenerationWorker(/* ) { */) {
   @Override public String toString() { return names.toString(); }
  };
 }
}`,
				],
			],
			[
				extending(`${root}.notification.ExportBeans.Nested`, handler, `${notices}ExportBeans.java`),
				extending(
					`${root}.notification.ExportBeans.new ExportGenerationWorker`,
					handler,
					`${notices}ExportBeans.java`,
				),
			],
		],
	];
	for (const [name, added, expected] of cases) {
		const input = new Map([...files, ...added]);
		const report = inventory(input, plan(input));
		const inheritedLines = report.blocked.filter((line) => line.includes("inherited listener"));
		assert.deepEqual(inheritedLines.toSorted(), expected.toSorted(), name);
		assert.equal(report.registry.change, undefined, name);
	}
});

void test("a transaction listener excluded by the registry can have an abstract base", () => {
	const base = `${directory}ExportWorkerBase.java`;
	const input = new Map([
		...files,
		[
			`${application}src/main/resources/application.yml`,
			"spring:\n  modulith:\n    events:\n      registry-trigger-annotation: org.springframework.modulith.events.ApplicationModuleListener\n",
		],
		[
			base,
			`package ${packageName(base)};
import org.springframework.transaction.event.TransactionalEventListener;
abstract class ExportWorkerBase {
 @TransactionalEventListener void on(AccountExportRequested request) {}
}`,
		],
		[
			`${directory}Child.java`,
			`package ${packageName(base)}; class Child extends ExportWorkerBase {}`,
		],
	]);
	const report = publications(input, plan(input));
	assert.deepEqual(report.blocked, []);
	assert.equal(report.excluded.length, 1);
	assert.deepEqual(report.change, publications(files, plan(files)).change);
});

void test("only a move of a durable listener, subtype or event needs the inherited ID", () => {
	const base = `${main}delivery/notification/Send.java`;
	const input = new Map([
		...files,
		[
			`${main}delivery/notification/Notice.java`,
			`package ${root}.delivery.notification;\nrecord Notice() {}`,
		],
		[
			base,
			`package ${root}.delivery.notification;
abstract class Send { @ApplicationModuleListener void on(Notice event) {} }`,
		],
		[
			`${main}delivery/notification/Relay.java`,
			`package ${root}.delivery.notification; class Relay extends Send {}`,
		],
	]);
	input.delete(`${main}notification/Notice.java`);
	input.delete(`${main}notification/Send.java`);
	const report = () => publications(input, plan(input));
	assert.deepEqual(report().blocked, []);
	input.set(
		`${directory}Child.java`,
		`package ${packageName(worker)};
class Child extends ${root}.delivery.notification.Relay {}`,
	);
	assert.ok(report().blocked.includes(abstractListener(base)));
	input.delete(`${directory}Child.java`);
	input.set(
		base,
		`package ${root}.delivery.notification;
abstract class Send { @ApplicationModuleListener void on(${event} event) {} }`,
	);
	assert.ok(report().blocked.includes(abstractListener(base)));
});

void test("hierarchies without an inherited listener keep the generated rewrite", () => {
	const support = `${directory}ExportSupport.java`;
	const input = new Map([
		...files,
		[
			worker,
			source.replace(
				"class ExportGenerationWorker {",
				"class ExportGenerationWorker extends ExportSupport implements Runnable {\n public void run() {}",
			),
		],
		[
			support,
			`package ${packageName(support)};
public abstract class ExportSupport implements java.io.Serializable {}`,
		],
		[
			`${directory}ExportUses.java`,
			`package ${packageName(worker)};
// final class Copy extends ExportGenerationWorker {}
class ExportUses {
 /* class Other extends ExportGenerationWorker {} */
 String text = "final class Copy extends ExportGenerationWorker {}";
 char brace = '{';
 Class<?> type = ExportGenerationWorker.class;
 ExportGenerationWorker[] none = new ExportGenerationWorker[] {};
 Object make() { Object record = new ExportGenerationWorker(); return record; }
}`,
		],
		[
			`${main}notification/ExportGenerationWorker.java`,
			`package ${root}.notification;\nclass ExportGenerationWorker {}`,
		],
		[
			`${main}notification/LaterExport.java`,
			`package ${root}.notification;\nfinal class LaterExport extends ExportGenerationWorker {}`,
		],
	]);
	const { changes } = project(input);
	assert.deepEqual(changes, project(files).changes);
});
