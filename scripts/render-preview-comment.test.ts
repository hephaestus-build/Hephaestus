import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, test } from "node:test";

import { fromMarkdown } from "mdast-util-from-markdown";

import { environmentForGitFixture } from "./lib/git-environment.ts";
import { asStringArray, parseJson } from "./lib/json.ts";
import {
	PREVIEW_COMMENT_LIMIT,
	type PreviewLink,
	renderPreviewComments,
} from "./lib/preview-comment.ts";

import { parseVisualReview, previewStatus, readVisualReview } from "./render-preview-comment.ts";

const roots: string[] = [];
after(async () => {
	await Promise.all(roots.map(async (root) => rm(root, { recursive: true, force: true })));
});

const script = path.resolve("scripts/render-preview-comment.ts");

function git(root: string, ...arguments_: string[]): string {
	return execFileSync("git", arguments_, {
		cwd: root,
		encoding: "utf8",
		env: environmentForGitFixture(),
	}).trim();
}

async function repository(...changedFiles: string[]): Promise<{ base: string; root: string }> {
	const root = await mkdtemp(path.resolve(tmpdir(), "preview-comment-"));
	roots.push(root);
	git(root, "init", "--quiet");
	git(root, "config", "user.email", "test@example.invalid");
	git(root, "config", "user.name", "Test");
	await writeFile(path.resolve(root, "seed"), "seed");
	git(root, "add", ".");
	git(root, "commit", "--quiet", "-m", "seed");
	const base = git(root, "rev-parse", "HEAD");
	for (const changedFile of changedFiles) {
		await mkdir(path.dirname(path.resolve(root, changedFile)), { recursive: true });
		await writeFile(path.resolve(root, changedFile), "changed");
	}
	git(root, "add", ".");
	git(root, "commit", "--quiet", "-m", "change");
	return { base, root };
}

async function renderPartsFromCli(
	root: string,
	base: string,
	directory: string,
	options?: { report?: string; head?: string; preview?: string },
): Promise<readonly string[]> {
	const args = [
		script,
		directory,
		options?.preview ?? "https://preview.example/",
		base,
		"comments.json",
	];
	if (options?.report !== undefined || options?.head !== undefined) {
		args.push(options.report ?? "");
	}
	if (options?.head !== undefined) {
		args.push(options.head);
	}
	execFileSync("node", args, {
		cwd: root,
		stdio: "pipe",
		env: environmentForGitFixture({
			GITHUB_SERVER_URL: "https://github.com",
			GITHUB_REPOSITORY: "example/project",
			GITHUB_RUN_ID: "123",
			GITHUB_SHA: "not-the-checked-out-commit",
		}),
	});
	return asStringArray(
		parseJson(await readFile(path.resolve(root, "comments.json"), "utf8")),
		"comments",
	);
}

async function render(root: string, base: string, directory: string): Promise<string> {
	const comments = await renderPartsFromCli(root, base, directory);
	return comments.join("\n");
}

void test("links only stories from changed files to their canvases", async () => {
	const { base, root } = await repository("webapp/src/Button.stories.tsx");
	await mkdir(path.resolve(root, "build"));
	await writeFile(
		path.resolve(root, "build/index.json"),
		JSON.stringify({
			entries: {
				"button--primary": {
					importPath: "./src/Button.stories.tsx",
					name: "Primary [default]",
					title: "UI/Button",
					type: "story",
				},
				"button--unsafe": {
					importPath: "./src/Button.stories.tsx",
					name: "Unsafe\n<img>",
					title: "UI/Button",
					type: "story",
				},
				"button--docs": {
					importPath: "./src/Button.stories.tsx",
					name: "Docs",
					title: "UI/Button",
					type: "docs",
				},
				"other--unchanged": {
					importPath: "./src/Other.stories.tsx",
					name: "Unchanged",
					title: "Other",
					type: "story",
				},
			},
		}),
	);
	const comment = await render(root, base, "build");
	assert.match(comment, /Stories of changed files/u);
	assert.ok(comment.includes("#### UI/Button (2)"));
	assert.ok(comment.includes(String.raw`[Primary \[default\]]`));
	assert.match(comment, /\?path=\/story\/button--primary/u);
	assert.doesNotMatch(comment, /button--docs/u);
	assert.doesNotMatch(comment, /other--unchanged/u);
	assert.ok(comment.includes("Unsafe &lt;img&gt;"));
	assert.doesNotMatch(comment, /Unsafe\n/u);
	const sha = git(root, "rev-parse", "HEAD");
	assert.ok(
		comment.includes(
			`Built from [\`${sha.slice(0, 7)}\`](<https://github.com/example/project/commit/${sha}>)`,
		),
	);
	assert.ok(
		comment.includes("[Build logs](<https://github.com/example/project/actions/runs/123>)"),
	);
	assert.doesNotMatch(comment, /not-the-checked-out-commit/u);
});

void test("links the stories of a changed component whose story file did not change", async () => {
	const { base, root } = await repository("webapp/src/Button.tsx");
	await mkdir(path.resolve(root, "build"));
	await writeFile(
		path.resolve(root, "build/index.json"),
		JSON.stringify({
			entries: {
				"button--primary": {
					importPath: "./src/Button.stories.tsx",
					componentPath: "./src/Button.tsx",
					name: "Primary",
					title: "UI/Button",
					type: "story",
				},
				"gallery--all": {
					importPath: "./src/Gallery.stories.tsx",
					name: "All",
					title: "Gallery",
					type: "story",
				},
				"card--default": {
					importPath: "./src/Card.stories.tsx",
					componentPath: "./src/Card.tsx",
					name: "Default",
					title: "UI/Card",
					type: "story",
				},
			},
		}),
	);
	const comment = await render(root, base, "build");
	assert.match(comment, /Stories of changed files \(1\)/u);
	assert.match(comment, /\?path=\/story\/button--primary/u);
	assert.doesNotMatch(comment, /gallery--all|card--default/u);
});

void test("shows all 106 stories without truncation or disclosure controls", async () => {
	const { base, root } = await repository("webapp/src/Button.stories.tsx");
	await mkdir(path.resolve(root, "build"));
	await writeFile(
		path.resolve(root, "build/index.json"),
		JSON.stringify({
			entries: Object.fromEntries(
				Array.from({ length: 106 }, (_, index) => [
					`button--${index}`,
					{
						importPath: "./src/Button.stories.tsx",
						name: `Example ${index}`,
						title: "Button",
						type: "story",
					},
				]),
			),
		}),
	);
	const comment = await render(root, base, "build");
	assert.match(comment, /Stories of changed files \(106\)/u);
	assert.match(comment, /#### Button \(106\)/u);
	for (let index = 0; index < 106; index += 1) {
		assert.equal(comment.split(`?path=/story/button--${index}>`).length - 1, 1);
	}
	assert.doesNotMatch(comment, /more are available|<details|<summary|25 of/u);
});

void test("does not claim files are unchanged when they have no published stories", async () => {
	const { base, root } = await repository("webapp/src/Button.stories.tsx");
	await mkdir(path.resolve(root, "build"));
	await writeFile(path.resolve(root, "build/index.json"), JSON.stringify({ entries: {} }));
	const comment = await render(root, base, "build");
	assert.match(
		comment,
		/Stories of changed files\n\nNo published stories found for changed files\./u,
	);
});

void test("rejects an invalid Storybook index instead of publishing an empty result", async () => {
	const { base, root } = await repository("webapp/src/Button.stories.tsx");
	await mkdir(path.resolve(root, "build"));
	for (const index of [
		{},
		{ entries: [] },
		{ entries: null },
		{ entries: { "button--primary": { type: "story" } } },
		{
			entries: {
				"button--primary": {
					importPath: "./src/Button.stories.tsx",
					componentPath: 42,
					name: "Primary",
					title: "UI/Button",
					type: "story",
				},
			},
		},
	]) {
		await writeFile(path.resolve(root, "build/index.json"), JSON.stringify(index));
		await assert.rejects(
			render(root, base, "build"),
			/Storybook (?:index\.entries|entry button--primary\.(?:importPath|componentPath)) must be/u,
		);
	}
});

void test("uses stable, disambiguated groups with complete headings and atomic links across oversized comments", () => {
	const links = Array.from({ length: 1200 }, (_, index) => ({
		group: index < 1000 ? "components/admin/Button" : "components/workspace/Button",
		title: `Story ${index} — 日本語 🧩`,
		url: `https://preview.example/?path=/story/button--${index}`,
	}));
	const comments = renderParts(links);
	assert.ok(comments.length > 1);
	assert.deepEqual(renderParts(links.toReversed()), comments);
	for (const [index, comment] of comments.entries()) {
		assert.ok(comment.length <= PREVIEW_COMMENT_LIMIT);
		assert.ok(comment.includes(`Part ${index + 1} of ${comments.length}`));
		assert.match(comment, /#### components\/(?:admin|workspace)\/Button \(\d+\)/u);
		assert.ok(comment.endsWith("Build provenance\n"));
		assert.doesNotMatch(comment, /<details|<summary/u);
		assertInlineParagraphs(comment);
	}
	const combined = comments.join("\n");
	for (const { url } of links) {
		assert.equal(combined.split(`](<${url}>)`).length - 1, 1);
	}
});

function renderParts(entries: readonly PreviewLink[]): string[] {
	return renderPreviewComments(
		"## Storybook preview\n\n### Stories in changed files (1200)",
		entries,
		"Empty",
		"Build provenance",
	);
}

/** CommonMark leaves soft newlines in text nodes; GitHub comments render those as <br>. */
function assertInlineParagraphs(comment: string): void {
	for (const node of fromMarkdown(comment).children) {
		if (node.type !== "paragraph") {
			continue;
		}
		assert.equal(node.position?.start.line, node.position?.end.line);
	}
}

void test("keeps links inline within groups and blank lines between blocks in GitHub comments", () => {
	const [comment] = renderPreviewComments(
		"## Preview\n\n[Open full preview](<https://preview.example/>)\n\n### Changed content (3)",
		[
			{ group: "First", title: "Default", url: "https://preview.example/default" },
			{ group: "First", title: "Loading\r\nstate", url: "https://preview.example/loading" },
			{ group: "Second", title: "Narrow\tview", url: "https://preview.example/narrow" },
		],
		"Empty",
		"Build provenance",
	);
	assert.ok(comment !== undefined);
	assertInlineParagraphs(comment);
	assert.deepEqual(
		fromMarkdown(comment).children.map((node) => node.type),
		[
			"heading",
			"paragraph",
			"heading",
			"heading",
			"paragraph",
			"heading",
			"paragraph",
			"paragraph",
		],
	);
	assert.ok(
		comment.includes(
			"[Default](<https://preview.example/default>) · [Loading  state](<https://preview.example/loading>)\n\n#### Second (1)\n\n[Narrow view](<https://preview.example/narrow>)",
		),
	);
});

void test("renders metadata as literal text rather than Markdown or HTML", () => {
	const group = "UI/*Button* #1\n<script><SCRIPT><ScRiPt>";
	const title = "[label](https://evil.example) ![image] `code` ~~strike~~ _em_ | &lt;tag&gt;";
	const [comment] = renderPreviewComments(
		"Preview",
		[
			{
				group,
				title,
				url: "https://preview.example/",
			},
		],
		"Empty",
		"",
	);
	assert.ok(comment !== undefined);
	assert.ok(comment.includes(String.raw`#### UI/\*Button\* \#1 &lt;script&gt;`));
	assert.ok(comment.includes("\\`code\\` \\~\\~strike\\~\\~ \\_em\\_ \\| &amp;lt;tag&amp;gt;"));
	const nodes = fromMarkdown(comment).children;
	assert.deepEqual(
		nodes.map((node) => node.type),
		["paragraph", "heading", "paragraph"],
	);
	const heading = nodes.find((node) => node.type === "heading");
	assert.ok(heading);
	assert.deepEqual(
		heading.children.map((node) => (node.type === "text" ? node.value : node.type)),
		[`${group.replaceAll("\n", " ")} (1)`],
	);
	const paragraph = nodes.at(-1);
	assert.ok(paragraph?.type === "paragraph");
	assert.deepEqual(
		paragraph.children.map((node) => node.type),
		["link"],
	);
	const link = paragraph.children[0];
	assert.ok(link?.type === "link");
	assert.deepEqual(
		link.children.map((node) => (node.type === "text" ? node.value : node.type)),
		[title],
	);
});

void test("refuses an indivisible oversized link rather than silently dropping it", () => {
	assert.throws(
		() =>
			renderPreviewComments(
				"Preview",
				[
					{
						group: "Button",
						title: "x".repeat(PREVIEW_COMMENT_LIMIT),
						url: "https://preview.example/",
					},
				],
				"Empty",
				"",
			),
		/exceeds GitHub's comment limit/u,
	);
});

void test("Markdown parsing preserves literal labels and entity-like URL segments", () => {
	const title = "[label](https://evil.example) `code` *em* <img> &copy;";
	const url = "https://preview.example/a&copy;?x=1&y=2";
	const [body] = renderPreviewComments(
		"## Preview",
		[{ group: "UI/Button", title, url }],
		"Empty",
		"",
	);
	assert.ok(body !== undefined);
	const paragraphs = fromMarkdown(body).children.filter((node) => node.type === "paragraph");
	const links = paragraphs.flatMap((paragraph) =>
		paragraph.children.filter((node) => node.type === "link"),
	);
	assert.equal(links.length, 1);
	const link = links[0];
	assert.ok(link);
	assert.equal(link.url, url);
	assert.deepEqual(
		link.children.map((node) => (node.type === "text" ? node.value : node.type)),
		[title],
	);
});

const reportBase = "a".repeat(40);
const reportHead = "b".repeat(40);

function emptyReview(head = reportHead) {
	return {
		version: 1,
		base: reportBase,
		head,
		affected: 0,
		selected: 0,
		cap: { limit: 150, omitted: 0, globalInputs: [] },
		changed: [],
		added: [],
		removed: [],
		unstable: [],
		couldNotRender: [],
		unchanged: 0,
	};
}

function storyRow(id: string) {
	return {
		id,
		title: "UI/Button",
		name: "Example",
		presence: "paired",
		changes: [],
		unstableVariants: [],
		failures: [],
	};
}

const changedId = "button--with space/#?%日本";
const encodedId = "button--with%20space%2F%23%3F%25%E6%97%A5%E6%9C%AC";

function reviewWithEachGroup(head = reportHead) {
	return {
		...emptyReview(head),
		affected: 6,
		selected: 6,
		unchanged: 1,
		changed: [
			{
				...storyRow(changedId),
				name: "Example\n<img> [label] $&",
				changes: ["desktop-light", "desktop-dark", "mobile-light", "mobile-dark"].map(
					(variant) => ({ variant, changedPixels: 150 }),
				),
			},
		],
		added: [{ ...storyRow("button--new"), presence: "added" }],
		removed: [{ ...storyRow("button--old"), presence: "removed" }],
		unstable: [{ ...storyRow("button--unstable"), unstableVariants: ["desktop-light"] }],
		couldNotRender: [
			{
				...storyRow("button--failed"),
				failures: [
					{
						id: "button--failed",
						variant: "mobile-dark",
						build: "head",
						detail: "PRIVATE RENDER DETAIL",
					},
				],
			},
		],
	};
}

async function reviewRepository() {
	const { root, base } = await repository("webapp/src/Button.stories.tsx");
	await mkdir(path.resolve(root, "build"));
	await writeFile(path.resolve(root, "build/index.json"), JSON.stringify({ entries: {} }));
	return { root, base, head: git(root, "rev-parse", "HEAD") };
}

void test("names the pull request head and base when checkout is a merge", async () => {
	const { root, base, head } = await reviewRepository();
	git(root, "switch", "--quiet", "-c", "preview-base", base);
	git(root, "commit", "--quiet", "--allow-empty", "-m", "update base");
	const mergedBase = git(root, "rev-parse", "HEAD");
	git(root, "merge", "--quiet", "--no-edit", head);
	const checkout = git(root, "rev-parse", "HEAD");
	// The footer takes the merged-onto base from git, not from the base argument.
	const [comment] = await renderPartsFromCli(root, base, "build", { head });
	assert.ok(comment !== undefined);
	assert.ok(comment.includes("Visual review report is missing."));
	assert.ok(
		comment.includes(
			`Built from head [\`${head.slice(0, 7)}\`](<https://github.com/example/project/commit/${head}>) merged onto [\`${mergedBase.slice(0, 7)}\`](<https://github.com/example/project/commit/${mergedBase}>) · [Build logs](<https://github.com/example/project/actions/runs/123>). Updates after successful preview builds.`,
		),
	);
	assert.ok(!comment.includes(checkout));
});

void test("refuses a head that the checked-out commit does not merge", async () => {
	const { root, base, head } = await reviewRepository();
	git(root, "switch", "--quiet", "--detach", base);
	await assert.rejects(renderPartsFromCli(root, base, "build", { head }), (error) => {
		assert.ok(error instanceof Error && "stderr" in error && Buffer.isBuffer(error.stderr));
		assert.match(error.stderr.toString("utf8"), /neither the head nor a merge of the head/u);
		return true;
	});
});

void test("uses one commit when the supplied head matches checkout", async () => {
	const { root, base, head } = await reviewRepository();
	const [comment] = await renderPartsFromCli(root, base, "build", { head });
	assert.ok(comment !== undefined);
	assert.ok(comment.includes("Visual review report is missing."));
	assert.ok(
		comment.includes(
			`Built from [\`${head.slice(0, 7)}\`](<https://github.com/example/project/commit/${head}>) · [Build logs](<https://github.com/example/project/actions/runs/123>). Updates after successful preview builds.`,
		),
	);
});

void test("rejects an invalid head without printing it", async () => {
	const { root, base, head } = await reviewRepository();
	for (const invalidHead of [head.slice(0, 7), `${head.slice(0, 39)}?`]) {
		await assert.rejects(
			renderPartsFromCli(root, base, "build", { head: invalidHead }),
			(error) => {
				assert.ok(error instanceof Error && "stderr" in error && Buffer.isBuffer(error.stderr));
				const stderr = error.stderr.toString("utf8");
				assert.match(stderr, /Head SHA must be a full SHA/u);
				assert.ok(!stderr.includes(invalidHead));
				return true;
			},
		);
	}
});

async function renderReview(
	root: string,
	base: string,
	report: unknown,
	options?: { head?: string; preview?: string },
): Promise<string> {
	await writeFile(path.resolve(root, "visual-review.json"), JSON.stringify(report));
	const comments = await renderPartsFromCli(root, base, "build", {
		...options,
		report: "visual-review.json",
	});
	return comments.join("\n");
}

void test("shows the compared commits, counts, variants and links for every visual review group", async () => {
	const { root, base, head } = await reviewRepository();
	const comment = await renderReview(root, base, reviewWithEachGroup(head), {
		head,
		preview: "https://preview.example/build/123",
	});
	assert.ok(
		comment.indexOf("### Visual review") < comment.indexOf("[Open full Storybook preview]"),
	);
	assert.ok(comment.includes(`Compared \`aaaaaaaaaa\` → \`${head.slice(0, 10)}\``));
	assert.ok(
		comment.includes(
			"6 of 6 affected stories selected. 1 changed · 1 added · 1 removed · 1 unstable · 1 could not render · 1 unchanged.",
		),
	);
	assert.ok(
		comment.includes("[Open visual review](<https://preview.example/build/123/visual-review/>)"),
	);
	assert.ok(comment.includes("1440 light, 1440 dark, 320 light, 320 dark"));
	assert.ok(comment.includes("Visual evidence, not approval."));
	const groups = {
		Changed: encodedId,
		Added: "button--new",
		Removed: "button--old",
		Unstable: "button--unstable",
		"Could not render": "button--failed",
	};
	for (const [label, id] of Object.entries(groups)) {
		const line = comment.split("\n").find((text) => text.startsWith(`**${label}**`));
		assert.ok(line !== undefined, label);
		assert.ok(line.includes(`](<https://preview.example/build/123/visual-review/#${id}>)`), label);
		const storyLink = `[Open story](<https://preview.example/build/123?path=/story/${id}>)`;
		assert.equal(line.includes(storyLink), label !== "Removed", label);
	}
	assert.ok(comment.includes(String.raw`Example &lt;img&gt; \[label\] $&amp;`));
	assert.doesNotMatch(comment, /PRIVATE RENDER DETAIL/u);
});

void test("reports omitted stories and escapes paths of global inputs", async () => {
	const { root, base, head } = await reviewRepository();
	const comment = await renderReview(root, base, {
		...emptyReview(head),
		affected: 612,
		selected: 150,
		unchanged: 150,
		cap: { limit: 150, omitted: 462, globalInputs: ["webapp/src/styles.css", "<example>"] },
	});
	assert.ok(comment.includes("150 of 612 affected stories selected."));
	assert.ok(comment.includes("462 more affected stories were not diffed."));
	assert.ok(
		comment.includes("Global inputs affected all stories: webapp/src/styles.css, &lt;example&gt;."),
	);
});

void test("reports preview only if there are no affected stories and no global inputs", async () => {
	const { root, base, head } = await reviewRepository();
	const report = emptyReview(head);
	const only = "No component or story change: preview only.";
	const preview = await renderReview(root, base, report);
	assert.ok(preview.includes(only));
	const withGlobal = { ...report, cap: { ...report.cap, globalInputs: ["pnpm-lock.yaml"] } };
	const comment = await renderReview(root, base, withGlobal);
	assert.ok(comment.includes("Global inputs affected all stories: pnpm-lock.yaml."));
	assert.ok(!comment.includes(only));
});

void test("rejects a stale head without exposing its counts, commits or links", async () => {
	const { root, base } = await reviewRepository();
	const comment = await renderReview(root, base, reviewWithEachGroup());
	assert.ok(comment.includes("Visual review is not for this commit."));
	assert.doesNotMatch(comment, /Compared|affected stories selected|visual-review\/|button--/u);
	assert.ok(comment.includes("Stories of changed files"));
});

void test("distinguishes a missing report from invalid JSON", async () => {
	const { root, head } = await reviewRepository();
	const file = path.resolve(root, "visual-review.json");
	assert.deepEqual(await readVisualReview(file, head), {
		reason: "visual review report is missing",
	});
	await writeFile(file, "invalid JSON");
	assert.deepEqual(await readVisualReview(file, head), {
		reason: "visual review report is invalid (expected JSON)",
	});
	assert.deepEqual(await readVisualReview(root, head), {
		reason: "could not read the visual review report",
	});
});

const invalidReports = [
	{
		name: "a missing field",
		value: { ...emptyReview(), unchanged: undefined },
		reason: "Unchanged count must be a nonnegative integer",
	},
	{
		name: "a field of the wrong type",
		value: { ...emptyReview(), changed: {} },
		reason: "Changed must be an array, but is a object",
	},
	{
		name: "a short base SHA",
		value: { ...emptyReview(), base: "a".repeat(10) },
		reason: "Base commit must be a full SHA",
	},
	{
		name: "a short head SHA",
		value: { ...emptyReview(), head: "b".repeat(10) },
		reason: "Head commit must be a full SHA",
	},
	{
		name: "inconsistent counts",
		value: { ...emptyReview(), affected: 1 },
		reason: "Story counts do not match",
	},
	{
		name: "an unknown version",
		value: { ...emptyReview(), version: 2 },
		reason: "Unsupported report version",
	},
	{
		name: "an unknown variant",
		value: {
			...reviewWithEachGroup(),
			unstable: [{ ...storyRow("button--unstable"), unstableVariants: ["desktop"] }],
		},
		reason: "Unknown variant",
	},
];

for (const { name, value, reason } of invalidReports) {
	void test(`rejects a visual review report with ${name}`, () => {
		assert.deepEqual(parseVisualReview(value, reportHead), {
			reason: `visual review report is invalid (${reason})`,
		});
	});
}

void test("keeps all visual review rows intact if they overflow the existing comment", async () => {
	const { root, base, head } = await reviewRepository();
	const changed = Array.from({ length: 150 }, (_, index) => ({
		...storyRow(`button--${index}`),
		name: "x".repeat(850),
		changes: [{ variant: "desktop-light", changedPixels: 100 }],
	}));
	const report = { ...emptyReview(head), affected: 150, selected: 150, changed };
	await writeFile(path.resolve(root, "visual-review.json"), JSON.stringify(report));
	const comments = await renderPartsFromCli(root, base, "build", { report: "visual-review.json" });
	assert.ok(comments.length > 1);
	assert.ok(comments.every((part) => part.length <= PREVIEW_COMMENT_LIMIT));
	assert.equal(comments[0]?.includes("### Visual review"), true);
	assert.equal(comments.at(-1)?.includes("Stories of changed files"), true);
	for (const { id } of changed) {
		assert.equal(
			comments.filter((part) =>
				part
					.split("\n")
					.some(
						(line) =>
							line.includes(`/visual-review/#${id}>`) && line.includes(`?path=/story/${id}>`),
					),
			).length,
			1,
		);
	}
});

void test("posts success with the full visual diff counts, unstable stories included", () => {
	const report = { ...reviewWithEachGroup(), affected: 5, selected: 5, couldNotRender: [] };
	assert.deepEqual(previewStatus(parseVisualReview(report, reportHead)), {
		state: "success",
		description:
			"Visual diff: 1 changed, 1 added, 1 removed of 5 affected stories; 1 unstable. Evidence, not approval.",
	});
});

void test("posts an error, not success, if a story could not render", () => {
	assert.deepEqual(previewStatus(parseVisualReview(reviewWithEachGroup(), reportHead)), {
		state: "error",
		description:
			"Visual diff incomplete: 1 changed, 1 added, 1 removed of 6 affected stories; 1 unstable; 1 could not render. Evidence, not approval.",
	});
	const capped = {
		...reviewWithEachGroup(),
		affected: 612,
		cap: { limit: 150, omitted: 606, globalInputs: [] },
	};
	assert.deepEqual(previewStatus(parseVisualReview(capped, reportHead)), {
		state: "error",
		description:
			"Visual diff incomplete: 1 changed, 1 added, 1 removed in 6 of 612 affected, capped; 1 unstable; 1 could not render. Evidence, not approval.",
	});
});

void test("posts success with the cap when the review covers only part of the selection", () => {
	const report = {
		...emptyReview(),
		affected: 612,
		selected: 150,
		unchanged: 150,
		cap: { limit: 150, omitted: 462, globalInputs: [] },
	};
	assert.deepEqual(previewStatus(parseVisualReview(report, reportHead)), {
		state: "success",
		description: "Visual diff: 0 changed in 150 of 612 affected, capped. Evidence, not approval.",
	});
});

void test("names the changes that a capped review found", () => {
	const report = {
		...emptyReview(),
		affected: 4728,
		selected: 150,
		changed: Array.from({ length: 109 }, (_, index) => ({
			...storyRow(`button--changed-${index}`),
			changes: [{ variant: "desktop-light", changedPixels: 150 }],
		})),
		unchanged: 41,
		cap: { limit: 150, omitted: 4578, globalInputs: ["webapp/src/styles/theme-tokens.css"] },
	};
	const { description } = previewStatus(parseVisualReview(report, reportHead));
	assert.equal(
		description,
		"Visual diff: 109 changed in 150 of 4728 affected, capped. Evidence, not approval.",
	);
	const added = {
		...report,
		added: [{ ...storyRow("button--new"), presence: "added" }],
		unchanged: 40,
	};
	assert.equal(
		previewStatus(parseVisualReview(added, reportHead)).description,
		"Visual diff: 109 changed, 1 added in 150 of 4728 affected, capped. Evidence, not approval.",
	);
});

void test("posts success for a preview-only review", () => {
	assert.deepEqual(previewStatus(parseVisualReview(emptyReview(), reportHead)), {
		state: "success",
		description: "Preview only: no component or story change.",
	});
});

void test("posts an error naming a missing, invalid or stale report", () => {
	assert.deepEqual(previewStatus(), {
		state: "error",
		description: "Visual diff failed: visual review report is missing",
	});
	assert.deepEqual(previewStatus(parseVisualReview({}, reportHead)), {
		state: "error",
		description: "Visual diff failed: visual review report is invalid (Unsupported report version)",
	});
	assert.deepEqual(previewStatus(parseVisualReview(emptyReview(), reportBase)), {
		state: "error",
		description: "Visual diff failed: visual review is not for this commit",
	});
});

void test("posts an explicit cause ahead of any report result", () => {
	assert.deepEqual(
		previewStatus(parseVisualReview(emptyReview(), reportHead), "base build failed"),
		{
			state: "error",
			description: "Visual diff failed: base build failed",
		},
	);
	assert.deepEqual(previewStatus(undefined, ""), {
		state: "error",
		description: "Visual diff failed: unknown cause",
	});
});

void test("uses safe status wording and clips the description to the GitHub limit", () => {
	assert.deepEqual(previewStatus(undefined, "\n build  was not APPROVED\r\n"), {
		state: "error",
		description: "Visual diff failed: build was not accepted",
	});
	assert.deepEqual(previewStatus(undefined, "a".repeat(120)), {
		state: "error",
		description: `Visual diff failed: ${"a".repeat(120)}`,
	});
	const { state, description } = previewStatus(undefined, "a".repeat(500));
	assert.equal(state, "error");
	assert.equal(description.length, 140);
	assert.equal(description, `Visual diff failed: ${"a".repeat(119)}…`);
});
