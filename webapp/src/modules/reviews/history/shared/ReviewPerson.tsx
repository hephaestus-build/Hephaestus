import { cn } from "cn";
import type { ReviewPerson as ReviewPersonData } from "@/api/types.gen";
import { PersonAvatar } from "@/components/ui/avatar";
import { RefGroup } from "@/domain/items/RefGroup";
import { hasText } from "@/lib/text";

import { group, sentence, writeSentence } from "@/domain/items/phrasing";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";

interface ReviewPersonProps {
	person: ReviewPersonData | null;
	/**
	 * Says which person this is when a surface shows two people. Omitted everywhere only one person is in play, where a
	 * prefix would be reading out the column header.
	 */
	prefix?: string;
	className?: string;
}

/** A member can have several identities across connected tools. */
export function ReviewPerson({ person, prefix, className }: ReviewPersonProps) {
	const identities = visibleIdentities(person);
	return (
		<span className={cn("inline-flex max-w-full min-w-0 items-center gap-1.5 text-xs", className)}>
			{/* A person the review could not name still gets the placeholder face rather than a gap. */}
			<PersonAvatar
				size="sm"
				person={{
					avatarUrl: person?.avatarUrl,
					name: person?.displayName,
				}}
			/>
			<span className="min-w-0 break-words">
				{hasText(prefix) && <span className="text-muted-foreground">{prefix} </span>}
				{person && identities.length > 0 ? (
					<>
						{hasText(person.displayName) && (
							<>
								<bdi>{person.displayName}</bdi>{" "}
							</>
						)}
						<RefGroup items={identities} level="short" interactive={false} />
					</>
				) : (
					developerLabel(person)
				)}
			</span>
		</span>
	);
}

function visibleIdentities(developer: ReviewPersonData | null) {
	return developer?.identities.filter((identity) => isVisibleReference(identity)) ?? [];
}

export function developerLabel(developer: ReviewPersonData | null): string {
	if (!developer) {
		return "Unavailable developer";
	}
	if (hasText(developer.displayName)) {
		return developer.displayName;
	}
	const identities = visibleIdentities(developer);
	return identities.length > 0 ? writeSentence(sentence(group(identities))) : "Unnamed developer";
}
