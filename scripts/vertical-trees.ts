import { execFileSync } from "node:child_process";
import {
	globSync,
	lstatSync,
	mkdirSync,
	mkdtempSync,
	readFileSync,
	rmSync,
	writeFileSync,
} from "node:fs";
import path from "node:path";

import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";
import { application, frozenRoot, repositoryPath, type Sources } from "./verticals/paths.ts";
import { isStore } from "./verticals/store.ts";

export function git(...args: string[]) {
	return execFileSync("git", args, {
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
		env: environmentWithoutGitRepository(),
	}).trimEnd();
}
export function revision(ref: string, kind: "commit" | "tree" = "commit") {
	return git("rev-parse", "--verify", "--end-of-options", `${ref}^{${kind}}`);
}
export function clean(head: string) {
	if (revision("HEAD") !== head || git("status", "--porcelain", "--untracked-files=all")) {
		throw new Error("Expected an unchanged, clean checkout");
	}
}

const javaDirs = [
	`${application}src/main/java`,
	`${application}src/test/java`,
	frozenRoot.slice(0, -1),
];

// Read immutable, byte-counted Git blobs, including the old names of files
// that the move has already removed from the working tree.
export function snapshot(ref: string, cwd = process.cwd()) {
	const rows = git("-C", cwd, "ls-tree", "-rz", ref).split("\0").filter(Boolean);
	const inputs = rows.map((row) => {
		const match = /^(?<mode>\d+) blob (?<hash>[0-9a-f]+)\t(?<file>.+)$/u.exec(row)?.groups;
		if (match?.file === undefined || match.hash === undefined) {
			throw new Error(`Unexpected tree entry ${row}`);
		}
		const { file } = match;
		if (isStore(file) && match.mode !== "100644") {
			throw new Error(`Unexpected store entry ${row}`);
		}
		if (
			javaDirs.some((dir) => file.startsWith(`${dir}/`)) &&
			(!file.endsWith(".java") || match.mode !== "100644")
		) {
			throw new Error(`Unexpected Java entry ${row}`);
		}
		return { file, hash: match.hash };
	});
	if (!inputs.some((entry) => javaDirs.some((dir) => entry.file.startsWith(`${dir}/`)))) {
		throw new Error(`No Java sources at ${ref}`);
	}
	const data = execFileSync("git", ["cat-file", "--batch"], {
		cwd,
		env: environmentWithoutGitRepository(),
		input: inputs.map((entry) => `${entry.hash}\n`).join(""),
		maxBuffer: CAPTURE_LIMIT_BYTES,
	});
	let start = 0;
	const files = new Map<string, string>();
	for (const { file, hash } of inputs) {
		const end = data.indexOf(10, start);
		const header = data.toString("utf8", start, end);
		const size = Number(header.split(" ")[2]);
		if (
			!header.startsWith(`${hash} blob `) ||
			!Number.isSafeInteger(size) ||
			end + size + 1 >= data.length
		) {
			throw new Error(`Cannot read ${file}`);
		}
		const blob = data.subarray(end + 1, end + size + 1);
		start = end + size + 2;
		const java = javaDirs.some((dir) => file.startsWith(`${dir}/`));
		if (!java && blob.includes(0)) {
			continue;
		}
		const source = blob.toString("utf8");
		// Golden prompts and static-analysis examples are data, outside both source trees.
		if (!java && file.endsWith(".java")) {
			if (/de\.tum\.cit\.aet\.hephaestus\.|de\/tum\/cit\/aet\/hephaestus\//u.test(source)) {
				throw new Error(`Review Java reference outside the application: ${file}`);
			}
			continue;
		}
		files.set(file, source);
	}
	return files;
}

export function workingTree(base: string, before: Sources, external: string[]) {
	const files = new Map([...before].filter(([file]) => !file.endsWith(".java")));
	for (const file of external) {
		if (!lstatSync(file).isFile()) {
			throw new Error(`Invalid external file ${file}`);
		}
		files.set(file, readFileSync(file, "utf8"));
	}
	for (const dir of javaDirs) {
		for (const entry of globSync(`${dir}/**/*`, { withFileTypes: true })) {
			if (entry.isDirectory()) {
				continue;
			}
			const file = pathFromRoot(entry.parentPath, entry.name);
			if (!entry.isFile() || !file.endsWith(".java")) {
				throw new Error(`Unexpected Java entry ${file}`);
			}
			files.set(file, readFileSync(file, "utf8"));
		}
	}
	const outside = [
		"--",
		".",
		...javaDirs.map((dir) => `:(exclude)${dir}/**`),
		...external.map((file) => `:(exclude,literal)${file}`),
	];
	const other = git("diff", "--no-ext-diff", "--no-textconv", "--binary", base, ...outside);
	const untracked = git("ls-files", "--others", "--exclude-standard", ...outside);
	const modes = git("diff", "--summary", "--no-renames", base, "--", ...javaDirs, ...external)
		.split("\n")
		.filter((line) => /mode change|create mode (?!100644)/u.test(line));
	return { files, other: [other, untracked, ...modes].filter(Boolean) };
}

function pathFromRoot(parent: string, name: string) {
	return repositoryPath(path.relative(process.cwd(), path.join(parent, name)));
}

export function writeChanges(
	dir: string,
	before: Sources,
	after: Sources,
	external: string[] = [],
) {
	for (const [file, body] of after) {
		if ((!file.endsWith(".java") && !external.includes(file)) || before.get(file) === body) {
			continue;
		}
		const target = path.join(dir, file);
		mkdirSync(path.dirname(target), { recursive: true });
		writeFileSync(target, body, { flag: before.has(file) ? "w" : "wx" });
	}
	for (const file of before.keys()) {
		if (!after.has(file) && file.endsWith(".java")) {
			rmSync(path.join(dir, file));
		}
	}
}

// Store the result as a tree, not a commit. The branch's non-Java files and
// modes come from its own revision. The caller's index never enters the replay.
export function movedTree(
	ref: string,
	files: Sources,
	external: string[],
	repository = process.cwd(),
) {
	mkdirSync(".context", { recursive: true });
	const cwd = mkdtempSync(path.resolve(".context", "rebase-"));
	const env = {
		...environmentWithoutGitRepository(),
		GIT_DIR: git("-C", repository, "rev-parse", "--absolute-git-dir"),
		GIT_WORK_TREE: cwd,
		GIT_INDEX_FILE: path.join(cwd, "index"),
	};
	function index(...args: string[]) {
		return execFileSync("git", args, {
			cwd,
			env,
			encoding: "utf8",
			maxBuffer: CAPTURE_LIMIT_BYTES,
		}).trim();
	}
	try {
		index("read-tree", ref);
		writeChanges(cwd, new Map(), files, external);
		// Git refuses a pathspec that matches nothing, and only newer revisions have the frozen migrations.
		const dirs = javaDirs.filter((dir) =>
			[...files.keys()].some((file) => file.startsWith(`${dir}/`)),
		);
		index("add", "-A", "--", ...dirs, ...external);
		return index("write-tree");
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
}

export function applyTree(tree: string, stage: boolean) {
	const patch = execFileSync(
		"git",
		["diff", "--binary", "--no-ext-diff", "--no-textconv", "--no-renames", "HEAD", tree],
		{ maxBuffer: CAPTURE_LIMIT_BYTES, env: environmentWithoutGitRepository() },
	);
	if (patch.length > 0) {
		execFileSync("git", ["apply", ...(stage ? ["--index"] : [])], {
			input: patch,
			env: environmentWithoutGitRepository(),
		});
	}
}
