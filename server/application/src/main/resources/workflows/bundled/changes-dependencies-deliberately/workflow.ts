import {
	notRead,
	agent,
	judge,
	type Practice,
	result,
	type WorkLine,
	work,
	z,
} from "@hephaestus/workflow";

export const meta = {
	name: "Change dependencies deliberately",
	phases: [{ title: "Compare declarations and resolution files" }],
};

const lockNames: Record<string, readonly string[]> = {
	"package.json": [
		"package-lock.json",
		"npm-shrinkwrap.json",
		"pnpm-lock.yaml",
		"yarn.lock",
		"bun.lock",
		"bun.lockb",
	],
	"pyproject.toml": ["poetry.lock", "uv.lock", "pdm.lock", "Pipfile.lock"],
	Pipfile: ["Pipfile.lock"],
	"Cargo.toml": ["Cargo.lock"],
	Gemfile: ["Gemfile.lock"],
	"go.mod": ["go.sum"],
	"composer.json": ["composer.lock"],
	"pubspec.yaml": ["pubspec.lock"],
	"Package.swift": ["Package.resolved"],
	"build.gradle": ["gradle.lockfile"],
	"build.gradle.kts": ["gradle.lockfile"],
	"mix.exs": ["mix.lock"],
	"deno.json": ["deno.lock"],
	"deno.jsonc": ["deno.lock"],
};

const basename = (path: string) => path.split("/").at(-1) ?? path;

function ancestors(path: string) {
	const dirs = path.split("/").slice(0, -1);
	return ["", ...dirs.map((_, i) => `${dirs.slice(0, i + 1).join("/")}/`)].toReversed();
}

function changedEntries(lines: Iterable<WorkLine>) {
	return [...lines].flatMap((line) => {
		const match =
			/^\s*[\x22\x27]?(?<name>[\w@./-]+)[\x22\x27]?\s*(?::|=)\s*[\x22\x27](?<value>[^\x22\x27]+)[\x22\x27]/u.exec(
				line.text,
			);
		const { name, value } = match?.groups ?? {};
		return name !== undefined && value !== undefined
			? [{ name, value, evidence: line.evidence }]
			: [];
	});
}

export default async function review({ practice }: { practice: Practice }) {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const files = pr.change.files() ?? notRead("The change is unavailable.");
	const commits = await pr.commits();
	if (!commits) {
		notRead("The commit record is unavailable.");
	}
	const manifests = files.flatMap((file) => {
		const { path } = file;
		const names = lockNames[basename(path)];
		if (!names) {
			return [];
		}
		const scope = ancestors(path);
		const lockPaths = files
			.map((candidate) => candidate.path)
			.filter(
				(candidate) =>
					names.includes(basename(candidate)) &&
					(scope.includes(candidate.slice(0, -basename(candidate).length)) ||
						(names.includes("Package.resolved") && candidate.startsWith(scope[0] ?? ""))),
			);
		const added = changedEntries(file.addedLines.values());
		const removed = changedEntries(file.removedLines.values());
		const lockLines = lockPaths.flatMap((name) => {
			const lock = files.find((candidate) => candidate.path === name);
			return lock ? [...lock.addedLines.values(), ...lock.removedLines.values()] : [];
		});
		const entries = [...new Set([...added, ...removed].map(({ name }) => name))].map((name) => ({
			name,
			before: removed.filter((entry) => entry.name === name),
			after: added.filter((entry) => entry.name === name),
			lockLines: lockLines
				.filter((line) => line.text.split(/[\s\x22\x27=:,()[\]{}]+/u).includes(name))
				.map(({ evidence }) => evidence),
		}));
		return [{ path, lockPaths, entries }];
	});
	const knownLocks = new Set(Object.values(lockNames).flat());
	const changedLocks = files
		.map(({ path }) => path)
		.filter((path) => knownLocks.has(basename(path)));
	const facts = JSON.stringify({
		change,
		manifests,
		changedLocks,
		commits: commits.map(({ message, evidence }) => ({ message, evidence })),
	});
	return agent(
		`${judge(practice)}\nCompare declarations with the resolution entries for their project. Check the recorded reason for each notable edit.`,
		{
			phase: "Compare declarations and resolution files",
			data: z.json().parse(JSON.parse(facts)),
			schema: result,
		},
	);
}
