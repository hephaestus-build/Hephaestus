import type { PeoplePlace, PlaceMembership } from "@/integrations/places/people";

export function membershipDetails(place: PeoplePlace, member: PlaceMembership) {
	const columns = place.tool.people?.places.get(place.kind)?.columns ?? [];
	return columns.map((column) => {
		const value = column.text(member, place);
		return (
			value !== undefined && (
				<span className="text-sm text-muted-foreground" key={column.title}>
					{column.detail?.(value) ?? value}
				</span>
			)
		);
	});
}

export function MembersNotVisible() {
	return <p className="text-sm text-muted-foreground">Members not visible</p>;
}
