import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectFocusRing } from "@/stories/focus";
import { contributorLogin } from "@/stories/integrations/pattern-slots";
import {
	STORY_CONTRIBUTOR,
	STORY_CONTRIBUTORS,
	STORY_LONG_NAME_CONTRIBUTOR,
} from "@/stories/people-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";

import { ContributorGrid } from "./ContributorGrid";

const meta = preview.meta({
	component: ContributorGrid,
	parameters: { layout: "padded" },
	args: {
		renderLogin: contributorLogin,
		contributors: [...STORY_CONTRIBUTORS.slice(0, 5), STORY_LONG_NAME_CONTRIBUTOR],
	},
});

/** Small portraits for a team card. Each link has a visible focus ring and announces that it opens in a new tab. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", {
			name: "Ada Lindqvist (opens in a new tab) GitHub @ada-lindqvist",
		});
		await userEvent.tab();
		await expectFocusRing(link);
		await expect(link).toHaveAttribute("href", STORY_CONTRIBUTOR.htmlUrl);
		await expect(link).toHaveAttribute("target", "_blank");
		await expect(link).toHaveAttribute("rel", "noopener noreferrer");
		const photo = await within(link).findByAltText("");
		await expect(photo).toBeVisible();
		await expect(photo).toHaveAttribute("src", STORY_CONTRIBUTOR.avatarUrl);
		await expect(photo.clientWidth).toBe(48);
		await expect(canvas.queryByText("AL")).not.toBeInTheDocument();
	},
});

/** Long names and logins wrap inside each column. */
export const CardPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: /Maximilian/u });
		await expect(link).toHaveTextContent(STORY_LONG_NAME_CONTRIBUTOR.name);
		await expect(link).toHaveTextContent(STORY_LONG_NAME_CONTRIBUTOR.login);
		await expect(link.scrollWidth).toBeLessThanOrEqual(link.clientWidth);
		await expectNoPageOverflow();
	},
});

/** The people of a page. A line ends between two words of a name. */
export const Page = meta.story({ args: { layout: "page" } });

export const PagePhone = meta.story({
	args: { layout: "page" },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});

/** The initials do not repeat the name in the link's accessible label. */
export const WithoutPhoto = meta.story({
	args: { contributors: [{ ...STORY_CONTRIBUTOR, avatarUrl: "" }] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("AL")).toBeVisible();
		await expect(canvas.getByRole("link")).toHaveAccessibleName(
			"Ada Lindqvist (opens in a new tab) GitHub @ada-lindqvist",
		);
	},
});

export const Loading = meta.story({
	args: { contributors: [], loading: true },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvasElement.querySelector('[aria-busy="true"]')).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { contributors: [], emptyState: <p>No members assigned to this team</p> },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No members assigned to this team")).toBeVisible();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});
