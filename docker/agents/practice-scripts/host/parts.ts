/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { createHash } from "node:crypto";

import type { Part } from "../lib/workflow.ts";

// Allow about 20k tokens of worst-case ASCII in a 32k context. Keep the rest for instructions and the answer.
export const PART_BYTES = 20_000;

export interface Section {
	path: string;
	source: string;
	title: string;
	start: number;
	lines: string[];
}

interface Piece {
	path: string;
	source: string;
	key: string;
	title: string;
	text: string;
}

export interface PackedPart extends Part {
	pieces: readonly Piece[];
}

function* split(section: Section): Generator<Piece> {
	let first = section.start;
	let text = "";
	const header = `Path: ${JSON.stringify(section.path)}\nItem: ${JSON.stringify(section.title)}\n`;
	let size = Buffer.byteLength(header);
	function piece() {
		const body = header + text;
		const key = createHash("sha256").update(section.source).update("\0").update(body).digest("hex");
		return { path: section.path, source: section.source, title: section.title, key, text: body };
	}
	for (const [index, line] of section.lines.entries()) {
		const number = section.start + index;
		const row = `${number}: ${line}\n`;
		const bytes = Buffer.byteLength(row);
		if (Buffer.byteLength(header) + bytes > PART_BYTES) {
			throw new Error(
				`${section.path} line ${number} exceeds the part size of ${PART_BYTES} bytes.`,
			);
		}
		if (size + bytes > PART_BYTES && first < number) {
			yield piece();
			first = number;
			text = "";
			size = Buffer.byteLength(header);
		}
		text += row;
		size += bytes;
	}
	if (text !== "") {
		yield piece();
	}
}

export function packParts(sections: readonly Section[]): PackedPart[] {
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
			characters: pieces.reduce((sum, piece) => sum + piece.text.length, 0),
			pieces,
		});
		pieces = [];
		size = 0;
	}
	for (const section of sections) {
		for (const piece of split(section)) {
			const bytes = Buffer.byteLength(piece.text);
			if (size + bytes > PART_BYTES) {
				close();
			}
			pieces.push(piece);
			size += bytes;
		}
	}
	close();
	return parts;
}
