export interface LineRange {
	start: number;
	end: number;
}

export function mergeRanges(ranges: readonly LineRange[]): LineRange[] {
	const merged: LineRange[] = [];
	for (const range of ranges.toSorted((a, b) => a.start - b.start)) {
		const previous = merged.at(-1);
		if (previous !== undefined && range.start <= previous.end + 1) {
			previous.end = Math.max(previous.end, range.end);
		} else {
			merged.push({ start: range.start, end: range.end });
		}
	}
	return merged;
}

export const rangeLines = (ranges: readonly LineRange[]) =>
	ranges.reduce((total, range) => total + range.end - range.start + 1, 0);

/** Continuous line coverage, shared by governed evidence reads and native review tools. */
export class ReadRanges {
	readonly #files = new Map<
		string,
		{ last?: number; required?: LineRange[]; extents: LineRange[] }
	>();

	expect(key: string, ranges?: readonly LineRange[]): void {
		const file = this.#files.get(key) ?? { extents: [] };
		// Observing a read registers the file again, without changing what the review requires.
		if (ranges !== undefined) {
			file.required = mergeRanges(ranges);
		}
		this.#files.set(key, file);
	}

	add(key: string, start: number, end: number, last?: number): void {
		this.expect(key);
		const file = this.#files.get(key);
		if (file === undefined) {
			return;
		}
		if (last !== undefined) {
			file.last = last;
		}
		if (start >= 1 && end >= start) {
			file.extents = mergeRanges([...file.extents, { start, end }]);
		}
	}

	observed(key: string): readonly LineRange[] {
		return this.#files.get(key)?.extents ?? [];
	}

	complete(key: string): boolean {
		return this.gaps(key)?.length === 0;
	}

	/** Unread required lines, or undefined while the whole file is required and its length is unknown. */
	gaps(key: string): LineRange[] | undefined {
		const file = this.#files.get(key);
		if (file === undefined || (file.required === undefined && file.last === undefined)) {
			return undefined;
		}
		const gaps: LineRange[] = [];
		let i = 0;
		for (const { start, end } of file.required ?? [{ start: 1, end: file.last ?? 0 }]) {
			let next = start;
			while (i < file.extents.length) {
				const range = file.extents[i];
				if (range === undefined || range.start > end) {
					break;
				}
				if (range.start > next) {
					gaps.push({ start: next, end: range.start - 1 });
				}
				next = Math.max(next, range.end + 1);
				if (next > end) {
					break;
				}
				i += 1;
			}
			if (next <= end) {
				gaps.push({ start: next, end });
			}
		}
		return gaps;
	}

	get incomplete(): string[] {
		return [...this.#files.keys()].filter((key) => !this.complete(key));
	}
}
