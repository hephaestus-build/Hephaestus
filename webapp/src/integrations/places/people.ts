import type { Glyph, LibraryAdapter } from "@/integrations/define-integration";
import type { WherePlace } from "./Where";

export interface PlaceMembership {
	person: string;
	roleName?: string;
	origin?: string;
	from?: string;
	expiresAt?: string;
}

export interface PeoplePlace extends WherePlace {
	tool: LibraryAdapter;
	kind: string;
	children: PeoplePlace[];
	members: PlaceMembership[];
	href?: string;
}

export interface PeopleColumn {
	title: string;
	detail?: (value: string) => string;
	text: (member: PlaceMembership, place: PeoplePlace) => string | undefined;
}

export interface PeoplePlaceView {
	name: string;
	icon: Glyph;
	children?: string;
	teamSetup?: boolean;
	columns: readonly PeopleColumn[];
}

export interface PeopleAdapter {
	places: ReadonlyMap<string, PeoplePlaceView>;
}

export function allPlaces(places: PeoplePlace[]): PeoplePlace[] {
	return places.flatMap((place) => [place, ...allPlaces(place.children)]);
}
