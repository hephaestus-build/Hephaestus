import {
	BellIcon,
	CircleUserRoundIcon,
	KeyRoundIcon,
	type LucideIcon,
	ShieldIcon,
	SlidersHorizontalIcon,
	SparklesIcon,
} from "lucide-react";

import type { SettingsSectionId } from "@/lib/commands/settings-pages";

export const SECTION_ICONS = {
	account: CircleUserRoundIcon,
	security: KeyRoundIcon,
	general: SlidersHorizontalIcon,
	notifications: BellIcon,
	ai: SparklesIcon,
	privacy: ShieldIcon,
} satisfies Record<SettingsSectionId, LucideIcon>;
