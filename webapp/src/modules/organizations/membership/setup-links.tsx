import { cn } from "cn";

import type { WorkspaceOnboardingLink } from "@/api/types.gen";
import type { SetupLink } from "@/modules/organizations/membership/setup-link";

import type { Visible } from "@/domain/items/item-reference";
import { describeText, referenceScope } from "@/domain/items/ladder";
import { presentation } from "@/domain/items/presentation";
import { isAvailableReference, isVisibleReference } from "@/domain/navigation/reference-visibility";

const UNKNOWN_NAME = "Unavailable integration";

// `ItemReference` would load links, previews and the registry of all tools for a name that opens nothing.
function ToolName({ reference, name }: { reference: Visible; name: string }) {
	const { icon: Icon, ink } = presentation(reference);
	return (
		<>
			<Icon aria-hidden size={20} className={cn("me-1 inline size-5 align-text-bottom", ink)} />
			<bdi>{name}</bdi>
		</>
	);
}

/** Names each link as its tool does. Two links of one tool name their hosts too. */
export function setupLinks(links: readonly WorkspaceOnboardingLink[]): SetupLink[] {
	const items = links.map(({ reference }) => reference);
	const scope = referenceScope(items);
	return links.map(({ reference, available, ...link }) => {
		const known = isVisibleReference(reference);
		const name = known ? describeText(reference, "named", undefined, scope) : UNKNOWN_NAME;
		return {
			...link,
			available: available && isAvailableReference(reference),
			known,
			name,
			title: known ? <ToolName reference={reference} name={name} /> : name,
		};
	});
}
