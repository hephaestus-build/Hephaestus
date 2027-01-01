import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { pending } from "@/test/async";
import { WorkspacePracticeFolder } from "./WorkspacePracticeFolder";

const meta = preview.meta({
	component: WorkspacePracticeFolder,
	tags: ["autodocs"],
	args: { onImport: fn() },
});
function practiceFile(content: string, name = "practice.md") {
	const file = new File([content], name);
	Object.defineProperty(file, "webkitRelativePath", { value: `review/${name}` });
	return file;
}
export const Empty = meta.story({});
export const Disabled = meta.story({ args: { disabled: true } });
export const Selected = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.upload(canvas.getByLabelText("Practice folder"), practiceFile("# Review"));
		await expect(args.onImport).not.toHaveBeenCalled();
		await userEvent.click(await canvas.findByRole("button", { name: "Save draft from files" }));
		await expect(args.onImport).toHaveBeenCalledWith(
			{ files: { "practice.md": "# Review" } },
			"review",
		);
	},
});
export const PracticeScript = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.upload(canvas.getByLabelText("Practice folder"), [
			practiceFile("# Review"),
			practiceFile("export default 1;", "script.ts"),
		]);
		await expect(
			await canvas.findByText(/script.ts: Practice scripts are now workflows/u),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Save draft from files" })).toBeNull();
		await expect(args.onImport).not.toHaveBeenCalled();
	},
});
export const TooLarge = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.upload(
			canvas.getByLabelText("Practice folder"),
			practiceFile("x".repeat(768 * 1024 + 1)),
		);
		await expect(await canvas.findByText(/The limit is 768 KiB/u)).toBeVisible();
		await expect(args.onImport).not.toHaveBeenCalled();
	},
});
export const Reading = meta.story({
	play: async ({ canvas, userEvent }) => {
		const file = practiceFile("content");
		file.arrayBuffer = pending;
		await userEvent.upload(canvas.getByLabelText("Practice folder"), file);
		await expect(canvas.getByRole("status")).toHaveTextContent("Reading files");
	},
});
export const Unreadable = meta.story({
	play: async ({ canvas, userEvent }) => {
		const file = practiceFile("content");
		file.arrayBuffer = async () => {
			throw new Error("Read failed");
		};
		await userEvent.upload(canvas.getByLabelText("Practice folder"), file);
		await expect(await canvas.findByText(/could not read practice.md/u)).toBeVisible();
	},
});
export const BadFolder = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.upload(canvas.getByLabelText("Practice folder"), practiceFile("bad\0text"));
		await expect(await canvas.findByText(/null character/u)).toBeVisible();
	},
});
export const Cancel = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.upload(canvas.getByLabelText("Practice folder"), practiceFile("content"));
		const cancel = await canvas.findByRole("button", { name: "Cancel" });
		await expect(canvas.getByRole("status")).toHaveTextContent("practice.md");
		await userEvent.click(cancel);
		await expect(canvas.getByRole("button", { name: "Import practice folder" })).toHaveFocus();
	},
});
