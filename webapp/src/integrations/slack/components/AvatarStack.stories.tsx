import preview from "#.storybook/preview";
import { replies } from "@/integrations/slack/foundations/Lifecycle/examples";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { AvatarStack } from "./AvatarStack";

const meta = preview.meta({
	component: AvatarStack,
	args: { members: { people: replies.people } },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("AvatarStack") },
});
export const Default = meta.story();
export const Members = meta.story({ args: { members: q.members, overlap: true } });
export const Tiny = meta.story({ args: { small: true } });
export const NoPhotos = meta.story({
	args: { members: { people: [{ name: "Iza Mora" }, { name: "Teo Bell" }] } },
});
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
