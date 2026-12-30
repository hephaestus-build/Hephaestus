import type { ComponentProps } from "react";
import { PlacePicture } from "@/integrations/places/Where";
import { RowIdentity, type RowIdentityProps } from "./row-identity";

export interface PlaceRowProps extends RowIdentityProps {
	/** The name with the tool's own picture: the image or the mark of the place, and the icon of its kind. */
	place: ComponentProps<typeof PlacePicture>["place"];
}

/**
 * A repository, project, channel, collection, team or organization in the first cell of a table
 * row: its picture, its name, and one line under it for the kind or the parent.
 */
export function PlaceRow({ place, ...identity }: PlaceRowProps) {
	return (
		<RowIdentity
			{...identity}
			picture={<PlacePicture place={place} size="default" />}
			name={<bdi>{place.name}</bdi>}
		/>
	);
}
