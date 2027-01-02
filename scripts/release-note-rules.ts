import { execFileSync } from "node:child_process";

import { installsFirstSchema } from "./lib/changelog.ts";
import { verifyRevert } from "./verify-revert.ts";

/** Image contents and the Chrome extension, without tests and in-tree documentation. */
const SHIPPED_PATHS = [
	"server",
	"webapp",
	"docker",
	"extension",
	":!**/*.md",
	":!server/application/src/test",
	":!webapp/src/test",
	// The test durations that split the integration and database jobs: test data, in no image.
	":!server/application/*-test-durations.json",
	":!webapp/e2e",
	":!extension/e2e",
	":!**/*.test.ts",
	":!**/*.test.tsx",
	":!**/*.stories.tsx",
];

/** A changeset file name from the branch name, such as `fix-installer-waits` for `fix/installer-waits`. */
function changesetName(cwd: string): string {
	let branch = "";
	try {
		branch = execFileSync("git", ["branch", "--show-current"], { cwd, encoding: "utf8" }).trim();
	} catch {
		// A detached HEAD has no branch name.
	}
	const name = branch
		.toLowerCase()
		.replaceAll(/[^a-z0-9]+/gu, "-")
		.replaceAll(/^-+|-+$/gu, "");
	return name === "" ? "my-change" : name;
}

const DOCS_URL = /https:\/\/docs\.hephaestus\.build\/[^\s)\]>"'`]*/gu;

const decisionOnMain =
	/https:\/\/github\.com\/(?:ls1intum|hephaestus-build)\/Hephaestus\/blob\/main\/(?<record>docs\/decisions\/\d{4}-[\w-]+\.md)\)/gu;
const pinnedDecision =
	/https:\/\/github\.com\/hephaestus-build\/Hephaestus\/blob\/(?<commit>[0-9a-f]{40})\/(?<record>docs\/decisions\/\d{4}-[\w-]+\.md)\)/gu;

/**
 * A release can update docs site URLs or pin a decision from main to the same file in Git history.
 * Released text is CHANGELOG.md, MIGRATION.md and the consumed changesets
 * under `.changeset/pre/` (`.changeset/README.md`). It never changes, but readers follow its links: the docs site's
 * upgrade page renders MIGRATION.md, and the stable release's notes repeat the consumed changesets.
 */
export function changeIsLinkOnly(before: string, after: string): boolean {
	const old = before.replaceAll(DOCS_URL, "<docs-url>").split("\n");
	const next = after.replaceAll(DOCS_URL, "<docs-url>").split("\n");
	return (
		old.length === next.length &&
		old.every((line, index) => {
			const changed = next[index];
			return (
				line === changed ||
				line.replaceAll(decisionOnMain, "<pin>/$<record>)") ===
					changed?.replaceAll(pinnedDecision, "<pin>/$<record>)")
			);
		})
	);
}

/** The Markdown files at the top of `.changeset/` that `@changesets/read` skips. */
const NOT_CHANGESETS = [
	/^README\.md$/iu,
	/^AGENTS\.md$/u,
	/^CLAUDE\.md$/u,
	/^GEMINI\.md$/u,
	/^\./u,
];

/** Whether Changesets reads this path as a pending changeset: a top-level `.changeset/*.md` that it does not skip. */
const isPendingChangeset = (file: string) => {
	const name = /^\.changeset\/(?<name>[^/]+\.md)$/u.exec(file)?.groups?.name;
	return name !== undefined && !NOT_CHANGESETS.some((pattern) => pattern.test(name));
};

/** The changesets that `base...HEAD` deletes. Only an unchanged move between pending names keeps a note. */
function removedChangesets(base: string, cwd: string): string[] {
	const moves = execFileSync(
		"git",
		[
			"diff",
			"--diff-filter=DR",
			"--find-renames=100%",
			"--name-status",
			"-z",
			`${base}...HEAD`,
			"--",
			".changeset/*.md",
		],
		{ cwd, encoding: "utf8", maxBuffer: 16 * 1024 * 1024 },
	).split("\0");
	const removed: string[] = [];
	let index = 0;
	while (index < moves.length - 1) {
		const status = moves[index] ?? "";
		const from = moves[index + 1] ?? "";
		const to = status.startsWith("R") ? (moves[index + 2] ?? "") : undefined;
		index += to === undefined ? 2 : 3;
		const keptUnchanged = to !== undefined && isPendingChangeset(from) && isPendingChangeset(to);
		if (!keptUnchanged && !from.endsWith("README.md")) {
			removed.push(from);
		}
	}
	return removed;
}

/** The pending changesets that `base...HEAD` adds, copies or renames into place. */
function arrivedChangesets(base: string, cwd: string): string[] {
	return execFileSync(
		"git",
		[
			"diff",
			"--diff-filter=ACR",
			"--find-renames",
			"--name-only",
			"-z",
			`${base}...HEAD`,
			"--",
			".changeset/*.md",
		],
		{ cwd, encoding: "utf8", maxBuffer: 16 * 1024 * 1024 },
	)
		.split("\0")
		.filter(isPendingChangeset);
}

/**
 * The names of the released changesets, as the paths that a pending one would have. In pre mode, versioning moves a
 * consumed changeset to `.changeset/pre/<name>.md` and replaces a released changeset of the same name there.
 */
function releasedNames(cwd: string): Set<string> {
	const released = execFileSync(
		"git",
		["ls-tree", "-r", "-z", "--name-only", "--full-tree", "HEAD", ".changeset/pre/"],
		{ cwd, encoding: "utf8", maxBuffer: 16 * 1024 * 1024 },
	).split("\0");
	return new Set(released.map((file) => file.replace(".changeset/pre/", ".changeset/")));
}

/**
 * Why a pull request's release notes break the rules that hold for every pull request, compared from
 * its merge base with `base`: no edit to released text but its docs URLs, no deleted pending fragment or changeset, no
 * pending changeset under a released name, and a changeset for each change to shipped code. CI and the pre-push hook run the same rules; CI exempts
 * drafts, bots and verified reverts.
 */
export function releaseNoteProblems(base: string, cwd = process.cwd()): string[] {
	const changed = (filter: string, ...paths: string[]) =>
		execFileSync(
			"git",
			["diff", `--diff-filter=${filter}`, "--name-only", `${base}...HEAD`, "--", ...paths],
			{
				cwd,
				encoding: "utf8",
				maxBuffer: 16 * 1024 * 1024,
			},
		)
			.split("\n")
			.filter((file) => file !== "" && !file.endsWith("README.md"));
	const problems: string[] = [];
	const show = (ref: string, file: string) => {
		try {
			return execFileSync("git", ["show", `${ref}:${file}`], {
				cwd,
				encoding: "utf8",
				maxBuffer: 16 * 1024 * 1024,
			});
		} catch {
			// The file is absent at this ref.
			return "";
		}
	};
	const mergeBase = execFileSync("git", ["merge-base", base, "HEAD"], {
		cwd,
		encoding: "utf8",
	}).trim();
	const linkOnly = (file: string) => {
		const [before, after] = [show(mergeBase, file), show("HEAD", file)];
		if (!before || !after || !changeIsLinkOnly(before, after)) {
			return false;
		}
		for (const match of after.matchAll(pinnedDecision)) {
			if (before.includes(match[0])) {
				continue;
			}
			const { commit, record } = match.groups ?? {};
			if (commit === undefined || record === undefined) {
				return false;
			}
			const original = show(mergeBase, record);
			if (!original || show(commit, record) !== original) {
				return false;
			}
		}
		return true;
	};
	if (changed("ACDMRT", "CHANGELOG.md").length > 0 && !linkOnly("CHANGELOG.md")) {
		problems.push(
			`Do not edit CHANGELOG.md in a feature PR, except to rewrite a docs URL or pin the same decision to a commit: versioning writes it from the changesets. Restore it with \`git checkout ${base} -- CHANGELOG.md\`, and put the release note in a changeset.`,
		);
	}
	if (changed("ACDMRT", "MIGRATION.md").length > 0 && !linkOnly("MIGRATION.md")) {
		problems.push(
			`Do not edit MIGRATION.md in a feature PR except to update a docs URL or pin the same decision to a commit. Restore it with \`git checkout ${base} -- MIGRATION.md\`, and put the upgrade step in .migration/<changeset-slug>.md (.changeset/README.md has the format).`,
		);
	}
	const fragmentsRemoved = changed("DR", ".migration/*.md");
	const master = "server/application/src/main/resources/db/master.xml";
	const blob = (ref: string) =>
		execFileSync("git", ["ls-tree", "--format=%(objectname)", ref, "--", master], {
			cwd,
			encoding: "utf8",
		}).trim();
	if (fragmentsRemoved.length > 0 && !installsFirstSchema(blob(base), blob("HEAD"))) {
		problems.push(
			`Pending migration fragments may be edited, but not deleted or renamed: ${fragmentsRemoved.join(", ")}. Restore them with \`git checkout ${base} -- ${fragmentsRemoved.join(" ")}\`.`,
		);
	}
	const releasedChanged = changed("AM", ".changeset/pre/*.md").filter((file) => !linkOnly(file));
	if (releasedChanged.length > 0) {
		problems.push(
			`Released changesets may change only their docs URLs or pin the same decision to a commit: ${releasedChanged.join(", ")}. Restore them with \`git checkout ${base} -- ${releasedChanged.join(" ")}\`, and put the new release note in a new changeset.`,
		);
	}
	const changesetsRemoved = removedChangesets(base, cwd);
	if (changesetsRemoved.length > 0) {
		problems.push(
			`Pending changesets may be edited, converted to explained empty changesets, or renamed unchanged, but not deleted: ${changesetsRemoved.join(", ")}. Restore them with \`git checkout ${base} -- ${changesetsRemoved.join(" ")}\`, and add a new changeset for this change.`,
		);
	}
	const released = releasedNames(cwd);
	const reusedNames = arrivedChangesets(base, cwd).filter((file) => released.has(file));
	if (reusedNames.length > 0) {
		problems.push(
			`A released changeset in .changeset/pre/ already has this name: ${reusedNames.join(", ")}. Versioning would replace that released note. Rename the new changeset with \`git mv\`, and its .migration fragment too if this branch adds one.`,
		);
	}
	const shipped = changed("ACDMRT", ...SHIPPED_PATHS);
	if (shipped.length > 0 && changed("A", ".changeset/*.md", ":!.changeset/pre/**").length === 0) {
		problems.push(
			[
				`This PR changes shipped code but carries no changeset: ${shipped.slice(0, 5).join(", ")}${shipped.length > 5 ? ", …" : ""}`,
				`Create .changeset/${changesetName(cwd)}.md with this content, commit it, and push again:`,
				"",
				"---",
				'"hephaestus": patch',
				"---",
				"",
				"<What changes for the user or the operator, in their words.>",
				"",
				"Use minor for a new capability. A change that no one notices keeps an empty frontmatter (two --- lines) and says why. `vp exec changeset` asks the same questions; .changeset/README.md has the rules.",
			].join("\n"),
		);
	}
	return problems;
}

/** The release-note rules against `base`, as CI applies them; none for a verified revert or without a merge base. */
export function localReleaseNoteProblems(rootDir: string, target = "origin/main"): string[] {
	let base: string;
	try {
		base = execFileSync("git", ["merge-base", "HEAD", target], {
			cwd: rootDir,
			encoding: "utf8",
		}).trim();
	} catch {
		console.log(
			`No merge base with ${target}, so the release-note rules were not checked; CI checks them.`,
		);
		return [];
	}
	return verifyRevert(base, "HEAD", rootDir).verified ? [] : releaseNoteProblems(base, rootDir);
}
