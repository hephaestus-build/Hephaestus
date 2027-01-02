import { ItemScope } from "@/domain/items/ItemReference";
import { RefGroup } from "@/domain/items/RefGroup";
import type { IdentityLabels } from "@/domain/people/identity-labels";

export const candidateLabels = {
	Scope: ItemScope,
	candidate: (identities) => <RefGroup items={identities} level="placed" interactive={false} />,
} satisfies Pick<IdentityLabels, "Scope" | "candidate">;
