import { useNavigate } from "@tanstack/react-router";
import { type ReactNode, useEffect } from "react";

import { AskAboutPart } from "@/domain/items/ArrivalTarget";
import { hasText } from "@/lib/text";

import { chooseSubject, openSubject, subjectAt } from "./question-subject";

/** Names the open work for the next question, and lets the reader ask about one part of it. */
export function ItemQuestion({
	workspaceSlug,
	itemId,
	name,
	part,
	revision,
	canAsk,
	children,
}: {
	workspaceSlug: string;
	itemId: string;
	/** The name of the open work. Absent until the reader can see it. */
	name?: string;
	part?: string;
	revision?: string | null;
	canAsk: boolean;
	children: ReactNode;
}) {
	useEffect(
		() =>
			name === undefined
				? undefined
				: openSubject(workspaceSlug, {
						about: subjectAt(itemId, { part, revision }),
						label: name,
					}),
		[workspaceSlug, itemId, part, revision, name],
	);
	const navigate = useNavigate();
	const askAboutPart = (anchor: string) => {
		chooseSubject(workspaceSlug, {
			about: subjectAt(itemId, { part: anchor, revision }),
			label: ["a comment", name].filter(hasText).join(" on "),
		});
		void navigate({ to: "/w/$workspaceSlug/conversation", params: { workspaceSlug } });
	};
	return <AskAboutPart value={canAsk ? askAboutPart : undefined}>{children}</AskAboutPart>;
}
