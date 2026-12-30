import { useLocation, useRouter } from "@tanstack/react-router";
import { useState, type ComponentProps } from "react";
import { fn, expect, within, screen, waitFor, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Switch } from "@/components/ui/switch";
import { allPlaces, type PeoplePlace } from "@/integrations/places/people";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectSettledVisible } from "@/stories/overlay";
import { ShellExample, ORBIT } from "@/stories/shell-pages";
import { findPerson, storyWorld } from "@/stories/world/world-api";
import { selectPeople } from "@/stories/world/world-people-api";
import { directoryData } from "./directory";
import { workAddress } from "./people-address";
import {
	PeopleDirectory,
	PersonProfile,
	PlaceContents,
	type DirectoryView,
} from "./PeopleDirectory";
import { researchGroup } from "./research-group";

const pageSize = 40;
function Example({
	account: viewer,
	...props
}: ComponentProps<typeof PeopleDirectory> & {
	account?: { name: string; username: string };
}) {
	const [filters, change] = useState(props.view);
	const router = useRouter();
	async function leaveDetail(next: DirectoryView) {
		await router.navigate({
			to: "/w/$workspaceSlug/people",
			params: { workspaceSlug: props.workspaceSlug },
			search: {},
			replace: true,
		});
		change(next);
	}
	const location = useLocation();
	const path = `/w/${props.workspaceSlug}/people`;
	const view = location.pathname.startsWith(`${path}/`)
		? { ...filters, person: decodeURIComponent(location.pathname.slice(path.length + 1)) }
		: filters;
	const [limit, setLimit] = useState(pageSize);
	const { where } = view;
	const query = view.q?.trim().toLowerCase() ?? "";
	const matches = props.data.people.filter(
		(entry) =>
			(where === undefined || entry.accounts.some((account) => account.places.includes(where))) &&
			[entry.name, ...entry.accounts.map((account) => account.login)].some((value) =>
				value.toLowerCase().includes(query),
			),
	);
	const people = view.person === undefined ? matches.slice(0, limit) : props.data.people;
	const more = props.more ?? {
		hasMore: matches.length > limit && view.changesOnly !== true,
		isLoadingMore: false,
		onLoadMore: () => setLimit((count) => count + pageSize),
	};
	return (
		<ShellExample
			account={viewer ?? { name: "Amara Okafor", username: "amara" }}
			reader={props.viewer}
			workspaces={[
				{ ...ORBIT, displayName: props.workspaceName, workspaceSlug: props.workspaceSlug },
			]}
		>
			<PageLayout>
				{view.person === undefined && <PageHeader title="People" />}
				<PeopleDirectory
					{...props}
					visiblePeople={people}
					more={more}
					view={view}
					onChange={(next) => {
						props.onChange(next);
						if (next.q !== view.q || next.where !== view.where) {
							setLimit(pageSize);
						}
						if (location.search.detail !== undefined || location.pathname !== path) {
							void leaveDetail(next);
						} else {
							change(next);
						}
					}}
				/>
			</PageLayout>
		</ShellExample>
	);
}

const meta = preview.meta({
	component: PeopleDirectory,
	parameters: { layout: "fullscreen", router: { initialUrl: "/w/atlas/people" } },
	tags: ["page"],
	args: {
		data: researchGroup(),
		viewer: "member",
		view: {},
		readerAccountId: "2",
		workspaceName: "Atlas Research",
		workspaceSlug: "atlas",
		onChange: fn(),
		workHref: (target) => workAddress("atlas", target),
	},
	render: (props) => <Example {...props} />,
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
	await expectSettledVisible(panel);
	return within(panel);
}
export const Everything = meta.story({
	play: async ({ canvas }) => {
		const page = within(canvas.getByRole("table", { name: "People" }));
		const ada = within(page.getByRole("row", { name: /Ada Lindqvist/u }));
		await userEvent.click(ada.getByRole("link", { name: /more memberships for Ada Lindqvist/u }));
		const drawer = within(await screen.findByRole("dialog", { name: "Ada Lindqvist" }));
		await expect(drawer.getByRole("link", { name: "Lab handbook" })).toBeVisible();
		await userEvent.click(drawer.getByRole("button", { name: "Close" }));
		await waitFor(async () => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
		await expect(page.getAllByRole("link", { name: /^Amara Okafor/u })).toHaveLength(2);
		await expect(page.getByRole("link", { name: "Work by Ada Lindqvist" })).toHaveAttribute(
			"href",
			expect.stringContaining("who=member-1"),
		);
	},
});
function TidewaterDirectory(props: ComponentProps<typeof PeopleDirectory>) {
	const [{ data, reader }] = useState(() => {
		const world = storyWorld();
		const { places, people } = selectPeople(world);
		return {
			data: directoryData(places, people),
			reader: findPerson(world, world.cast.maintainer),
		};
	});
	return (
		<Example
			{...props}
			data={data}
			workspaceName="Tidewater"
			workspaceSlug="tidewater"
			workHref={(target) => workAddress("tidewater", target)}
			readerAccountId={String(reader.id)}
			account={{ name: reader.name ?? "", username: reader.handles.GITHUB ?? "" }}
		/>
	);
}

const tidewater = {
	parameters: { router: { initialUrl: "/w/tidewater/people" } },
	render: (args: ComponentProps<typeof PeopleDirectory>) => <TidewaterDirectory {...args} />,
};
export const Tidewater = meta.story({
	...tidewater,
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		const reader = within(table.getByRole("row", { name: /Ilse Brandvold/u }));
		await expect(
			reader.getByRole("link", { name: /GitHub tidewater-project Owner/u }),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Show more people" })).toBeVisible();
	},
});
export const TidewaterHandle = meta.story({
	...tidewater,
	args: { view: { q: "@ilse" } },
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		const link = within(table.getByRole("link", { name: /^Ilse Brandvold Slack @ilse/u }));
		const handle = link.getByText("@ilse");
		await expect(handle).toBeVisible();
		await expect(handle.scrollWidth).toBeLessThanOrEqual(handle.clientWidth);
	},
});
export const TidewaterCourse = meta.story({
	...tidewater,
	args: { view: { where: "gl:course/ws26/teams" } },
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getByRole("row", { name: /Developer Invited/u })).toBeVisible();
		await expect(table.getAllByRole("row", { name: /Developer Direct/u }).length).toBeGreaterThan(
			1,
		);
	},
});
export const TidewaterMember = meta.story({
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
	args: { view: { where: "11/org-1" } },
	play: async ({ canvas }) => {
		const main = within(canvas.getByRole("main"));
		await expect(main.getByRole("link", { name: "Work" })).toHaveAttribute(
			"href",
			"/w/atlas/work?view=workspace&list=people&where=11%2Forg-1",
		);
		await expect(main.getByRole("link", { name: "Work by Ada Lindqvist" })).toHaveAttribute(
			"href",
			"/w/atlas/work?view=workspace&list=people&where=11%2Forg-1&who=member-1",
		);
		await expect(main.getByRole("columnheader", { name: "Teams" })).toBeVisible();
	},
});
export const GitLabGroup = meta.story({
	args: { view: { where: "21/1" } },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("link", { name: /^Amara Okafor/u }));
		const drawer = within(await screen.findByRole("dialog", { name: "Amara Okafor" }));
		await expect(drawer.getAllByText("Inherited from University")[0]).toBeVisible();
		await expect(drawer.getAllByText("Expires 30 June 2027")[0]).toBeVisible();
		await userEvent.click(drawer.getByRole("button", { name: "Close" }));
	},
});
export const GitHubTeam = meta.story({ args: { view: { where: "11/2" } } });
export const SlackWorkspace = meta.story({
	args: { view: { where: "31/1" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Channels" })).toBeVisible();
		await expect(canvas.getByRole("row", { name: /Ada Lindqvist/u })).toHaveTextContent(
			"#research",
		);
	},
});
export const OutlineWorkspace = meta.story({
	args: { view: { where: "41/1" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Collections" })).toBeVisible();
		await expect(canvas.getByRole("row", { name: /Ada Lindqvist/u })).toHaveTextContent(
			"Getting started",
		);
	},
});
export const Quillroom = meta.story({
	args: { view: { where: "51/1" }, data: researchGroup({ withPress: true }) },
	play: async () => {
		const drawer = await openPerson("member-1");
		await expect(drawer.getAllByText("Editor")[0]).toBeVisible();
		await expect(drawer.getAllByText("Winter 2027")[0]).toBeVisible();
	},
});
export const GroupWithoutExpiry = meta.story({
	args: { view: { where: "22/1" } },
	play: async () => {
		const drawer = await openPerson("member-1");
		await expect(drawer.queryByText(/^Expires/u)).not.toBeInTheDocument();
	},
});
export const Person = meta.story({
	args: { view: { person: "member-1" } },
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("main")).getAllByRole("heading", { level: 2 }),
		).toHaveLength(8);
		await expect(canvas.getByText("Maintainer in 3 teams")).toBeVisible();
		await expect(canvas.getAllByRole("link", { name: /^Open .* in GitHub/u })).toHaveLength(3);
		await expect(canvas.getByRole("link", { name: "Work by Ada Lindqvist" })).toHaveAttribute(
			"href",
			"/w/atlas/work?view=workspace&list=people&who=member-1",
		);
	},
});
export const SinglePlace = meta.story({
	args: { view: { person: "member-6" } },
	play: async ({ canvas }) => {
		const main = within(canvas.getByRole("main"));
		await expect(main.getAllByRole("heading", { level: 2 })).toHaveLength(2);
		await expect(main.getByRole("link", { name: "Lab operations" })).toBeVisible();
		await expect(main.getByText("Maintainer")).toBeVisible();
	},
});
export const OwnRow = meta.story({
	args: {
		viewer: "member",
		view: { person: "member-2" },
		workspaceAccess: () => ({ role: "ADMIN", roleSource: "PERSON", leftAt: null }),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Connect your GitLab account" })).toBeVisible();
		await expect(canvas.queryByText("Workspace access")).not.toBeInTheDocument();
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Failed = meta.story({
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
export const Empty = meta.story({ args: { data: { places: [], people: [] } } });
export const UnnamedMember = meta.story({
	args: {
		data: directoryData({ tools: [], places: [] }, [
			{ key: "member-9", member: { id: "9", displayName: null }, accounts: [] },
		]),
	},
	play: async ({ canvas }) => {
		const member = canvas.getByRole("link", { name: "Unnamed member" });
		await expect(member).toHaveAttribute("href", expect.stringContaining("detail=person:member-9"));
		await userEvent.click(member);
		const drawer = within(await screen.findByRole("dialog", { name: "Unnamed member" }));
		await expect(drawer.getByText("No connected accounts")).toBeVisible();
		await expect(drawer.getByRole("link", { name: "Work by Unnamed member" })).toHaveAttribute(
			"href",
			"/w/atlas/work?view=workspace&list=people&who=member-9",
		);
	},
});
export const NoMatches = meta.story({ args: { view: { q: "nonexistent" } } });
export const UnavailablePlace = meta.story({ args: { view: { where: "missing" } } });
export const UnavailablePerson = meta.story({ args: { view: { person: "missing" } } });
const workspaceAccess: NonNullable<ComponentProps<typeof PeopleDirectory>["workspaceAccess"]> = (
	accountId,
) => {
	if (accountId === "1") {
		return { role: "ADMIN", roleSource: "PERSON", leftAt: null };
	}
	if (accountId === "3") {
		return;
	}
	return { role: "MEMBER", roleSource: "PROVIDER", leftAt: null, through: ["Atlas Lab"] };
};
export const PublishedProfile = meta.story({
	render: ({ data }) => {
		const [person] = data.people;
		if (!person) {
			throw new Error("Missing published person");
		}
		const published = {
			id: person.id,
			name: person.name,
			accounts: person.accounts
				.slice(0, 1)
				.map(({ key, tool, login }) => ({ key, tool, login, places: [] })),
		};
		return (
			<PersonProfile
				viewer="visitor"
				person={published}
				places={[]}
				offer={data.linkAccount}
				workspaceAccess={workspaceAccess}
			/>
		);
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Accounts" })).toBeVisible();
		await expect(canvas.getByText("GitHub")).toBeVisible();
		await expect(canvas.queryByText("Workspace access")).not.toBeInTheDocument();
		await expect(canvas.queryByText(/Connect your/u)).not.toBeInTheDocument();
		await expect(canvas.queryByText("GitLab")).not.toBeInTheDocument();
	},
});
export const PublishedGroup = meta.story({
	render: ({ data }) => {
		const place = data.places.find((root) => root.key === "21/1");
		if (!place) {
			throw new Error("Missing group");
		}
		return (
			<PlaceContents
				viewer="visitor"
				place={place}
				people={[]}
				work={() => null}
				placeRoster={() => {
					throw new Error("A visitor cannot read the workspace roster");
				}}
			/>
		);
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Subgroups" })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "People" })).not.toBeInTheDocument();
		await expect(canvas.queryByRole("table")).not.toBeInTheDocument();
	},
});
export const Admin = meta.story({
	args: { viewer: "admin", workspaceAccess },
	play: async ({ canvas }) => {
		const drawer = await openPerson("member-6");
		await expect(drawer.getByRole("heading", { name: "Workspace access" })).toBeVisible();
		await expect(drawer.getByText(/Member through Atlas Lab/u)).toBeVisible();
		await expect(
			canvas.queryByRole("columnheader", { name: "Workspace role" }),
		).not.toBeInTheDocument();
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
			drawer.getByRole("link", { name: "Work by Ada Lindqvist" }),
		]) {
			await expect(control.getBoundingClientRect().right).toBeLessThanOrEqual(
				Math.min(window.innerWidth, panel.getBoundingClientRect().right),
			);
		}
		for (const name of drawer.getAllByText("Ada Lindqvist")) {
			await expect(name.closest("[data-agent-hidden]")).not.toBeNull();
		}
		await expect(ada).toHaveAttribute("data-variant", "highlighted");
		await expect(drawer.queryByText("Workspace access")).not.toBeInTheDocument();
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
		await expect(team.getByRole("link", { name: "Work" })).toHaveAttribute(
			"href",
			"/w/atlas/work?view=workspace&list=people&where=11%2F3",
		);
		await expect(team.getByRole("link", { name: /^Ada Lindqvist/u })).toBeVisible();
		await userEvent.click(team.getByRole("button", { name: "Back" }));
		await waitFor(async () =>
			expect(screen.queryByRole("dialog", { name: "API" })).not.toBeInTheDocument(),
		);
		await expect(await screen.findByRole("dialog", { name: "Platform" })).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () =>
			expect(screen.queryByRole("dialog", { name: "Platform" })).not.toBeInTheDocument(),
		);
		await expect(await screen.findByRole("dialog", { name: "Atlas Lab" })).toBeVisible();
		await expect(canvas.getByLabelText("Search people")).toHaveValue("Ada");
	},
});
export const PlaceMember = meta.story({
	parameters: { router: { initialUrl: "/w/atlas/people?detail=place:11%2F2" } },
	args: { view: { where: "21/1" } },
	play: async () => {
		const panel = await screen.findByRole("dialog", { name: "Platform" });
		await expectSettledVisible(panel);
		await userEvent.click(within(panel).getByRole("link", { name: /^Ada Lindqvist/u }));
		const member = within(await screen.findByRole("dialog", { name: "Ada Lindqvist" }));
		await expect(member.getByRole("link", { name: "Work by Ada Lindqvist" })).toHaveAttribute(
			"href",
			"/w/atlas/work?view=workspace&list=people&where=11%2F2&who=member-1",
		);
		await expect(member.getByRole("link", { name: "Open as page" })).toHaveAttribute(
			"href",
			"/w/atlas/people/member-1?where=11/2",
		);
	},
});
export const MissingPlace = meta.story({
	parameters: {
		router: { initialUrl: "/w/atlas/people?detail=person:member-1&detail=place:gone" },
	},
	play: async () => {
		const panel = await screen.findByRole("dialog", { name: "Unavailable" });
		await expect(
			within(panel).getByText("Ada Lindqvist").closest("[data-agent-hidden]"),
		).not.toBeNull();
	},
});
export const SharedAddress = meta.story({
	parameters: {
		router: {
			initialUrl:
				"/w/atlas/people?detail=person:member-1&detail=place:11%2Forg-1&detail=place:11%2F2",
		},
	},
	play: async () => {
		const panel = await screen.findByRole("dialog", { name: "Platform" });
		await expectSettledVisible(panel);
		await expect(panel).toHaveAttribute("data-detail-depth", "2");
	},
});
export const FromPlace = meta.story({
	args: { view: { where: "21/1" }, viewer: "admin", workspaceAccess },
	play: async () => {
		const drawer = await openPerson("member-1");
		await expect(
			drawer
				.getAllByRole("heading", { level: 2 })
				.find((heading) => heading.querySelector("a") !== null),
		).toHaveTextContent("Research Cloud");
		await expect(drawer.getByText(/Set manually/u)).toBeVisible();
		await expect(drawer.getByRole("link", { name: "Open as page" })).toHaveAttribute(
			"href",
			"/w/atlas/people/member-1?where=21/1",
		);
	},
});
export const ExpandPerson = meta.story({
	args: { view: { where: "21/1" } },
	play: async ({ canvas }) => {
		const drawer = await openPerson("member-1");
		await userEvent.click(drawer.getByRole("link", { name: "Open as page" }));
		const main = within(canvas.getByRole("main"));
		await expect(await main.findByRole("heading", { name: "Ada Lindqvist" })).toBeVisible();
		await expect(main.getByRole("link", { name: "Work by Ada Lindqvist" })).toHaveAttribute(
			"href",
			"/w/atlas/work?view=workspace&list=people&where=21%2F1&who=member-1",
		);
		await userEvent.click(main.getByRole("button", { name: "Back to People" }));
		await expect(await main.findByRole("heading", { name: "Research Cloud" })).toBeVisible();
	},
});
export const UnlinkedAccount = meta.story({
	args: { viewer: "admin", workspaceAccess },
	play: async () => {
		const drawer = await openPerson("member-102");
		await expect(drawer.getByText("No linked workspace account")).toBeVisible();
	},
});
export const MemberWithoutRuleName = meta.story({
	args: {
		view: {},
		viewer: "admin",
		workspaceAccess: () => ({ role: "MEMBER", roleSource: "PROVIDER", leftAt: null }),
	},
	play: async () => {
		const drawer = await openPerson("member-6");
		await expect(
			drawer.getByText("Atlas Research ·", { exact: true }).parentElement,
		).toHaveTextContent(/^Atlas Research · Member$/u);
	},
});
export const UnknownRole = meta.story({
	args: { viewer: "admin", workspaceAccess },
	play: async () => {
		const drawer = await openPerson("member-3");
		await expect(drawer.getByText("Role unavailable")).toBeVisible();
	},
});

function RuleExample(props: ComponentProps<typeof PeopleDirectory>) {
	const [enabled, setEnabled] = useState(() => new Set(["11/org-1", "12/org-1"]));
	const active = allPlaces(props.data.places).filter((place) => enabled.has(place.key));
	const exampleAccess: typeof workspaceAccess = (accountId) => {
		const access = workspaceAccess(accountId);
		if (!access || access.roleSource === "PERSON") {
			return access;
		}
		const person = props.data.people.find((row) => row.accountId === accountId);
		const through = active
			.filter((place) => place.members.some((member) => member.person === person?.id))
			.map((place) => place.name);
		return { ...access, through, leftAt: through.length === 0 ? new Date("2026-03-01") : null };
	};
	function membershipRule(place: PeoplePlace) {
		const noun = new Map([
			["ORGANIZATION", "organization"],
			["TEAM", "team"],
			["GROUP", "group"],
			["SUBGROUP", "subgroup"],
		]).get(place.kind);
		if (noun === undefined) {
			return null;
		}
		const label = `People of this ${noun} become members of this workspace`;
		return (
			<section className="space-y-2 border-y py-4" data-agent-hidden>
				<h2 className="font-semibold">Workspace access</h2>
				<div className="flex items-start justify-between gap-4">
					<div className="space-y-1 text-sm">
						<p>{label}</p>
						<p className="text-muted-foreground">
							This rule grants membership in {props.workspaceName}. It never grants admin access.
						</p>
					</div>
					<Switch
						aria-label={label}
						checked={enabled.has(place.key)}
						onCheckedChange={(checked) => {
							const changed = new Set(enabled);
							if (checked) {
								changed.add(place.key);
							} else {
								changed.delete(place.key);
							}
							setEnabled(changed);
						}}
					/>
				</div>
			</section>
		);
	}
	return <Example {...props} membershipRule={membershipRule} workspaceAccess={exampleAccess} />;
}
export const MembershipRule = meta.story({
	args: { view: { where: "11/org-1" }, viewer: "admin", workspaceAccess },
	render: (props) => <RuleExample {...props} />,
	play: async ({ canvas }) => {
		const rule = canvas.getByRole("switch", {
			name: "People of this organization become members of this workspace",
		});
		await expect(rule).toBeChecked();
		await userEvent.click(rule);
		await expect(rule).not.toBeChecked();
		await userEvent.click(canvas.getByRole("link", { name: /^Amara Okafor/u }));
		const panel = within(await screen.findByRole("dialog", { name: "Amara Okafor" }));
		await expect(panel.getByText(/Member through Open Robotics/u)).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: "Close" }));
		await userEvent.click(rule);
		await expect(rule).toBeChecked();
	},
});
export const TeamRule = meta.story({
	args: { view: { where: "11/2" }, viewer: "admin", workspaceAccess },
	render: (props) => <RuleExample {...props} />,
});
export const GroupRule = meta.story({
	args: { view: { where: "21/1" }, viewer: "admin", workspaceAccess },
	render: (props) => <RuleExample {...props} />,
});
export const NextSync = meta.story({
	args: {
		viewer: "admin",
		workspaceAccess: (accountId) =>
			accountId === "3"
				? { role: "MEMBER", roleSource: "PROVIDER", leftAt: new Date("2026-03-01") }
				: workspaceAccess(accountId),
		syncChanges: new Map([
			["member-3", "add"],
			["member-4", "remove"],
		]),
	},
	play: async ({ canvas, args }) => {
		const filter = canvas.getByRole("button", {
			name: "Next sync adds 1 person and removes 1 person",
		});
		const table = within(canvas.getByRole("table", { name: "People" }));
		const size = table.getAllByRole("rowheader").length;
		await expect(table.queryByText("No change")).not.toBeInTheDocument();
		await userEvent.click(filter);
		await expect(args.onChange).toHaveBeenLastCalledWith({ changesOnly: true });
		await expect(table.getAllByRole("rowheader")).toHaveLength(2);
		await userEvent.click(table.getByRole("link", { name: /^An Tran/u }));
		const drawer = within(await screen.findByRole("dialog", { name: "An Tran" }));
		await expect(drawer.getByText("Next sync adds this person as a member")).toBeVisible();
		await userEvent.click(drawer.getByRole("button", { name: "Close" }));
		const search = canvas.getByLabelText("Search people");
		await userEvent.type(search, "Ada");
		await expect(canvas.getByText("No matching people")).toBeVisible();
		await expect(filter).toHaveAttribute("aria-pressed", "true");
		await userEvent.click(filter);
		await expect(canvas.getByRole("link", { name: /^Ada Lindqvist/u })).toBeVisible();
		await userEvent.clear(search);
		await expect(canvas.getAllByRole("rowheader")).toHaveLength(size);
	},
});
export const PhoneNavigation = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { view: { where: "11/org-1" } },
	play: async ({ canvas }) => {
		const main = within(canvas.getByRole("main"));
		await userEvent.click(main.getByRole("link", { name: "Atlas Lab" }));
		const place = await openChild("Atlas Lab", "Platform");
		await userEvent.click(place.getByRole("button", { name: "Show only this team" }));
		await expect(await main.findByRole("heading", { name: "Platform" })).toBeVisible();
	},
});
export const SubgroupOnly = meta.story({
	args: {
		data: directoryData(
			{
				tools: [
					{
						provider: "GITLAB",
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
						peopleVisible: true,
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
						peopleVisible: true,
					},
				],
			},
			[
				{
					key: "account:123",
					accounts: [
						{
							key: "service",
							automated: true,
							reference: exampleReference({
								provider: "GITLAB",
								kind: "USER",
								title: "Experiment runner",
								nativeLabel: "runner",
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
		await expect(table.getByRole("link", { name: /^GitLab Experiments/u })).toBeVisible();
		await expect(table.queryByText("Research Cloud")).not.toBeInTheDocument();
		await expect(table.getByText(/runner on lab\.example\.org/u)).toBeVisible();
	},
});
