import { useState, type ComponentProps } from "react";
import { fn, expect, within, screen, waitFor, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { directoryOf } from "@/app/people-data-example";
import { atlas, DirectoryExample, longDirectory, pageSize, rosterFor } from "@/app/people-example";
import { researchGroup } from "@/app/research-group-example";
import { selectPeople } from "@/app/world-people-api-example";
import { byProvider } from "@/domain/integrations/registry";
import { allStructures } from "@/domain/people/structure";
import { PEOPLE_EXCEPTIONS } from "@/modules/context/entities/people/people-address";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { findPerson, storyWorld } from "@/stories/world/world-api";
import { PeopleDirectory } from "./PeopleDirectory";

const meta = preview.meta({
	component: PeopleDirectory,
	parameters: { layout: "fullscreen", router: { initialUrl: "/w/atlas/people" } },
	tags: ["page"],
	args: {
		data: atlas,
		view: {},
		workspaceSlug: "atlas",
		onChange: fn(),
		structureRoster: rosterFor(atlas),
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
		await expect(drawer.getByRole("link", { name: "Atlas Lab" })).toBeVisible();
		await userEvent.click(drawer.getByRole("button", { name: "Close" }));
		await waitFor(async () => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
		await expect(page.getAllByRole("link", { name: /^Amara Okafor/u })).toHaveLength(2);
		await expect(page.queryAllByRole("link", { name: /^Work by /u })).toHaveLength(0);
	},
});
function TidewaterDirectory(props: ComponentProps<typeof PeopleDirectory>) {
	const [{ data, reader }] = useState(() => {
		const world = storyWorld();
		const { structures, memberships, people } = selectPeople(world);
		return {
			data: directoryOf(structures, people, memberships, String(world.cast.maintainer)),
			reader: findPerson(world, world.cast.maintainer),
		};
	});
	return (
		<DirectoryExample
			{...props}
			data={data}
			workspaceName="Tidewater"
			workspaceSlug="tidewater"
			structureRoster={rosterFor(data)}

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
	args: { view: { structure: "gitlab.group.gl:course/ws26/teams" } },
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
		adminControls: () => null,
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
	args: { view: { structure: "github.organization.11" } },
	play: async ({ canvas }) => {
		const main = within(canvas.getByRole("main"));
		await expect(main.queryByRole("link", { name: "Work" })).not.toBeInTheDocument();
		const role = main.getByRole("columnheader", { name: "Role" });
		await expect(role.getBoundingClientRect().width).toBe(120);
		await expect(main.getByRole("columnheader", { name: "Teams" })).toBeVisible();
	},
});
/** GitHub does not always give a role. The cell of that person then stays empty and claims nothing. */
function withoutOneRole() {
	const data = researchGroup();
	const organization = allStructures(data.structures).find(
		(structure) => structure.key === "github.organization.11",
	);
	const ada = organization?.members.find((member) => member.person === "member-1");
	if (ada) {
		ada.roleName = undefined;
	}
	return data;
}
export const GitHubRoleNotGiven = meta.story({
	args: { data: withoutOneRole(), view: { structure: "github.organization.11" } },
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getByRole("columnheader", { name: "Role" })).toBeVisible();
		const ada = within(table.getByRole("row", { name: /Ada Lindqvist/u }));
		await expect(ada.queryByRole("cell", { name: /Member|Owner/u })).not.toBeInTheDocument();
		const [amara] = table.getAllByRole("row", { name: /Amara Okafor/u });
		await expect(amara).toHaveTextContent(/Member|Owner/u);
	},
});
export const GitLabGroup = meta.story({
	args: { view: { structure: "gitlab.group.21-1" } },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("link", { name: /^Amara Okafor/u }));
		const drawer = within(await screen.findByRole("dialog", { name: "Amara Okafor" }));
		await expect(drawer.getAllByText("Inherited from University")[0]).toBeVisible();
		await expect(drawer.getAllByText("Expires 30 June 2027")[0]).toBeVisible();
		await userEvent.click(drawer.getByRole("button", { name: "Close" }));
	},
});
export const GitHubTeam = meta.story({ args: { view: { structure: "github.team.11-2" } } });
export const RestrictedParent = meta.story({
	args: {
		view: { structure: "github.organization.11" },
		data: {
			...atlas,
			structures: atlas.structures
				.filter((structure) => structure.key === "github.organization.11")
				.map((structure) => ({
					...structure,
					children: structure.children
						.filter((child) => child.key === "github.team.11-2")
						.map((child) => ({ ...child, membersVisible: false, members: [] })),
				})),
			people: atlas.people.map((person) => ({
				...person,
				accounts: person.accounts.map((account) => ({
					...account,
					structures: account.structures.filter((key) => key !== "github.team.11-2"),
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
export const MembersNotVisible = meta.story({
	args: {
		view: { structure: "gitlab.group.21-1" },
		data: {
			...atlas,
			structures: atlas.structures.map((structure) =>
				structure.key === "gitlab.group.21-1"
					? { ...structure, membersVisible: false, children: [], members: [] }
					: structure,
			),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You cannot see the members")).toBeVisible();
		await expect(
			canvas.getByText(
				"Only the members of this group and workspace admins can see who is in it. If you are a member, connect your GitLab account.",
			),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Connect an account" })).toHaveAttribute(
			"href",
			expect.stringContaining("connected-accounts"),
		);
		await expect(canvas.queryByRole("table")).toBeNull();
		await expect(canvas.queryByRole("searchbox")).toBeNull();
	},
});
export const GroupWithoutExpiry = meta.story({
	args: { view: { structure: "gitlab.group.22-1" } },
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
export const LongNames = meta.story({
	args: { data: longDirectory() },
	globals: { viewport: { value: "reflow" } },
});
/** A short name beside long accounts: the line under it takes the width of the cell. */
export const PhoneAccountNames = meta.story({
	args: {
		data: directoryOf({}, [
			{
				key: "member-7",
				name: "Li",
				member: { id: "7" },
				accounts: (
					[
						["GITHUB", "li-wei-research-software"],
						["GITLAB", "li.wei.distributed-systems-lab"],
						["SLACK", "Li Wei (Distributed Systems)"],
					] as const
				).map(([provider, login]) => ({
					key: provider,
					automated: false,
					reference: exampleReference({
						provider,
						kind: "USER",
						id: "7",
						title: "Li",
						nativeLabel: login,
					}),
				})),
			},
		]),
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const login = canvas
			.getAllByText("li-wei-research-software")
			.find((line) => line.checkVisibility());
		await expect(login?.clientWidth).toBeGreaterThan(100);
		await expectNoPageOverflow();
	},
});
export const Empty = meta.story({
	args: { data: { structures: [], people: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("navigation", { name: "Filters" })).not.toBeInTheDocument();
		await expect(canvas.getByText("No people yet")).toBeVisible();
		await expect(
			canvas.getByText(
				"People appear here when they join this workspace, or when a connection finds their accounts.",
			),
		).toBeVisible();
	},
});
/** What an admin gets from the Show filter: the name of the group, what is not set up, and Clear to leave it. */
export const AccountsWithoutAMember = meta.story({
	args: { view: { show: "accounts-without-member" }, exceptions: PEOPLE_EXCEPTIONS },
	play: async ({ args, canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: "Accounts without a member" }),
		).toBeVisible();
		await expect(canvas.getByText(/^No member connected these accounts\./u)).toBeVisible();
		await expect(canvas.getByRole("combobox", { name: "Show" })).toHaveTextContent(
			"Accounts without a member",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Clear" }));
		await expect(args.onChange).toHaveBeenCalledWith({});
	},
});
export const AccountsWithoutAMemberOnAPhone = meta.story({
	args: { view: { show: "accounts-without-member" }, exceptions: PEOPLE_EXCEPTIONS },
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
/** The research group, in which two members have not connected an account in each tool. */
function withAccountsToConnect() {
	const data = researchGroup();
	const gitlab = byProvider.get("GITLAB");
	const slack = byProvider.get("SLACK");
	const [first, second] = data.people;
	if (first && second && gitlab && slack) {
		first.toConnect = [{ tool: gitlab, host: "gitlab.example.org" }];
		second.toConnect = [{ tool: gitlab, host: "gitlab.example.org" }, { tool: slack }];
	}
	return data;
}
/** The list that the strip opens. Each member shows which account is not connected yet. */
export const MembersWithAnAccountToConnect = meta.story({
	args: {
		data: withAccountsToConnect(),
		view: { show: "members-without-account" },
		exceptions: PEOPLE_EXCEPTIONS,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: "Members with an account to connect" }),
		).toBeVisible();
		const [, first, second] = within(canvas.getByRole("table", { name: "People" })).getAllByRole(
			"row",
		);
		await expect(first).toHaveTextContent("Not connected: GitLab on gitlab.example.org");
		await expect(second).toHaveTextContent("Not connected: GitLab on gitlab.example.org and Slack");
	},
});
export const MembersWithAnAccountToConnectOnAPhone = meta.story({
	args: {
		data: withAccountsToConnect(),
		view: { show: "members-without-account" },
		exceptions: PEOPLE_EXCEPTIONS,
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(/^Not connected:/u).length).toBeGreaterThan(0);
		await expectNoPageOverflow();
	},
});
/** An admin narrows the list from the Show filter. A member has no such filter. */
export const AdminNarrowsTheList = meta.story({
	args: { exceptions: PEOPLE_EXCEPTIONS },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Show" }));
		await userEvent.click(
			await screen.findByRole("option", { name: "Members with an account to connect" }),
		);
		await expect(args.onChange).toHaveBeenLastCalledWith({
			q: undefined,
			show: "members-without-account",
		});
	},
});
/** Each member connected their accounts: the list says that there is nobody to show. */
export const NothingToSetUp = meta.story({
	args: { data: { structures: [], people: [] }, view: { show: "members-without-account" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing to set up")).toBeVisible();
		await expect(canvas.getByText("No member has an account left to connect.")).toBeVisible();
	},
});
/** A team that the connection read, and in which it found nobody. */
export const EmptyStructure = meta.story({
	args: {
		view: { structure: "github.team.11-2" },
		data: {
			...atlas,
			people: atlas.people.map((person) => ({
				...person,
				accounts: person.accounts.map((account) => ({
					...account,
					structures: account.structures.filter((key) => key !== "github.team.11-2"),
				})),
			})),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No people here")).toBeVisible();
		await expect(canvas.getByText(/^There is nobody to show in .+\.$/u)).toBeVisible();
	},
});
export const UnnamedMember = meta.story({
	args: {
		data: directoryOf({}, [{ key: "member-9", name: "", member: { id: "9" }, accounts: [] }]),
	},
	play: async ({ canvas }) => {
		const member = canvas.getByRole("link", { name: "Unnamed member" });
		await expect(member).toHaveAttribute("href", expect.stringContaining("detail=person:member-9"));
		await userEvent.click(member);
		const drawer = within(await screen.findByRole("dialog", { name: "Unnamed member" }));
		await expect(drawer.getByText("No linked accounts")).toBeVisible();
	},
});
export const NoMatches = meta.story({
	args: { view: { q: "nonexistent" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No matching people")).toBeVisible();
		await expect(canvas.getByText(/No name or account matches “nonexistent”\./u)).toBeVisible();
		await expect(canvas.getByRole("searchbox", { name: "Search people" })).toHaveValue(
			"nonexistent",
		);
	},
});
/** The address names a team or group that is not in the workspace, or that the reader cannot see. */
export const UnavailableStructure = meta.story({
	args: { view: { structure: "missing" } },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Nothing to show at this address")).toBeVisible();
		await expect(canvas.queryByText("Unavailable")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Show all people" }));
		await expect(args.onChange).toHaveBeenCalledWith({ structure: undefined, person: undefined });
	},
});
export const UnavailableStructureOnAPhone = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	args: { view: { structure: "missing" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Show all people" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const MembersNotVisibleOnAPhone = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	args: MembersNotVisible.input.args,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Connect an account" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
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
export const StructureStack = meta.story({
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
export const StructureMember = meta.story({
	parameters: { router: { initialUrl: "/w/atlas/people?detail=github.team:11-2" } },
	args: { view: { structure: "gitlab.group.21-1" } },
	play: async () => {
		const panel = await screen.findByRole("dialog", { name: "Platform" });
		await expectSettledVisible(panel);
		await userEvent.click(within(panel).getByRole("link", { name: /^Ada Lindqvist/u }));
		const member = within(await screen.findByRole("dialog", { name: "Ada Lindqvist" }));

		await expect(member.getByRole("link", { name: "Open as page" })).toHaveAttribute(
			"href",
			"/w/atlas/people/member-1?tool=GITHUB&team=11-2",
		);
	},
});
export const MissingStructure = meta.story({
	parameters: {
		router: { initialUrl: "/w/atlas/people?detail=github.team:gone" },
	},
	play: async () => {
		const panel = await screen.findByRole("dialog", { name: "Membership" });
		await expect(await within(panel).findByText("Membership unavailable")).toBeVisible();
		await expect(within(panel).queryByRole("link")).not.toBeInTheDocument();
	},
});
export const SharedAddress = meta.story({
	parameters: {
		router: {
			initialUrl: "/w/atlas/people?detail=github.team:11-2&detail=person:member-1",
		},
	},
	play: async () => {
		const panel = await screen.findByRole("dialog", { name: "Ada Lindqvist" });
		await expectSettledVisible(panel);
		await expect(panel).toHaveAttribute("data-detail-depth", "1");
	},
});
/** An instance admin reads a hidden person without an admin role in the workspace. */
export const HiddenPerson = meta.story({
	args: {
		view: { person: "member-1" },
		data: {
			...atlas,
			people: atlas.people.map((person) =>
				person.id === "member-1" ? { ...person, hidden: true } : person,
			),
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Hidden from workspace activity")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /workspace activity$/u })).toBeNull();
	},
});
export const FromStructure = meta.story({
	args: { view: { structure: "gitlab.group.21-1" } },
	play: async () => {
		const drawer = await openPerson("member-1");
		await expect(
			drawer
				.getAllByRole("heading", { level: 2 })
				.find((heading) => heading.querySelector("a") !== null),
		).toHaveTextContent("Research Cloud");

		await expect(drawer.getByRole("link", { name: "Open as page" })).toHaveAttribute(
			"href",
			"/w/atlas/people/member-1?tool=GITLAB&group=21-1",
		);
	},
});
export const ExpandPerson = meta.story({
	args: { view: { structure: "gitlab.group.21-1" } },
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
	args: { view: { structure: "github.organization.11" } },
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
		view: { structure: "gitlab.group.22" },
		data: directoryOf(
			{
				gitlab: {
					groups: [
						{ id: "21", name: "Research Cloud", membersVisible: true },
						{ id: "22", name: "Experiments", parentGroupId: "21", membersVisible: true },
					],
					projects: [],
				},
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
						},
					],
				},
			],
			{
				gitlab: [
					{
						personKey: "account:123",
						accountKey: "mina",
						groups: [{ id: "22", role: { name: "Guest" }, origin: "DIRECT" }],
					},
				],
			},
		),
	},
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getByRole("cell", { name: "Guest" })).toBeVisible();
		await expect(table.queryByText("Research Cloud")).not.toBeInTheDocument();
		await expect(table.getByText(/mina on lab\.example\.org/u)).toBeVisible();
	},
});
