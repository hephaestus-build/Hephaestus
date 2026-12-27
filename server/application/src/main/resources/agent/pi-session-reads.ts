import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import path from "node:path";
import type { AgentSessionEvent } from "@earendil-works/pi-coding-agent";

import { bashRead, bashReadRanges } from "./pi-bash-reads.ts";

import type { DiffIndex } from "./pi-diff-scope.ts";
import type { CitableText } from "./pi-folder-index.ts";
import type { BriefSource } from "./pi-review-brief.ts";
import { DIFF_SOURCE, TREE_SOURCE } from "./work/practice-scripts/kits/scm/sources.ts";
import {
	CANDIDATE_LIMITS,
	type Coverage,
	DIFF_PATCH,
	type DiffReviewScope,
	type Citation,
	type Omission,
	type ReadReceipt,
	searchedPattern,
} from "./work/practice-scripts/lib/core/contract.ts";
import {
	type EvidenceReader,
	type Receipts,
	noReceipts,
} from "./work/practice-scripts/lib/core/evidence-reader.ts";
import { isJsonObject as isRecord } from "./work/practice-scripts/lib/core/json.ts";
import { ReadRanges } from "./work/practice-scripts/lib/core/read-ranges.ts";

import { checkoutMatches, type SearchClaim, type SearchProof } from "./pi-search-worker.ts";

const READ_TOOLS = new Set(["read", "grep", "find", "ls", "bash"]);

/**
 * The pinned checkout a session reads on demand: where it is, its witness file, the commit it holds, and whether the
 * capture holds all of it. A capture that left files out, such as a submodule, holds only part of it.
 */
export interface SessionTree {
	root: string;
	sourcePath: string;
	version: string;
	complete: boolean;
}
// Bounds each refusal: sources named, and ranges named per source.
export const REPAIR_LIMIT = 5;
// Bounds the search receipts, so they leave room under the receipt bound for the files a session read.
const SEARCHED_PATTERNS = 20;

/** A relative path that stays inside the root it is read from. */
export function insideRoot(target: string): boolean {
	const normal = path.normalize(target);
	return normal !== "." && !path.isAbsolute(normal) && normal.split(path.sep)[0] !== "..";
}
const textOf = (result: unknown): string =>
	isRecord(result) && Array.isArray(result.content)
		? result.content
				.flatMap((part: unknown) =>
					isRecord(part) && part.type === "text" && typeof part.text === "string"
						? [part.text]
						: [],
				)
				.join("\n")
		: "";

/** Host observations retain all reads; coverage checks only required and cited source content. */
export class SessionReads {
	reads = 0;
	readonly ranges = new ReadRanges();
	readonly cutSearches: string[] = [];
	readonly failed: string[] = [];
	readonly unknown: string[] = [];
	#diff?: { index: DiffIndex; scope?: DiffReviewScope };
	readonly #required = new Set<string>();
	readonly #supplied = new Set<string>();
	readonly pending = new Map<string, unknown>();
	readonly #observedContent = new Set<string>();
	readonly #opened = new Set<string>();
	readonly #coveredBy = new Map<string, Set<string>>();
	/** First line the read tool could not return because it alone exceeds the output byte limit. */
	readonly #oversized = new Map<string, number>();
	readonly #root: string;
	readonly #lineCount: (target: string) => number;
	readonly #tree: SessionTree | undefined;
	/** What each grep without a file filter that searched the whole checkout to the end looked for. */
	readonly #searches = new Map<string, SearchClaim>();
	/**
	 * The searches that the loop proved, as a receipt states them, with the digest of the checkout each searched and
	 * its matches: only these are receipts.
	 */
	readonly #provedPatterns = new Map<string, { contentDigest: string; matches: number }>();

	constructor(
		root: string,
		{
			required = [],
			supplied = [],
		}: {
			required?: readonly string[];
			supplied?: readonly BriefSource[];
		} = {},
		lineCount = (target: string) =>
			readFileSync(path.resolve(root, target), "utf8").split("\n").length,
		texts: readonly CitableText[] = [],
		tree?: SessionTree,
	) {
		this.#root = root;
		this.#lineCount = lineCount;
		this.#tree = tree;
		const byContent = new Map<string, Set<string>>();
		const byPath = new Map<string, Set<string>>();
		for (const text of texts) {
			for (const [index, key] of [
				[byContent, `${text.source}:${text.sha256}`],
				[byPath, `${text.source}:${text.path}`],
			] as const) {
				const paths = index.get(key) ?? new Set<string>();
				paths.add(this.#key(text.stagedPath));
				index.set(key, paths);
			}
		}
		for (const text of texts) {
			const key = this.#key(text.stagedPath);
			const copies = this.#coveredBy.get(key) ?? new Set<string>();
			for (const copy of byContent.get(`${text.source}:${text.sha256}`) ?? []) {
				copies.add(copy);
			}
			// Extracted strings add citation coordinates, not new source content.
			const separator = text.path.indexOf("#/");
			if (separator !== -1 && text.stagedPath.startsWith("context/citable-records/")) {
				const parent = text.path.slice(0, separator);
				copies.add(this.#key(parent));
				for (const record of byPath.get(`${text.source}:${parent}`) ?? []) {
					copies.add(record);
				}
			}
			this.#coveredBy.set(key, copies);
		}
		for (const target of required) {
			const key = this.#key(target);
			this.#required.add(key);
			this.ranges.expect(key);
		}
		for (const source of supplied) {
			if (source.supplied && source.lines !== undefined) {
				const key = this.#key(source.path);
				this.#supplied.add(key);
				this.ranges.add(key, 1, source.lines, source.lines);
				this.#observedContent.add(key);
			}
		}
	}

	requireScope(index: DiffIndex): void {
		this.#diff = { index };
	}

	setScope(scope: DiffReviewScope): void {
		if (!this.#diff || this.#diff.scope) {
			throw new Error("The review is not waiting for a scope.");
		}
		this.#diff.scope = scope;
		this.#required.add(DIFF_PATCH);
		this.ranges.expect(DIFF_PATCH, scope.ranges);
	}

	/** Recompute citation requirements on each attempt. A revised result can drop a citation. */
	requireCitedChanges(citations: readonly Citation[]): void {
		if (!this.#diff?.scope) {
			return;
		}
		const { index, scope } = this.#diff;
		const required = [...scope.ranges];
		for (const citation of citations) {
			if (citation.sourceKind !== DIFF_SOURCE) {
				continue;
			}
			const file =
				citation.side === "OLD"
					? (index.renamedFrom.get(citation.path) ?? index.files.get(citation.path))
					: index.files.get(citation.path);
			if (!file) {
				required.push({ start: 1, end: index.lines });
				continue;
			}
			const included = scope.ranges.some((r) => r.start <= file.end && r.end >= file.start);
			if (!included) {
				required.push(file);
				continue;
			}
			const cited = file.hunks.filter((h) => {
				const [start, count] =
					citation.side === "OLD" ? [h.oldStart, h.oldCount] : [h.newStart, h.newCount];
				return start <= citation.endLine && start + count > citation.startLine;
			});
			required.push(...(cited.length > 0 ? cited : [file]));
		}
		this.ranges.expect(DIFF_PATCH, required);
	}

	#key(target: string): string {
		return path.relative(this.#root, path.resolve(this.#root, target));
	}

	/** Leaves out a call that the host refused before it read: it is no failed read of its source. */
	forget(toolCallId: string): void {
		this.pending.delete(toolCallId);
	}

	note(event: AgentSessionEvent): void {
		if (event.type === "tool_execution_start" && READ_TOOLS.has(event.toolName)) {
			this.pending.set(event.toolCallId, event.args);
			return;
		}
		if (event.type !== "tool_execution_end" || !this.pending.has(event.toolCallId)) {
			return;
		}
		const args = this.pending.get(event.toolCallId);
		this.pending.delete(event.toolCallId);
		this.reads += 1;
		const target =
			isRecord(args) && typeof args.path === "string" ? this.#key(args.path) : undefined;
		const named = target ?? event.toolName;
		const text = textOf(event.result);
		if (event.toolName === "bash") {
			this.#bash(args, event.result, event.isError);
			return;
		}
		if (event.isError) {
			this.failed.push(named);
			return;
		}
		const result: unknown = event.result;
		const details = isRecord(result) && isRecord(result.details) ? result.details : {};
		const truncation = isRecord(details.truncation) ? details.truncation : {};
		const cut =
			truncation.truncated === true ||
			details.matchLimitReached !== undefined ||
			details.resultLimitReached !== undefined ||
			details.entryLimitReached !== undefined;
		if (event.toolName === "read" && target !== undefined) {
			const start = isRecord(args) && typeof args.offset === "number" ? args.offset : 1;
			this.ranges.expect(target);
			this.#opened.add(target);
			if (truncation.firstLineExceedsLimit === true && !this.#oversized.has(target)) {
				this.#oversized.set(target, start);
			}
			// Count the pinned source on the host. Source text can imitate the tool's continuation notices.
			try {
				const last = this.#lineCount(target);
				const limit = isRecord(args) && typeof args.limit === "number" ? args.limit : last;
				let shown = Math.min(limit, last - start + 1);
				if (cut) {
					shown = typeof truncation.outputLines === "number" ? truncation.outputLines : 0;
				}
				if (truncation.firstLineExceedsLimit !== true && !/Read image file/u.test(text)) {
					this.ranges.add(target, start, start + shown - 1, last);
					if (shown > 0) {
						this.#observedContent.add(target);
					}
				}
			} catch {
				this.unknown.push(target);
			}
			return;
		}
		if (cut) {
			this.cutSearches.push(named);
			return;
		}
		if (event.toolName === "grep") {
			this.#searched(args, target, text);
		}
	}

	/**
	 * Records the pattern of a grep that ran to the end over the whole checkout. A file filter or a narrower path
	 * searched part of the checkout, and a file listing searched no contents.
	 */
	#searched(args: unknown, target: string | undefined, output: string): void {
		if (
			isRecord(args) &&
			typeof args.pattern === "string" &&
			args.pattern !== "" &&
			searchedPattern({
				pattern: args.pattern,
				literal: args.literal === true,
				ignoreCase: args.ignoreCase === true,
			}).length <= CANDIDATE_LIMITS.warrantFieldChars &&
			this.#searches.size < SEARCHED_PATTERNS &&
			!(typeof args.glob === "string" && args.glob !== "") &&
			this.#containsTree(target ?? "")
		) {
			const search = {
				pattern: args.pattern,
				literal: args.literal === true,
				ignoreCase: args.ignoreCase === true,
				found: this.#reported(output, target ?? ""),
			};
			// The same word with other flags is another search: a model that was asked to ignore case repeats its word.
			this.#searches.set(searchedPattern(search), search);
		}
	}

	/** The matches that a grep over `searched` reported, as `path:line` from the checkout's root. */
	#reported(output: string, searched: string): string[] {
		const root = this.#tree === undefined ? "" : this.#key(this.#tree.root);
		return output.split("\n").flatMap((line) => {
			const match = /^(?<file>.+?):(?<number>\d+): /u.exec(line);
			const { file, number } = match?.groups ?? {};
			return file === undefined || number === undefined
				? []
				: [`${path.relative(root, path.join(searched, file))}:${number}`];
		});
	}

	/**
	 * Proves the searches that this session ran, before a result relies on them. The tools side ran them, so a search
	 * counts only when the loop's own search of the same files found nothing that it left out.
	 */
	async proveSearches(
		prove: (root: string, claims: readonly SearchClaim[]) => Promise<SearchProof>,
	): Promise<void> {
		const tree = this.#tree;
		const open = [...this.#searches.values()].filter(
			(claim) => !this.#provedPatterns.has(searchedPattern(claim)),
		);
		if (tree === undefined || !tree.complete || open.length === 0) {
			return;
		}
		const { proved, checkoutDigest } = await prove(path.resolve(this.#root, tree.root), open);
		for (const [index, claim] of open.entries()) {
			if (proved[index] === true && checkoutDigest !== null) {
				this.#provedPatterns.set(searchedPattern(claim), {
					contentDigest: checkoutDigest,
					matches: checkoutMatches(claim.found).length,
				});
			}
			this.#searches.delete(searchedPattern(claim));
		}
	}

	/** Whether a search over `key` covers the whole checkout. */
	#containsTree(key: string): boolean {
		if (this.#tree === undefined) {
			return false;
		}
		const above = path.relative(key, this.#key(this.#tree.root));
		return (
			key === "" || above === "" || (!path.isAbsolute(above) && above.split(path.sep)[0] !== "..")
		);
	}

	/**
	 * The checkout's own proof of what this session read: each search of the whole checkout's contents that ran to
	 * the end, with its pattern and the digest of the checkout that it searched, and then each file read to its last
	 * line, with the digest of the pinned bytes. A search that was cut, failed, filtered by file, narrower than the
	 * checkout or run through the shell proves no such search, and so does one that the loop could not prove and any
	 * search of a checkout captured only in part. The searches come first, so the receipt bound never drops them. The
	 * `.git` folder holds no work.
	 */
	/** The files that this session got text of, relative to its root: from the brief, or from a read of its own. */
	get files(): string[] {
		return [...new Set([...this.#supplied, ...this.#opened])];
	}

	treeReceipts(): ReadReceipt[] {
		const tree = this.#tree;
		if (tree === undefined) {
			return [];
		}
		const root = this.#key(tree.root);
		const searches = tree.complete ? [...this.#provedPatterns] : [];
		const receipts: ReadReceipt[] = searches.map(([pattern, { contentDigest, matches }]) => ({
			sourceKind: TREE_SOURCE,
			sourcePath: tree.sourcePath,
			path: ".",
			version: tree.version,
			status: "SEARCHED",
			contentDigest,
			pattern,
			matches,
		}));
		for (const key of this.#opened) {
			const inside = path.relative(root, key).split(path.sep);
			if (
				inside[0] === "" ||
				inside[0] === ".." ||
				inside[0] === ".git" ||
				!this.ranges.complete(key)
			) {
				continue;
			}
			try {
				const bytes = readFileSync(path.resolve(this.#root, key));
				receipts.push({
					sourceKind: TREE_SOURCE,
					sourcePath: tree.sourcePath,
					path: inside.join("/"),
					version: tree.version,
					status: "COMPLETE",
					contentDigest: createHash("sha256").update(bytes).digest("hex"),
					startLine: 1,
					endLine: this.#lineCount(key),
				});
			} catch {
				// A file that cannot be read again proves no read.
			}
		}
		return receipts.slice(0, CANDIDATE_LIMITS.receipts);
	}

	#bash(args: unknown, result: unknown, isError: boolean): void {
		const command = isRecord(args) && typeof args.command === "string" ? args.command : "";
		const read = bashRead(command);
		const details = isRecord(result) && isRecord(result.details) ? result.details : {};
		const truncation = isRecord(details.truncation) ? details.truncation : {};
		const structured =
			isRecord(result) && isRecord(result.structuredContent) ? result.structuredContent : {};
		const cut = truncation.truncated === true || structured.truncated === true;
		const noMatches = read?.kind === "search" && structured.exit_code === 1;
		const target = read === undefined ? undefined : this.#key(read.path);
		if (target !== undefined) {
			this.ranges.expect(target);
			if (!isError || noMatches) {
				this.#opened.add(target);
			}
		}
		if (isError && !noMatches) {
			this.failed.push(target ?? "bash");
		}
		if (read !== undefined && target !== undefined && !cut && (!isError || noMatches)) {
			try {
				const output = noMatches ? "" : textOf(result);
				const { last, ranges } = bashReadRanges(this.#root, read, output);
				for (const range of ranges) {
					this.ranges.add(target, range.start, range.end, last);
					if (range.end >= range.start) {
						this.#observedContent.add(target);
					}
				}
				return;
			} catch {
				// A receipt cannot rely on output that differs from the pinned source.
			}
		}
		this.unknown.push(target ?? `bash: ${command}`);
	}

	/** Content supplied in this session's opening or returned by its native reader. */
	hasRead(target: string): boolean {
		return this.#observedContent.has(this.#key(target));
	}

	#complete(key: string, visited = new Set<string>()): boolean {
		if (this.#supplied.has(key) || this.ranges.complete(key)) {
			return true;
		}
		if (visited.has(key)) {
			return false;
		}
		visited.add(key);
		return [...(this.#coveredBy.get(key) ?? [])].some((copy) => this.#complete(copy, visited));
	}

	/** Complete source content, including equivalent captured copies supplied in the brief. */
	hasCompleteRead(target: string): boolean {
		return this.#complete(this.#key(target));
	}

	/** Unread file lines of a source, or undefined when the host cannot count them. */
	remaining(target: string): { start: number; end: number }[] | undefined {
		const key = this.#key(target);
		if (this.#complete(key)) {
			return [];
		}
		const gaps = this.ranges.gaps(key);
		if (gaps !== undefined) {
			return gaps;
		}
		try {
			return [{ start: 1, end: this.#lineCount(key) }];
		} catch {
			return undefined;
		}
	}

	/** Executable reads for the unread lines of sources inside the session root. */
	repair(targets: readonly string[]): string {
		const keys = [...new Set(targets.map((target) => this.#key(target)))].filter(
			(key) => key !== "" && insideRoot(key) && this.remaining(key)?.length !== 0,
		);
		const steps = keys.slice(0, REPAIR_LIMIT).map((key) => {
			const oversized = this.#oversized.get(key);
			if (oversized !== undefined) {
				return `file line ${oversized} of ${key} alone exceeds the read tool's output limit, so no read can cover ${key} and no MET result that needs it can be admitted`;
			}
			const gaps = this.remaining(key);
			if (gaps === undefined) {
				return `read(${JSON.stringify({ path: key })})`;
			}
			const more = gaps.length - REPAIR_LIMIT;
			return (
				gaps
					.slice(0, REPAIR_LIMIT)
					.map(
						({ start, end }) =>
							`read(${JSON.stringify({ path: key, offset: start, limit: end - start + 1 })})`,
					)
					.join("; ") + (more > 0 ? `; then ${more} more unread ranges of ${key}` : "")
			);
		});
		if (steps.length === 0) {
			return "";
		}
		const more = keys.length - REPAIR_LIMIT;
		return (
			`Read the unread file lines: ${steps.join("; ")}${more > 0 ? `; then ${more} more sources` : ""}. ` +
			`Offsets and limits count physical lines of the file, not the [L<n>] markers inside diff content. ` +
			`When a read ends with "Use offset=N to continue", read again from N to the end of the same range.${this.bashNote(
				keys,
			)}`
		);
	}

	/** Explains uncounted shell reads, only when a command named one of these sources. */
	bashNote(targets: readonly string[]): string {
		const names = targets.map((target) => path.basename(target));
		return this.unknown.some(
			(entry) => entry.startsWith("bash: ") && names.some((name) => entry.includes(name)),
		)
			? " Bash output from pipes, globs or compound commands is not counted as reading; use read, or one literal `sed -n 'a,bp' <file>` per range."
			: "";
	}

	get #incomplete(): string[] {
		return this.ranges.incomplete.filter((key) => !this.#complete(key));
	}

	get receipts(): Receipts {
		return {
			reads: this.reads,
			truncatedReads:
				this.#incomplete.filter((file) => this.#opened.has(file)).length + this.cutSearches.length,
			failedReads: this.failed.length,
		};
	}

	coverage(
		reader?: EvidenceReader,
		domainReads: Receipts = noReceipts(),
		citedPaths: readonly string[] = [],
	): Extract<Coverage, { source: "host" }> {
		const required = new Set([...this.#required, ...citedPaths.map((file) => this.#key(file))]);
		const incomplete = [...required].filter((file) => !this.#complete(file));
		const failed = incomplete.filter((file) => this.failed.includes(file));
		const truncated = incomplete.filter((file) => !failed.includes(file) && this.#opened.has(file));
		const unavailable = incomplete.filter(
			(file) => !failed.includes(file) && !this.#opened.has(file),
		);
		const omitted: Omission[] = [];
		const omit = (what: string, items: string[], reason: Omission["reason"]) => {
			if (items.length > 0) {
				omitted.push({
					what,
					count: items.length,
					reason,
					items: items
						.slice(0, CANDIDATE_LIMITS.omissionItems)
						.map((item) => item.slice(0, CANDIDATE_LIMITS.warrantFieldChars)),
				});
			}
		};
		omit("required or cited sources with unread ranges", truncated, "truncated");
		omit("relevant sources not supplied or read", unavailable, "unavailable");
		omit("reads that failed", failed, "unavailable");
		if (required.size === 0 && this.#observedContent.size === 0 && domainReads.reads === 0) {
			omitted.push({
				what: "no relevant source was supplied or read",
				count: 1,
				reason: "unavailable",
			});
		}
		if (domainReads.truncatedReads > 0) {
			omitted.push({
				what: "governed file reads cut short",
				count: domainReads.truncatedReads,
				reason: "truncated",
			});
		}
		if (domainReads.failedReads > 0) {
			omitted.push({
				what: "governed file reads that failed",
				count: domainReads.failedReads,
				reason: "unavailable",
			});
		}
		const scope = this.#diff?.scope;
		const patchReceipts: ReadReceipt[] =
			scope === undefined
				? []
				: this.ranges.observed(DIFF_PATCH).map(({ start, end }) => ({
						sourceKind: DIFF_SOURCE,
						sourcePath: DIFF_PATCH,
						path: DIFF_PATCH,
						version: scope.version,
						status: "COMPLETE",
						startLine: start,
						endLine: end,
					}));
		const receipts = {
			...(this.#diff && { scopeRequired: true }),
			...(scope && { scope }),
			source: "host" as const,
			reads: this.reads + domainReads.reads,
			truncatedReads: truncated.length + domainReads.truncatedReads,
			failedReads: failed.length + domainReads.failedReads,
			receipts:
				reader?.readReceipts ??
				[...patchReceipts, ...this.treeReceipts()].slice(0, CANDIDATE_LIMITS.receipts),
		};
		const [first, ...rest] = omitted;
		return first === undefined
			? { ...receipts, complete: true }
			: { ...receipts, complete: false, omitted: [first, ...rest] };
	}
}

/**
 * Words that say the repository, beyond the cited lines, lacks something. `AbsenceClaims.java` holds the same markers
 * and admission withholds such a result without a search of the whole checkout, so the session is asked first.
 * A clause that states what the review did not establish is a limit of the review, not a claim. Clauses end at a full
 * stop, a semicolon, a colon, a dash, a parenthesis or a comma before a conjunction, so such a limit cannot hide the
 * claim beside it.
 */
export const ABSENCE_MARKERS = [
	String.raw`(?:\b(?:no|none|nothing|not any|nowhere|never|lacks?|without|missing|absent)\b[^.]{0,80}\b(?:in|across|throughout|under)|\b(?:missing|absent) from) (?:the |this |our )?(?:whole |entire |reviewed |pinned |checked-out |rest of the )?(?:repository|repo|codebase|code base|checkout|project|application|source tree|src)\b(?!\.\w|(?:'s)?[ -](?:code|manifest|inventory|policy|board|tracker|implementation|service|config|method|call|class|interface|layer|bean|query|lookup|result|field|object|instance|step|action|settings?)s?\b)`,
	String.raw`\b(?:no|none|nothing|not any|nowhere|never|lacks?|without|missing|absent)\b[^.]{0,80}\b(?:anywhere|elsewhere) (?:in|across|throughout|under) (?:the )?(?:whole |entire |reviewed |pinned |checked-out |rest of the )?(?:code|app|source|sources)\b(?![ -](?:file|files|change|diff)\b)`,
	String.raw`\bno other files?\b(?! (?:in|of) (?:the|this) (?:change|diff|commit|pull request)\b)[^.;]{0,30}\b(?:references?|imports?|calls?|uses?|instantiates?|consumes?|wires?|depends? on|handles?|catches?|validates?)\b|\b(?:referenced|imported|called|used|instantiated|consumed|handled) (?:by|from|in) no other files?\b|\breferences from other files\b`,
	String.raw`(?<!from )\b(?:the|this) (?:whole |entire |reviewed |pinned )?(?:repository|repo|codebase|code base|checkout)\b(?! (?:method|call|class|interface|layer|bean|query|lookup|result|field|object|instance|step|action|policy|settings?)s?\b)[^.]{0,40}\b(?:contains no|has no|holds no|defines no|declares no|registers no|lacks?|never|does not|doesn't)\b|\b(?:the|this) (?:project|application)\b(?![ -](?:code|manifest|inventory|policy|board|tracker)\b)[^.]{0,40}\b(?:defines no|declares no|registers no|never)\b`,
	String.raw`\b(?:nothing else|nothing in the (?:project|application|code ?base|repository|repo|checkout)|no (?:other )?(?:code|callers?)(?! path| (?:in|of)\b)|none of (?:the|its) callers)\b[^.]{0,60}\b(?:catch(?:es)?|handles?)\b(?!\()`,
	String.raw`\b(?:the|its) only (?:unit |integration |end-to-end )?tests? (?:of|for|that (?:covers?|exercises?|checks?))\b(?! from (?:the|this) (?:same )?(?:change|diff|commit|pull request|merge request|patch|MR|PR)\b)(?![^.;]{0,60}\b(?:in|of) (?:the|this) (?:same |whole |entire |reviewed |pinned )?(?:change|diff|commit|pull request|merge request|patch|MR|PR)\b)|(?:(?<!\b(?:change|diff|commit|pull request|merge request|patch|MR|PR)\b[^.;]{0,40}\b(?:contains?|has|adds?|touches?|modif(?:y|ies)|shows?|includes?|carries|changes?) (?:no [^.;,]{1,30}, )?(?:no [^.;,]{1,30}, )?(?:no [^.;,]{1,30}, )?)\bno |\bno other )(?:unit |integration |end-to-end )?tests?\b(?! from (?:the|this) (?:same )?(?:change|diff|commit|pull request|merge request|patch|MR|PR)\b)(?![^.;]{0,60}\b(?:in|of) (?:the|this) (?:same |whole |entire |reviewed |pinned )?(?:change|diff|commit|pull request|merge request|patch|MR|PR)\b)[^.;]{0,30}\b(?:covers?|exercises?|tests\b|test\b(?!,| (?:file|hunk|annotation|case|suite|target|assertion|method|block)s?\b)|checks?|asserts?|verif(?:y|ies)|reach(?:es)?)\b|\b(?:covered|tested|exercised) by no other tests?\b`,
];
export const ABSENCE_DISCLAIMER = String.raw`\b(?:did|does|do|could|can|would)(?: not|n't) (?:\w+ ){0,1}?(?:establish|inspect|examine|search|judge)\w*\b|\bnot (?:established|inspected|examined|searched|judged)\b|\bwithout (?:establishing|inspecting|examining|searching|judging)\b|\bnot that\b|\b(?:was|were) not (?:examined|inspected|judged)\b|\bno (?:[\w-]+ ){0,8}?(?:was|were) (?:examined|inspected|judged)\b`;
export const ABSENCE_CLAUSE_END = String.raw`(?<=[.;:])[ \t\r\n\u00A0]+|,[ \t\r\n\u00A0]+(?=(?:but|and|so|yet|while|though|although)[ \t\r\n\u00A0])|[ \t\r\n\u00A0]+[—–-][ \t\r\n\u00A0]+|[ \t\r\n\u00A0]*[()][ \t\r\n\u00A0]*`;
/** What `AbsenceClaims.java` reads as a plain search and as words that name no subject. */
export const ABSENCE_PLAIN_SEARCH = String.raw`(?:\(\?i\))?(?:\\b)?[\p{L}\p{N}_-]+(?:\\b)?(?:\|(?:\\b)?[\p{L}\p{N}_-]+(?:\\b)?)*`;
/** Words that make a claim about a category of things rather than the words that the search held. */
export const ABSENCE_CATEGORY = String.raw`\b(?:vocabular(?:y|ies)|terminology|concepts?|constructs?|notions?|any (?:kind|sort|form) of|of any (?:kind|sort|form)|(?:kinds?|sorts?) of)\b|\b[\p{L}\p{N}]+-related\b`;
/** Where a claim's negation starts its scope: a list before it names no absent subject. */
export const ABSENCE_NEGATION = String.raw`\b(?:no|none|neither|nothing|not|nowhere|never|lacks?|without|missing|absent)\b|n['\u2019]t\b`;
/** The items of a list of subjects inside one claim: "no A, B or C". */
export const ABSENCE_LIST_ITEM = String.raw`,[ \t\r\n\u00A0]*(?:(?:and|or|nor)[ \t\r\n\u00A0]+)?|[ \t\r\n\u00A0]+(?:or|nor)[ \t\r\n\u00A0]+`;
/** Words that take a negated clause past the lines a result cites. They are wider than the markers. */
export const ABSENCE_REPOSITORY_WIDE = String.raw`\b(?:no other|nothing|nobody|nowhere|anywhere|elsewhere|no (?:files?|callers?|code|class(?:es)?|modules?|components?|services?)|exists|was found)\b`;
export const ABSENCE_GENERIC_WORDS = [
	"a",
	"across",
	"an",
	"and",
	"any",
	"anywhere",
	"app",
	"application",
	"are",
	"as",
	"at",
	"base",
	"be",
	"by",
	"call",
	"caller",
	"catch",
	"check",
	"checked",
	"checkout",
	"class",
	"code",
	"codebase",
	"commit",
	"consume",
	"contain",
	"declare",
	"define",
	"depend",
	"diff",
	"do",
	"does",
	"doesn",
	"else",
	"elsewhere",
	"entire",
	"exist",
	"file",
	"find",
	"for",
	"found",
	"from",
	"function",
	"handle",
	"has",
	"hasn",
	"have",
	"helper",
	"hold",
	"import",
	"in",
	"instantiate",
	"into",
	"is",
	"isn",
	"it",
	"its",
	"lack",
	"logic",
	"mechanism",
	"method",
	"missing",
	"never",
	"no",
	"none",
	"not",
	"nothing",
	"nowhere",
	"of",
	"on",
	"one",
	"only",
	"or",
	"other",
	"out",
	"path",
	"pinned",
	"project",
	"pull",
	"reference",
	"register",
	"repo",
	"repository",
	"request",
	"rest",
	"reviewed",
	"search",
	"source",
	"sources",
	"src",
	"such",
	"that",
	"the",
	"there",
	"thing",
	"this",
	"throughout",
	"to",
	"tree",
	"under",
	"use",
	"used",
	"using",
	"validate",
	"value",
	"was",
	"were",
	"whole",
	"wire",
	"with",
	"assert",
	"cover",
	"end",
	"exercise",
	"integration",
	"reach",
	"test",
	"unit",
	"verify",
	"without",
];
const ABSENCE_PATTERNS = ABSENCE_MARKERS.map((marker) => new RegExp(marker, "iu"));
const DISCLAIMER = new RegExp(ABSENCE_DISCLAIMER, "iu");
const CLAUSE_END = new RegExp(ABSENCE_CLAUSE_END, "u");
const CATEGORY = new RegExp(ABSENCE_CATEGORY, "iu");
const LIST_ITEM = new RegExp(ABSENCE_LIST_ITEM, "iu");
const NEGATION = new RegExp(ABSENCE_NEGATION, "iu");
const REPOSITORY_WIDE = new RegExp(ABSENCE_REPOSITORY_WIDE, "iu");
/** A clause that only ends a list, as "and C" ends "no A, B, and C". */
const LIST_END = /^(?:and|or|nor)[ \t\r\n\u00A0]+/iu;
/** A clause that a sentence end, not a comma, split off: no list goes on past it. */
const SENTENCE_END = /[.;:]$/u;

const PLAIN_SEARCH = new RegExp(`^(?:${ABSENCE_PLAIN_SEARCH})$`, "u");
/** What a plain search does not hold, once its leading flag and its word boundaries are gone. */
const OTHER_SYNTAX = /[^\p{L}\p{N}_|-]/gu;
const SYNTAX_NAMES: Readonly<Record<string, string>> = {
	" ": "a space",
	"/": "a slash",
	"\\": "a backslash",
	".": "a dot",
	"(": "a bracket",
	")": "a bracket",
	"[": "a bracket",
	"]": "a bracket",
	"{": "a bracket",
	"}": "a bracket",
};
const WORD_BREAK = /(?<=\p{Ll})(?=\p{Lu})|[^\p{L}\p{N}]+/u;
const TOKEN_BREAK = /[^\p{L}\p{N}_-]+/u;
const WORD_CHARACTER = /[\p{Alphabetic}\p{M}\p{Nd}\p{Pc}\p{Join_Control}]/u;

/** Normalizes generic vocabulary forms, as in `AbsenceClaims.java`; search matching keeps the spelling. */
function stem(word: string): string {
	let stemmed = word.toLowerCase();
	if (stemmed.length > 4 && stemmed.endsWith("ies")) {
		stemmed = `${stemmed.slice(0, -3)}y`;
	} else if (stemmed.length > 5 && stemmed.endsWith("ing")) {
		stemmed = stemmed.slice(0, -3);
	} else if (stemmed.length > 4 && (stemmed.endsWith("ed") || stemmed.endsWith("es"))) {
		stemmed = stemmed.slice(0, -2);
	} else if (stemmed.length > 3 && stemmed.endsWith("s")) {
		stemmed = stemmed.slice(0, -1);
	}
	return stemmed.length > 3 && stemmed.endsWith("e") ? stemmed.slice(0, -1) : stemmed;
}

const GENERIC = new Set(ABSENCE_GENERIC_WORDS.map(stem));
const wordsOf = (text: string) =>
	text
		.split(WORD_BREAK)
		.filter(Boolean)
		.map((word) => word.toLowerCase());
const content = (text: string) =>
	[...new Set(wordsOf(text).map(stem))].filter((word) => word.length >= 3 && !GENERIC.has(word));

interface SearchTerm {
	word: string;
	ignoresCase: boolean;
	leadingBoundary: boolean;
	bounded: boolean;
}

function termsOf(pattern: string): SearchTerm[] {
	if (!PLAIN_SEARCH.test(pattern)) {
		return [];
	}
	const ignoresCase = pattern.startsWith("(?i)");
	return pattern
		.replace("(?i)", "")
		.split("|")
		.map((word) => ({
			word: word.replaceAll(String.raw`\b`, ""),
			ignoresCase,
			leadingBoundary: word.startsWith(String.raw`\b`),
			bounded: word.endsWith(String.raw`\b`),
		}))
		.filter(({ word }) => content(word).length > 0 && !/^[_-]|[_-]$/u.test(word));
}

/**
 * Why a search names nothing, in words that tell the session what to change; undefined when it names a word.
 * `AbsenceClaims.java` gives the same reasons at admission, and `search-count-cases.json` holds on both sides.
 */
export function uncountedSearch(pattern: string): string | undefined {
	if (PLAIN_SEARCH.test(pattern)) {
		return termsOf(pattern).length === 0
			? "each of its words is too short, too general, or starts or ends with _ or -"
			: undefined;
	}
	const words = withoutFlag(pattern).replaceAll(String.raw`\b`, "");
	const other = [
		...new Set(
			(words.match(OTHER_SYNTAX) ?? []).map(
				(found) => SYNTAX_NAMES[found] ?? `the character "${found}"`,
			),
		),
	].slice(0, 3);
	return other.length === 0
		? "it is not a list of single words"
		: `it holds ${other.join(" and ")}`;
}

/** A pattern without its leading flag, which can stand for an option that the session gave the grep tool. */
function withoutFlag(pattern: string): string {
	return pattern.startsWith("(?i)") ? pattern.slice("(?i)".length) : pattern;
}

/**
 * Whether a search for `term` finds these words. It runs over them in order, past a separator only where one word
 * ends, and ends inside the last. It starts and ends at a word that names a subject,
 * so that a prefix of a generic word names nothing.
 */
function finds(term: SearchTerm, words: readonly string[]): boolean {
	const search = term.word.toLowerCase();
	return words.some((start, first) => {
		if (GENERIC.has(stem(start))) {
			return false;
		}
		let at = 0;
		for (const word of words.slice(first)) {
			if (at >= search.length) {
				return false;
			}
			const rest = search.slice(at);
			const ends = term.bounded ? rest === word : word.startsWith(rest);
			if (rest.length >= 3 && ends && !GENERIC.has(stem(word))) {
				return true;
			}
			if (!rest.startsWith(word)) {
				return false;
			}
			at += word.length;
			if (at < search.length && "_-".includes(search.charAt(at))) {
				at += 1;
			}
		}
		return false;
	});
}

/** Regex word boundaries count code points, not grapheme clusters. */
function codePoints(text: string): string[] {
	return text.match(/./gsu) ?? [];
}

/** Ripgrep's Unicode word boundary applies to the original identifier, before wordsOf splits it. */
function boundaryAt(text: string, at: number): boolean {
	const before = codePoints(text.slice(Math.max(0, at - 2), at)).at(-1) ?? "";
	const after = codePoints(text.slice(at, at + 2)).at(0) ?? "";
	return WORD_CHARACTER.test(before) !== WORD_CHARACTER.test(after);
}

function boundedFinds(term: SearchTerm, text: string): boolean {
	const points = codePoints(text);
	const { length } = codePoints(term.word);
	const word = term.ignoresCase ? term.word.toLowerCase() : term.word;
	for (
		let first = 0, at = 0;
		first <= points.length - length;
		at += (points[first] ?? "").length, first += 1
	) {
		if (term.leadingBoundary && !boundaryAt(text, at)) {
			continue;
		}
		// Keep the original character count: lowercasing İ must not join extra pattern positions.
		const original = points.slice(first, first + length).join("");
		const selected = term.ignoresCase ? original.toLowerCase() : original;
		if (selected === word && (!term.bounded || boundaryAt(text, at + original.length))) {
			return true;
		}
	}
	return false;
}

function holdsTerm(terms: readonly SearchTerm[], text: string): boolean {
	const words = wordsOf(text);
	const tokens = text.split(TOKEN_BREAK);
	const folded = new Set(tokens.map((token) => token.toLowerCase()));
	return terms.some((term) => {
		const names = term.ignoresCase
			? folded.has(term.word.toLowerCase()) || finds(term, words)
			: tokens.includes(term.word);
		return names && (!(term.leadingBoundary || term.bounded) || boundedFinds(term, text));
	});
}

const claimed = (clause: string) =>
	!DISCLAIMER.test(clause) && ABSENCE_PATTERNS.some((pattern) => pattern.test(clause));

/** Whether a text says the repository lacks something, clause by clause. */
export function claimsAbsence(text: string): boolean {
	return text.split(CLAUSE_END).some(claimed);
}

/**
 * The two signals of a problem that states a part of the work that the review did not read: a summary marker and a
 * read phrase in the explanation. `docs/contributor/practice-review-pipeline.mdx` owns the rule, and
 * `UnconfirmedProblems.java` holds the same markers.
 */
export const UNCONFIRMED_SUMMARY_MARKERS = [
	String.raw`\b(?:I|we)\b[^.;]{0,30}?(?:\b(?:did|could|have)(?: not|n['\u2019]t)|\bcannot|\bcan['\u2019]t|\b(?:was|were|am) (?:not able|unable) to) (?:yet )?(?:\w+ )?(?:read|open|verify|confirm|check|inspect|examine|settle|tell|determine|establish|trace)\b`,
	String.raw`\b(?:claims?|statements?|guarantees?)\b[^.;]{0,60}\b(?:is|are|remains?|was|were) (?:still )?(?:unverified|unconfirmed|unsettled|not (?:yet )?(?:been )?(?:verified|confirmed|settled|established))\b(?! by (?!(?:this|the) review\b|me\b|us\b))`,
	String.raw`^(?=[\s\S]*?\b(?:unverified|unconfirmed|unread|unsettled|unexamined|uninspected|not (?:yet )?(?:been )?(?:verified|confirmed|settled|read|opened|inspected|examined|established|traced)|could(?: not|n['\u2019]t) be (?:verified|confirmed|settled|read|opened|inspected|examined|established|determined))\b(?! by (?!(?:this|the) review\b|me\b|us\b)))(?=[\s\S]*?(?:\b\d+ (?:of|out of) (?:the |its |all )?\d+\b|\bremaining\b|\bthe rest\b|\bat this (?:head|commit|revision)\b|\b(?:in|by) (?:this|the) review\b|\bby (?:me|us)\b))`,
];
export const UNREAD_PART_MARKERS = [
	String.raw`\b(?:was|were)(?: not|n['\u2019]t) (?:yet )?(?:read|opened|inspected)\b(?! by (?!(?:this|the) review\b|me\b|us\b))`,
	String.raw`\b(?:has|have|had)(?: not|n['\u2019]t) (?:yet )?(?:been )?(?:read|opened|inspected)\b(?! by (?!(?:this|the) review\b|me\b|us\b))`,
	String.raw`\b(?:I|we|this review|the review|this session|the session)\b[^.;]{0,20}?\b(?:did|could)(?: not|n['\u2019]t) (?:yet )?(?:\w+ )?(?:read|open|inspect)\b`,
	String.raw`\bleft (?:unread|unopened|uninspected)\b`,
];
const UNCONFIRMED_SUMMARY_PATTERNS = UNCONFIRMED_SUMMARY_MARKERS.map(
	(marker) => new RegExp(marker, "iu"),
);
const UNREAD_PART_PATTERNS = UNREAD_PART_MARKERS.map((marker) => new RegExp(marker, "iu"));

/** The clause of the summary that states the part, if the explanation says the review did not read it. */
export function uncheckedPart(problem: {
	readonly summary: string;
	readonly explanation: string;
}): string | undefined {
	if (!UNREAD_PART_PATTERNS.some((pattern) => pattern.test(problem.explanation))) {
		return undefined;
	}
	return problem.summary
		.split(CLAUSE_END)
		.find((clause) => UNCONFIRMED_SUMMARY_PATTERNS.some((pattern) => pattern.test(clause)))
		?.trim();
}

/** The texts of a result that the absence check reads. */
function textsOf(submission: AbsenceCheckInput): string[] {
	const { search, inapplicability, openQuestions = [] } = submission.evidence;
	return [
		submission.summary,
		submission.explanation,
		...(submission.problems ?? []).flatMap((problem) => [
			problem.summary,
			problem.explanation,
			problem.nextStep ?? "",
			problem.basis.explanation,
		]),
		submission.example?.note ?? "",
		search?.lookedFor ?? "",
		search?.boundary ?? "",
		search?.hits ?? "",
		inapplicability?.prerequisite ?? "",
		inapplicability?.ruledOutBy ?? "",
		inapplicability?.hits ?? "",
		...openQuestions.flatMap((question) => [question.openQuestion, question.wouldSettleIt]),
	];
}

/**
 * The first claim that the patterns of a result's searches do not name: each clause that says something is absent, or
 * with no such clause and the checkout named as consulted, what the result looked for. `AbsenceClaims.java` decides
 * the same at admission.
 */
export function unsearchedClaim(
	subject: string,
	texts: readonly string[],
	patterns: readonly string[],
	consulted: boolean,
): string | undefined {
	return firstUnsearched(subject, texts, patterns, consulted)?.text;
}

function firstUnsearched(
	subject: string,
	texts: readonly string[],
	patterns: readonly string[],
	consulted: boolean,
): Claim | undefined {
	const terms = patterns.flatMap(termsOf);
	for (const claim of claimsOf(subject, texts, consulted)) {
		if (!backs(terms, claim)) {
			return claim;
		}
		const item =
			claim.absent || listItems(claim.text).every((part) => holdsTerm(terms, part))
				? undefined
				: describedItems(claim.text, texts).find((described) => !holdsTerm(terms, described));
		if (item !== undefined) {
			return { text: item, subject: false, absent: true };
		}
	}
	return undefined;
}

/**
 * The items of what a result looked for that the result itself lists as absent beyond its cited lines, in a clause that
 * no marker matches: "No other file sets a retry or timeout" for "a retry or timeout for the upload". One such item
 * says nothing that the search for the description does not already back, and neither does any when the searches name
 * each item of the description: what follows a comma can then be an explanation. A clause that uses other words than
 * the description, or that the clause split cuts, is not caught. `AbsenceClaims.java` reads the same items.
 */
function describedItems(description: string, texts: readonly string[]): string[] {
	const described = new Set(content(description));
	return texts
		.flatMap((text) => text.split(CLAUSE_END))
		.filter(
			(clause) => !DISCLAIMER.test(clause) && NEGATION.test(clause) && REPOSITORY_WIDE.test(clause),
		)
		.map((clause) =>
			listItems(clause).filter((item) => content(item).some((word) => described.has(word))),
		)
		.filter((items) => items.length > 1)
		.flat();
}

/**
 * Whether a search backs one claim. A claim may be no broader than its search: one about a category, such as "no
 * persistence vocabulary", is backed by no plain search, and one that lists its subjects needs a searched word for
 * each. What a result looked for describes its search, so one searched word backs it, unless it holds a negation or
 * stands in for a clause that says something is absent. `AbsenceClaims.java` decides the same at admission.
 */
function backs(terms: readonly SearchTerm[], { text, absent }: Claim): boolean {
	if (CATEGORY.test(text)) {
		return false;
	}
	const items = absent ? listItems(text) : [];
	return items.length < 2 ? holdsTerm(terms, text) : items.every((item) => holdsTerm(terms, item));
}

/** The subjects that a claim lists after its negation, each with content words. */
function listItems(claim: string): string[] {
	return scopeOf(claim)
		.split(LIST_ITEM)
		.filter((item) => content(item).length > 0);
}

/** A claim from its negation on, or all of it without one. */
function scopeOf(claim: string): string {
	const negation = NEGATION.exec(claim);
	return negation === null ? claim : claim.slice(negation.index);
}

/**
 * The session's own search patterns, as an ask quotes them, each with the reason if it does not count: plain ones
 * first, because only they name anything, then at most five, each cut to 120 code points.
 */
function searchList(patterns: readonly string[]): string {
	const unique = [...new Set(patterns.filter((pattern) => pattern !== ""))].toSorted(
		(a, b) => Number(!PLAIN_SEARCH.test(a)) - Number(!PLAIN_SEARCH.test(b)),
	);
	const shown = unique.slice(0, 5).map((pattern) => {
		const points = codePoints(pattern);
		const quoted = `"${points.length > 120 ? `${points.slice(0, 120).join("")}…` : pattern}"`;
		const reason = uncountedSearch(pattern);
		return reason === undefined ? quoted : `${quoted} (does not count, because ${reason})`;
	});
	return unique.length > shown.length
		? `${shown.join(", ")} and ${String(unique.length - shown.length)} more`
		: shown.join(", ");
}

/** The first claim that a search with matches names: the result must then say what they are. */
export function claimWithHits(
	subject: string,
	texts: readonly string[],
	patternsWithMatches: readonly string[],
	consulted: boolean,
): string | undefined {
	const terms = patternsWithMatches.flatMap(termsOf);
	return claimsOf(subject, texts, consulted).find((claim) => holdsTerm(terms, claim.text))?.text;
}

/** Where the ask points the session for a claim: the clause itself, or the field that the claim's subject came from. */
function claimField(claim: Claim, searched: boolean, inapplicable: boolean): string {
	if (!claim.subject) {
		return "this claim";
	}
	if (searched) {
		return "evidence.search.lookedFor";
	}
	return inapplicable ? "evidence.inapplicability.prerequisite" : "the summary";
}

/**
 * A claim's text, whether it is the subject (what the result looked for, in place of a clause's own words), and whether
 * a clause of the result, or a negation in what it looked for, says that it is absent.
 */
interface Claim {
	text: string;
	subject: boolean;
	absent: boolean;
}

/** The text of each claim: a clause that names its own subject, or else what the result looked for. */
function claimsOf(subject: string, texts: readonly string[], consulted: boolean): Claim[] {
	const clauses = texts
		.flatMap(claimedClauses)
		.map((clause) =>
			content(clause).length === 0
				? { text: subject, subject: true, absent: true }
				: { text: clause, subject: false, absent: true },
		);
	return clauses.length === 0 && consulted
		? [{ text: subject, subject: true, absent: NEGATION.test(subject) }]
		: clauses;
}

/**
 * The clauses of a text that say something is absent. The clause split ends "no A, B, and C" before "and C", so the
 * last subject of a claim's list is a claim of its own. It is added, never joined, so that it cannot back the claim
 * before it. `AbsenceClaims.java` reads the same claims.
 */
function claimedClauses(text: string): string[] {
	const claims: string[] = [];
	let listOpen = false;
	for (const clause of text.split(CLAUSE_END)) {
		if (claimed(clause)) {
			claims.push(clause);
			listOpen = scopeOf(clause).includes(",") && !SENTENCE_END.test(clause);
			continue;
		}
		const end = LIST_END.exec(clause);
		const item = end === null ? "" : clause.slice(end[0].length);
		if (listOpen && content(item).length > 0) {
			claims.push(item);
		}
		listOpen = false;
	}
	return claims;
}

/** The texts and warrants of a submission that the absence check reads, as the candidate carries them. */
export interface AbsenceCheckInput {
	outcome: string;
	summary: string;
	explanation: string;
	problems?: readonly {
		summary: string;
		explanation: string;
		nextStep?: string;
		basis: { explanation: string };
	}[];
	example?: { note: string };
	evidence: {
		search?: { consulted: readonly string[]; lookedFor: string; boundary: string; hits?: string };
		inapplicability?: {
			consulted: readonly string[];
			prerequisite: string;
			ruledOutBy: string;
			hits?: string;
		};
		openQuestions?: readonly { openQuestion: string; wouldSettleIt: string }[];
	};
}

/**
 * The work's checkout as the absence check sees it: its root when the capture holds it, and whether it holds all of
 * it. Undefined when the review reads no checkout at all.
 */
export interface CheckoutState {
	root?: string;
	complete: boolean;
}

/** Why a submission that rests on the checkout cannot be recorded yet. */
export interface UnreadCheckoutClaim {
	text: string;
	/** The session did search the checkout, but for something else, or its search found matches. */
	kind?: "untied" | "hits";
}

/**
 * What to ask a scan whose result reads as if the repository lacks something beyond its cited lines. A scan reads files
 * and has no search, so nothing it reads can show that. The markers also match a quoted policy or a class called
 * repository, so this only asks: the session decides, and admission withholds nothing for it. A next step tells the
 * reader what to do and claims nothing.
 */
export function scanAbsenceQuestion(submission: AbsenceCheckInput): string | undefined {
	// A could-not-determine result says nothing about the work.
	if (submission.outcome === "COULD_NOT_DETERMINE") {
		return undefined;
	}
	const problems = submission.problems?.map(({ nextStep: _nextStep, ...problem }) => problem);
	const claims = textsOf({ ...submission, problems })
		.flatMap((text) => text.split(CLAUSE_END))
		.filter(claimed)
		.map((clause) => `"${clause}"`);
	return claims.length === 0
		? undefined
		: `the result is kept, with one question. It seems to say what the rest of the repository lacks: ${[...new Set(claims)].join(", ")}. A scan has no search, so a read of files cannot show that. If the cited lines show it, leave it. Otherwise remove it, keep what the cited lines show, and submit the whole result again.`;
}

/**
 * A submission whose search for something missing, or whose ruling-out of a prerequisite, names the repository tree
 * needs a search of the whole checkout in this session: a complete read of one file is a complete source of that file,
 * not of the tree (ADR 0064 § Absence). A submission of a review that reads a checkout, whose words say the repository
 * lacks something, needs the same. Without a checkout captured whole, no search can show it. The session is asked once
 * per practice (`ask`), once more when its search names something else (`askUntied`), and once more when that search found matches (`askHits`); a resubmission goes to admission, which withholds such a result, so a session that cannot
 * repair it does not spend the practice's refusals.
 */
export function unreadCheckoutClaim(
	submission: AbsenceCheckInput,
	coverage: Coverage,
	{
		checkout,
		ask,
		askUntied = ask,
		askHits = ask,
	}: { checkout?: CheckoutState; ask: boolean; askUntied?: boolean; askHits?: boolean },
): UnreadCheckoutClaim | undefined {
	const receipts = coverage.receipts.filter(
		(receipt) =>
			receipt.sourceKind === TREE_SOURCE && receipt.status === "SEARCHED" && receipt.path === ".",
	);
	const searches = receipts.map((receipt) => receipt.pattern ?? "");
	const withMatches = receipts
		.filter((receipt) => receipt.matches !== 0)
		.map((receipt) => receipt.pattern ?? "");
	// A could-not-determine result says nothing about the work.
	if (submission.outcome === "COULD_NOT_DETERMINE") {
		return undefined;
	}
	const { search, inapplicability } = submission.evidence;
	const consulted = [...(search?.consulted ?? []), ...(inapplicability?.consulted ?? [])].includes(
		TREE_SOURCE,
	);
	const byWords = !consulted && checkout !== undefined && textsOf(submission).some(claimsAbsence);
	const subject = search?.lookedFor ?? inapplicability?.prerequisite ?? submission.summary;
	if (!consulted && !byWords) {
		return undefined;
	}
	if (searches.length > 0) {
		const unsearched = firstUnsearched(subject, textsOf(submission), searches, consulted);
		if (unsearched !== undefined) {
			if (!askUntied) {
				return undefined;
			}
			if (CATEGORY.test(unsearched.text)) {
				return {
					kind: "untied",
					text: `this claim says a whole category is absent: "${unsearched.text}". No search can show that, because the category also takes forms whose words a search does not hold, such as annotations, framework types and configuration keys. Reword ${claimField(unsearched, search !== undefined, inapplicability !== undefined)} to say which words no file contains, as in "no file contains the words persisted, contract or auth", or remove the claim and keep only what the cited lines show.`,
				};
			}
			// The model reads the quoted words as prose; it must hear which field they are and what it did search.
			const field = claimField(unsearched, search !== undefined, inapplicability !== undefined);
			return {
				kind: "untied",
				text: `no search of the whole checkout names what ${field} says is absent: "${unsearched.text}". Your searches of the checkout were ${searchList(searches)}, and a search names only the plain words of its pattern. Either reword ${field} to hold a word of the search that looked for it, or call the grep tool with ignoreCase and a plain word that ${field} holds, alternatives joined by |. Never add a word that you searched for something else. Search with single words: a pattern with a space, a slash, a dot, a bracket or any other syntax names nothing. If you can do neither, remove the claim and keep only what the cited lines show.`,
			};
		}
		const unexplained = claimWithHits(subject, textsOf(submission), withMatches, consulted);
		const account = search?.hits ?? inapplicability?.hits;
		if (unexplained === undefined || (account?.trim().length ?? 0) > 0) {
			return undefined;
		}
		return askHits
			? {
					kind: "hits",
					text: `a search that names this claim found matches: "${unexplained}". A match can show that the thing exists. Read the matches, then ${inapplicability === undefined ? "add evidence.search with consulted, lookedFor, boundary and hits" : "add evidence.inapplicability.hits"}, where hits says what the matches are and why they do not show the thing. Or remove the claim and keep only what the cited lines show.`,
				}
			: undefined;
	}
	if (!ask) {
		return undefined;
	}
	const claim = consulted
		? `this result names ${TREE_SOURCE} as searched`
		: "this result says the repository lacks something beyond the cited lines";
	const remove = "Remove that claim and keep only what the cited lines show, then submit again.";
	if (checkout?.root === undefined) {
		return { text: `${claim}, but this work has no checkout to search. ${remove}` };
	}
	if (!checkout.complete) {
		return {
			text: `${claim}, but this checkout was captured only in part, so no search of it can show what the repository lacks. ${remove}`,
		};
	}
	const first = textsOf(submission)
		.flatMap((text) => text.split(CLAUSE_END))
		.find(claimed);
	const exit = consulted
		? `If your search covered only the selected or cited lines, name the source that holds them, such as scm.pull-request.diff, in place of ${TREE_SOURCE}.`
		: "If you cannot, remove the claim about the rest of the repository and keep only what the cited lines show.";
	return {
		// A grep in bash runs, but it leaves no receipt that admission can read, so the model must hear which tool counts.
		text: `${claim}${first === undefined ? "" : `: "${first}"`}, but this session ran no search of the whole checkout. Call the grep tool, not grep in bash, with ignoreCase, a plain word that the claim holds, alternatives joined by |, and path "${checkout.root}", without a glob. Search with single words: a pattern with a space, a slash, a dot, a bracket or any other syntax names nothing, and a search in bash proves nothing to admission. If the search is cut, raise limit or use a longer word of the claim. Or reword the claim to name what you searched for. ${exit}`,
	};
}
