import { expect, screen } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import * as x from "@/integrations/gitlab/foundations/fixtures";
import { GitLabReviewers } from "./GitLabReviewers";

const reviewers = (r: Register) => <GitLabReviewers reviewers={x.reviewers} register={r} />;

// Read each verdict beside the person who gave it.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({
	render: () => reviewers("native"),
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByRole("button", { name: "Remy Ives · Changes requested" }),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Sol Neri · Approved" })).toBeVisible();
		await userEvent.tab();
		await expect(await screen.findByRole("tooltip")).toHaveTextContent(
			"Remy Ives · Changes requested",
		);
		await userEvent.keyboard("{Escape}");
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => reviewers("compact"),
});
export const StartedAndFailed = meta.story({
	render: () => (
		<GitLabReviewers
			register="native"
			reviewers={[
				{ actor: x.remy, verdict: "REVIEW_STARTED" },
				{ actor: x.sol, verdict: "REQUESTED" },
				{ actor: x.bot, verdict: "REVIEW_FAILED" },
			]}
		/>
	),
});
export const Approved = meta.story({
	render: () => <GitLabReviewers reviewers={x.approved} register="native" />,
});
