import type { WorkChanges, WorkFile, EvidenceLine } from "@/api/types.gen";
/** A path can include colons. Resolve it against the returned files, never the address alone. */
export function filePart(anchor: string, changes?: WorkChanges) {
	if (!anchor.startsWith("file:") || !changes) {
		return;
	}
	const address = anchor.slice(5);
	const matches = changes.files.flatMap<{
		file: WorkFile;
		line?: EvidenceLine;
		side?: "NEW" | "OLD";
	}>((file) => {
		if (file.path === address) {
			return [{ file }];
		}
		if (!address.startsWith(`${file.path}:`)) {
			return [];
		}
		const [side, number, extra] = address.slice(file.path.length + 1).split(":");
		if (
			(side !== "NEW" && side !== "OLD") ||
			extra !== undefined ||
			number === undefined ||
			!Number.isSafeInteger(Number(number)) ||
			!/^[1-9]\d*$/u.test(number)
		) {
			return [];
		}
		const line = file.lines.find(
			(row) => (side === "NEW" ? row.newLine : row.oldLine) === Number(number),
		);
		return line ? [{ file, line, side }] : [];
	});
	return matches.length === 1 ? matches[0] : undefined;
}

export function filePartLabel(anchor: string, changes?: WorkChanges) {
	const match = filePart(anchor, changes);
	if (!match) {
		return null;
	}
	const name = match.file.path.split("/").at(-1) ?? match.file.path;
	const line = match.side === "NEW" ? match.line?.newLine : match.line?.oldLine;
	return line === undefined ? name : `${name}:${line}`;
}
