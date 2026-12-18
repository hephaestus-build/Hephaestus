import assert from "node:assert/strict";
import { test } from "node:test";

import { inventory } from "./verticals/persistence.ts";
import {
	main,
	packageName,
	plan,
	root,
	type Sources,
	testRoot,
	typeName,
} from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";
import { externalNames } from "./verticals/references.ts";

function check(files: Sources) {
	const move = plan("all", files);
	return { move, ...inventory(files, move) };
}

void test("the split tool lookup passes the exact projected name at every call and the proof requires it", () => {
	const file = `${testRoot}project/mcp/McpTeamProjectToolIntegrationTest.java`;
	const pkg = `${root}.practices.mcp`;
	const source = `package ${packageName(file)};
class Lookup {
 void check() { tool("SetTeamReviewSetupTool"); tool("RemoveTeamReviewSetupTool"); }
 private static Class<?> tool(String simpleName) {
  try { return Class.forName("${pkg}." + simpleName); } catch (Exception e) { throw new AssertionError(e); }
 }
}`;
	const files = new Map([[file, source]]);
	for (const tool of ["SetTeamReviewSetupTool", "RemoveTeamReviewSetupTool"]) {
		files.set(`${main}practices/mcp/${tool}.java`, `package ${pkg};\nclass ${tool} {}`);
	}
	const { move, blocked } = check(files);
	assert.deepEqual(blocked, []);
	const after = new Map(move.create);
	for (const [path, body] of files) {
		const target = move.paths.get(path) ?? path;
		after.set(
			target,
			body
				.replace(packageName(path), packageName(target))
				.replace('tool("Set', `tool("${root}.workspaces.practices.mcp.Set`)
				.replace('tool("Remove', `tool("${pkg}.Remove`)
				.replace(`"${pkg}." + simpleName`, "simpleName"),
		);
	}
	const result = prove(files, after, move);
	assert.ok(result.ok, result.remainder.join("\n"));
	const target = move.paths.get(file) ?? file;
	after.set(target, (after.get(target) ?? "").replace(".workspaces.practices.", ".practices."));
	assert.equal(prove(files, after, move).ok, false);
	for (const extra of [
		'tool("MissingTool");',
		"tool(dynamic);",
		"tool /* dynamic */ (name);",
		'other.tool("SetTeamReviewSetupTool");',
		`store("${pkg}.");`,
		"this::tool;",
		"tool(name + suffix);",
	]) {
		files.set(file, source.replace("void check() {", `void check() { ${extra}`));
		assert.ok(check(files).blocked.length, extra);
	}
});

void test("only the class consumers in tests follow the exact type and retain any method selector", () => {
	const proxy = `${main}agent/proxy/LlmProxySecurityConfig.java`;
	const old = typeName(proxy);
	const rows = [
		[
			"agent/sandbox/claim/ComposeRunGateway",
			`classNamed("${old}"); private static Class<?> classNamed(String name) { try { return Class.forName(name); } }`,
		],
		[
			"core/runtime/RuntimeRoleContextIntegrationTest",
			`private static final List<String> LISTENERS = List.of("${old}"); for (String type : LISTENERS) { ClassUtils.forName(type, loader); }`,
		],
		[
			"practices/feedback/ReviewToDeliveryContractIntegrationTest",
			`var logs = new LogCapture("${old}"); jsonb.put("a", value);`,
		],
		[
			"workspace/WorkspaceScopedControllerComplianceTest",
			`private static final Set<String> WORKSPACE_INDEPENDENT_ANSWERS = Set.of("${old}#get"); String handler = type.getName() + "#" + method.getName();`,
		],
		[
			"testconfig/PinnedParksTest",
			`assertThat(PinnedParks.shortLibraryInitializationWait("Waited for initialization of ${old} by" + " another thread", Duration.ofMillis(25))).isFalse();`,
		],
	] as const;
	for (const [path, body] of rows) {
		const file = `${testRoot}${path}.java`;
		const files = new Map([
			[proxy, ""],
			[file, body],
		]);
		const { blocked, move } = check(files);
		assert.deepEqual(blocked, [], path);
		const changes = move.names.edits.get(file);
		assert.ok(changes);
		let result: string = body;
		for (const [from, to] of changes) {
			result = result.replaceAll(from, to);
		}
		assert.equal(result, body.replace(old, `${root}.aimodels.agent.proxy.LlmProxySecurityConfig`));
		files.set(file, `${body}\nstore("${old}");`);
		assert.ok(check(files).blocked.length, path);
	}
});

void test("JUnit's source constant follows the declaring class only", () => {
	const file = `${testRoot}agent/practice/live/CriteriaCaseSelection.java`;
	const selector = `"${typeName(file)}#criteriaCases"`;
	const body = `static final String SOURCE = ${selector}; static Stream<Arguments> criteriaCases() throws IOException {}`;
	const files = new Map([[file, body]]);
	const { move, blocked } = check(files);
	assert.deepEqual(blocked, []);
	assert.equal(
		move.names.edits.get(file)?.get(selector),
		selector.replace(".agent.", ".agentruns."),
	);
	files.set(file, body.replace("SOURCE", "JOB"));
	assert.ok(check(files).blocked.length);
});

void test("the role notice fixture and publication migration track the event together", () => {
	const event = `${main}notification/RoleChangeEmailRequested.java`;
	const file = `${testRoot}notification/RoleChangeEmailIntegrationTest.java`;
	const source = `jdbc.update("""
 INSERT INTO event_publication(id,publication_date,listener_id,serialized_event,event_type)
 VALUES (?,now(),'role-notice-test',?,'${typeName(event)}')
 """, entry.getKey(), mapper.writeValueAsString(new RoleChangeEmailRequested(change, entry.getValue())));`;
	const files = new Map([
		[event, ""],
		[file, source],
		[
			`${main}notification/Listener.java`,
			"class Listener { @ApplicationModuleListener void on(RoleChangeEmailRequested event) {} }",
		],
	]);
	// Deliberately move the event in this fixture, even if the mapping pins it.
	const move = plan("pilot", files);
	const destination = `${main}delivery/notification/RoleChangeEmailRequested.java`;
	move.paths.set(event, destination);
	move.types.set(typeName(event), typeName(destination));
	function report() {
		move.names = externalNames(files, { ...move, root, unchanged: new Set() });
		return inventory(files, move);
	}
	assert.ok(
		report().registry.changes.includes(`event_type\t${typeName(event)}\t${typeName(destination)}`),
	);
	assert.equal(
		move.names.edits.get(file)?.get(typeName(event)),
		`${root}.delivery.notification.RoleChangeEmailRequested`,
	);
	files.set(file, source.replace("new RoleChangeEmailRequested", "new Other"));
	assert.ok(report().blocked.some((line) => line.includes(file)));
});

void test("the two JPQL enum fragments follow their type and reject new uses as data", () => {
	for (const [file, symbol, declaration, usage, key] of [
		[
			"activity/overview/ActivityQueryRepository",
			"activity/ActivityEventType",
			'String EVENT = "TYPE.";',
			'String WORK_PAGE = " COUNT(*) FILTER (WHERE grouped.eventType = " + EVENT + "ISSUE_CREATED) AS issuesOpened,"; @Query(CANDIDATES + WORK_PAGE + PAGE_END)',
			"EVENT",
		],
		[
			"practices/review/TeamAudience",
			"practices/spi/ReviewAudience",
			'private static final String TEAM = "TYPE.TEAM";',
			'public static final String JPQL_RESULT = " AND team_audience_review.audience = " + TEAM + ")";',
			"TEAM",
		],
	] as const) {
		const type = `${main}${symbol}.java`;
		const path = `${main}${file}.java`;
		const body = `${declaration.replace("TYPE", typeName(type))}\n${usage}`;
		const files = new Map([
			[type, ""],
			[path, body],
		]);
		const { move, blocked } = check(files);
		assert.deepEqual(blocked, []);
		const literal = body.split('"')[1] ?? "";
		assert.equal(
			move.names.edits.get(path)?.get(`"${literal}"`),
			`"${literal.replace(typeName(type), move.types.get(typeName(type)) ?? "")}"`,
		);
		for (const changed of [
			body.replace(key, "OTHER"),
			`${body}\nwriter.put("job", ${key});`,
			body.replace(usage, ""),
			body.replace(/WORK_PAGE|JPQL_RESULT/u, "STORED_VALUE"),
		]) {
			files.set(path, changed);
			assert.ok(check(files).blocked.length, changed);
		}
	}
});

void test("class names in request attributes must stay confined to the same request", () => {
	const config = `${main}agent/proxy/ModelEgressConfig.java`;
	const proxy = `${main}agent/proxy/LlmProxyService.java`;
	const reader = `${main}practices/review/TeamContentReader.java`;
	const files = new Map([
		[
			config,
			`static final String PROXY_CALL = ModelEgressConfig.class.getName() + ".proxyCall";
if (request.attribute(PROXY_CALL).orElse(null) == PROXY_MARK || other) return;`,
		],
		[proxy, ".attribute(ModelEgressConfig.PROXY_CALL, ModelEgressConfig.PROXY_MARK)"],
		[
			reader,
			`var request = RequestContextHolder.getRequestAttributes();
String key = TeamContentReader.class.getName() + "." + workspaceId + "." + reader.orElseThrow();
if (request.getAttribute(key, RequestAttributes.SCOPE_REQUEST) instanceof TeamContent cached) return cached;
request.setAttribute(key, content, RequestAttributes.SCOPE_REQUEST);`,
		],
	]);
	assert.deepEqual(check(files).blocked, []);
	for (const [file, change] of [
		[reader, "write(key);"],
		[reader, "write(TeamContentReader.class.getName());"],
		[proxy, "write(ModelEgressConfig.PROXY_CALL);"],
		[config, "write(ModelEgressConfig.class.getName());"],
	] as const) {
		const extra = new Map([...files, [file, `${files.get(file) ?? ""}\n${change}`] as const]);
		assert.ok(check(extra).blocked.length, change);
	}
	files.set(reader, (files.get(reader) ?? "").replace("SCOPE_REQUEST", "SCOPE_SESSION"));
	assert.ok(check(files).blocked.length);
});
