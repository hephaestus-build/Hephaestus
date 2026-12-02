import { Link } from "@tanstack/react-router";

import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { buttonVariants } from "@/components/ui/button";
import {
	Empty,
	EmptyContent,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";
import { PERSONAL_READINESS_COPY, type PersonalReadiness } from "@/lib/conversation-availability";

export interface PersonalConversationNoticeProps {
	readiness: PersonalReadiness;
}

/**
 * Why Hephaestus does not answer in the person's own place yet, and the one step that changes it. A
 * cause only the instance operator can change offers no step.
 */
export function PersonalConversationNotice({ readiness }: PersonalConversationNoticeProps) {
	const copy: { title: string; description?: string; cta?: string } =
		PERSONAL_READINESS_COPY[readiness];
	return (
		<Empty>
			<EmptyHeader>
				<EmptyMedia>
					<HephaestusMark size={48} pad={2} />
				</EmptyMedia>
				<EmptyTitle>{copy.title}</EmptyTitle>
				{copy.description !== undefined && <EmptyDescription>{copy.description}</EmptyDescription>}
			</EmptyHeader>
			{copy.cta !== undefined && (
				<EmptyContent>
					<Link to="/settings" hash="ai-choice" className={buttonVariants()}>
						{copy.cta}
					</Link>
				</EmptyContent>
			)}
		</Empty>
	);
}
