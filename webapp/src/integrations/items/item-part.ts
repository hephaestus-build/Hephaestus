import type {
	FigJamDetail,
	GetWorkItemResponse,
	WorkChanges,
	WorkFile,
	EvidenceLine,
} from "@/api/types.gen";
import { contents } from "@/integrations/outline/components/passages";
import { formatTime } from "@/lib/dates";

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

export function boardPart(anchor: string, figma: FigJamDetail) {
	const [kind, ...rest] = anchor.split(":");
	const id = rest.join(":");
	if ((kind !== "section" && kind !== "sticky") || id.trim() === "") {
		return;
	}
	for (const section of figma.sections) {
		if (
			kind === "section" &&
			section.id === id &&
			(section.notes.some((text) => text.trim() !== "") ||
				section.elements.some((entry) => entry.text.trim() !== ""))
		) {
			return { section };
		}
		if (kind === "sticky") {
			const sticky = section.elements.find(
				(entry) => entry.id === id && entry.kind === "sticky" && entry.text.trim() !== "",
			);
			if (sticky) {
				return { section, sticky };
			}
		}
	}
	return undefined;
}

export function partLabel(anchor: string, response: GetWorkItemResponse): string | null {
	const { item, github, gitlab, discussion, outline, figma } = response;
	switch (item.reference.origin.provider) {
		case "GITHUB":
		case "GITLAB": {
			const changes =
				item.reference.origin.provider === "GITHUB" ? github?.changes : gitlab?.changes;
			const match = filePart(anchor, changes);
			if (!match) {
				return null;
			}
			const name = match.file.path.split("/").at(-1) ?? match.file.path;
			const line = match.side === "NEW" ? match.line?.newLine : match.line?.oldLine;
			return line === undefined ? name : `${name}:${line}`;
		}
		case "SLACK": {
			const message = discussion?.messages.find(({ ts }) => anchor === `message:${ts}`);
			if (message) {
				return [message.authorName, formatTime(message.sentAt)].filter(Boolean).join(" · ");
			}
			return null;
		}
		case "OUTLINE": {
			return (
				contents(outline?.text ?? "").find(({ words }) => anchor === `passage:${words}`)?.words ??
				null
			);
		}
		case "FIGMA": {
			const part = figma && boardPart(anchor, figma);
			return part ? (part.sticky?.text.slice(0, 48) ?? part.section.title ?? "Section") : null;
		}
		default: {
			return null;
		}
	}
}
