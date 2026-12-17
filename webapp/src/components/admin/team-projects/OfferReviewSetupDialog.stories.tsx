import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { FACILITATION, OFFERED, PRACTICES, WAYFINDING } from "./fixtures";
import { OfferReviewSetupDialog } from "./OfferReviewSetupDialog";

const meta = preview.meta({
	component: OfferReviewSetupDialog,
	tags: ["autodocs"],
	args: {
		team: WAYFINDING,
		practices: PRACTICES,
		pending: false,
		onOffer: fn(),
		onClose: fn(),
	},
});

const dialog = async () => within(await screen.findByRole("dialog"));

/** Only practices that review team work are listed. Nothing is chosen, so the dialog offers nothing yet. */
export const Default = meta.story({
	play: async () => {
		const offer = await dialog();
		await expect(offer.getByRole("checkbox", { name: "Board clarity" })).not.toBeChecked();
		await expect(offer.queryByRole("checkbox", { name: "Pull request description" })).toBeNull();
		await expect(offer.getByText("Choose at least one practice.")).toBeVisible();
		await expect(offer.getByRole("button", { name: "Offer review setup" })).toBeDisabled();
		await expect(offer.getByText(/A new offer replaces the team’s last setup\./u)).toBeVisible();
	},
});

/** The dialog says what it will offer before the admin confirms, then sends the practice ids. */
export const ChoosePractices = meta.story({
	play: async ({ args }) => {
		const offer = await dialog();
		await userEvent.click(offer.getByRole("checkbox", { name: "Board clarity" }));
		await userEvent.click(offer.getByRole("checkbox", { name: "Meaningful labels" }));
		await expect(offer.getByText("You offer Board clarity, Meaningful labels.")).toBeVisible();
		await userEvent.click(offer.getByRole("button", { name: "Offer review setup" }));
		await expect(args.onOffer).toHaveBeenCalledWith(WAYFINDING, [11, 12]);
	},
});

/** A practice that people review shows who reviews it and cannot join a setup. */
export const StoppedPracticeCannotBeChosen = meta.story({
	play: async () => {
		const offer = await dialog();
		await expect(offer.getByRole("checkbox", { name: FACILITATION.name })).toBeDisabled();
		await expect(
			offer.getByText(/Reviewed by People\. Hephaestus gives no review for it/u),
		).toBeVisible();
	},
});

/** A team with a setup starts from its practices, and the button says the offer replaces it. */
export const ReplacesTheCurrentSetup = meta.story({
	args: { team: OFFERED },
	play: async ({ args }) => {
		const offer = await dialog();
		await expect(offer.getByRole("checkbox", { name: "Board clarity" })).toBeChecked();
		await expect(offer.getByRole("checkbox", { name: "Meaningful labels" })).toBeChecked();
		await userEvent.click(offer.getByRole("checkbox", { name: "Meaningful labels" }));
		await userEvent.click(offer.getByRole("button", { name: "Replace review setup" }));
		await expect(args.onOffer).toHaveBeenCalledWith(OFFERED, [11]);
	},
});

/** The server's reason for refusing the offer shows beside the choice, and the choice stays. */
export const OfferFailed = meta.story({
	args: {
		team: OFFERED,
		error: "Choose practices that review the same kind of team work.",
	},
	play: async () => {
		const offer = await dialog();
		await expect(
			offer.getByText("Choose practices that review the same kind of team work."),
		).toBeVisible();
		await expect(offer.getByRole("checkbox", { name: "Board clarity" })).toBeChecked();
		await expect(offer.getByRole("button", { name: "Replace review setup" })).toBeEnabled();
	},
});

/** While the offer is sent, the choice and the button take no change. */
export const Pending = meta.story({
	args: { team: OFFERED, pending: true },
	play: async () => {
		const offer = await dialog();
		await expect(offer.getByRole("checkbox", { name: "Board clarity" })).toBeDisabled();
	},
});

/** A workspace with no active practice on team work says where to add one. */
export const NoTeamPractices = meta.story({
	args: { practices: [PRACTICES[3]] },
	play: async () => {
		const offer = await dialog();
		await expect(
			offer.getByText("No active practice reviews team work yet. Add one in Practice setup first."),
		).toBeVisible();
		await expect(offer.getByRole("button", { name: "Offer review setup" })).toBeDisabled();
	},
});
