import { execFileSync } from "node:child_process";
import { readFile, writeFile } from "node:fs/promises";
import path from "node:path";

import { isSet } from "./lib/env.ts";
import {
	asArray,
	asRecord,
	asString,
	asStringArray,
	isRecord,
	parseJson,
	readJsonFile,
} from "./lib/json.ts";
import {
	markdown,
	PREVIEW_COMMENT_LIMIT,
	renderPreviewComments,
	type PreviewLink,
} from "./lib/preview-comment.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

const variantLabels = {
	"desktop-light": "1440 light",
	"desktop-dark": "1440 dark",
	"mobile-light": "320 light",
	"mobile-dark": "320 dark",
};

function readVariant(value: unknown): keyof typeof variantLabels {
	if (
		value === "desktop-light" ||
		value === "desktop-dark" ||
		value === "mobile-light" ||
		value === "mobile-dark"
	) {
		return value;
	}
	throw new TypeError("Unknown variant");
}

function readCount(value: unknown, label: string): number {
	if (typeof value !== "number" || !Number.isSafeInteger(value) || value < 0) {
		throw new TypeError(`${label} must be a nonnegative integer`);
	}
	return value;
}

function sha(value: unknown, label: string): string {
	const text = asString(value, label);
	if (!/^[0-9a-f]{40}$/iu.test(text)) {
		throw new TypeError(`${label} must be a full SHA`);
	}
	return text.toLowerCase();
}

function readRows(input: unknown, label: string) {
	return asArray(input, label).map((entry) => {
		const row = asRecord(entry, "Story row");
		const id = asString(row.id, "Story ID");
		if (id === "" || !id.isWellFormed()) {
			throw new TypeError("Invalid story ID");
		}
		const { presence } = row;
		if (presence !== "paired" && presence !== "added" && presence !== "removed") {
			throw new TypeError("Unknown story presence");
		}
		const changes = asArray(row.changes, "Changes").map((value) => {
			const change = asRecord(value, "Changed variant");
			return {
				variant: readVariant(change.variant),
				changedPixels: readCount(change.changedPixels, "Changed pixels"),
			};
		});
		const unstableVariants = asArray(row.unstableVariants, "Unstable variants").map(readVariant);
		const failures = asArray(row.failures, "Render failures").map((value) => {
			const failure = asRecord(value, "Render failure");
			const { build } = failure;
			if (build !== "base" && build !== "head") {
				throw new TypeError("Unknown build in render failure");
			}
			return {
				id: asString(failure.id, "Failed story ID"),
				variant: readVariant(failure.variant),
				build,
				detail: asString(failure.detail, "Render failure detail"),
			};
		});
		return {
			id,
			title: asString(row.title, "Story title"),
			name: asString(row.name, "Story name"),
			presence,
			changes,
			unstableVariants,
			failures,
		};
	});
}

function readReport(value: unknown) {
	const report = asRecord(value, "Report");
	if (report.version !== 1) {
		throw new TypeError("Unsupported report version");
	}
	const cap = asRecord(report.cap, "Cap");
	const groups = {
		changed: readRows(report.changed, "Changed"),
		added: readRows(report.added, "Added"),
		removed: readRows(report.removed, "Removed"),
		unstable: readRows(report.unstable, "Unstable"),
		couldNotRender: readRows(report.couldNotRender, "Could not render"),
	};
	const unchanged = readCount(report.unchanged, "Unchanged count");
	const affected = readCount(report.affected, "Affected count");
	const selected = readCount(report.selected, "Selected count");
	const limit = readCount(cap.limit, "Story limit");
	const omitted = readCount(cap.omitted, "Omitted count");
	const total = Object.values(groups).reduce((sum, rows) => sum + rows.length, unchanged);
	if (selected !== total || selected > limit || affected - selected !== omitted) {
		throw new TypeError("Story counts do not match");
	}
	return {
		base: sha(report.base, "Base commit"),
		head: sha(report.head, "Head commit"),
		affected,
		selected,
		cap: { limit, omitted, globalInputs: asStringArray(cap.globalInputs, "Global inputs") },
		groups,
		unchanged,
	};
}

type Report = ReturnType<typeof readReport>;
const reviewGroups: readonly { key: keyof Report["groups"]; label: string }[] = [
	{ key: "changed", label: "Changed" },
	{ key: "added", label: "Added" },
	{ key: "removed", label: "Removed" },
	{ key: "unstable", label: "Unstable" },
	{ key: "couldNotRender", label: "Could not render" },
];
type VisualReview = { report: Report; reason?: never } | { reason: string; report?: never };
const missingReport = "visual review report is missing";

export function parseVisualReview(value: unknown, expectedHead: string): VisualReview {
	try {
		const report = readReport(value);
		return report.head === sha(expectedHead, "Expected head")
			? { report }
			: { reason: "visual review is not for this commit" };
	} catch (error) {
		const detail = error instanceof TypeError ? ` (${error.message})` : "";
		return { reason: `visual review report is invalid${detail}` };
	}
}

export async function readVisualReview(
	file: string | undefined,
	expectedHead: string,
): Promise<VisualReview> {
	if (!isSet(file)) {
		return { reason: missingReport };
	}
	let text: string;
	try {
		text = await readFile(file, "utf8");
	} catch (error) {
		return {
			reason:
				isRecord(error) && error.code === "ENOENT"
					? missingReport
					: "could not read the visual review report",
		};
	}
	let value: unknown;
	try {
		value = parseJson(text);
	} catch {
		return { reason: "visual review report is invalid (expected JSON)" };
	}
	return parseVisualReview(value, expectedHead);
}

function previewOnly(report: Report): boolean {
	return report.affected === 0 && report.cap.globalInputs.length === 0;
}

// GitHub refuses a status description longer than 140 characters.
function statusDescription(description: string): string {
	return description.length <= 140 ? description : `${description.slice(0, 139).toWellFormed()}…`;
}

export function previewStatus(
	review?: VisualReview,
	cause?: string,
): { state: "success" | "error"; description: string } {
	if (cause !== undefined || review === undefined || review.reason !== undefined) {
		const reason = cause ?? review?.reason ?? missingReport;
		return {
			state: "error",
			description: statusDescription(
				`Visual diff failed: ${
					reason
						.trim()
						.replaceAll(/\s+/gu, " ")
						.replaceAll(/approved/giu, "accepted") || "unknown cause"
				}`,
			),
		};
	}
	const { report } = review;
	if (previewOnly(report)) {
		return { state: "success", description: "Preview only: no component or story change." };
	}
	const { groups, affected, selected, cap } = report;
	// At the cap, the counts still name what was found. Zero added and removed are left out to keep
	// the description inside GitHub's 140 characters.
	const counts = [
		`${groups.changed.length} changed`,
		...(groups.added.length > 0 ? [`${groups.added.length} added`] : []),
		...(groups.removed.length > 0 ? [`${groups.removed.length} removed`] : []),
	];
	const found =
		cap.omitted > 0
			? `${counts.join(", ")} in ${selected} of ${affected} affected, capped`
			: `${groups.changed.length} changed, ${groups.added.length} added, ${groups.removed.length} removed of ${affected} affected stories`;
	const parts = [found];
	if (groups.unstable.length > 0) {
		parts.push(`${groups.unstable.length} unstable`);
	}
	// A story that did not render has no diff, so the review is not complete.
	const incomplete = groups.couldNotRender.length > 0;
	if (incomplete) {
		parts.push(`${groups.couldNotRender.length} could not render`);
	}
	return {
		state: incomplete ? "error" : "success",
		description: statusDescription(
			`Visual diff${incomplete ? " incomplete" : ""}: ${parts.join("; ")}. Evidence, not approval.`,
		),
	};
}

const heading = "## 🧩 Storybook preview";
const visualHeading = "### Visual review";

function markdownLink(label: string, url: URL): string {
	return `[${markdown(label)}](<${url.href.replaceAll("&", "&amp;")}>)`;
}

function storyUrl(id: string, baseUrl: URL): URL {
	return new URL(`?path=/story/${encodeURIComponent(id)}`, baseUrl);
}

function visualBlocks(review: VisualReview, baseUrl: URL): string[] {
	const evidence = "Visual evidence, not approval.";
	if (review.reason !== undefined) {
		const { reason } = review;
		return [`${reason.charAt(0).toUpperCase()}${reason.slice(1)}.`, evidence];
	}
	const { report } = review;
	const reviewUrl = new URL(baseUrl);
	if (!reviewUrl.pathname.endsWith("/")) {
		reviewUrl.pathname += "/";
	}
	const page = new URL("visual-review/", reviewUrl);
	const opening = [
		`Compared \`${report.base.slice(0, 10)}\` → \`${report.head.slice(0, 10)}\``,
		markdownLink("Open visual review", page),
	];
	if (previewOnly(report)) {
		return [...opening, "No component or story change: preview only.", evidence];
	}
	const groups = reviewGroups.map(({ key, label }) => ({ label, rows: report.groups[key] }));
	const counts = groups.map(({ label, rows }) => `${rows.length} ${label.toLowerCase()}`);
	const blocks = [
		...opening,
		`${report.selected} of ${report.affected} affected stories selected. ${[...counts, `${report.unchanged} unchanged`].join(" · ")}.`,
	];
	if (report.cap.omitted > 0) {
		blocks.push(`${report.cap.omitted} more affected stories were not diffed.`);
	}
	if (report.cap.globalInputs.length > 0) {
		blocks.push(
			`Global inputs affected all stories: ${report.cap.globalInputs.map(markdown).join(", ")}.`,
		);
	}
	blocks.push(evidence);
	for (const { label, rows } of groups) {
		for (const row of rows) {
			const diff = new URL(`#${encodeURIComponent(row.id)}`, page);
			const story =
				row.presence === "removed"
					? ""
					: ` · ${markdownLink("Open story", storyUrl(row.id, baseUrl))}`;
			const changes = row.changes.map(({ variant }) => variantLabels[variant]).join(", ");
			blocks.push(
				`**${label}** · ${markdownLink(`${row.title} / ${row.name}`, diff)}${changes ? ` · ${changes}` : ""}${story}`,
			);
		}
	}
	return blocks;
}

function withVisualReview(comments: string[], blocks: string[]): string[] {
	const section = `${visualHeading}\n\n${blocks.join("\n\n")}\n\n`;
	const first = comments[0];
	if (first !== undefined && first.length + section.length <= PREVIEW_COMMENT_LIMIT) {
		return [
			first.replace(`${heading}\n\n`, () => `${heading}\n\n${section}`),
			...comments.slice(1),
		];
	}
	// Keep each story row whole when the review and the existing preview list need separate parts.
	const prefix = `${heading}\n\n${visualHeading}\n\n`;
	const parts: string[] = [];
	let part = prefix;
	for (const block of blocks) {
		if (prefix.length + block.length + 2 > PREVIEW_COMMENT_LIMIT) {
			throw new Error("A visual review row exceeds GitHub's comment limit.");
		}
		if (part.length + block.length + 2 > PREVIEW_COMMENT_LIMIT) {
			parts.push(part.trimEnd());
			part = prefix;
		}
		part += `${block}\n\n`;
	}
	return [...parts, part.trimEnd(), ...comments];
}

function webappPath(indexPath: string): string {
	return `webapp/${indexPath.replace(/^\.\//u, "")}`;
}

async function renderStorybook(
	artifactDirectory: string,
	baseUrl: URL,
	changedFiles: ReadonlySet<string>,
	head: string,
	mergedBase: string | undefined,
): Promise<string[]> {
	const index = asRecord(
		await readJsonFile(path.resolve(artifactDirectory, "index.json")),
		"Storybook index",
	);
	const links = Object.entries(asRecord(index.entries, "Storybook index.entries")).flatMap(
		([id, value]): PreviewLink[] => {
			const entry = asRecord(value, `Storybook entry ${id}`);
			if (entry.type !== "story") {
				return [];
			}
			const importPath = asString(entry.importPath, `Storybook entry ${id}.importPath`);
			const name = asString(entry.name, `Storybook entry ${id}.name`);
			const title = asString(entry.title, `Storybook entry ${id}.title`);
			// Storybook sets `componentPath` only for a meta that names its component.
			const componentPath =
				entry.componentPath === undefined
					? undefined
					: asString(entry.componentPath, `Storybook entry ${id}.componentPath`);
			if (
				!changedFiles.has(webappPath(importPath)) &&
				(componentPath === undefined || !changedFiles.has(webappPath(componentPath)))
			) {
				return [];
			}
			return [{ group: title, title: name, url: storyUrl(id, baseUrl).href }];
		},
	);
	const count = links.length > 0 ? ` (${links.length})` : "";
	const introduction = `${heading}\n\n[Open full Storybook preview](<${baseUrl.href}>)\n\n### Stories of changed files${count}`;
	let footer = "";
	const { GITHUB_SERVER_URL, GITHUB_REPOSITORY, GITHUB_RUN_ID } = process.env;
	if (isSet(GITHUB_SERVER_URL) && isSet(GITHUB_REPOSITORY) && isSet(GITHUB_RUN_ID)) {
		const repositoryUrl = `${GITHUB_SERVER_URL}/${GITHUB_REPOSITORY}`;
		const commitLink = (commit: string) =>
			`[\`${commit.slice(0, 7)}\`](<${repositoryUrl}/commit/${commit}>)`;
		const source =
			mergedBase === undefined
				? commitLink(head)
				: `head ${commitLink(head)} merged onto ${commitLink(mergedBase)}`;
		footer = `Built from ${source} · [Build logs](<${repositoryUrl}/actions/runs/${GITHUB_RUN_ID}>). Updates after successful preview builds.`;
	}
	return renderPreviewComments(
		introduction,
		links,
		"No published stories found for changed files.",
		footer,
	);
}

// A pull_request run checks out GitHub's merge of the head onto the base. Its first parent
// is the base it was merged onto; the event's base SHA can be older.
function mergeBase(head: string): string {
	const [, base, mergedHead, ...rest] = execFileSync(
		"git",
		["rev-list", "--parents", "--max-count=1", "HEAD"],
		{ encoding: "utf8" },
	)
		.trim()
		.split(" ");
	if (base === undefined || mergedHead !== head || rest.length > 0) {
		throw new Error("The checked-out commit is neither the head nor a merge of the head");
	}
	return base;
}

async function main(args: string[]): Promise<void> {
	const [artifactDirectory, previewUrl, baseSha, output, reportPath, headSha] = args;
	if (!isSet(artifactDirectory) || !isSet(previewUrl) || !isSet(baseSha) || !isSet(output)) {
		throw new Error(
			"Usage: render-preview-comment <storybook-static-directory> <preview-url> <base-sha> <output> [visual-review-json (empty for no report)] [head-sha]",
		);
	}
	const checkedOutHead = execFileSync("git", ["rev-parse", "HEAD"], {
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
	}).trim();
	const head = headSha === undefined ? checkedOutHead : sha(headSha, "Head SHA");
	const mergedBase = head === checkedOutHead ? undefined : mergeBase(head);
	const changedFiles = new Set(
		execFileSync("git", ["diff", "--name-only", "--diff-filter=ACMRT", "-z", `${baseSha}...HEAD`], {
			encoding: "utf8",
			maxBuffer: CAPTURE_LIMIT_BYTES,
		})
			.split("\0")
			.filter(Boolean),
	);
	const baseUrl = new URL(previewUrl);
	const review = await readVisualReview(reportPath, head);
	const comments = await renderStorybook(
		artifactDirectory,
		baseUrl,
		changedFiles,
		head,
		mergedBase,
	);
	const rendered = withVisualReview(comments, visualBlocks(review, baseUrl));
	await writeFile(output, `${JSON.stringify(rendered)}\n`);
}

if (import.meta.main) {
	await main(process.argv.slice(2));
}
