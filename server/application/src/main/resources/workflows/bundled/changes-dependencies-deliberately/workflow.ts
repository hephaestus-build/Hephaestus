import {
	agent,
	judge,
	parallel,
	result,
	work,
	z,
	type Person,
	type Practice,
	type Workflow,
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

async function check(practice: Practice, person: Person | null) {
	const pr = work.as("scm.pull_request");
	const parts = await work.parts({ sources: ["scm.pull-request.diff"] });
	const paths = parts.flatMap((part) => part.paths);
	const manifests = paths.flatMap((path) => {
		const names = lockNames[basename(path)];
		if (names === undefined) {
			return [];
		}
		const directory = path.slice(0, -basename(path).length);
		const lockPaths = paths.filter((candidate) => {
			const lockDirectory = candidate.slice(0, -basename(candidate).length);
			return (
				names.includes(basename(candidate)) &&
				(directory.startsWith(lockDirectory) ||
					(names.includes("Package.resolved") && candidate.startsWith(directory)))
			);
		});
		return [{ path, lockPaths }];
	});
	const knownLocks = new Set(Object.values(lockNames).flat());
	const changedLocks = paths.filter((path) => knownLocks.has(basename(path)));
	const commits = await pr.commits();
	const facts = JSON.stringify({ change: pr.record, manifests, changedLocks, commits });
	return agent(
		`${judge(practice, person)}
Read the changed manifests and resolution files. Compare declarations with resolution entries for the same project and check the recorded reason for each notable dependency edit.`,
		{
			data: z.json().parse(JSON.parse(facts)),
			label: person?.name,
			schema: result,
		},
	);
}

export default (async ({ practices }) => {
	const answers = await parallel(
		practices.flatMap((practice) =>
			(practice.people.length === 0 ? [null] : practice.people).map((person) => async () => ({
				...(await check(practice, person)),
				practice: practice.key,
				person: person?.id ?? null,
			})),
		),
	);
	return answers.filter((answer) => answer !== null);
}) satisfies Workflow;
