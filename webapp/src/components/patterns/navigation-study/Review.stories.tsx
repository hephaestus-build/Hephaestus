import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Navigation } from "@/stories/navigation/Navigation";

const meta = preview.meta({
	component: Navigation,
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("heading", { name: "Overview", level: 1 })).toBeVisible();
		// Leave the starting screen in place for readers who want to walk the path themselves.
		if (import.meta.env.MODE !== "test") {
			return;
		}

		await userEvent.click(canvas.getByRole("link", { name: /1 waiting/iu }));
		await userEvent.click(canvas.getByRole("link", { name: /Review · PR 42/u }));
		await userEvent.click(canvas.getByRole("button", { name: "Refresh run" }));
		await userEvent.click(canvas.getByRole("button", { name: "Saved results" }));
		await userEvent.click(canvas.getByRole("button", { name: "See what the Mentor used" }));
		await userEvent.click(canvas.getByRole("button", { name: "Inspect delivery" }));
		await expect(canvas.getByRole("heading", { name: args.outcome })).toBeVisible();
		if (args.outcome === "Withheld") {
			await expect(canvas.getByText(/No send was attempted/u)).toBeVisible();
		}
		if (args.outcome === "Failed") {
			await expect(canvas.getByRole("button", { name: "Retry delivery" })).toBeVisible();
		}
		if (args.outcome === "Sent") {
			await expect(canvas.getByText(/GitHub confirmed/u)).toBeVisible();
		}
		for (const previous of ["Mentor turn", "Saved results", "Review run", "Waiting", "Overview"]) {
			await userEvent.click(await canvas.findByRole("button", { name: `Back to ${previous}` }));
		}
		await expect(await canvas.findByRole("link", { name: /1 waiting/iu })).toHaveFocus();
	},
	parameters: {
		layout: "fullscreen",
		docs: { story: { inline: false, height: "900px" } },
		chromatic: { viewports: [390, 1440] },
	},
});

/** Main records review results and send decisions. PR #8255 supplies Overview and Activity. PR #8262 adds evidence details. The link to a separate Mentor turn and its delivery is proposed. Open 1 waiting, then PR 42. Refresh the run to see its saved result. GitHub confirms the comment. */
export const Sent = meta.story({
	args: { start: "Overview", outcome: "Sent" },
});

/** Main records review results and send decisions. PR #8255 supplies Overview and Activity. PR #8262 adds evidence details. The link to a separate Mentor turn and its delivery is proposed. Open 1 waiting, then PR 42. Refresh the run to see its saved result. Policy stops the comment before a send. */
export const Withheld = meta.story({
	args: { start: "Overview", outcome: "Withheld" },
});

/** Main records review results and send decisions. PR #8255 supplies Overview and Activity. PR #8262 adds evidence details. The link to a separate Mentor turn and its delivery is proposed. Open 1 waiting, then PR 42. Refresh the run to see its saved result. GitHub refuses the comment. */
export const Failed = meta.story({
	args: { start: "Overview", outcome: "Failed" },
});
