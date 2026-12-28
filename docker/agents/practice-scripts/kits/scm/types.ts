export interface DiffFile {
	path: string;
	kind: "ADDED" | "REMOVED" | "MODIFIED" | "RENAMED";
	generated: boolean;
	heading: number;
	header: string;
	addedLines: Map<number, string>;
	removedLines: Map<number, string>;
	hunks: DiffHunk[];
}

export interface DiffHunk {
	oldStart: number;
	oldCount: number;
	newStart: number;
	newCount: number;
	lines: string[];
}
