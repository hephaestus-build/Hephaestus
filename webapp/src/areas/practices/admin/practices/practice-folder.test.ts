import { expect, it } from "vitest";
import { readPracticeFolder } from "./practice-folder";

function file(path: string, text: string) {
	const bytes = new TextEncoder().encode(text);
	return { webkitRelativePath: path, size: bytes.length, arrayBuffer: async () => bytes.buffer };
}

it("keeps relative paths and exact UTF-8 contents at 768 KiB", async () => {
	const source = "x".repeat(768 * 1024 - 5);
	const folder = [file("review/practice.md", "\uFEFFé"), file("review/workflow.ts", source)];
	await expect(readPracticeFolder(folder)).resolves.toStrictEqual({
		files: { "practice.md": "\uFEFFé", "workflow.ts": source },
	});
	await expect(
		readPracticeFolder([...folder, file("review/guide.md", "x")]),
	).resolves.toHaveProperty("problem", expect.stringContaining("768 KiB"));
});

it.each([
	"other/guide.md",
	"review/../guide.md",
	"review/practice.md",
	"review//guide.md",
	"guide.md",
])("refuses ambiguous folder path %s", async (path) => {
	await expect(
		readPracticeFolder([file("review/practice.md", "text"), file(path, "guide")]),
	).resolves.toHaveProperty("problem");
});

it("does not replace unreadable bytes or send part of a folder", async () => {
	await expect(
		readPracticeFolder([
			{ ...file("review/practice.md", "x"), arrayBuffer: async () => new Uint8Array([255]).buffer },
		]),
	).resolves.toHaveProperty("problem", expect.stringContaining("text file"));
});

it("skips system metadata before counting the folder", async () => {
	await expect(
		readPracticeFolder([
			file("root/practice.md", "text"),
			file("root/.DS_Store", "x".repeat(768 * 1024)),
		]),
	).resolves.toStrictEqual({ files: { "practice.md": "text" } });
});
it.each([
	["practice.md", "bad\0text"],
	[".env", "private"],
	["workflow/check.ts", "export default 1;"],
])("names the refused file %s", async (name, text) => {
	await expect(readPracticeFolder([file(`root/${name}`, text)])).resolves.toHaveProperty(
		"problem",
		expect.stringContaining(name),
	);
});

it("refuses a root practice script with the same guidance as the server", async () => {
	await expect(
		readPracticeFolder([file("root/practice.md", "text"), file("root/script.ts", "code")]),
	).resolves.toStrictEqual({
		problem:
			'script.ts: Practice scripts are now workflows. Save a workflow.ts with this practice. The guide "Practice files" has two examples.',
	});
});
