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

/**
 * A repository whose HEAD is a pull request's merge commit, as the pull_request checkout gives it: the first parent
 * is main, the second the pull request, which branched from main before `mainFiles` landed there.
 */
async function repository(changedFiles: string[], mainFiles: string[] = []): Promise<string> {
	const root = await mkdtemp(path.resolve(tmpdir(), "preview-comment-"));
	roots.push(root);
	git(root, "init", "--quiet", "--initial-branch=main");
	git(root, "config", "user.email", "test@example.invalid");
	git(root, "config", "user.name", "Test");
	await writeFile(path.resolve(root, "seed"), "seed");
	git(root, "add", ".");
	git(root, "commit", "--quiet", "-m", "seed");
	const commit = async (files: string[], message: string) => {
		for (const file of files) {
			await mkdir(path.dirname(path.resolve(root, file)), { recursive: true });
			await writeFile(path.resolve(root, file), message);
		}
		git(root, "add", ".");
		git(root, "commit", "--quiet", "--allow-empty", "-m", message);
	};
	git(root, "switch", "--quiet", "-c", "pull-request");
	await commit(changedFiles, "change");
	git(root, "switch", "--quiet", "main");
	await commit(mainFiles, "main moves on");
	git(root, "merge", "--quiet", "--no-ff", "-m", "merge", "pull-request");
	return root;
}

async function render(root: string, directory: string): Promise<string> {
	execFileSync("node", [script, directory, "https://preview.example/", "comments.json"], {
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
	).join("\n");
}

void test("links only stories from changed files to their canvases", async () => {
	const root = await repository(["webapp/src/Button.stories.tsx"]);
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
	const comment = await render(root, "build");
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

void test("leaves out stories that main changed after the pull request branched", async () => {
	const root = await repository(
		["webapp/src/Button.stories.tsx"],
		["webapp/src/Other.stories.tsx"],
	);
	await mkdir(path.resolve(root, "build"));
	await writeFile(
		path.resolve(root, "build/index.json"),
		JSON.stringify({
			entries: {
				"button--primary": {
					importPath: "./src/Button.stories.tsx",
					name: "Primary",
					title: "UI/Button",
					type: "story",
				},
				"other--main": {
					importPath: "./src/Other.stories.tsx",
					name: "Main",
					title: "Other",
					type: "story",
				},
			},
		}),
	);
	const comment = await render(root, "build");
	assert.match(comment, /button--primary/u);
	assert.doesNotMatch(comment, /other--main/u);
});

void test("links the stories of a changed component whose story file did not change", async () => {
	const root = await repository(["webapp/src/Button.tsx"]);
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
	const comment = await render(root, "build");
	assert.match(comment, /Stories of changed files \(1\)/u);
	assert.match(comment, /\?path=\/story\/button--primary/u);
	assert.doesNotMatch(comment, /gallery--all|card--default/u);
});

void test("shows all 106 stories without truncation or disclosure controls", async () => {
	const root = await repository(["webapp/src/Button.stories.tsx"]);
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
	const comment = await render(root, "build");
	assert.match(comment, /Stories of changed files \(106\)/u);
	assert.match(comment, /#### Button \(106\)/u);
	for (let index = 0; index < 106; index += 1) {
		assert.equal(comment.split(`?path=/story/button--${index}>`).length - 1, 1);
	}
	assert.doesNotMatch(comment, /more are available|<details|<summary|25 of/u);
});

void test("does not claim files are unchanged when they have no published stories", async () => {
	const root = await repository(["webapp/src/Button.stories.tsx"]);
	await mkdir(path.resolve(root, "build"));
	await writeFile(path.resolve(root, "build/index.json"), JSON.stringify({ entries: {} }));
	const comment = await render(root, "build");
	assert.match(
		comment,
		/Stories of changed files\n\nNo published stories found for changed files\./u,
	);
});

void test("rejects an invalid Storybook index instead of publishing an empty result", async () => {
	const root = await repository(["webapp/src/Button.stories.tsx"]);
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
			render(root, "build"),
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
