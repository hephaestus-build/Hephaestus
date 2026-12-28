import type { PracticeFileCheckRequest } from "@/api/types.gen";
import { formatNumber } from "@/lib/numbers";

type FolderFile = Pick<File, "webkitRelativePath" | "size" | "arrayBuffer">;

export async function readPracticeFolder(
	selection: readonly FolderFile[],
): Promise<PracticeFileCheckRequest | { problem: string }> {
	const files = selection.filter(
		(file) =>
			![".DS_Store", "Thumbs.db", "desktop.ini"].includes(
				file.webkitRelativePath.split("/").at(-1) ?? "",
			),
	);
	const size = files.reduce((total, file) => total + file.size, 0);
	if (size > 768 * 1024) {
		const largest = [...files]
			.sort((a, b) => b.size - a.size)
			.slice(0, 3)
			.map((file) => file.webkitRelativePath)
			.join(", ");
		return {
			problem: `The folder has ${formatNumber(size)} bytes. The limit is 768 KiB. Check the largest files first: ${largest}.`,
		};
	}
	const contents = new Map<string, string>();
	const decoder = new TextDecoder("utf-8", { fatal: true, ignoreBOM: true });
	const root = files[0]?.webkitRelativePath.split("/")[0];
	for (const file of files) {
		const [directory, ...parts] = file.webkitRelativePath.split("/");
		const path = parts.join("/");
		if (
			root === undefined ||
			root === "" ||
			directory !== root ||
			!path ||
			parts.some((part) => !part || part === "." || part === ".." || part.includes("\\")) ||
			contents.has(path)
		) {
			return { problem: "Choose one practice folder with a unique path for each file." };
		}
		if (path === "script.ts") {
			return {
				problem:
					'script.ts: Practice scripts are now workflows. Save a workflow folder with this practice. The guide "Practice files" has two examples.',
			};
		}
		if (
			!["practice.md", "visual.svg", "guide.md"].includes(path) &&
			!path.startsWith("workflow/") &&
			!(path.startsWith("figures/") && path.endsWith(".svg"))
		) {
			return { problem: `Remove ${path}. It is not a practice file.` };
		}
		try {
			const text = decoder.decode(await file.arrayBuffer());
			if (text.includes("\0")) {
				return { problem: `${path} contains a null character. Choose a text file.` };
			}
			contents.set(path, text);
		} catch {
			return { problem: `We could not read ${path}. Check that it is a UTF-8 text file.` };
		}
	}
	if (!contents.has("practice.md")) {
		return { problem: "Choose the folder that contains practice.md." };
	}
	return { files: Object.fromEntries(contents) };
}
