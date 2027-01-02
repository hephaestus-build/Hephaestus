/** The name of a part from its address alone, for a message that holds nothing else of it. */
export function partName(part: string): string | undefined {
	const at = part.indexOf(":");
	const id = part.slice(at + 1);
	switch (part.slice(0, at)) {
		case "file": {
			const { path = id, line } =
				/^(?<path>.*?)(?::(?:NEW|OLD):(?<line>\d+))?$/u.exec(id)?.groups ?? {};
			const name = path.split("/").at(-1) ?? path;
			return line === undefined ? name : `${name}:${line}`;
		}
		case "passage": {
			return id;
		}
		case "comment": {
			return "Comment";
		}
		case "message": {
			return "Message";
		}
		case "section": {
			return "Section";
		}
		case "sticky": {
			return "Note";
		}
		case "check": {
			return "Check";
		}
		default: {
			return undefined;
		}
	}
}

/** The fragment of the page of the work that shows the part. */
export function partHash(part: string): string {
	if (part.startsWith("check:")) {
		return "feedback";
	}
	const anchor = part.startsWith("comment:") ? `at:COMMENT:${part.slice(8)}` : part;
	return encodeURI(anchor).replaceAll("#", "%23");
}
