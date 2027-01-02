import type { ComponentType, ReactElement, ReactNode } from "react";
import type { ProviderReference } from "@/api/types.gen";

type Identities = readonly ProviderReference[];

export interface IdentityLabels {
	Scope: ComponentType<{ items: Identities; children: ReactNode }>;
	linked: (reference: ProviderReference, peers: Identities) => { name: string; label: ReactNode };
	usernames: (identities: Identities) => string;
	member: (identities: Identities) => ReactElement;
	candidate: (identities: Identities) => ReactElement;
}
