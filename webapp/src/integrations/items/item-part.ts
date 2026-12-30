import type { GetWorkItemResponse, WorkChanges, WorkFile, EvidenceLine } from "@/api/types.gen";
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
				outline?.text
					?.split("\n")
					.map((line) => /^#{1,6}\s+(?<heading>.+)$/u.exec(line)?.groups?.heading?.trim())
					.find((heading) => heading !== undefined && anchor === `passage:${heading}`) ?? null
			);
		}
		case "FIGMA": {
			for (const section of figma?.sections ?? []) {
				if (section.id !== undefined && anchor === `section:${section.id}`) {
					return section.title ?? "Section";
				}
				const sticky = section.elements.find(({ id }) => anchor === `sticky:${id}`);
				if (sticky) {
					return sticky.text.slice(0, 48);
				}
			}
			return null;
		}
		default: {
			return null;
		}
	}
}
