import { adapter } from "./integration";

export const messagePrivacy = {
	slack: { section: "privacy", label: `${adapter.name} messages`, keywords: ["channels"] },
} as const;
