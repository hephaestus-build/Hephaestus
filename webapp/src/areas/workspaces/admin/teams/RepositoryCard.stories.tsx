import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import type { RepositoryInfo } from "@/api/types.gen";

import { RepositoryCard } from "./RepositoryCard";

const repository: RepositoryInfo = {
	id: 100,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "100",
		title: "org/repo",
		url: "https://github.com/org/repo",
	}),
	description: "A sample repository",
};

const meta = preview.meta({
	component: RepositoryCard,
	parameters: { layout: "centered" },
	args: { repository },
});

export const Default = meta.story();

export const WithoutDescription = meta.story({
	args: { repository: { ...repository, description: undefined } },
});

export const OfAHiddenTeam = meta.story({ args: { muted: true } });

export const Unavailable = meta.story({
	args: { repository: { ...repository, reference: { availability: "UNAVAILABLE" } } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("A sample repository")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
