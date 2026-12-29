import { expect, fn, screen, userEvent } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { expectSettledVisible } from "@/stories/overlay";
import { WorkspacePracticeImportDialog } from "./WorkspacePracticeImportDialog";

const meta = preview.meta({
	component: WorkspacePracticeImportDialog,
	parameters: { docs: isolatedDocs },
	args: { open: true, onOpenChange: fn(), onReset: fn(), pending: false, onImport: fn() },
});
export const Empty = meta.story({});
export const Saving = meta.story({ args: { pending: true } });
export const Refused = meta.story({
	args: {
		refusal:
			"A practice or draft already has this identifier. Rename the folder to create a new practice.",
	},
});
export const NewDraft = meta.story({
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByRole("dialog"));
		const file = new File(["# Check links"], "practice.md");
		Object.defineProperty(file, "webkitRelativePath", { value: "check-links/practice.md" });
		await userEvent.upload(screen.getByLabelText("Practice folder"), file);
		await expect(await screen.findByText("New draft: check-links")).toBeVisible();
		await expect(args.onImport).not.toHaveBeenCalled();
		await userEvent.click(screen.getByRole("button", { name: "Save draft from files" }));
		await expect(args.onImport).toHaveBeenCalledWith(
			{ files: { "practice.md": "# Check links" } },
			"check-links",
		);
	},
});
