import { useInfiniteQuery, useQueries } from "@tanstack/react-query";
import { useDeferredValue, useState } from "react";

import { getPersonOptions } from "@/api/@tanstack/react-query.gen";
import type { Person } from "@/api/types.gen";
import type { WorkSearch } from "@/areas/work/activity/activity-search";
import {
	FacetMultiSelect,
	type FacetOption,
	type FacetStatus,
} from "@/components/patterns/results/FacetMultiSelect";
import { nonEmpty } from "@/lib/search-params";
import { firstNonBlank } from "@/lib/text";

import { peopleRead } from "./-people-read";

/** The people of the workspace, for whose work the page shows. The list loads when it opens. */
export function WorkPersonFilter({
	workspaceSlug,
	selected,
	onChange,
}: {
	workspaceSlug: string;
	selected: readonly string[];
	onChange: (person: WorkSearch["person"]) => void;
}) {
	const [opened, setOpened] = useState(false);
	const [query, setQuery] = useState("");
	const people = useInfiniteQuery({
		...peopleRead(workspaceSlug, useDeferredValue(query)),
		enabled: opened,
	});
	// The page of People or an address chose these, so the list may not have loaded their names.
	const chosen = useQueries({
		queries: selected.map((personKey) => ({
			...getPersonOptions({ path: { workspaceSlug, personKey } }),
			enabled: personKey !== READER.value,
		})),
	});
	const names = selected.flatMap((value, index): FacetOption[] => {
		if (value === READER.value) {
			return [READER];
		}
		const read = chosen[index];
		if (read?.data) {
			return [{ ...optionOf(read.data), value }];
		}
		return read?.isPending === true ? [{ value, label: "Loading…" }] : [];
	});
	const found = (people.data?.pages ?? []).flatMap(({ content }) =>
		content.map((person) => optionOf(person)),
	);
	return (
		<FacetMultiSelect
			title="Person"
			size="sm"
			options={[...names, ...found.filter(({ value }) => !selected.includes(value))]}
			selected={selected}
			onChange={(next) => onChange(nonEmpty(next))}
			status={statusOf(people)}
			search={{
				query,
				onQueryChange: setQuery,
				onLoadMore: people.hasNextPage
					? () => {
							void people.fetchNextPage();
						}
					: undefined,
			}}
			onOpen={() => {
				setOpened(true);
				if (people.isError) {
					void people.refetch();
				}
			}}
			emptyLabel="No people yet"
			unknownLabel="Unknown person"
		/>
	);
}

const READER = { value: "me", label: "You" };

const optionOf = ({ key, name }: Person): FacetOption => ({
	value: key,
	label: firstNonBlank(name) ?? "Unnamed person",
});

function statusOf({ isError, isPending }: { isError: boolean; isPending: boolean }): FacetStatus {
	if (isError) {
		return { status: "error", failure: "We could not load people. Close the list and try again." };
	}
	return { status: isPending ? "loading" : "ready" };
}
