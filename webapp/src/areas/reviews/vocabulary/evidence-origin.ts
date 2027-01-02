import { createContext } from "react";
import type { ProviderReference } from "@/domain/items/item-reference";

export const EvidenceOrigin = createContext<ProviderReference | undefined>(undefined);
