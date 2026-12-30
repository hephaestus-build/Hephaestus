import { expect, fn, screen, within, fireEvent } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { board } from "@/stories/integrations/examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { daysBefore, minutesBefore } from "@/stories/story-clock";
import { restrictedCase, savedCase, savedMergeRequest } from "./calibration-fixtures";
import { WorkspaceSavedCases } from "./WorkspaceSavedCases";

const first = {
	title: "Version 2 · Standard",
	practiceSlug: "test",
	versionId: "41",
	name: "Describe the test",
};
const second = {
	title: "Version 3 · Standard",
	practiceSlug: "test",
	versionId: "42",
	name: "Describe the test",
};
const meta = preview.meta({
	component: WorkspaceSavedCases,
	tags: ["autodocs"],
	args: {
		versions: [first, second],
		cases: [savedCase],
		onSave: fn(),
		onEditNote: fn(),
		onDelete: fn(),
		onPlan: fn(),
	},
});
export const Saved = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Choose .*#52.*GitHub.*d543a2f/u }));
		await userEvent.click(canvas.getByRole("button", { name: "Review plan" }));
		await expect(args.onPlan).toHaveBeenCalledWith("case-1");
	},
});
export const Mixed = meta.story({
	args: { cases: [savedCase, savedMergeRequest] },
	play: async ({ canvas }) => {
		const heading = canvas.getByRole("heading", { name: /Keep the cart.*#52.*GitHub.*d543a2f/u });
		await expect(heading.querySelector("a, button")).toBeVisible();
		await expect(
			canvas.getByRole("heading", { name: /Restore the delivery address.*!14.*GitLab.*c805d13/u }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const Restricted = meta.story({
	parameters: { docs: isolatedDocs },
	args: { cases: [restrictedCase] },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Work unavailable")).toBeVisible();
		await expect(canvas.getByText("The test instructions should name a browser.")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: /Delete saved work .*unavailable/u }));
		const dialog = await screen.findByRole("alertdialog");
		await expect(dialog).toHaveTextContent("Work unavailable");
		await expect(dialog).not.toHaveTextContent(/d543a2f|#52|Keep the cart/u);
		await userEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
	},
});
export const Empty = meta.story({
	args: { cases: [], versions: [second] },
	render: (args) => (
		<WorkspaceSavedCases
			{...args}
			onSave={(request, done) => {
				args.onSave(request, done);
				done(savedCase.caseRef);
			}}
		/>
	),
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("button", { name: "Save work" })).toBeDisabled();
		const itemUrl = "https://github.com/example/project/pull/12";
		await userEvent.type(canvas.getByRole("textbox", { name: "Work URL" }), itemUrl);
		await userEvent.type(canvas.getByRole("textbox", { name: "Note" }), "Name a browser.");
		await userEvent.click(canvas.getByRole("button", { name: "Save work" }));
		await expect(args.onSave).toHaveBeenCalledWith(
			{
				trial: { itemUrl, practiceSlug: "test", practiceVersionId: "42" },
				note: "Name a browser.",
			},
			expect.any(Function),
		);
		await expect(canvas.getByRole("textbox", { name: "Work URL" })).toHaveValue("");
		await expect(canvas.getByRole("textbox", { name: "Note" })).toHaveValue("");
	},
});
export const FilteredPage = meta.story({
	args: { cases: [], onMore: fn() },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show more saved work" }));
		await expect(args.onMore).toHaveBeenCalledOnce();
	},
});
export const SubmittedWork = meta.story({
	args: {
		work: {
			itemId: "25",
			versionId: "submission-3",
			reference: board,
			versionLabel: "Submission 3",
		},
	},
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText("Journey maps")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Save work" }));
		await expect(args.onSave).toHaveBeenCalledWith(
			{
				trial: {
					practiceSlug: "test",
					practiceVersionId: "42",
					itemId: "25",
					versionId: "submission-3",
				},
				note: undefined,
			},
			expect.any(Function),
		);
	},
});
export const EditNote = meta.story({
	render: (args) => (
		<Stateful initial={args.cases}>
			{(cases, setCases) => (
				<WorkspaceSavedCases
					{...args}
					cases={cases}
					onEditNote={(ref, note, done) => {
						args.onEditNote(ref, note, done);
						setCases([{ ...savedCase, note, noteEditedAt: minutesBefore(1) }]);
						done();
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Choose .*#52.*GitHub.*d543a2f/u }));
		const field = canvas.getByDisplayValue("The test instructions should name a browser.");
		await userEvent.clear(field);
		await userEvent.type(field, "Name the browser and its version.");
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		await expect(args.onEditNote).toHaveBeenCalledWith(
			savedCase.caseRef,
			"Name the browser and its version.",
			expect.any(Function),
		);
		await expect(canvas.queryByRole("button", { name: "Save note" })).toBeNull();
		await expect(canvas.getByText(/Note last edited/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Review plan" })).toBeEnabled();
	},
});
export const InvalidNote = meta.story({
	play: async ({ canvas }) => {
		await fireEvent.change(canvas.getByRole("textbox", { name: "Note" }), {
			target: { value: "x".repeat(4001) },
		});
		await expect(canvas.getByText(/4,000 characters/u)).toBeVisible();
	},
});
export const Delete = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: /Delete saved work .*#52.*GitHub.*d543a2f/u }),
		);
		const dialog = await screen.findByRole("alertdialog");
		await expect(dialog).toHaveTextContent(/Keep the cart.*#52.*GitHub.*d543a2f/u);
		await expect(args.onDelete).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("button", { name: "Delete saved work" }));
		await expect(args.onDelete).toHaveBeenCalledWith(savedCase.caseRef);
	},
});
export const Expired = meta.story({
	args: { cases: [{ ...savedCase, expiresAt: daysBefore(1) }] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/saved work is unavailable/u)).toBeVisible();
		await expect(canvas.queryByText(/name a browser/u)).toBeNull();
	},
});
export const Saving = meta.story({ args: { pending: "save" } });
