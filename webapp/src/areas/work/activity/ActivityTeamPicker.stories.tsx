import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import { TEAMS } from "@/stories/activity-story-data";
import { settledPopup } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";

import { ActivityTeamPicker } from "./ActivityTeamPicker";

const meta = preview.meta({
	component: ActivityTeamPicker,
	parameters: { layout: "centered" },
	render: (args) => (
		<Stateful key={args.value} initial={args.value}>
			{(value, setValue) => (
				<ActivityTeamPicker
					{...args}
					value={value}
					onChange={(team) => {
						setValue(team);
						args.onChange(team);
					}}
				/>
			)}
		</Stateful>
	),
	args: { teams: TEAMS, value: undefined, onChange: fn() },
});

/** Teams by their paths, found by typing, and Everyone to go back. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Team" }));
		const popup = within(await settledPopup());
		await userEvent.type(popup.getByRole("combobox", { name: "Search teams" }), "pay");
		await expect(popup.getAllByRole("option").map((option) => option.textContent)).toStrictEqual([
			"Platform / Payments",
		]);
		await userEvent.click(screen.getByRole("option", { name: "Platform / Payments" }));
		await expect(args.onChange).toHaveBeenCalledWith("payments");
		await expect(canvas.getByRole("combobox", { name: "Team" })).toHaveTextContent(
			"Platform / Payments",
		);
	},
});

export const OneTeam = meta.story({
	args: { value: "payments" },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Team" }));
		await userEvent.click(within(await settledPopup()).getByRole("option", { name: "Everyone" }));
		await expect(args.onChange).toHaveBeenCalledWith(undefined);
		await expect(canvas.getByRole("combobox", { name: "Team" })).toHaveTextContent("Everyone");
	},
});

/** Before the teams arrive, no search claims a miss. */
export const Loading = meta.story({
	args: { teams: undefined, value: "payments" },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("combobox", { name: "Team" })).toHaveTextContent("payments");
		await userEvent.click(canvas.getByRole("combobox", { name: "Team" }));
		const popup = within(await settledPopup());
		await userEvent.type(popup.getByRole("combobox", { name: "Search teams" }), "zz");
		await expect(popup.getByText("No teams loaded")).toBeVisible();
	},
});

/** A workspace with no teams has nothing to pick, so there is no picker. */
export const NoTeams = meta.story({
	args: { teams: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("combobox")).not.toBeInTheDocument();
	},
});

const group = {
	id: 32,
	key: "operations",
	parentId: 31,
	reference: exampleReference({
		provider: "GITLAB",
		kind: "scm.group",
		id: "32",
		title: "Operations",
	}),
};
export const Groups = meta.story({
	args: { teams: [group] },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Group" }));
		const popup = within(await settledPopup());
		const input = popup.getByRole("combobox", { name: "Search groups" });
		await expect(input).toHaveAttribute("placeholder", "Search groups…");
		await userEvent.type(input, "zz");
		await expect(popup.getByText("No group matches")).toBeVisible();
		await userEvent.clear(input);
		await userEvent.click(popup.getByRole("option", { name: "Operations" }));
		await expect(args.onChange).toHaveBeenCalledWith("operations");
	},
});
export const Mixed = meta.story({
	args: {
		teams: [
			{ ...group, key: "group:32" },
			...TEAMS.map((team) => ({ ...team, key: `team:${team.id}` })),
		],
	},
	play: async ({ canvas, userEvent, args }) => {
		const trigger = canvas.getByRole("combobox", { name: "People" });
		await userEvent.click(trigger);
		const popup = within(await settledPopup());
		await expect(popup.getAllByRole("option")[0]).toHaveAccessibleName("Everyone");
		const teams = popup.getByRole("group", { name: "GitHub teams" });
		const groups = popup.getByRole("group", { name: "GitLab groups" });
		await expect(within(teams).getByRole("option", { name: "Platform / Payments" })).toBeVisible();
		await userEvent.click(within(groups).getByRole("option", { name: "Operations" }));
		await expect(args.onChange).toHaveBeenCalledWith("group:32");
		await userEvent.click(trigger);
		const next = within(await settledPopup());
		const input = next.getByRole("combobox", { name: "Search teams and groups" });
		await userEvent.type(input, "zz");
		await expect(next.getByText("No matches")).toBeVisible();
		await userEvent.clear(input);
		await userEvent.click(next.getByRole("option", { name: "Platform / Payments" }));
		await expect(args.onChange).toHaveBeenLastCalledWith("team:32");
	},
});
