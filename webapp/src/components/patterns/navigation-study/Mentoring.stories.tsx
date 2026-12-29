import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Navigation } from "@/stories/navigation/Navigation";

const meta = preview.meta({
	component: Navigation,
	parameters: {
		layout: "fullscreen",
		docs: { story: { inline: false, height: "900px" } },
		chromatic: { viewports: [390, 1440] },
	},
});

/** Main has the conversation and goal editor. PRs #8256 and #8265 explore a quiet return and mentoring. The private Profile, correction and next suggestion are proposed. */
export const FirstDay = meta.story({
	args: { start: "Mentoring", firstDay: true, reader: "member" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Mentoring", level: 1 })).toBeVisible();
	},
});

/** Main has the conversation and goal editor. PRs #8256 and #8265 explore a quiet return and mentoring. The private Profile, correction and next suggestion are proposed. */
export const QuietDay = meta.story({
	args: { start: "Mentoring", reader: "member" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Mentoring", level: 1 })).toBeVisible();
	},
});

/** Main has the conversation and goal editor. PRs #8256 and #8265 explore a quiet return and mentoring. The private Profile, correction and next suggestion are proposed. Correct the note here or in Mentoring. The result stays as written. */
export const Profile = meta.story({
	args: { start: "Profile", reader: "member" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Correct" }));
		await expect(canvas.getByRole("textbox")).toHaveValue("You were trying to find the approver.");
		if (import.meta.env.MODE === "test") {
			await userEvent.clear(canvas.getByRole("textbox"));
			await userEvent.type(canvas.getByRole("textbox"), "We decided by phone.");
			await userEvent.click(canvas.getByRole("button", { name: "Save correction" }));
			await expect(canvas.getByText("We decided by phone.")).toBeVisible();
			await expect(canvas.getByText(/record the decision/u)).toBeVisible();
		} else {
			await userEvent.click(canvas.getByRole("button", { name: "Cancel" }));
		}
		await expect(canvas.getByText("The update names the decision.")).toBeVisible();
	},
});
