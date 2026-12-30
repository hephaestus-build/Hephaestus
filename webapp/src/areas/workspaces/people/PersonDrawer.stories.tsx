import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { personLevel } from "@/integrations/levels/level-kinds";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { atlas, emptyPerson, withDirectory } from "./people-examples";
import { PeopleWorkLink } from "./PeopleDirectory";
import { PersonDrawer } from "./PersonDrawer";

const meta = preview.meta({
	component: PersonDrawer,
	tags: ["drawer-level"],
	decorators: [withDirectory],
	parameters: {
		docs: isolatedDocs,
		layout: "fullscreen",
		router: { initialUrl: "/w/atlas/people" },
	},
	args: {
		workspaceSlug: "atlas",
		person: atlas.people[0],
		places: atlas.places,
		path: { behind: [{ depth: 0, label: "People" }], onClose: fn() },
		nested: false,
	},
	render: (args) => (
		<InLevelStack path={args.path} entry={personLevel(args.person?.id ?? "unavailable")}>
			{(level) => (
				<PersonDrawer
					{...args}
					{...level}
					work={
						args.person && (
							<PeopleWorkLink workspaceSlug={args.workspaceSlug} person={args.person} />
						)
					}
				/>
			)}
		</InLevelStack>
	),
});
export const Person = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("link", { name: "Open as page" })).toHaveAttribute(
			"href",
			"/w/atlas/people/member-1",
		);
	},
});
export const Empty = meta.story({ args: { person: emptyPerson, places: [] } });
export const Loading = meta.story({ args: { person: undefined, state: { status: "loading" } } });
export const ErrorState = meta.story({
	name: "Error",
	args: {
		person: undefined,
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Retry" }));
		if (args.state?.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});
export const Unavailable = meta.story({ args: { person: undefined } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" } } });
