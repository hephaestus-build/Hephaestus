import type { Decorator } from "@storybook/react-vite";
import { useLocation, useRouter } from "@tanstack/react-router";
import { useState, type ComponentProps } from "react";
import { fn, screen, userEvent, within } from "storybook/test";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { allPlaces } from "@/integrations/places/people";
import { ShellExample, ORBIT } from "@/stories/shell-pages";
import {
	PeopleDirectory,
	PeopleTable,
	type DirectoryView,
	type DirectoryData,
} from "./PeopleDirectory";
import { researchGroup } from "./research-group";

export const atlas = researchGroup();
export const emptyPerson = { id: "member-9", name: "Unnamed member", accounts: [] };
export function rosterFor(
	data: DirectoryData,
): ComponentProps<typeof PeopleDirectory>["placeRoster"] {
	return function (key, work) {
		const selected = allPlaces(data.places).find((p) => p.key === key);
		const rows = data.people.filter((person) =>
			person.accounts.some((account) => account.places.includes(key)),
		);
		return <PeopleTable selected={selected} rows={rows} places={data.places} work={work} />;
	};
}
export const pageSize = 40;
export function DirectoryExample({
	account: viewer,
	workspaceName = "Atlas Research",
	...props
}: ComponentProps<typeof PeopleDirectory> & {
	workspaceName?: string;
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
	const { place } = view;
	const query = view.q?.trim().toLowerCase() ?? "";
	const matches = props.data.people.filter(
		(entry) =>
			(place === undefined || entry.accounts.some((account) => account.places.includes(place))) &&
			[entry.name, ...entry.accounts.map((account) => account.login)].some((value) =>
				value.toLowerCase().includes(query),
			),
	);
	const people = view.person === undefined ? matches.slice(0, limit) : props.data.people;
	const more = props.more ?? {
		hasMore: matches.length > limit,
		isLoadingMore: false,
		onLoadMore: () => setLimit((count) => count + pageSize),
	};
	return (
		<ShellExample
			account={viewer ?? { name: "Amara Okafor", username: "amara" }}
			reader="member"
			workspaces={[{ ...ORBIT, displayName: workspaceName, workspaceSlug: props.workspaceSlug }]}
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
						if (next.q !== view.q || next.place !== view.place) {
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

export const withDirectory: Decorator = (Story) => (
	<>
		<DirectoryExample
			workspaceSlug="atlas"
			data={atlas}
			view={{}}
			onChange={fn()}
			placeRoster={rosterFor(atlas)}
		/>
		<Story />
	</>
);

export async function placeAction(label: string, role: "button" | "link") {
	const panel = within(screen.getByRole("dialog"));
	const more = panel.queryByRole("button", { name: "More actions" });
	if (!more) {
		return panel.getByRole(role, { name: label });
	}
	await userEvent.click(more);
	return screen.findByRole("menuitem", { name: label });
}
