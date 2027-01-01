import type { Workflow, Answer, Read, Meta } from "@hephaestus/workflow";

export const meta = {
	name: "Change dependencies deliberately",
	inputs: ["record", "change", "commits", "targets"],
	roles: { judge: { kind: "language", required: true } },
} satisfies Meta;

export default (async (kit) => {
	const scopes = ["record", "change", "commits"] as const;
	const evidence: Read[] = [];
	const missing: Read["receipt"]["omitted"][number][] = [];
	for (const scope of scopes) {
		let cursor: string | undefined;
		const seen = new Set<string>();
		for (;;) {
			const part = await kit.open({
				item: kit.pin.work,
				part: scope,
				...(cursor === undefined ? {} : { cursor }),
			});
			evidence.push(part);
			if (
				part.result.state === "opened" &&
				part.result.cursor === undefined &&
				part.result.gap === undefined &&
				part.receipt.matches === part.pages.length
			) {
				break;
			}
			cursor = part.receipt.cursor;
			if (
				part.receipt.matches > part.pages.length ||
				cursor === undefined ||
				seen.has(cursor) ||
				evidence.length >= 128
			) {
				missing.push(...part.receipt.omitted);
				break;
			}
			seen.add(cursor);
		}
	}
	return kit.each("targets", kit.targets, async (target): Promise<Answer> => {
		const [first, ...rest] = missing;
		if (first) {
			return { kind: "partial", missing: [first, ...rest] };
		}

		const paths = [
			...new Set(
				evidence
					.filter((r) => r.receipt.scope === "change")
					.flatMap((r) => r.pages.map((p) => p.path)),
			),
		];
		const manifests = paths.flatMap((path) => {
			const names = lockNames[basename(path)];
			if (!Array.isArray(names)) {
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
		const facts = { manifests, changedLocks };
		return kit.agent(
			"judge",
			`Compare each changed declaration with resolution entries for the same project. Check the recorded reason for each notable dependency edit.` +
				`\n${JSON.stringify(facts)}`,
			{
				label: meta.name,
				role: "judge",
				target,
				schema: kit.answer,
				evidence,
				tools: { allow: ["open", "search", "follow"] },
			},
		);
	});
}) satisfies Workflow;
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
