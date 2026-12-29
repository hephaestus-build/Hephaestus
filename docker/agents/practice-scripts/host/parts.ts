/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { createHash } from "node:crypto";

import { HUNK_HEADER } from "../kits/scm/diff-parser.ts";
import type { Part, Source } from "../lib/workflow.ts";

export function contextSize(tokens: number) {
	// Use three bytes per token. Keep 40% of the context for tools and the answer.
	const bytes = tokens * 3;
	return {
		part: Math.min(200_000, Math.floor(bytes / 2)),
		prompt: Math.floor(bytes * 0.6),
	};
}

export interface Section {
	path: string;
	source: Source;
	title: string;
	file?: string;
	start: number;
	lines: string[];
	diff?: boolean;
	board?: boolean;
	generated?: boolean;
	listing?: boolean;
}

interface Piece {
	path: string;
	source: Source;
	key: string;
	start: number;
	generated?: boolean;
	listing?: boolean;
	file: string;
	title: string;
	text: string;
}

export interface PackedPart extends Part {
	id: string;
	pieces: readonly Piece[];
}

function* fragments(line: string, limit: number): Generator<string> {
	let size = 0;
	let fragment = "";
	for (const character of line) {
		const bytes = Buffer.byteLength(character);
		if (size + bytes > limit) {
			yield fragment;
			fragment = "";
			size = 0;
		}
		fragment += character;
		size += bytes;
	}
	if (fragment !== "") {
		yield fragment;
	}
}

function* numbered(section: Section, limit: number): Generator<string> {
	let before = 0;
	let after = 0;
	let beforeLeft = 0;
	let afterLeft = 0;
	for (const [index, captured] of section.lines.entries()) {
		let prefix = `${section.start + index}|`;
		let line = captured;
		if (section.diff === true) {
			const hunk = HUNK_HEADER.exec(captured)?.groups;
			if (hunk !== undefined) {
				before = Number(hunk.oldStart);
				after = Number(hunk.newStart);
				beforeLeft = Number(hunk.oldCount ?? 1);
				afterLeft = Number(hunk.newCount ?? 1);
			} else if (beforeLeft > 0 || afterLeft > 0) {
				const sign = captured.charAt(0);
				if (sign === "+" || sign === "-" || sign === " ") {
					prefix = `${sign}${sign === "-" ? before : after}|`;
					line = captured.slice(1);
					const readBefore = Number(sign !== "+");
					const readAfter = Number(sign !== "-");
					before += readBefore;
					beforeLeft -= readBefore;
					after += readAfter;
					afterLeft -= readAfter;
				}
			}
		}
		const row = `${prefix} ${line}\n`;
		if (Buffer.byteLength(row) <= limit) {
			yield row;
			continue;
		}
		const first = `${prefix} (line continues): `;
		const next = `${prefix} (continued): `;
		const fragmentLimit = limit - Buffer.byteLength(first) - 1;
		let continuation = first;
		for (const fragment of fragments(line, fragmentLimit)) {
			yield `${continuation}${fragment}\n`;
			continuation = next;
		}
	}
}

function* split(section: Section, limit: number): Generator<Piece> {
	const heading = section.title.slice(0, 160).toWellFormed();
	const board =
		section.board === true ? "You see words, sections and connections, not the look.\n" : "";
	// An agent cites the path as it stands here, so it holds nothing but the path.
	const path = `Path: ${JSON.stringify(section.file ?? section.path)}\n`;
	const diff = section.file === undefined ? "" : `Diff: ${JSON.stringify(section.path)}\n`;
	const header =
		section.listing === true
			? JSON.stringify(section.path)
			: `${board}${path}${diff}Item: ${JSON.stringify(heading)}\n`;
	const headerBytes = Buffer.byteLength(header);
	if (headerBytes + 100 > limit) {
		throw new Error(`The path ${section.path} leaves no room for lines in a work part.`);
	}
	let text = "";
	let size = headerBytes;
	let sequence = 0;
	function piece() {
		const body = header + text;
		// The ordinal distinguishes identical fragments of the same original line.
		const key = createHash("sha256")
			.update(JSON.stringify([section.source, section.start, sequence, body]))
			.digest("hex");
		sequence += 1;
		return {
			path: section.path,
			start: section.start,
			generated: section.generated,
			listing: section.listing,
			file: section.file ?? section.path,
			source: section.source,
			title: heading,
			key,
			text: body,
		};
	}
	for (const row of numbered(section, limit - headerBytes)) {
		const bytes = Buffer.byteLength(row);
		if (size + bytes > limit && text !== "") {
			yield piece();
			text = "";
			size = headerBytes;
		}
		text += row;
		size += bytes;
	}
	if (text !== "" || section.listing === true) {
		yield piece();
	}
}

export function packParts(sections: readonly Section[], limit: number): PackedPart[] {
	const parts: PackedPart[] = [];
	let pieces: Piece[] = [];
	let size = 0;
	function close() {
		const first = pieces[0];
		if (first === undefined) {
			return;
		}
		const titles = [...new Set(pieces.map((piece) => piece.title))];
		parts.push({
			id: createHash("sha256")
				.update(pieces.map((piece) => piece.key).join(""))
				.digest("hex"),
			title: titles.length === 1 ? first.title : `${first.title} and ${titles.length - 1} more`,
			sources: [...new Set(pieces.map((piece) => piece.source))],
			paths: [...new Set(pieces.map((piece) => piece.file))],
			characters: pieces.reduce((sum, piece) => sum + piece.text.length, 0),
			pieces,
		});
		pieces = [];
		size = 0;
	}
	for (const section of sections) {
		for (const piece of split(section, limit)) {
			const bytes = Buffer.byteLength(piece.text);
			if (size + bytes > limit) {
				close();
			}
			pieces.push(piece);
			size += bytes;
		}
	}
	close();
	return parts;
}
