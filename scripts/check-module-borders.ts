/**
 * The uses across the borders of the ten modules can only fall. `ModuleBordersArchTest` compares the lists with the code,
 * and this gate compares them with the commit where the branch left main.
 */
import { execFileSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import path from "node:path";

import { debtBase } from "./lib/debt-ratchet.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";
import { BASELINE_DIRECTORY, storeEntry } from "./verticals/store.ts";

const BORDERS = `${BASELINE_DIRECTORY}/borders`;
const MAP = `${BASELINE_DIRECTORY}/target-modules.tsv`;

/** The value of each name in the map: the state of a module, or the module of a package. */
function map(source: string) {
	return new Map(
		source
			.split(/\r?\n/u)
			.filter((line) => line !== "" && !line.startsWith("#"))
			.map((line) => {
				const [name = "", value = ""] = line.split("\t");
				return [name, value] as const;
			}),
	);
}

/** The module of a package or class: the value of the nearest name that has a line. */
function moduleOf(modules: ReadonlyMap<string, string>, name: string) {
	let nearest = name;
	while (!modules.has(nearest) && nearest.includes(".")) {
		nearest = nearest.slice(0, nearest.lastIndexOf("."));
	}
	return modules.get(nearest);
}

/** The uses of each other module in the list of one module, separately for classes and for each kind of use of a table. */
function sums(source: string) {
	const result = new Map<string, number>();
	for (const line of source.split(/\r?\n/u)) {
		const entry = storeEntry(line);
		if (entry) {
			const [other = "", , kind] = entry.key.split(" ");
			const uses = kind === undefined ? other : `${other} (${kind})`;
			result.set(uses, (result.get(uses) ?? 0) + entry.count);
		}
	}
	return result;
}

export interface Side {
	readonly map: string;
	/** The list of each module that has one. */
	readonly lists: ReadonlyMap<string, string>;
}

export function borderProblems(now: Side, base: Side): string[] {
	const modules = map(now.map);
	const before = map(base.map);
	const problems = [...before]
		.filter(([name, state]) => state === "closed" && modules.get(name) !== "closed")
		.map(([name]) => `${name} is closed and cannot open again.`);
	// A new or changed line can give code to another module. Uses that were inside one module then cross a border, and
	// each of them has the module that received the code on one side. A deleted line counts as nothing received, because
	// the class is mostly gone.
	const received = new Set(
		[...modules]
			.filter(([name, module]) => moduleOf(before, name) !== module)
			.map(([, module]) => module.toLowerCase()),
	);
	// The change that first counts the uses of tables lists the ones that exist, as the change that closes a module does.
	const countsTables = [...base.lists.values()].some((source) =>
		[...sums(source).keys()].some((uses) => uses.includes(" ")),
	);
	for (const [file, source] of now.lists) {
		const previous = sums(base.lists.get(file) ?? "");
		if (received.has(path.parse(file).name)) {
			continue;
		}
		for (const [uses, count] of sums(source)) {
			const [other = "", kind] = uses.split(" ");
			if (received.has(other.toLowerCase()) || (kind !== undefined && !countsTables)) {
				continue;
			}
			const permitted = previous.get(uses) ?? 0;
			// A closed module refuses its classes and reads of its tables. A write and a key are refused before it closes.
			const closes =
				(kind === undefined || kind.endsWith("reads)")) &&
				modules.get(other) === "closed" &&
				before.get(other) !== "closed";
			if (count > permitted && !closes) {
				problems.push(
					`${file}: the uses of ${uses} grew from ${String(permitted)} to ${String(count)}. Do not add a line. Use a contract of a lower module, or declare an interface that the higher module implements.`,
				);
			}
		}
	}
	return problems;
}

if (import.meta.main) {
	const cwd = process.cwd();
	const revision = debtBase(BORDERS, cwd);
	const git = (...args: string[]) =>
		execFileSync("git", args, {
			cwd,
			encoding: "utf8",
			env: environmentWithoutGitRepository(),
			maxBuffer: CAPTURE_LIMIT_BYTES,
		});
	const files = git("ls-tree", "-r", "--name-only", revision, "--", BORDERS, MAP).split("\n");
	// The change that adds the map has nothing to compare it with.
	if (files.includes(MAP)) {
		const lists = (names: readonly string[], read: (file: string) => string) =>
			new Map(names.map((name) => [name, read(`${BORDERS}/${name}`)]));
		const show = (file: string) => git("show", `${revision}:${file}`);
		const read = (file: string) => readFileSync(path.join(cwd, file), "utf8");
		const directory = path.join(cwd, BORDERS);
		const problems = borderProblems(
			{ map: read(MAP), lists: lists(existsSync(directory) ? readdirSync(directory) : [], read) },
			{
				map: show(MAP),
				lists: lists(
					files
						.filter((file) => file.startsWith(`${BORDERS}/`))
						.map((file) => file.slice(BORDERS.length + 1)),
					show,
				),
			},
		);
		if (problems.length > 0) {
			console.error(problems.join("\n"));
			process.exit(1);
		}
	}
	console.log("No module uses more of another one across a border.");
}
