import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { atlas, emptyPerson, longDirectory } from "@/stories/people-examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ShellExample, ORBIT } from "@/stories/shell-pages";

import { PersonPage } from "./PersonPage";

const meta = preview.meta({
	component: PersonPage,
	tags: ["page"],
	parameters: { layout: "fullscreen", router: { initialUrl: "/w/atlas/people/member-1" } },
	args: { person: atlas.people[0], structures: atlas.structures, onBack: fn() },
	render: (args) => (
		<ShellExample
			account={{ name: "Amara Okafor", username: "amara" }}
			reader="member"
			workspaces={[{ ...ORBIT, displayName: "Atlas Research", workspaceSlug: "atlas" }]}
		>
			<PageLayout>
				<PersonPage {...args} />
			</PageLayout>
		</ShellExample>
	),
});
export const Person = meta.story({
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "GitHub memberships" }));
		await expect(table.getAllByRole("rowheader")).toHaveLength(3);
		await expect(table.getByRole("columnheader", { name: "Organization" })).toBeVisible();
		await expect(table.getByRole("columnheader", { name: "Role" })).toBeVisible();
		await expect(table.queryByRole("columnheader", { name: "Source" })).toBeNull();
		const gitlab = within(canvas.getByRole("table", { name: "GitLab memberships" }));
		await expect(gitlab.getByRole("columnheader", { name: "Source" })).toBeVisible();
		await expect(gitlab.queryByRole("columnheader", { name: "Expires" })).not.toBeInTheDocument();
		await expect(table.getAllByRole("cell", { name: "Owner" })).toHaveLength(3);
		await expect(canvas.getByRole("button", { name: "1 more account" })).toBeVisible();
		await expect(canvas.getByText("Maintainer in 3 teams")).toBeVisible();
		await expect(canvas.getAllByRole("link", { name: /^Open .* in GitHub/u })).toHaveLength(3);
	},
});
export const OneOrganization = meta.story({
	args: { person: atlas.people.find((member) => member.id === "member-6") },
	play: async ({ canvas }) => {
		const main = within(canvas.getByRole("main"));
		await expect(main.getAllByRole("heading", { level: 2 })).toHaveLength(1);
		await expect(main.getByRole("columnheader", { name: "Organization" })).toBeVisible();
		await expect(main.getByRole("columnheader", { name: "Teams" })).toBeVisible();
		await expect(main.getByRole("link", { name: "Lab operations" })).toBeVisible();
		await expect(main.getByText("Maintainer")).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { person: emptyPerson, structures: [] },
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByText("No connected accounts")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Back to People" }));
		await expect(args.onBack).toHaveBeenCalledOnce();
	},
});
/** The heading says that the person loads, and the part below it says what else loads. */
export const Loading = meta.story({
	args: { person: undefined, state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Loading person…");
		await expect(await canvas.findByText("Loading accounts and memberships…")).toBeVisible();
		await expect(canvas.getAllByText("Loading person…")).toHaveLength(1);
	},
});
export const ErrorState = meta.story({
	name: "Error",
	args: {
		person: undefined,
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas, args, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state?.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});
export const Unavailable = meta.story({ args: { person: undefined } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" } } });
const long = longDirectory();
export const LongNamesPhone = meta.story({
	args: { person: long.people[0], structures: long.structures },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
