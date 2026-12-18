import assert from "node:assert/strict";
import { test } from "node:test";

import { staleLiterals } from "./check-moved-literals.ts";
import { inventory } from "./verticals/persistence.ts";
import { main, packageName, plan, root, typeName } from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";

const auth = `${main}core/auth/`;
const event = `${root}.core.event.AccountDeletionRequestedEvent`;
const listener = `${root}.core.auth.AccountDeletionRecord.on`;

function inspect(files: Map<string, string>) {
	return inventory(files, plan("pilot", files));
}

void test("only the original listener signature resolves the stored class literal", () => {
	const file = `${auth}AccountDeletionRecord.java`;
	const source = `package ${root}.core.auth;
import ${event};
class AccountDeletionRecord {
 @ApplicationModuleListener(
   id =
     "${listener}(${event})",
   propagation = Propagation.NOT_SUPPORTED)
 public void on(AccountDeletionRequestedEvent event) {}
}`;
	const files = new Map([
		[file, source],
		[
			`${main}core/event/AccountDeletionRequestedEvent.java`,
			"public record AccountDeletionRequestedEvent(long accountId) {}",
		],
	]);
	const report = inspect(files);
	assert.deepEqual(report.blocked, []);
	assert.ok(
		report.entries.includes(`event_publication.listener_id ${listener}(${event}) in ${file}`),
	);
	for (const changed of [
		source.replace(".on(", ".other("),
		source.replace("void on", "void changed"),
		source.replace("id =", "id = prefix +"),
		source.replace("id =", "condition ="),
		`${source}\nclass Store { String job = "${listener}"; }`,
	]) {
		files.set(file, changed);
		assert.ok(inspect(files).blocked.length > 0, changed);
	}
	assert.ok(inspect(new Map([[file, source]])).blocked.some((line) => line.includes("event_type")));
});

void test("an explicit ID stays fixed when the event type moves", () => {
	const files = new Map([
		[
			`${auth}Consumer.java`,
			`package ${root}.core.auth;
class Consumer {
 @ApplicationModuleListener(id = "${root}.core.auth.Consumer.on(${root}.core.auth.Requested)")
 void on(Requested event) {}
}`,
		],
		[`${auth}Requested.java`, `package ${root}.core.auth;\nrecord Requested() {}`],
	]);
	const move = plan("pilot", files);
	const report = inventory(files, move);
	assert.deepEqual(report.blocked, []);
	assert.deepEqual(report.registry.changes, [
		`event_type\t${root}.core.auth.Requested\t${root}.accounts.core.auth.Requested`,
	]);
	assert.ok(
		(report.registry.change?.xml ?? "").includes(
			`NOT IN ('${root}.core.auth.Consumer.on(${root}.core.auth.Requested)')`,
		),
	);
	const after = new Map(move.create);
	for (const [file, body] of files) {
		const target = move.paths.get(file) ?? file;
		after.set(target, body.replace(packageName(file), packageName(target)));
	}
	const { change } = report.registry;
	assert.ok(change);
	after.set(change.file, change.xml);
	assert.ok(prove(files, after, move).ok);
	assert.deepEqual(staleLiterals(after), []);
	assert.deepEqual(inventory(after, plan("all", after)).blocked, []);
	const consumer = `${main}accounts/core/auth/Consumer.java`;
	const source = after.get(consumer) ?? "";
	for (const changed of [
		source.replace("Consumer.on(", "Consumer.other("),
		source.replace("auth.Requested)", "auth.Other)"),
		`${source}\nclass Store { String job = "${root}.core.auth.Requested"; }`,
	]) {
		after.set(consumer, changed);
		assert.ok(staleLiterals(after).length, changed);
		assert.ok(inspect(after).blocked.length, changed);
	}
});

void test("a pinned listener on a base type cannot prove the published event's binary name", () => {
	const base = `${main}core/event/Notice.java`;
	const consumer = `${main}core/event/Consumer.java`;
	const requested = `${main}account/Requested.java`;
	const files = new Map([
		[base, "public interface Notice {}"],
		[
			consumer,
			`package ${root}.core.event;
class Consumer {
 @ApplicationModuleListener(id="notice") void on(Notice event) {}
}`,
		],
		[
			requested,
			`package ${root}.account;
import ${typeName(base)};
record Requested() implements Notice {
 void publish() { publisher.publishEvent(new Requested()); }
}`,
		],
	]);
	const move = plan("pilot", files);
	assert.equal(move.paths.get(requested), `${main}accounts/Requested.java`);
	const risk = `event_publication.event_type ${typeName(base)} in ${consumer}`;
	assert.deepEqual(inventory(files, move).blocked, [risk]);
	files.delete(requested);
	for (const source of [
		"public interface Notice {}",
		"public abstract class Notice {}",
		"public class Notice {} // record Notice() {}",
		'class Other { String text = "final class Notice {}"; record Notice() {} }',
	]) {
		files.set(base, source);
		assert.deepEqual(inspect(files).blocked, [risk], source);
	}
	files.set(base, "public final class Notice {}");
	assert.deepEqual(inspect(files).blocked, []);
});

void test("the exact nested event must be concrete even when its host is final", () => {
	const base = `${main}core/event/Events.java`;
	const files = new Map([
		[base, "final class Events { interface Notice {} class Other { record Notice() {} } }"],
		[
			`${main}core/event/Consumer.java`,
			'class Consumer { @ApplicationModuleListener(id="notice") void on(Events.Notice e) {} }',
		],
	]);
	assert.match(inspect(files).blocked.join("\n"), /event_type .*Events\$Notice/u);
	files.set(base, "final class Events { record Notice() {} }");
	assert.deepEqual(inspect(files).blocked, []);
});

void test("Jackson writes check every class literal inside their argument list", () => {
	const file = `${main}core/event/Writer.java`;
	const requested = `${main}account/Requested.java`;
	const writer = (body: string, imported = typeName(requested)) =>
		inspect(
			new Map([
				[requested, "record Requested() {}"],
				[
					file,
					`package ${root}.core.event;
import ${imported};
class Writer { void write() { ${body} } }`,
				],
			]),
		);
	const risk = `serialized class literal ${typeName(requested)} in ${file}`;
	for (const body of [
		"mapper.writeValueAsString(Requested.class);",
		'mapper.writeValueAsString(Map.of("type", Requested.class));',
		'mapper.writeValueAsBytes(Map.of(");", String.class, key(), List.of(Requested.class)));',
		"mapper.valueToTree(List.of(/* ) */ nested(Requested . class), other()));",
		`node.putPOJO("type", Map.of("name", ${typeName(requested)}.class));`,
		'mapper.writeValue(out, Map.of("type", Requested.class));',
		"values.add(List.of(Requested[].class));",
		'mapper.writeValueAsString(Map.of("/*", Requested./* type */class));',
	]) {
		assert.ok(writer(body).blocked.includes(risk), body);
	}
	assert.deepEqual(
		writer('use(mapper.writeValueAsString("Requested.class"), Requested.class);').blocked,
		[],
	);
	assert.deepEqual(writer("list.add(mapper.convertValue(value, Requested.class));").blocked, []);
	const result = "mapper.getTypeFactory().constructCollectionType(List.class, Requested.class)";
	assert.deepEqual(writer(`mapper.convertValue(value, ${result});`).blocked, []);
	assert.ok(writer(`mapper.convertValue(Requested.class, ${result});`).blocked.includes(risk));
	assert.ok(writer(`mapper.convertValue(${result}, JsonNode.class);`).blocked.includes(risk));
	assert.match(
		writer("mapper.valueToTree(List.of(Requested.class));", `${root}.account.*`).blocked.join("\n"),
		/serialized class literal/u,
	);
});

for (const expression of [
	'mapper.convertValue(Map.of("type", Requested.class), JsonNode.class)',
	"mapper.createArrayNode().addPOJO(Requested.class)",
]) {
	void test(`Jackson can store a moved class in ${expression}`, () => {
		const file = `${main}core/event/Writer.java`;
		const requested = `${main}account/Requested.java`;
		const files = new Map([
			[requested, "public record Requested() {}"],
			[
				file,
				`package ${root}.core.event;
import ${typeName(requested)};
class Writer { JsonNode write() { return ${expression}; } }`,
			],
		]);
		assert.deepEqual(inspect(files).blocked, [
			`serialized class literal ${typeName(requested)} in ${file}`,
		]);
	});
}

void test("only explicit non-commit phases of Spring transaction listeners are outside the registry", () => {
	const file = `${auth}Audit.java`;
	const source = `package ${root}.core.auth;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
class Audit {
 record Failure() {}
 @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
 void on(Failure event) {}
}`;
	const report = (body: string) => inspect(new Map([[file, body]]));
	for (const phase of ["BEFORE_COMMIT", "AFTER_COMPLETION", "AFTER_ROLLBACK"]) {
		const result = report(source.replace("AFTER_COMPLETION", phase));
		assert.deepEqual(result.blocked, []);
		assert.ok(
			result.entries.some(
				(line) => line.includes(`outside registry ${phase}`) && line.includes("Audit$Failure)"),
			),
		);
	}
	for (const body of [
		source.replace("AFTER_COMPLETION", "AFTER_COMMIT"),
		source.replace("phase = TransactionPhase.AFTER_COMPLETION, ", ""),
		source.replace(
			"phase = TransactionPhase.AFTER_COMPLETION",
			'condition = "phase = TransactionPhase.BEFORE_COMMIT"',
		),
		source.replace(
			"org.springframework.transaction.event.TransactionalEventListener",
			"example.TransactionalEventListener",
		),
		source.replace("@TransactionalEventListener", "@ApplicationModuleListener"),
	]) {
		assert.ok(
			report(body).blocked.some((line) => line.includes("listener_id")),
			body,
		);
	}
});

void test("a fixed MCP request key does not authorize another use of the name or a class lookup", () => {
	const file = `${auth}mcp/McpGrantGuard.java`;
	const key = `${root}.core.auth.mcp.McpGrantGuard.challenge`;
	const source = `package ${root}.core.auth.mcp;
class McpGrantGuard {
 private static final String CHALLENGE = "${key}";
}`;
	const report = (body: string) => inspect(new Map([[file, body]]));
	assert.deepEqual(report(source).blocked, []);
	assert.ok(report(source).entries.includes(`MCP request attribute ${key} in ${file}`));
	assert.ok(report(source.replace("CHALLENGE", "JOB")).blocked.length);
	assert.ok(report(`${source}\nclass Store { String value = "${key}"; }`).blocked.length);
	assert.ok(
		report(source.replace(`"${key}"`, 'McpGrantGuard.class.getName() + ".challenge"')).blocked
			.length,
	);
});

void test("the grant attribute keeps the request key when the guard moves", () => {
	const file = `${auth}mcp/McpCallGrant.java`;
	const key = `${root}.core.auth.mcp.McpCallGrant`;
	const body = `package ${root}.core.auth.mcp;
public record McpCallGrant() {
 public static final String ATTRIBUTE = "${key}";
}`;
	const report = inspect(new Map([[file, body]]));
	assert.deepEqual(report.blocked, []);
	assert.ok(report.entries.includes(`MCP request attribute ${key} in ${file}`));
});

void test("class-derived MCP keys must stay on the same request before and after the guard moves", () => {
	const grant = `${auth}mcp/McpCallGrant.java`;
	const filter = `${main}core/mcp/McpWriteScopeFilter.java`;
	const original = `${auth}mcp/McpGrantGuard.java`;
	for (const guard of [original, original.replace("core/auth", "accounts/core/auth")]) {
		const files = new Map([
			[
				grant,
				`public static final String ATTRIBUTE = McpCallGrant.class.getName();
RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
return attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);`,
			],
			[
				guard,
				`private static final String CHALLENGE = McpGrantGuard.class.getName() + ".challenge";
request.attributes().put(McpCallGrant.ATTRIBUTE, new McpCallGrant());
RequestContextHolder.currentRequestAttributes().setAttribute(CHALLENGE, refusal, RequestAttributes.SCOPE_REQUEST);
return request.attribute(CHALLENGE);`,
			],
			[filter, "request.attribute(McpCallGrant.ATTRIBUTE)"],
		]);
		const report = inspect(files);
		assert.deepEqual(report.blocked, []);
		assert.equal(
			report.entries.filter((line) => line.startsWith("MCP request attribute")).length,
			2,
		);
		for (const [file, from, to] of [
			[grant, "SCOPE_REQUEST", "SCOPE_SESSION"],
			[guard, "SCOPE_REQUEST", "SCOPE_SESSION"],
			[guard, "request.attributes()", "store"],
			[filter, "request.attribute", "store.write"],
			[grant, "", "store.write(ATTRIBUTE);"],
			[guard, "", "store.write(CHALLENGE);"],
			[filter, "", "store.write(McpCallGrant.ATTRIBUTE);"],
			[`${main}core/mcp/Store.java`, "", "store.write(McpCallGrant.ATTRIBUTE);"],
		] as const) {
			const changed = new Map(files).set(file, (files.get(file) ?? "").replace(from, to));
			assert.match(inspect(changed).blocked.join("\n"), /MCP request attribute/u, to);
		}
		if (guard === original) {
			files.set(guard, `${files.get(guard) ?? ""}\nstore.write(McpGrantGuard.class.getName());`);
			assert.match(inspect(files).blocked.join("\n"), /class name .*McpGrantGuard/u);
		}
	}
});

void test("a historical custom change must remain at the class name in the migration", () => {
	const xml = "server/application/src/main/resources/db/changelog/next/old.xml";
	const type = `${root}.core.auth.ExampleChange`;
	const files = new Map([[xml, `<customChange class="${type}"/>`]]);
	const risk = `Liquibase custom change ${type} in ${xml}`;
	assert.ok(inspect(files).blocked.includes(risk));
	files.set(`${auth}ExampleChange.java`, "class ExampleChange {}");
	assert.ok(inspect(files).blocked.includes(risk));
	const unchanged = inventory(files, plan("operations", files));
	assert.deepEqual(unchanged.blocked, []);
	assert.ok(unchanged.entries.includes(risk));
});

void test("only the shipped registry trigger excludes plain Spring after-commit listeners", () => {
	const config = "server/application/src/main/resources/application.yml";
	const trigger = "org.springframework.modulith.events.ApplicationModuleListener";
	const yaml = `spring:
  modulith:
    events:
      registry-trigger-annotation: ${trigger}
`;
	const file = `${main}conversation/ConversationTurnWaits.java`;
	const source = `package ${root}.conversation;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
class ConversationTurnWaits {
 record SlotsChanged() {}
 @TransactionalEventListener
 void publishWaits(SlotsChanged change) {}
}`;
	function report(body: string, settings: string, override?: string) {
		const files = new Map([[file, body]]);
		if (settings !== "") {
			files.set(config, settings);
		}
		if (override !== undefined) {
			files.set(config.replace(".yml", "-prod.properties"), override);
		}
		return inventory(files, plan("all", files));
	}
	for (const attr of [
		"",
		"(phase = TransactionPhase.AFTER_COMMIT)",
		"(fallbackExecution = true)",
	]) {
		const body = source.replace(
			"@TransactionalEventListener",
			`@TransactionalEventListener${attr}`,
		);
		const result = report(body, yaml);
		assert.deepEqual(result.blocked, []);
		assert.match(
			result.entries.join("\n"),
			/outside registry AFTER_COMMIT .*ConversationTurnWaits\$SlotsChanged/u,
		);
		for (const settings of [
			"",
			yaml.replace(trigger, "org.springframework.transaction.event.TransactionalEventListener"),
			yaml.replace("modulith:", "other:"),
			yaml.replace("spring:", "spring:\n  config:\n    activate:\n      on-profile: local"),
			`${yaml}spring.config.activate.on-profile: local\n`,
			`${yaml}---\n${yaml}`,
			`${yaml}spring: {}\n`,
			`${yaml}invalid: [`,
		]) {
			const { blocked } = report(body, settings);
			assert.match(blocked.join("\n"), /event_publication\.event_type/u, settings);
			assert.match(blocked.join("\n"), /event_publication\.listener_id/u, settings);
		}
		assert.ok(
			report(body, yaml, "spring.modulith.events.registryTriggerAnnotation=other").blocked.length,
		);
	}
	const registered = report(
		source.replace("@TransactionalEventListener", "@ApplicationModuleListener"),
		yaml,
	);
	assert.deepEqual(registered.blocked, []);
	assert.equal(registered.registry.changes.length, 2);
	for (const body of [
		source.replace(
			"org.springframework.transaction.event.TransactionalEventListener",
			"other.TransactionalEventListener",
		),
		source.replace("@TransactionalEventListener", "@TransactionalEventListener(phase = custom)"),
		source.replace(
			"@TransactionalEventListener",
			"@TransactionalEventListener(classes = SlotsChanged.class)",
		),
	]) {
		assert.ok(report(body, yaml).blocked.length);
	}
});

void test("each overload must prove its own original ID before and after the move", () => {
	const file = `${main}practices/review/ItemEventReviewListener.java`;
	const handler = `${typeName(file)}.on`;
	const contracts = ["ItemEventRecorded", "ItemSourceObserved"];
	const files = new Map<string, string>();
	const methods = contracts.map((name) => {
		const host = `${main}core/event/${name}.java`;
		files.set(host, `public record ${name}() {}`);
		return `@ApplicationModuleListener(id = "${handler}(${typeName(host)})", propagation = Propagation.NOT_SUPPORTED)
 public void on(${name} event) {}`;
	});
	const source = `package ${packageName(file)};
${contracts.map((name) => `import ${root}.core.event.${name};`).join("\n")}
class ItemEventReviewListener {
 ${methods.join("\n ")}
}`;
	files.set(file, source);
	const move = plan("all", files);
	const target = `${main}reviews/practices/review/ItemEventReviewListener.java`;
	assert.deepEqual([...move.paths], [[file, target]]);
	assert.deepEqual(inventory(files, move).blocked, []);
	assert.equal(move.names.edits.has(file), false);
	move.names.edits.set(file, new Map([[typeName(file), typeName(target)]]));
	assert.match(inventory(files, move).blocked.join("\n"), /listener rewrite/u);
	for (const changed of [
		`${source}\nclass Store { String job = "${handler}"; }`,
		source.replace("void on(ItemSourceObserved", "void other(ItemSourceObserved"),
		source.replace(".on(", ".other("),
		source.replace("id =", "condition ="),
		source.replaceAll("ItemSourceObserved", "ItemEventRecorded"),
		source.replace("id =", "id = prefix +"),
	]) {
		files.set(file, changed);
		assert.ok(inventory(files, plan("all", files)).blocked.length, changed);
	}
	const after = source.replace(packageName(file), packageName(target));
	files.delete(file);
	files.set(target, after);
	const again = plan("all", files);
	assert.equal(again.paths.size, 0);
	assert.deepEqual(inventory(files, again).blocked, []);
	assert.deepEqual(staleLiterals(files), []);
	for (const changed of [
		after.replace("void on(", "void other("),
		after.replace("id =", "condition ="),
		`${after}\nclass Store { String job = "${handler}"; }`,
	]) {
		files.set(target, changed);
		assert.ok(staleLiterals(files).length, changed);
		assert.ok(inventory(files, plan("all", files)).blocked.length, changed);
	}
});

void test("the nested ledger event needs its own migration even with a fixed listener ID", () => {
	const ledger = `${main}conversation/ConversationLedgerEvents.java`;
	const file = `${main}agent/conversation/turn/ConversationTurnCompletion.java`;
	const eventType = `${typeName(ledger)}$AttemptTakenBack`;
	const id = `${typeName(file)}.billTakenBack(${eventType})`;
	const source = `package ${packageName(file)};
import ${typeName(ledger)}.AttemptTakenBack;
class ConversationTurnCompletion {
 @ApplicationModuleListener(
   id =
     "${id}")
 void billTakenBack(AttemptTakenBack event) {}
}`;
	const files = new Map([
		[ledger, "class ConversationLedgerEvents { record AttemptTakenBack() {} }"],
		[file, source],
	]);
	const move = plan("all", files);
	assert.ok(move.paths.has(ledger));
	const report = inventory(files, move);
	assert.deepEqual(report.blocked, []);
	assert.deepEqual(report.registry.changes, [
		`event_type\t${eventType}\t${root}.mentor.conversation.ConversationLedgerEvents$AttemptTakenBack`,
	]);
	assert.ok(report.registry.change?.xml.includes(`NOT IN ('${id}')`) === true);
	assert.ok(report.entries.includes(`event_publication.listener_id ${id} in ${file}`));
	files.set(file, source.replace("$AttemptTakenBack", ".AttemptTakenBack"));
	assert.match(inventory(files, move).blocked.join("\n"), /event_publication\.listener_id/u);
});

void test("both MCP request keys keep their exact values across the split", () => {
	for (const [name, declaration, key] of [
		["McpCallGrant", "public static final String ATTRIBUTE", `${root}.core.auth.mcp.McpCallGrant`],
		[
			"McpGrantGuard",
			"private static final String CHALLENGE",
			`${root}.core.auth.mcp.McpGrantGuard.challenge`,
		],
	] as const) {
		const file = `${auth}mcp/${name}.java`;
		const source = `class ${name} { ${declaration} = "${key}"; }`;
		const to = plan("pilot", new Map([[file, source]])).paths.get(file) ?? file;
		for (const path of [file, to]) {
			const report = (body: string) => inspect(new Map([[path, body]]));
			assert.deepEqual(report(source).blocked, []);
			assert.ok(report(source).entries.includes(`MCP request attribute ${key} in ${path}`));
			for (const changed of [
				source.replace(key, "changed"),
				source.replace(`"${key}"`, `${name}.class.getName()`),
				`${source}\nclass Store { String job = "${key}"; }`,
			]) {
				assert.ok(report(changed).blocked.length, changed);
			}
		}
	}
});

void test("only a covered event_type comparison can follow ActivityFact in the privacy query", () => {
	const file = `${main}activity/adapter/ActivityPersonDataCatalog.java`;
	const eventFile = `${main}activity/ActivityFact.java`;
	const listenerFile = `${main}activity/ActivityFactDelivery.java`;
	const source = `import ${typeName(eventFile)};
new JdbcPersonDataStore(jdbc, mapper, "activity_publication", "event_publication", "t.event_type='" + ActivityFact.class.getName() + "' AND (" + """
t.serialized_event::jsonb
""");`;
	const files = new Map([
		[file, source],
		[eventFile, "record ActivityFact() {}"],
		[
			listenerFile,
			"class ActivityFactDelivery { @ApplicationModuleListener void on(ActivityFact fact) {} }",
		],
	]);
	const report = () => inventory(files, plan("all", files));
	assert.deepEqual(report().blocked, []);
	assert.ok(
		report().registry.changes.some((row) => row.startsWith(`event_type\t${typeName(eventFile)}\t`)),
	);
	for (const body of [
		source.replace("event_type", "job_class"),
		source.replace("event_publication", "other"),
		`${source}\nnode.put("job", ActivityFact.class.getName());`,
	]) {
		files.set(file, body);
		assert.ok(report().blocked.length, body);
	}
	files.set(file, source);
	files.delete(listenerFile);
	assert.ok(report().blocked.length);
});
