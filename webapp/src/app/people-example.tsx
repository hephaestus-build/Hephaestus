import type { Decorator } from "@storybook/react-vite";
import { useLocation, useRouter } from "@tanstack/react-router";
import { useState, type ComponentProps } from "react";
import { fn } from "storybook/test";
import { ShellExample, ORBIT } from "@/app/shell-example";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { allStructures } from "@/domain/people/structure";
import type { DirectoryData } from "@/modules/context/queries/people/directory";
import {
	PeopleDirectory,
	PeopleTable,
	type DirectoryView,
} from "@/modules/context/queries/people/PeopleDirectory";
import { researchGroup } from "./research-group-example";

export const atlas = researchGroup();
/** The research group with a name that is long at every place: the person's and each structure's. */
export function longDirectory(): DirectoryData {
	const data = researchGroup();
	const [first] = data.people;
	if (first) {
		first.name = "Alexandra María Rodríguez de la Cruz y Castellanos";
	}
	for (const structure of allStructures(data.structures)) {
		structure.name = `${structure.name}AndSharedScientificComputingInfrastructure`;
	}
	return data;
}
export const emptyPerson = { id: "member-9", name: "Unnamed member", accounts: [] };
export function rosterFor(
	data: DirectoryData,
): ComponentProps<typeof PeopleDirectory>["structureRoster"] {
	return function (key) {
		const selected = allStructures(data.structures).find((p) => p.key === key);
		const rows = data.people.filter((person) =>
			person.accounts.some((account) => account.structures.includes(key)),
		);
		return <PeopleTable selected={selected} rows={rows} />;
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
	const { structure } = view;
	const query = view.q?.trim().toLowerCase() ?? "";
	const matches = props.data.people.filter(
		(entry) =>
			(structure === undefined ||
				entry.accounts.some((account) => account.structures.includes(structure))) &&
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
						if (next.q !== view.q || next.structure !== view.structure) {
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
			structureRoster={rosterFor(atlas)}
		/>
		<Story />
	</>
);
