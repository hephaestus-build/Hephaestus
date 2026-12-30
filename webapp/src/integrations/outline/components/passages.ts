const listItem = /^(?:[-*+]|\d+[.)])\s/u;
const fence = /^\s*(?:```|~~~)/u;

/**
 * The blocks of a Markdown text, split at blank lines. A fenced block, a list with blank lines
 * between its items, and an indented continuation each stay whole. Each block still renders on its own.
 */
export function passages(text: string) {
	const blocks: string[] = [];
	let lines: string[] = [];
	let fenced = false;
	let gap = false;
	for (const line of text.replaceAll(/\r\n?/gu, "\n").split("\n")) {
		if (fence.test(line)) {
			fenced = !fenced;
		} else if (!fenced && line.trim() === "") {
			gap = lines.length > 0;
			continue;
		}
		if (gap) {
			const continues = /^\s/u.test(line) || (listItem.test(line) && listItem.test(lines[0] ?? ""));
			if (continues) {
				lines.push("");
			} else {
				blocks.push(lines.join("\n"));
				lines = [];
			}
			gap = false;
		}
		lines.push(line);
	}
	if (lines.length > 0) {
		blocks.push(lines.join("\n"));
	}
	return blocks;
}

const heading = /^(?<marks>#{1,6})\s+(?<words>.*?)\s*#*\s*$/u;

/** A heading's own words, as the `passage:` anchor names it. */
export function headingText(block: string) {
	return block.includes("\n") ? undefined : heading.exec(block)?.groups?.words;
}

/** The first heading with these words, and the blocks under it up to the next heading of its rank or above. */
export function passageUnder(text: string, name: string) {
	const blocks = passages(text);
	const start = blocks.findIndex((block) => headingText(block) === name.trim());
	const rank = heading.exec(blocks[start] ?? "")?.groups?.marks?.length;
	if (rank === undefined) {
		return;
	}
	const rest = blocks.slice(start + 1);
	const end = rest.findIndex((block) => {
		const next = block.includes("\n") ? undefined : heading.exec(block)?.groups?.marks?.length;
		return next !== undefined && next <= rank;
	});
	return [blocks[start] ?? "", ...(end === -1 ? rest : rest.slice(0, end))];
}

/** Each heading of the text in order, with its rank. A repeated heading keeps its first place only. */
export function contents(text: string) {
	const seen = new Set<string>();
	return passages(text).flatMap((block) => {
		const words = headingText(block);
		if (words === undefined || words === "" || seen.has(words)) {
			return [];
		}
		seen.add(words);
		return [{ words, rank: heading.exec(block)?.groups?.marks?.length ?? 1 }];
	});
}
