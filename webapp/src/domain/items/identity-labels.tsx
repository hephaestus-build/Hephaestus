import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import type { IdentityLabels } from "@/domain/people/identity-labels";
import { refKey } from "./item-reference";
import { ItemReference, ItemScope } from "./ItemReference";
import { refText } from "./ladder";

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
