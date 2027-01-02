import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { reviewDevelopers } from "@/mocks/fixtures/review-records";
import { ReviewPerson } from "./ReviewPerson";

const meta = preview.meta({
	component: ReviewPerson,
	args: { person: reviewDevelopers.ada },
});

export const SeveralAccounts = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Ada Lovelace")).toBeVisible();
		await expect(canvas.getByText("ada")).toBeVisible();
		await expect(canvas.getByText("ada.lovelace")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const NoVisibleIdentity = meta.story({
	args: {
		person: {
			...reviewDevelopers.ada,
			displayName: null,
			identities: [{ availability: "UNAVAILABLE" }],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unnamed developer")).toBeVisible();
		await expect(canvas.queryByText("ada")).toBeNull();
	},
});

export const Unavailable = meta.story({
	args: { person: null },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unavailable developer")).toBeVisible();
	},
});
