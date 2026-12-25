import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	ADA,
	BOARD_CLARITY,
	BOARD_LABELS,
	GRACE,
	NONE_REVIEWED,
	OFFERED,
	PRACTICES,
	WAYFINDING,
	WITH_PRACTICE_OF_PEOPLE,
} from "./fixtures";
import { TeamProjectCard } from "./TeamProjectCard";

const meta = preview.meta({
	component: TeamProjectCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		team: { ...WAYFINDING, members: [ADA] },
		candidates: [GRACE],
		onAddMember: fn(),
		onRemoveMember: fn(),
		onRemoveTeam: fn(),
		practices: PRACTICES,
		onOfferSetup: fn(),
		onWithdrawSetup: fn(),
	},
});

/** Nothing is chosen yet, so Add to team adds no one. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Add to team" })).toBeDisabled();
	},
});

/** Tab to the control and type a letter, with the list closed: nobody joins the team (review of #5465). */
export const TypingOnTheClosedControlAddsNobody = meta.story({
	play: async ({ args, canvas }) => {
		const control = canvas.getByRole("combobox", {
			name: "Choose a member to add to Team Wayfinding",
		});
		await userEvent.tab();
		await userEvent.tab();
		await expect(control).toHaveFocus();
		await userEvent.keyboard("g");
		await expect(control).toHaveAttribute("aria-expanded", "false");
		await expect(args.onAddMember).not.toHaveBeenCalled();
	},
});

/** While an add or a removal is in flight, nothing starts a second add (review of #5465). */
export const PendingAcceptsNoSecondAdd = meta.story({
	args: { pending: true },
	play: async ({ args, canvas }) => {
		await userEvent.click(
			canvas.getByRole("combobox", { name: "Choose a member to add to Team Wayfinding" }),
		);
		const option = screen.queryByRole("option", { name: "Grace Hopper (ghopper)" });
		if (option !== null) {
			await userEvent.click(option);
		}
		await expect(args.onAddMember).not.toHaveBeenCalled();
	},
});

/** Removing the team asks first: the button only opens the confirmation. */
export const RemoveTeam = meta.story({
	play: async ({ args, canvas, userEvent: user }) => {
		await user.click(canvas.getByRole("button", { name: "Remove team project" }));
		await expect(args.onRemoveTeam).toHaveBeenCalledWith(args.team);
	},
});

/** While a change is in flight, the team's controls start no second one. */
export const Pending = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Remove team project" })).toBeDisabled();
		await expect(
			canvas.getByRole("button", { name: "Remove Ada Lovelace from Team Wayfinding" }),
		).toBeDisabled();
	},
});

/** A change that was not saved says so on the team it concerns. */
export const WriteError = meta.story({
	args: { writeError: true },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Your last change to this team was not saved. Try again."),
		).toBeVisible();
	},
});

/** No setup: the card says so and offers one. */
export const NoReviewSetup = meta.story({
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText(/No review setup\./u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Withdraw review setup" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Offer a review setup" }));
		await expect(args.onOfferSetup).toHaveBeenCalledWith(args.team);
	},
});

/** An offered setup names each practice and who reviews it. Replacing and withdrawing both start from the card. */
export const OfferedReviewSetup = meta.story({
	args: { team: OFFERED },
	play: async ({ args, canvas }) => {
		const list = within(canvas.getByRole("list", { name: /Practices in the review setup/u }));
		await expect(list.getByText("Board clarity")).toBeVisible();
		await expect(list.getByText("Meaningful labels")).toBeVisible();
		await expect(list.getAllByText("Reviewed by Hephaestus")).toHaveLength(2);
		await userEvent.click(canvas.getByRole("button", { name: "Replace review setup" }));
		await expect(args.onOfferSetup).toHaveBeenCalledWith(OFFERED);
		await userEvent.click(canvas.getByRole("button", { name: "Withdraw review setup" }));
		await expect(args.onWithdrawSetup).toHaveBeenCalledWith(OFFERED);
	},
});

/** A practice that people review stays in the setup, and the card says Hephaestus gives no review for it. */
export const ReviewSetupWithUnreviewedPractice = meta.story({
	args: { team: WITH_PRACTICE_OF_PEOPLE },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviewed by People")).toBeVisible();
		await expect(
			canvas.getByText("Hephaestus gives no review for this practice. A review request skips it."),
		).toBeVisible();
		await expect(canvas.queryByText(/reviews none of these practices/u)).toBeNull();
	},
});

/** A stopped practice stays in the setup too, so a resume brings its reviews back without a new offer. */
export const ReviewSetupWithStoppedPractice = meta.story({
	args: { team: OFFERED, practices: [BOARD_CLARITY, { ...BOARD_LABELS, stopped: true }] },
	play: async ({ canvas }) => {
		const list = within(canvas.getByRole("list", { name: /Practices in the review setup/u }));
		await expect(list.getByText("Stopped")).toBeVisible();
		await expect(list.getAllByText("Reviewed by Hephaestus")).toHaveLength(1);
		await expect(
			list.getByText("Hephaestus gives no review for this practice. A review request skips it."),
		).toBeVisible();
	},
});

/** When Hephaestus reviews none of the setup's practices, a review request is refused, and the card says so. */
export const ReviewSetupWithoutAnyReview = meta.story({
	args: { team: NONE_REVIEWED },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Hephaestus reviews none of these practices, so a review request is refused.",
			),
		).toBeVisible();
	},
});

/** A withdrawal that the server refused leaves the setup on the card and says the change was not saved. */
export const WithdrawFailed = meta.story({
	args: { team: OFFERED, writeError: true },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Your last change to this team was not saved. Try again."),
		).toBeVisible();
		await expect(canvas.getByText("Board clarity")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Withdraw review setup" })).toBeEnabled();
	},
});

/** While a change is in flight, the setup's controls start no second one. */
export const ReviewSetupPending = meta.story({
	args: { team: OFFERED, pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Replace review setup" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Withdraw review setup" })).toBeDisabled();
	},
});
