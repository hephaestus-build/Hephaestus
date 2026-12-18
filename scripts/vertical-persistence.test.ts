import assert from "node:assert/strict";
import { test } from "node:test";

import { inventory } from "./verticals/persistence.ts";
import { main, plan, root } from "./verticals/plan.ts";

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

void test("a pinned listener cannot make a moved event readable", () => {
	const files = new Map([
		[
			`${auth}Consumer.java`,
			`package ${root}.core.auth;
class Consumer {
 @ApplicationModuleListener(id = "${root}.core.auth.Consumer.on(${root}.core.auth.Requested)")
 void on(Requested event) {}
}`,
		],
		[`${auth}Requested.java`, "record Requested() {}"],
	]);
	assert.ok(inspect(files).blocked.some((line) => line.includes("event_publication.event_type")));
});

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
