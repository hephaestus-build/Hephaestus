import type { ReactElement } from "react";

import { UsersRoundIcon } from "lucide-react";
import { Avatar, AvatarFallback, PersonAvatar } from "@/components/ui/avatar";
import { InlineLink } from "@/components/ui/inline-link";

export interface PeopleLinkProps {
	subject:
		| { kind: "person"; name: string; avatarUrl?: string | null }
		| { kind: "team"; name: string };
	/** The link to the person or team in this workspace. */
	render: ReactElement;
}

/** A person or team's name with a decorative mark and a link to their page. */
export function PeopleLink({ subject, render }: PeopleLinkProps) {
	return (
		<InlineLink render={render} tone="action">
			{subject.kind === "person" ? (
				<PersonAvatar person={subject} size="sm" />
			) : (
				<Avatar size="sm" aria-hidden>
					<AvatarFallback>
						<UsersRoundIcon className="size-3.5" />
					</AvatarFallback>
				</Avatar>
			)}
			<span className="min-w-0 wrap-anywhere">{subject.name}</span>
		</InlineLink>
	);
}
