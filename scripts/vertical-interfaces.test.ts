import assert from "node:assert/strict";
import { test } from "node:test";

import { main, plan, root } from "./verticals/plan.ts";
import { externalNames } from "./verticals/references.ts";

const consumer = `${main}integration/core/package-info.java`;
const context = `${main}workspace/context/package-info.java`;
const files = new Map([
	[consumer, '@ApplicationModule(allowedDependencies = {"workspace::context", "workspace::spi"})'],
	[`${main}workspace/package-info.java`, "@ApplicationModule"],
	[context, '@NamedInterface("context")'],
	[`${main}workspace/context/WorkspaceContext.java`, "public record WorkspaceContext() {}"],
	[`${main}workspace/spi/package-info.java`, '@NamedInterface("spi")'],
	[`${main}workspace/spi/Reader.java`, "public interface Reader {}"],
]);

void test("a retained named interface stays on the implicit module while its sibling moves", () => {
	const result = plan("all", files);
	assert.deepEqual(result.names.blocked, []);
	assert.equal(result.paths.has(context), false);
	assert.deepEqual(
		[...(result.names.edits.get(consumer) ?? [])],
		[['"workspace::spi"', '"workspaces::spi"']],
	);
	assert.equal(result.names.edits.has(context), false);
	assert.equal(result.create.size, 0);
});

void test("a stale grant must still stop the move", () => {
	const missing = new Map(files);
	missing.delete(context);
	assert.match(plan("all", missing).names.blocked.join("\n"), /workspace::context/u);
});

void test("an incoming class cannot acquire the retained package's named interface", () => {
	const other = `${main}project/Foreign.java`;
	const result = externalNames(new Map([...files, [other, "class Foreign {}"]]), {
		root,
		paths: new Map([
			[other, `${main}workspace/context/Foreign.java`],
			[`${main}workspace/package-info.java`, `${main}workspaces/package-info.java`],
		]),
		types: new Map([[`${root}.project.Foreign`, `${root}.workspace.context.Foreign`]]),
		modules: new Map([["workspace", "workspaces"]]),
		unchanged: new Set(),
	});
	assert.match(result.blocked.join("\n"), /workspace::context/u);
});
