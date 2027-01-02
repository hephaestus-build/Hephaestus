import type { ComponentProps } from "react";
import { StructurePicture } from "@/domain/people/StructurePicture";
import { RowIdentity, type RowIdentityProps } from "@/modules/context/queries/levels/row-identity";

export interface StructureRowProps extends RowIdentityProps {
	/** The name with the tool's own picture: its image or mark, and the icon of its kind. */
	structure: ComponentProps<typeof StructurePicture>["structure"];
}

/**
 * A repository, project, channel, collection, team or organization in the first cell of a table
 * row: its picture, its name, and one line under it for the kind or the parent.
 */
export function StructureRow({ structure, ...identity }: StructureRowProps) {
	return (
		<RowIdentity
			{...identity}
			picture={<StructurePicture structure={structure} size="default" />}
			name={<bdi>{structure.name}</bdi>}
		/>
	);
}
