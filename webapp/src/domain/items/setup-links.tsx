import type { WorkspaceOnboardingLink } from "@/api/types.gen";
import type { SetupLink } from "@/domain/workspaces/setup-link";

import { isAvailableReference, isVisibleReference } from "@/domain/navigation/reference-visibility";
import { ItemReference, ItemScope } from "./ItemReference";
import { describeText, referenceScope } from "./ladder";

const UNKNOWN_NAME = "Unavailable integration";

/** Names each link as its tool does. Two links of one tool name their hosts too. */
export function setupLinks(links: readonly WorkspaceOnboardingLink[]): SetupLink[] {
	const items = links.map(({ reference }) => reference);
	const scope = referenceScope(items);
	return links.map(({ reference, available, ...link }) => {
		const known = isVisibleReference(reference);
		return {
			...link,
			available: available && isAvailableReference(reference),
			known,
			name: known ? describeText(reference, "named", undefined, scope) : UNKNOWN_NAME,
			title: known ? (
				<ItemScope items={items}>
					<ItemReference to={reference} level="named" interactive={false} />
				</ItemScope>
			) : (
				UNKNOWN_NAME
			),
		};
	});
}
