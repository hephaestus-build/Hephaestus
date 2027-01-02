import type { IdentityLabels } from "@/domain/people/identity-labels";
import { ItemScope } from "./ItemReference";
import { RefGroup } from "./RefGroup";

export const candidateLabels = {
	Scope: ItemScope,
	candidate: (identities) => <RefGroup items={identities} level="placed" interactive={false} />,
} satisfies Pick<IdentityLabels, "Scope" | "candidate">;
