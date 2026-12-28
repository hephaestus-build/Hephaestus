/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { createHash } from "node:crypto";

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
}

interface Piece {
	path: string;
	source: Source;
	key: string;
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
	for (const [index, line] of section.lines.entries()) {
		const number = section.start + index;
		const row = `${number}: ${line}\n`;
		if (Buffer.byteLength(row) <= limit) {
			yield row;
			continue;
		}
		const first = `${number} (line continues): `;
		const next = `${number} (continued): `;
		const fragmentLimit = limit - Buffer.byteLength(first) - 1;
		let prefix = first;
		for (const fragment of fragments(line, fragmentLimit)) {
			yield `${prefix}${fragment}\n`;
			prefix = next;
		}
	}
}

function* split(section: Section, limit: number): Generator<Piece> {
	const heading = section.title.slice(0, 160).toWellFormed();
	const header = `Path: ${JSON.stringify(section.path)}\nItem: ${JSON.stringify(heading)}\n`;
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
	if (text !== "") {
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
