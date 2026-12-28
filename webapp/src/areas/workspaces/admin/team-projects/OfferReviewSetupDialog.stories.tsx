import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import {
	BOARD_CLARITY,
	BOARD_LABELS,
	FACILITATION,
	MODEL_FIT,
	OFFERED,
	PRACTICES,
	WAYFINDING,
	WITH_PRACTICE_OF_PEOPLE,
} from "./fixtures";
import { OfferReviewSetupDialog } from "./OfferReviewSetupDialog";
import type { TeamReviewPractice } from "./team-projects";

const meta = preview.meta({
	parameters: { docs: isolatedDocs },
	component: OfferReviewSetupDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<OfferReviewSetupDialog {...args} team={open ? args.team : null} onClose={onClose} />
			)}
		</DialogExample>
	),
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
export const UnreviewedPracticeCannotBeChosen = meta.story({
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

/** While the offer is sent, the choice and the buttons take no change, and nothing closes the dialog. */
export const Pending = meta.story({
	args: { team: OFFERED, pending: true },
	play: async ({ args }) => {
		const offer = await dialog();
		await expect(offer.getByRole("checkbox", { name: "Board clarity" })).toBeDisabled();
		await expect(offer.getByRole("button", { name: "Cancel" })).toBeDisabled();
		await expect(offer.queryByRole("button", { name: "Close" })).toBeNull();
		await userEvent.keyboard("{Escape}");
		await expect(args.onClose).not.toHaveBeenCalled();
	},
});

/** One offer holds one kind: once a board practice is chosen, a practice of another kind says why it waits. */
export const OtherKindCannotJoin = meta.story({
	play: async () => {
		const offer = await dialog();
		await userEvent.click(offer.getByRole("checkbox", { name: BOARD_CLARITY.name }));
		await expect(offer.getByRole("checkbox", { name: MODEL_FIT.name })).toBeDisabled();
		await expect(
			offer.getByText(
				/It reviews another kind of team work than the practices you chose\. One offer holds one kind\. Clear your choice to pick it\./u,
			),
		).toBeVisible();
		await userEvent.click(offer.getByRole("checkbox", { name: BOARD_CLARITY.name }));
		await expect(offer.getByRole("checkbox", { name: MODEL_FIT.name })).toBeEnabled();
	},
});

/** A replace offers only practices that Hephaestus reviews, so the dialog names a practice that leaves. */
export const UnreviewedPracticeLeavesTheSetup = meta.story({
	args: { team: WITH_PRACTICE_OF_PEOPLE },
	play: async () => {
		const offer = await dialog();
		await expect(
			offer.getByText("Facilitation notes leaves the setup: Hephaestus gives no review for it."),
		).toBeVisible();
	},
});

/** A stopped practice cannot be chosen until an admin resumes it. */
export const StoppedPracticeCannotBeChosen = meta.story({
	args: { practices: [BOARD_CLARITY, { ...BOARD_LABELS, stopped: true }] },
	play: async () => {
		const offer = await dialog();
		await expect(offer.getByRole("checkbox", { name: BOARD_LABELS.name })).toBeDisabled();
		await expect(
			offer.getByText("Stopped. Hephaestus gives no review for it, so it cannot join a setup."),
		).toBeVisible();
	},
});

/** A practice of the setup that is no longer in use leaves it too, and the dialog names it. */
export const RemovedPracticeLeavesTheSetup = meta.story({
	args: {
		team: {
			...WAYFINDING,
			reviewSetup: {
				setupId: "d1000000-0000-4000-8000-000000000008",
				practiceSlugs: ["board-clarity", "retired-practice"],
			},
		},
	},
	play: async () => {
		const offer = await dialog();
		await expect(
			offer.getByText("retired-practice leaves the setup: it is no longer in use."),
		).toBeVisible();
	},
});

const MANY: readonly TeamReviewPractice[] = Array.from({ length: 21 }, (_, index) => ({
	...BOARD_CLARITY,
	id: 100 + index,
	slug: `board-practice-${index + 1}`,
	name: `Board practice ${index + 1}`,
}));

/** The server holds at most 20 practices in one offer. At 20 chosen, the rest wait and say so. */
export const LimitReached = meta.story({
	args: {
		team: {
			...WAYFINDING,
			reviewSetup: {
				setupId: "d1000000-0000-4000-8000-000000000009",
				practiceSlugs: MANY.slice(0, 20).map((practice) => practice.slug),
			},
		},
		practices: MANY,
	},
	play: async () => {
		const offer = await dialog();
		await expect(offer.getByRole("checkbox", { name: "Board practice 21" })).toBeDisabled();
		await expect(offer.getByText(/One offer holds at most 20 practices\./u)).toBeVisible();
		await userEvent.click(offer.getByRole("checkbox", { name: "Board practice 1" }));
		await expect(offer.getByRole("checkbox", { name: "Board practice 21" })).toBeEnabled();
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
