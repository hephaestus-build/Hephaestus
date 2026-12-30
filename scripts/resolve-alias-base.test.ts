import assert from "node:assert/strict";
import { test } from "node:test";

import { resolveAliasBase, type BaseChain } from "./resolve-alias-base.ts";

const sha = (letter: string): string => letter.repeat(40);
const main = sha("a");
const layers = { [sha("c")]: sha("b"), [sha("b")]: main };
const never = (what: string) => async (): Promise<never> => {
	throw new Error(`${what} must not be consulted`);
};

const chain = (
	bases: Readonly<Record<string, string>>,
	published: readonly string[],
): BaseChain => ({
	compare: async (base) => (published.includes(base) ? "ahead" : "diverged"),
	baseOf: async (commit) => bases[commit],
});

await test("a pull request based on the default branch aliases from its own base", async () => {
	assert.equal(
		await resolveAliasBase(
			main,
			"main",
			{
				compare: async () => "identical",
				baseOf: never("the base chain"),
			},
			[],
		),
		main,
	);
});

await test("a layer of a stack aliases from the nearest commit the default branch contains", async () => {
	assert.equal(await resolveAliasBase(sha("c"), "main", chain(layers, [main]), []), main);
	assert.equal(await resolveAliasBase(sha("b"), "main", chain(layers, [main]), []), main);
});

await test("a layer stops at the first published base, not at the default branch", async () => {
	assert.equal(
		await resolveAliasBase(sha("c"), "main", chain(layers, [sha("b"), main]), []),
		sha("b"),
	);
});

await test("a chain that reaches nothing published leaves the run every image to build", async () => {
	assert.equal(await resolveAliasBase(sha("c"), "main", chain(layers, []), []), undefined);
	assert.equal(
		await resolveAliasBase(sha("c"), "main", chain({ [sha("c")]: sha("c") }, []), []),
		undefined,
	);
});

await test("a pull request does not alias from a default-branch commit whose run has not published", async () => {
	const pending = { compare: async () => "identical", baseOf: never("the base chain") };
	// Right after a merge the newest commit is still being built: build every image instead.
	assert.equal(
		await resolveAliasBase(main, "main", { ...pending, published: async () => false }, []),
		undefined,
	);
	assert.equal(
		await resolveAliasBase(main, "main", { ...pending, published: async () => true }, []),
		main,
	);
	// A layer of a stack checks the commit it lands on.
	const checked: string[] = [];
	const published = async (commit: string) => {
		checked.push(commit);
		return false;
	};
	assert.equal(
		await resolveAliasBase(sha("c"), "main", { ...chain(layers, [main]), published }, []),
		undefined,
	);
	assert.deepEqual(checked, [main]);
});

const published = async () => true;
// The base predates a rename: it published `application-server` and `agent-pi`, not `server` and `runtime`.
const renamed = async () => ["application-server", "agent-pi", "postgres"];

await test("a base that published no image under a name this checkout builds leaves every image to build", async () => {
	const base = { compare: async () => "identical", baseOf: never("the base chain") };
	assert.equal(
		await resolveAliasBase(main, "main", { ...base, published, inventory: renamed }, [
			"server",
			"runtime",
			"postgres",
		]),
		undefined,
	);
	// An image added after the base is missing there too.
	assert.equal(
		await resolveAliasBase(
			main,
			"main",
			{ ...base, published, inventory: async () => ["server", "agent", "postgres"] },
			["server", "runtime", "postgres"],
		),
		undefined,
	);
	// The same names alias as before; an image the checkout dropped does not matter.
	assert.equal(
		await resolveAliasBase(
			main,
			"main",
			{ ...base, published, inventory: async () => ["webapp", "server", "runtime", "postgres"] },
			["server", "runtime", "postgres"],
		),
		main,
	);
});
