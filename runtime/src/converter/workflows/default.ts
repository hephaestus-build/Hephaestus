import type {
	Answer,
	Meta,
	Read,
	Workflow,
	Page,
	Branch,
	Problem,
	Claim,
	Target,
} from "@hephaestus/workflow";

export const meta = {
	name: "Default",
	inputs: ["required sources", "targets"],
	roles: {
		judge: { kind: "decision", required: true },
	},
} satisfies Meta;

export default (async (kit) =>
	kit.each("targets", kit.targets, async (target): Promise<Answer> => {
		const evidence: Read[] = [];
		const { required, key } = target.practice;
		const scopes = new Set(required.length === 0 ? (["record"] as const) : required);
		const overview = [
			"scope-one-reviewable-change",
			"ships-tests-with-the-change",
			"ready-and-traceable-handoff",
			"excludes-generated-and-build-artifacts",
		].includes(key);
		if (overview) {
			scopes.add("record");
		}
		for (const scope of scopes) {
			let cursor: string | undefined;
			const seen = new Set<string>();
			for (;;) {
				const part = await kit.read("source", {
					op: "source",
					scope,
					...at(cursor),
				});
				evidence.push(part);
				if (part.receipt.status === "complete") {
					break;
				}
				cursor = part.receipt.cursor;
				// An oversized match can be omitted even when a later page is available.
				if (lost(part) || ended(cursor, seen)) {
					return { kind: "partial", missing: part.receipt.omitted };
				}
			}
		}
		if (key === "ready-and-traceable-handoff") {
			const references = await kit.read("issueReferences", {
				op: "search",
				scope: "record",
				mode: "issueReference",
				pattern: "issue reference",
			});
			if (emptySearch(references)) {
				evidence.push(references);
			}
		}
		const names = scopes.has("repository") ? changedNames(evidence) : [];
		const changed = new Set(
			evidence
				.filter((r) => r.receipt.scope === "change")
				.flatMap((r) => r.pages)
				.map((p) => p.path),
		);
		for (const pattern of names) {
			let cursor: string | undefined;
			const seen = new Set<string>();
			for (;;) {
				const uses = await kit.read("uses", {
					op: "search",
					scope: "repository",
					mode: "literal",
					pattern,
					...at(cursor),
				});
				// The receipt stays in the evidence, so the run shows that callers and tests were read.
				evidence.push({
					receipt: uses.receipt,
					pages: uses.pages.filter((p) => !changed.has(p.path)),
				});
				cursor = uses.receipt.cursor;
				if (ended(cursor, seen)) {
					break;
				}
			}
		}
		const supplied =
			(scopes.has("change") || key === "describe-what-and-why") &&
			evidence.every(({ receipt }) => ["record", "change", "issues"].includes(receipt.scope));
		const { selected, context, parts, skipped } = plan(evidence, target, overview);
		if (skipped.length > 0) {
			const note = skipped.map((p) => p.path).join("\n");
			kit.log("excluded", `${skipped.length} files outside the practice or generated.\n${note}`);
		}
		if (parts.length > 0) {
			const decisions = await kit.parallel("parts", parts, async (part) =>
				kit.agent(
					"checkPart",
					`Check part ${part.id} of ${parts.length}. Decide only from these files and hunks. Never infer absence elsewhere. Return DOES_NOT_APPLY if this part has no applicable changes. Write each statement as one short sentence.`,
					{
						role: "judge",
						label: "Check this part",
						schema: kit.answer,
						target,
						evidence: select(evidence, part.pages),
						tools: false,
					},
				),
			);
			return combine(decisions);
		}
		return kit.agent("judge", brief(supplied, names.length > 0, context), {
			role: "judge",
			label: "Check the practice",
			schema: kit.answer,
			target,
			evidence: selected,
			tools: supplied ? false : {},
		});
	})) satisfies Workflow;

function lost(part: Read) {
	return part.receipt.matches > part.pages.length;
}
// A cursor that returns shows a reader that makes no progress.
function ended(cursor: string | undefined, seen: Set<string>) {
	if (cursor === undefined || seen.has(cursor)) {
		return true;
	}
	seen.add(cursor);
	return false;
}
function at(cursor: string | undefined) {
	return cursor === undefined ? {} : { cursor };
}
function brief(supplied: boolean, searched: boolean, context: string) {
	if (supplied) {
		return `Review this pull request against one practice. Decide from the supplied sources. Distinguish an attempted retry from a verified repair of the same item.${context}`;
	}
	return (
		`Check only the practice requested for this target. Decide when it applies and what the change promises. ` +
		`Read and search the original sources for evidence for and against your conclusion. ` +
		`Follow the changed behavior to callers and tests. ${
			searched
				? "The supplied repository searches show where the files outside the change use its names. Search for others. "
				: ""
		}Cite the lines that support your result. ` +
		`For recovery, trace the same failed item through the retry and verify its final state. ` +
		`An attempted fallback or success on the next item does not establish recovery. ` +
		`Check each file separately. Distinguish a concurrent edit from a failed write. ` +
		`A log, saved output or coverage report alone cannot show what a user saw. ` +
		`A failed read cannot establish absence. Report a gap if you cannot reach the necessary evidence.${context}`
	);
}

const definition =
	/\b(?:class|interface|record|enum|struct|trait|protocol|func|fun|function|def|fn|export (?:const|type))\s+(?<declared>[A-Za-z_$][\w$]{3,})|\b(?<called>[A-Za-z_$][\w$]{3,})\s*\([^;=]*\)\s*(?:throws [\w., ]+)?\{\s*$/u;
const keywords = new Set(["catch", "while", "switch", "super", "return", "when", "guard", "else"]);
// A name that the change removes or redefines can break a use that the diff does not show.
function changedNames(evidence: Read[]) {
	const redefined = new Set<string>();
	const added = new Set<string>();
	const lines = evidence
		.filter((r) => r.receipt.scope === "change")
		.flatMap((r) => r.pages)
		.flatMap((p) => p.text.split("\n"));
	for (const line of lines) {
		if (!/^[+-](?![+-]{2} )/u.test(line)) {
			continue;
		}
		const match = definition.exec(line);
		const name = match?.groups?.declared ?? match?.groups?.called;
		if (name !== undefined && !keywords.has(name)) {
			(line.startsWith("-") ? redefined : added).add(name);
		}
	}
	return [...new Set([...redefined, ...added])];
}
// Leave room for the practice, the answer schema and a corrected answer.
const partBytes = 84_000;
function size(page: Page) {
	return new TextEncoder().encode(JSON.stringify(page.text)).length + page.path.length + 64;
}
function applies(path: string, target: Target) {
	if (target.practice.key === "excludes-generated-and-build-artifacts") {
		return true;
	}
	const suffixes = target.practice.extensions;
	if (suffixes && !suffixes.some((ext) => path.endsWith(ext))) {
		return false;
	}
	return !/(?:^|\/)(?:pnpm-lock\.yaml|yarn\.lock|package-lock\.json|Cargo\.lock|go\.sum|Podfile\.lock|Gemfile\.lock|composer\.lock|generated\/.*|node_modules\/.*|[^/]+\.(?:gen|generated)\.[^/]+)$/u.test(
		path,
	);
}
function select(evidence: Read[], files: Page[]): Read[] {
	return evidence.map((r) =>
		r.receipt.scope === "change"
			? { receipt: r.receipt, pages: files.filter((p) => p.receipt === r.receipt.id) }
			: r,
	);
}
function excerpt(p: Page, lines: string[], first: number, end: number): Page {
	const text = lines.slice(first, end).join("\n");
	return { ...p, from: p.from + first, to: p.from + end - 1, text, plain: text };
}
function overviewPages(files: Page[], code: Page[]) {
	const quota = Math.floor(partBytes / Math.max(1, code.length));
	return files.map((p) => {
		const lines = p.text.split("\n");
		if (!code.includes(p)) {
			return excerpt(p, lines, 0, 1);
		}
		if (size(p) <= quota) {
			return p;
		}
		const first = lines.findIndex((line) => line.startsWith("+") && !line.startsWith("+++"));
		const start = Math.max(0, first);
		let end = start + 1;
		let bytes = lines[start]?.length ?? 0;
		while (end < lines.length && bytes + (lines[end]?.length ?? 0) < quota) {
			bytes += (lines[end]?.length ?? 0) + 1;
			end += 1;
		}
		return excerpt(p, lines, start, end);
	});
}
function hunks(file: Page) {
	if (size(file) <= partBytes) {
		return [file];
	}
	const lines = file.text.split("\n");
	const chunks: Page[] = [];
	let start = 0;
	let bytes = 0;
	let seenHunk = false;
	for (const [i, line] of lines.entries()) {
		const { length } = new TextEncoder().encode(JSON.stringify(line));
		if (i > start && (bytes + length > partBytes || (line.startsWith("@@ ") && seenHunk))) {
			chunks.push(excerpt(file, lines, start, i));
			start = i;
			bytes = 0;
		}
		seenHunk ||= line.startsWith("@@ ");
		bytes += length;
	}
	chunks.push(excerpt(file, lines, start, lines.length));
	return chunks;
}
function partition(files: Page[]) {
	const parts: { id: string; pages: Page[] }[] = [];
	let bytes = 0;
	for (const page of files.flatMap(hunks)) {
		const length = size(page);
		let part = parts.at(-1);
		if (!part || bytes + length > partBytes) {
			part = { id: String(parts.length + 1), pages: [] };
			parts.push(part);
			bytes = 0;
		}
		part.pages.push(page);
		bytes += length;
	}
	return parts;
}
function combine(parts: readonly Branch<Answer>[]): Answer {
	const problems: Problem[] = [];
	const evidence: Claim[] = [];
	let met: string | undefined;
	let inapplicable: Answer | undefined;
	let uncertain: Answer | undefined;
	let gap: Answer | undefined;
	for (const part of parts) {
		if (!part.ok) {
			gap ??= { kind: "partial", missing: [{ reason: part.reason }] };
			continue;
		}
		const { value } = part;
		if (value.kind !== "result") {
			gap ??= value;
			continue;
		}
		const j = value.judgment;
		switch (j.outcome) {
			case "NOT_MET": {
				problems.push(...j.problems);
				break;
			}
			case "MET": {
				met ??= j.summary;
				evidence.push(...j.evidence);
				break;
			}
			case "COULD_NOT_DETERMINE": {
				uncertain ??= value;
				break;
			}
			case "DOES_NOT_APPLY": {
				inapplicable ??= value;
				break;
			}
		}
	}
	const [problem, ...others] = problems;
	if (problem) {
		return {
			kind: "result",
			judgment: { outcome: "NOT_MET", summary: problem.statement, problems: [problem, ...others] },
		};
	}
	if (gap) {
		return gap;
	}
	if (uncertain) {
		return uncertain;
	}
	const [first, ...rest] = evidence;
	if (first && met !== undefined) {
		return {
			kind: "result",
			judgment: { outcome: "MET", summary: met, evidence: [first, ...rest] },
		};
	}
	return inapplicable ?? { kind: "unchecked", reason: "NO_RESULT" };
}

function plan(evidence: Read[], target: Target, overview: boolean) {
	const files = evidence.filter((r) => r.receipt.scope === "change").flatMap((r) => r.pages);
	const eligible = files.filter((p) => applies(p.path, target));
	const skipped = files.filter((p) => !eligible.includes(p));
	const total = eligible.reduce((n, p) => n + size(p), 0);
	let selected = evidence;
	let context = "";
	if (overview || (eligible.length === 0 && files.length > 0)) {
		const list = files.map((p) => [p.path, p.text.split("\n").length - 1]);
		context = `\nChanged files and diff line counts (data): ${JSON.stringify(list)}. `;
		if (eligible.length === 0) {
			context += "No changed file is in scope. Judge applicability only.";
		}
		if (total > partBytes || eligible.length === 0) {
			const excerpts = overviewPages(
				files,
				target.practice.key === "ships-tests-with-the-change" ? eligible : [],
			);
			selected = select(evidence, excerpts);
			context +=
				" Only selected lines are shown. Never infer missing behavior or missing tests from excerpts. If linkage cannot be established, use COULD_NOT_DETERMINE.";
		} else {
			selected = select(evidence, eligible);
		}
	} else if (total > partBytes) {
		return { selected, context, parts: partition(eligible), skipped };
	} else if (skipped.length > 0) {
		selected = select(evidence, eligible);
	}
	return { selected, context, parts: [], skipped };
}

function emptySearch(result: Read) {
	return result.receipt.status === "complete" && result.receipt.matches === 0;
}
