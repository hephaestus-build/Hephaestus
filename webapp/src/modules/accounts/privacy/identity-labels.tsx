import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { refText } from "@/domain/items/ladder";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import type { IdentityLabels } from "@/domain/people/identity-labels";

export const linkedAccountLabels = {
	Scope: ItemScope,
	linked: (reference, peers) =>
		isVisibleReference(reference)
			? {
					name: refText(reference, "named", undefined, peers),
					label: <ItemReference to={reference} level="placed" />,
				}
			: { name: "unavailable account", label: "Account unavailable" },
} satisfies Pick<IdentityLabels, "Scope" | "linked">;
