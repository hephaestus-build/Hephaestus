import { LinkIcon, type LucideIcon, PaletteIcon } from "lucide-react";

import {
	type BrandIcon,
	GitHubIcon,
	GitLabIcon,
	OutlineIcon,
	SlackIcon,
} from "@/components/icons/brand";
import type { ItemProvider } from "@/lib/item-kinds";

export const PROVIDER_ICONS = {
	GITHUB: GitHubIcon,
	GITLAB: GitLabIcon,
	SLACK: SlackIcon,
	OUTLINE: OutlineIcon,
	FIGMA: PaletteIcon,
} satisfies Record<ItemProvider, BrandIcon | LucideIcon>;

function hasProviderIcon(providerType: string): providerType is keyof typeof PROVIDER_ICONS {
	return Object.hasOwn(PROVIDER_ICONS, providerType);
}

export function getProviderIcon(providerType?: string): LucideIcon | BrandIcon {
	const key = providerType?.toUpperCase();
	return key !== undefined && hasProviderIcon(key) ? PROVIDER_ICONS[key] : LinkIcon;
}
