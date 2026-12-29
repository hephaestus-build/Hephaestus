import { cn } from "cn";
import type { ReviewPerson as ReviewPersonData } from "@/api/types.gen";
import { PersonAvatar } from "@/components/ui/avatar";
import { hasText } from "@/lib/text";

import { developerLabel } from "./review-format";

export interface ReviewPersonProps {
	person: ReviewPersonData | null;
	/**
	 * Says which person this is when a surface shows two people. Omitted everywhere only one person is in play, where a
	 * prefix would be reading out the column header.
	 */
	prefix?: string;
	className?: string;
}

/** One person as Activity names a member: their face, then their name in plain text. */
export function ReviewPerson({ person, prefix, className }: ReviewPersonProps) {
	return (
		<span className={cn("inline-flex max-w-full min-w-0 items-center gap-1.5 text-xs", className)}>
			{/* A person the review could not name still gets the placeholder face rather than a gap. */}
			<PersonAvatar
				size="sm"
				person={{
					avatarUrl: person?.avatarUrl,
					name: person?.displayName,
					login: person?.providerLogin,
				}}
			/>
			<span className="min-w-0 break-words">
				{hasText(prefix) && <span className="text-muted-foreground">{prefix} </span>}
				{developerLabel(person)}
			</span>
		</span>
	);
}
