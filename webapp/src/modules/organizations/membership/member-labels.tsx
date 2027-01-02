import { refKey } from "@/domain/items/item-reference";
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { refText } from "@/domain/items/ladder";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import type { IdentityLabels } from "@/domain/people/identity-labels";

export const memberLabels = {
	Scope: ItemScope,
	usernames: (identities) => identities.map((identity) => refText(identity)).join(" "),
	member: (identities) => (
		<ul className="min-w-52 space-y-0.5 whitespace-normal">
			{identities.map((identity, index) => (
				<li key={isVisibleReference(identity) ? refKey(identity) : index}>
					<ItemReference to={identity} level="placed" />
				</li>
			))}
		</ul>
	),
} satisfies Pick<IdentityLabels, "Scope" | "usernames" | "member">;
