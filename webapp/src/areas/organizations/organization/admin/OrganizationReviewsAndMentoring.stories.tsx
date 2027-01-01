import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { OrganizationReviewsAndMentoring } from "./OrganizationReviewsAndMentoring";

const meta = preview.meta({
	component: OrganizationReviewsAndMentoring,
	parameters: { layout: "padded" },
	args: {
		settings: { status: "ready", reviews: true, mentoring: true },
		onChange: fn(),
	},
});

/** A new organization has both switches on. The switch waits for the server before it moves. */
export const BothOn = meta.story({
	play: async ({ args, canvas }) => {
		const reviews = canvas.getByRole("switch", { name: "Reviews" });
		const mentoring = canvas.getByRole("switch", { name: "Mentoring" });
		await expect(reviews).toBeChecked();
		await expect(reviews).toHaveAccessibleDescription(/no new Reviews start in any workspace/u);
		await expect(mentoring).toHaveAccessibleDescription(/writes and answers in no workspace/u);
		await userEvent.click(mentoring);
		await expect(args.onChange).toHaveBeenCalledOnce();
		await expect(args.onChange).toHaveBeenCalledWith("mentoring", false);
		await expect(mentoring).toBeChecked();
	},
});

export const ReviewsOff = meta.story({
	args: { settings: { status: "ready", reviews: false, mentoring: true } },
	play: async ({ args, canvas }) => {
		const reviews = canvas.getByRole("switch", { name: "Reviews" });
		await expect(reviews).not.toBeChecked();
		await expect(canvas.getByRole("switch", { name: "Mentoring" })).toBeChecked();
		await userEvent.click(reviews);
		await expect(args.onChange).toHaveBeenCalledWith("reviews", true);
	},
});

export const MentoringOff = meta.story({
	args: { settings: { status: "ready", reviews: true, mentoring: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Mentoring" })).not.toBeChecked();
		await expect(canvas.getByRole("switch", { name: "Reviews" })).toBeChecked();
	},
});

/** The keyboard reaches both switches in order, and Space changes the one that has focus. */
export const ByKeyboard = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("switch", { name: "Reviews" })).toHaveFocus();
		await userEvent.tab();
		await expect(canvas.getByRole("switch", { name: "Mentoring" })).toHaveFocus();
		await userEvent.keyboard(" ");
		await expect(args.onChange).toHaveBeenCalledWith("mentoring", false);
	},
});

/** While one change is on its way, neither switch takes another. */
export const Saving = meta.story({
	args: { saving: "reviews" },
	play: async ({ args, canvas }) => {
		const reviews = canvas.getByRole("switch", { name: "Reviews" });
		await expect(reviews).toHaveAttribute("aria-busy", "true");
		await userEvent.click(reviews);
		await userEvent.click(canvas.getByRole("switch", { name: "Mentoring" }));
		await expect(args.onChange).not.toHaveBeenCalled();
	},
});

export const Loading = meta.story({
	args: { settings: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Reviews and Mentoring" })).toBeVisible();
		await expect(canvas.queryByRole("switch")).not.toBeInTheDocument();
	},
});

export const LoadFailed = meta.story({
	args: {
		settings: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("We could not load the switches of the organization"),
		).toBeVisible();
		await expect(canvas.queryByRole("switch")).not.toBeInTheDocument();
	},
});

/** Someone who may not read the switches is told so, with no Retry that would be refused again. */
export const NoPermission = meta.story({
	args: {
		settings: { status: "error", error: { status: 403 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("You do not have access to the switches of the organization"),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Mentoring" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Reviews" })).toBeChecked();
	},
});
