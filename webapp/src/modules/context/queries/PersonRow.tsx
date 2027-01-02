import type { ComponentProps } from "react";
import { PersonAvatar } from "@/components/ui/avatar";
import { RowIdentity, type RowIdentityProps } from "@/modules/context/queries/levels/row-identity";

export interface PersonRowProps extends RowIdentityProps {
	person: ComponentProps<typeof PersonAvatar>["person"] & { name: string };
	/** The reader's own row. */
	isYou?: boolean;
}

/**
 * A person in the first cell of a table row: the face, the name, and one line under it.
 * Every table of people starts with this cell, so the same person looks the same on each page.
 */
export function PersonRow({ person, isYou = false, ...identity }: PersonRowProps) {
	return (
		<RowIdentity
			{...identity}
			picture={<PersonAvatar person={person} />}
			name={
				<>
					<bdi>{person.name}</bdi>
					{isYou && " (you)"}
				</>
			}
		/>
	);
}
