import { cn } from "cn";
import { CircleCheckIcon } from "lucide-react";
import type { NativeState } from "@/domain/integrations/contract/define-integration";
import { Huddle } from "@/integrations/slack/foundations/glyphs";
import s from "./State.module.css";

// Apart from `states.ts`: the bundler keeps each of these calls in every load that imports that module.
export const huddleState = {
	live: { label: "Huddle in progress", icon: Huddle, ink: cn(s.green) },
	ended: { label: "Huddle ended", icon: CircleCheckIcon, ink: cn(s.muted) },
} satisfies Record<string, NativeState>;
