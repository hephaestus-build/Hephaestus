import {
	BellIcon,
	CircleUserRoundIcon,
	KeyRoundIcon,
	type LucideIcon,
	SlidersHorizontalIcon,
} from "lucide-react";

import { AiIcon, PrivacyIcon } from "@/components/icons/concept-icons";
import type { SettingsSectionId } from "@/domain/navigation/settings-pages";

export const SECTION_ICONS = {
	account: CircleUserRoundIcon,
	security: KeyRoundIcon,
	general: SlidersHorizontalIcon,
	notifications: BellIcon,
	ai: AiIcon,
	privacy: PrivacyIcon,
} satisfies Record<SettingsSectionId, LucideIcon>;
