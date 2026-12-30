import { useState, type ComponentProps } from "react";
import { fn, expect, within, screen, waitFor, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectSettledVisible } from "@/stories/overlay";
import { findPerson, storyWorld } from "@/stories/world/world-api";
import { selectPeople } from "@/stories/world/world-people-api";
import { directoryData } from "./directory";
import { atlas, DirectoryExample, pageSize, rosterFor } from "./people-examples";
import { PeopleDirectory } from "./PeopleDirectory";
import { researchGroup } from "./research-group";

const meta = preview.meta({
	component: PeopleDirectory,
	parameters: { layout: "fullscreen", router: { initialUrl: "/w/atlas/people" } },
	tags: ["page"],
	args: {
		data: atlas,
		view: {},
		workspaceSlug: "atlas",
		onChange: fn(),
		placeRoster: rosterFor(atlas),
	},
	render: (props) => <DirectoryExample {...props} />,
});
async function openPerson(id: string) {
	const link = screen
		.getAllByRole("link")
		.find((node) =>
			new URL(node.getAttribute("href") ?? "", document.baseURI).searchParams
				.getAll("detail")
				.includes(`person:${id}`),
		);
	if (!link) {
		throw new Error("Missing person link");
	}
	await userEvent.click(link);
	const panel = await screen.findByRole("dialog");
	await within(panel).findByRole("link", { name: "Open as page" });
	await expectSettledVisible(panel);
	return within(panel);
}
export const Directory = meta.story({
	play: async ({ canvas }) => {
		const page = within(canvas.getByRole("table", { name: "People" }));
		const ada = within(page.getByRole("row", { name: /Ada Lindqvist/u }));
		await expect(page.getByRole("columnheader", { name: "Accounts" })).toBeVisible();
		await expect(page.queryByRole("columnheader", { name: "Workspace role" })).toBeNull();
		await expect(page.queryByRole("columnheader", { name: "Memberships" })).toBeNull();
		await userEvent.click(ada.getByRole("link", { name: "Ada Lindqvist" }));
		// The first open also loads the drawer and its header.
		const panel = await screen.findByRole("dialog", { name: "Ada Lindqvist" }, { timeout: 5000 });
		await expectSettledVisible(panel);
		const drawer = within(panel);
		await expect(drawer.getByRole("link", { name: "Lab handbook" })).toBeVisible();
		await userEvent.click(drawer.getByRole("button", { name: "Close" }));
		await waitFor(async () => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
		await expect(page.getAllByRole("link", { name: /^Amara Okafor/u })).toHaveLength(2);
		await expect(page.queryAllByRole("link", { name: /^Work by /u })).toHaveLength(0);
	},
});
function TidewaterDirectory(props: ComponentProps<typeof PeopleDirectory>) {
	const [{ data, reader }] = useState(() => {
		const world = storyWorld();
		const { places, tools, people } = selectPeople(world);
		return {
			data: directoryData({ places, tools }, people, String(world.cast.maintainer)),
			reader: findPerson(world, world.cast.maintainer),
		};
	});
	return (
		<DirectoryExample
			{...props}
			data={data}
			workspaceName="Tidewater"
			workspaceSlug="tidewater"
			placeRoster={rosterFor(data)}

			account={{ name: reader.name ?? "", username: reader.handles.GITHUB ?? "" }}
		/>
	);
}

const tidewater = {
	parameters: { router: { initialUrl: "/w/tidewater/people" } },
	render: (args: ComponentProps<typeof PeopleDirectory>) => <TidewaterDirectory {...args} />,
};
export const SeveralTools = meta.story({
	...tidewater,
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		const reader = within(table.getByRole("row", { name: /Ilse Brandvold/u }));
		await expect(reader.getByRole("cell")).toHaveTextContent("GitHub");
		await expect(reader.queryByText("Owner")).toBeNull();
		await expect(canvas.getByRole("button", { name: "Show more people" })).toBeVisible();
	},
});
export const SearchByHandle = meta.story({
	...tidewater,
	args: { view: { q: "@ilse" } },
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		const person = within(table.getByRole("rowheader", { name: /Ilse Brandvold.*Slack @ilse/u }));
		await expect(
			person.getByRole("link", { name: /^Ilse Brandvold/u }),
		).toHaveAccessibleDescription(/Slack @ilse/u);
		const handle = within(table.getByRole("cell", { name: /Slack @ilse/u })).getByText("@ilse");
		await expect(handle).toBeVisible();
		await expect(handle.scrollWidth).toBeLessThanOrEqual(handle.clientWidth);
	},
});
export const DirectAndInvitedMembers = meta.story({
	...tidewater,
	args: { view: { place: "gl:course/ws26/teams" } },
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getByRole("row", { name: /Developer Invited/u })).toBeVisible();
		await expect(table.getAllByRole("row", { name: /Developer Direct/u }).length).toBeGreaterThan(
			1,
		);
	},
});
export const LinkedAccounts = meta.story({
	...tidewater,
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await userEvent.click(table.getByRole("link", { name: /^Ilse Brandvold/u }));
		const panel = await screen.findByRole("dialog", { name: "Ilse Brandvold" });
		await expectSettledVisible(panel);
		await expect(within(panel).getByRole("link", { name: "tidewater-project" })).toBeVisible();
		await expect(within(panel).getByRole("link", { name: "tidewater-course" })).toBeVisible();
	},
});

export const AdminDirectory = meta.story({
	args: {
		memberAccess: () => null,
		data: {
			...atlas,
			people: atlas.people.map((person) => ({
				...person,
				workspaceRole: person.accountId === undefined ? undefined : "MEMBER",
			})),
		},
	},
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getByRole("columnheader", { name: "Workspace role" })).toBeVisible();
		const row = within(table.getByRole("row", { name: /Ada Lindqvist/u }));
		await expect(row.getByRole("cell", { name: "Member" })).toBeVisible();
		await expect(row.queryByText("Owner")).toBeNull();
	},
});
export const MorePeople = meta.story({
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getAllByRole("rowheader")).toHaveLength(pageSize);
		await expect(table.queryByRole("link", { name: /^Yara Salem/u })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Show more people" }));
		await expect(table.getByRole("link", { name: /^Yara Salem/u })).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: "Show more people" }),
		).not.toBeInTheDocument();
	},
});
export const LoadingMore = meta.story({
	args: { more: { hasMore: true, isLoadingMore: true, onLoadMore: fn() } },
});
export const MoreFailed = meta.story({
	args: {
		more: {
			hasMore: true,
			isLoadingMore: false,
			loadMoreError: new Error("offline"),
			onLoadMore: fn(),
		},
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.getByRole("table", { name: "People" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.more?.onLoadMore).toHaveBeenCalledOnce();
	},
});
export const GitHubOrganization = meta.story({
	args: { view: { place: "11/org-1" } },
	play: async ({ canvas }) => {
		const main = within(canvas.getByRole("main"));
		await expect(main.queryByRole("link", { name: "Work" })).not.toBeInTheDocument();
		const role = main.getByRole("columnheader", { name: "Role" });
		await expect(role.getBoundingClientRect().width).toBe(120);
		await expect(main.getByRole("columnheader", { name: "Teams" })).toBeVisible();
	},
});
export const GitLabGroup = meta.story({
	args: { view: { place: "21/1" } },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("link", { name: /^Amara Okafor/u }));
		const drawer = within(await screen.findByRole("dialog", { name: "Amara Okafor" }));
		await expect(drawer.getAllByText("Inherited from University")[0]).toBeVisible();
		await expect(drawer.getAllByText("Expires 30 June 2027")[0]).toBeVisible();
		await userEvent.click(drawer.getByRole("button", { name: "Close" }));
	},
});
export const GitHubTeam = meta.story({ args: { view: { place: "11/2" } } });
export const RestrictedParent = meta.story({
	args: {
		view: { place: "11/org-1" },
		data: {
			...atlas,
			places: atlas.places
				.filter((place) => place.key === "11/org-1")
				.map((place) => ({
					...place,
					children: place.children
						.filter((child) => child.key === "11/2")
						.map((child) => ({ ...child, membersVisible: false, members: [] })),
				})),
			people: atlas.people.map((person) => ({
				...person,
				accounts: person.accounts.map((account) => ({
					...account,
					places: account.places.filter((key) => key !== "11/2"),
				})),
			})),
		},
	},
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		const row = within(table.getByRole("row", { name: /Ada Lindqvist/u }));
		await expect(row.getByRole("link", { name: "GitHub API" })).toBeVisible();
		await expect(row.queryByText("Platform")).toBeNull();
	},
});
export const SlackWorkspace = meta.story({
	args: { view: { place: "31/1" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Channels" })).toBeVisible();
		await expect(canvas.getByRole("row", { name: /Ada Lindqvist/u })).toHaveTextContent(
			"#research",
		);
	},
});
export const MembersNotVisible = meta.story({
	args: {
		view: { place: "31/1" },
		data: {
			...atlas,
			places: atlas.places.map((place) =>
				place.key === "31/1"
					? { ...place, membersVisible: false, children: [], members: [] }
					: place,
			),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Members not visible")).toBeVisible();
		await expect(canvas.queryByRole("table")).toBeNull();
		await expect(canvas.queryByText("#research")).toBeNull();
	},
});
export const OutlineWorkspace = meta.story({
	args: { view: { place: "41/1" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Collections" })).toBeVisible();
		await expect(canvas.getByRole("row", { name: /Ada Lindqvist/u })).toHaveTextContent(
			"Getting started",
		);
	},
});
export const GroupWithoutExpiry = meta.story({
	args: { view: { place: "22/1" } },
	play: async () => {
		const drawer = await openPerson("member-1");
		await expect(drawer.queryByText(/^Expires/u)).not.toBeInTheDocument();
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ErrorState = meta.story({
	name: "Error",
	args: { state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() } },
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state?.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});
export const RefreshFailed = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
	},
	args: {
		more: {
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
			refreshFailure: { error: new Error("offline"), pending: false, onRetry: fn() },
		},
		view: { q: "no such person" },
	},
});
function longDirectory() {
	const data = researchGroup();
	const [first] = data.people;
	const [root] = data.places;
	if (first && root) {
		first.name = "Alexandra María Rodríguez de la Cruz y Castellanos";
		root.name = "OpenResearchInfrastructureAndSharedScientificComputing";
	}
	return data;
}
export const LongNames = meta.story({
	args: { data: longDirectory() },
	globals: { viewport: { value: "reflow" } },
});
export const Empty = meta.story({
	args: { data: { places: [], people: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("navigation", { name: "Filters" })).not.toBeInTheDocument();
		await expect(canvas.getByText("No people")).toBeVisible();
	},
});
export const UnnamedMember = meta.story({
	args: {
		data: directoryData({ tools: [], places: [] }, [
			{ key: "member-9", name: "", member: { id: "9" }, accounts: [] },
		]),
	},
	play: async ({ canvas }) => {
		const member = canvas.getByRole("link", { name: "Unnamed member" });
		await expect(member).toHaveAttribute("href", expect.stringContaining("detail=person:member-9"));
		await userEvent.click(member);
		const drawer = within(await screen.findByRole("dialog", { name: "Unnamed member" }));
		await expect(drawer.getByText("No connected accounts")).toBeVisible();
	},
});
export const NoMatches = meta.story({ args: { view: { q: "nonexistent" } } });
export const UnavailablePlace = meta.story({ args: { view: { place: "missing" } } });
export const Drawer = meta.story({
	play: async ({ canvas }) => {
		const ada = canvas.getByRole("row", { name: /Ada Lindqvist/u });
		const [amara, otherAmara] = canvas.getAllByRole("row", { name: /Amara Okafor/u });
		const drawer = await openPerson("member-1");
		const panel = await screen.findByRole("dialog", { name: "Ada Lindqvist" });
		for (const control of [
			drawer.getByRole("button", { name: "Close" }),
			drawer.getByRole("link", { name: "Open as page" }),
		]) {
			await expect(control.getBoundingClientRect().right).toBeLessThanOrEqual(
				Math.min(window.innerWidth, panel.getBoundingClientRect().right),
			);
		}
		for (const name of drawer.getAllByText("Ada Lindqvist")) {
			await expect(name.closest("[data-agent-hidden]")).not.toBeNull();
		}
		await expect(ada).toHaveAttribute("data-variant", "highlighted");
		await userEvent.click(drawer.getByRole("link", { name: "Next person" }));
		await expect(await screen.findByRole("dialog", { name: "Amara Okafor" })).toBeVisible();
		await expect(ada).not.toHaveAttribute("data-variant", "highlighted");
		await expect(amara).toHaveAttribute("data-variant", "highlighted");
		await expect(otherAmara).not.toHaveAttribute("data-variant", "highlighted");
		await userEvent.keyboard("{ArrowUp}");
		await expect(await screen.findByRole("dialog", { name: "Ada Lindqvist" })).toBeVisible();
		await expect(ada).toHaveAttribute("data-variant", "highlighted");
	},
});
export const TabletDrawer = meta.story({
	globals: { viewport: { value: "tablet", isRotated: false } },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "People" });
		const { width } = table.getBoundingClientRect();
		const drawer = await openPerson("member-1");
		await expect(drawer.getByRole("button", { name: "Close" })).toBeVisible();
		const panel = screen.getByRole("dialog");
		await expect(table.getBoundingClientRect().width).toBe(width);
		await expect(table.getBoundingClientRect().right).toBeGreaterThan(
			panel.getBoundingClientRect().left,
		);
	},
});
async function openChild(parent: string, name: string) {
	const panel = await screen.findByRole("dialog", { name: parent });
	await expectSettledVisible(panel);
	await userEvent.click(within(panel).getByRole("link", { name }));
	const child = await screen.findByRole("dialog", { name });
	await expectSettledVisible(child);
	return within(child);
}
export const PlaceStack = meta.story({
	args: { view: { q: "Ada" } },
	play: async ({ canvas }) => {
		await openPerson("member-1");
		const org = await openChild("Ada Lindqvist", "Atlas Lab");
		await expect(org.getAllByRole("link", { name: /^Amara Okafor/u })[0]).toBeVisible();
		await openChild("Atlas Lab", "Platform");
		const team = await openChild("Platform", "API");
		await expect(screen.getByRole("dialog", { name: "API" })).toHaveAttribute(
			"data-detail-depth",
			"0",
		);
		await expect(team.getByRole("link", { name: /^Ada Lindqvist/u })).toBeVisible();
		for (const label of ["Platform", "Atlas Lab", "Ada Lindqvist"]) {
			await userEvent.click(await screen.findByRole("button", { name: `Back to ${label}` }));
			const panel = await screen.findByRole("dialog", { name: label });
			await expectSettledVisible(panel);
			await expect(panel).toHaveAttribute("data-detail-depth", "0");
		}
		await expect(canvas.getByLabelText("Search people")).toHaveValue("Ada");
	},
});
export const PlaceMember = meta.story({
	parameters: { router: { initialUrl: "/w/atlas/people?detail=place:11%2F2" } },
	args: { view: { place: "21/1" } },
	play: async () => {
		const panel = await screen.findByRole("dialog", { name: "Platform" });
		await expectSettledVisible(panel);
		await userEvent.click(within(panel).getByRole("link", { name: /^Ada Lindqvist/u }));
		const member = within(await screen.findByRole("dialog", { name: "Ada Lindqvist" }));

		await expect(member.getByRole("link", { name: "Open as page" })).toHaveAttribute(
			"href",
			"/w/atlas/people/member-1?place=11/2",
		);
	},
});
export const MissingPlace = meta.story({
	parameters: {
		router: { initialUrl: "/w/atlas/people?detail=place:gone" },
	},
	play: async () => {
		const panel = await screen.findByRole("dialog", { name: "Membership" });
		await expect(await within(panel).findByText("Place unavailable")).toBeVisible();
		await expect(within(panel).queryByRole("link")).not.toBeInTheDocument();
	},
});
export const SharedAddress = meta.story({
	parameters: {
		router: {
			initialUrl: "/w/atlas/people?detail=place:11%2F2&detail=person:member-1",
		},
	},
	play: async () => {
		const panel = await screen.findByRole("dialog", { name: "Ada Lindqvist" });
		await expectSettledVisible(panel);
		await expect(panel).toHaveAttribute("data-detail-depth", "1");
	},
});
export const FromPlace = meta.story({
	args: { view: { place: "21/1" } },
	play: async () => {
		const drawer = await openPerson("member-1");
		await expect(
			drawer
				.getAllByRole("heading", { level: 2 })
				.find((heading) => heading.querySelector("a") !== null),
		).toHaveTextContent("Research Cloud");

		await expect(drawer.getByRole("link", { name: "Open as page" })).toHaveAttribute(
			"href",
			"/w/atlas/people/member-1?place=21/1",
		);
	},
});
export const ExpandPerson = meta.story({
	args: { view: { place: "21/1" } },
	play: async ({ canvas }) => {
		const drawer = await openPerson("member-1");
		await userEvent.click(drawer.getByRole("link", { name: "Open as page" }));
		const main = within(canvas.getByRole("main"));
		await expect(await main.findByRole("heading", { name: "Ada Lindqvist" })).toBeVisible();

		await userEvent.click(main.getByRole("button", { name: "Back to People" }));
		await expect(await main.findByRole("heading", { name: "Research Cloud" })).toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { view: { place: "11/org-1" } },
	play: async ({ canvas }) => {
		const main = within(canvas.getByRole("main"));
		await userEvent.click(main.getByRole("link", { name: "Atlas Lab" }));
		const panel = await openChild("Atlas Lab", "Platform");
		await userEvent.click(panel.getByRole("button", { name: "Show only this team" }));
		await expect(await main.findByRole("heading", { name: "Platform" })).toBeVisible();
	},
});
export const SubgroupOnly = meta.story({
	args: {
		view: { place: "experiments" },
		data: directoryData(
			{
				tools: [
					{
						key: "GITLAB",
						placeKinds: [{ code: "SUBGROUP", roles: [{ code: "GUEST", name: "Guest" }] }],
					},
				],
				places: [
					{
						key: "cloud",
						kind: "GROUP",
						reference: exampleReference({
							provider: "GITLAB",
							kind: "GROUP",
							title: "Research Cloud",
							id: "21",
						}),
						membersVisible: true,
						tool: "GITLAB",
					},
					{
						key: "experiments",
						parentKey: "cloud",
						kind: "SUBGROUP",
						reference: exampleReference({
							provider: "GITLAB",
							kind: "SUBGROUP",
							title: "Experiments",
							id: "22",
						}),
						membersVisible: true,
						tool: "GITLAB",
					},
				],
			},
			[
				{
					key: "account:123",
					name: "Mina Nguyen",
					accounts: [
						{
							key: "mina",
							automated: false,
							reference: exampleReference({
								provider: "GITLAB",
								kind: "USER",
								title: "Mina Nguyen",
								nativeLabel: "mina",
								host: "lab.example.org",
								id: "123",
							}),
							places: [{ placeKey: "experiments", role: "GUEST", origin: "DIRECT" }],
						},
					],
				},
			],
		),
	},
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getByRole("cell", { name: "Guest" })).toBeVisible();
		await expect(table.queryByText("Research Cloud")).not.toBeInTheDocument();
		await expect(table.getByText(/mina on lab\.example\.org/u)).toBeVisible();
	},
});
