import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readdirSync, readFileSync } from "node:fs";
import { test } from "node:test";

import { BASELINE_DIRECTORY, DEBT_MARKER } from "./check-architecture-debt.ts";
import { debtBase } from "./lib/debt-ratchet.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";

const directory = `${BASELINE_DIRECTORY}/verticals`;

function store(source: string, owner: string) {
	const [marker, scope, ...edges] = source.trimEnd().split(/\r?\n/u);
	assert.equal(marker, DEBT_MARKER, owner);
	assert.ok(scope === "# scope: projected" || scope === "# scope: declared", owner);
	for (const edge of edges) {
		assert.ok(edge.startsWith(`${owner}.`), `Wrong store for ${edge}`);
		assert.match(edge, /^[\w.$]+ -> [\w.$]+$/u);
	}
	assert.deepEqual(edges, [...new Set(edges)].toSorted(), `Sort and deduplicate ${owner}`);
	return { scope, edges };
}

function checkStore(owner: string, source: string, base?: string) {
	const current = store(source, owner);
	if (base === undefined) {
		return;
	}
	const previous = store(base, owner);
	if (previous.scope === "# scope: declared") {
		assert.equal(current.scope, previous.scope, `Restore the ${owner} declaration`);
	}
	const known = new Set(previous.edges);
	assert.deepEqual(
		current.edges.filter((edge) => !known.has(edge)),
		[],
		`New ${owner} dependencies`,
	);
}

void test("declaring a projected owner permits cuts and keeps exact identities", () => {
	const initial = `${DEBT_MARKER}\n# scope: projected\nwork.A -> reviews.B$Nested\nwork.C -> reviews.D`;
	const declared = initial.replace("projected", "declared");
	checkStore("work", initial);
	checkStore("work", declared, initial);
	const reduced = declared.split("\n").slice(0, -1).join("\n");
	checkStore("work", reduced, initial);
	assert.throws(() => checkStore("work", declared, reduced), /New work/u);
	assert.throws(
		() => checkStore("work", declared.replace("$Nested", "$Sibling"), initial),
		/New work/u,
	);
	assert.throws(() => checkStore("work", `${declared} | reason`, initial));
	assert.throws(() => checkStore("work", initial, declared), /Restore/u);
	assert.throws(
		() => checkStore("work", declared.replace("work.A", "delivery.A"), initial),
		/Wrong store/u,
	);
	assert.throws(
		() => checkStore("work", `${declared}\nwork.C -> reviews.D`, initial),
		/deduplicate/u,
	);
});

function sourcePattern(path: string) {
	if (path.endsWith(".java")) {
		return RegExp.escape(path);
	}
	if (path.includes("*")) {
		const pattern = path
			.split("*")
			.map((part) => RegExp.escape(part))
			.join("[^.]*");
		return String.raw`${pattern}\.java`;
	}
	return String.raw`${RegExp.escape(path)}\..+\.java`;
}

function projection(source: string) {
	return source
		.trimEnd()
		.split(/\r?\n/u)
		.filter((line) => !line.startsWith("#"))
		.map((line) => {
			const [entry, reason = ""] = line.split(" | ", 2);
			const [owner, path] = entry?.split(" ") ?? [];
			assert.ok(owner !== undefined && owner !== "" && path !== undefined && path !== "", line);
			return {
				owner,
				path,
				reason: reason.trim(),
				matches: new RegExp(`^${sourcePattern(path)}$`, "u"),
			};
		});
}

function sharedLimit(source: string) {
	const header = /^# shared-files: (?<count>0|[1-9]\d*)(?: \| (?<reason>.+))?$/u.exec(
		source.split("\n", 1)[0] ?? "",
	);
	assert.ok(header?.groups, "Declare the shared file count on the first line");
	return { count: Number(header.groups.count), reason: header.groups.reason?.trim() };
}

function checkSharedLimit(source: string, base: string) {
	const current = sharedLimit(source);
	const previous = sharedLimit(base);
	if (current.count > previous.count) {
		assert.ok(
			current.reason !== undefined && current.reason !== "" && current.reason !== previous.reason,
			"Explain the increase in shared files",
		);
	}
}

void test("the shared file count can grow only with a new reason", () => {
	const base = "# shared-files: 2 | Shared HTTP configuration";
	checkSharedLimit("# shared-files: 1", base);
	checkSharedLimit("# shared-files: 3 | New transport", base);
	assert.throws(() => checkSharedLimit("# shared-files: 3", base), /Explain/u);
	assert.throws(() => checkSharedLimit(base.replace("2", "3"), base), /Explain/u);
	assert.throws(() => checkSharedLimit("- core", base), /Declare/u);
});

// A deletion or a reorder can change the first match without adding a rule.
function checkProjection(source: string, base: string, files: readonly string[]) {
	const current = projection(source);
	const previous = projection(base);
	const prior = new Map(previous.map((rule) => [rule.path, rule]));
	for (const rule of current) {
		const old = prior.get(rule.path);
		if ((old || rule.owner === "-") && old?.owner !== rule.owner) {
			assert.ok(
				rule.reason && rule.reason !== old?.reason,
				`Explain the owner of ${rule.path} with | reason`,
			);
		}
	}
	for (const file of files) {
		const old = previous.find((rule) => rule.matches.test(file));
		const next = current.find((rule) => rule.matches.test(file));
		if (old && next && old.owner !== next.owner) {
			assert.ok(
				next.reason && next.reason !== prior.get(next.path)?.reason,
				`Explain ${file} moving from ${old.owner} to ${next.owner} on ${next.path} with | reason`,
			);
		}
	}
}

void test("shared rules and changes of effective owner require a new reason", () => {
	const files = ["agent.jobs.Run.java"];
	const base = "reviews agent.jobs.Run*\nmentor agent | Old decision.";
	checkProjection(base, base, files);
	checkProjection("mentor agent", base, []);
	assert.throws(() => checkProjection("- core", base, files), /Explain/u);
	assert.throws(() => checkProjection("- core |  ", base, files), /Explain/u);
	assert.throws(
		() => checkProjection(base.replace("reviews", "operations"), base, files),
		/Explain/u,
	);
	assert.throws(() => checkProjection("mentor agent | Old decision.", base, files), /Explain/u);
	assert.throws(() => checkProjection(`- agent.jobs.Run.java\n${base}`, base, files), /Explain/u);
	assert.throws(
		() => checkProjection(`operations agent.jobs.Run.java\n${base}`, base, files),
		/Explain/u,
	);
	assert.throws(
		() => checkProjection(base.split("\n").toReversed().join("\n"), base, files),
		/Explain/u,
	);
	checkProjection(`- agent.jobs.Run.java | Shared entry point.\n${base}`, base, files);
	checkProjection("mentor agent | Mentor now owns the job.", base, files);
});

const git = (...args: string[]) =>
	execFileSync("git", args, { encoding: "utf8", env: environmentWithoutGitRepository() });

void test("every vertical store can only lose edges after the initial inventory", () => {
	const revision = debtBase(directory, process.cwd());
	const previous = git("ls-tree", "-r", "--name-only", revision, "--", directory).trim();
	const files = readdirSync(directory).toSorted();
	assert.equal(files.length, 12);
	if (previous !== "") {
		assert.deepEqual(
			files.map((file) => `${directory}/${file}`),
			previous.split("\n"),
		);
		const path = `${BASELINE_DIRECTORY}/vertical-projection.txt`;
		const base = git("show", `${revision}:${path}`);
		const current = readFileSync(path, "utf8");
		if (current !== base) {
			checkSharedLimit(current, base);
			const sources = readdirSync("server/application/src/main/java/de/tum/cit/aet/hephaestus", {
				encoding: "utf8",
				recursive: true,
			})
				.filter((name) => name.endsWith(".java") && !name.endsWith("package-info.java"))
				.map((name) => name.replaceAll(/[\\/]/gu, "."));
			assert.ok(sources.length > 0, "No production sources to check against the projection");
			checkProjection(current, base, sources);
		}
	}
	for (const file of files) {
		const path = `${directory}/${file}`;
		const base = previous === "" ? undefined : git("show", `${revision}:${path}`);
		checkStore(file.replace(/\.txt$/u, ""), readFileSync(path, "utf8"), base);
	}
});
